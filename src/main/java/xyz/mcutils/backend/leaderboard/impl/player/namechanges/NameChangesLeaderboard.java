package xyz.mcutils.backend.leaderboard.impl.player.namechanges;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.RedisLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

/**
 * Ranks players by how many username changes have been observed for them.
 */
@Component
public class NameChangesLeaderboard extends RedisLeaderboard
        implements PlayerLeaderboard {
    public static final String KEY = "NAME_CHANGES";

    public NameChangesLeaderboard(RankingRepository rankings) {
        super(rankings, KEY, Ranking.NAME_CHANGES);
    }
}
