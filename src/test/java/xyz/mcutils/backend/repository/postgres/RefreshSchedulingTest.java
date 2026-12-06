package xyz.mcutils.backend.repository.postgres;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.common.PlayerRefreshSchedule;
import xyz.mcutils.backend.event.EventOutboxRepository;
import xyz.mcutils.backend.model.persistence.postgres.PlayerRow;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.HotState;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.ScheduleUpdate;
import xyz.mcutils.backend.repository.postgres.RefreshSweepRepository.SweepBatch;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The hot/cold refresh scheduling against the real migrated schema.
 */
@Testcontainers
class RefreshSchedulingTest {
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18-alpine");
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private static JdbcTemplate jdbc;
    private static DataSourceTransactionManager transactionManager;
    private static long skinId;
    private static RefreshHotRepository hot;
    private static RefreshSweepRepository sweep;
    private static PlayerRefreshRepository refresh;
    private static PlayerCreateRepository create;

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
        JdbcClient client = JdbcClient.create(dataSource);
        JpaRepositories jpa = JpaRepositories.of(dataSource);
        hot = new RefreshHotRepository(client, jpa.get(RefreshHotRowRepository.class));
        sweep = new RefreshSweepRepository(client, jpa.get(RefreshSweepCheckpointRepository.class));
        refresh = new PlayerRefreshRepository(client, hot, sweep, 0.1, 0.7);
        EventOutboxRepository outbox = new EventOutboxRepository(jdbc, transactionManager, JsonMapper.builder().build());
        create = new PlayerCreateRepository(client, hot, outbox);
        skinId = jdbc.queryForObject(
                "INSERT INTO skins (texture_id, model, legacy, first_seen) "
                        + "VALUES (decode(repeat('ab', 32), 'hex'), 'DEFAULT', false, now()) RETURNING id",
                Long.class);
    }

    @AfterAll
    static void stop() {
        POSTGRES.stop();
    }

    @BeforeEach
    void reset() {
        jdbc.execute("TRUNCATE players, refresh_hot, refresh_sweep_checkpoints RESTART IDENTITY CASCADE");
        jdbc.update("UPDATE refresh_sweep SET cursor_pid = 0, pass = 1");
    }

    @Test
    void sweepClaimsColdPlayersInPidOrderAndAdvancesTheCursor() {
        List<Long> pids = insertPlayers(5);

        assertEquals(pids.subList(0, 2), sweep.claim(NOW, 2).pids());
        assertEquals(new Cursor(pids.get(1), 1), cursor());

        assertEquals(pids.subList(2, 4), sweep.claim(NOW, 2).pids());
        assertEquals(new Cursor(pids.get(3), 1), cursor());
    }

    @Test
    void sweepSkipsHotPlayers() {
        List<Long> pids = insertPlayers(4);
        hot.insertNew(List.of(pids.get(1)), NOW);

        assertEquals(List.of(pids.get(0), pids.get(2)), sweep.claim(NOW, 2).pids());
        assertEquals(new Cursor(pids.get(2), 1), cursor());
    }

    @Test
    void sweepWrapsAtTheEndOfPlayersAndIncrementsThePass() {
        List<Long> pids = insertPlayers(3);

        assertEquals(pids.subList(0, 2), sweep.claim(NOW, 2).pids());
        SweepBatch last = sweep.claim(NOW.plusSeconds(10), 2);

        assertEquals(List.of(pids.get(2)), last.pids());
        assertEquals(new Cursor(0, 2), cursor());
        assertEquals(pids.subList(0, 2), sweep.claim(NOW.plusSeconds(20), 2).pids());
    }

    @Test
    void sweepWrapsOnTheStepAfterAnExactFit() {
        List<Long> pids = insertPlayers(2);

        assertEquals(pids, sweep.claim(NOW, 2).pids());
        assertEquals(new Cursor(pids.get(1), 1), cursor());

        assertTrue(sweep.claim(NOW.plusSeconds(10), 2).pids().isEmpty());
        assertEquals(new Cursor(0, 2), cursor());
    }

    @Test
    void sweepOverNoPlayersDoesNotAdvanceThePass() {
        assertTrue(sweep.claim(NOW, 5).pids().isEmpty());
        assertEquals(new Cursor(0, 1), cursor());
    }

    @Test
    void claimDueTakesDueHotPlayersThenEarlyHotPlayersThenFillsFromTheSweep() {
        List<Long> pids = insertPlayers(5);
        insertHot(pids.get(3), 2.0, 10, NOW.minus(Duration.ofHours(1)), null);
        insertHot(pids.get(4), 2.0, 10, NOW.minus(Duration.ofHours(2)), null);
        insertHot(pids.get(2), 2.0, 10, NOW.plus(Duration.ofHours(1)), null);
        jdbc.update("UPDATE refresh_hot SET last_updated = ? WHERE pid = ?",
                OffsetDateTime.ofInstant(NOW.minus(Duration.ofHours(1)), ZoneOffset.UTC), pids.get(2));

        List<DuePlayer> due = refresh.claimDue(NOW, 4);

        assertEquals(List.of(pids.get(0), pids.get(2), pids.get(3), pids.get(4)), due.stream().map(DuePlayer::pid).toList());
        assertEquals(List.of(false, true, true, true), due.stream().map(DuePlayer::hot).toList());
        assertEquals(new Cursor(pids.get(0), 1), cursor());
        assertEquals(List.of(), hot.claimDue(NOW, 10));
    }

    @Test
    void claimDueDoesNotClaimEarlyAHotPlayerThatIsNotPastMinInterval() {
        List<Long> pids = insertPlayers(4);
        insertHot(pids.get(1), 2.0, 10, NOW.plus(Duration.ofHours(1)), null);

        List<DuePlayer> due = refresh.claimDue(NOW, 4);

        assertEquals(List.of(pids.get(0), pids.get(2), pids.get(3)), due.stream().map(DuePlayer::pid).toList());
        assertEquals(List.of(false, false, false), due.stream().map(DuePlayer::hot).toList());
        assertEquals(NOW.plus(Duration.ofHours(1)), nextRefreshAt(pids.get(1)));
    }

    @Test
    void coldPlayersAreLoadedWithTheEndOfThePreviousPassAsTheirLastCheck() {
        List<Long> pids = insertPlayers(2);
        Instant previousPassEnd = NOW.minus(Duration.ofDays(10));
        setSweep(0, 2);
        insertCheckpoint(previousPassEnd, 1, pids.get(1));

        List<DuePlayer> due = refresh.claimDue(NOW, 5);

        assertEquals(2, due.size());
        due.forEach(player -> {
            assertFalse(player.hot());
            assertEquals(0, player.changeCount());
            assertEquals(0, player.observedDays());
            assertEquals(previousPassEnd, player.lastUpdated());
        });
    }

    @Test
    void coldPlayersFallBackToFirstSeenBeforeAnyCheckpointExists() {
        long pid = insertPlayers(1).getFirst();
        Instant firstSeen = jdbc.queryForObject("SELECT first_seen FROM players WHERE pid = ?", OffsetDateTime.class, pid).toInstant();

        DuePlayer player = refresh.claimDue(NOW, 5).getFirst();

        assertEquals(firstSeen, player.lastUpdated());
    }

    @Test
    void upsertingAHotPlayerKeepsItsViewedUntil() {
        long pid = insertPlayers(1).getFirst();
        Instant viewedUntil = NOW.plus(Duration.ofDays(5));
        insertHot(pid, 0.1, 5, NOW, viewedUntil);

        hot.upsertSchedules(List.of(new ScheduleUpdate(pid, NOW.plusSeconds(60), 1.1, 6, NOW)));

        assertEquals(viewedUntil, viewedUntil(pid));
        assertEquals(1.1, jdbc.queryForObject("SELECT change_count FROM refresh_hot WHERE pid = ?", Double.class, pid));
    }

    @Test
    void failureBumpsOnlyMoveTheNextRefreshOfHotPlayers() {
        long pid = insertPlayers(1).getFirst();
        insertHot(pid, 1.0, 5, NOW, null);
        Instant retryAt = NOW.plus(PlayerRefreshSchedule.FAILURE_BACKOFF);

        hot.bumpFailures(List.of(pid), retryAt);

        assertEquals(retryAt, jdbc.queryForObject("SELECT next_refresh_at FROM refresh_hot WHERE pid = ?", OffsetDateTime.class, pid).toInstant());
        assertEquals(1.0, jdbc.queryForObject("SELECT change_count FROM refresh_hot WHERE pid = ?", Double.class, pid));
    }

    @Test
    void hotPlayersAreDemotedOnlyWhenEvidenceIsLowAndViewingHasLapsed() {
        List<Long> pids = insertPlayers(5);
        double belowThreshold = PlayerRefreshSchedule.HOT_CHANGE_THRESHOLD - 0.1;
        double aboveThreshold = PlayerRefreshSchedule.HOT_CHANGE_THRESHOLD + 0.1;
        insertHot(pids.get(0), belowThreshold, 5, NOW, null);
        insertHot(pids.get(1), belowThreshold, 5, NOW, NOW.minusSeconds(1));
        insertHot(pids.get(2), belowThreshold, 5, NOW, NOW.plusSeconds(3600));
        insertHot(pids.get(3), aboveThreshold, 5, NOW, null);
        insertHot(pids.get(4), belowThreshold, 5, NOW, null);

        hot.recordUnchanged(List.of(
                new ScheduleUpdate(pids.get(0), NOW.plusSeconds(60), belowThreshold, 5, NOW),
                new ScheduleUpdate(pids.get(1), NOW.plusSeconds(60), belowThreshold, 5, NOW),
                new ScheduleUpdate(pids.get(2), NOW.plusSeconds(60), belowThreshold, 5, NOW),
                new ScheduleUpdate(pids.get(3), NOW.plusSeconds(60), aboveThreshold, 5, NOW)), NOW);

        assertEquals(List.of(pids.get(2), pids.get(3), pids.get(4)), hotPids());
    }

    @Test
    void newPlayersStartHotWithAFreshSchedule() {
        PlayerRow first = newPlayerRow("First");
        PlayerRow second = newPlayerRow("Second");

        int inserted = create.insertAll(List.of(first, second), NOW);

        assertEquals(2, inserted);
        assertEquals(2, hotRowCount());
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM refresh_hot ORDER BY pid LIMIT 1");
        assertEquals(0.0, (double) row.get("change_count"));
        assertEquals(0.0, (double) row.get("observed_days"));
        assertEquals(NOW, instantOf(row.get("last_updated")));
        assertEquals(NOW.plus(PlayerRefreshSchedule.BASE_INTERVAL), instantOf(row.get("next_refresh_at")));
        assertEquals(null, row.get("viewed_until"));
    }

    @Test
    void aRecreatedPlayerDoesNotGetASecondHotRow() {
        PlayerRow player = newPlayerRow("Twice");
        create.insertAll(List.of(player), NOW);
        long pid = hotPids().getFirst();
        jdbc.update("UPDATE refresh_hot SET change_count = 3 WHERE pid = ?", pid);

        int inserted = create.insertAll(List.of(player), NOW.plusSeconds(60));

        assertEquals(0, inserted);
        assertEquals(1, hotRowCount());
        assertEquals(3.0, jdbc.queryForObject("SELECT change_count FROM refresh_hot WHERE pid = ?", Double.class, pid));
    }

    @Test
    void markViewedCreatesAHotRowForAColdPlayerAndNeverShortensAnExpiry() {
        long pid = insertPlayers(1).getFirst();
        Instant until = NOW.plus(Duration.ofDays(30));

        hot.markViewed(pid, NOW, until);

        assertEquals(1, hotRowCount());
        assertEquals(until, viewedUntil(pid));
        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM refresh_hot WHERE pid = ?", pid);
        assertEquals(0.0, (double) row.get("change_count"));
        assertEquals(0.0, (double) row.get("observed_days"));
        assertEquals(NOW.plus(PlayerRefreshSchedule.BASE_INTERVAL), instantOf(row.get("next_refresh_at")));

        hot.markViewed(pid, NOW, until.plus(Duration.ofDays(1)));
        assertEquals(until.plus(Duration.ofDays(1)), viewedUntil(pid));

        hot.markViewed(pid, NOW, until);
        assertEquals(until.plus(Duration.ofDays(1)), viewedUntil(pid));
    }

    @Test
    void aViewedColdPlayerKeepsWhenTheSweepLastCheckedItAsItsLastUpdate() {
        List<Long> pids = insertPlayers(2);
        Instant firstSeen = jdbc.queryForObject("SELECT first_seen FROM players WHERE pid = ?", OffsetDateTime.class, pids.get(1)).toInstant();
        Instant coveredAt = NOW.minus(Duration.ofDays(3));
        setSweep(0, 2);
        insertCheckpoint(coveredAt, 1, pids.get(0));

        hot.markViewed(pids.get(0), NOW, NOW.plus(Duration.ofDays(30)));
        hot.markViewed(pids.get(1), NOW, NOW.plus(Duration.ofDays(30)));

        assertEquals(coveredAt, lastUpdated(pids.get(0)));
        assertEquals(0.0, jdbc.queryForObject("SELECT observed_days FROM refresh_hot WHERE pid = ?", Double.class, pids.get(0)));
        jdbc.update("DELETE FROM refresh_hot WHERE pid = ?", pids.get(1));
        jdbc.update("DELETE FROM refresh_sweep_checkpoints");
        hot.markViewed(pids.get(1), NOW, NOW.plus(Duration.ofDays(30)));
        assertEquals(firstSeen, lastUpdated(pids.get(1)));
    }

    @Test
    void markViewedIgnoresAPlayerThatDoesNotExist() {
        hot.markViewed(424_242, NOW, NOW.plus(Duration.ofDays(30)));

        assertEquals(0, hotRowCount());
    }

    @Test
    void claimingLeasesTheHotPlayersSoNoOtherClaimTakesThem() {
        List<Long> pids = insertPlayers(3);
        insertHot(pids.get(0), 2.0, 10, NOW.minus(Duration.ofHours(2)), null);
        insertHot(pids.get(1), 2.0, 10, NOW.minus(Duration.ofHours(1)), null);
        insertHot(pids.get(2), 2.0, 10, NOW.plus(Duration.ofHours(1)), null);

        assertEquals(List.of(pids.get(0), pids.get(1)), hot.claimDue(NOW, 10).stream().sorted().toList());

        assertEquals(List.of(), hot.claimDue(NOW, 10));
        assertEquals(NOW.plus(PlayerRefreshSchedule.FAILURE_BACKOFF), nextRefreshAt(pids.get(0)));
        assertEquals(List.of(pids.get(0)), hot.claimDue(NOW.plus(PlayerRefreshSchedule.FAILURE_BACKOFF).plusSeconds(1), 1));
    }

    @Test
    void claimingSkipsHotRowsAnotherClaimHasLocked() throws Exception {
        List<Long> pids = insertPlayers(2);
        insertHot(pids.get(0), 2.0, 10, NOW.minusSeconds(60), null);
        insertHot(pids.get(1), 2.0, 10, NOW.minusSeconds(30), null);

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            jdbc.queryForObject("SELECT pid FROM refresh_hot WHERE pid = ? FOR UPDATE", Long.class, pids.get(0));
            List<Long> claimed = runOnAnotherThread(() -> hot.claimDue(NOW, 10));
            assertEquals(List.of(pids.get(1)), claimed);
        });
        assertEquals(NOW.plus(PlayerRefreshSchedule.FAILURE_BACKOFF), nextRefreshAt(pids.get(1)));
        assertEquals(NOW.minusSeconds(60), nextRefreshAt(pids.get(0)));
    }

    @Test
    void concurrentRunsNeverClaimTheSamePlayer() throws Exception {
        List<Long> pids = insertPlayers(80);
        List<Long> hotPids = pids.subList(0, 40);
        hotPids.forEach(pid -> insertHot(pid, 2.0, 10, NOW.minus(Duration.ofHours(1)), null));
        int chunk = 30;
        CyclicBarrier start = new CyclicBarrier(2);
        List<Callable<List<DuePlayer>>> runs = new ArrayList<>();
        for (int run = 0; run < 2; run++) {
            runs.add(() -> {
                start.await();
                return new TransactionTemplate(transactionManager).execute(status -> refresh.claimDue(NOW, chunk));
            });
        }

        List<Long> claimed = new ArrayList<>();
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            for (Future<List<DuePlayer>> future : executor.invokeAll(runs)) {
                future.get().forEach(player -> claimed.add(player.pid()));
            }
        }

        assertEquals(2 * chunk, claimed.size());
        assertEquals(claimed.size(), new HashSet<>(claimed).size());
        assertTrue(claimed.containsAll(hotPids));
    }

    @Test
    void markViewedKeepsTheScheduleOfAnExistingHotPlayer() {
        long pid = insertPlayers(1).getFirst();
        Instant next = NOW.plus(Duration.ofHours(7));
        insertHot(pid, 2.5, 12, next, null);

        hot.markViewed(pid, NOW, NOW.plus(Duration.ofDays(30)));

        Map<String, Object> row = jdbc.queryForMap("SELECT * FROM refresh_hot WHERE pid = ?", pid);
        assertEquals(2.5, (double) row.get("change_count"));
        assertEquals(12.0, (double) row.get("observed_days"));
        assertEquals(next, instantOf(row.get("next_refresh_at")));
        assertEquals(NOW.plus(Duration.ofDays(30)), viewedUntil(pid));
    }

    @Test
    void onDemandRefreshNeedsAViewedAndDueRow() {
        List<Long> pids = insertPlayers(4);
        insertHot(pids.get(0), 1, 5, NOW.minusSeconds(60), NOW.plusSeconds(3600));
        insertHot(pids.get(1), 1, 5, NOW.plusSeconds(60), NOW.plusSeconds(3600));
        insertHot(pids.get(2), 1, 5, NOW.minusSeconds(60), NOW.minusSeconds(1));
        insertHot(pids.get(3), 1, 5, NOW.minusSeconds(60), null);

        Optional<HotState> viewedAndDue = hot.findViewedAndDue(pids.get(0), NOW);

        assertTrue(viewedAndDue.isPresent());
        assertEquals(5.0, viewedAndDue.get().observedDays());
        assertTrue(hot.findViewedAndDue(pids.get(1), NOW).isEmpty());
        assertTrue(hot.findViewedAndDue(pids.get(2), NOW).isEmpty());
        assertTrue(hot.findViewedAndDue(pids.get(3), NOW).isEmpty());
    }

    @Test
    void lastUpdatedOfAColdPlayerComesFromCheckpointsAcrossAPassBoundary() {
        setSweep(150, 3);
        Instant previousStart = NOW.minus(Duration.ofDays(10));
        Instant previousEnd = NOW.minus(Duration.ofDays(8));
        Instant currentStart = NOW.minus(Duration.ofDays(1));
        Instant currentLater = NOW.minus(Duration.ofHours(12));
        insertCheckpoint(previousStart, 2, 100);
        insertCheckpoint(previousEnd, 2, 1000);
        insertCheckpoint(currentStart, 3, 50);
        insertCheckpoint(currentLater, 3, 150);

        assertEquals(Optional.of(currentStart), sweep.lastPassed(40));
        assertEquals(Optional.of(currentLater), sweep.lastPassed(100));
        assertEquals(Optional.of(previousEnd), sweep.lastPassed(400));
    }

    @Test
    void playerStatsUseTheHotRowFirstThenCheckpointsThenFirstSeen() {
        List<Long> pids = insertPlayers(3);
        Instant firstSeen = jdbc.queryForObject("SELECT first_seen FROM players WHERE pid = ?", OffsetDateTime.class, pids.get(2)).toInstant();
        insertHot(pids.get(0), 1, 5, NOW, null);
        jdbc.update("UPDATE refresh_hot SET last_updated = ? WHERE pid = ?", OffsetDateTime.ofInstant(NOW.minusSeconds(90), ZoneOffset.UTC), pids.get(0));
        setSweep(0, 2);
        insertCheckpoint(NOW.minus(Duration.ofDays(3)), 1, pids.get(1));
        jdbc.update("INSERT INTO player_monthly_views (pid, views) VALUES (?, 7)", pids.get(0));

        PlayerRefreshRepository.PlayerStats hotStats = refresh.loadStats(List.of(pids.get(0))).get(pids.get(0));
        assertEquals(NOW.minusSeconds(90), hotStats.lastUpdated());
        assertEquals(7, hotStats.monthlyViews());

        PlayerRefreshRepository.PlayerStats coldStats = refresh.loadStats(List.of(pids.get(1))).get(pids.get(1));
        assertEquals(NOW.minus(Duration.ofDays(3)), coldStats.lastUpdated());
        assertEquals(0, coldStats.monthlyViews());

        jdbc.update("DELETE FROM refresh_sweep_checkpoints");
        assertEquals(firstSeen, refresh.loadStats(List.of(pids.get(2))).get(pids.get(2)).lastUpdated());
        assertTrue(refresh.loadStats(List.of(999_999L)).isEmpty());
        assertEquals(3, refresh.loadStats(pids).size());
    }

    @Test
    void checkpointsAreWrittenAtMostOncePerMinute() {
        insertPlayers(10);

        sweep.claim(NOW, 2);
        sweep.claim(NOW.plusSeconds(30), 2);
        assertEquals(1, checkpointCount());

        sweep.claim(NOW.plusSeconds(61), 2);
        assertEquals(2, checkpointCount());
        assertEquals(List.of(1, 1), jdbc.queryForList("SELECT pass FROM refresh_sweep_checkpoints ORDER BY at", Integer.class));
        assertEquals(List.of(2L, 6L), jdbc.queryForList("SELECT cursor_pid FROM refresh_sweep_checkpoints ORDER BY at", Long.class));
    }

    @Test
    void checkpointsOlderThanTwoPassesArePrunedWhenThePassWraps() {
        List<Long> pids = insertPlayers(2);
        setSweep(0, 3);
        insertCheckpoint(NOW.minus(Duration.ofDays(30)), 1, 1000);
        insertCheckpoint(NOW.minus(Duration.ofDays(20)), 2, 1000);
        insertCheckpoint(NOW.minus(Duration.ofDays(5)), 3, 1000);

        sweep.claim(NOW, 5);

        assertEquals(new Cursor(0, 4), cursor());
        assertEquals(List.of(3, 3), jdbc.queryForList("SELECT pass FROM refresh_sweep_checkpoints ORDER BY at", Integer.class));
        assertEquals(pids.getLast(), jdbc.queryForObject("SELECT cursor_pid FROM refresh_sweep_checkpoints WHERE at = ?", Long.class, OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC)));
    }

    @Test
    void aWrappingStepCheckpointsEvenWhenOneWasJustWritten() {
        List<Long> pids = insertPlayers(3);
        sweep.claim(NOW, 2);

        sweep.claim(NOW.plusSeconds(10), 2);

        assertEquals(2, checkpointCount());
        assertEquals(List.of(pids.get(1), pids.get(2)), jdbc.queryForList("SELECT cursor_pid FROM refresh_sweep_checkpoints ORDER BY at", Long.class));
        assertEquals(List.of(1, 1), jdbc.queryForList("SELECT pass FROM refresh_sweep_checkpoints ORDER BY at", Integer.class));
    }

    private static List<Long> insertPlayers(int count) {
        List<Long> pids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            pids.add(jdbc.queryForObject(
                    "INSERT INTO players (uuid, username, legacy_account, skin_id, first_seen) "
                            + "VALUES (?, ?, false, ?, ?) RETURNING pid",
                    Long.class, UUID.randomUUID(), "Player" + i, skinId,
                    OffsetDateTime.ofInstant(NOW.minus(Duration.ofDays(400)), ZoneOffset.UTC)));
        }
        return pids;
    }

    private static PlayerRow newPlayerRow(String username) {
        SkinRow skin = new SkinRow();
        skin.setId(skinId);
        return new PlayerRow(UUID.randomUUID(), username, false, skin, null, NOW);
    }

    private static void insertHot(long pid, double changeCount, double observedDays, Instant nextRefreshAt, Instant viewedUntil) {
        jdbc.update("INSERT INTO refresh_hot (pid, change_count, observed_days, last_updated, next_refresh_at, viewed_until) VALUES (?, ?, ?, ?, ?, ?)",
                pid, changeCount, observedDays,
                OffsetDateTime.ofInstant(NOW, ZoneOffset.UTC),
                OffsetDateTime.ofInstant(nextRefreshAt, ZoneOffset.UTC),
                viewedUntil != null ? OffsetDateTime.ofInstant(viewedUntil, ZoneOffset.UTC) : null);
    }

    private static void insertCheckpoint(Instant at, int pass, long cursorPid) {
        jdbc.update("INSERT INTO refresh_sweep_checkpoints (at, pass, cursor_pid) VALUES (?, ?, ?)",
                OffsetDateTime.ofInstant(at, ZoneOffset.UTC), pass, cursorPid);
    }

    private static void setSweep(long cursorPid, int pass) {
        jdbc.update("UPDATE refresh_sweep SET cursor_pid = ?, pass = ?", cursorPid, pass);
    }

    private record Cursor(long pid, int pass) {}

    private static Cursor cursor() {
        return jdbc.queryForObject("SELECT cursor_pid, pass FROM refresh_sweep WHERE id = 1",
                (resultSet, row) -> new Cursor(resultSet.getLong("cursor_pid"), resultSet.getInt("pass")));
    }

    private static <T> T runOnAnotherThread(Callable<T> action) {
        try (ExecutorService executor = Executors.newSingleThreadExecutor()) {
            return executor.submit(action).get(10, TimeUnit.SECONDS);
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static Instant lastUpdated(long pid) {
        return jdbc.queryForObject("SELECT last_updated FROM refresh_hot WHERE pid = ?", OffsetDateTime.class, pid).toInstant();
    }

    private static Instant nextRefreshAt(long pid) {
        return jdbc.queryForObject("SELECT next_refresh_at FROM refresh_hot WHERE pid = ?", OffsetDateTime.class, pid).toInstant();
    }

    private static Instant instantOf(Object timestamp) {
        return ((Timestamp) timestamp).toInstant();
    }

    private static Instant viewedUntil(long pid) {
        return jdbc.queryForObject("SELECT viewed_until FROM refresh_hot WHERE pid = ?", OffsetDateTime.class, pid).toInstant();
    }

    private static int hotRowCount() {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_hot", Integer.class);
    }

    private static int checkpointCount() {
        return jdbc.queryForObject("SELECT count(*) FROM refresh_sweep_checkpoints", Integer.class);
    }

    private static List<Long> hotPids() {
        return jdbc.queryForList("SELECT pid FROM refresh_hot ORDER BY pid", Long.class);
    }
}
