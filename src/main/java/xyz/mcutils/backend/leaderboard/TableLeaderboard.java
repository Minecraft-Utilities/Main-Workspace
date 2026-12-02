package xyz.mcutils.backend.leaderboard;

import org.springframework.jdbc.core.simple.JdbcClient;

import java.util.List;

/**
 * A leaderboard read straight from a table that already holds one row per ranked entity and the
 * value to rank by, so every query walks the leaderboard index in order instead of sorting.
 *
 * <p>The constructor arguments are trusted constants spliced into the SQL, never request input. The
 * predicate, when given, must repeat the predicate of the table's partial index verbatim: any
 * difference stops the planner from using that index and every page becomes a table scan.
 */
public abstract class TableLeaderboard<I> implements Leaderboard<I> {
    private final String key;
    private final JdbcClient jdbc;
    private final Class<I> idType;
    private final String pageSql;
    private final String countSql;
    private final String valueSql;

    /**
     * @param valueSelect the SQL expression whose result is reported as the entry's value, or null
     *                    to report {@code valueColumn} unchanged
     * @param predicate   only the rows that are ranked, or null when every row in the table is
     *                    ranked
     */
    protected TableLeaderboard(JdbcClient jdbc, String key, String table, String idColumn, String valueColumn, String valueSelect, String predicate, Class<I> idType) {
        this.jdbc = jdbc;
        this.key = key;
        this.idType = idType;
        /*
         * Ordering by the raw column keeps the leaderboard index usable for the walk. The reported
         * expression only appears in the result list, so a timestamp column can be ordered by raw
         * and reported as epoch millis without making the planner sort every page.
         */
        String reportedValue = valueSelect == null ? valueColumn : valueSelect;
        String where = predicate == null ? "" : " WHERE " + predicate;
        this.pageSql = "SELECT " + idColumn + " AS id, " + reportedValue + " AS value FROM " + table + where
                + " ORDER BY " + valueColumn + " DESC, " + idColumn + " LIMIT :limit OFFSET :offset";
        this.countSql = "SELECT COUNT(*) FROM (SELECT 1 FROM " + table + where + " LIMIT :cap) capped";
        this.valueSql = "SELECT " + reportedValue + " FROM " + table + " WHERE " + idColumn + " = :id";
    }

    @Override
    public String key() {
        return this.key;
    }

    @Override
    public List<Ranked<I>> page(int limit, int offset) {
        return this.jdbc.sql(this.pageSql)
                .param("limit", limit)
                .param("offset", offset)
                .query((resultSet, row) -> new Ranked<>(resultSet.getObject("id", this.idType), resultSet.getLong("value")))
                .list();
    }

    @Override
    public long count(int cap) {
        return this.jdbc.sql(this.countSql).param("cap", cap).query(Long.class).single();
    }

    @Override
    public long valueOf(I id) {
        return this.jdbc.sql(this.valueSql).param("id", id).query(Long.class).optional().orElse(0L);
    }
}
