package xyz.mcutils.backend.leaderboard.impl.player.submitteduuids;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

import java.util.UUID;

/**
 * Ranks players by how many UUIDs other users have submitted for them.
 */
@Component
public class SubmittedUuidsLeaderboard extends TableLeaderboard<UUID>
        implements PlayerLeaderboard {
    public static final String KEY = "SUBMITTED_UUIDS";

    public SubmittedUuidsLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "players", "id", "submitted_uuids", null, "submitted_uuids > 0", UUID.class);
    }
}
