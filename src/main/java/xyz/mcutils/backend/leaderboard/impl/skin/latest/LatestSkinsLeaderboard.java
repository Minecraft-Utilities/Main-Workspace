package xyz.mcutils.backend.leaderboard.impl.skin.latest;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.service.StatisticsService;

/**
 * Ranks skins by when they were first seen, newest first.
 *
 * <p>{@code first_seen} is ordered raw so the index walk stays in order while the reported value is
 * epoch milliseconds, which is what the API exposes for a timestamp.
 */
@Component
public class LatestSkinsLeaderboard extends TableLeaderboard<Long>
        implements SkinLeaderboard {
    public static final String KEY = "LATEST";

    private final StatisticsService statisticsService;

    public LatestSkinsLeaderboard(JdbcClient jdbc, StatisticsService statisticsService) {
        super(jdbc, KEY, "skins", "id", "first_seen", "(EXTRACT(EPOCH FROM first_seen) * 1000)::bigint", null, Long.class);
        this.statisticsService = statisticsService;
    }

    @Override
    public long count(int cap) {
        return this.statisticsService.getTrackedSkinCount();
    }
}
