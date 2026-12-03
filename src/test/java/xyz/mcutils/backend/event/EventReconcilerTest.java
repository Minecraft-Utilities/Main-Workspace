package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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
import xyz.mcutils.backend.event.EventReconciler.Check;
import xyz.mcutils.backend.event.EventReconciler.Mismatch;
import xyz.mcutils.backend.event.EventReconciler.Report;
import xyz.mcutils.backend.metric.impl.event.EventReconcileMismatchesMetric;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class EventReconcilerTest {
    private static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
            .withEnv("CLICKHOUSE_USER", "mcutils")
            .withEnv("CLICKHOUSE_PASSWORD", "mcutils")
            .withEnv("CLICKHOUSE_DB", "mcutils")
            .withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping").forPort(8123));
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final List<String> TABLES = List.of(
            "events", "skin_owners", "cape_owners", "skin_totals", "cape_totals", "skin_firsts", "cape_firsts",
            "skin_equips_window", "player_name_changes", "stats_minutely", "stats_totals");
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");

    private static Client client;
    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static EventOutboxRepository repository;
    private static RelayLock lock;
    private static EventReconciler reconciler;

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
        lock = new RelayLock(() -> dataSource.getConnection());
        reconciler = new EventReconciler(jdbc, transactionManager, client, lock);

        try (var migration = EventReconcilerTest.class.getResourceAsStream("/db/migration/V73__event_outbox.sql")) {
            jdbc.execute(new String(migration.readAllBytes(), StandardCharsets.UTF_8));
        }
        // Only the columns the reconciliation reads; the full players table needs the whole Flyway history.
        jdbc.execute("CREATE TABLE players (id UUID PRIMARY KEY, skin_id BIGINT NOT NULL, cape_id BIGINT)");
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
        jdbc.execute("TRUNCATE players");
        for (String table : TABLES) {
            client.execute("TRUNCATE TABLE " + table).get();
        }
    }

    @Test
    void consistentDataReportsNoMismatches() throws Exception {
        append(baseEvents());
        relayAll();
        setPlayers(baseState());

        Report report = reconcile();

        assertEquals(0, report.total());
        assertEquals(List.of(), report.examples());
        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 0L, Check.CAPE_CURRENT_OWNERS, 0L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 0L), report.counts());
    }

    @Test
    void deliberateMismatchesAreCountedPerCheckWithExamples() throws Exception {
        append(baseEvents());
        relayAll();
        setPlayers(baseState());
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (10, 0, 1)");
        execute("INSERT INTO cape_totals (id, unique_owners, current_owners) VALUES (20, 1, 0), (99, 0, 4)");

        Report report = reconcile();

        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 1L, Check.CAPE_CURRENT_OWNERS, 1L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 1L), report.counts());
        assertEquals(3, report.total());
        assertTrue(report.examples().contains(new Mismatch(Check.SKIN_CURRENT_OWNERS, 10, 2, 3)));
        assertTrue(report.examples().contains(new Mismatch(Check.CAPE_CURRENT_OWNERS, 99, 0, 4)));
        assertTrue(report.examples().contains(new Mismatch(Check.CAPE_UNIQUE_OWNERS, 20, 2, 3)));
    }

    @Test
    void playersTheEventStoreDoesNotKnowAreAMismatch() throws Exception {
        append(baseEvents());
        relayAll();
        setPlayers(baseState());
        jdbc.update("INSERT INTO players (id, skin_id, cape_id) VALUES (?, 77, 78)", UUID.randomUUID());

        Report report = reconcile();

        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 1L, Check.CAPE_CURRENT_OWNERS, 1L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 0L), report.counts());
    }

    @Test
    void examplesAreBoundedButCountsAreExact() throws Exception {
        for (int id = 1; id <= EventReconciler.MAX_SAMPLE + 5; id++) {
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (" + id + ", 0, 1)");
        }

        Report report = reconcile();

        assertEquals(EventReconciler.MAX_SAMPLE + 5, report.counts().get(Check.SKIN_CURRENT_OWNERS));
        assertEquals(EventReconciler.MAX_SAMPLE, report.examples().size());
    }

    @Test
    void pendingAndClaimedOutboxRowsAreAccountedFor() throws Exception {
        append(baseEvents());
        relayAll();
        // Written to Postgres and the outbox, not yet relayed: player 4 appears and player 2 moves to skin 12.
        UUID fourth = UUID.randomUUID();
        List<PlayerState> state = new ArrayList<>(baseState());
        state.set(1, new PlayerState(state.get(1).id(), 12L, 21L));
        state.add(new PlayerState(fourth, 10L, null));
        setPlayers(state);
        append(List.of(
                new OutboxEvent(4, new EventPayload.SkinPayload(10, null), NOW),
                new OutboxEvent(2, new EventPayload.SkinPayload(12, 10L), NOW)));

        Report unrelayed = reconcile();
        repository.claimBatch(1);
        Report claimed = reconcile();

        assertEquals(0, unrelayed.total());
        assertEquals(0, claimed.total());
    }

    @Test
    void relayingThePendingRowsKeepsTheReportAtZero() throws Exception {
        append(baseEvents());
        relayAll();
        List<PlayerState> state = new ArrayList<>(baseState());
        state.set(2, new PlayerState(state.get(2).id(), 10L, null));
        setPlayers(state);
        append(List.of(new OutboxEvent(3, new EventPayload.CapePayload(null, 20L), NOW)));
        assertEquals(0, reconcile().total());

        relayAll();

        assertEquals(0, reconcile().total());
    }

    @Test
    void skipsWhileAnotherRunHoldsTheLock() throws Exception {
        Optional<Optional<Report>> inner = lock.runLocked((connection) -> reconciler.reconcile()).map((report) -> report);

        assertTrue(inner.isPresent());
        assertEquals(Optional.empty(), inner.get());
    }

    @Test
    void metricExposesTheCountOfEachCheck() {
        PrometheusRegistry registry = new PrometheusRegistry();
        EventReconcileMismatchesMetric metric = new EventReconcileMismatchesMetric(registry);

        metric.record(new Report(Map.of(Check.SKIN_CURRENT_OWNERS, 3L), List.of()));

        assertEquals(3.0, metric.getValue().labelValues("skin_current_owners").get());
        assertEquals(0.0, metric.getValue().labelValues("cape_unique_owners").get());
    }

    /**
     * Three players over two skins and two capes, ending with: player 1 on skin 11 without a cape,
     * player 2 on skin 10 with cape 21, player 3 on skin 10 with cape 20.
     */
    private static List<OutboxEvent> baseEvents() {
        return List.of(
                new OutboxEvent(1, new EventPayload.SkinPayload(10, null), NOW.plusSeconds(1)),
                new OutboxEvent(1, new EventPayload.CapePayload(20L, null), NOW.plusSeconds(2)),
                new OutboxEvent(2, new EventPayload.SkinPayload(10, null), NOW.plusSeconds(3)),
                new OutboxEvent(1, new EventPayload.SkinPayload(11, 10L), NOW.plusSeconds(4)),
                new OutboxEvent(1, new EventPayload.CapePayload(null, 20L), NOW.plusSeconds(5)),
                new OutboxEvent(2, new EventPayload.CapePayload(21L, null), NOW.plusSeconds(6)),
                new OutboxEvent(3, new EventPayload.SkinPayload(10, null), NOW.plusSeconds(7)),
                new OutboxEvent(3, new EventPayload.CapePayload(20L, null), NOW.plusSeconds(8)));
    }

    private static List<PlayerState> baseState() {
        return List.of(
                new PlayerState(UUID.randomUUID(), 11L, null),
                new PlayerState(UUID.randomUUID(), 10L, 21L),
                new PlayerState(UUID.randomUUID(), 10L, 20L));
    }

    private record PlayerState(UUID id, long skinId, Long capeId) {}

    private static void setPlayers(List<PlayerState> players) {
        for (PlayerState player : players) {
            jdbc.update("INSERT INTO players (id, skin_id, cape_id) VALUES (?, ?, ?)", player.id(), player.skinId(), player.capeId());
        }
    }

    private static void append(List<OutboxEvent> events) {
        transaction.executeWithoutResult((status) -> repository.append(events));
    }

    private static void relayAll() throws SQLException {
        new EventRelay(repository, client, 100, lock).relay(() -> true);
    }

    private static Report reconcile() throws SQLException {
        return reconciler.reconcile().orElseThrow();
    }

    private static void execute(String sql) throws ExecutionException, InterruptedException {
        client.execute(sql).get();
    }
}
