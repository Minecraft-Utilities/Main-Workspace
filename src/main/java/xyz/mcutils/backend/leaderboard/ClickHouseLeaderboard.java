package xyz.mcutils.backend.leaderboard;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;

import java.util.List;
import java.util.Map;

/**
 * A leaderboard served from a ranking snapshot table of {@code (rank, id, value)} rows that a
 * refreshable materialized view rebuilds, so every read is a range over {@code rank} or a lookup
 * through the table's by-id projection and nothing is sorted at request time.
 *
 * <p>The table name is a trusted constant spliced into the SQL, never request input.
 */
public abstract class ClickHouseLeaderboard implements Leaderboard<Long> {
    private final String key;
    private final Client client;
    private final String pageSql;
    private final String totalSql;
    private final String valueSql;

    protected ClickHouseLeaderboard(Client client, String key, String table) {
        this.client = client;
        this.key = key;
        this.pageSql = "SELECT id, value FROM " + table + " WHERE rank BETWEEN {from:UInt64} AND {to:UInt64} ORDER BY rank";
        this.totalSql = "SELECT max(rank) AS total FROM " + table;
        this.valueSql = "SELECT value FROM " + table + " WHERE id = {id:UInt64}";
    }

    @Override
    public String key() {
        return this.key;
    }

    @Override
    public List<Ranked<Long>> page(int limit, int offset) {
        long from = (long) offset + 1;
        long to = (long) offset + limit;
        return this.client.queryAll(this.pageSql, Map.of("from", from, "to", to)).stream()
                .map((row) -> new Ranked<>(row.getLong("id"), row.getLong("value")))
                .toList();
    }

    @Override
    public long count(int cap) {
        return Math.min(this.client.queryAll(this.totalSql).getFirst().getLong("total"), cap);
    }

    @Override
    public long valueOf(Long id) {
        List<GenericRecord> rows = this.client.queryAll(this.valueSql, Map.of("id", id));
        return rows.isEmpty() ? 0L : rows.getFirst().getLong("value");
    }
}
