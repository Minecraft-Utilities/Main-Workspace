package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import com.clickhouse.client.api.query.QuerySettings;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The ClickHouse side of the reconciliation: aggregates over id ranges, computed inside ClickHouse
 * so no row travels to the JVM. Every query has the long-query timeout, because a range of a
 * popular cosmetic can take seconds.
 */
@Repository
public class ReconciliationRepository {
    private static final String METRIC_NAME = "reconciliation";

    private final Client client;
    private final long queryTimeoutMillis;

    public ReconciliationRepository(Client client, @Value("${mc-utils.clickhouse.long-query-timeout-ms}") long queryTimeoutMillis) {
        this.client = client;
        this.queryTimeoutMillis = queryTimeoutMillis;
    }

    /**
     * @param owners   the sum of the counts of the bucket's ids
     * @param weighted the sum of {@code id * count}, which catches a count moving from one id of the
     *                 bucket to another, where {@code owners} alone would not change
     */
    public record Aggregate(long owners, long weighted) {}

    /**
     * @param expected the highest ordinal in the owners table
     * @param actual   the sum of the totals table's unique owners
     */
    public record UniqueMismatch(long id, long expected, long actual) {}

    /**
     * The highest id the family's totals or owners hold, or 0 if there is none. Both are read in key
     * order, so it stops after one granule.
     */
    public long highestId(CosmeticFamily family) {
        long totals = highest(family.totalsTable());
        long owners = highest(family.ownersTable());
        return Math.max(totals, owners);
    }

    /**
     * Current owners of the ids in {@code [from, from + size)}, summed per bucket of {@code width}
     * ids. Buckets with no owners are absent, like in the Postgres counterpart.
     *
     * @return the aggregate per bucket index, counted from {@code from}
     */
    public Map<Long, Aggregate> currentOwners(CosmeticFamily family, long from, long size, long width) {
        Map<Long, Aggregate> buckets = new HashMap<>();
        query("""
                SELECT intDiv(id - {from:UInt64}, {width:UInt64}) AS bucket,
                       sum(current_owners) AS owners, sum(toInt64(id) * current_owners) AS weighted
                FROM %s WHERE id >= {from:UInt64} AND id < {to:UInt64}
                GROUP BY bucket HAVING owners != 0 OR weighted != 0
                """.formatted(family.totalsTable()),
                Map.of("from", from, "to", from + size, "width", width))
                .forEach((row) -> buckets.put(row.getLong("bucket"), new Aggregate(row.getLong("owners"), row.getLong("weighted"))));
        return buckets;
    }

    /**
     * How many ids in {@code [from, to)} have a different highest ordinal in the owners table than
     * unique owners in the totals table. An id missing from one side counts as zero.
     */
    public long countUniqueMismatches(CosmeticFamily family, long from, long to) {
        return query("SELECT count() AS mismatches FROM (" + uniqueMismatchSql(family) + ")",
                Map.of("from", from, "to", to)).getFirst().getLong("mismatches");
    }

    public List<UniqueMismatch> sampleUniqueMismatches(CosmeticFamily family, long from, long to, int limit) {
        return query(uniqueMismatchSql(family) + " ORDER BY id LIMIT {limit:UInt32}",
                Map.of("from", from, "to", to, "limit", limit)).stream()
                .map((row) -> new UniqueMismatch(row.getLong("id"), row.getLong("expected"), row.getLong("actual")))
                .toList();
    }

    private static String uniqueMismatchSql(CosmeticFamily family) {
        return """
                SELECT id, owners.highest AS expected, totals.unique_total AS actual
                FROM (SELECT id, max(ordinal) AS highest FROM %s WHERE id >= {from:UInt64} AND id < {to:UInt64} GROUP BY id) AS owners
                FULL JOIN (SELECT id, sum(unique_owners) AS unique_total FROM %s WHERE id >= {from:UInt64} AND id < {to:UInt64} GROUP BY id) AS totals
                USING (id)
                WHERE expected != actual
                """.formatted(family.ownersTable(), family.totalsTable());
    }

    private long highest(String table) {
        return query("SELECT id FROM " + table + " ORDER BY id DESC LIMIT 1", Map.of()).stream()
                .findFirst().map((row) -> row.getLong("id")).orElse(0L);
    }

    private List<GenericRecord> query(String sql, Map<String, Object> parameters) {
        QuerySettings settings = new QuerySettings();
        settings.setNetworkTimeout(this.queryTimeoutMillis, ChronoUnit.MILLIS);
        return ClickHouseQueryTimer.time(METRIC_NAME, () -> this.client.queryAll(sql, parameters, settings));
    }
}
