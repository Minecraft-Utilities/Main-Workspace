package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import com.clickhouse.data.ClickHouseFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.common.clickhouse.RowBinaryWriter;
import xyz.mcutils.backend.event.RelayBatchBuilder.FirstRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerKey;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerLookup;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.RelayRows;
import xyz.mcutils.backend.event.RelayBatchBuilder.TotalsRow;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.StringJoiner;
import java.util.TreeSet;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Moves the outbox into ClickHouse, one claimed batch at a time. A batch is sent under a dedup
 * token derived from its number, so a batch that was inserted but not yet deleted is dropped by
 * ClickHouse when the retry sends the same rows again. The derived tables are computed by
 * {@link RelayBatchBuilder} and written in the same batch.
 *
 * <p>Only one relay may run at a time: it holds a session advisory lock on a connection of its own,
 * outside the pool, so the lock dies with the connection instead of lingering in a pooled one.
 */
@Component
public class EventRelay {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventRelay.class);
    private static final long ADVISORY_LOCK_KEY = 0x4D43_5554_494C_5253L;
    private static final int CONNECTION_CHECK_TIMEOUT_SECONDS = 5;
    private static final List<String> EVENT_COLUMNS = List.of("id", "pid", "kind", "value", "at");
    private static final QuerySettings LOOKUP_SETTINGS = new QuerySettings().serverSetting("max_query_size", "16777216");

    // Variant discriminators follow the alphabetical order of the type names in Variant(Int64, String).
    private static final int VARIANT_INT64 = 0;
    private static final int VARIANT_STRING = 1;
    private static final int VARIANT_NULL = 255;

    private final EventOutboxRepository repository;
    private final Client client;
    private final int batchSize;
    private final LockConnectionFactory lockConnections;
    private final Consumer<String> afterInsert;

    @Autowired
    public EventRelay(
            EventOutboxRepository repository,
            Client client,
            DataSourceProperties dataSource,
            @Value("${mc-utils.event-relay.batch-size}") int batchSize
    ) {
        this(repository, client, batchSize, () -> DriverManager.getConnection(
                dataSource.determineUrl(), dataSource.determineUsername(), dataSource.determinePassword()));
    }

    EventRelay(EventOutboxRepository repository, Client client, int batchSize, LockConnectionFactory lockConnections) {
        this(repository, client, batchSize, lockConnections, (table) -> {
        });
    }

    /**
     * @param afterInsert called with the table name after each successful insert, so a test can
     *                    simulate a crash between two inserts
     */
    EventRelay(EventOutboxRepository repository, Client client, int batchSize, LockConnectionFactory lockConnections, Consumer<String> afterInsert) {
        this.afterInsert = afterInsert;
        this.repository = repository;
        this.client = client;
        this.batchSize = batchSize;
        this.lockConnections = lockConnections;
    }

    /**
     * Relays batches until the outbox is drained, a batch comes back short, or {@code running}
     * turns false.
     *
     * @return true if at least one batch was relayed, false if there was nothing to do or another
     * relay holds the lock
     */
    public boolean relay(BooleanSupplier running) throws SQLException {
        try (Connection lock = this.lockConnections.open()) {
            if (!tryLock(lock)) {
                return false;
            }
            try {
                return relayBatches(lock, running);
            } finally {
                unlock(lock);
            }
        }
    }

    private boolean relayBatches(Connection lock, BooleanSupplier running) throws SQLException {
        boolean relayed = false;
        while (running.getAsBoolean()) {
            OptionalLong claimed = this.repository.claimBatch(this.batchSize);
            if (claimed.isEmpty()) {
                break;
            }
            long batch = claimed.getAsLong();
            List<StoredEvent> events = this.repository.readBatch(batch);
            RelayRows rows = RelayBatchBuilder.build(batch, events,
                    lookupOwners("skin_owners", batch, skinPairs(events)),
                    lookupOwners("cape_owners", batch, capePairs(events)));
            insert(lock, batch, events, rows);
            this.repository.deleteBatch(batch);
            relayed = true;
            LOGGER.debug("Relayed batch {} with {} events", batch, events.size());
            if (events.size() < this.batchSize) {
                break;
            }
        }
        return relayed;
    }

    /**
     * Reads the owner state stored before {@code batch} for the pairs it touches. Rows of the batch
     * itself are ignored so a half-written earlier attempt cannot change the computed ordinals.
     */
    private OwnerLookup lookupOwners(String table, long batch, Set<OwnerKey> pairs) {
        if (pairs.isEmpty()) {
            return OwnerLookup.EMPTY;
        }
        StringJoiner pairLiterals = new StringJoiner(",", "[", "]");
        Set<Long> ids = new TreeSet<>();
        for (OwnerKey pair : pairs) {
            pairLiterals.add("(" + pair.id() + "," + pair.pid() + ")");
            ids.add(pair.id());
        }
        StringJoiner idLiterals = new StringJoiner(",", "[", "]");
        ids.forEach((id) -> idLiterals.add(Long.toString(id)));

        Set<OwnerKey> existing = new HashSet<>();
        for (GenericRecord row : this.client.queryAll(
                "SELECT id, pid FROM " + table + " WHERE batch < " + batch + " AND (id, pid) IN " + pairLiterals, LOOKUP_SETTINGS)) {
            existing.add(new OwnerKey(row.getLong("id"), row.getLong("pid")));
        }
        Map<Long, Long> maxOrdinals = new HashMap<>();
        for (GenericRecord row : this.client.queryAll(
                "SELECT id, max(ordinal) AS max_ordinal FROM " + table + " WHERE batch < " + batch + " AND id IN " + idLiterals + " GROUP BY id", LOOKUP_SETTINGS)) {
            maxOrdinals.put(row.getLong("id"), row.getLong("max_ordinal"));
        }
        return new OwnerLookup(existing, maxOrdinals);
    }

    private static Set<OwnerKey> skinPairs(List<StoredEvent> events) {
        Set<OwnerKey> pairs = new HashSet<>();
        for (StoredEvent event : events) {
            if (event.payload() instanceof EventPayload.SkinPayload skin) {
                pairs.add(new OwnerKey(skin.skinId(), event.pid()));
            }
        }
        return pairs;
    }

    private static Set<OwnerKey> capePairs(List<StoredEvent> events) {
        Set<OwnerKey> pairs = new HashSet<>();
        for (StoredEvent event : events) {
            if (event.payload() instanceof EventPayload.CapePayload cape && cape.capeId() != null) {
                pairs.add(new OwnerKey(cape.capeId(), event.pid()));
            }
        }
        return pairs;
    }

    /**
     * Every ClickHouse write of a batch happens here. The order matters: the totals are the only
     * state the next computation reads without a batch filter, so they go last. If they hold this
     * batch, so does every other table and the token drops the resend; if not, the recomputation
     * is identical to the first attempt.
     */
    private void insert(Connection lock, long batch, List<StoredEvent> events, RelayRows rows) throws SQLException {
        if (!lock.isValid(CONNECTION_CHECK_TIMEOUT_SECONDS)) {
            throw new IllegalStateException("Lost the relay lock connection before inserting batch " + batch);
        }
        insertRows(batch, "events", EVENT_COLUMNS, events, (writer, event) -> {
            writer.writeInt64(event.id())
                    .writeInt64(event.pid())
                    .writeInt8(event.payload().kind().code());
            writeValue(writer, event.payload());
            writer.writeInt64(event.at().toEpochMilli());
        });
        insertRows(batch, "skin_equips_window", List.of("skin_id", "pid", "at"), rows.equips(),
                (writer, equip) -> writer.writeInt64(equip.skinId()).writeInt64(equip.pid()).writeInt64(equip.at().toEpochMilli()));
        insertRows(batch, "player_name_changes", List.of("pid", "changes"), rows.nameChanges(),
                (writer, change) -> writer.writeInt64(change.pid()).writeInt64(change.changes()));

        insertOwners(batch, "skin_owners", rows.skins().owners());
        insertOwners(batch, "cape_owners", rows.capes().owners());
        insertFirsts(batch, "skin_firsts", rows.skins().firsts());
        insertFirsts(batch, "cape_firsts", rows.capes().firsts());
        insertRows(batch, "stats_minutely", List.of("minute", "players", "skins", "capes", "name_changes"), rows.minutes(),
                (writer, minute) -> writer.writeInt32((int) minute.minuteEpochSeconds())
                        .writeInt64(minute.players())
                        .writeInt64(minute.skins())
                        .writeInt64(minute.capes())
                        .writeInt64(minute.nameChanges()));
        insertRows(batch, "stats_totals", List.of("players", "skins", "capes", "name_changes"), rows.statsTotals(),
                (writer, totals) -> writer.writeInt64(totals.players())
                        .writeInt64(totals.skins())
                        .writeInt64(totals.capes())
                        .writeInt64(totals.nameChanges()));

        insertTotals(batch, "skin_totals", rows.skins().totals());
        insertTotals(batch, "cape_totals", rows.capes().totals());
    }

    private void insertOwners(long batch, String table, List<OwnerRow> owners) {
        insertRows(batch, table, List.of("id", "ordinal", "pid", "at", "batch"), owners,
                (writer, owner) -> writer.writeInt64(owner.id())
                        .writeInt64(owner.ordinal())
                        .writeInt64(owner.pid())
                        .writeInt64(owner.at().toEpochMilli())
                        .writeInt64(owner.batch()));
    }

    private void insertFirsts(long batch, String table, List<FirstRow> firsts) {
        insertRows(batch, table, List.of("id", "pid", "at"), firsts,
                (writer, first) -> writer.writeInt64(first.id()).writeInt64(first.pid()).writeInt64(first.at().toEpochMilli()));
    }

    private void insertTotals(long batch, String table, List<TotalsRow> totals) {
        insertRows(batch, table, List.of("id", "unique_owners", "current_owners"), totals,
                (writer, row) -> writer.writeInt64(row.id()).writeInt64(row.uniqueOwners()).writeInt64(row.currentOwners()));
    }

    private <T> void insertRows(long batch, String table, List<String> columns, List<T> rows, BiConsumer<RowBinaryWriter, T> rowWriter) {
        if (rows.isEmpty()) {
            return;
        }
        RowBinaryWriter writer = new RowBinaryWriter();
        for (T row : rows) {
            rowWriter.accept(writer, row);
        }
        InsertSettings settings = new InsertSettings()
                .serverSetting("insert_deduplication_token", "batch-" + batch)
                .serverSetting("async_insert", "0");
        try {
            this.client.insert(table, columns, writer.toInputStream(), ClickHouseFormat.RowBinary, settings).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while inserting batch " + batch + " into " + table, exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Cannot insert batch " + batch + " into ClickHouse table " + table, exception.getCause());
        }
        this.afterInsert.accept(table);
    }

    private static void writeValue(RowBinaryWriter rows, EventPayload payload) {
        switch (payload) {
            case EventPayload.SkinPayload skin -> rows.writeInt8(VARIANT_INT64).writeInt64(skin.skinId());
            case EventPayload.CapePayload cape -> {
                if (cape.capeId() == null) {
                    rows.writeInt8(VARIANT_NULL);
                } else {
                    rows.writeInt8(VARIANT_INT64).writeInt64(cape.capeId());
                }
            }
            case EventPayload.NamePayload name -> rows.writeInt8(VARIANT_STRING).writeString(name.name());
        }
    }

    private static boolean tryLock(Connection lock) throws SQLException {
        try (PreparedStatement statement = lock.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                return result.next() && result.getBoolean(1);
            }
        }
    }

    private static void unlock(Connection lock) {
        try (PreparedStatement statement = lock.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            statement.setLong(1, ADVISORY_LOCK_KEY);
            statement.execute();
        } catch (SQLException exception) {
            // Closing the connection releases the lock anyway.
            LOGGER.warn("Could not release the relay lock explicitly", exception);
        }
    }

    @FunctionalInterface
    interface LockConnectionFactory {
        Connection open() throws SQLException;
    }
}
