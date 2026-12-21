package xyz.mcutils.backend.event;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.leaderboard.impl.cape.top.TopCapesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.player.namechanges.NameChangesLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.latest.LatestSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.top.TopSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending24hSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending7dSkinsLeaderboard;
import xyz.mcutils.backend.model.domain.skin.VanillaSkinTextureIds;
import xyz.mcutils.backend.repository.postgres.CosmeticFamily;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class RankingRebuilderTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final JdbcTemplate JDBC = FIXTURE.jdbc();
    private static final RankingRepository RANKINGS = FIXTURE.rankings();
    private static final RankingRebuilder REBUILDER = FIXTURE.rankingRebuilder();
    private static final Instant FIRST_SEEN = Instant.parse("2026-06-01T12:00:00Z");

    @BeforeEach
    void emptyStores() {
        FIXTURE.flushRedis();
        JDBC.execute("TRUNCATE cosmetic_read, cosmetic_rank_dirty, player_name_log, player_name_change_counts, skin_equip_log, skins RESTART IDENTITY CASCADE");
    }

    @Test
    void rebuildRanksSkinsWithTwoOwnersAndEveryCape() {
        insertCosmetic(CosmeticFamily.SKIN, 3, 9, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.SKIN, 1, 5, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.SKIN, 4, 1, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.CAPE, 10, 3, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.CAPE, 11, 1, FIRST_SEEN);

        REBUILDER.rebuild();

        assertEquals(List.of(new Ranked<>(3L, 9L), new Ranked<>(1L, 5L)), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(10L, 3L), new Ranked<>(11L, 1L)), new TopCapesLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void rebuildCountsNameChangesAfterTheFirstName() {
        JDBC.update("INSERT INTO player_name_log (pid, name, at) VALUES (100, 'a', ?), (100, 'b', ?), (100, 'c', ?), (101, 'x', ?)",
                FIRST_SEEN.atOffset(ZoneOffset.UTC), FIRST_SEEN.plusSeconds(60).atOffset(ZoneOffset.UTC),
                FIRST_SEEN.plusSeconds(120).atOffset(ZoneOffset.UTC), FIRST_SEEN.atOffset(ZoneOffset.UTC));

        REBUILDER.rebuild();

        assertEquals(List.of(new Ranked<>(100L, 2L)), new NameChangesLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void nameChangeCutoffUsesRedisMemberOrderForTiedScores() {
        JDBC.update("INSERT INTO player_name_change_counts SELECT pid, 5 FROM generate_series(1000, 1998) pid");
        JDBC.update("INSERT INTO player_name_change_counts VALUES (9, 4), (80, 4), (9999, 3)");

        REBUILDER.rebuild();

        assertEquals(1000, RANKINGS.count(Ranking.NAME_CHANGES, Integer.MAX_VALUE));
        assertEquals(List.of(new Ranked<>(9L, 4L)), RANKINGS.page(Ranking.NAME_CHANGES, 20, 999));
    }

    @Test
    void rebuildRanksTheNewestSkinsFirst() {
        insertCosmetic(CosmeticFamily.SKIN, 1, 2, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.SKIN, 2, 2, FIRST_SEEN.plusSeconds(3600));
        insertCosmetic(CosmeticFamily.SKIN, 3, 2, FIRST_SEEN.minusSeconds(86_400));

        REBUILDER.rebuild();

        assertEquals(List.of(
                new Ranked<>(2L, FIRST_SEEN.plusSeconds(3600).toEpochMilli()),
                new Ranked<>(1L, FIRST_SEEN.toEpochMilli()),
                new Ranked<>(3L, FIRST_SEEN.minusSeconds(86_400).toEpochMilli())), new LatestSkinsLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void rebuildCountsDistinctRecentEquippersAndSkipsVanillaSkins() {
        JDBC.update("INSERT INTO skins (id, texture_id, model, legacy, first_seen) VALUES (5, convert_to(?, 'UTF8'), 'DEFAULT', false, now())",
                VanillaSkinTextureIds.ALL.iterator().next());
        JDBC.update("INSERT INTO skin_equip_log (skin_id, pid, at) VALUES "
                + "(3, 1, now() - interval '2 days'), (3, 2, now() - interval '2 days'), (3, 1, now() - interval '1 hour'), "
                + "(4, 9, now() - interval '1 hour'), (5, 1, now() - interval '1 hour')");

        REBUILDER.rebuild();

        // Equal scores come back in Redis's stable reverse-lexicographic member order, so 4 ranks above 3.
        assertEquals(List.of(new Ranked<>(4L, 1L), new Ranked<>(3L, 1L)), new Trending24hSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(3L, 2L), new Ranked<>(4L, 1L)), new Trending7dSkinsLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void rebuildDropsEquipsOlderThanTheRetention() {
        JDBC.update("INSERT INTO skin_equip_log (skin_id, pid, at) VALUES (3, 1, now() - interval '9 days'), (3, 2, now() - interval '1 hour')");

        REBUILDER.rebuild();

        assertEquals(1, JDBC.queryForObject("SELECT count(*) FROM skin_equip_log", Integer.class));
    }

    @Test
    void rebuildWithNothingInPostgresEmptiesThePreviousRankings() {
        insertCosmetic(CosmeticFamily.SKIN, 7, 3, FIRST_SEEN);
        REBUILDER.rebuild();
        JDBC.execute("TRUNCATE cosmetic_read");

        REBUILDER.rebuild();

        assertEquals(List.of(), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(), new LatestSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(), RANKINGS.page(Ranking.TRENDING_24H, 10, 0));
    }

    @Test
    void refreshAppliesCosmeticChangesIncrementallyWithoutRebuildingTheRest() {
        insertCosmetic(CosmeticFamily.SKIN, 1, 2, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.SKIN, 2, 1, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.CAPE, 10, 1, FIRST_SEEN);
        REBUILDER.rebuild();
        assertEquals(List.of(new Ranked<>(1L, 2L)), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(2L, FIRST_SEEN.toEpochMilli()), new Ranked<>(1L, FIRST_SEEN.toEpochMilli())),
                new LatestSkinsLeaderboard(RANKINGS).page(10, 0));

        // Crossing the owner floor down and up, and a new first sighting, all go through the dirty queue.
        JDBC.update("UPDATE cosmetic_read SET unique_owners = 1 WHERE kind = ? AND id = 1", CosmeticFamily.SKIN.code());
        JDBC.update("UPDATE cosmetic_read SET unique_owners = 3, first_at = ? WHERE kind = ? AND id = 2",
                FIRST_SEEN.plusSeconds(60).atOffset(ZoneOffset.UTC), CosmeticFamily.SKIN.code());
        REBUILDER.refresh();

        assertEquals(List.of(new Ranked<>(2L, 3L)), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(2L, FIRST_SEEN.plusSeconds(60).toEpochMilli()), new Ranked<>(1L, FIRST_SEEN.toEpochMilli())),
                new LatestSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(0, JDBC.queryForObject("SELECT count(*) FROM cosmetic_rank_dirty", Integer.class));
    }

    @Test
    void refreshPublishesTrendingAndNameChangesWhileKeepingIncrementalSkins() {
        insertCosmetic(CosmeticFamily.SKIN, 1, 2, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.CAPE, 10, 1, FIRST_SEEN);
        REBUILDER.rebuild();
        JDBC.update("INSERT INTO skin_equip_log (skin_id, pid, at) VALUES (3, 1, now() - interval '1 hour'), (3, 2, now() - interval '2 days')");
        JDBC.update("INSERT INTO cosmetic_read (kind, id, unique_owners, current_owners, first_pid, first_at) VALUES (?, 4, 5, 5, 1, ?)",
                CosmeticFamily.SKIN.code(), FIRST_SEEN.atOffset(ZoneOffset.UTC));
        JDBC.update("INSERT INTO player_name_log (pid, name, at) VALUES (100, 'First', ?), (100, 'Second', ?)",
                FIRST_SEEN.atOffset(ZoneOffset.UTC), FIRST_SEEN.plusSeconds(60).atOffset(ZoneOffset.UTC));

        REBUILDER.refresh();

        assertEquals(List.of(new Ranked<>(4L, 5L), new Ranked<>(1L, 2L)), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(3L, 1L)), new Trending24hSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(3L, 2L)), new Trending7dSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(100L, 1L)), new NameChangesLeaderboard(RANKINGS).page(10, 0));
    }

    @Test
    void refreshRebuildsWhenAnIncrementallyMaintainedRankingIsMissing() {
        insertCosmetic(CosmeticFamily.SKIN, 1, 2, FIRST_SEEN);
        insertCosmetic(CosmeticFamily.CAPE, 10, 1, FIRST_SEEN);
        REBUILDER.rebuild();
        FIXTURE.redis().delete(Ranking.SKINS.key());

        REBUILDER.refresh();

        assertEquals(List.of(new Ranked<>(1L, 2L)), new TopSkinsLeaderboard(RANKINGS).page(10, 0));
        assertEquals(List.of(new Ranked<>(10L, 1L)), new TopCapesLeaderboard(RANKINGS).page(10, 0));
    }

    private static void insertCosmetic(CosmeticFamily family, long id, long uniqueOwners, Instant firstAt) {
        JDBC.update("INSERT INTO cosmetic_read (kind, id, unique_owners, current_owners, first_pid, first_at) VALUES (?, ?, ?, ?, ?, ?)",
                family.code(), id, uniqueOwners, uniqueOwners, 1L, OffsetDateTime.ofInstant(firstAt, ZoneOffset.UTC));
    }
}
