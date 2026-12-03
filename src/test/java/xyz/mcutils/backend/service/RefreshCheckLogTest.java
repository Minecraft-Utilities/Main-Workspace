package xyz.mcutils.backend.service;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.impl.player.RefreshChecksDroppedMetric;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;

import java.util.UUID;
import xyz.mcutils.backend.repository.clickhouse.RefreshCheckRepository;
import xyz.mcutils.backend.repository.clickhouse.RefreshCheckRepository.RefreshCheck;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class RefreshCheckLogTest {
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private final RefreshCheckRepository repository = mock(RefreshCheckRepository.class);
    @BeforeAll
    static void registerMetrics() {
        MetricServiceTestSupport.registerMetrics();
    }

    private final RefreshCheckLog log = new RefreshCheckLog(this.repository);

    @Test
    void flushWritesQueuedChecksInOneBatch() {
        this.log.record(1, NOW, true, 60L);
        this.log.record(2, NOW, false, null);

        assertEquals(2, this.log.flush());

        verify(this.repository).insertAll(List.of(new RefreshCheck(1, NOW, true, 60L), new RefreshCheck(2, NOW, false, null)));
        assertEquals(0, this.log.flush());
    }

    @Test
    void flushWithNothingQueuedWritesNothing() {
        this.log.flush();
        verify(this.repository, never()).insertAll(anyList());
    }

    @Test
    void failedInsertDoesNotThrowAndCountsTheDroppedBatch() {
        doThrow(new IllegalStateException("down")).when(this.repository).insertAll(anyList());
        double before = dropped(RefreshChecksDroppedMetric.INSERT_FAILED);
        this.log.record(1, NOW, false, 60L);
        this.log.record(2, NOW, false, 60L);

        assertEquals(2, this.log.flush());
        assertEquals(0, this.log.flush());
        assertEquals(before + 2, dropped(RefreshChecksDroppedMetric.INSERT_FAILED));
    }

    @Test
    void fullQueueCountsTheDroppedCheck() {
        double before = dropped(RefreshChecksDroppedMetric.QUEUE_FULL);
        for (int check = 0; check < RefreshCheckLog.MAX_QUEUED + 3; check++) {
            this.log.record(check, NOW, false, null);
        }

        assertEquals(before + 3, dropped(RefreshChecksDroppedMetric.QUEUE_FULL));
    }

    @Test
    void hotPlayerRecordsSecondsSinceItsLastCheck() {
        this.log.record(duePlayer(true, NOW.minusSeconds(90)), true, NOW);
        this.log.flush();

        verify(this.repository).insertAll(List.of(new RefreshCheck(5, NOW, true, 90L)));
    }

    @Test
    void coldPlayerRecordsAnUnknownGap() {
        this.log.record(duePlayer(false, NOW.minusSeconds(90)), false, NOW);
        this.log.flush();

        verify(this.repository).insertAll(List.of(new RefreshCheck(5, NOW, false, null)));
    }

    private static DuePlayer duePlayer(boolean hot, Instant lastUpdated) {
        return new DuePlayer(5, UUID.randomUUID(), "name", false, 1, "skin", null, hot, 0, 0, lastUpdated);
    }

    private static double dropped(String reason) {
        return MetricService.getMetric(RefreshChecksDroppedMetric.class).getValue().counter().labelValues(reason).get();
    }
}
