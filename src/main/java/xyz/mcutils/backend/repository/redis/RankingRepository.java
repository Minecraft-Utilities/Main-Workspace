package xyz.mcutils.backend.repository.redis;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.ZSetOperations.TypedTuple;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;
import xyz.mcutils.backend.config.RedisConfig;
import xyz.mcutils.backend.event.RankingDeltas;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The rankings the event relay maintains as Redis sorted sets: unique owners per skin and cape, name
 * changes per player, and the newest first-seen skins. Every script touches only the keys it is given,
 * which is what Dragonfly requires.
 *
 * <p>A sentinel key marks the rankings as built from ClickHouse. While it is missing, deltas are not
 * applied, because adding to a half-empty ranking would produce wrong values that the rebuild then has to
 * overwrite anyway.
 */
@Repository
public class RankingRepository {
    public static final String BUILT_KEY = "ranking:built";
    public static final String APPLIED_KEY_PREFIX = "ranking:applied:";
    public static final int LATEST_SKINS_LIMIT = 10_000;
    public static final Duration APPLIED_MARKER_TTL = Duration.ofDays(1);

    private static final RedisScript<Long> APPLY_SCRIPT = script("redis/apply-ranking-deltas.lua");
    private static final RedisScript<Long> PUBLISH_SCRIPT = script("redis/publish-rankings.lua");
    private static final String STAGING_SUFFIX = ":building";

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
         * First-seen epoch millis per skin, trimmed to the newest {@link #LATEST_SKINS_LIMIT}.
         */
        LATEST_SKINS("ranking:latest-skins");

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

    public enum ApplyOutcome {
        APPLIED,
        /**
         * The batch's marker was already set, so a replay changed nothing.
         */
        DUPLICATE,
        /**
         * The sentinel is missing; nothing was applied and the rankings need a rebuild.
         */
        NOT_BUILT
    }

    /**
     * Applies one relay batch atomically and idempotently: the batch's marker is set by the same script
     * that applies it, so a replayed batch is a no-op whatever crashed before.
     */
    public ApplyOutcome apply(long batch, RankingDeltas deltas) {
        List<String> arguments = new ArrayList<>();
        arguments.add(String.valueOf(LATEST_SKINS_LIMIT));
        arguments.add(String.valueOf(APPLIED_MARKER_TTL.toSeconds()));
        arguments.add(String.valueOf(deltas.skins().size()));
        for (RankingDeltas.SkinDelta skin : deltas.skins()) {
            arguments.add(String.valueOf(skin.id()));
            arguments.add(String.valueOf(skin.newOwners()));
            arguments.add(skin.firstSighting() ? "1" : "0");
        }
        addPairs(arguments, deltas.capes());
        addPairs(arguments, deltas.nameChanges());
        arguments.add(String.valueOf(deltas.latestSkins().size()));
        for (RankingDeltas.LatestSkin latest : deltas.latestSkins()) {
            arguments.add(String.valueOf(latest.id()));
            arguments.add(String.valueOf(latest.firstSeenEpochMillis()));
        }
        Long result = this.redis.execute(APPLY_SCRIPT, List.of(
                Ranking.SKINS.key(), Ranking.CAPES.key(), Ranking.NAME_CHANGES.key(), Ranking.LATEST_SKINS.key(),
                BUILT_KEY, APPLIED_KEY_PREFIX + batch), arguments.toArray());
        if (result == null) {
            throw new IllegalStateException("Redis returned no result for the ranking script of batch " + batch);
        }
        return result > 0 ? ApplyOutcome.APPLIED : result == 0 ? ApplyOutcome.DUPLICATE : ApplyOutcome.NOT_BUILT;
    }

    private static void addPairs(List<String> arguments, List<RankingDeltas.CountDelta> deltas) {
        arguments.add(String.valueOf(deltas.size()));
        for (RankingDeltas.CountDelta delta : deltas) {
            arguments.add(String.valueOf(delta.id()));
            arguments.add(String.valueOf(delta.amount()));
        }
    }

    public boolean isBuilt() {
        return Boolean.TRUE.equals(this.redis.hasKey(BUILT_KEY));
    }

    /**
     * Empties the staging keys, so a rebuild abandoned half way never leaks entries into the next one.
     */
    public void discardStaging() {
        this.redis.delete(List.of(
                Ranking.SKINS.stagingKey(), Ranking.CAPES.stagingKey(), Ranking.NAME_CHANGES.stagingKey(), Ranking.LATEST_SKINS.stagingKey()));
    }

    public void stage(Ranking ranking, List<Ranked<Long>> entries) {
        Set<TypedTuple<String>> tuples = new LinkedHashSet<>();
        for (Ranked<Long> entry : entries) {
            tuples.add(new DefaultTypedTuple<>(String.valueOf(entry.id()), (double) entry.value()));
        }
        if (!tuples.isEmpty()) {
            this.redis.opsForZSet().add(ranking.stagingKey(), tuples);
        }
    }

    /**
     * Swaps the staged rankings in and sets the sentinel, all in one step. The marker of {@code batch}
     * goes in with them, because the staged data was read after that batch reached ClickHouse and a
     * replay of it must not be added on top.
     */
    public void publishStaged(long batch) {
        this.redis.execute(PUBLISH_SCRIPT, List.of(
                Ranking.SKINS.stagingKey(), Ranking.CAPES.stagingKey(), Ranking.NAME_CHANGES.stagingKey(), Ranking.LATEST_SKINS.stagingKey(),
                Ranking.SKINS.key(), Ranking.CAPES.key(), Ranking.NAME_CHANGES.key(), Ranking.LATEST_SKINS.key(),
                BUILT_KEY, APPLIED_KEY_PREFIX + batch), String.valueOf(APPLIED_MARKER_TTL.toSeconds()));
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
