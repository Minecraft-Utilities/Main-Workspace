package xyz.mcutils.backend.event;

import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import xyz.mcutils.backend.event.EventReconciler.Check;
import xyz.mcutils.backend.event.EventReconciler.Mismatch;
import xyz.mcutils.backend.event.EventReconciler.Report;
import xyz.mcutils.backend.metric.impl.event.EventReconcileMismatchesMetric;

import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EventReconcilerTest {
    private static final EventStoreFixture FIXTURE = EventStoreFixture.get();
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final long LONG_WAIT_MILLIS = 10_000;

    private World world;

    /**
     * Three players over three skins and two capes. Player 1 ends on skin B without a cape, player 2
     * on skin A with cape Y, player 3 on skin A with cape X, and the events say exactly that.
     */
    private record World(long skinA, long skinB, long skinC, long capeX, long capeY, long player1, long player2, long player3) {}

    @BeforeEach
    void emptyStoresAndBuildTheWorld() {
        FIXTURE.reset();
        long skinA = FIXTURE.insertSkin("01");
        long skinB = FIXTURE.insertSkin("02");
        long skinC = FIXTURE.insertSkin("03");
        long capeX = FIXTURE.insertCape("01");
        long capeY = FIXTURE.insertCape("02");
        long player1 = FIXTURE.insertPlayer("one", skinB);
        long player2 = FIXTURE.insertPlayer("two", skinA);
        long player3 = FIXTURE.insertPlayer("three", skinA);
        setCape(player2, capeY);
        setCape(player3, capeX);
        this.world = new World(skinA, skinB, skinC, capeX, capeY, player1, player2, player3);
    }

    @Test
    void consistentDataReportsNoMismatches() throws Exception {
        publishBaseEvents();

        Report report = reconcile();

        assertEquals(0, report.total());
        assertEquals(List.of(), report.examples());
        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 0L, Check.CAPE_CURRENT_OWNERS, 0L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 0L), report.counts());
    }

    @Test
    void deliberateMismatchesAreCountedPerCheckWithExamples() throws Exception {
        publishBaseEvents();
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (" + this.world.skinA() + ", 0, 1)");
        execute("INSERT INTO cape_totals (id, unique_owners, current_owners) VALUES (" + this.world.capeX() + ", 1, 0), (99, 0, 4)");

        Report report = reconcile();

        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 1L, Check.CAPE_CURRENT_OWNERS, 1L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 1L), report.counts());
        assertEquals(3, report.total());
        assertTrue(report.examples().contains(new Mismatch(Check.SKIN_CURRENT_OWNERS, this.world.skinA(), 2, 3)));
        assertTrue(report.examples().contains(new Mismatch(Check.CAPE_CURRENT_OWNERS, 99, 0, 4)));
        assertTrue(report.examples().contains(new Mismatch(Check.CAPE_UNIQUE_OWNERS, this.world.capeX(), 2, 3)));
    }

    @Test
    void playersTheEventStoreDoesNotKnowAreAMismatch() throws Exception {
        publishBaseEvents();
        long unknownSkin = FIXTURE.insertSkin("04");
        long unknownCape = FIXTURE.insertCape("03");
        setCape(FIXTURE.insertPlayer("four", unknownSkin), unknownCape);

        Report report = reconcile();

        assertEquals(Map.of(Check.SKIN_CURRENT_OWNERS, 1L, Check.CAPE_CURRENT_OWNERS, 1L, Check.SKIN_UNIQUE_OWNERS, 0L, Check.CAPE_UNIQUE_OWNERS, 0L), report.counts());
    }

    @Test
    void examplesAreBoundedButCountsAreExact() throws Exception {
        for (int id = 100; id < 100 + EventReconciler.MAX_SAMPLE + 5; id++) {
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (" + id + ", 0, 1)");
        }

        Report report = reconcile();

        // Plus the two skins the world's players wear, which ClickHouse has never heard of.
        assertEquals(EventReconciler.MAX_SAMPLE + 5 + 2, report.counts().get(Check.SKIN_CURRENT_OWNERS));
        assertEquals(EventReconciler.MAX_SAMPLE, report.examples().size());
    }

    @Test
    void mismatchesFarApartAreFoundByDrillingDownThroughSeveralChunks() throws Exception {
        publishBaseEvents();
        for (long id : new long[] {5, 1234, 2345}) {
            execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (" + id + ", 0, 1)");
        }

        Report report = reconciler(1000, LONG_WAIT_MILLIS).reconcile().orElseThrow();

        assertEquals(3, report.counts().get(Check.SKIN_CURRENT_OWNERS));
        assertEquals(3, report.total());
        assertEquals(List.of(
                new Mismatch(Check.SKIN_CURRENT_OWNERS, 5, 0, 1),
                new Mismatch(Check.SKIN_CURRENT_OWNERS, 1234, 0, 1),
                new Mismatch(Check.SKIN_CURRENT_OWNERS, 2345, 0, 1)), report.examples());
    }

    @Test
    void errorsThatCancelOutInCountAreStillFoundByTheWeightedSum() throws Exception {
        long skin4 = FIXTURE.insertSkin("04");
        long skin5 = FIXTURE.insertSkin("05");
        FIXTURE.insertPlayer("five", skin4);
        // Players hold skin 4 but ClickHouse has skin 5: one owner each side of the same bucket.
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES (" + skin5 + ", 0, 1)");
        publishBaseEvents();
        execute("TRUNCATE TABLE skin_totals");
        execute("INSERT INTO skin_totals (id, unique_owners, current_owners) VALUES ("
                + this.world.skinA() + ", 3, 2), (" + this.world.skinB() + ", 1, 1), (" + skin5 + ", 0, 1)");

        Report report = reconciler(1000, LONG_WAIT_MILLIS).reconcile().orElseThrow();

        assertTrue(report.examples().contains(new Mismatch(Check.SKIN_CURRENT_OWNERS, skin4, 1, 0)));
        assertTrue(report.examples().contains(new Mismatch(Check.SKIN_CURRENT_OWNERS, skin5, 0, 1)));
    }

    @Test
    void pendingAndClaimedOutboxRowsAreAccountedFor() throws Exception {
        publishBaseEvents();
        // Written to Postgres and the outbox, not yet relayed: player 4 appears and player 2 moves to skin C.
        long fourth = FIXTURE.insertPlayer("four", this.world.skinA());
        FIXTURE.jdbc().update("UPDATE players SET skin_id = ? WHERE pid = ?", this.world.skinC(), this.world.player2());
        FIXTURE.append(List.of(
                new OutboxEvent(fourth, new EventPayload.SkinPayload(this.world.skinA(), null), NOW),
                new OutboxEvent(this.world.player2(), new EventPayload.SkinPayload(this.world.skinC(), this.world.skinA()), NOW)));

        Report unrelayed = reconcile();
        FIXTURE.outbox().claimBatch(1);
        Report claimed = reconcile();

        assertEquals(0, unrelayed.total());
        assertEquals(0, claimed.total());
        assertEquals(0, FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_outbox WHERE batch IS NOT NULL", Integer.class));
    }

    @Test
    void batchInsertedButNotDeletedBeforeACrashIsNeitherMissedNorCountedTwice() throws Exception {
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
        FIXTURE.append(baseEvents());
        try {
            FIXTURE.relay(100, crashing, FIXTURE.lock()).relay(() -> true);
        } catch (IllegalStateException expected) {
            // The batch is now in ClickHouse and still claimed in the outbox.
        }
        assertEquals(8, FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_outbox WHERE batch IS NOT NULL", Integer.class));

        Report report = reconcile();

        assertEquals(0, report.total());
        assertEquals(0, FIXTURE.jdbc().queryForObject("SELECT count(*) FROM event_outbox", Integer.class));
    }

    @Test
    void relayingThePendingRowsKeepsTheReportAtZero() throws Exception {
        publishBaseEvents();
        setCape(this.world.player3(), null);
        FIXTURE.append(List.of(new OutboxEvent(this.world.player3(), new EventPayload.CapePayload(null, this.world.capeX()), NOW)));
        assertEquals(0, reconcile().total());

        FIXTURE.relay(100).relay(() -> true);

        assertEquals(0, reconcile().total());
    }

    @Test
    void givesUpWhileAnotherRunHoldsTheLock() throws Exception {
        EventReconciler impatient = reconciler(100_000, 200);

        Optional<Optional<Report>> outcome = FIXTURE.lock().runLocked((connection) -> impatient.reconcile());

        assertTrue(outcome.isPresent());
        assertEquals(Optional.empty(), outcome.get());
    }

    @Test
    void metricExposesTheCountOfEachCheckUnderAnyLocale() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            EventReconcileMismatchesMetric metric = new EventReconcileMismatchesMetric(new PrometheusRegistry());

            metric.record(new Report(Map.of(Check.SKIN_UNIQUE_OWNERS, 3L), List.of()));

            assertEquals(3.0, metric.getValue().labelValues("skin_unique_owners").get());
            assertEquals(0.0, metric.getValue().labelValues("cape_unique_owners").get());
        } finally {
            Locale.setDefault(previous);
        }
    }

    private List<OutboxEvent> baseEvents() {
        World w = this.world;
        return List.of(
                new OutboxEvent(w.player1(), new EventPayload.SkinPayload(w.skinA(), null), NOW.plusSeconds(1)),
                new OutboxEvent(w.player1(), new EventPayload.CapePayload(w.capeX(), null), NOW.plusSeconds(2)),
                new OutboxEvent(w.player2(), new EventPayload.SkinPayload(w.skinA(), null), NOW.plusSeconds(3)),
                new OutboxEvent(w.player1(), new EventPayload.SkinPayload(w.skinB(), w.skinA()), NOW.plusSeconds(4)),
                new OutboxEvent(w.player1(), new EventPayload.CapePayload(null, w.capeX()), NOW.plusSeconds(5)),
                new OutboxEvent(w.player2(), new EventPayload.CapePayload(w.capeY(), null), NOW.plusSeconds(6)),
                new OutboxEvent(w.player3(), new EventPayload.SkinPayload(w.skinA(), null), NOW.plusSeconds(7)),
                new OutboxEvent(w.player3(), new EventPayload.CapePayload(w.capeX(), null), NOW.plusSeconds(8)));
    }

    private void publishBaseEvents() {
        FIXTURE.publish(baseEvents());
    }

    private static void setCape(long pid, Long capeId) {
        FIXTURE.jdbc().update("UPDATE players SET cape_id = ? WHERE pid = ?", capeId, pid);
    }

    private static EventReconciler reconciler(long chunkSize, long lockWaitMillis) {
        return new EventReconciler(FIXTURE.jdbc(), FIXTURE.transactionManager(), FIXTURE.reconciliation(), FIXTURE.relay(100),
                FIXTURE.lock(), chunkSize, lockWaitMillis);
    }

    private static Report reconcile() throws SQLException {
        return reconciler(100_000, LONG_WAIT_MILLIS).reconcile().orElseThrow();
    }

    private static void execute(String sql) throws Exception {
        FIXTURE.client().execute(sql).get();
    }
}
