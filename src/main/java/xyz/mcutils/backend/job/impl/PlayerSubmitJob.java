package xyz.mcutils.backend.job.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.AdaptiveRateLimiter;
import xyz.mcutils.backend.common.FutureUtils;
import xyz.mcutils.backend.common.redis.RedisQueue;
import xyz.mcutils.backend.common.redis.RedisQueueFactory;
import xyz.mcutils.backend.exception.impl.NotFoundException;
import xyz.mcutils.backend.exception.impl.RateLimitException;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.impl.player.PlayerSubmitProcessingMetric;
import xyz.mcutils.backend.model.token.mojang.MojangProfileToken;
import xyz.mcutils.backend.service.MetricService;
import xyz.mcutils.backend.service.MojangService;
import xyz.mcutils.backend.service.PlayerService;
import xyz.mcutils.backend.service.PlayerSubmitService;
import xyz.mcutils.backend.service.PlayerSubmitService.QueueEntry;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Future;

/**
 * Drains the player submit queue, fetching each player's profile from Mojang and storing it.
 */
@Component
@Slf4j
public class PlayerSubmitJob implements Job {

    private static final int BATCH_SIZE = 1000;
    /** Must stay at or below mojang-profile http-client max-connections-per-route. */
    private static final int CONCURRENT_FETCHES = 40;
    private static final Duration EMPTY_QUEUE_BLOCK = Duration.ofSeconds(2);

    private final RedisQueue submitQueue;
    private final PlayerService playerService;
    private final MojangService mojangService;
    private final AdaptiveRateLimiter rateLimiter;

    public PlayerSubmitJob(RedisQueueFactory queueFactory, @Lazy PlayerService playerService, @Lazy MojangService mojangService,
                           @Value("${mc-utils.player-submit.requests-per-second:240}") double requestsPerSecond) {
        this.rateLimiter = new AdaptiveRateLimiter("player-submit", requestsPerSecond);
        this.submitQueue = queueFactory.getQueue(PlayerSubmitService.QUEUE_NAME);
        this.playerService = playerService;
        this.mojangService = mojangService;
    }

    @Override
    public String name() {
        return "player-submit";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.continuous(Duration.ZERO);
    }

    @Override
    public JobResult run(JobContext context) {
        Optional<List<RedisQueue.Delivery>> batch = submitQueue.blockingTakeBatch(BATCH_SIZE, EMPTY_QUEUE_BLOCK);
        if (batch.isEmpty()) {
            return JobResult.IDLE;
        }
        processBatch(batch.get(), context);
        return JobResult.WORKED;
    }

    private void processBatch(List<RedisQueue.Delivery> batch, JobContext context) {
        List<Submission> submissions = parseSubmissions(batch);
        if (submissions.isEmpty()) {
            return;
        }
        List<Submission> toProcess = filterExisting(submissions);
        Map<UUID, Long> submitterCounts = fetchAndStore(toProcess, context);
        playerService.incrementSubmittedUuids(submitterCounts);
    }

    /**
     * Unparseable deliveries are acked: retrying cannot make them valid.
     */
    private List<Submission> parseSubmissions(List<RedisQueue.Delivery> batch) {
        List<Submission> submissions = new ArrayList<>();
        List<RedisQueue.Delivery> unparseable = new ArrayList<>();
        for (RedisQueue.Delivery delivery : batch) {
            Optional<QueueEntry> entry = QueueEntry.fromRedisValue(delivery.payload());
            if (entry.isPresent()) {
                submissions.add(new Submission(delivery, entry.get()));
            } else {
                unparseable.add(delivery);
            }
        }
        submitQueue.ack(unparseable);
        return submissions;
    }

    private List<Submission> filterExisting(List<Submission> submissions) {
        Set<UUID> existingIds = playerService.getExistingPlayerIds(submissions.stream().map(submission -> submission.entry().playerId()).toList());
        if (!existingIds.isEmpty()) {
            submitQueue.ack(submissions.stream()
                    .filter(submission -> existingIds.contains(submission.entry().playerId()))
                    .map(Submission::delivery)
                    .toList());
        }
        return submissions.stream().filter(submission -> !existingIds.contains(submission.entry().playerId())).toList();
    }

    /**
     * Fetches and stores the entries, then acks the settled ones. Rate-limited or timed-out fetches and anything
     * not reached on shutdown stay unacked, so the queue redelivers them after the visibility timeout.
     */
    private Map<UUID, Long> fetchAndStore(List<Submission> toProcess, JobContext context) {
        Queue<FetchResult> fetchResults = new ConcurrentLinkedQueue<>();
        Map<UUID, Long> submitterCounts = new HashMap<>();
        List<MojangProfileToken> tokensToSave = new ArrayList<>();
        List<FetchResult> successResults = new ArrayList<>();
        List<RedisQueue.Delivery> settled = new ArrayList<>();

        for (int offset = 0; offset < toProcess.size(); offset += CONCURRENT_FETCHES) {
            if (!context.isRunning()) {
                break;
            }
            int end = Math.min(offset + CONCURRENT_FETCHES, toProcess.size());
            List<Submission> slice = toProcess.subList(offset, end);
            List<Future<Void>> futures = new ArrayList<>();
            for (Submission submission : slice) {
                futures.add(Main.EXECUTOR.submit(() -> {
                    fetchResults.add(fetchProfile(submission));
                    return null;
                }));
            }
            FutureUtils.awaitAll(futures, "submit");
        }

        for (FetchResult result : fetchResults) {
            if (result.outcome() == PlayerSubmitProcessingMetric.Outcome.RATE_LIMITED
                    || result.outcome() == PlayerSubmitProcessingMetric.Outcome.TIMED_OUT) {
                continue;
            }
            settled.add(result.submission().delivery());
            if (result.token() != null) {
                tokensToSave.add(result.token());
                successResults.add(result);
            }
        }

        if (!tokensToSave.isEmpty()) {
            playerService.createPlayers(tokensToSave);
            for (FetchResult result : successResults) {
                UUID submittedBy = result.submission().entry().submittedBy();
                if (submittedBy != null) {
                    submitterCounts.merge(submittedBy, 1L, Long::sum);
                }
            }
        }

        submitQueue.ack(settled);
        return submitterCounts;
    }

    private FetchResult fetchProfile(Submission submission) {
        QueueEntry entry = submission.entry();
        long processStart = System.currentTimeMillis();
        try {
            MojangProfileToken token = mojangService.getProfile(entry.playerId().toString(), this.rateLimiter);
            if (token == null) {
                log.warn("Player with uuid '{}' was not found", entry.playerId());
                recordOutcome(PlayerSubmitProcessingMetric.Outcome.NOT_FOUND, processStart);
                return new FetchResult(submission, null, PlayerSubmitProcessingMetric.Outcome.NOT_FOUND, processStart);
            }
            recordOutcome(PlayerSubmitProcessingMetric.Outcome.CREATED, processStart);
            return new FetchResult(submission, token, PlayerSubmitProcessingMetric.Outcome.CREATED, processStart);
        } catch (NotFoundException e) {
            log.debug("Player {} not found on Mojang, removing from queue", entry.playerId(), e);
            recordOutcome(PlayerSubmitProcessingMetric.Outcome.NOT_FOUND, processStart);
            return new FetchResult(submission, null, PlayerSubmitProcessingMetric.Outcome.NOT_FOUND, processStart);
        } catch (RateLimitException e) {
            // The HTTP layer throws the plain RateLimitException, not the never-thrown MojangAPIRateLimitException subclass.
            recordOutcome(PlayerSubmitProcessingMetric.Outcome.RATE_LIMITED, processStart);
            return new FetchResult(submission, null, PlayerSubmitProcessingMetric.Outcome.RATE_LIMITED, processStart);
        } catch (ResourceAccessException e) {
            log.debug("Timed out fetching profile for {}, leaving it for redelivery", entry.playerId());
            recordOutcome(PlayerSubmitProcessingMetric.Outcome.TIMED_OUT, processStart);
            return new FetchResult(submission, null, PlayerSubmitProcessingMetric.Outcome.TIMED_OUT, processStart);
        }
    }

    private void recordOutcome(PlayerSubmitProcessingMetric.Outcome outcome, long startMs) {
        MetricService.getMetric(PlayerSubmitProcessingMetric.class).record(outcome, System.currentTimeMillis() - startMs);
    }

    private record Submission(RedisQueue.Delivery delivery, QueueEntry entry) {}

    private record FetchResult(Submission submission, MojangProfileToken token, PlayerSubmitProcessingMetric.Outcome outcome, long processStart) {}
}
