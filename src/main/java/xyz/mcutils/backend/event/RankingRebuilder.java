package xyz.mcutils.backend.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.StopWatch;
import xyz.mcutils.backend.leaderboard.impl.player.PlayerLeaderboard;
import xyz.mcutils.backend.repository.postgres.CosmeticFamily;
import xyz.mcutils.backend.repository.postgres.RankingSourceRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Maintains the Redis rankings from Postgres. A full rebuild stages every ranking and swaps it in together. A
 * refresh applies the durable dirty queue to the ranked cosmetics live and only swaps the lists whose contents
 * move with time, so the full cosmetic scan only runs when a ranking is missing.
 */
@Component
public class RankingRebuilder {
    private static final Logger LOGGER = LoggerFactory.getLogger(RankingRebuilder.class);
    /**
     * A skin with a single owner is not ranked.
     */
    private static final long SKIN_MINIMUM_OWNERS = 2;
    private static final long CAPE_MINIMUM_OWNERS = 1;
    private static final Duration TRENDING_24H_WINDOW = Duration.ofHours(24);
    private static final Duration TRENDING_7D_WINDOW = Duration.ofDays(7);
    /**
     * Equip rows older than the longest trending window are read by nothing, so they are dropped here.
     */
    private static final Duration EQUIP_RETENTION = Duration.ofDays(8);
    private static final int DIRTY_BATCH_SIZE = 5_000;

    private final RankingSourceRepository source;
    private final RankingRepository rankings;

    public RankingRebuilder(RankingSourceRepository source, RankingRepository rankings) {
        this.source = source;
        this.rankings = rankings;
    }

    /**
     * Rebuilds every ranking from what Postgres holds now. Nothing is published unless every ranking was read
     * in full, so a failed read leaves the previous rankings in place.
     */
    public void rebuild() {
        StopWatch timer = new StopWatch();
        timer.start("cleanup");
        Instant now = Instant.now();
        this.source.deleteSkinEquipsBefore(now.minus(EQUIP_RETENTION));
        this.rankings.discardStaging();
        timer.stop();
        timer.start("skins");
        this.source.streamCosmeticOwners(CosmeticFamily.SKIN, SKIN_MINIMUM_OWNERS, (chunk) -> this.rankings.stage(Ranking.SKINS, chunk));
        timer.stop();
        timer.start("capes");
        this.source.streamCosmeticOwners(CosmeticFamily.CAPE, CAPE_MINIMUM_OWNERS, (chunk) -> this.rankings.stage(Ranking.CAPES, chunk));
        timer.stop();
        timer.start("names");
        this.source.streamNameChanges(PlayerLeaderboard.MAX_ENTRIES, (chunk) -> this.rankings.stage(Ranking.NAME_CHANGES, chunk));
        timer.stop();
        timer.start("latest");
        this.source.streamLatestCosmetics(CosmeticFamily.SKIN, RankingRepository.LIMIT, (chunk) -> this.rankings.stage(Ranking.LATEST_SKINS, chunk));
        timer.stop();
        timer.start("trending");
        this.source.streamTrendingSkins(now.minus(TRENDING_24H_WINDOW), RankingRepository.LIMIT,
                (chunk) -> this.rankings.stage(Ranking.TRENDING_24H, chunk));
        this.source.streamTrendingSkins(now.minus(TRENDING_7D_WINDOW), RankingRepository.LIMIT,
                (chunk) -> this.rankings.stage(Ranking.TRENDING_7D, chunk));
        timer.stop();
        timer.start("publish");
        this.rankings.publishStaged();
        this.rankings.markInitialized();
        timer.stop();
        StringBuilder phases = new StringBuilder();
        for (StopWatch.TaskInfo task : timer.getTaskInfo()) {
            phases.append(' ').append(task.getTaskName()).append('=').append(task.getTimeMillis()).append("ms");
        }
        LOGGER.info("Rebuilt the Redis rankings from Postgres in {} s:{}", timer.getTotalTimeSeconds(), phases);
    }

    /**
     * Brings the live rankings up to date without replaying the ranked cosmetics. Cosmetics whose owner total
     * or first sighting changed are applied from the durable dirty queue; the name-change and trending lists
     * are swapped from staging, since their contents shift with time. A missing incremental Redis ranking
     * falls back to a full {@link #rebuild()}.
     */
    public void refresh() {
        StopWatch timer = new StopWatch();
        if (!this.rankings.isInitialized()
                || !this.rankings.hasRanking(Ranking.SKINS)
                || !this.rankings.hasRanking(Ranking.CAPES)
                || !this.rankings.hasRanking(Ranking.LATEST_SKINS)) {
            rebuild();
            return;
        }
        timer.start("cleanup");
        Instant now = Instant.now();
        this.source.deleteSkinEquipsBefore(now.minus(EQUIP_RETENTION));
        this.rankings.discardStaging();
        timer.stop();
        timer.start("dirty");
        int applied = drainDirtyCosmetics();
        timer.stop();
        timer.start("names");
        this.source.streamNameChanges(PlayerLeaderboard.MAX_ENTRIES, (chunk) -> this.rankings.stage(Ranking.NAME_CHANGES, chunk));
        timer.stop();
        timer.start("trending");
        this.source.streamTrendingSkins(now.minus(TRENDING_24H_WINDOW), RankingRepository.LIMIT,
                (chunk) -> this.rankings.stage(Ranking.TRENDING_24H, chunk));
        this.source.streamTrendingSkins(now.minus(TRENDING_7D_WINDOW), RankingRepository.LIMIT,
                (chunk) -> this.rankings.stage(Ranking.TRENDING_7D, chunk));
        timer.stop();
        timer.start("publish");
        this.rankings.publishStaged(List.of(Ranking.NAME_CHANGES, Ranking.TRENDING_24H, Ranking.TRENDING_7D));
        timer.stop();
        StringBuilder phases = new StringBuilder();
        for (StopWatch.TaskInfo task : timer.getTaskInfo()) {
            phases.append(' ').append(task.getTaskName()).append('=').append(task.getTimeMillis()).append("ms");
        }
        LOGGER.info("Refreshed the Redis rankings from Postgres in {} s ({} dirty rows):{}",
                timer.getTotalTimeSeconds(), applied, phases);
    }

    private int drainDirtyCosmetics() {
        int applied = 0;
        while (true) {
            List<RankingSourceRepository.DirtyCosmetic> dirty = this.source.dirtyCosmetics(DIRTY_BATCH_SIZE);
            if (dirty.isEmpty()) {
                return applied;
            }
            Map<Long, Long> skinScores = new HashMap<>();
            Set<Long> skinRemovals = new HashSet<>();
            Map<Long, Long> capeScores = new HashMap<>();
            Set<Long> capeRemovals = new HashSet<>();
            Map<Long, Long> latestScores = new HashMap<>();
            Set<Long> latestRemovals = new HashSet<>();
            List<Long> seqs = new ArrayList<>(dirty.size());
            for (RankingSourceRepository.DirtyCosmetic row : dirty) {
                seqs.add(row.seq());
                boolean present = row.uniqueOwners() != null;
                long owners = present ? row.uniqueOwners() : 0;
                if (row.kind() == CosmeticFamily.SKIN.code()) {
                    applyScore(skinScores, skinRemovals, row.id(), owners, SKIN_MINIMUM_OWNERS);
                    boolean hasFirstSeen = present && row.firstAt() != null;
                    applyScore(latestScores, latestRemovals, row.id(),
                            hasFirstSeen ? row.firstAt().toEpochMilli() : 0, 1);
                } else if (row.kind() == CosmeticFamily.CAPE.code()) {
                    applyScore(capeScores, capeRemovals, row.id(), owners, CAPE_MINIMUM_OWNERS);
                }
            }
            this.rankings.applyLive(Ranking.SKINS, skinScores, skinRemovals, 0);
            this.rankings.applyLive(Ranking.CAPES, capeScores, capeRemovals, 0);
            this.rankings.applyLive(Ranking.LATEST_SKINS, latestScores, latestRemovals, RankingRepository.LIMIT);
            this.source.deleteDirtyCosmetics(seqs);
            applied += dirty.size();
        }
    }

    private static void applyScore(Map<Long, Long> scores, Set<Long> removals, long id, long value, long minimum) {
        if (value < minimum) {
            scores.remove(id);
            removals.add(id);
        } else {
            removals.remove(id);
            scores.put(id, value);
        }
    }
}
