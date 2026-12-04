package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.ApplyOutcome;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RankingRebuilderTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final Client CLICKHOUSE = FIXTURE.client();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();
    private static final RankingRebuilder REBUILDER = FIXTURE.rankingRebuilder();

    @BeforeEach
    void emptyStores() {
        FIXTURE.reset();
    }

    @Test
    void rebuildSumsUnmergedRowsAndLeavesOutSingleOwnerSkins() throws Exception {
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (3, 4, 0), (3, 5, 0), (2, 5, 0), (4, 1, 0)");
        execute("INSERT INTO cape_totals (id, unique_owners, current_owners) VALUES (10, 3, 0), (10, 1, 0), (11, 1, 0)");
        execute("INSERT INTO player_name_changes (pid, changes) VALUES (100, 2), (100, 1), (101, 1)");
        execute("INSERT INTO skin_firsts (id, pid, at) VALUES "
                + "(1, 1, '2026-01-01 00:00:00.000'), (2, 1, '2026-03-01 00:00:00.500'), (3, 1, '2026-02-01 00:00:00.000')");

        REBUILDER.rebuild(8, () -> true);

        assertEquals(List.of(new Ranked<>(3L, 9L), new Ranked<>(2L, 5L)), RANKINGS.page(Ranking.SKINS, 10, 0));
        assertEquals(List.of(new Ranked<>(10L, 4L), new Ranked<>(11L, 1L)), RANKINGS.page(Ranking.CAPES, 10, 0));
        assertEquals(List.of(new Ranked<>(100L, 3L), new Ranked<>(101L, 1L)), RANKINGS.page(Ranking.NAME_CHANGES, 10, 0));
        assertEquals(List.of(
                new Ranked<>(2L, 1772323200500L),
                new Ranked<>(3L, 1769904000000L),
                new Ranked<>(1L, 1767225600000L)), RANKINGS.page(Ranking.LATEST_SKINS, 10, 0));
        assertTrue(RANKINGS.isBuilt());
    }

    @Test
    void rebuildKeepsOnlyTheNewestTenThousandLatestSkins() throws Exception {
        execute("INSERT INTO skin_firsts (id, pid, at) SELECT number + 1, 1, toDateTime64('2026-01-01 00:00:00', 3, 'UTC') + number FROM numbers(10005)");

        REBUILDER.rebuild(1, () -> true);

        assertEquals(RankingRepository.LATEST_SKINS_LIMIT, RANKINGS.count(Ranking.LATEST_SKINS, Integer.MAX_VALUE));
        assertEquals(10_005L, RANKINGS.page(Ranking.LATEST_SKINS, 1, 0).getFirst().id());
        assertEquals(6L, RANKINGS.page(Ranking.LATEST_SKINS, 1, 9_999).getFirst().id());
    }

    @Test
    void rebuildReplacesWhatRedisHeldAndMarksTheBatchAsApplied() throws Exception {
        FIXTURE.redis().opsForZSet().add(Ranking.SKINS.key(), "99", 50);
        FIXTURE.redis().opsForZSet().add(Ranking.CAPES.key(), "98", 50);
        FIXTURE.redis().opsForZSet().add(Ranking.SKINS.stagingKey(), "97", 50);
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (3, 2, 0)");

        REBUILDER.rebuild(4, () -> true);

        assertEquals(List.of(new Ranked<>(3L, 2L)), RANKINGS.page(Ranking.SKINS, 10, 0));
        assertEquals(0, RANKINGS.count(Ranking.CAPES, Integer.MAX_VALUE));
        assertFalse(FIXTURE.redis().hasKey(Ranking.SKINS.stagingKey()));
        assertEquals(ApplyOutcome.DUPLICATE, RANKINGS.apply(4, new RankingDeltas(List.of(new RankingDeltas.SkinDelta(3, 1, false)), List.of(), List.of(), List.of())));
        assertEquals(Set.of(3L), RANKINGS.skinIdsWithAtLeastOwners(2));
    }

    @Test
    void lostLockStopsBeforeAnythingIsSwappedIn() throws Exception {
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (3, 2, 0)");

        assertThrows(IllegalStateException.class, () -> REBUILDER.rebuild(4, () -> false));

        assertFalse(RANKINGS.isBuilt());
        assertEquals(0, RANKINGS.count(Ranking.SKINS, Integer.MAX_VALUE));
    }

    private static void execute(String sql) throws ExecutionException, InterruptedException {
        CLICKHOUSE.execute(sql).get();
    }
}
