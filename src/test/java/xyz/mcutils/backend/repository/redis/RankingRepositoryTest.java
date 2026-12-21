package xyz.mcutils.backend.repository.redis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingRepositoryTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();

    @BeforeEach
    void emptyRedis() {
        FIXTURE.flushRedis();
    }

    @Test
    void fullBatchPreservesLongMemberIdsAndMillisecondScores() {
        List<Ranked<Long>> rows = LongStream.range(0, 5_000)
                .mapToObj(index -> new Ranked<>(Long.MAX_VALUE - index, 1_800_000_000_000L - index))
                .toList();
        RANKINGS.stage(Ranking.LATEST_SKINS, rows);
        RANKINGS.publishStaged();
        assertEquals(rows, RANKINGS.page(Ranking.LATEST_SKINS, rows.size(), 0));
    }

    @Test
    void publishSwapsEveryStagedRankingAndEmptiesTheUnstagedOnes() {
        RANKINGS.discardStaging();
        RANKINGS.stage(Ranking.SKINS, List.of(new Ranked<>(1L, 5L)));
        RANKINGS.publishStaged();
        assertEquals(List.of(new Ranked<>(1L, 5L)), RANKINGS.page(Ranking.SKINS, 10, 0));

        RANKINGS.discardStaging();
        RANKINGS.stage(Ranking.CAPES, List.of(new Ranked<>(2L, 3L)));
        RANKINGS.publishStaged();

        assertEquals(List.of(), RANKINGS.page(Ranking.SKINS, 10, 0));
        assertEquals(List.of(new Ranked<>(2L, 3L)), RANKINGS.page(Ranking.CAPES, 10, 0));
    }

    @Test
    void discardStagingDropsAnAbandonedStage() {
        RANKINGS.discardStaging();
        RANKINGS.stage(Ranking.SKINS, List.of(new Ranked<>(1L, 5L)));
        RANKINGS.discardStaging();
        RANKINGS.publishStaged();

        assertEquals(List.of(), RANKINGS.page(Ranking.SKINS, 10, 0));
    }

    @Test
    void liveUpdatesAddRemoveAndTrimWithoutSwapping() {
        RANKINGS.discardStaging();
        RANKINGS.stage(Ranking.SKINS, List.of(new Ranked<>(1L, 5L)));
        RANKINGS.stage(Ranking.LATEST_SKINS, List.of(new Ranked<>(1L, 100L)));
        RANKINGS.publishStaged();

        RANKINGS.applyLive(Ranking.SKINS, java.util.Map.of(2L, 7L), Set.of(1L), 0);
        RANKINGS.applyLive(Ranking.LATEST_SKINS, java.util.Map.of(2L, 200L, 3L, 300L), Set.of(1L), 2);

        assertEquals(List.of(new Ranked<>(2L, 7L)), RANKINGS.page(Ranking.SKINS, 10, 0));
        assertEquals(List.of(new Ranked<>(3L, 300L), new Ranked<>(2L, 200L)), RANKINGS.page(Ranking.LATEST_SKINS, 10, 0));
    }

    @Test
    void skinIdsWithAtLeastOwnersFiltersByScore() {
        RANKINGS.discardStaging();
        RANKINGS.stage(Ranking.SKINS, List.of(new Ranked<>(1L, 9L), new Ranked<>(2L, 3L), new Ranked<>(3L, 20L)));
        RANKINGS.publishStaged();

        assertEquals(Set.of(1L, 3L), RANKINGS.skinIdsWithAtLeastOwners(5));
    }
}
