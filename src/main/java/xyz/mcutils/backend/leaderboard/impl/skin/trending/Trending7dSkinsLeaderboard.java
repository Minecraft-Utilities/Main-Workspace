package xyz.mcutils.backend.leaderboard.impl.skin.trending;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.RedisLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

/**
 * Ranks skins by how many distinct players equipped them in the last 7 days, vanilla skins excluded.
 */
@Component
public class Trending7dSkinsLeaderboard extends RedisLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "TRENDING_7D";

    public Trending7dSkinsLeaderboard(RankingRepository rankings) {
        super(rankings, KEY, Ranking.TRENDING_7D);
    }
}
