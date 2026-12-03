package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.common.clickhouse.ClickHouseMigrator;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A fully migrated Postgres and ClickHouse pair shared by every test that seeds events through the real
 * outbox and relay. The containers start on first use and live until the JVM exits.
 */
public final class EventStoreFixture {
    private static final String[] CLICKHOUSE_TABLES = {
            "events", "skin_owners", "cape_owners", "skin_totals", "cape_totals", "skin_firsts", "cape_firsts",
            "skin_equips_window", "player_name_changes", "stats_minutely", "stats_totals"};

    private static EventStoreFixture instance;

    private final Client client;
    private final PGSimpleDataSource dataSource;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final EventOutboxRepository outbox;
    private final EventRelay relay;

    private EventStoreFixture() throws Exception {
        GenericContainer<?> clickhouse = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
                .withEnv("CLICKHOUSE_USER", "mcutils")
                .withEnv("CLICKHOUSE_PASSWORD", "mcutils")
                .withEnv("CLICKHOUSE_DB", "mcutils")
                .withExposedPorts(8123)
                .waitingFor(Wait.forHttp("/ping").forPort(8123));
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");
        clickhouse.start();
        postgres.start();

        this.client = new Client.Builder()
                .addEndpoint("http://" + clickhouse.getHost() + ":" + clickhouse.getMappedPort(8123))
                .setUsername("mcutils")
                .setPassword("mcutils")
                .setDefaultDatabase("mcutils")
                .build();
        this.dataSource = new PGSimpleDataSource();
        this.dataSource.setUrl(postgres.getJdbcUrl());
        this.dataSource.setUser(postgres.getUsername());
        this.dataSource.setPassword(postgres.getPassword());
        Flyway.configure()
                .dataSource(this.dataSource)
                .locations("classpath:db/migration")
                .initSql("SET idle_in_transaction_session_timeout = 0")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .load()
                .migrate();
        new ClickHouseMigrator(this.client, this.dataSource, "classpath:db/clickhouse/V*.sql").migrate();

        this.jdbc = new JdbcTemplate(this.dataSource);
        DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(this.dataSource);
        this.transaction = new TransactionTemplate(transactionManager);
        this.outbox = new EventOutboxRepository(this.jdbc, transactionManager, JsonMapper.builder().build());
        DataSourceProperties properties = new DataSourceProperties();
        properties.setUrl(postgres.getJdbcUrl());
        properties.setUsername(postgres.getUsername());
        properties.setPassword(postgres.getPassword());
        this.relay = new EventRelay(this.outbox, this.client, 1000, new RelayLock(properties));
    }

    public static synchronized EventStoreFixture get() {
        if (instance == null) {
            try {
                instance = new EventStoreFixture();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not start the event store containers", exception);
            }
        }
        return instance;
    }

    public Client client() {
        return this.client;
    }

    public PGSimpleDataSource dataSource() {
        return this.dataSource;
    }

    public JdbcTemplate jdbc() {
        return this.jdbc;
    }

    /**
     * Empties every table a test can seed, in both stores.
     */
    public void reset() {
        this.jdbc.execute("TRUNCATE players, refresh_hot, event_outbox, skins, capes RESTART IDENTITY CASCADE");
        for (String table : CLICKHOUSE_TABLES) {
            try {
                this.client.execute("TRUNCATE TABLE " + table).get();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not truncate " + table, exception);
            }
        }
    }

    /**
     * Inserts a player row and returns its pid.
     */
    public long insertPlayer(String username, long skinId) {
        return this.jdbc.queryForObject(
                "INSERT INTO players (uuid, username, legacy_account, skin_id, first_seen) VALUES (?, ?, false, ?, now()) RETURNING pid",
                Long.class, UUID.randomUUID(), username, skinId);
    }

    public long insertSkin(String hexByte) {
        return this.jdbc.queryForObject(
                "INSERT INTO skins (texture_id, model, legacy, first_seen) VALUES (decode(repeat(?, 32), 'hex'), 'DEFAULT', false, now()) RETURNING id",
                Long.class, hexByte);
    }

    public long insertCape(String hexByte) {
        return this.jdbc.queryForObject(
                "INSERT INTO capes (texture_id, first_seen) VALUES (decode(repeat(?, 32), 'hex'), now()) RETURNING id",
                Long.class, hexByte);
    }

    /**
     * Appends the events through the outbox and relays them into ClickHouse, so derived tables are the
     * production ones.
     */
    public void publish(List<OutboxEvent> events) {
        this.transaction.executeWithoutResult((status) -> this.outbox.append(events));
        try {
            while (this.relay.relay(() -> true)) {
                // Drain the outbox batch by batch.
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Relay failed", exception);
        }
    }
}
