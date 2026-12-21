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

/**
 * Rebuilds the Redis rankings from Postgres. The data goes into staging keys and is swapped in together, so
 * readers see either the previous rankings or the new ones and never a partial ranking.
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
        timer.start("24h");
        this.source.streamTrendingSkins(now.minus(TRENDING_24H_WINDOW), RankingRepository.LIMIT, (chunk) -> this.rankings.stage(Ranking.TRENDING_24H, chunk));
        timer.stop();
        timer.start("7d");
        this.source.streamTrendingSkins(now.minus(TRENDING_7D_WINDOW), RankingRepository.LIMIT, (chunk) -> this.rankings.stage(Ranking.TRENDING_7D, chunk));
        timer.stop();
        timer.start("publish");
        this.rankings.publishStaged();
        timer.stop();
        StringBuilder phases = new StringBuilder();
        for (StopWatch.TaskInfo task : timer.getTaskInfo()) {
            phases.append(' ').append(task.getTaskName()).append('=').append(task.getTimeMillis()).append("ms");
        }
        LOGGER.info("Rebuilt the Redis rankings from Postgres in {} s:{}", timer.getTotalTimeSeconds(), phases);
    }
}
