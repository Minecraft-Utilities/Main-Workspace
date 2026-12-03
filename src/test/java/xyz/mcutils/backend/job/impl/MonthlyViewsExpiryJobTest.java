package xyz.mcutils.backend.job.impl;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MonthlyViewsExpiryJobTest {
    private static final int BATCH_SIZE = 10_000;

    private final PlayerViewRepository repository = mock(PlayerViewRepository.class);
    private final JobContext context = mock(JobContext.class);
    private final MonthlyViewsExpiryJob job = new MonthlyViewsExpiryJob(repository);

    @Test
    void anEmptyRunIsIdle() {
        when(repository.expire(any(Instant.class), eq(BATCH_SIZE))).thenReturn(0);
        when(context.isRunning()).thenReturn(true);

        assertEquals(JobResult.IDLE, job.run(context));
        verify(repository, times(1)).expire(any(Instant.class), eq(BATCH_SIZE));
    }

    @Test
    void aPartialBatchStopsTheLoop() {
        when(repository.expire(any(Instant.class), eq(BATCH_SIZE))).thenReturn(40);
        when(context.isRunning()).thenReturn(true);

        assertEquals(JobResult.WORKED, job.run(context));
        verify(repository, times(1)).expire(any(Instant.class), eq(BATCH_SIZE));
    }

    @Test
    void fullBatchesKeepGoingUntilOneComesBackShort() {
        when(repository.expire(any(Instant.class), eq(BATCH_SIZE))).thenReturn(BATCH_SIZE, BATCH_SIZE, 5);
        when(context.isRunning()).thenReturn(true);

        assertEquals(JobResult.WORKED, job.run(context));
        verify(repository, times(3)).expire(any(Instant.class), eq(BATCH_SIZE));
    }

    @Test
    void aStoppedJobFinishesTheBatchInFlightAndNoMore() {
        when(repository.expire(any(Instant.class), eq(BATCH_SIZE))).thenReturn(BATCH_SIZE);
        when(context.isRunning()).thenReturn(false);

        assertEquals(JobResult.WORKED, job.run(context));
        verify(repository, times(1)).expire(any(Instant.class), eq(BATCH_SIZE));
    }
}
