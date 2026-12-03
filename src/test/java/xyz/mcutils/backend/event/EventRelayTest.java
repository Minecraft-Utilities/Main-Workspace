package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.common.clickhouse.ClickHouseMigrator;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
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

@Testcontainers
class EventRelayTest {
    private static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
            .withEnv("CLICKHOUSE_USER", "mcutils")
            .withEnv("CLICKHOUSE_PASSWORD", "mcutils")
            .withEnv("CLICKHOUSE_DB", "mcutils")
            .withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping").forPort(8123));
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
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
        SNAPSHOT_QUERIES.put("skin_firsts", "SELECT toString(tuple(*)) AS line FROM skin_firsts ORDER BY line");
        SNAPSHOT_QUERIES.put("cape_firsts", "SELECT toString(tuple(*)) AS line FROM cape_firsts ORDER BY line");
        SNAPSHOT_QUERIES.put("stats_minutely", "SELECT toString((minute, sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_minutely GROUP BY minute ORDER BY minute");
        SNAPSHOT_QUERIES.put("stats_totals", "SELECT toString((sum(players), sum(skins), sum(capes), sum(name_changes))) AS line FROM stats_totals");
        SNAPSHOT_QUERIES.put("skin_totals", "SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM skin_totals GROUP BY id ORDER BY id");
        SNAPSHOT_QUERIES.put("cape_totals", "SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM cape_totals GROUP BY id ORDER BY id");
    }

    private static Client client;
    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static EventOutboxRepository repository;
    private static Map<String, List<String>> cleanSnapshot;

    @BeforeAll
    static void startContainers() throws Exception {
        CLICKHOUSE.start();
        POSTGRES.start();
        client = new Client.Builder()
                .addEndpoint("http://" + CLICKHOUSE.getHost() + ":" + CLICKHOUSE.getMappedPort(8123))
                .setUsername("mcutils")
                .setPassword("mcutils")
                .setDefaultDatabase("mcutils")
                .build();
        dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        jdbc = new JdbcTemplate(dataSource);
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
        transaction = new TransactionTemplate(transactionManager);
        repository = new EventOutboxRepository(jdbc, transactionManager, JsonMapper.builder().build());

        try (var migration = EventRelayTest.class.getResourceAsStream("/db/migration/V73__event_outbox.sql")) {
            jdbc.execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
        new ClickHouseMigrator(client, dataSource, "classpath:db/clickhouse/V*.sql").migrate();
    }

    @AfterAll
    static void stopContainers() {
        if (client != null) {
            client.close();
        }
        POSTGRES.stop();
        CLICKHOUSE.stop();
    }

    @BeforeEach
    void emptyStores() throws Exception {
        jdbc.execute("TRUNCATE event_outbox RESTART IDENTITY");
        jdbc.execute("ALTER SEQUENCE event_relay_batch_seq RESTART");
        for (String table : SNAPSHOT_QUERIES.keySet()) {
            client.execute("TRUNCATE TABLE " + table).get();
        }
    }

    @Test
    void relayMovesEveryRowAndEmptiesTheOutbox() {
        append(sampleEvents(7));

        assertTrue(relay(3).relayNow());

        assertEquals(0, outboxSize());
        List<GenericRecord> rows = client.queryAll("SELECT id, pid, toString(kind) AS kind, toUnixTimestamp64Milli(at) AS at FROM events ORDER BY id");
        assertEquals(7, rows.size());
        assertEquals(1, rows.getFirst().getLong("id"));
        assertEquals(101, rows.getFirst().getLong("pid"));
        assertEquals("skin", rows.getFirst().getString("kind"));
        assertEquals(NOW.toEpochMilli(), rows.getFirst().getLong("at"));
        assertEquals("cape", rows.get(1).getString("kind"));
        assertEquals("name", rows.get(2).getString("kind"));
    }

    @Test
    void nothingToRelayReportsFalse() {
        assertFalse(relay(10).relayNow());
    }

    @Test
    void valuesKeepTheirExactVariant() {
        append(List.of(
                event(1, new EventPayload.NamePayload("123", true)),
                event(2, new EventPayload.SkinPayload(424242, null)),
                event(3, new EventPayload.CapePayload(null, 9L)),
                event(4, new EventPayload.CapePayload(9L, null))));

        relay(10).relayNow();

        List<GenericRecord> rows = client.queryAll("SELECT variantType(value) AS value_type, toString(value) AS value_text FROM events ORDER BY id");
        assertEquals("String", rows.get(0).getString("value_type"));
        assertEquals("123", rows.get(0).getString("value_text"));
        assertEquals("Int64", rows.get(1).getString("value_type"));
        assertEquals("424242", rows.get(1).getString("value_text"));
        assertEquals("None", rows.get(2).getString("value_type"));
        assertEquals("Int64", rows.get(3).getString("value_type"));
    }

    @Test
    void crashAfterInsertBeforeDeleteAppliesNothingTwice() {
        append(sampleEvents(5));
        AtomicBoolean failDelete = new AtomicBoolean(true);
        EventOutboxRepository crashing = new EventOutboxRepository(jdbc, new DataSourceTransactionManager(dataSource), JsonMapper.builder().build()) {
            @Override
            public void deleteBatch(long batch) {
                if (failDelete.getAndSet(false)) {
                    throw new IllegalStateException("crash before delete");
                }
                super.deleteBatch(batch);
            }
        };
        EventRelay crashingRelay = new EventRelay(crashing, client, 10, new RelayLock(() -> dataSource.getConnection()));

        assertThrows(IllegalStateException.class, () -> crashingRelay.relay(() -> true));
        assertEquals(5, eventCount());
        assertEquals(5, outboxSize());

        assertTrue(relay(10).relayNow());

        assertEquals(5, eventCount());
        assertEquals(5, client.queryAll("SELECT DISTINCT id FROM events").size());
        assertEquals(0, outboxSize());
    }

    @Test
    void claimedBatchIsResumedWithIdenticalContents() {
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
        try (Connection writer = dataSource.getConnection()) {
            writer.setAutoCommit(false);
            try (PreparedStatement statement = writer.prepareStatement(
                    "INSERT INTO event_outbox (pid, kind, payload, at) VALUES (900, 3, '{\"name\":\"late\",\"initial\":false}', now())")) {
                statement.executeUpdate();
            }
            append(sampleEvents(3));

            relay(100).relayNow();
            assertEquals(3, eventCount());
            assertEquals(0, client.queryAll("SELECT id FROM events WHERE pid = 900").size());

            writer.commit();
        }

        assertTrue(relay(100).relayNow());

        assertEquals(4, eventCount());
        List<GenericRecord> late = client.queryAll("SELECT id, toString(value) AS value_text FROM events WHERE pid = 900");
        assertEquals(1, late.size());
        assertEquals("late", late.getFirst().getString("value_text"));
        assertEquals(0, outboxSize());
    }

    @Test
    void relayThatCannotTakeTheLockDoesNothing() throws Exception {
        append(sampleEvents(3));
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        EventOutboxRepository waiting = new EventOutboxRepository(jdbc, new DataSourceTransactionManager(dataSource), JsonMapper.builder().build()) {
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
        EventRelay holder = new EventRelay(waiting, client, 10, new RelayLock(() -> dataSource.getConnection()));

        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            Future<Boolean> held = executor.submit(() -> holder.relay(() -> true));
            holding.await();

            assertFalse(relay(10).relayNow());
            assertEquals(3, outboxSize());
            assertEquals(0, eventCount());

            release.countDown();
            assertTrue(held.get());
        }
        assertEquals(3, eventCount());
        assertEquals(0, outboxSize());
    }

    @Test
    void relaysRunningAtOnceNeverApplyABatchTwice() throws Exception {
        append(sampleEvents(60));

        try (ExecutorService executor = Executors.newFixedThreadPool(4)) {
            List<Callable<Boolean>> runs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                EventRelay competing = new EventRelay(repository, client, 7, new RelayLock(() -> dataSource.getConnection()));
                runs.add(() -> competing.relay(() -> true));
            }
            for (Future<Boolean> run : executor.invokeAll(runs)) {
                run.get();
            }
        }
        relay(7).relayNow();

        assertEquals(60, eventCount());
        assertEquals(60, client.queryAll("SELECT DISTINCT id FROM events").size());
        assertEquals(0, outboxSize());
    }

    @Test
    void derivedTablesHoldTheExpectedTotalsAcrossBatches() {
        append(derivedScenario());

        relay(7).relayNow();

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
        emptyStores();
        append(derivedScenario());

        EventRelay crashing = new EventRelay(repository, client, 7, new RelayLock(() -> dataSource.getConnection()), crashAfter(table, batchIndex));
        assertThrows(IllegalStateException.class, () -> crashing.relay(() -> true));
        assertTrue(outboxSize() > 0);

        relay(7).relayNow();

        assertEquals(0, outboxSize());
        assertEquals(expected, snapshot());
    }

    @Test
    void resumedBatchAfterAPartialWriteKeepsItsOrdinals() {
        append(List.of(
                new OutboxEvent(1, new EventPayload.SkinPayload(10, null), MINUTE_START),
                new OutboxEvent(2, new EventPayload.SkinPayload(10, null), MINUTE_START),
                new OutboxEvent(3, new EventPayload.CapePayload(20L, null), MINUTE_START)));
        EventRelay crashing = new EventRelay(repository, client, 10, new RelayLock(() -> dataSource.getConnection()), crashAfter("cape_owners", 1));

        assertThrows(IllegalStateException.class, () -> crashing.relay(() -> true));
        assertEquals(List.of("(10,1,1)", "(10,2,2)"),
                lines("SELECT toString((id, ordinal, pid)) AS line FROM skin_owners ORDER BY id, ordinal"));
        assertEquals(0, eventCountOf("skin_totals"));

        relay(10).relayNow();

        assertEquals(List.of("(10,1,1)", "(10,2,2)"),
                lines("SELECT toString((id, ordinal, pid)) AS line FROM skin_owners ORDER BY id, ordinal"));
        assertEquals(List.of("(10,2,2)"),
                lines("SELECT toString((id, sum(unique_owners), sum(current_owners))) AS line FROM skin_totals GROUP BY id ORDER BY id"));
        assertEquals(List.of("(10,1)"), lines("SELECT toString((id, pid)) AS line FROM skin_firsts ORDER BY id"));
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
            new EventRelayTest().emptyStores();
            append(derivedScenario());
            relay(7).relayNow();
            cleanSnapshot = snapshot();
        }
        return cleanSnapshot;
    }

    private static Map<String, List<String>> snapshot() {
        Map<String, List<String>> contents = new LinkedHashMap<>();
        SNAPSHOT_QUERIES.forEach((table, query) -> contents.put(table, lines(query)));
        return contents;
    }

    private static List<String> lines(String query) {
        return client.queryAll(query).stream().map((row) -> row.getString("line")).toList();
    }

    private static long eventCountOf(String table) {
        return client.queryAll("SELECT count() AS total FROM " + table).getFirst().getLong("total");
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

    private static RelayRun relay(int batchSize) {
        return new RelayRun(new EventRelay(repository, client, batchSize, new RelayLock(() -> dataSource.getConnection())));
    }

    private record RelayRun(EventRelay relay) {
        boolean relayNow() {
            try {
                return this.relay.relay(() -> true);
            } catch (SQLException exception) {
                throw new IllegalStateException(exception);
            }
        }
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
        transaction.executeWithoutResult(status -> repository.append(events));
    }

    private static int outboxSize() {
        return jdbc.queryForObject("SELECT count(*) FROM event_outbox", Integer.class);
    }

    private static long eventCount() {
        return client.queryAll("SELECT count() AS total FROM events").getFirst().getLong("total");
    }
}
