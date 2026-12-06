package xyz.mcutils.backend.repository.postgres;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import xyz.mcutils.backend.repository.postgres.RefreshSweepRepository.SweepBatch;

import java.time.Instant;
import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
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
            new PlayerRefreshRepository(mock(JdbcClient.class, RETURNS_DEEP_STUBS), this.hot, this.sweep, 0.1, 0.4);

    private static List<Long> pids(int count) {
        return LongStream.rangeClosed(1, count).boxed().toList();
    }

    @Test
    void reserveRoundsUpAndStaysInsideTheChunk() {
        assertEquals(100, PlayerRefreshRepository.sweepReserve(1000, 0.1));
        assertEquals(1, PlayerRefreshRepository.sweepReserve(3, 0.1));
        assertEquals(0, PlayerRefreshRepository.sweepReserve(1000, 0));
        assertEquals(10, PlayerRefreshRepository.sweepReserve(10, 5));
    }

    @Test
    void hotFloorRoundsUpAndStaysInsideTheChunk() {
        assertEquals(400, PlayerRefreshRepository.hotFloor(1000, 0.4));
        assertEquals(2, PlayerRefreshRepository.hotFloor(3, 0.4));
        assertEquals(0, PlayerRefreshRepository.hotFloor(1000, 0));
        assertEquals(10, PlayerRefreshRepository.hotFloor(10, 5));
    }

    @Test
    void hotBacklogCannotTakeTheSweepReserve() {
        when(this.hot.claimDue(NOW, 900)).thenReturn(pids(900));
        when(this.sweep.claim(NOW, 100)).thenReturn(new SweepBatch(pids(100), null));

        this.refresh.claimDue(NOW, 1000);

        verify(this.hot).claimDue(NOW, 900);
        verify(this.sweep).claim(NOW, 100);
        verify(this.hot, never()).claimEarly(any(), anyInt());
    }

    @Test
    void hotFloorIsFilledWithEarlyPlayersWhenFewAreDue() {
        when(this.hot.claimDue(NOW, 900)).thenReturn(pids(30));
        when(this.hot.claimEarly(NOW, 370)).thenReturn(pids(370));
        when(this.sweep.claim(NOW, 600)).thenReturn(new SweepBatch(pids(600), null));

        this.refresh.claimDue(NOW, 1000);

        var order = inOrder(this.hot, this.sweep);
        order.verify(this.hot).claimDue(NOW, 900);
        order.verify(this.hot).claimEarly(NOW, 370);
        order.verify(this.sweep).claim(NOW, 600);
    }

    @Test
    void noEarlyPlayersWhenDueHotMeetsTheFloor() {
        when(this.hot.claimDue(NOW, 900)).thenReturn(pids(400));
        when(this.sweep.claim(NOW, 600)).thenReturn(new SweepBatch(pids(600), null));

        this.refresh.claimDue(NOW, 1000);

        verify(this.hot, never()).claimEarly(any(), anyInt());
        verify(this.sweep).claim(NOW, 600);
    }

    @Test
    void sweepShortfallGoesBackToDueHotPlayers() {
        when(this.hot.claimDue(NOW, 900)).thenReturn(pids(900));
        when(this.sweep.claim(NOW, 100)).thenReturn(new SweepBatch(pids(40), null));
        when(this.hot.claimDue(NOW, 60)).thenReturn(pids(60));

        this.refresh.claimDue(NOW, 1000);

        var order = inOrder(this.hot, this.sweep);
        order.verify(this.hot).claimDue(NOW, 900);
        order.verify(this.sweep).claim(NOW, 100);
        order.verify(this.hot).claimDue(NOW, 60);
        verify(this.hot, never()).claimEarly(NOW, 60);
    }

    @Test
    void sweepTakesAllRemainingWhenHotHasLittleToDo() {
        when(this.hot.claimDue(NOW, 900)).thenReturn(pids(10));
        when(this.hot.claimEarly(NOW, 390)).thenReturn(List.of());
        when(this.sweep.claim(NOW, 990)).thenReturn(new SweepBatch(pids(990), null));

        this.refresh.claimDue(NOW, 1000);

        verify(this.sweep).claim(NOW, 990);
    }

    @Test
    void hotFloorNeverTakesTheSweepReserve() {
        PlayerRefreshRepository allHot = new PlayerRefreshRepository(
                mock(JdbcClient.class, RETURNS_DEEP_STUBS), this.hot, this.sweep, 0.1, 1.0);
        when(this.hot.claimDue(NOW, 900)).thenReturn(List.of());
        when(this.hot.claimEarly(NOW, 900)).thenReturn(List.of());
        when(this.sweep.claim(NOW, 1000)).thenReturn(new SweepBatch(List.of(), null));

        allHot.claimDue(NOW, 1000);

        verify(this.hot).claimEarly(NOW, 900);
        verify(this.sweep).claim(NOW, 1000);
    }
}
