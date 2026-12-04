package xyz.mcutils.backend.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.repository.clickhouse.RankingSourceRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.sql.SQLException;

/**
 * Rebuilds the Redis rankings from ClickHouse when Redis has lost them. The data goes into staging keys
 * and is swapped in with the sentinel in one step, so readers see either the old rankings or the new
 * ones and never a partial ranking.
 */
@Component
public class RankingRebuilder {
    private static final Logger LOGGER = LoggerFactory.getLogger(RankingRebuilder.class);

    private final RankingSourceRepository source;
    private final RankingRepository rankings;

    public RankingRebuilder(RankingSourceRepository source, RankingRepository rankings) {
        this.source = source;
        this.rankings = rankings;
    }

    /**
     * Checks that the caller still holds the relay lock.
     */
    @FunctionalInterface
    public interface LockCheck {
        boolean isHeld() throws SQLException;
    }

    /**
     * Rebuilds all four rankings from what ClickHouse holds now. The caller must have inserted
     * {@code batch} into ClickHouse and must not have inserted a later one, so the rebuilt rankings
     * include exactly the batches up to and including it.
     *
     * @throws IllegalStateException if the lock was lost, since a rebuild that races a second relay
     *                               could swap in rankings that miss its batches
     */
    public void rebuild(long batch, LockCheck lock) throws SQLException {
        long start = System.nanoTime();
        this.rankings.discardStaging();
        this.source.streamSkinOwners((chunk) -> this.rankings.stage(Ranking.SKINS, chunk));
        this.source.streamCapeOwners((chunk) -> this.rankings.stage(Ranking.CAPES, chunk));
        this.source.streamNameChanges((chunk) -> this.rankings.stage(Ranking.NAME_CHANGES, chunk));
        this.source.streamLatestSkins(RankingRepository.LATEST_SKINS_LIMIT, (chunk) -> this.rankings.stage(Ranking.LATEST_SKINS, chunk));
        if (!lock.isHeld()) {
            throw new IllegalStateException("Lost the relay lock while rebuilding the rankings after batch " + batch);
        }
        this.rankings.publishStaged(batch);
        LOGGER.info("Rebuilt the Redis rankings from ClickHouse in {} s", (System.nanoTime() - start) / 1_000_000_000.0);
    }
}
