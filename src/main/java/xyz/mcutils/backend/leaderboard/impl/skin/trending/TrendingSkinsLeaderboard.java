package xyz.mcutils.backend.leaderboard.impl.skin.trending;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by how many distinct players equipped them in the last 7 days, vanilla skins excluded.
 */
@Component
public class TrendingSkinsLeaderboard extends ClickHouseLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TRENDING";

    public TrendingSkinsLeaderboard(Client client) {
        super(client, KEY, "skin_trending_ranking");
    }
}
