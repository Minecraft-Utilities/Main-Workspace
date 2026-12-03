package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.common.clickhouse.RowBinaryWriter;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.ExecutionException;
import java.util.function.BooleanSupplier;

/**
 * Moves the outbox into ClickHouse, one claimed batch at a time. A batch is sent under a dedup
 * token derived from its number, so a batch that was inserted but not yet deleted is dropped by
 * ClickHouse when the retry sends the same rows again.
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

    // Variant discriminators follow the alphabetical order of the type names in Variant(Int64, String).
    private static final int VARIANT_INT64 = 0;
    private static final int VARIANT_STRING = 1;
    private static final int VARIANT_NULL = 255;

    private final EventOutboxRepository repository;
    private final Client client;
    private final int batchSize;
    private final LockConnectionFactory lockConnections;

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
            insert(lock, batch, events);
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
     * Every ClickHouse write of a batch happens here, so derived tables can be inserted after
     * {@code events} under the same token.
     */
    private void insert(Connection lock, long batch, List<StoredEvent> events) throws SQLException {
        if (!lock.isValid(CONNECTION_CHECK_TIMEOUT_SECONDS)) {
            throw new IllegalStateException("Lost the relay lock connection before inserting batch " + batch);
        }
        insertEvents(batch, events);
    }

    private void insertEvents(long batch, List<StoredEvent> events) {
        RowBinaryWriter rows = new RowBinaryWriter();
        for (StoredEvent event : events) {
            rows.writeInt64(event.id())
                    .writeInt64(event.pid())
                    .writeInt8(event.payload().kind().code());
            writeValue(rows, event.payload());
            rows.writeInt64(event.at().toEpochMilli());
        }
        InsertSettings settings = new InsertSettings()
                .serverSetting("insert_deduplication_token", "batch-" + batch)
                .serverSetting("async_insert", "0");
        try {
            this.client.insert("events", EVENT_COLUMNS, rows.toInputStream(), ClickHouseFormat.RowBinary, settings).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while inserting batch " + batch, exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Cannot insert batch " + batch + " into ClickHouse", exception.getCause());
        }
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
