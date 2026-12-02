package xyz.mcutils.backend.leaderboard.impl.player.monthlyviews;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

import java.time.Duration;
import java.util.UUID;

/**
 * Ranks players by views recorded in the last 30 days.
 *
 * <p>{@link #VIEW_WINDOW} and the cutoff in {@link #rebuild()} describe the same window and must be
 * changed together.
 */
@Component
public class MonthlyViewsLeaderboard extends TableLeaderboard<UUID>
        implements PlayerLeaderboard {
    public static final String KEY = "MONTHLY_VIEWS";

    /**
     * How far back a view counts. Also used by the view service for deduplication and by the rebuild
     * job when pruning expired events.
     */
    public static final Duration VIEW_WINDOW = Duration.ofDays(30);

    private final JdbcClient jdbc;

    public MonthlyViewsLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "player_monthly_views", "player_id", "views", null, null, UUID.class);
        this.jdbc = jdbc;
    }

    /**
     * Rebuilds the table from the window of view events in one pass. Only rows whose count changed
     * are written, and players that dropped out of the window are removed, so the table holds exactly
     * the players with at least one view.
     */
    public void rebuild() {
        this.jdbc.sql("""
                WITH counts AS MATERIALIZED (
                    SELECT player_id, COUNT(*) AS views
                    FROM player_view_events
                    WHERE viewed_at >= NOW() - INTERVAL '30 days'
                    GROUP BY player_id
                ),
                upserted AS (
                    INSERT INTO player_monthly_views AS v (player_id, views)
                    SELECT player_id, views FROM counts
                    ON CONFLICT (player_id) DO UPDATE SET views = EXCLUDED.views
                    WHERE v.views <> EXCLUDED.views
                )
                DELETE FROM player_monthly_views v
                WHERE NOT EXISTS (SELECT 1 FROM counts c WHERE c.player_id = v.player_id)
                """).update();
    }
}
