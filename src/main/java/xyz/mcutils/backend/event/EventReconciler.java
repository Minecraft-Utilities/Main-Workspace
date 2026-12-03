package xyz.mcutils.backend.event;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.ReconciliationRepository;
import xyz.mcutils.backend.repository.clickhouse.ReconciliationRepository.Aggregate;
import xyz.mcutils.backend.repository.clickhouse.ReconciliationRepository.UniqueMismatch;

import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

/**
 * Checks that ClickHouse still agrees with Postgres about who owns what. It only reports; fixing a
 * drift is a decision for a person.
 *
 * <p>The id space is cut into chunks and each chunk is compared as aggregates computed inside each
 * database: the number of current owners and the sum of {@code id * owners} per bucket of ids. Only a
 * bucket that disagrees is split into smaller buckets and compared again, down to single ids, so a
 * healthy store costs a few aggregate queries per chunk and no row reaches the JVM.
 *
 * <p>Every comparison is its own short step under the {@link RelayLock}, never one hold over the
 * whole run. A step first lets the relay finish a batch a crash left half-sent, so the rows still in
 * the outbox are exactly those ClickHouse has not seen, then reads Postgres in one
 * {@code REPEATABLE READ} snapshot: the current owners in {@code players}, which include every
 * committed change, and the deltas of the unclaimed outbox rows. ClickHouse plus those pending deltas
 * must equal {@code players}. Each step is consistent on its own, so a drift found in one is real
 * even though the relay ran between steps.
 */
@Component
public class EventReconciler {
    static final int MAX_SAMPLE = 20;
    static final int FANOUT = 100;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final ReconciliationRepository clickHouse;
    private final EventRelay relay;
    private final RelayLock lock;
    private final long chunkSize;
    private final Duration lockWait;

    @Autowired
    public EventReconciler(
            JdbcTemplate jdbc,
            PlatformTransactionManager transactionManager,
            ReconciliationRepository clickHouse,
            EventRelay relay,
            RelayLock lock,
            @Value("${mc-utils.event-reconcile.chunk-size}") long chunkSize,
            @Value("${mc-utils.event-reconcile.lock-wait-ms}") long lockWaitMillis
    ) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.clickHouse = clickHouse;
        this.relay = relay;
        this.lock = lock;
        this.chunkSize = chunkSize;
        this.lockWait = Duration.ofMillis(lockWaitMillis);
    }

    public enum Check {
        /**
         * Players wearing a skin, including pending outbox deltas, against the sum of
         * {@code skin_totals.current_owners}.
         */
        SKIN_CURRENT_OWNERS,
        /**
         * Players wearing a cape, including pending outbox deltas, against the sum of
         * {@code cape_totals.current_owners}.
         */
        CAPE_CURRENT_OWNERS,
        /**
         * The highest ordinal in {@code skin_owners} against the sum of {@code skin_totals.unique_owners}.
         */
        SKIN_UNIQUE_OWNERS,
        /**
         * The highest ordinal in {@code cape_owners} against the sum of {@code cape_totals.unique_owners}.
         */
        CAPE_UNIQUE_OWNERS;

        static Check currentOwners(CosmeticFamily family) {
            return family == CosmeticFamily.SKIN ? SKIN_CURRENT_OWNERS : CAPE_CURRENT_OWNERS;
        }

        static Check uniqueOwners(CosmeticFamily family) {
            return family == CosmeticFamily.SKIN ? SKIN_UNIQUE_OWNERS : CAPE_UNIQUE_OWNERS;
        }
    }

    /**
     * @param expected what Postgres says
     * @param actual   what ClickHouse says, with the pending outbox deltas applied for the current owners
     */
    public record Mismatch(Check check, long id, long expected, long actual) {}

    /**
     * @param counts   the exact number of mismatching ids per check
     * @param examples at most {@value #MAX_SAMPLE} of them, enough to start an investigation
     */
    public record Report(Map<Check, Long> counts, List<Mismatch> examples) {
        public long total() {
            return this.counts.values().stream().mapToLong(Long::longValue).sum();
        }
    }

    /**
     * @return the findings, or empty if the lock stayed taken for longer than the wait and the run
     * was abandoned
     */
    public Optional<Report> reconcile() throws SQLException {
        Tally tally = new Tally();
        for (CosmeticFamily family : CosmeticFamily.values()) {
            long highestId = Math.max(this.clickHouse.highestId(family), highestPlayerId(family));
            for (long from = 0; from <= highestId; from += this.chunkSize) {
                if (!compareCurrentOwners(family, from, this.chunkSize, tally)
                        || !compareUniqueOwners(family, from, from + this.chunkSize, tally)) {
                    return Optional.empty();
                }
            }
        }
        return Optional.of(tally.report());
    }

    /**
     * Compares the buckets of the range, then recurses into the ones that differ.
     *
     * @return false if the lock could not be taken
     */
    private boolean compareCurrentOwners(CosmeticFamily family, long from, long size, Tally tally) throws SQLException {
        long width = Math.max(1, Math.ceilDiv(size, FANOUT));
        Optional<List<BucketMismatch>> mismatches = this.lock.runLocked(this.lockWait, (connection) -> {
            this.relay.finishClaimedBatch(connection);
            return this.snapshot.execute((status) -> differingBuckets(family, from, size, width));
        });
        if (mismatches.isEmpty()) {
            return false;
        }
        for (BucketMismatch mismatch : mismatches.get()) {
            long bucketFrom = from + mismatch.bucket() * width;
            if (width == 1) {
                tally.add(new Mismatch(Check.currentOwners(family), bucketFrom, mismatch.expected().owners(), mismatch.actual().owners()));
            } else if (!compareCurrentOwners(family, bucketFrom, width, tally)) {
                return false;
            }
        }
        return true;
    }

    private boolean compareUniqueOwners(CosmeticFamily family, long from, long to, Tally tally) throws SQLException {
        Optional<List<UniqueMismatch>> mismatches = this.lock.runLocked(this.lockWait, (connection) -> {
            this.relay.finishClaimedBatch(connection);
            long count = this.clickHouse.countUniqueMismatches(family, from, to);
            tally.addCount(Check.uniqueOwners(family), count);
            return count == 0 || tally.isSampleFull()
                    ? List.<UniqueMismatch>of()
                    : this.clickHouse.sampleUniqueMismatches(family, from, to, MAX_SAMPLE);
        });
        if (mismatches.isEmpty()) {
            return false;
        }
        mismatches.get().forEach((mismatch) -> tally.addExample(
                new Mismatch(Check.uniqueOwners(family), mismatch.id(), mismatch.expected(), mismatch.actual())));
        return true;
    }

    private List<BucketMismatch> differingBuckets(CosmeticFamily family, long from, long size, long width) {
        Map<Long, Aggregate> expected = playersAggregates(family, from, size, width);
        Map<Long, Aggregate> actual = new HashMap<>(this.clickHouse.currentOwners(family, from, size, width));
        pendingAggregates(family, from, size, width).forEach((bucket, delta) -> actual.merge(bucket, delta, EventReconciler::add));

        Set<Long> buckets = new TreeSet<>(expected.keySet());
        buckets.addAll(actual.keySet());
        List<BucketMismatch> mismatches = new ArrayList<>();
        for (long bucket : buckets) {
            Aggregate expectedAggregate = expected.getOrDefault(bucket, ZERO);
            Aggregate actualAggregate = actual.getOrDefault(bucket, ZERO);
            if (!expectedAggregate.equals(actualAggregate)) {
                mismatches.add(new BucketMismatch(bucket, expectedAggregate, actualAggregate));
            }
        }
        return mismatches;
    }

    private Map<Long, Aggregate> playersAggregates(CosmeticFamily family, long from, long size, long width) {
        String column = column(family);
        Map<Long, Aggregate> buckets = new HashMap<>();
        this.jdbc.query("SELECT (" + column + " - ?) / ? AS bucket, count(*) AS owners, sum(" + column + ") AS weighted FROM players "
                        + "WHERE " + column + " >= ? AND " + column + " < ? GROUP BY 1",
                (resultSet) -> {
                    buckets.put(resultSet.getLong("bucket"), new Aggregate(resultSet.getLong("owners"), resultSet.getLong("weighted")));
                }, from, width, from, from + size);
        return buckets;
    }

    /**
     * What the outbox rows still waiting would add to the ClickHouse counts once relayed: +1 for the
     * new cosmetic, -1 for the previous one, the same arithmetic the relay applies. Claimed rows are
     * not pending: the step finished that batch before reading.
     */
    private Map<Long, Aggregate> pendingAggregates(CosmeticFamily family, long from, long size, long width) {
        EventKind kind = family == CosmeticFamily.SKIN ? EventKind.SKIN : EventKind.CAPE;
        String idKey = family == CosmeticFamily.SKIN ? "skinId" : "capeId";
        String previousKey = family == CosmeticFamily.SKIN ? "previousSkinId" : "previousCapeId";
        Map<Long, Aggregate> buckets = new HashMap<>();
        this.jdbc.query("""
                SELECT (id - ?) / ? AS bucket, sum(delta) AS owners, sum(delta * id) AS weighted FROM (
                    SELECT (payload ->> ?)::bigint AS id, 1 AS delta FROM event_outbox WHERE kind = ? AND batch IS NULL
                    UNION ALL
                    SELECT (payload ->> ?)::bigint, -1 FROM event_outbox WHERE kind = ? AND batch IS NULL
                ) AS pending
                WHERE id >= ? AND id < ?
                GROUP BY 1
                """, (resultSet) -> {
            buckets.put(resultSet.getLong("bucket"), new Aggregate(resultSet.getLong("owners"), resultSet.getLong("weighted")));
        }, from, width, idKey, kind.code(), previousKey, kind.code(), from, from + size);
        return buckets;
    }

    private long highestPlayerId(CosmeticFamily family) {
        Long highest = this.jdbc.queryForObject("SELECT max(" + column(family) + ") FROM players", Long.class);
        return highest == null ? 0 : highest;
    }

    private static String column(CosmeticFamily family) {
        return family == CosmeticFamily.SKIN ? "skin_id" : "cape_id";
    }

    private static final Aggregate ZERO = new Aggregate(0, 0);

    private static Aggregate add(Aggregate left, Aggregate right) {
        return new Aggregate(left.owners() + right.owners(), left.weighted() + right.weighted());
    }

    private record BucketMismatch(long bucket, Aggregate expected, Aggregate actual) {}

    /**
     * Collects the findings of one run in constant space: exact counts and a capped list of examples.
     */
    private static final class Tally {
        private final Map<Check, Long> counts = new EnumMap<>(Check.class);
        private final List<Mismatch> examples = new ArrayList<>();

        Tally() {
            for (Check check : Check.values()) {
                this.counts.put(check, 0L);
            }
        }

        void add(Mismatch mismatch) {
            this.counts.merge(mismatch.check(), 1L, Long::sum);
            addExample(mismatch);
        }

        void addCount(Check check, long count) {
            this.counts.merge(check, count, Long::sum);
        }

        void addExample(Mismatch mismatch) {
            if (!isSampleFull()) {
                this.examples.add(mismatch);
            }
        }

        boolean isSampleFull() {
            return this.examples.size() >= MAX_SAMPLE;
        }

        Report report() {
            return new Report(Map.copyOf(this.counts), List.copyOf(this.examples));
        }
    }
}
