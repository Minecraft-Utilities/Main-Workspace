package xyz.mcutils.backend.repository.redis;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.event.RankingDeltas;
import xyz.mcutils.backend.event.RankingDeltas.CountDelta;
import xyz.mcutils.backend.event.RankingDeltas.LatestSkin;
import xyz.mcutils.backend.event.RankingDeltas.SkinDelta;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.repository.redis.RankingRepository.ApplyOutcome;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankingRepositoryTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();

    @BeforeEach
    void emptyRedisAndMarkBuilt() {
        FIXTURE.flushRedis();
        FIXTURE.redis().opsForValue().set(RankingRepository.BUILT_KEY, "1");
    }

    @Test
    void nothingIsAppliedUntilTheRankingsAreBuilt() {
        FIXTURE.flushRedis();

        ApplyOutcome outcome = RANKINGS.apply(1, deltas(List.of(new SkinDelta(1, 3, true)), List.of(), List.of(), List.of()));

        assertEquals(ApplyOutcome.NOT_BUILT, outcome);
        assertFalse(FIXTURE.redis().hasKey(Ranking.SKINS.key()));
        assertFalse(FIXTURE.redis().hasKey(RankingRepository.APPLIED_KEY_PREFIX + 1));
    }

    @Test
    void aReplayedBatchChangesNothingAndTheMarkerExpires() {
        RankingDeltas deltas = deltas(
                List.of(new SkinDelta(1, 2, true)),
                List.of(new CountDelta(20, 1)),
                List.of(new CountDelta(100, 1)),
                List.of(new LatestSkin(1, 1_000)));

        assertEquals(ApplyOutcome.APPLIED, RANKINGS.apply(5, deltas));
        assertEquals(ApplyOutcome.DUPLICATE, RANKINGS.apply(5, deltas));

        assertEquals(List.of(new Ranked<>(1L, 2L)), RANKINGS.page(Ranking.SKINS, 10, 0));
        assertEquals(List.of(new Ranked<>(20L, 1L)), RANKINGS.page(Ranking.CAPES, 10, 0));
        assertEquals(List.of(new Ranked<>(100L, 1L)), RANKINGS.page(Ranking.NAME_CHANGES, 10, 0));
        assertEquals(List.of(new Ranked<>(1L, 1_000L)), RANKINGS.page(Ranking.LATEST_SKINS, 10, 0));
        Long ttl = FIXTURE.redis().getExpire(RankingRepository.APPLIED_KEY_PREFIX + 5);
        assertNotNull(ttl);
        assertTrue(ttl > 0 && ttl <= RankingRepository.APPLIED_MARKER_TTL.toSeconds());
    }

    @Test
    void skinsEnterTheRankingOnlyOnceTheyHaveTwoOwnersAcrossBatches() {
        RANKINGS.apply(1, skins(new SkinDelta(5, 1, true), new SkinDelta(6, 3, true), new SkinDelta(7, 2, true)));
        assertEquals(List.of(new Ranked<>(6L, 3L), new Ranked<>(7L, 2L)), RANKINGS.page(Ranking.SKINS, 10, 0));

        // Skin 5 had one owner and is absent, so a second owner makes it two and a later pair makes it four.
        RANKINGS.apply(2, skins(new SkinDelta(5, 1, false)));
        assertEquals(2, score(5));
        RANKINGS.apply(3, skins(new SkinDelta(5, 2, false), new SkinDelta(6, 1, false)));

        assertEquals(4, score(5));
        assertEquals(4, score(6));
        assertEquals(2, score(7));
    }

    @Test
    void aFreshSkinWithOneOwnerStaysOut() {
        RANKINGS.apply(1, skins(new SkinDelta(5, 1, true)));

        assertTrue(RANKINGS.page(Ranking.SKINS, 10, 0).isEmpty());
        assertEquals(Set.of(), RANKINGS.skinIdsWithAtLeastOwners(1));
    }

    @Test
    void capesAndNameChangesAddUp() {
        RANKINGS.apply(1, deltas(List.of(), List.of(new CountDelta(20, 1), new CountDelta(21, 2)), List.of(new CountDelta(100, 1)), List.of()));
        RANKINGS.apply(2, deltas(List.of(), List.of(new CountDelta(20, 2)), List.of(new CountDelta(100, 2), new CountDelta(101, 1)), List.of()));

        assertEquals(List.of(new Ranked<>(20L, 3L), new Ranked<>(21L, 2L)), RANKINGS.page(Ranking.CAPES, 10, 0));
        assertEquals(List.of(new Ranked<>(100L, 3L), new Ranked<>(101L, 1L)), RANKINGS.page(Ranking.NAME_CHANGES, 10, 0));
    }

    @Test
    void latestSkinsKeepOnlyTheNewestTenThousand() {
        List<LatestSkin> first = new ArrayList<>();
        for (int id = 1; id <= 6_000; id++) {
            first.add(new LatestSkin(id, id));
        }
        List<LatestSkin> second = new ArrayList<>();
        for (int id = 6_001; id <= 10_005; id++) {
            second.add(new LatestSkin(id, id));
        }

        RANKINGS.apply(1, deltas(List.of(), List.of(), List.of(), first));
        assertEquals(6_000, RANKINGS.count(Ranking.LATEST_SKINS, Integer.MAX_VALUE));
        RANKINGS.apply(2, deltas(List.of(), List.of(), List.of(), second));

        assertEquals(RankingRepository.LATEST_SKINS_LIMIT, RANKINGS.count(Ranking.LATEST_SKINS, Integer.MAX_VALUE));
        assertEquals(new Ranked<>(10_005L, 10_005L), RANKINGS.page(Ranking.LATEST_SKINS, 1, 0).getFirst());
        assertEquals(new Ranked<>(6L, 6L), RANKINGS.page(Ranking.LATEST_SKINS, 1, 9_999).getFirst());
    }

    @Test
    void skinIdsWithAtLeastOwnersFiltersByScore() {
        RANKINGS.apply(1, skins(new SkinDelta(1, 2, true), new SkinDelta(2, 10, true), new SkinDelta(3, 50, true)));

        assertEquals(Set.of(2L, 3L), RANKINGS.skinIdsWithAtLeastOwners(10));
        assertEquals(Set.of(1L, 2L, 3L), RANKINGS.skinIdsWithAtLeastOwners(2));
    }

    private static long score(long skinId) {
        Double score = FIXTURE.redis().opsForZSet().score(Ranking.SKINS.key(), String.valueOf(skinId));
        assertNotNull(score);
        return score.longValue();
    }

    private static RankingDeltas skins(SkinDelta... skins) {
        return deltas(List.of(skins), List.of(), List.of(), List.of());
    }

    private static RankingDeltas deltas(List<SkinDelta> skins, List<CountDelta> capes, List<CountDelta> nameChanges, List<LatestSkin> latest) {
        return new RankingDeltas(skins, capes, nameChanges, latest);
    }
}
