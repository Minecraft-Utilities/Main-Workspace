package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Checks that ClickHouse still agrees with Postgres about who owns what. It only reports; fixing a
 * drift is a decision for a person.
 *
 * <p>It holds the {@link RelayLock}, so no batch moves between reading the outbox and reading
 * ClickHouse. Postgres is read in one {@code REPEATABLE READ} snapshot: the current owners per
 * cosmetic in {@code players}, which already include every committed change, and the deltas of the
 * rows still in the outbox. ClickHouse plus those pending deltas must equal {@code players}. A
 * batch that ClickHouse already holds but whose outbox rows are not yet deleted (a relay that died
 * between the two) is counted twice, so a mismatch right after such a crash disappears on the next
 * relay run.
 */
@Component
public class EventReconciler {
    static final int MAX_SAMPLE = 20;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate snapshot;
    private final Client client;
    private final RelayLock lock;

    public EventReconciler(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, Client client, RelayLock lock) {
        this.jdbc = jdbc;
        this.snapshot = new TransactionTemplate(transactionManager);
        this.snapshot.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        this.snapshot.setReadOnly(true);
        this.client = client;
        this.lock = lock;
    }

    public enum Check {
        /** Players wearing a skin, including pending outbox deltas, against the sum of {@code skin_totals.current_owners}. */
        SKIN_CURRENT_OWNERS,
        /** The same for capes. */
        CAPE_CURRENT_OWNERS,
        /** The sum of {@code skin_totals.unique_owners} against the highest ordinal in {@code skin_owners}. */
        SKIN_UNIQUE_OWNERS,
        /** The same for capes. */
        CAPE_UNIQUE_OWNERS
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
     * @return the findings, or empty if the relay holds the lock and the run was skipped
     */
    public Optional<Report> reconcile() throws SQLException {
        return this.lock.runLocked((connection) -> compare());
    }

    private Report compare() {
        Postgres postgres = this.snapshot.execute((status) -> new Postgres(
                currentOwners("skin_id", false),
                currentOwners("cape_id", true),
                pendingCurrentOwners(EventKind.SKIN, "skinId", "previousSkinId"),
                pendingCurrentOwners(EventKind.CAPE, "capeId", "previousCapeId")));

        Map<Check, Long> counts = new EnumMap<>(Check.class);
        List<Mismatch> examples = new ArrayList<>();
        Collector collector = new Collector(counts, examples);
        collector.compare(Check.SKIN_CURRENT_OWNERS, postgres.skinCurrent(), add(clickHouse(
                "SELECT id, sum(current_owners) AS value FROM skin_totals GROUP BY id"), postgres.skinPending()));
        collector.compare(Check.CAPE_CURRENT_OWNERS, postgres.capeCurrent(), add(clickHouse(
                "SELECT id, sum(current_owners) AS value FROM cape_totals GROUP BY id"), postgres.capePending()));
        collector.compare(Check.SKIN_UNIQUE_OWNERS, clickHouse("SELECT id, max(ordinal) AS value FROM skin_owners GROUP BY id"), clickHouse(
                "SELECT id, sum(unique_owners) AS value FROM skin_totals GROUP BY id"));
        collector.compare(Check.CAPE_UNIQUE_OWNERS, clickHouse("SELECT id, max(ordinal) AS value FROM cape_owners GROUP BY id"), clickHouse(
                "SELECT id, sum(unique_owners) AS value FROM cape_totals GROUP BY id"));
        for (Check check : Check.values()) {
            counts.putIfAbsent(check, 0L);
        }
        return new Report(counts, List.copyOf(examples));
    }

    private Map<Long, Long> currentOwners(String column, boolean nullable) {
        Map<Long, Long> owners = new HashMap<>();
        this.jdbc.query(
                "SELECT " + column + " AS id, count(*) AS owners FROM players " + (nullable ? "WHERE " + column + " IS NOT NULL " : "") + "GROUP BY " + column,
                (rows) -> {
                    owners.put(rows.getLong("id"), rows.getLong("owners"));
                });
        return owners;
    }

    /**
     * What the outbox rows still waiting would add to the ClickHouse counts once relayed: +1 for the
     * new cosmetic, -1 for the previous one, the same arithmetic the relay applies.
     */
    private Map<Long, Long> pendingCurrentOwners(EventKind kind, String idKey, String previousIdKey) {
        Map<Long, Long> deltas = new HashMap<>();
        this.jdbc.query("""
                SELECT id, sum(delta) AS delta FROM (
                    SELECT (payload ->> ?)::bigint AS id, 1 AS delta FROM event_outbox WHERE kind = ?
                    UNION ALL
                    SELECT (payload ->> ?)::bigint, -1 FROM event_outbox WHERE kind = ? AND payload ->> ? IS NOT NULL
                ) AS pending
                WHERE id IS NOT NULL
                GROUP BY id
                """, (rows) -> {
            deltas.put(rows.getLong("id"), rows.getLong("delta"));
        }, idKey, kind.code(), previousIdKey, kind.code(), previousIdKey);
        return deltas;
    }

    private Map<Long, Long> clickHouse(String sql) {
        Map<Long, Long> values = new HashMap<>();
        for (GenericRecord row : this.client.queryAll(sql)) {
            values.put(row.getLong("id"), row.getLong("value"));
        }
        return values;
    }

    private static Map<Long, Long> add(Map<Long, Long> left, Map<Long, Long> right) {
        Map<Long, Long> sum = new HashMap<>(left);
        right.forEach((id, value) -> sum.merge(id, value, Long::sum));
        return sum;
    }

    private record Postgres(Map<Long, Long> skinCurrent, Map<Long, Long> capeCurrent, Map<Long, Long> skinPending, Map<Long, Long> capePending) {}

    private record Collector(Map<Check, Long> counts, List<Mismatch> examples) {
        void compare(Check check, Map<Long, Long> expected, Map<Long, Long> actual) {
            Set<Long> ids = new HashSet<>(expected.keySet());
            ids.addAll(actual.keySet());
            for (long id : ids) {
                long expectedValue = expected.getOrDefault(id, 0L);
                long actualValue = actual.getOrDefault(id, 0L);
                if (expectedValue != actualValue) {
                    this.counts.merge(check, 1L, Long::sum);
                    if (this.examples.size() < MAX_SAMPLE) {
                        this.examples.add(new Mismatch(check, id, expectedValue, actualValue));
                    }
                }
            }
        }
    }
}
