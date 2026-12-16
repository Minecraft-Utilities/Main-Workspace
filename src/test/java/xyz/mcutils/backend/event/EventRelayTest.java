package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.metric.impl.event.EventStoreMetrics;
import xyz.mcutils.backend.repository.clickhouse.CosmeticFamily;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository.Ranking;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventRelayTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final Client CLICKHOUSE = FIXTURE.client();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00.123Z");
    // skin_equips_window has an 8 day TTL, so derived-table scenarios need timestamps that stay fresh.
    private static final Instant MINUTE_START = Instant.now().truncatedTo(ChronoUnit.MINUTES);

    // Tables in the order the relay inserts them. Each maps to a query of its logical contents:
    // summing tables are summed, so a background merge can't make two equal runs look different.
    private static final Map<String, String> SNAPSHOT_QUERIES = new LinkedHashMap<>();

    static {
        SNAPSHOT_QUERIES.put("events", "SELECT toString(tuple(*)) AS line FROM events ORDER BY line");
        SNAPSHOT_QUERIES.put("skin_equips_window", "SELECT toString(tuple(*)) AS line FROM skin_equips_window ORDER BY line");
        SNAPSHOT_QUERIES.put("player_name_changes", "SELECT toString((pid, sum(changes))) AS line FROM player_name_changes GROUP BY pid ORDER BY pid");
        SNAPSHOT_QUERIES.put("skin_owners", "SELECT toString(tuple(*)) AS line FROM skin_owners ORDER BY line");
        SNAPSHOT_QUERIES.put("cape_owners", "SELECT toString(tuple(*)) AS line FROM cape_owners ORDER BY line");
        SNAPSHOT_QUERIES.put("skin_heads", "SELECT toString(tuple(*)) AS line FROM skin_heads ORDER BY line");
        SNAPSHOT_QUERIES.put("cape_heads", "SELECT toString(tuple(*)) AS line FROM cape_heads ORDER BY line");
        SNAPSHOT_QUERIES.put("skin_firsts", "SELECT toString(tuple(*)) AS line FROM skin_firsts ORDER BY line");
        SNAPSHOT_QUERIES.put("cape_firsts", "SELECT toString(tuple(*)) AS line FROM cape_firsts ORDER BY line");
        SNAPSHOT_QUERIES.put("stats_minutely", "SELECT toString((minute, sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_minutely GROUP BY minute ORDER BY minute");
        SNAPSHOT_QUERIES.put("stats_totals", "SELECT toString((sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_totals");
        SNAPSHOT_QUERIES.put("skin_totals", "SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM skin_totals GROUP BY id ORDER BY id");
        SNAPSHOT_QUERIES.put("cape_totals", "SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM cape_totals GROUP BY id ORDER BY id");
    }

    private static Map<String, List<String>> cleanSnapshot;

    @BeforeEach
    void emptyStores() {
        FIXTURE.reset();
    }

    @Test
    void relayMovesEveryRowAndEmptiesTheOutbox() throws Exception {
        append(sampleEvents(7));

        assertTrue(FIXTURE.relay(3).relay(() -> true));

        assertEquals(0, outboxSize());
        List<GenericRecord> rows = CLICKHOUSE.queryAll("SELECT id, pid, toString(kind) AS kind, toUnixTimestamp64Milli(at) AS at FROM events ORDER BY id");
        assertEquals(7, rows.size());
        assertEquals(1, rows.getFirst().getLong("id"));
        assertEquals(101, rows.getFirst().getLong("pid"));
        assertEquals("skin", rows.getFirst().getString("kind"));
        assertEquals(NOW.toEpochMilli(), rows.getFirst().getLong("at"));
        assertEquals("cape", rows.get(1).getString("kind"));
        assertEquals("name", rows.get(2).getString("kind"));
    }

    @Test
    void nothingToRelayReportsFalseAndNeverOpensTheLockConnection() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        RelayLock counting = FIXTURE.lock(() -> {
            opened.incrementAndGet();
            return FIXTURE.dataSource().getConnection();
        });
        EventRelay relay = FIXTURE.relay(10, FIXTURE.outbox(), counting);

        assertFalse(relay.relay(() -> true));
        assertEquals(0, opened.get());

        append(sampleEvents(1));
        assertTrue(relay.relay(() -> true));
        assertEquals(1, opened.get());
    }

    @Test
    void valuesKeepTheirExactVariant() throws Exception {
        append(List.of(
                event(1, new EventPayload.NamePayload("123", true)),
                event(2, new EventPayload.SkinPayload(424242, null)),
                event(3, new EventPayload.CapePayload(null, 9L)),
                event(4, new EventPayload.CapePayload(9L, null))));

        FIXTURE.relay(10).relay(() -> true);

        List<GenericRecord> rows = CLICKHOUSE.queryAll("SELECT variantType(value) AS value_type, toString(value) AS value_text FROM events ORDER BY id");
        assertEquals("String", rows.get(0).getString("value_type"));
        assertEquals("123", rows.get(0).getString("value_text"));
        assertEquals("Int64", rows.get(1).getString("value_type"));
        assertEquals("424242", rows.get(1).getString("value_text"));
        assertEquals("None", rows.get(2).getString("value_type"));
        assertEquals("Int64", rows.get(3).getString("value_type"));
    }

    @Test
    void crashAfterInsertBeforeDeleteAppliesNothingTwice() throws Exception {
        append(sampleEvents(5));
        AtomicBoolean failDelete = new AtomicBoolean(true);
        EventOutboxRepository crashing = new EventOutboxRepository(FIXTURE.jdbc(), FIXTURE.transactionManager(), JsonMapper.builder().build()) {
            @Override
            public void deleteBatch(long batch) {
                if (failDelete.getAndSet(false)) {
                    throw new IllegalStateException("crash before delete");
                }
                super.deleteBatch(batch);
            }
        };
        EventRelay crashingRelay = FIXTURE.relay(10, crashing, FIXTURE.lock());

        assertThrows(IllegalStateException.class, () -> crashingRelay.relay(() -> true));
        assertEquals(5, eventCount());
        assertEquals(5, outboxSize());

        assertTrue(FIXTURE.relay(10).relay(() -> true));

        assertEquals(5, eventCount());
        assertEquals(5, CLICKHOUSE.queryAll("SELECT DISTINCT id FROM events").size());
        assertEquals(0, outboxSize());
    }

    @Test
    void claimedBatchIsResumedWithIdenticalContents() {
        EventOutboxRepository repository = FIXTURE.outbox();
        append(sampleEvents(5));
        long batch = repository.claimBatch(3).getAsLong();
        List<StoredEvent> claimed = repository.readBatch(batch);
        assertEquals(3, claimed.size());

        append(sampleEvents(4));

        assertEquals(OptionalLong.of(batch), repository.claimBatch(100));
        assertEquals(claimed, repository.readBatch(batch));

        repository.deleteBatch(batch);
        long next = repository.claimBatch(100).getAsLong();
        assertTrue(next > batch);
        assertEquals(6, repository.readBatch(next).size());
    }

    @Test
    void rowFromAnOpenTransactionWithALowerIdIsRelayedAfterItCommits() throws Exception {
        try (Connection writer = FIXTURE.dataSource().getConnection()) {
            writer.setAutoCommit(false);
            try (PreparedStatement statement = writer.prepareStatement(
                    "INSERT INTO event_outbox (pid, kind, payload, at) VALUES (900, 3, '{\"name\":\"late\",\"initial\":false}', now())")) {
                statement.executeUpdate();
            }
            append(sampleEvents(3));

            FIXTURE.relay(100).relay(() -> true);
            assertEquals(3, eventCount());
            assertEquals(0, CLICKHOUSE.queryAll("SELECT id FROM events WHERE pid = 900").size());

            writer.commit();
        }

        assertTrue(FIXTURE.relay(100).relay(() -> true));

        assertEquals(4, eventCount());
        List<GenericRecord> late = CLICKHOUSE.queryAll("SELECT id, toString(value) AS value_text FROM events WHERE pid = 900");
        assertEquals(1, late.size());
        assertEquals("late", late.getFirst().getString("value_text"));
        assertEquals(0, outboxSize());
    }

    @Test
    void relayThatCannotTakeTheLockDoesNothing() throws Exception {
        append(sampleEvents(3));
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        EventOutboxRepository waiting = new EventOutboxRepository(FIXTURE.jdbc(), FIXTURE.transactionManager(), JsonMapper.builder().build()) {
            @Override
            public OptionalLong claimBatch(int size) {
                holding.countDown();
                try {
                    release.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                return super.claimBatch(size);
            }
        };
        EventRelay holder = FIXTURE.relay(10, waiting, FIXTURE.lock());

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Boolean> held = executor.submit(() -> holder.relay(() -> true));
            holding.await();

            assertFalse(FIXTURE.relay(10).relay(() -> true));
            assertEquals(3, outboxSize());
            assertEquals(0, eventCount());

            release.countDown();
            assertTrue(held.get());
        }
        assertEquals(3, eventCount());
        assertEquals(0, outboxSize());
    }

    @Test
    void relaysRunningAtOnceLeaveEveryTableAsACleanRun() throws Exception {
        Map<String, List<String>> expected = cleanSnapshot();
        FIXTURE.reset();
        append(derivedScenario());

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Callable<Boolean>> runs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                EventRelay competing = FIXTURE.relay(7);
                runs.add(() -> competing.relay(() -> true));
            }
            for (Future<Boolean> run : executor.invokeAll(runs)) {
                run.get();
            }
        }
        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(expected, snapshot());
    }

    @Test
    void derivedTablesHoldTheExpectedTotalsAcrossBatches() throws Exception {
        append(derivedScenario());

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(List.of("(10,1,1)", "(10,2,2)", "(10,3,3)", "(11,1,1)", "(12,1,1)"),
                lines("SELECT toString((id, ordinal, pid)) AS line FROM skin_owners ORDER BY id, ordinal"));
        assertEquals(List.of("(20,1,1)", "(20,2,3)", "(21,1,2)"),
                lines("SELECT toString((id, ordinal, pid)) AS line FROM cape_owners ORDER BY id, ordinal"));
        assertEquals(List.of("(10,3,3)", "(11,1,0)", "(12,1,0)"),
                lines("SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM skin_totals GROUP BY id ORDER BY id"));
        assertEquals(List.of("(20,2,1)", "(21,1,1)"),
                lines("SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM cape_totals GROUP BY id ORDER BY id"));
        assertEquals(List.of("(10,1)", "(11,1)", "(12,1)"), lines("SELECT toString((id, pid)) AS line FROM skin_firsts ORDER BY id"));
        assertEquals(List.of("(20,1)", "(21,2)"), lines("SELECT toString((id, pid)) AS line FROM cape_firsts ORDER BY id"));
        assertEquals(List.of("(10,1,2)", "(10,2,3)", "(11,1,1)", "(12,2,1)"),
                lines("SELECT toString((id, batch, ordinal)) AS line FROM skin_heads ORDER BY id, batch"));
        assertEquals(List.of("(1,1)", "(2,1)"),
                lines("SELECT toString((pid, sum(changes))) AS line FROM player_name_changes GROUP BY pid ORDER BY pid"));
        assertEquals(List.of("(2,3,2,2)"),
                lines("SELECT toString((sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_totals"));
        assertEquals(List.of("(1,2,1,1)", "(1,1,1,1)"),
                lines("SELECT toString((sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_minutely GROUP BY minute ORDER BY minute"));
        assertEquals(6, eventCountOf("skin_equips_window"));
    }

    @ParameterizedTest(name = "crash after {0} in batch {1}")
    @MethodSource("crashPoints")
    void crashAfterAnyInsertThenRerunLeavesEveryTableAsACleanRun(String table, int batchIndex) throws Exception {
        Map<String, List<String>> expected = cleanSnapshot();
        FIXTURE.reset();
        append(derivedScenario());

        EventRelay crashing = FIXTURE.relayFailingAfter(7, crashAfter(table, batchIndex));
        assertThrows(IllegalStateException.class, () -> crashing.relay(() -> true));
        assertTrue(outboxSize() > 0);

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(expected, snapshot());
    }

	@ParameterizedTest
	@ValueSource(strings = {"player_history_read", "cosmetic_read", "event_outbox"})
	void postgresFailureRollsBackBothModelsAndDeletion(String table) throws Exception {
		Map<String, List<String>> expected = cleanSnapshot();
		FIXTURE.reset();
		append(derivedScenario());
		FIXTURE.jdbc().execute("""
				CREATE FUNCTION fail_completion() RETURNS trigger LANGUAGE plpgsql AS $$
				BEGIN
					RAISE EXCEPTION 'interrupted completion';
				END
				$$
				""");
		try {
			String operation = table.equals("event_outbox") ? "DELETE" : "INSERT";
			FIXTURE.jdbc().execute("CREATE TRIGGER fail_completion AFTER " + operation + " ON " + table
					+ " FOR EACH ROW EXECUTE FUNCTION fail_completion()");
			assertThrows(DataAccessException.class, () -> FIXTURE.relay(7).relay(() -> true));
			assertEquals(14, outboxSize());
			assertNoProjections();
			assertTrue(FIXTURE.rankings().isBuilt());
		} finally {
			FIXTURE.jdbc().execute("DROP FUNCTION fail_completion() CASCADE");
		}
		FIXTURE.relay(7).relay(() -> true);
		assertEquals(expected, snapshot());
		assertEquals(0, outboxSize());
	}

	@Test
	void lockLossAfterDeletionBeforeCommitRollsBackTheWholeBatch() throws Exception {
		Map<String, List<String>> expected = cleanSnapshot();
		FIXTURE.reset();
		append(derivedScenario());
		EventOutboxRepository interrupted = new EventOutboxRepository(
				FIXTURE.jdbc(), FIXTURE.transactionManager(), JsonMapper.builder().build()) {
			@Override
			void deleteBatch(long batch) {
				super.deleteBatch(batch);
				FIXTURE.jdbc().queryForList("SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted");
			}
		};
		assertThrows(IllegalStateException.class, () -> FIXTURE.relay(7, interrupted, FIXTURE.lock()).relay(() -> true));
		assertEquals(14, outboxSize());
		assertNoProjections();
		FIXTURE.relay(7).relay(() -> true);
		assertEquals(expected, snapshot());
	}

	@Test
	void snapshotCompletesAPartialClaimThenCatchesUpAndSurvivesRestart() throws Exception {
		Map<String, List<String>> expected = cleanSnapshot();
		FIXTURE.reset();
		append(derivedScenario());
		EventRelay interrupted = FIXTURE.relayFailingAfter(7, crashAfter("skin_totals", 1));
		assertThrows(IllegalStateException.class, () -> interrupted.relay(() -> true));
		assertNoProjections();
		FIXTURE.backfill();
		assertEquals(1L, FIXTURE.jdbc().queryForObject("SELECT batch FROM event_read_snapshot", Long.class));
		assertEquals(0, outboxSize());
		assertEquals(expected, snapshot());
		FIXTURE.backfill();
		assertEquals(expected, snapshot());
	}

	@Test
	void repeatedProjectionOfAnAcknowledgedBatchLeavesEveryValueUnchanged() throws Exception {
		append(derivedScenario());
		long batch = FIXTURE.outbox().claimBatch(7).orElseThrow();
		List<StoredEvent> events = FIXTURE.outbox().readBatch(batch);
		RelayBatchBuilder.RelayRows rows = RelayBatchBuilder.build(batch, events,
				RelayBatchBuilder.OwnerLookup.EMPTY, RelayBatchBuilder.OwnerLookup.EMPTY);
		FIXTURE.relay(7).relay(() -> true);
		Map<String, List<String>> expected = readModels();

		FIXTURE.histories().apply(batch, events);
		FIXTURE.cosmetics().apply(batch, CosmeticFamily.SKIN, rows.skins());
		FIXTURE.cosmetics().apply(batch, CosmeticFamily.CAPE, rows.capes());

		assertEquals(expected, readModels());
		assertEquals(0, outboxSize());
	}

	@Test
	void interruptedSnapshotNeverPublishesAPartialProjection() {
		FIXTURE.publish(derivedScenario());
		FIXTURE.jdbc().execute("TRUNCATE player_history_read, cosmetic_read");
		FIXTURE.jdbc().execute("ALTER TABLE cosmetic_read ADD CONSTRAINT reject_snapshot CHECK (false)");
		try {
			assertThrows(IllegalStateException.class, FIXTURE::backfill);
			assertNoProjections();
			assertEquals(0, FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_read_snapshot", Integer.class));
		} finally {
			FIXTURE.jdbc().execute("ALTER TABLE cosmetic_read DROP CONSTRAINT reject_snapshot");
		}
		FIXTURE.backfill();
		assertEquals(3, readModels().get("histories").size());
		assertEquals(5, readModels().get("cosmetics").size());
	}

    @Test
    void redisRankingsFollowTheRelayedBatches() throws Exception {
        append(derivedScenario());

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(clickHouseRanking("skin_totals", "unique_owners", "id", 2), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(10L, 3L), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(20L, 2L, 21L, 1L), redisRanking(Ranking.CAPES));
        assertEquals(Map.of(1L, 1L, 2L, 1L), redisRanking(Ranking.NAME_CHANGES));
        assertEquals(Map.of(10L, MINUTE_START.plusSeconds(3).toEpochMilli(), 11L, MINUTE_START.plusSeconds(6).toEpochMilli(),
                12L, MINUTE_START.plusSeconds(71).toEpochMilli()), redisRanking(Ranking.LATEST_SKINS));
        assertTrue(FIXTURE.rankings().isBuilt());
    }

    @Test
    void aSkinReachesTheRankingWhenItsSecondOwnerArrivesInALaterRun() throws Exception {
        append(List.of(new OutboxEvent(1, new EventPayload.SkinPayload(30, null), MINUTE_START)));
        FIXTURE.relay(10).relay(() -> true);
        assertEquals(Map.of(), redisRanking(Ranking.SKINS));

        append(List.of(new OutboxEvent(2, new EventPayload.SkinPayload(30, null), MINUTE_START.plusSeconds(1))));
        FIXTURE.relay(10).relay(() -> true);
        assertEquals(Map.of(30L, 2L), redisRanking(Ranking.SKINS));

        append(List.of(
                new OutboxEvent(3, new EventPayload.SkinPayload(30, null), MINUTE_START.plusSeconds(2)),
                new OutboxEvent(2, new EventPayload.SkinPayload(31, 30L), MINUTE_START.plusSeconds(3))));
        FIXTURE.relay(10).relay(() -> true);

        assertEquals(clickHouseRanking("skin_totals", "unique_owners", "id", 2), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(30L, 3L), redisRanking(Ranking.SKINS));
    }

    @Test
    void crashAfterTheRankingsWereAppliedDoesNotCountTheBatchTwice() throws Exception {
        append(derivedScenario());
        AtomicBoolean failDelete = new AtomicBoolean(true);
        EventOutboxRepository crashing = new EventOutboxRepository(FIXTURE.jdbc(), FIXTURE.transactionManager(), JsonMapper.builder().build()) {
            @Override
            public void deleteBatch(long batch) {
                if (failDelete.getAndSet(false)) {
                    throw new IllegalStateException("crash before delete");
                }
                super.deleteBatch(batch);
            }
        };

        assertThrows(IllegalStateException.class, () -> FIXTURE.relay(7, crashing, FIXTURE.lock()).relay(() -> true));
        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(Map.of(10L, 3L), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(20L, 2L, 21L, 1L), redisRanking(Ranking.CAPES));
        assertEquals(Map.of(1L, 1L, 2L, 1L), redisRanking(Ranking.NAME_CHANGES));
    }

    @Test
    void redisFailureKeepsTheBatchAndALaterRunAppliesIt() throws Exception {
        append(derivedScenario());
        RankingRepository broken = new RankingRepository(FIXTURE.redis()) {
            @Override
            public ApplyOutcome apply(long batch, RankingDeltas deltas) {
                throw new IllegalStateException("redis down");
            }
        };
        EventRelay relay = new EventRelay(FIXTURE.outbox(), FIXTURE.relayState(), CLICKHOUSE, 7, 1, 0, EventStoreFixture.LONG_QUERY_TIMEOUT_MILLIS,
				FIXTURE.lock(), new EventStoreMetrics(new PrometheusRegistry(), Clock.systemUTC()), broken, FIXTURE.rankingRebuilder(), FIXTURE.histories(), FIXTURE.cosmetics());

        assertThrows(IllegalStateException.class, () -> relay.relay(() -> true));
		assertEquals(14, outboxSize());
		assertNoProjections();

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(Map.of(10L, 3L), redisRanking(Ranking.SKINS));
        assertEquals(clickHouseRanking("cape_totals", "unique_owners", "id", 1), redisRanking(Ranking.CAPES));
    }

    @Test
    void lostRankingsAreRebuiltFromClickHouseAndLaterBatchesApplyOnTop() throws Exception {
        append(derivedScenario());
        FIXTURE.relay(7).relay(() -> true);
        FIXTURE.flushRedis();
        append(List.of(
                new OutboxEvent(4, new EventPayload.SkinPayload(10, null), MINUTE_START.plusSeconds(200)),
                new OutboxEvent(4, new EventPayload.CapePayload(21L, null), MINUTE_START.plusSeconds(201)),
                new OutboxEvent(4, new EventPayload.NamePayload("E", false), MINUTE_START.plusSeconds(202))));

        FIXTURE.relay(7).relay(() -> true);

        assertTrue(FIXTURE.rankings().isBuilt());
        assertEquals(Map.of(10L, 4L), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(20L, 2L, 21L, 2L), redisRanking(Ranking.CAPES));
        assertEquals(Map.of(1L, 1L, 2L, 1L, 4L, 1L), redisRanking(Ranking.NAME_CHANGES));
        assertEquals(clickHouseRanking("skin_totals", "unique_owners", "id", 2), redisRanking(Ranking.SKINS));
    }

    @Test
    void rebuildingAfterACrashedBatchDoesNotCountItTwice() throws Exception {
        append(derivedScenario());
        EventRelay crashing = FIXTURE.relayFailingAfter(7, crashAfter("cape_totals", 2));
        assertThrows(IllegalStateException.class, () -> crashing.relay(() -> true));
        FIXTURE.flushRedis();

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(Map.of(10L, 3L), redisRanking(Ranking.SKINS));
        assertEquals(Map.of(20L, 2L, 21L, 1L), redisRanking(Ranking.CAPES));
        assertEquals(Map.of(1L, 1L, 2L, 1L), redisRanking(Ranking.NAME_CHANGES));
    }

    @Test
    void clickHouseOutageLetsTheOutboxGrowAndTheNextRunDrainsIt() throws Exception {
        append(sampleEvents(5));
        Client unreachable = new Client.Builder()
                .addEndpoint("http://127.0.0.1:1")
                .setUsername("mcutils")
                .setPassword("mcutils")
                .setConnectTimeout(500, ChronoUnit.MILLIS)
                .setMaxRetries(0)
                .build();
        EventRelay broken = new EventRelay(FIXTURE.outbox(), new RelayStateRepository(unreachable), unreachable, 10, 1, 0,
                EventStoreFixture.LONG_QUERY_TIMEOUT_MILLIS, FIXTURE.lock(), new EventStoreMetrics(new PrometheusRegistry(), Clock.systemUTC()),
				FIXTURE.rankings(), FIXTURE.rankingRebuilder(), FIXTURE.histories(), FIXTURE.cosmetics());

        assertThrows(Exception.class, () -> broken.relay(() -> true));
        append(sampleEvents(3));
        assertThrows(Exception.class, () -> broken.relay(() -> true));
        unreachable.close();

        assertEquals(8, outboxSize());
        assertEquals(0, eventCount());

        assertTrue(FIXTURE.relay(100).relay(() -> true));

        assertEquals(0, outboxSize());
        assertEquals(8, eventCount());
        assertEquals(8, CLICKHOUSE.queryAll("SELECT DISTINCT id FROM events").size());
    }

    @Test
    void lockLostBetweenInsertsStopsTheBatchAndALaterRunCompletesIt() throws Exception {
        Map<String, List<String>> expected = cleanSnapshot();
        FIXTURE.reset();
        append(derivedScenario());
        AtomicBoolean dropped = new AtomicBoolean();
        EventRelay relay = FIXTURE.relayFailingAfter(7, (table) -> {
            if (table.equals("events") && !dropped.getAndSet(true)) {
                FIXTURE.jdbc().queryForList("SELECT pg_terminate_backend(pid) FROM pg_locks WHERE locktype = 'advisory' AND granted");
            }
        });

        assertThrows(Exception.class, () -> relay.relay(() -> true));
        assertTrue(outboxSize() > 0);
        assertEquals(0, eventCountOf("skin_totals"));

        FIXTURE.relay(7).relay(() -> true);

        assertEquals(0, outboxSize());
        assertEquals(expected, snapshot());
    }

    @Test
    void unknownKindCodeFailsTheRunAndLeavesTheBatchClaimed() throws Exception {
        FIXTURE.jdbc().update("INSERT INTO event_outbox (pid, kind, payload, at) VALUES (1, 99, '{}', now())");

        assertThrows(IllegalArgumentException.class, () -> FIXTURE.relay(10).relay(() -> true));

        assertEquals(1, FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_outbox WHERE batch IS NOT NULL", Integer.class));
        assertEquals(0, eventCount());
    }

    @Test
    void sequencesBehindClickHouseAreMovedPastItBeforeAnythingIsRelayed() throws Exception {
        append(sampleEvents(5));
        FIXTURE.relay(10).relay(() -> true);
        assertEquals(5, eventCount());

        // A restore of Postgres from before those events: both counters are back at the start.
        FIXTURE.jdbc().execute("TRUNCATE event_outbox RESTART IDENTITY");
        FIXTURE.jdbc().execute("ALTER SEQUENCE event_relay_batch_seq RESTART");
        append(sampleEvents(3));
        assertEquals(List.of(1L, 2L, 3L), FIXTURE.jdbc().queryForList("SELECT id FROM event_outbox ORDER BY id", Long.class));

        assertTrue(FIXTURE.relay(10).relay(() -> true));

        assertEquals(8, eventCount());
        assertEquals(8, CLICKHOUSE.queryAll("SELECT DISTINCT id FROM events").size());
        assertEquals(2, CLICKHOUSE.queryAll("SELECT DISTINCT batch FROM events").size());
        assertEquals(3, CLICKHOUSE.queryAll("SELECT id FROM events WHERE id > 5").size());
        assertEquals(0, outboxSize());
    }

    @Test
    void sequencesAheadOfClickHouseAreLeftAlone() throws Exception {
        append(sampleEvents(5));
        FIXTURE.relay(10).relay(() -> true);

        assertEquals(0, FIXTURE.outbox().advanceSequencesPast(5, 1));
        assertEquals(0, FIXTURE.outbox().advanceSequencesPast(0, 0));
    }

    private static Stream<Arguments> crashPoints() {
        List<Arguments> points = new ArrayList<>();
        for (String table : SNAPSHOT_QUERIES.keySet()) {
            points.add(Arguments.of(table, 1));
            points.add(Arguments.of(table, 2));
        }
        return points.stream();
    }

    private static Consumer<String> crashAfter(String table, int batchIndex) {
        AtomicInteger batches = new AtomicInteger();
        return (inserted) -> {
            if (inserted.equals("events")) {
                batches.incrementAndGet();
            }
            if (inserted.equals(table) && batches.get() == batchIndex) {
                throw new IllegalStateException("crash after " + table);
            }
        };
    }

    private static Map<String, List<String>> cleanSnapshot() throws Exception {
        if (cleanSnapshot == null) {
            FIXTURE.reset();
            append(derivedScenario());
            FIXTURE.relay(7).relay(() -> true);
            cleanSnapshot = snapshot();
        }
        return cleanSnapshot;
    }

    private static Map<String, List<String>> snapshot() {
        Map<String, List<String>> contents = new LinkedHashMap<>();
		SNAPSHOT_QUERIES.forEach((table, query) -> contents.put(table, lines(query)));
		contents.putAll(readModels());
        return contents;
    }

	private static Map<String, List<String>> readModels() {
		return Map.of(
				"histories", FIXTURE.jdbc().queryForList(
						"SELECT row_to_json(history)::text FROM player_history_read history ORDER BY pid", String.class),
				"cosmetics", FIXTURE.jdbc().queryForList(
						"SELECT row_to_json(cosmetic)::text FROM cosmetic_read cosmetic ORDER BY kind, id", String.class));
	}

	private static void assertNoProjections() {
		assertEquals(Map.of("histories", List.of(), "cosmetics", List.of()), readModels());
	}

    private static List<String> lines(String query) {
        return CLICKHOUSE.queryAll(query).stream().map((row) -> row.getString("line")).toList();
    }

    private static Map<Long, Long> redisRanking(Ranking ranking) {
        Map<Long, Long> entries = new java.util.TreeMap<>();
        FIXTURE.rankings().page(ranking, Integer.MAX_VALUE, 0).forEach((entry) -> entries.put(entry.id(), entry.value()));
        return entries;
    }

    private static Map<Long, Long> clickHouseRanking(String table, String column, String idColumn, long minimum) {
        Map<Long, Long> entries = new java.util.TreeMap<>();
        CLICKHOUSE.queryAll("SELECT " + idColumn + " AS id, toInt64(sum(" + column + ")) AS value FROM " + table
                + " GROUP BY id HAVING value >= " + minimum).forEach((row) -> entries.put(row.getLong("id"), row.getLong("value")));
        return entries;
    }

    private static long eventCountOf(String table) {
        return CLICKHOUSE.queryAll("SELECT count() AS total FROM " + table).getFirst().getLong("total");
    }

    /**
     * Two full relay batches of seven events at a batch size of seven. Every derived table gets rows
     * in both, and the second continues skin 10 and cape 20 from the first.
     */
    private static List<OutboxEvent> derivedScenario() {
        Instant second = MINUTE_START.plusSeconds(60);
        return List.of(
                new OutboxEvent(1, new EventPayload.NamePayload("A", true), MINUTE_START.plusSeconds(1)),
                new OutboxEvent(1, new EventPayload.NamePayload("B", false), MINUTE_START.plusSeconds(2)),
                new OutboxEvent(1, new EventPayload.SkinPayload(10, null), MINUTE_START.plusSeconds(3)),
                new OutboxEvent(2, new EventPayload.SkinPayload(10, null), MINUTE_START.plusSeconds(4)),
                new OutboxEvent(1, new EventPayload.CapePayload(20L, null), MINUTE_START.plusSeconds(5)),
                new OutboxEvent(1, new EventPayload.SkinPayload(11, 10L), MINUTE_START.plusSeconds(6)),
                new OutboxEvent(1, new EventPayload.CapePayload(null, 20L), MINUTE_START.plusSeconds(7)),
                new OutboxEvent(2, new EventPayload.NamePayload("C", true), second.plusSeconds(8)),
                new OutboxEvent(2, new EventPayload.NamePayload("D", false), second.plusSeconds(9)),
                new OutboxEvent(3, new EventPayload.SkinPayload(10, null), second.plusSeconds(10)),
                new OutboxEvent(1, new EventPayload.SkinPayload(12, 11L), second.plusSeconds(11)),
                new OutboxEvent(2, new EventPayload.CapePayload(21L, null), second.plusSeconds(12)),
                new OutboxEvent(3, new EventPayload.CapePayload(20L, null), second.plusSeconds(13)),
                new OutboxEvent(1, new EventPayload.SkinPayload(10, 12L), second.plusSeconds(14)));
    }

    private static List<OutboxEvent> sampleEvents(int count) {
        List<OutboxEvent> events = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            events.add(switch (i % 3) {
                case 0 -> event(101 + i, new EventPayload.SkinPayload(i, null));
                case 1 -> event(101 + i, new EventPayload.CapePayload((long) i, null));
                default -> event(101 + i, new EventPayload.NamePayload("name" + i, i == 2));
            });
        }
        return events;
    }

    private static OutboxEvent event(long pid, EventPayload payload) {
        return new OutboxEvent(pid, payload, NOW);
    }

    private static void append(List<OutboxEvent> events) {
        FIXTURE.append(events);
    }

    private static int outboxSize() {
        return FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_outbox", Integer.class);
    }

    private static long eventCount() {
        return CLICKHOUSE.queryAll("SELECT count() AS total FROM events").getFirst().getLong("total");
    }
}
