package xyz.mcutils.backend.leaderboard.impl.cape.top;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.RedisLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.cape.CapeLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

/**
 * Ranks capes by how many distinct players have ever owned them.
 */
@Component
public class TopCapesLeaderboard extends RedisLeaderboard
        implements CapeLeaderboard {
    public static final String KEY = "TOP";

    public TopCapesLeaderboard(RankingRepository rankings) {
        super(rankings, KEY, Ranking.CAPES);
    }
}
