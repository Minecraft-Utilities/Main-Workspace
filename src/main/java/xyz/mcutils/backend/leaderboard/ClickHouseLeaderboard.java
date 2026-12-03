package xyz.mcutils.backend.leaderboard;

import com.clickhouse.client.api.Client;
import xyz.mcutils.backend.common.clickhouse.ClickHouseQueryTimer;

import java.util.List;
import java.util.Map;

/**
 * A leaderboard served from a ranking snapshot table of {@code (rank, id, value)} rows that a
 * refreshable materialized view rebuilds, so every read is a range over {@code rank} and nothing is
 * sorted at request time.
 *
 * <p>The table name is a trusted constant spliced into the SQL, never request input.
 */
public abstract class ClickHouseLeaderboard implements Leaderboard<Long> {
    private final String key;
    private final Client client;
    private final String pageSql;
    private final String countSql;

    protected ClickHouseLeaderboard(Client client, String key, String table) {
        this.client = client;
        this.key = key;
        this.pageSql = "SELECT id, value FROM " + table + " WHERE rank BETWEEN {from:UInt64} AND {to:UInt64} ORDER BY rank";
        // Ranks are dense from 1, so the cap bounds the scan to a key range of at most cap rows.
        this.countSql = "SELECT max(rank) AS total FROM " + table + " WHERE rank <= {cap:UInt32}";
    }

    @Override
    public String key() {
        return this.key;
    }

    @Override
    public List<Ranked<Long>> page(int limit, int offset) {
        long from = (long) offset + 1;
        long to = (long) offset + limit;
        return ClickHouseQueryTimer.time("leaderboard", () -> this.client.queryAll(this.pageSql, Map.of("from", from, "to", to))).stream()
                .map((row) -> new Ranked<>(row.getLong("id"), row.getLong("value")))
                .toList();
    }

    @Override
    public long count(int cap) {
        return ClickHouseQueryTimer.time("leaderboard", () -> this.client.queryAll(this.countSql, Map.of("cap", cap)))
                .getFirst().getLong("total");
    }
}
