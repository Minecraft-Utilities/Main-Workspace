package xyz.mcutils.backend.leaderboard.impl.player.submitteduuids;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;

/**
 * Ranks players by how many UUIDs other users have submitted for them.
 */
@Component
public class SubmittedUuidsLeaderboard extends TableLeaderboard<Long>
        implements PlayerLeaderboard {
    public static final String KEY = "SUBMITTED_UUIDS";

    public SubmittedUuidsLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "player_submissions", "pid", "uuids", null, null, Long.class);
    }
}
