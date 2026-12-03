package xyz.mcutils.backend.leaderboard.impl.player.monthlyviews;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

import java.time.Duration;

/**
 * Ranks players by views recorded in the last 30 days. The table is a live counter, so there is
 * nothing to rebuild.
 */
@Component
public class MonthlyViewsLeaderboard extends TableLeaderboard<Long>
        implements PlayerLeaderboard {
    public static final String KEY = "MONTHLY_VIEWS";

    /**
     * How long one IP's view counts toward a player.
     */
    public static final Duration VIEW_WINDOW = Duration.ofDays(30);

    public MonthlyViewsLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "player_monthly_views", "pid", "views", null, null, Long.class);
    }
}
