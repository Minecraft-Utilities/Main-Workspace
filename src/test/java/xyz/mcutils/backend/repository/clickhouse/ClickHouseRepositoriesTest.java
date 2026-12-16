package xyz.mcutils.backend.repository.clickhouse;

import com.clickhouse.client.api.Client;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.EventStoreFixture;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository.Counts;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository.FirstOwner;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository.Order;
import xyz.mcutils.backend.repository.clickhouse.OwnerRepository.Owner;
import xyz.mcutils.backend.event.PlayerHistory;
import xyz.mcutils.backend.event.PlayerHistory.Entry;
import xyz.mcutils.backend.model.domain.player.history.UsernameHistory;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.OwnerPair;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository.StoredPosition;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository.Rates;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository.Totals;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ClickHouseRepositoriesTest {
    private static final List<String> TABLES = List.of(
            "events", "skin_owners", "cape_owners", "skin_heads", "cape_heads", "skin_totals", "cape_totals", "skin_firsts",
            "cape_firsts", "stats_minutely", "stats_totals");

    private static final Client client = EventStoreFixture.get().client();

    @BeforeEach
    void emptyTables() {
        for (String table : TABLES) {
            execute("TRUNCATE TABLE " + table);
        }
    }

	@Test
	void historiesMatchPerKindOrderingAndRetainOnlyFirstSightings() {
		EventStoreFixture.get().reset();
		execute("""
				INSERT INTO events (id, pid, kind, value, at) VALUES
				(11, 1, 'skin', 8, '2026-01-01 00:00:00.000'), (10, 1, 'skin', 7, '2026-01-01 00:00:00.000'),
				(12, 1, 'skin', 7, '2026-01-02 00:00:00.000'), (13, 1, 'cape', 20, '2026-01-01 00:00:00.000'),
				(14, 1, 'cape', NULL, '2026-01-02 00:00:00.000'), (15, 1, 'cape', 20, '2026-01-02 00:00:00.000'),
				(16, 1, 'name', '123', '2026-01-01 00:00:00.000'), (17, 1, 'name', '0042', '2026-01-01 00:00:00.000'),
				(18, 1, 'name', 'Steve', '2026-01-02 00:00:00.000'), (19, 2, 'skin', 9, '2026-01-02 00:00:00.000')
				""");
		Instant first = Instant.parse("2026-01-01T00:00:00Z");
		Instant second = Instant.parse("2026-01-02T00:00:00Z");
		EventStoreFixture.get().backfill();
		Map<Long, PlayerHistory> histories = EventStoreFixture.get().histories().histories(List.of(1L, 2L, 404L));
		assertEquals(Set.of(1L, 2L), histories.keySet());
		assertEquals(List.of(new Entry<>(10, first.toEpochMilli(), 7L), new Entry<>(11, first.toEpochMilli(), 8L)), histories.get(1L).skins());
		assertEquals(List.of(new Entry<>(13, first.toEpochMilli(), 20L)), histories.get(1L).capes());
		assertEquals(List.of(new Entry<>(19, second.toEpochMilli(), 9L)), histories.get(2L).skins());
		assertEquals(List.of(new UsernameHistory("Steve", "0042", second), new UsernameHistory("0042", "123", first),
				new UsernameHistory("123", null, first)), List.copyOf(histories.get(1L).usernameHistory()));
	}

    @Test
    void ownerPagesWalkFromEitherEndIncludingTheDeepestPage() {
        insertOwners("skin_owners", 1, 10);
        insertOwners("skin_owners", 2, 4);
        OwnerRepository repository = new OwnerRepository(client);

		assertEquals(List.of(owner(10), owner(9), owner(8)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 0, 3));
		assertEquals(List.of(owner(7), owner(6), owner(5)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 3, 3));
		assertEquals(List.of(owner(1)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 9, 3));
		assertEquals(List.of(owner(2), owner(1)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 8, 5));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 10, 3));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 12, 3));

		assertEquals(List.of(owner(1), owner(2), owner(3)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.OLDEST_FIRST, 0, 3));
		assertEquals(List.of(owner(9), owner(10)), repository.page(CosmeticFamily.SKIN, 1, 10, Order.OLDEST_FIRST, 8, 5));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 1, 10, Order.OLDEST_FIRST, 10, 3));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 404, 0, Order.NEWEST_FIRST, 0, 3));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 404, 0, Order.OLDEST_FIRST, 0, 3));
    }

	@Test
	void neitherDirectionExposesUncommittedOrdinals() {
		insertOwners("skin_owners", 1, 4);
		OwnerRepository repository = new OwnerRepository(client);
		assertEquals(List.of(owner(1), owner(2)), repository.page(CosmeticFamily.SKIN, 1, 2, Order.OLDEST_FIRST, 0, 5));
		assertEquals(List.of(owner(2), owner(1)), repository.page(CosmeticFamily.SKIN, 1, 2, Order.NEWEST_FIRST, 0, 5));
	}

    @Test
    void capeOwnersLiveInTheirOwnTable() {
        insertOwners("cape_owners", 1, 3);
        OwnerRepository repository = new OwnerRepository(client);

		assertEquals(List.of(owner(3), owner(2)), repository.page(CosmeticFamily.CAPE, 1, 3, Order.NEWEST_FIRST, 0, 2));
		assertEquals(List.of(), repository.page(CosmeticFamily.SKIN, 1, 10, Order.NEWEST_FIRST, 0, 2));
    }

    @Test
    void ownerCountsSumUnmergedPartsAndFirstOwnerComesFromFirsts() {
		EventStoreFixture.get().reset();
        execute("SYSTEM STOP MERGES skin_totals");
        try {
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (5, 3, 2)");
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (5, 1, -1)");
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (6, 9, 9)");
            execute("INSERT INTO cape_totals (id, unique_owners, current_owners) VALUES (5, 100, 100)");
            execute("INSERT INTO skin_firsts (id, pid, at) VALUES (5, 77, '2026-01-01 00:00:00.250')");
			assertEquals(3, client.queryAll("SELECT count() AS parts FROM system.parts WHERE table = 'skin_totals' AND active").getFirst().getLong("parts"));
			EventStoreFixture.get().backfill();
			CosmeticReadRepository repository = EventStoreFixture.get().cosmetics();
			FirstOwner first = new FirstOwner(77, Instant.parse("2026-01-01T00:00:00.250Z"));
			assertEquals(new Counts(4, 1, Optional.of(first)), repository.counts(CosmeticFamily.SKIN, 5));
			assertEquals(new Counts(100, 100, Optional.empty()), repository.counts(CosmeticFamily.CAPE, 5));
			assertEquals(new Counts(0, 0, Optional.empty()), repository.counts(CosmeticFamily.SKIN, 404));
			assertEquals(Map.of(5L, 4L, 6L, 9L), repository.uniqueOwners(CosmeticFamily.SKIN, List.of(5L, 6L, 404L)));
        } finally {
            execute("SYSTEM START MERGES skin_totals");
        }
    }

    @Test
    void statsTotalsSumUnmergedRows() {
        execute("INSERT INTO stats_totals (players, skins, capes, name_changes) VALUES (10, 20, 30, 40)");
        execute("INSERT INTO stats_totals (players, skins, capes, name_changes) VALUES (1, 2, 3, 4)");

        assertEquals(new Totals(11, 22, 33, 44), new StatsRepository(client).snapshot().totals());
    }

    @Test
    void statsTotalsAreZeroWithoutRows() {
        assertEquals(new Totals(0, 0, 0, 0), new StatsRepository(client).snapshot().totals());
    }

    @Test
    void ratesAverageTheLastSixtyCompleteMinutes() {
        execute("INSERT INTO stats_minutely (minute, players, skins, capes, name_changes) VALUES "
                + "('2026-06-01 11:29:00', 1000, 1000, 1000, 1000), "
                + "('2026-06-01 11:30:00', 36, 0, 0, 0), "
                + "('2026-06-01 12:29:00', 60, 120, 0, 360), "
                + "('2026-06-01 12:30:00', 500, 500, 500, 500)");
        execute("INSERT INTO stats_minutely (minute, players, skins, capes, name_changes) VALUES ('2026-06-01 12:29:00', 60, 0, 36, 0)");
        StatsRepository repository = new StatsRepository(client, Clock.fixed(Instant.parse("2026-06-01T12:30:30Z"), ZoneOffset.UTC));

        assertEquals(new Rates(156 / 3600.0, 120 / 3600.0, 36 / 3600.0, 360 / 3600.0), repository.snapshot().rates());
    }

    @Test
    void ratesAreZeroWithoutRowsInTheWindow() {
        StatsRepository repository = new StatsRepository(client, Clock.fixed(Instant.parse("2026-06-01T12:30:30Z"), ZoneOffset.UTC));

        assertEquals(new Rates(0, 0, 0, 0), repository.snapshot().rates());
    }

    @Test
    void relayStateOnlyReadsRowsOfBatchesBeforeTheCurrentOne() {
        execute("INSERT INTO skin_owners (id, ordinal, pid, at, batch) VALUES (1, 1, 10, now64(3), 1), (1, 2, 11, now64(3), 2)");
        execute("INSERT INTO skin_heads (id, batch, ordinal) VALUES (1, 1, 1), (1, 2, 2)");
        RelayStateRepository state = new RelayStateRepository(client);
        List<OwnerPair> pairs = List.of(new OwnerPair(1, 10), new OwnerPair(1, 11), new OwnerPair(1, 12));

        assertEquals(Set.of(new OwnerPair(1, 10)), state.existingPairs(CosmeticFamily.SKIN, 2, pairs));
        assertEquals(Set.of(new OwnerPair(1, 10), new OwnerPair(1, 11)), state.existingPairs(CosmeticFamily.SKIN, 3, pairs));
        assertEquals(Map.of(), state.highestOrdinals(CosmeticFamily.SKIN, 1, List.of(1L)));
        assertEquals(Map.of(1L, 1L), state.highestOrdinals(CosmeticFamily.SKIN, 2, List.of(1L)));
        assertEquals(Map.of(1L, 2L), state.highestOrdinals(CosmeticFamily.SKIN, 3, List.of(1L, 404L)));
        assertEquals(Set.of(), state.existingPairs(CosmeticFamily.CAPE, 3, pairs));
    }

    @Test
    void relayStateHandlesABatchOfFiftyThousandPairs() {
        int count = 50_000;
        execute("INSERT INTO skin_owners (id, ordinal, pid, at, batch) SELECT number + 1, 1, number + 1, now64(3), 1 FROM numbers(" + count + ")");
        execute("INSERT INTO skin_heads (id, batch, ordinal) SELECT number + 1, 1, 1 FROM numbers(" + count + ")");
        List<OwnerPair> pairs = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (long id = 1; id <= count; id++) {
            pairs.add(new OwnerPair(id, id));
            ids.add(id);
        }
        pairs.add(new OwnerPair(1, 2));
        RelayStateRepository state = new RelayStateRepository(client);

        assertEquals(count, state.existingPairs(CosmeticFamily.SKIN, 2, pairs).size());
        assertEquals(count, state.highestOrdinals(CosmeticFamily.SKIN, 2, ids).size());
    }

    @Test
    void storedPositionIsTheHighestEventAndBatch() {
        RelayStateRepository state = new RelayStateRepository(client);
        assertEquals(new StoredPosition(0, 0), state.storedPosition());

        execute("INSERT INTO events (id, pid, kind, value, at, batch) VALUES "
                + "(4, 1, 'skin', 5, now64(3), 2), (9, 1, 'skin', 6, now64(3), 3)");

        assertEquals(new StoredPosition(9, 3), state.storedPosition());
    }

    @Test
    void rankingRefreshesListOnlyTheTrendingView() {
        List<String> views = new RankingRefreshRepository(client).refreshes().stream()
                .map(RankingRefreshRepository.RefreshState::view)
                .sorted()
                .toList();

        assertEquals(List.of("skin_trending_24h_ranking_refresh", "skin_trending_7d_ranking_refresh"), views);
    }

    @Test
    void newestFirstFirstPageReadsTheLastOrdinalOfEachId() {
        insertOwners("skin_owners", 1, 7);
        insertOwners("skin_owners", 2, 3);
        OwnerRepository repository = new OwnerRepository(client);

		assertEquals(List.of(owner(7)), repository.page(CosmeticFamily.SKIN, 1, 7, Order.NEWEST_FIRST, 0, 1));
		assertEquals(List.of(owner(3)), repository.page(CosmeticFamily.SKIN, 2, 3, Order.NEWEST_FIRST, 0, 1));
    }

    private static Owner owner(long ordinal) {
        return new Owner(1000 + ordinal, Instant.ofEpochSecond(1_700_000_000L + ordinal), ordinal);
    }

    /**
     * Writes owners 1..count of one id, one row per ordinal, pid {@code 1000 + ordinal}.
     */
    private static void insertOwners(String table, long id, long count) {
        StringBuilder values = new StringBuilder();
        for (long ordinal = 1; ordinal <= count; ordinal++) {
            values.append(ordinal > 1 ? ", " : "")
                    .append("(").append(id).append(", ").append(ordinal).append(", ").append(1000 + ordinal)
                    .append(", ").append(1_700_000_000L + ordinal).append(", 1)");
        }
        execute("INSERT INTO " + table + " (id, ordinal, pid, at, batch) VALUES " + values);
    }

    private static void execute(String sql) {
        try {
            client.execute(sql).get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(exception);
        } catch (ExecutionException exception) {
            throw new IllegalStateException(exception.getCause());
        }
    }
}
