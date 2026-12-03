package xyz.mcutils.backend.common.clickhouse;

import com.clickhouse.client.api.Client;
import com.clickhouse.client.api.query.GenericRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Testcontainers
class ClickHouseMigratorTest {
    private static final String MAIN_MIGRATIONS = "classpath:db/clickhouse/V*.sql";
    private static final String CHANGED_MIGRATIONS = "classpath:db/clickhouse-test/changed/V*.sql";
    private static final String NO_MIGRATIONS = "classpath:db/clickhouse-test/none/V*.sql";

    private static final GenericContainer<?> CLICKHOUSE = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
            .withEnv("CLICKHOUSE_USER", "mcutils")
            .withEnv("CLICKHOUSE_PASSWORD", "mcutils")
            .withEnv("CLICKHOUSE_DB", "mcutils")
            .withExposedPorts(8123)
            .waitingFor(Wait.forHttp("/ping").forPort(8123));
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");

    private static Client client;
    private static PGSimpleDataSource dataSource;

    @BeforeAll
    static void startContainers() {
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
    void dropTables() throws Exception {
        client.execute("DROP TABLE IF EXISTS events").get();
        client.execute("DROP TABLE IF EXISTS schema_migrations").get();
    }

    @Test
    void freshMigrateAppliesAndRecordsFirstMigration() {
        migrator(MAIN_MIGRATIONS).migrate();

        List<GenericRecord> applied = client.queryAll("SELECT version, description FROM schema_migrations ORDER BY version");
        assertEquals(2, applied.size());
        assertEquals(1, applied.getFirst().getLong("version"));
        assertEquals("events", applied.getFirst().getString("description"));
        assertEquals(1, client.queryAll("SELECT name FROM system.tables WHERE database = 'mcutils' AND name = 'events'").size());
    }

    @Test
    void secondMigrateIsNoOp() {
        migrator(MAIN_MIGRATIONS).migrate();
        migrator(MAIN_MIGRATIONS).migrate();

        assertEquals(2, client.queryAll("SELECT version FROM schema_migrations").size());
    }

    @Test
    void changedChecksumFails() {
        migrator(MAIN_MIGRATIONS).migrate();

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> migrator(CHANGED_MIGRATIONS).migrate());
        assertTrue(failure.getMessage().contains("changed after it was applied"));
    }

    @Test
    void appliedVersionWithoutFileFails() {
        migrator(MAIN_MIGRATIONS).migrate();

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> migrator(NO_MIGRATIONS).migrate());
        assertTrue(failure.getMessage().contains("is applied but has no file"), failure.getMessage());
    }

    @Test
    void variantValuesRoundTrip() throws Exception {
        migrator(MAIN_MIGRATIONS).migrate();

        client.execute("INSERT INTO events (id, pid, kind, value, at) VALUES "
                + "(1, 7, 'skin', 424242, '2026-01-01 00:00:00.000'), "
                + "(2, 7, 'name', 'Notch', '2026-01-02 00:00:00.000'), "
                + "(3, 7, 'cape', NULL, '2026-01-03 00:00:00.000')").get();

        List<GenericRecord> rows = client.queryAll(
                "SELECT id, variantType(value) AS value_type, toString(value) AS value_text, value IS NULL AS missing "
                        + "FROM events ORDER BY id");
        assertEquals(3, rows.size());
        assertEquals("Int64", rows.get(0).getString("value_type"));
        assertEquals("424242", rows.get(0).getString("value_text"));
        assertEquals("String", rows.get(1).getString("value_type"));
        assertEquals("Notch", rows.get(1).getString("value_text"));
        assertEquals("None", rows.get(2).getString("value_type"));
        assertEquals(1, rows.get(2).getInteger("missing"));
    }

    private static ClickHouseMigrator migrator(String locationPattern) {
        return new ClickHouseMigrator(client, dataSource, locationPattern);
    }
}
