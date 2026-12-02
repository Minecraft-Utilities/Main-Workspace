package xyz.mcutils.backend.leaderboard.impl.player.namechanges;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

import java.util.UUID;

/**
 * Ranks players by how many username changes have been observed for them.
 */
@Component
public class NameChangesLeaderboard extends TableLeaderboard<UUID>
        implements PlayerLeaderboard {
    public static final String KEY = "NAME_CHANGES";

    public NameChangesLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "player_name_change_counts", "player_id", "changes", null, null, UUID.class);
    }
}
