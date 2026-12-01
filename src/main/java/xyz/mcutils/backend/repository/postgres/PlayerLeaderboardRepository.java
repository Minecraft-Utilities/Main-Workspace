package xyz.mcutils.backend.repository.postgres;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.model.domain.player.PlayerLeaderboardSort;

import java.util.List;
import java.util.UUID;

/**
 * Ranked player ids for each {@link PlayerLeaderboardSort}. Every query walks one ranking index in order
 * and ends on the player id, so a page is a bounded index scan with a stable tie-break and never sorts.
 * The {@code submitted_uuids > 0} literal must match the predicate of the partial index in
 * {@code V68__players_leaderboard.sql}.
 */
@Repository
public class PlayerLeaderboardRepository {
    /**
     * A ranked player id and the value it is ranked by.
     */
    public record RankedPlayer(UUID playerId, long value) {}

    private static final String MONTHLY_VIEWS_PAGE = """
            SELECT player_id, views AS value FROM player_monthly_views
            ORDER BY views DESC, player_id
            LIMIT :limit OFFSET :offset
            """;
    private static final String NAME_CHANGES_PAGE = """
            SELECT player_id, changes AS value FROM player_name_change_counts
            ORDER BY changes DESC, player_id
            LIMIT :limit OFFSET :offset
            """;
    private static final String SUBMITTED_UUIDS_PAGE = """
            SELECT id AS player_id, submitted_uuids AS value FROM players
            WHERE submitted_uuids > 0
            ORDER BY submitted_uuids DESC, id
            LIMIT :limit OFFSET :offset
            """;

    private static final String MONTHLY_VIEWS_COUNT = "SELECT COUNT(*) FROM (SELECT 1 FROM player_monthly_views LIMIT :cap) capped";
    private static final String NAME_CHANGES_COUNT = "SELECT COUNT(*) FROM (SELECT 1 FROM player_name_change_counts LIMIT :cap) capped";
    private static final String SUBMITTED_UUIDS_COUNT = "SELECT COUNT(*) FROM (SELECT 1 FROM players WHERE submitted_uuids > 0 LIMIT :cap) capped";

    private final JdbcClient jdbc;

    public PlayerLeaderboardRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<RankedPlayer> findPage(PlayerLeaderboardSort sort, int limit, int offset) {
        String sql = switch (sort) {
            case MONTHLY_VIEWS -> MONTHLY_VIEWS_PAGE;
            case NAME_CHANGES -> NAME_CHANGES_PAGE;
            case SUBMITTED_UUIDS -> SUBMITTED_UUIDS_PAGE;
        };
        return this.jdbc.sql(sql)
                .param("limit", limit)
                .param("offset", offset)
                .query((rs, row) -> new RankedPlayer(rs.getObject("player_id", UUID.class), rs.getLong("value")))
                .list();
    }

    /**
     * Counts ranked players, stopping at {@code cap}: a leaderboard is never browsed past that depth, so
     * counting further would only cost index pages.
     */
    public long countRanked(PlayerLeaderboardSort sort, int cap) {
        String sql = switch (sort) {
            case MONTHLY_VIEWS -> MONTHLY_VIEWS_COUNT;
            case NAME_CHANGES -> NAME_CHANGES_COUNT;
            case SUBMITTED_UUIDS -> SUBMITTED_UUIDS_COUNT;
        };
        return this.jdbc.sql(sql).param("cap", cap).query(Long.class).single();
    }
}
