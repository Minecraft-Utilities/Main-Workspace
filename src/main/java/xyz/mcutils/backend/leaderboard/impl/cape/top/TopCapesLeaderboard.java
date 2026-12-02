package xyz.mcutils.backend.leaderboard.impl.cape.top;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.cape.CapeLeaderboard;

/**
 * Ranks capes by how many distinct players currently own them.
 *
 * <p>Every cape row is ranked, so the inherited count is a single indexed count over the table.
 */
@Component
public class TopCapesLeaderboard extends TableLeaderboard<Long>
        implements CapeLeaderboard {
    public static final String KEY = "TOP";

    public TopCapesLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "capes", "id", "unique_owners", null, null, Long.class);
    }
}
