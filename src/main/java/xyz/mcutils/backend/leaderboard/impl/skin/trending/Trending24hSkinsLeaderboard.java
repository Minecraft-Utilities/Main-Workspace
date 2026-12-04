package xyz.mcutils.backend.leaderboard.impl.skin.trending;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by how many distinct players equipped them in the last 24 hours, vanilla skins excluded.
 */
@Component
public class Trending24hSkinsLeaderboard extends ClickHouseLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TRENDING_24H";

    public Trending24hSkinsLeaderboard(Client client) {
        super(client, KEY, "skin_trending_24h_ranking");
    }
}
