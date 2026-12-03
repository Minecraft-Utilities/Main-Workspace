package xyz.mcutils.backend.leaderboard.impl.player.namechanges;

import com.clickhouse.client.api.Client;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.ClickHouseLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

/**
 * Ranks players by how many username changes have been observed for them.
 */
@Component
public class NameChangesLeaderboard extends ClickHouseLeaderboard
        implements PlayerLeaderboard {
    public static final String KEY = "NAME_CHANGES";

    public NameChangesLeaderboard(Client client) {
        super(client, KEY, "name_change_ranking");
    }
}
