package xyz.mcutils.backend.leaderboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.leaderboard.impl.cape.top.TopCapesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.namechanges.NameChangesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.latest.LatestSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.top.TopSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending24hSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending7dSkinsLeaderboard;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RedisLeaderboardTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();

    @BeforeEach
    void emptyRedis() {
        FIXTURE.flushRedis();
    }

    @Test
    void topSkinsRankByOwners() {
        publish(Map.of(Ranking.SKINS, List.of(new Ranked<>(1L, 5L), new Ranked<>(3L, 9L))));

        TopSkinsLeaderboard leaderboard = new TopSkinsLeaderboard(RANKINGS);

        assertEquals("TOP", leaderboard.key());
        assertEquals(List.of(new Ranked<>(3L, 9L), new Ranked<>(1L, 5L)), leaderboard.page(10, 0));
        assertEquals(2, leaderboard.count(Integer.MAX_VALUE));
    }

    @Test
    void topCapesRankEveryCape() {
        publish(Map.of(Ranking.CAPES, List.of(new Ranked<>(10L, 3L), new Ranked<>(11L, 7L), new Ranked<>(13L, 1L))));

        assertEquals(List.of(11L, 10L, 13L), new TopCapesLeaderboard(RANKINGS).page(10, 0).stream().map(Ranked::id).toList());
    }

    @Test
    void latestSkinsRankNewestFirstWithEpochMillisValues() {
        publish(Map.of(Ranking.LATEST_SKINS, List.of(
                new Ranked<>(1L, 1767225600000L), new Ranked<>(2L, 1772323200500L), new Ranked<>(3L, 1769904000000L))));

        assertEquals(List.of(
                new Ranked<>(2L, 1772323200500L),
                new Ranked<>(3L, 1769904000000L),
                new Ranked<>(1L, 1767225600000L)), new LatestSkinsLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void nameChangesRankPlayersByTheirChanges() {
        publish(Map.of(Ranking.NAME_CHANGES, List.of(new Ranked<>(100L, 2L), new Ranked<>(101L, 5L))));

        assertEquals(List.of(new Ranked<>(101L, 5L), new Ranked<>(100L, 2L)), new NameChangesLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void trendingLeaderboardsServeTheirOwnWindows() {
        publish(Map.of(
                Ranking.TRENDING_24H, List.of(new Ranked<>(4L, 1L)),
                Ranking.TRENDING_7D, List.of(new Ranked<>(3L, 2L), new Ranked<>(4L, 1L))));

        assertEquals(List.of(new Ranked<>(4L, 1L)), new Trending24hSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(3L, 2L), new Ranked<>(4L, 1L)), new Trending7dSkinsLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void pagesAndCountsHonourOffsetLimitAndCap() {
        publish(Map.of(Ranking.SKINS, List.of(new Ranked<>(1L, 4L), new Ranked<>(2L, 3L), new Ranked<>(3L, 2L))));

        TopSkinsLeaderboard leaderboard = new TopSkinsLeaderboard(RANKINGS);

        assertEquals(List.of(new Ranked<>(2L, 3L), new Ranked<>(3L, 2L)), leaderboard.page(2, 1));
        assertEquals(2, leaderboard.count(2));
    }

    @Test
    void anEmptyRankingIsAnEmptyFirstPage() {
        publish(Map.of());

        assertEquals(List.of(), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(0, new TopSkinsLeaderboard(RANKINGS).count(Integer.MAX_VALUE));
    }

    /**
     * Publishes exactly the given rankings, emptying every other one, the way the rankings refresh does.
     */
    private static void publish(Map<Ranking, List<Ranked<Long>>> rankings) {
        RANKINGS.discardStaging();
        rankings.forEach(RANKINGS::stage);
        RANKINGS.publishStaged();
    }
}
