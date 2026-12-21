package xyz.mcutils.backend.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.AdaptiveRateLimiter;
import xyz.mcutils.backend.common.UUIDUtils;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.metric.impl.player.NameSweepChecksMetric;
import xyz.mcutils.backend.model.token.mojang.MojangUsernameToUuidToken;
import xyz.mcutils.backend.repository.postgres.NameSweepRepository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Future;

/**
 * Resolves usernames through Mojang's bulk name lookup and queues the accounts no tracked player
 * holds yet for submission.
 */
@Service
@Slf4j
public class NameResolveService {
    private static final int CHUNK_SIZE = 10;
    private static final Duration FAILURE_BACKOFF = Duration.ofSeconds(5);

    private final NameSweepRepository nameSweepRepository;
    private final MojangService mojangService;
    private final PlayerSubmitService playerSubmitService;

    public NameResolveService(
            NameSweepRepository nameSweepRepository,
            MojangService mojangService,
            PlayerSubmitService playerSubmitService
    ) {
        this.nameSweepRepository = nameSweepRepository;
        this.mojangService = mojangService;
        this.playerSubmitService = playerSubmitService;
    }

    /**
     * Outcome of one {@link #resolve} call: how many names needed a Mojang lookup because they
     * were not tracked yet, and how many of those turned out to be claimed.
     */
    public record Resolution(int requests, int hits) {}

    /**
     * Returns only once every chunk of {@code names} has been looked up, so a caller advancing a
     * cursor never moves past a name that was not checked.
     */
    public Resolution resolve(List<String> names, NameSweepChecksMetric.Source source, int length, AdaptiveRateLimiter rateLimiter, JobContext context) {
        List<String> untracked = this.nameSweepRepository.selectUntracked(names);

        List<List<String>> pending = new ArrayList<>();
        for (int offset = 0; offset < untracked.size(); offset += CHUNK_SIZE) {
            pending.add(List.copyOf(untracked.subList(offset, Math.min(offset + CHUNK_SIZE, untracked.size()))));
        }

        List<MojangUsernameToUuidToken> resolvedTokens = new ArrayList<>();
        long unclaimed = 0;
        while (!pending.isEmpty() && context.isRunning()) {
            List<Future<ChunkResult>> futures = new ArrayList<>();
            for (List<String> chunk : pending) {
                futures.add(Main.EXECUTOR.submit(() -> resolveChunk(chunk, rateLimiter)));
            }
            List<List<String>> failed = new ArrayList<>();
            for (int i = 0; i < futures.size(); i++) {
                ChunkResult result = awaitChunk(futures.get(i));
                if (result == null) {
                    failed.add(pending.get(i));
                } else {
                    resolvedTokens.addAll(result.tokens());
                    unclaimed += result.unclaimed();
                }
            }
            pending = failed;
            if (!pending.isEmpty()) {
                record(source, length, NameSweepChecksMetric.Outcome.FAILED,
                        pending.stream().mapToLong(List::size).sum());
                context.sleep(FAILURE_BACKOFF);
            }
        }

        Map<String, UUID> resolved = new LinkedHashMap<>();
        for (MojangUsernameToUuidToken token : resolvedTokens) {
            resolved.put(token.username().toLowerCase(Locale.ROOT), UUIDUtils.parseUuid(token.uuid()));
        }
        List<UUID> ids = List.copyOf(resolved.values());
        PlayerSubmitService.Submission submission = ids.isEmpty() ? PlayerSubmitService.Submission.EMPTY
                : this.playerSubmitService.submitPlayers(ids.stream().map(UUID::toString).toList(), null);
        record(source, length, NameSweepChecksMetric.Outcome.UNCLAIMED, unclaimed);
        record(source, length, NameSweepChecksMetric.Outcome.ALREADY_TRACKED, submission.alreadyTracked());
        record(source, length, NameSweepChecksMetric.Outcome.NEW_PLAYER, submission.enqueued());
        record(source, length, NameSweepChecksMetric.Outcome.ALREADY_QUEUED, submission.alreadyQueued());
        return new Resolution(untracked.size(), resolved.size());
    }

    /**
     * Returns the chunk's lookup result, or null when the chunk has to be retried.
     */
    private ChunkResult awaitChunk(Future<ChunkResult> future) {
        try {
            return future.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception exception) {
            log.warn("Name sweep chunk failed: {}", exception.getCause() == null ? exception.toString() : exception.getCause().toString());
            return null;
        }
    }

    private ChunkResult resolveChunk(List<String> chunk, AdaptiveRateLimiter rateLimiter) {
        List<MojangUsernameToUuidToken> tokens = this.mojangService.getUuidsFromUsernames(chunk, rateLimiter);
        Map<String, UUID> resolved = new LinkedHashMap<>();
        for (MojangUsernameToUuidToken token : tokens) {
            resolved.put(token.username().toLowerCase(Locale.ROOT), UUIDUtils.parseUuid(token.uuid()));
        }
        long unclaimed = chunk.stream().filter(name -> !resolved.containsKey(name)).count();
        return new ChunkResult(tokens, unclaimed);
    }

    private record ChunkResult(List<MojangUsernameToUuidToken> tokens, long unclaimed) {}

    private void record(NameSweepChecksMetric.Source source, int length, NameSweepChecksMetric.Outcome outcome, long count) {
        MetricService.getMetric(NameSweepChecksMetric.class).inc(source, length, outcome, count);
    }
}
