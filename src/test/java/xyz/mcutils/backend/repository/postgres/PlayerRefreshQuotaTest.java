package xyz.mcutils.backend.repository.postgres;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import xyz.mcutils.backend.repository.postgres.RefreshSweepRepository.SweepBatch;

import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.RETURNS_DEEP_STUBS;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlayerRefreshQuotaTest {
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private final RefreshHotRepository hot = mock(RefreshHotRepository.class);
    private final RefreshSweepRepository sweep = mock(RefreshSweepRepository.class);
    private final PlayerRefreshRepository refresh =
            new PlayerRefreshRepository(mock(JdbcClient.class, RETURNS_DEEP_STUBS), this.hot, this.sweep, 0.2);

    private static List<Long> pids(int count) {
        return LongStream.rangeClosed(1, count).boxed().toList();
    }

    @Test
    void reserveRoundsUpAndStaysInsideTheChunk() {
        assertEquals(200, PlayerRefreshRepository.sweepReserve(1000, 0.2));
        assertEquals(1, PlayerRefreshRepository.sweepReserve(3, 0.2));
        assertEquals(0, PlayerRefreshRepository.sweepReserve(1000, 0));
        assertEquals(10, PlayerRefreshRepository.sweepReserve(10, 5));
    }

    @Test
    void hotBacklogCannotTakeTheSweepReserve() {
        when(this.hot.claimDue(NOW, 800)).thenReturn(pids(800));
        when(this.sweep.claim(NOW, 200)).thenReturn(new SweepBatch(pids(200), null));

        this.refresh.claimDue(NOW, 1000);

        verify(this.hot).claimDue(NOW, 800);
        verify(this.sweep).claim(NOW, 200);
        verify(this.hot, never()).claimDue(NOW, 200);
    }

    @Test
    void sweepSpareQuotaGoesBackToHot() {
        when(this.hot.claimDue(NOW, 800)).thenReturn(pids(800));
        when(this.sweep.claim(NOW, 200)).thenReturn(new SweepBatch(pids(50), null));
        when(this.hot.claimDue(NOW, 150)).thenReturn(pids(150));

        this.refresh.claimDue(NOW, 1000);

        var order = inOrder(this.hot, this.sweep);
        order.verify(this.hot).claimDue(NOW, 800);
        order.verify(this.sweep).claim(NOW, 200);
        order.verify(this.hot).claimDue(NOW, 150);
    }

    @Test
    void sweepTakesWhatHotLeavesUnused() {
        when(this.hot.claimDue(NOW, 800)).thenReturn(pids(100));
        when(this.sweep.claim(NOW, 900)).thenReturn(new SweepBatch(pids(900), null));

        this.refresh.claimDue(NOW, 1000);

        verify(this.sweep).claim(NOW, 900);
        verify(this.hot, never()).claimDue(NOW, 100);
    }
}
