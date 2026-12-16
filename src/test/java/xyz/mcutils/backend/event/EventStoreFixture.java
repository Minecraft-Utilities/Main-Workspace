package xyz.mcutils.backend.event;

import com.clickhouse.client.api.Client;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.common.clickhouse.ClickHouseMigrator;
import xyz.mcutils.backend.metric.impl.event.EventStoreMetrics;
import xyz.mcutils.backend.repository.clickhouse.RankingSourceRepository;
import xyz.mcutils.backend.repository.clickhouse.RelayStateRepository;
import xyz.mcutils.backend.repository.postgres.PlayerHistoryRepository;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;

import java.sql.SQLException;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * A fully migrated Postgres and ClickHouse pair, plus a Dragonfly for the Redis rankings, shared by every test that seeds events through the real
 * outbox and relay. The containers start on first use and live until the JVM exits.
 */
public final class EventStoreFixture {
    public static final long LONG_QUERY_TIMEOUT_MILLIS = 60_000;
    private static final String[] CLICKHOUSE_TABLES = {
            "events", "skin_owners", "cape_owners", "skin_heads", "cape_heads", "skin_totals", "cape_totals", "skin_firsts", "cape_firsts",
            "skin_equips_window", "player_name_changes", "stats_minutely", "stats_totals"};

    private static EventStoreFixture instance;

    private final Client client;
    private final String clickhouseUrl;
    private final PGSimpleDataSource dataSource;
    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactionManager;
    private final TransactionTemplate transaction;
    private final EventOutboxRepository outbox;
    private final RelayStateRepository relayState;
    private final RedisTemplate<String, String> redis;
    private final RankingRepository rankings;
    private final RankingRebuilder rankingRebuilder;
    private final EventRelay relay;

    private EventStoreFixture() throws Exception {
        GenericContainer<?> clickhouse = new GenericContainer<>("clickhouse/clickhouse-server:26.8")
                .withEnv("CLICKHOUSE_USER", "mcutils")
                .withEnv("CLICKHOUSE_PASSWORD", "mcutils")
                .withEnv("CLICKHOUSE_DB", "mcutils")
                .withExposedPorts(8123)
                .waitingFor(Wait.forHttp("/ping").forPort(8123));
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");
        GenericContainer<?> dragonfly = new GenericContainer<>("docker.dragonflydb.io/dragonflydb/dragonfly")
                .withExposedPorts(6379)
                .waitingFor(Wait.forListeningPort());
        clickhouse.start();
        postgres.start();
        dragonfly.start();

        this.clickhouseUrl = "http://" + clickhouse.getHost() + ":" + clickhouse.getMappedPort(8123);
        this.client = new Client.Builder()
                .addEndpoint(this.clickhouseUrl)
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
        new ClickHouseMigrator(this.client, this.dataSource, "classpath:db/clickhouse/V*.sql", LONG_QUERY_TIMEOUT_MILLIS).migrate();

        this.jdbc = new JdbcTemplate(this.dataSource);
        this.transactionManager = new DataSourceTransactionManager(this.dataSource);
        this.transaction = new TransactionTemplate(this.transactionManager);
        this.outbox = new EventOutboxRepository(this.jdbc, this.transactionManager, JsonMapper.builder().build());
        this.relayState = new RelayStateRepository(this.client);
        LettuceConnectionFactory redisFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(dragonfly.getHost(), dragonfly.getMappedPort(6379)));
        redisFactory.afterPropertiesSet();
        this.redis = new RedisTemplate<>();
        this.redis.setConnectionFactory(redisFactory);
        this.redis.setKeySerializer(new StringRedisSerializer());
        this.redis.setValueSerializer(new StringRedisSerializer());
        this.redis.afterPropertiesSet();
        this.rankings = new RankingRepository(this.redis);
        this.rankingRebuilder = new RankingRebuilder(new RankingSourceRepository(this.client, LONG_QUERY_TIMEOUT_MILLIS), this.rankings);
        this.relay = relay(1000);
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

    /**
     * The HTTP endpoint of the ClickHouse container; the credentials are {@code mcutils}/{@code mcutils}
     * and the database {@code mcutils}.
     */
    public String clickhouseUrl() {
        return this.clickhouseUrl;
    }

    public PGSimpleDataSource dataSource() {
        return this.dataSource;
    }

    public JdbcTemplate jdbc() {
        return this.jdbc;
    }

    public DataSourceTransactionManager transactionManager() {
        return this.transactionManager;
    }

	public CosmeticReadRepository cosmetics() {
		return new CosmeticReadRepository(jdbc);
	}

	public PlayerHistoryRepository histories() {
		return new PlayerHistoryRepository(jdbc, JsonMapper.builder().build());
	}

	public void backfill() {
		new EventReadBackfill(jdbc, client, JsonMapper.builder().build(), lock(), relay(1000),
				LONG_QUERY_TIMEOUT_MILLIS).afterSingletonsInstantiated();
	}

    public EventOutboxRepository outbox() {
        return this.outbox;
    }

    public RelayStateRepository relayState() {
        return this.relayState;
    }

    public RedisTemplate<String, String> redis() {
        return this.redis;
    }

    public RankingRepository rankings() {
        return this.rankings;
    }

    public RankingRebuilder rankingRebuilder() {
        return this.rankingRebuilder;
    }

    /**
     * A lock whose connections come straight from the data source, so a test can look at them.
     */
    public RelayLock lock() {
        return new RelayLock(() -> this.dataSource.getConnection());
    }

    public RelayLock lock(RelayLock.ConnectionFactory connections) {
        return new RelayLock(connections);
    }

    /**
     * A relay over the fixture's stores. Each call is a new instance, so it also runs its once-per-process
     * position check against whatever the stores hold at that moment.
     */
    public EventRelay relay(int batchSize) {
        return relay(batchSize, this.outbox, lock());
    }

    public EventRelay relay(int batchSize, EventOutboxRepository repository, RelayLock lock) {
        return new EventRelay(repository, this.relayState, this.client, batchSize, 1, 0, LONG_QUERY_TIMEOUT_MILLIS, lock,
				new EventStoreMetrics(new PrometheusRegistry(), Clock.systemUTC()), this.rankings, this.rankingRebuilder, histories(), cosmetics());
    }

    /**
     * A relay that reports every table it has just written, so a test can fail it between two inserts.
     */
    public EventRelay relayFailingAfter(int batchSize, Consumer<String> afterInsert) {
        return new EventRelay(this.outbox, this.relayState, this.client, batchSize, 1, 0, LONG_QUERY_TIMEOUT_MILLIS, lock(),
				new EventStoreMetrics(new PrometheusRegistry(), Clock.systemUTC()), this.rankings, this.rankingRebuilder, histories(), cosmetics()) {
            @Override
            void send(long batch, String table, List<String> columns, xyz.mcutils.backend.common.clickhouse.RowBinaryWriter body) {
                super.send(batch, table, columns, body);
                afterInsert.accept(table);
            }
        };
    }

    public void append(List<OutboxEvent> events) {
        this.transaction.executeWithoutResult((status) -> this.outbox.append(events));
    }

    public void flushRedis() {
        this.redis.execute((RedisCallback<Void>) (connection) -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    /**
     * Empties every table a test can seed, in all three stores. Redis is left without its sentinel, so
     * the first relayed batch rebuilds the rankings.
     */
    public void reset() {
        flushRedis();
		this.jdbc.execute("TRUNCATE players, refresh_hot, event_outbox, player_history_read, cosmetic_read, event_read_snapshot, skins, capes RESTART IDENTITY CASCADE");
        this.jdbc.execute("ALTER SEQUENCE event_relay_batch_seq RESTART");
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
        append(events);
        try {
            while (this.relay.relay(() -> true)) {
                // Drain the outbox batch by batch.
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Relay failed", exception);
        }
    }
}
