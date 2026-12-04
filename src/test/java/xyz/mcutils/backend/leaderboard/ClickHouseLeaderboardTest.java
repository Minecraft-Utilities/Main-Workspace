package xyz.mcutils.backend.leaderboard;

import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import xyz.mcutils.backend.common.Pagination;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.leaderboard.Leaderboard.Ranked;
import xyz.mcutils.backend.leaderboard.impl.player.submitteduuids.SubmittedUuidsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.VanillaSkinSeeder;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending24hSkinsLeaderboard;
import xyz.mcutils.backend.leaderboard.impl.skin.trending.Trending7dSkinsLeaderboard;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.SkinRepository;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ClickHouseLeaderboardTest {
    private static final List<String> TABLES = List.of(
            "skin_equips_window", "vanilla_skins", "skin_trending_7d_ranking", "skin_trending_24h_ranking");

    private static final Client client = EventStoreFixture.get().client();

    @BeforeEach
    void emptyTables() {
        for (String table : TABLES) {
            execute("TRUNCATE TABLE " + table);
        }
    }

    @Test
    void trendingCountsDistinctRecentEquippersAndSkipsVanillaAndOldEquips() {
        execute("INSERT INTO vanilla_skins (id) VALUES (50)");
        execute("INSERT INTO skin_equips_window (skin_id, pid, at) VALUES "
                + "(50, 1, now()), (50, 2, now()), (50, 3, now()), (50, 4, now()), "
                + "(60, 1, now()), (60, 2, now()), (60, 3, now()), (60, 9, now() - INTERVAL 10 DAY), "
                + "(63, 1, now()), (63, 2, now()), "
                + "(61, 1, now()), (61, 2, now()), "
                + "(62, 1, now() - INTERVAL 10 DAY), (62, 2, now() - INTERVAL 10 DAY)");
        refresh("skin_trending_7d_ranking");

        Trending7dSkinsLeaderboard leaderboard = new Trending7dSkinsLeaderboard(client);

        assertEquals(List.of(new Ranked<>(60L, 3L), new Ranked<>(61L, 2L), new Ranked<>(63L, 2L)), leaderboard.page(10, 0));
        assertEquals(3, leaderboard.count(Integer.MAX_VALUE));
    }

    @Test
    void trending24hIgnoresEquipsOlderThanADay() {
        execute("INSERT INTO skin_equips_window (skin_id, pid, at) VALUES "
                + "(70, 1, now()), (70, 2, now() - INTERVAL 2 DAY), (70, 3, now() - INTERVAL 3 DAY), "
                + "(71, 1, now()), (71, 2, now() - INTERVAL 1 HOUR)");
        refresh("skin_trending_24h_ranking");

        assertEquals(List.of(new Ranked<>(71L, 2L), new Ranked<>(70L, 1L)), new Trending24hSkinsLeaderboard(client).page(10, 0));
    }

    @Test
    void pagesCountsAndRankLookups() {
        StringBuilder values = new StringBuilder();
        for (int id = 1; id <= 25; id++) {
            for (int pid = 1; pid <= 26 - id; pid++) {
                values.append(values.isEmpty() ? "" : ", ").append("(").append(id).append(", ").append(pid).append(", now())");
            }
        }
        execute("INSERT INTO skin_equips_window (skin_id, pid, at) VALUES " + values);
        refresh("skin_trending_7d_ranking");

        Trending7dSkinsLeaderboard leaderboard = new Trending7dSkinsLeaderboard(client);

        assertEquals(List.of(6L, 7L, 8L), leaderboard.page(3, 5).stream().map(Ranked::id).toList());
        assertEquals(List.of(25L), leaderboard.page(20, 24).stream().map(Ranked::id).toList());
        assertTrue(leaderboard.page(20, 25).isEmpty());
        assertEquals(25, leaderboard.page(Integer.MAX_VALUE, 0).size());
        assertEquals(25, leaderboard.count(Integer.MAX_VALUE));
        assertEquals(10, leaderboard.count(10));
    }

    @Test
    void emptyRankingHasNoPagesAndZeroTotal() {
        refresh("skin_trending_7d_ranking");

        Trending7dSkinsLeaderboard leaderboard = new Trending7dSkinsLeaderboard(client);

        assertTrue(leaderboard.page(10, 0).isEmpty());
        assertEquals(0, leaderboard.count(Integer.MAX_VALUE));
    }

    @Test
    void pageOneOfAnEmptyClickHouseLeaderboardIsAnEmptyPage() {
        refresh("skin_trending_7d_ranking");

        Pagination.Page<Ranked<Long>> page = firstPage(new Trending7dSkinsLeaderboard(client));

        assertTrue(page.getItems().isEmpty());
        assertEquals(0, page.getTotalItems());
        assertEquals(0, page.getTotalPages());
    }

    @Test
    void pageOneOfAnEmptyTableLeaderboardIsAnEmptyPage() {
        EventStoreFixture.get().reset();

        Pagination.Page<Ranked<Long>> page = firstPage(new SubmittedUuidsLeaderboard(JdbcClient.create(EventStoreFixture.get().dataSource())));

        assertTrue(page.getItems().isEmpty());
        assertEquals(0, page.getTotalItems());
        assertEquals(0, page.getTotalPages());
    }

    @Test
    void refreshReplacesTheRankingInsteadOfAppending() {
        execute("INSERT INTO skin_equips_window (skin_id, pid, at) VALUES "
                + "(1, 1, now()), (1, 2, now()), (1, 3, now()), (2, 1, now()), (2, 2, now())");
        refresh("skin_trending_7d_ranking");
        execute("INSERT INTO skin_equips_window (skin_id, pid, at) VALUES (2, 3, now()), (2, 4, now())");
        refresh("skin_trending_7d_ranking");

        assertEquals(List.of(new Ranked<>(2L, 4L), new Ranked<>(1L, 3L)), new Trending7dSkinsLeaderboard(client).page(10, 0));
    }

    @Test
    void seederInsertsVanillaSkinIdsOnceEvenWhenRunTwice() {
        SkinRow first = mock(SkinRow.class);
        when(first.getId()).thenReturn(7L);
        SkinRow second = mock(SkinRow.class);
        when(second.getId()).thenReturn(9L);
        SkinRepository skinRepository = mock(SkinRepository.class);
        when(skinRepository.findByTextureIdIn(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(List.of(first, second));

        VanillaSkinSeeder seeder = new VanillaSkinSeeder(skinRepository, client, 60_000);
        seeder.seed();
        seeder.seed();

        Set<Long> ids = Set.copyOf(client.queryAll("SELECT id FROM vanilla_skins FINAL").stream().map((row) -> row.getLong("id")).toList());
        assertEquals(Set.of(7L, 9L), ids);
        assertEquals(2, client.queryAll("SELECT id FROM vanilla_skins FINAL").size());
    }

    @Test
    void seederSwallowsAnUnreachableClickHouse() {
        SkinRow skin = mock(SkinRow.class);
        when(skin.getId()).thenReturn(7L);
        SkinRepository skinRepository = mock(SkinRepository.class);
        when(skinRepository.findByTextureIdIn(org.mockito.ArgumentMatchers.anyCollection())).thenReturn(List.of(skin));
        Client unreachable = new Client.Builder()
                .addEndpoint("http://127.0.0.1:1")
                .setUsername("mcutils")
                .setPassword("mcutils")
                .setConnectTimeout(500, java.time.temporal.ChronoUnit.MILLIS)
                .setMaxRetries(0)
                .build();

        try (unreachable) {
            new VanillaSkinSeeder(skinRepository, unreachable, 5_000).seed();
        }

        assertEquals(0, client.queryAll("SELECT id FROM vanilla_skins").size());
    }

    private static Pagination.Page<Ranked<Long>> firstPage(Leaderboard<Long> leaderboard) {
        return new Pagination<Ranked<Long>>()
                .setItemsPerPage(10)
                .setTotalItems(leaderboard.count(Integer.MAX_VALUE))
                .getPage(1, (callback) -> leaderboard.page(callback.limit(), callback.skip()));
    }

    private static void execute(String sql) {
        try {
            client.execute(sql).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException(sql, exception);
        }
    }

    private static void refresh(String ranking) {
        execute("SYSTEM REFRESH VIEW " + ranking + "_refresh");
        execute("SYSTEM WAIT VIEW " + ranking + "_refresh");
    }
}
