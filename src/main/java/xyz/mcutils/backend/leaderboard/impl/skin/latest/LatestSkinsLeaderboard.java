package xyz.mcutils.backend.leaderboard.impl.skin.latest;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by when they were first seen, newest first. The value is epoch milliseconds.
 */
@Component
public class LatestSkinsLeaderboard extends ClickHouseLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "LATEST";

    public LatestSkinsLeaderboard(Client client) {
        super(client, KEY, "latest_skin_ranking");
    }
}
