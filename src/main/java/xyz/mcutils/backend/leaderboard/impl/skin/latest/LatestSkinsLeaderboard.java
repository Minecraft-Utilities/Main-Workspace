package xyz.mcutils.backend.leaderboard.impl.skin.latest;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.leaderboard.RedisLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.SkinLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

/**
 * Ranks skins by when they were first seen, newest first. The value is epoch milliseconds.
 */
@Component
public class LatestSkinsLeaderboard extends RedisLeaderboard
        implements SkinLeaderboard {
    public static final String KEY = "LATEST";

    public LatestSkinsLeaderboard(RankingRepository rankings) {
        super(rankings, KEY, Ranking.LATEST_SKINS);
    }
}
