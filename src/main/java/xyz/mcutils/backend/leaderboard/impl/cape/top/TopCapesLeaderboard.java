package xyz.mcutils.backend.leaderboard.impl.cape.top;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.cape.CapeLeaderboard;

/**
 * Ranks capes by how many distinct players have ever owned them.
 */
@Component
public class TopCapesLeaderboard extends ClickHouseLeaderboard
        implements CapeLeaderboard {
    public static final String KEY = "TOP";

    public TopCapesLeaderboard(Client client) {
        super(client, KEY, "cape_ranking");
    }
}
