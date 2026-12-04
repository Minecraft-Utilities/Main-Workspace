package xyz.mcutils.backend.leaderboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.event.RankingDeltas;
import xyz.mcutils.backend.event.RankingDeltas.CountDelta;
import xyz.mcutils.backend.event.RankingDeltas.LatestSkin;
import xyz.mcutils.backend.event.RankingDeltas.SkinDelta;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.leaderboard.impl.cape.top.TopCapesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.namechanges.NameChangesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.latest.LatestSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.top.TopSkinsLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RedisLeaderboardTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();

    @BeforeEach
    void emptyRedisAndMarkBuilt() {
        FIXTURE.flushRedis();
        FIXTURE.redis().opsForValue().set(RankingRepository.BUILT_KEY, "1");
    }

    @Test
    void topSkinsRankByOwnersAndLeaveOutSingleOwnerSkins() {
        RANKINGS.apply(1, new RankingDeltas(
                List.of(new SkinDelta(3, 9, true), new SkinDelta(1, 5, true), new SkinDelta(4, 1, true)), List.of(), List.of(), List.of()));

        TopSkinsLeaderboard leaderboard = new TopSkinsLeaderboard(RANKINGS);

        assertEquals("TOP", leaderboard.key());
        assertEquals(List.of(new Ranked<>(3L, 9L), new Ranked<>(1L, 5L)), leaderboard.page(10, 0));
        assertEquals(2, leaderboard.count(Integer.MAX_VALUE));
    }

    @Test
    void topCapesRankEveryCape() {
        RANKINGS.apply(1, new RankingDeltas(List.of(), List.of(
                new CountDelta(10, 3), new CountDelta(11, 7), new CountDelta(13, 1)), List.of(), List.of()));

        TopCapesLeaderboard leaderboard = new TopCapesLeaderboard(RANKINGS);

        assertEquals(List.of(11L, 10L, 13L), leaderboard.page(10, 0).stream().map(Ranked::id).toList());
        assertEquals(3, leaderboard.count(Integer.MAX_VALUE));
    }

    @Test
    void latestSkinsRankNewestFirstWithEpochMillisValues() {
        RANKINGS.apply(1, new RankingDeltas(List.of(), List.of(), List.of(), List.of(
                new LatestSkin(1, 1767225600000L), new LatestSkin(2, 1772323200500L), new LatestSkin(3, 1769904000000L))));

        assertEquals(List.of(
                new Ranked<>(2L, 1772323200500L),
                new Ranked<>(3L, 1769904000000L),
                new Ranked<>(1L, 1767225600000L)), new LatestSkinsLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void nameChangesRankPlayersByTheirChanges() {
        RANKINGS.apply(1, new RankingDeltas(List.of(), List.of(), List.of(
                new CountDelta(100, 3), new CountDelta(101, 4), new CountDelta(102, 1)), List.of()));

        assertEquals(List.of(new Ranked<>(101L, 4L), new Ranked<>(100L, 3L), new Ranked<>(102L, 1L)),
                new NameChangesLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void pagesAndCountsHonourOffsetLimitAndCap() {
        List<CountDelta> capes = new ArrayList<>();
        for (int id = 1; id <= 25; id++) {
            capes.add(new CountDelta(id, 1000 - id));
        }
        RANKINGS.apply(1, new RankingDeltas(List.of(), capes, List.of(), List.of()));

        TopCapesLeaderboard leaderboard = new TopCapesLeaderboard(RANKINGS);

        assertEquals(List.of(6L, 7L, 8L), leaderboard.page(3, 5).stream().map(Ranked::id).toList());
        assertEquals(List.of(25L), leaderboard.page(20, 24).stream().map(Ranked::id).toList());
        assertTrue(leaderboard.page(20, 25).isEmpty());
        assertEquals(25, leaderboard.page(Integer.MAX_VALUE, 0).size());
        assertEquals(25, leaderboard.count(Integer.MAX_VALUE));
        assertEquals(10, leaderboard.count(10));
    }

    @Test
    void equalValuesKeepAStableOrderAcrossPages() {
        List<CountDelta> capes = new ArrayList<>();
        for (int id = 1; id <= 12; id++) {
            capes.add(new CountDelta(id, 5));
        }
        RANKINGS.apply(1, new RankingDeltas(List.of(), capes, List.of(), List.of()));
        TopCapesLeaderboard leaderboard = new TopCapesLeaderboard(RANKINGS);

        List<Long> paged = new ArrayList<>();
        for (int offset = 0; offset < 12; offset += 5) {
            leaderboard.page(5, offset).forEach((entry) -> paged.add(entry.id()));
        }

        assertEquals(leaderboard.page(12, 0).stream().map(Ranked::id).toList(), paged);
        assertEquals(12, paged.stream().distinct().count());
    }

    @Test
    void anEmptyRankingIsAnEmptyFirstPage() {
        TopSkinsLeaderboard leaderboard = new TopSkinsLeaderboard(RANKINGS);

        Pagination.Page<Ranked<Long>> page = new Pagination<Ranked<Long>>()
                .setItemsPerPage(10)
                .setTotalItems(leaderboard.count(Integer.MAX_VALUE))
                .getPage(1, (callback) -> leaderboard.page(callback.limit(), callback.skip()));

        assertTrue(page.getItems().isEmpty());
        assertEquals(0, page.getTotalItems());
        assertEquals(0, page.getTotalPages());
    }
}
