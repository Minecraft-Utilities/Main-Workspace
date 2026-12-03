package xyz.mcutils.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.jetbrains.annotations.Nullable;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.metric.impl.player.RefreshChecksDroppedMetric;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;
import xyz.mcutils.backend.repository.clickhouse.RefreshCheckRepository;
import xyz.mcutils.backend.repository.clickhouse.RefreshCheckRepository.RefreshCheck;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Collects the outcome of every refresh check in memory and writes them to ClickHouse in batches.
 * Refreshing never waits on or fails because of it: a full queue drops new checks, and a batch
 * ClickHouse refuses is dropped after a warning.
 */
@Service
@Slf4j
public class RefreshCheckLog {
    static final int MAX_QUEUED = 500_000;
    private static final int MAX_BATCH = 50_000;

    private final RefreshCheckRepository repository;
    private final ConcurrentLinkedQueue<RefreshCheck> queue = new ConcurrentLinkedQueue<>();
    private final AtomicInteger queued = new AtomicInteger();

    public RefreshCheckLog(RefreshCheckRepository repository) {
        this.repository = repository;
    }

    /**
     * Queues one completed check of a due player. A cold player's last check is only derived from the
     * sweep checkpoints, so it is recorded as unknown rather than as a guess.
     */
    public void record(DuePlayer player, boolean changed, Instant at) {
        Long sinceLastSeconds = player.hot() ? Math.max(0, Duration.between(player.lastUpdated(), at).toSeconds()) : null;
        record(player.pid(), at, changed, sinceLastSeconds);
    }

    void record(long pid, Instant at, boolean changed, @Nullable Long sinceLastSeconds) {
        if (this.queued.incrementAndGet() > MAX_QUEUED) {
            this.queued.decrementAndGet();
            MetricService.getMetric(RefreshChecksDroppedMetric.class).record(RefreshChecksDroppedMetric.QUEUE_FULL, 1);
            return;
        }
        this.queue.add(new RefreshCheck(pid, at, changed, sinceLastSeconds));
    }

    /**
     * Writes everything queued so far, in batches.
     *
     * @return how many checks were taken from the queue
     */
    public int flush() {
        int taken = 0;
        List<RefreshCheck> batch = drain();
        while (!batch.isEmpty()) {
            taken += batch.size();
            try {
                this.repository.insertAll(batch);
            } catch (RuntimeException exception) {
                MetricService.getMetric(RefreshChecksDroppedMetric.class).record(RefreshChecksDroppedMetric.INSERT_FAILED, batch.size());
                log.warn("Dropped {} refresh checks: {}", batch.size(), exception.toString());
            }
            batch = drain();
        }
        return taken;
    }

    private List<RefreshCheck> drain() {
        List<RefreshCheck> batch = new ArrayList<>();
        RefreshCheck check;
        while (batch.size() < MAX_BATCH && (check = this.queue.poll()) != null) {
            batch.add(check);
        }
        this.queued.addAndGet(-batch.size());
        return batch;
    }
}
