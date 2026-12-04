package xyz.mcutils.backend.leaderboard.impl.skin.top;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.RedisLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

/**
 * Ranks skins by how many distinct players have ever owned them. Skins owned by a single player are left off.
 */
@Component
public class TopSkinsLeaderboard extends RedisLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TOP";

    public TopSkinsLeaderboard(RankingRepository rankings) {
        super(rankings, KEY, Ranking.SKINS);
    }
}
