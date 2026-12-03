package xyz.mcutils.backend.service;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.repository.clickhouse.StatsRepository;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StatisticsMemoTest {
    private final StatsRepository statsRepository = mock(StatsRepository.class);
    private final AtomicLong nanos = new AtomicLong();
    private final StatisticsService service = new StatisticsService(this.statsRepository, this.nanos::get);

    @Test
    void scrapesAndRequestsWithinTheMemoShareOneRead() {
        when(this.statsRepository.snapshot()).thenReturn(snapshot(1, 2, 3, 4));

        assertEquals(1, this.service.trackedPlayers());
        assertEquals(2, this.service.trackedSkins());
        assertEquals(3, this.service.trackedCapes());
        assertEquals(4, this.service.nameChanges());
        this.service.getStatistics();

        verify(this.statsRepository, times(1)).snapshot();
    }

    @Test
    void theMemoExpiresAfterFifteenSeconds() {
        when(this.statsRepository.snapshot())
                .thenReturn(snapshot(1, 0, 0, 0))
                .thenReturn(snapshot(5, 0, 0, 0));

        assertEquals(1, this.service.trackedPlayers());
        this.nanos.addAndGet(Duration.ofSeconds(14).toNanos());
        assertEquals(1, this.service.trackedPlayers());
        this.nanos.addAndGet(Duration.ofSeconds(2).toNanos());
        assertEquals(5, this.service.trackedPlayers());
    }

    @Test
    void gaugesKeepTheLastValueWhenClickHouseFails() {
        when(this.statsRepository.snapshot())
                .thenReturn(snapshot(7, 0, 0, 0))
                .thenThrow(new IllegalStateException("clickhouse down"));

        assertEquals(7, this.service.trackedPlayers());
        this.nanos.addAndGet(Duration.ofSeconds(20).toNanos());
        assertEquals(7, this.service.trackedPlayers());
    }

    @Test
    void gaugesAreNaNBeforeTheFirstSuccessfulRead() {
        when(this.statsRepository.snapshot()).thenThrow(new IllegalStateException("clickhouse down"));

        assertTrue(Double.isNaN(this.service.trackedPlayers()));
    }

    @Test
    void theStatisticsEndpointStillFailsWhenNothingIsMemoized() {
        when(this.statsRepository.snapshot()).thenThrow(new IllegalStateException("clickhouse down"));

        assertThrows(IllegalStateException.class, this.service::getStatistics);
    }

    private static StatsRepository.Snapshot snapshot(long players, long skins, long capes, long nameChanges) {
        return new StatsRepository.Snapshot(
                new StatsRepository.Totals(players, skins, capes, nameChanges), new StatsRepository.Rates(0, 0, 0, 0));
    }
}
