package xyz.mcutils.backend.repository.redis;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.config.RedisConfig;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The rankings served as Redis sorted sets. A full rebuild stages each ranking and swaps it in atomically;
 * incremental updates write absolute scores to the live sets. Every script touches only the keys it is given,
 * which is what Dragonfly requires.
 */
@Repository
public class RankingRepository {
    public static final int LIMIT = 10_000;

    private static final RedisScript<Long> PUBLISH_SCRIPT = script("redis/publish-rankings.lua");
    private static final String STAGING_SUFFIX = ":building";
    private static final String INITIALIZED_KEY = "ranking:initialized";

    private final RedisTemplate<String, String> redis;

    public RankingRepository(@Qualifier(RedisConfig.RANKING_TEMPLATE) RedisTemplate<String, String> redis) {
        this.redis = redis;
    }

    /**
     * The sorted sets, each member a skin id, cape id or pid scored by the value it is ranked by.
     */
    public enum Ranking {
        /**
         * Unique owners per skin, only skins with at least two.
         */
        SKINS("ranking:skins"),
        CAPES("ranking:capes"),
        NAME_CHANGES("ranking:name-changes"),
        /**
         * First-seen epoch millis per skin, trimmed to the newest {@link #LIMIT}.
         */
        LATEST_SKINS("ranking:latest-skins"),
        /**
         * Distinct players per skin over the last day, vanilla skins excluded.
         */
        TRENDING_24H("ranking:trending-24h"),
        /**
         * Distinct players per skin over the last week, vanilla skins excluded.
         */
        TRENDING_7D("ranking:trending-7d");

        private final String key;

        Ranking(String key) {
            this.key = key;
        }

        public String key() {
            return this.key;
        }

        public String stagingKey() {
            return this.key + STAGING_SUFFIX;
        }
    }

    /**
     * Empties the staging keys, so a rebuild abandoned half way never leaks entries into the next one.
     */
    public void discardStaging() {
        this.redis.delete(Arrays.stream(Ranking.values()).map(Ranking::stagingKey).toList());
    }

    public void stage(Ranking ranking, List<Ranked<Long>> entries) {
        if (entries.isEmpty()) {
            return;
        }
        // The source emits unique numeric members. Encode directly to avoid two tuple sets per batch.
        byte[][] arguments = new byte[1 + 2 * entries.size()][];
        arguments[0] = ranking.stagingKey().getBytes(StandardCharsets.UTF_8);
        int index = 1;
        for (Ranked<Long> entry : entries) {
            arguments[index++] = Long.toString(entry.value()).getBytes(StandardCharsets.US_ASCII);
            arguments[index++] = Long.toString(entry.id()).getBytes(StandardCharsets.US_ASCII);
        }
        this.redis.execute((RedisCallback<Object>) connection -> connection.execute("ZADD", arguments));
    }

    /**
     * Swaps every staged ranking in at once. A ranking with nothing staged becomes empty rather than keeping
     * its previous entries, since the staged set is the complete ranking.
     */
    public void publishStaged() {
        publishStaged(List.of(Ranking.values()));
    }

    /**
     * Swaps only the listed staged rankings in at once, leaving incrementally maintained rankings untouched.
     */
    public void publishStaged(Collection<Ranking> rankings) {
        List<String> keys = new ArrayList<>();
        rankings.forEach((ranking) -> keys.add(ranking.stagingKey()));
        rankings.forEach((ranking) -> keys.add(ranking.key()));
        this.redis.execute(PUBLISH_SCRIPT, keys);
    }

    /**
     * Writes absolute scores into a live ranking and removes entries that no longer qualify. When
     * {@code keepNewest} is positive the set is trimmed to that many highest-scored members.
     */
    public void applyLive(Ranking ranking, Map<Long, Long> scores, Set<Long> removals, int keepNewest) {
        if (scores.isEmpty() && removals.isEmpty()) {
            return;
        }
        byte[] key = ranking.key().getBytes(StandardCharsets.UTF_8);
        byte[][] addArguments = scores.isEmpty() ? null : addArguments(key, scores);
        byte[][] removeArguments = removals.isEmpty() ? null : removeArguments(key, removals);
        byte[][] trimArguments = keepNewest > 0 && !scores.isEmpty()
                ? new byte[][]{key, "0".getBytes(StandardCharsets.US_ASCII),
                ("-" + (keepNewest + 1)).getBytes(StandardCharsets.US_ASCII)}
                : null;
        this.redis.execute((RedisCallback<Object>) connection -> {
            if (addArguments != null) {
                connection.execute("ZADD", addArguments);
            }
            if (removeArguments != null) {
                connection.execute("ZREM", removeArguments);
            }
            if (trimArguments != null) {
                connection.execute("ZREMRANGEBYRANK", trimArguments);
            }
            return null;
        });
    }

    private static byte[][] addArguments(byte[] key, Map<Long, Long> scores) {
        byte[][] arguments = new byte[1 + 2 * scores.size()][];
        arguments[0] = key;
        int index = 1;
        for (Map.Entry<Long, Long> entry : scores.entrySet()) {
            arguments[index++] = Long.toString(entry.getValue()).getBytes(StandardCharsets.US_ASCII);
            arguments[index++] = Long.toString(entry.getKey()).getBytes(StandardCharsets.US_ASCII);
        }
        return arguments;
    }

    private static byte[][] removeArguments(byte[] key, Set<Long> removals) {
        byte[][] arguments = new byte[1 + removals.size()][];
        arguments[0] = key;
        int index = 1;
        for (Long id : removals) {
            arguments[index++] = Long.toString(id).getBytes(StandardCharsets.US_ASCII);
        }
        return arguments;
    }

    /**
     * Whether a full ranking build has finished for the current Redis data. Every live key has to exist on
     * top of this marker, so losing a key triggers a rebuild instead of leaving a partial ranking.
     */
    public boolean isInitialized() {
        return Boolean.TRUE.equals(this.redis.hasKey(INITIALIZED_KEY));
    }

    public boolean hasRanking(Ranking ranking) {
        return Boolean.TRUE.equals(this.redis.hasKey(ranking.key()));
    }

    public void markInitialized() {
        this.redis.opsForValue().set(INITIALIZED_KEY, "1");
    }

    /**
     * Skins with at least {@code minimumOwners} unique owners, which the sorted set answers from its
     * score index.
     */
    public Set<Long> skinIdsWithAtLeastOwners(long minimumOwners) {
        Set<String> members = this.redis.opsForZSet().reverseRangeByScore(Ranking.SKINS.key(), minimumOwners, Double.POSITIVE_INFINITY);
        Set<Long> ids = new LinkedHashSet<>();
        if (members != null) {
            members.forEach((member) -> ids.add(Long.parseLong(member)));
        }
        return ids;
    }

    /**
     * One page of a ranking, highest score first. Equal scores come back in reverse lexical order of the
     * member, which is stable between calls.
     */
    public List<Ranked<Long>> page(Ranking ranking, int limit, int offset) {
        if (limit <= 0) {
            return List.of();
        }
        Set<TypedTuple<String>> tuples = this.redis.opsForZSet().reverseRangeWithScores(ranking.key(), offset, (long) offset + limit - 1);
        List<Ranked<Long>> page = new ArrayList<>();
        if (tuples != null) {
            for (TypedTuple<String> tuple : tuples) {
                page.add(new Ranked<>(Long.parseLong(tuple.getValue()), tuple.getScore().longValue()));
            }
        }
        return page;
    }

    public long count(Ranking ranking, int cap) {
        Long size = this.redis.opsForZSet().zCard(ranking.key());
        return Math.min(size == null ? 0 : size, cap);
    }

    private static RedisScript<Long> script(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setLocation(new ClassPathResource(path));
        script.setResultType(Long.class);
        return script;
    }
}
