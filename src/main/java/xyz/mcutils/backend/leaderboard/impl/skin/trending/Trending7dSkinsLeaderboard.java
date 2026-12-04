package xyz.mcutils.backend.leaderboard.impl.skin.trending;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by how many distinct players equipped them in the last 7 days, vanilla skins excluded.
 */
@Component
public class Trending7dSkinsLeaderboard extends ClickHouseLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TRENDING_7D";

    public Trending7dSkinsLeaderboard(Client client) {
        super(client, KEY, "skin_trending_7d_ranking");
    }
}
