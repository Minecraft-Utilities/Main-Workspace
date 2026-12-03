package xyz.mcutils.backend.repository.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository.ViewResult;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Monthly view counting and expiry against the real migrated schema.
 */
@Testcontainers
class PlayerViewRepositoryTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final Duration WINDOW = Duration.ofDays(30);
    private static final long PID = 7;
    private static final byte[] IP_A = ip(1);
    private static final byte[] IP_B = ip(2);

    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static PlayerViewRepository views;
    private static long skinId;

    @BeforeAll
    static void migrate() {
        POSTGRES.start();
        PGSimpleDataSource dataSource = new PGSimpleDataSource();
        dataSource.setUrl(POSTGRES.getJdbcUrl());
        dataSource.setUser(POSTGRES.getUsername());
        dataSource.setPassword(POSTGRES.getPassword());
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .initSql("SET idle_in_transaction_session_timeout = 0")
                .configuration(Map.of("flyway.postgresql.transactional.lock", "false"))
                .load()
                .migrate();
        jdbc = new JdbcTemplate(dataSource);
        transactionManager = new DataSourceTransactionManager(dataSource);
        skinId = jdbc.queryForObject(
                "INSERT INTO skins (texture_id, model, legacy, first_seen) "
                        + "VALUES (decode(repeat('ab', 32), 'hex'), 'DEFAULT', false, now()) RETURNING id",
                Long.class);
        JdbcClient client = JdbcClient.create(dataSource);
        views = new PlayerViewRepository(client, new RefreshHotRepository(client, JpaRepositories.of(dataSource).get(RefreshHotRowRepository.class)), transactionManager);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM player_view_ips");
        jdbc.update("DELETE FROM player_monthly_views");
        jdbc.update("DELETE FROM refresh_hot");
        jdbc.update("DELETE FROM players");
        for (long pid : new long[] {PID, 8}) {
            jdbc.update("INSERT INTO players (pid, uuid, username, legacy_account, skin_id, first_seen) "
                    + "OVERRIDING SYSTEM VALUE VALUES (?, gen_random_uuid(), ?, false, ?, now())", pid, "player" + pid, skinId);
        }
    }

    @Test
    void aRepeatViewFromTheSameIpCountsOnce() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");

        assertEquals(ViewResult.COUNTED, views.recordView(PID, IP_A, now));
        assertEquals(ViewResult.DUPLICATE, views.recordView(PID, IP_A, now.plus(Duration.ofDays(10))));
        assertEquals(ViewResult.COUNTED, views.recordView(PID, IP_B, now.plus(Duration.ofDays(10))));

        assertEquals(2, views(PID));
        assertEquals(now, countedAt(PID, IP_A));
    }

    @Test
    void aFirstViewMakesThePlayerHot() {
        views.recordView(PID, IP_A, Instant.now());

        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM refresh_hot WHERE pid = ? AND viewed_until IS NOT NULL", Integer.class, PID));
    }

    @Test
    void anExpiredViewIsRemovedAndDecremented() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        views.recordView(PID, IP_A, now.minus(WINDOW).minusSeconds(1));
        views.recordView(PID, IP_B, now.minus(Duration.ofDays(1)));
        views.recordView(8, IP_A, now.minus(WINDOW).minusSeconds(1));

        assertEquals(2, views.expire(now, 100));

        assertEquals(1, views(PID));
        assertNull(viewsOrNull(8));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM player_view_ips", Integer.class));
        assertEquals(0, views.expire(now, 100));
    }

    @Test
    void expiryWorksInBatches() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        for (int i = 0; i < 5; i++) {
            views.recordView(PID, ip(10 + i), now.minus(WINDOW).minusSeconds(1));
        }

        assertEquals(2, views.expire(now, 2));
        assertEquals(3, views(PID));
        assertEquals(2, views.expire(now, 2));
        assertEquals(1, views.expire(now, 2));
        assertNull(viewsOrNull(PID));
    }

    @Test
    void aRenewedExpiredRowKeepsTheCountAndSurvivesExpiry() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        views.recordView(PID, IP_A, now.minus(WINDOW).minusSeconds(1));

        assertEquals(ViewResult.RENEWED, views.recordView(PID, IP_A, now));
        assertEquals(1, views(PID));

        assertEquals(0, views.expire(now, 100));
        assertEquals(1, views(PID));
        assertEquals(now, countedAt(PID, IP_A));
    }

    @Test
    void expirySkipsARowAWriterHasLockedAndKeepsTheCountExact() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        views.recordView(PID, IP_A, now.minus(WINDOW).minusSeconds(1));

        TransactionTemplate renewal = new TransactionTemplate(transactionManager);
        renewal.executeWithoutResult(status -> {
            // Another connection, so this one genuinely holds the row lock while the expiry runs.
            Integer locked = new JdbcTemplate(jdbc.getDataSource()).queryForObject(
                    "SELECT 1 FROM player_view_ips WHERE pid = ? FOR UPDATE", Integer.class, PID);
            assertEquals(1, locked);
            int[] expiredWhileLocked = new int[1];
            Thread expiry = Thread.ofPlatform().start(() -> expiredWhileLocked[0] = views.expire(now, 100));
            try {
                expiry.join();
            } catch (InterruptedException exception) {
                throw new IllegalStateException(exception);
            }
            assertEquals(0, expiredWhileLocked[0]);
            jdbc.update("UPDATE player_view_ips SET counted_at = ? WHERE pid = ?", java.sql.Timestamp.from(now), PID);
        });

        assertEquals(0, views.expire(now, 100));
        assertEquals(1, views(PID));
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM player_view_ips", Integer.class));
    }

    @Test
    void aDuplicateViewDoesNotWaitForALockedRow() throws Exception {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        views.recordView(PID, IP_A, now);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT 1 FROM player_view_ips WHERE pid = ? FOR UPDATE", Integer.class, PID);
            try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
                ViewResult result = executor.submit(() -> views.recordView(PID, IP_A, now.plusSeconds(60))).get(5, TimeUnit.SECONDS);
                assertEquals(ViewResult.DUPLICATE, result);
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
        });
    }

    @Test
    void aViewOfAPlayerWithoutARowCountsButCreatesNoHotRow() {
        jdbc.update("DELETE FROM player_view_ips");
        jdbc.update("DELETE FROM player_monthly_views");
        jdbc.update("DELETE FROM players WHERE pid = 8");

        assertEquals(ViewResult.COUNTED, views.recordView(8, IP_A, Instant.now()));
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM refresh_hot WHERE pid = 8", Integer.class));
    }

    @Test
    void aRenewalAfterTheExpiryDeleteInsertsAndCountsAgain() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");
        views.recordView(PID, IP_A, now.minus(WINDOW).minusSeconds(1));

        assertEquals(1, views.expire(now, 100));
        assertNull(viewsOrNull(PID));

        assertEquals(ViewResult.COUNTED, views.recordView(PID, IP_A, now));
        assertEquals(1, views(PID));
        assertTrue(views.expire(now.plus(WINDOW).plusSeconds(1), 100) == 1);
        assertNull(viewsOrNull(PID));
    }

    private static int views(long pid) {
        return jdbc.queryForObject("SELECT views FROM player_monthly_views WHERE pid = ?", Integer.class, pid);
    }

    private static Integer viewsOrNull(long pid) {
        return jdbc.query("SELECT views FROM player_monthly_views WHERE pid = ?", (resultSet, row) -> resultSet.getInt(1), pid)
                .stream().findFirst().orElse(null);
    }

    private static Instant countedAt(long pid, byte[] ipHash) {
        return jdbc.queryForObject("SELECT counted_at FROM player_view_ips WHERE pid = ? AND ip_hash = ?",
                OffsetDateTime.class, pid, ipHash).withOffsetSameInstant(ZoneOffset.UTC).toInstant();
    }

    private static byte[] ip(int seed) {
        byte[] hash = new byte[32];
        hash[0] = (byte) seed;
        return hash;
    }
}
