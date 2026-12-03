package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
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

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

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

    private static Client client;
    private static PGSimpleDataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static EventOutboxRepository repository;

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
        client.execute("TRUNCATE TABLE events").get();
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
        EventRelay crashingRelay = new EventRelay(crashing, client, 10, () -> dataSource.getConnection());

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
        EventRelay holder = new EventRelay(waiting, client, 10, () -> dataSource.getConnection());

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
                EventRelay competing = new EventRelay(repository, client, 7, () -> dataSource.getConnection());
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

    private static RelayRun relay(int batchSize) {
        return new RelayRun(new EventRelay(repository, client, batchSize, () -> dataSource.getConnection()));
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
