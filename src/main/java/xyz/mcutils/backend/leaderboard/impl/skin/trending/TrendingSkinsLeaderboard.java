package xyz.mcutils.backend.leaderboard.impl.skin.trending;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.service.StatisticsService;

/**
 * Ranks skins by the adoption heat that the hourly rebuild writes.
 *
 * <p>The table holds only the skins that are trending, and the rebuild refreshes the cached count
 * of those rows, so counting the table here would repeat a scan the rebuild already did.
 */
@Component
public class TrendingSkinsLeaderboard extends TableLeaderboard<Long>
        implements SkinLeaderboard {
    public static final String KEY = "TRENDING";

    private final StatisticsService statisticsService;

    public TrendingSkinsLeaderboard(JdbcClient jdbc, StatisticsService statisticsService) {
        super(jdbc, KEY, "skin_trending", "skin_id", "heat", null, null, Long.class);
        this.statisticsService = statisticsService;
    }

    @Override
    public long count(int cap) {
        return this.statisticsService.getTrendingSkinCount();
    }
}
