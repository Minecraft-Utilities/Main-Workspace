package xyz.mcutils.backend.leaderboard;

import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.util.List;

/**
 * A leaderboard served from a Redis sorted set that the event relay keeps current, so every read is a
 * range over the set and nothing is computed at request time. Entries with equal values are ordered by
 * the member's lexical order, descending, rather than by numeric id.
 */
public abstract class RedisLeaderboard implements Leaderboard<Long> {
    private final String key;
    private final RankingRepository rankings;
    private final Ranking ranking;

    protected RedisLeaderboard(RankingRepository rankings, String key, Ranking ranking) {
        this.rankings = rankings;
        this.key = key;
        this.ranking = ranking;
    }

    @Override
    public String key() {
        return this.key;
    }

    @Override
    public List<Ranked<Long>> page(int limit, int offset) {
        return this.rankings.page(this.ranking, limit, offset);
    }

    @Override
    public long count(int cap) {
        return this.rankings.count(this.ranking, cap);
    }
}
