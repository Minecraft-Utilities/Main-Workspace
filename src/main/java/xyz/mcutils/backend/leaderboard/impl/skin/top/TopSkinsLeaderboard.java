package xyz.mcutils.backend.leaderboard.impl.skin.top;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.service.StatisticsService;

/**
 * Ranks skins by how many distinct players currently own them.
 *
 * <p>Every skin row is ranked, so the cached tracked skin count already equals the row count and
 * saves the count query.
 */
@Component
public class TopSkinsLeaderboard extends TableLeaderboard<Long>
        implements SkinLeaderboard {
    public static final String KEY = "TOP";

    private final StatisticsService statisticsService;

    public TopSkinsLeaderboard(JdbcClient jdbc, StatisticsService statisticsService) {
        super(jdbc, KEY, "skins", "id", "unique_owners", null, null, Long.class);
        this.statisticsService = statisticsService;
    }

    @Override
    public long count(int cap) {
        return this.statisticsService.getTrackedSkinCount();
    }
}
