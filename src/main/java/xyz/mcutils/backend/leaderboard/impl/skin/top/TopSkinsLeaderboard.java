package xyz.mcutils.backend.leaderboard.impl.skin.top;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.TableLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;

/**
 * Ranks skins by how many distinct players currently own them.
 *
 * <p>Skins owned by a single player are left off, which is what lets the leaderboard index skip
 * them. The predicate must match {@code idx_skins_unique_owners_id}.
 */
@Component
public class TopSkinsLeaderboard extends TableLeaderboard<Long>
        implements SkinLeaderboard {
    public static final String KEY = "TOP";

    public TopSkinsLeaderboard(JdbcClient jdbc) {
        super(jdbc, KEY, "skins", "id", "unique_owners", null, "unique_owners > 1", Long.class);
    }
}
