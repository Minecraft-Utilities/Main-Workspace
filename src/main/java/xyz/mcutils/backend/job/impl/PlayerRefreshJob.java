package xyz.mcutils.backend.job.impl;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import xyz.mcutils.backend.common.AdaptiveRateLimiter;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import xyz.mcutils.backend.exception.impl.RateLimitException;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.impl.player.PlayerRefreshMetric;
import xyz.mcutils.backend.model.token.mojang.MojangProfileToken;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository;
import xyz.mcutils.backend.repository.postgres.PlayerRefreshRepository.DuePlayer;
import xyz.mcutils.backend.repository.postgres.RefreshHotRepository.ScheduleUpdate;
import xyz.mcutils.backend.service.MetricService;
import xyz.mcutils.backend.service.MojangService;
import xyz.mcutils.backend.service.PlayerService;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

@Component
@Slf4j
public class PlayerRefreshJob implements Job {
    private static final Duration CHUNK_TIMEOUT = Duration.ofMinutes(10);
    private final int refreshChunkSize;
    private final int concurrentFetches;
    private final MojangService mojangService;
    private final PlayerService playerService;
    private final PlayerRefreshRepository playerRefreshRepository;
    private final ExecutorService refreshExecutor;
    private final AdaptiveRateLimiter rateLimiter;

    public PlayerRefreshJob(
            MojangService mojangService,
            PlayerService playerService,
            PlayerRefreshRepository playerRefreshRepository,
            @Value("${mc-utils.player-refresh.chunk-size:2500}") int refreshChunkSize,
            @Value("${mc-utils.player-refresh.concurrent-fetches:200}") int concurrentFetches,
            @Value("${mc-utils.player-refresh.requests-per-second:240}") double requestsPerSecond
    ) {
        this.rateLimiter = new AdaptiveRateLimiter("player-refresh", requestsPerSecond);
        this.refreshChunkSize = refreshChunkSize;
        this.concurrentFetches = concurrentFetches;
        this.mojangService = mojangService;
        this.playerService = playerService;
        this.playerRefreshRepository = playerRefreshRepository;
        this.refreshExecutor = Executors.newFixedThreadPool(
                concurrentFetches,
                Thread.ofPlatform().name("player-refresh-worker-", 0).factory()
        );
    }

    @PreDestroy
    public void shutdown() {
        refreshExecutor.shutdownNow();
    }

    @Override
    public String name() {
        return "player-refresh";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.continuous(Duration.ofSeconds(10));
    }

    @Override
    public JobResult run(JobContext context) {
        List<DuePlayer> playerRows = this.playerRefreshRepository.claimDue(Instant.now(), refreshChunkSize);
        if (playerRows.isEmpty()) {
            return JobResult.IDLE;
        }
        log.info("Player refresh claimed {} players", playerRows.size());
        refreshChunk(playerRows, context);
        return JobResult.WORKED;
    }

    private void refreshChunk(List<DuePlayer> playerRows, JobContext context) {
        long chunkStart = System.currentTimeMillis();
        List<Long> failedIds = Collections.synchronizedList(new ArrayList<>());
        Map<String, AtomicInteger> failureReasons = new ConcurrentHashMap<>();
        AtomicInteger persisted = new AtomicInteger();
        Collection<ScheduleUpdate> unchanged = new ConcurrentLinkedQueue<>();
        Set<Long> finishedIds = ConcurrentHashMap.newKeySet();
        Semaphore inflightFetches = new Semaphore(concurrentFetches);
        List<Future<?>> futures = new ArrayList<>(playerRows.size());

        for (DuePlayer playerRow : playerRows) {
            if (!context.isRunning()) {
                return;
            }
            futures.add(refreshExecutor.submit(
                    () -> refreshPlayer(playerRow, failedIds, failureReasons, persisted, unchanged, finishedIds, inflightFetches, context)
            ));
        }

        // Futures from submit() can be interrupted, unlike CompletableFuture ones, so a timed-out chunk stops its workers.
        long deadlineNanos = System.nanoTime() + CHUNK_TIMEOUT.toNanos();
        try {
            for (Future<?> future : futures) {
                future.get(Math.max(0, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
            }
        } catch (TimeoutException | ExecutionException exception) {
            log.error(
                    "Player refresh chunk timed out or failed for {} players after {}ms",
                    playerRows.size(),
                    System.currentTimeMillis() - chunkStart,
                    exception
            );
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            futures.forEach(future -> future.cancel(true));
        }

        try {
            this.playerService.persistUnchangedRefreshes(unchanged);
        } catch (Exception e) {
            log.error("Failed to write {} unchanged player schedules", unchanged.size(), e);
            persisted.addAndGet(-unchanged.size());
            unchanged.forEach(schedule -> failedIds.add(schedule.pid()));
        }
        // A hot player the chunk abandoned (timeout) would be due again at once; cold players have no row, so the bump skips them.
        finishedIds.addAll(failedIds);
        for (DuePlayer player : playerRows) {
            if (!finishedIds.contains(player.pid())) {
                failedIds.add(player.pid());
            }
        }
        if (!failedIds.isEmpty()) {
            this.playerService.bumpRefreshFailures(failedIds);
        }
        int persistedCount = persisted.get();
        if (persistedCount > 0) {
            MetricService.getMetric(PlayerRefreshMetric.class).recordPersist(persistedCount);
        }
        long durationMs = System.currentTimeMillis() - chunkStart;
        if (persistedCount > 0 || !failedIds.isEmpty()) {
            log.info(
                    "Player refresh chunk finished: persisted={}, failed={}, total={}, {}ms{}",
                    persistedCount,
                    failedIds.size(),
                    playerRows.size(),
                    durationMs,
                    formatFailureReasons(failureReasons)
            );
        } else {
            log.warn(
                    "Player refresh chunk finished with zero outcomes for {} players in {}ms",
                    playerRows.size(),
                    durationMs
            );
        }
    }

    private static String formatFailureReasons(Map<String, AtomicInteger> failureReasons) {
        if (failureReasons.isEmpty()) {
            return "";
        }
        StringBuilder summary = new StringBuilder(", reasons={");
        boolean first = true;
        for (Map.Entry<String, AtomicInteger> entry : failureReasons.entrySet()) {
            if (!first) {
                summary.append(", ");
            }
            summary.append(entry.getKey()).append('=').append(entry.getValue().get());
            first = false;
        }
        return summary.append('}').toString();
    }

    private static void recordFailure(Map<String, AtomicInteger> failureReasons, String reason) {
        failureReasons.computeIfAbsent(reason, ignored -> new AtomicInteger()).incrementAndGet();
    }

    private void refreshPlayer(
            DuePlayer playerRow,
            List<Long> failedIds,
            Map<String, AtomicInteger> failureReasons,
            AtomicInteger persisted,
            Collection<ScheduleUpdate> unchanged,
            Set<Long> finishedIds,
            Semaphore inflightFetches,
            JobContext context
    ) {
        if (!context.isRunning()) {
            return;
        }
        try {
            inflightFetches.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            failedIds.add(playerRow.pid());
            return;
        }
        try {
            PlayerService.PlayerUpdate update = fetchProfile(playerRow, failedIds, failureReasons, context);
            if (update == null) {
                return;
            }
            if (this.playerService.persistPlayerRefresh(update, unchanged)) {
                finishedIds.add(playerRow.pid());
                persisted.incrementAndGet();
            }
        } finally {
            inflightFetches.release();
        }
    }

    private PlayerService.PlayerUpdate fetchProfile(
            DuePlayer playerRow,
            List<Long> failedIds,
            Map<String, AtomicInteger> failureReasons,
            JobContext context
    ) {
        if (!context.isRunning()) {
            return null;
        }
        MetricService.getMetric(PlayerRefreshMetric.class).recordMojangLookup();
        try {
            MojangProfileToken token = this.mojangService.getProfile(playerRow.uuid().toString(), this.rateLimiter);
            if (token == null) {
                failedIds.add(playerRow.pid());
                recordFailure(failureReasons, "null_profile");
                return null;
            }
            return new PlayerService.PlayerUpdate(playerRow, token);
        } catch (RateLimitException e) {
            failedIds.add(playerRow.pid());
            recordFailure(failureReasons, "rate_limited");
            return null;
        } catch (ResourceAccessException e) {
            failedIds.add(playerRow.pid());
            recordFailure(failureReasons, "timeout");
            return null;
        } catch (Exception e) {
            log.debug("Mojang profile lookup failed for {}: {}", playerRow.uuid(), e.toString());
            failedIds.add(playerRow.pid());
            recordFailure(failureReasons, e.getClass().getSimpleName());
            return null;
        }
    }
}
