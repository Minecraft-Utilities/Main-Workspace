package xyz.mcutils.backend.leaderboard.impl.skin.top;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by how many distinct players have ever owned them. Skins owned by a single player are left off.
 */
@Component
public class TopSkinsLeaderboard extends ClickHouseLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TOP";

    public TopSkinsLeaderboard(Client client) {
        super(client, KEY, "skin_ranking");
    }
}
