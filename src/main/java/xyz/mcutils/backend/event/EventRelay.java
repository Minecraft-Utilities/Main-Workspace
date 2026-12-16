package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.insert.InsertSettings;
import com.clickhouse.data.ClickHouseFormat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.common.clickhouse.RowBinaryWriter;
import xyz.mcutils.backend.event.RelayBatchBuilder.FirstRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.HeadRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerLookup;
import xyz.mcutils.backend.event.RelayBatchBuilder.OwnerRow;
import xyz.mcutils.backend.event.RelayBatchBuilder.RelayRows;
import xyz.mcutils.backend.event.RelayBatchBuilder.TotalsRow;
import xyz.mcutils.backend.metric.impl.event.EventStoreMetrics;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.OwnerPair;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.StoredPosition;
import xyz.mcutils.backend.repository.postgres.PlayerHistoryRepository;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.ApplyOutcome;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Moves the outbox into ClickHouse, one claimed batch at a time. A batch is sent under a dedup
 * token derived from its number, so a batch that was inserted but not yet deleted is dropped by
 * ClickHouse when the retry sends the same rows again. The derived tables are computed by
 * {@link RelayBatchBuilder} and written in the same batch. Once a batch is in ClickHouse its ranking
 * deltas go to Redis under a per-batch marker. Both read models commit with the outbox deletion
 * in Postgres. Failure before that commit leaves the same claim available for replay.
 *
 * <p>Only one relay may run at a time, enforced by {@link RelayLock}.
 */
@Component
public class EventRelay {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventRelay.class);
    private static final List<String> EVENT_COLUMNS = List.of("id", "pid", "kind", "value", "at", "batch");
    private static final List<String> OWNER_COLUMNS = List.of("id", "ordinal", "pid", "at", "batch");
    private static final List<String> HEAD_COLUMNS = List.of("id", "batch", "ordinal");
    private static final List<String> FIRST_COLUMNS = List.of("id", "pid", "at");
    private static final List<String> TOTALS_COLUMNS = List.of("id", "unique_owners", "current_owners");

    // Variant discriminators follow the alphabetical order of the type names in Variant(Int64, String).
    private static final int VARIANT_INT64 = 0;
    private static final int VARIANT_STRING = 1;
    private static final int VARIANT_NULL = 255;

    private final EventOutboxRepository outbox;
    private final RelayStateRepository state;
    private final Client client;
    private final int batchSize;
    private final int minBatchSize;
    private final long maxAgeSeconds;
    private final long insertTimeoutMillis;
    private final RelayLock lock;
    private final EventStoreMetrics metrics;
    private final RankingRepository rankings;
    private final RankingRebuilder rankingRebuilder;
	private final PlayerHistoryRepository histories;
	private final CosmeticReadRepository cosmetics;
    private volatile boolean positionChecked;

    @Autowired
    public EventRelay(
            EventOutboxRepository outbox,
            RelayStateRepository state,
            Client client,
            @Value("${mc-utils.event-relay.batch-size}") int batchSize,
            @Value("${mc-utils.event-relay.min-batch-size}") int minBatchSize,
            @Value("${mc-utils.event-relay.max-age-seconds}") long maxAgeSeconds,
            @Value("${mc-utils.clickhouse.long-query-timeout-ms}") long insertTimeoutMillis,
            RelayLock lock,
            EventStoreMetrics metrics,
            RankingRepository rankings,
			RankingRebuilder rankingRebuilder,
			PlayerHistoryRepository histories,
			CosmeticReadRepository cosmetics
    ) {
        this.outbox = outbox;
        this.state = state;
        this.client = client;
        this.batchSize = batchSize;
        this.minBatchSize = minBatchSize;
        this.maxAgeSeconds = maxAgeSeconds;
        this.insertTimeoutMillis = insertTimeoutMillis;
        this.lock = lock;
        this.metrics = metrics;
        this.rankings = rankings;
		this.rankingRebuilder = rankingRebuilder;
		this.histories = histories;
		this.cosmetics = cosmetics;
    }

    /**
     * Relays batches until the outbox is drained, a batch comes back short, or {@code running}
     * turns false. Every drain writes a part per ClickHouse table, so it only starts once the outbox
     * holds the minimum batch size or its oldest event has waited the maximum age. That check runs on
     * the pooled connections, so an idle relay never opens the lock connection.
     *
     * @return true if at least one batch was relayed, false if the outbox wasn't due, was empty, or
     * another relay holds the lock
     */
    public boolean relay(BooleanSupplier running) throws SQLException {
        if (!this.outbox.isDrainDue(this.minBatchSize, this.maxAgeSeconds)) {
            return false;
        }
        try {
            return this.lock.runLocked((connection) -> relayBatches(connection, running)).orElse(false);
        } catch (SQLException | RuntimeException exception) {
            this.metrics.recordRelayFailure();
            throw exception;
        }
    }

	long snapshotBoundary(Connection connection) throws SQLException {
		// Summing tables cannot filter a partial batch back out. Finish the exact claim
		// before taking the maximum batch and advancing the Postgres sequences.
		OptionalLong pending = outbox.claimedBatch();
		if (pending.isPresent()) {
			relayBatch(connection, pending.getAsLong());
		}
		return verifyStoredPosition().maxBatch();
	}

	void catchUp() throws SQLException {
		lock.runLocked(connection -> relayBatches(connection, () -> true));
	}

    private boolean relayBatches(Connection lockConnection, BooleanSupplier running) throws SQLException {
		if (!positionChecked) {
			verifyStoredPosition();
		}
        boolean relayed = false;
        while (running.getAsBoolean()) {
            OptionalLong claimed = this.outbox.claimBatch(this.batchSize);
            if (claimed.isEmpty()) {
                break;
            }
            int events = relayBatch(lockConnection, claimed.getAsLong());
            relayed = true;
            if (events < this.batchSize) {
                break;
            }
        }
        return relayed;
    }

    private int relayBatch(Connection lockConnection, long batch) throws SQLException {
        long start = System.nanoTime();
        List<StoredEvent> events = this.outbox.readBatch(batch);
        RelayRows rows = RelayBatchBuilder.build(batch, events,
                lookup(CosmeticFamily.SKIN, batch, skinPairs(events)),
                lookup(CosmeticFamily.CAPE, batch, capePairs(events)));
        insert(lockConnection, batch, events, rows);
		requireLock(lockConnection, batch);
		updateRankings(lockConnection, batch, rows);
		this.outbox.commitBatch(() -> {
			this.histories.apply(batch, events);
			this.cosmetics.apply(batch, CosmeticFamily.SKIN, rows.skins());
			this.cosmetics.apply(batch, CosmeticFamily.CAPE, rows.capes());
			this.outbox.deleteBatch(batch);
			requireLock(lockConnection, batch);
		});
        double seconds = (System.nanoTime() - start) / 1_000_000_000.0;
        this.metrics.recordBatch(events.size(), seconds);
        LOGGER.debug("Relayed batch {} with {} events in {} s", batch, events.size(), seconds);
        return events.size();
    }

	private void requireLock(Connection connection, long batch) {
		try {
			if (!lock.isHeld(connection)) {
				throw new IllegalStateException("Lost the relay lock during batch " + batch);
			}
		} catch (SQLException exception) {
			throw new IllegalStateException("Cannot verify the relay lock during batch " + batch, exception);
		}
	}

    /**
     * Applies the batch to the Redis rankings. When Redis has no sentinel the batch is not applied and
     * the rankings are rebuilt instead, right here: the batch is fully in ClickHouse and no later batch
     * is, so the rebuild holds exactly the batches up to this one, however many replays led here.
     */
    private void updateRankings(Connection lockConnection, long batch, RelayRows rows) throws SQLException {
        ApplyOutcome outcome = this.rankings.apply(batch, RankingDeltas.from(rows));
        if (outcome == ApplyOutcome.NOT_BUILT) {
            LOGGER.warn("The Redis rankings are missing, rebuilding them from ClickHouse after batch {}", batch);
            this.rankingRebuilder.rebuild(batch, () -> this.lock.isHeld(lockConnection));
        }
    }

    /**
     * Postgres is the source of truth for both counters, so when ClickHouse is ahead of them (a
     * restored or reset database) they are moved past what ClickHouse holds, before anything is
     * claimed. Without it a reused batch number would be dropped as a duplicate by the dedup token
     * and a reused event id would be stored twice. Runs once per process, because only a restore
     * can put the counters behind and a restore restarts the app.
     */
	private StoredPosition verifyStoredPosition() {
        StoredPosition position = this.state.storedPosition();
        int advanced = this.outbox.advanceSequencesPast(position.maxEventId(), position.maxBatch());
        if (advanced > 0) {
            LOGGER.warn("Postgres was behind ClickHouse (highest event {}, batch {}), moved {} sequence(s) past it",
                    position.maxEventId(), position.maxBatch(), advanced);
        }
        this.positionChecked = true;
		return position;
    }

    private OwnerLookup lookup(CosmeticFamily family, long batch, Set<OwnerPair> pairs) {
        if (pairs.isEmpty()) {
            return OwnerLookup.EMPTY;
        }
        Set<Long> ids = new HashSet<>();
        pairs.forEach((pair) -> ids.add(pair.id()));
        return new OwnerLookup(this.state.existingPairs(family, batch, pairs), this.state.highestOrdinals(family, batch, ids));
    }

    private static Set<OwnerPair> skinPairs(List<StoredEvent> events) {
        Set<OwnerPair> pairs = new HashSet<>();
        for (StoredEvent event : events) {
            if (event.payload() instanceof EventPayload.SkinPayload skin) {
                pairs.add(new OwnerPair(skin.skinId(), event.pid()));
            }
        }
        return pairs;
    }

    private static Set<OwnerPair> capePairs(List<StoredEvent> events) {
        Set<OwnerPair> pairs = new HashSet<>();
        for (StoredEvent event : events) {
            if (event.payload() instanceof EventPayload.CapePayload cape && cape.capeId() != null) {
                pairs.add(new OwnerPair(cape.capeId(), event.pid()));
            }
        }
        return pairs;
    }

    /**
     * Every ClickHouse write of a batch happens here. The owners go before the totals so a reader
     * that sees the totals of batch N also sees the owner rows behind them. The order is not what
     * makes a retry exact: every lookup filters {@code batch < N}, so rows of a half-written
     * attempt are never read by the retry, and the dedup token drops the tables it already holds.
     */
    private void insert(Connection lockConnection, long batch, List<StoredEvent> events, RelayRows rows) throws SQLException {
        BatchInsert insert = new BatchInsert(lockConnection, batch);
        insert.rows("events", EVENT_COLUMNS, events, (writer, event) -> {
            writer.writeInt64(event.id())
                    .writeInt64(event.pid())
                    .writeInt8(event.payload().kind().code());
            writeValue(writer, event.payload());
            writer.writeInt64(event.at().toEpochMilli()).writeInt64(batch);
        });
        insert.rows("skin_equips_window", List.of("skin_id", "pid", "at"), rows.equips(),
                (writer, equip) -> writer.writeInt64(equip.skinId()).writeInt64(equip.pid()).writeInt64(equip.at().toEpochMilli()));
        insert.rows("player_name_changes", List.of("pid", "changes"), rows.nameChanges(),
                (writer, change) -> writer.writeInt64(change.pid()).writeInt64(change.changes()));

        insert.owners(CosmeticFamily.SKIN, rows.skins().owners());
        insert.owners(CosmeticFamily.CAPE, rows.capes().owners());
        insert.heads(CosmeticFamily.SKIN, rows.skins().heads());
        insert.heads(CosmeticFamily.CAPE, rows.capes().heads());
        insert.firsts(CosmeticFamily.SKIN, rows.skins().firsts());
        insert.firsts(CosmeticFamily.CAPE, rows.capes().firsts());
        insert.rows("stats_minutely", List.of("minute", "players", "skins", "capes", "name_changes"), rows.minutes(),
                (writer, minute) -> writer.writeInt32((int) minute.minuteEpochSeconds())
                        .writeInt64(minute.players())
                        .writeInt64(minute.skins())
                        .writeInt64(minute.capes())
                        .writeInt64(minute.nameChanges()));
        insert.rows("stats_totals", List.of("players", "skins", "capes", "name_changes"), rows.statsTotals(),
                (writer, totals) -> writer.writeInt64(totals.players())
                        .writeInt64(totals.skins())
                        .writeInt64(totals.capes())
                        .writeInt64(totals.nameChanges()));

        insert.totals(CosmeticFamily.SKIN, rows.skins().totals());
        insert.totals(CosmeticFamily.CAPE, rows.capes().totals());
    }

    /**
     * Sends one table's rows of a batch. Overridden by tests to fail between two inserts, the one
     * crash window the dedup token has to cover.
     */
    void send(long batch, String table, List<String> columns, RowBinaryWriter body) {
        InsertSettings settings = new InsertSettings()
                .serverSetting("insert_deduplication_token", "batch-" + batch)
                .serverSetting("async_insert", "0");
        settings.setNetworkTimeout(this.insertTimeoutMillis, ChronoUnit.MILLIS);
        try {
            this.client.insert(table, columns, (output) -> body.writeTo(output), ClickHouseFormat.RowBinary, settings).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while inserting batch " + batch + " into " + table, exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException("Cannot insert batch " + batch + " into ClickHouse table " + table, exception.getCause());
        }
    }

    private static void writeValue(RowBinaryWriter writer, EventPayload payload) {
        switch (payload) {
            case EventPayload.SkinPayload skin -> writer.writeInt8(VARIANT_INT64).writeInt64(skin.skinId());
            case EventPayload.CapePayload cape -> {
                if (cape.capeId() == null) {
                    writer.writeInt8(VARIANT_NULL);
                } else {
                    writer.writeInt8(VARIANT_INT64).writeInt64(cape.capeId());
                }
            }
            case EventPayload.NamePayload name -> writer.writeInt8(VARIANT_STRING).writeString(name.name());
        }
    }

    /**
     * The inserts of one batch. Each one first checks that the session behind the lock connection
     * still holds the lock, because a batch takes several round trips and the lock can be lost
     * between them.
     */
    private final class BatchInsert {
        private final Connection lockConnection;
        private final long batch;

        BatchInsert(Connection lockConnection, long batch) {
            this.lockConnection = lockConnection;
            this.batch = batch;
        }

        <T> void rows(String table, List<String> columns, List<T> rows, BiConsumer<RowBinaryWriter, T> rowWriter) throws SQLException {
            if (rows.isEmpty()) {
                return;
            }
            RowBinaryWriter writer = new RowBinaryWriter();
            for (T row : rows) {
                rowWriter.accept(writer, row);
            }
			requireLock(this.lockConnection, this.batch);
            send(this.batch, table, columns, writer);
        }

        void owners(CosmeticFamily family, List<OwnerRow> owners) throws SQLException {
            rows(family.ownersTable(), OWNER_COLUMNS, owners,
                    (writer, owner) -> writer.writeInt64(owner.id())
                            .writeInt64(owner.ordinal())
                            .writeInt64(owner.pid())
                            .writeInt64(owner.at().toEpochMilli())
                            .writeInt64(owner.batch()));
        }

        void heads(CosmeticFamily family, List<HeadRow> heads) throws SQLException {
            rows(family.headsTable(), HEAD_COLUMNS, heads,
                    (writer, head) -> writer.writeInt64(head.id()).writeInt64(head.batch()).writeInt64(head.ordinal()));
        }

        void firsts(CosmeticFamily family, List<FirstRow> firsts) throws SQLException {
            rows(family.firstsTable(), FIRST_COLUMNS, firsts,
                    (writer, first) -> writer.writeInt64(first.id()).writeInt64(first.pid()).writeInt64(first.at().toEpochMilli()));
        }

        void totals(CosmeticFamily family, List<TotalsRow> totals) throws SQLException {
            rows(family.totalsTable(), TOTALS_COLUMNS, totals,
                    (writer, row) -> writer.writeInt64(row.id()).writeInt64(row.uniqueOwners()).writeInt64(row.currentOwners()));
        }
    }
}
