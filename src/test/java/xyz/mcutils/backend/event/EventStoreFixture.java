package xyz.mcutils.backend.event;

import org.flywaydb.core.Flyway;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.postgresql.PostgreSQLContainer;
import xyz.mcutils.backend.repository.postgres.CosmeticReadRepository;
import xyz.mcutils.backend.repository.postgres.RankingSourceRepository;
import xyz.mcutils.backend.repository.redis.RankingRepository;

import java.util.Map;
import java.util.UUID;

/**
 * A migrated Postgres plus a Dragonfly for the Redis rankings, shared by every test that seeds rows. The
 * containers start on first use and live until the JVM exits.
 */
public final class EventStoreFixture {
    private static EventStoreFixture instance;

    private final PGSimpleDataSource dataSource;
    private final JdbcTemplate jdbc;
    private final DataSourceTransactionManager transactionManager;
    private final RedisTemplate<String, String> redis;
    private final RankingRepository rankings;
    private final RankingRebuilder rankingRebuilder;

    private EventStoreFixture() throws Exception {
        PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18-alpine");
        GenericContainer<?> dragonfly = new GenericContainer<>("docker.dragonflydb.io/dragonflydb/dragonfly")
                .withExposedPorts(6379)
                .waitingFor(Wait.forListeningPort());
        postgres.start();
        dragonfly.start();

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

        this.jdbc = new JdbcTemplate(this.dataSource);
        this.transactionManager = new DataSourceTransactionManager(this.dataSource);
        LettuceConnectionFactory redisFactory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(dragonfly.getHost(), dragonfly.getMappedPort(6379)));
        redisFactory.afterPropertiesSet();
        this.redis = new RedisTemplate<>();
        this.redis.setConnectionFactory(redisFactory);
        this.redis.setKeySerializer(new StringRedisSerializer());
        this.redis.setValueSerializer(new StringRedisSerializer());
        this.redis.afterPropertiesSet();
        this.rankings = new RankingRepository(this.redis);
        this.rankingRebuilder = new RankingRebuilder(new RankingSourceRepository(this.jdbc), this.rankings);
    }

    public static synchronized EventStoreFixture get() {
        if (instance == null) {
            try {
                instance = new EventStoreFixture();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not start the Postgres and Redis containers", exception);
            }
        }
        return instance;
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
        return new CosmeticReadRepository(this.jdbc);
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

    public void flushRedis() {
        this.redis.execute((RedisCallback<Void>) (connection) -> {
            connection.serverCommands().flushAll();
            return null;
        });
    }

    /**
     * Empties the tables tests seed in Postgres and the Redis rankings, so each test starts from nothing.
     */
    public void reset() {
        flushRedis();
        this.jdbc.execute("TRUNCATE players, refresh_hot, cosmetic_read, cosmetic_rank_dirty, skins, capes RESTART IDENTITY CASCADE");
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
}
