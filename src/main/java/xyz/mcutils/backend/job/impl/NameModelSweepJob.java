package xyz.mcutils.backend.job.impl;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.AdaptiveRateLimiter;
import xyz.mcutils.backend.common.NameModel;
import xyz.mcutils.backend.common.NameRanking;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobProvider;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.impl.player.NameSweepChecksMetric;
import xyz.mcutils.backend.repository.postgres.NameModelRepository;
import xyz.mcutils.backend.service.NameResolveService;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * Sweeps the usernames of the configured lengths from most to least likely according to a
 * character model of the tracked names, for lengths too long to enumerate.
 *
 * <p>Real names are heavily clustered, so a candidate budget covers most of the names that exist
 * at a small fraction of the cost of a full enumeration. When a length's budget is spent its
 * ranking restarts to pick up names claimed since.
 *
 * <p>One model, trained on the names of every length, is loaded once and shared by every length.
 * All lengths run in a single job and draw from one rate limiter, so they stay within a single
 * request budget however many lengths are configured.
 */
@Component
@Slf4j
public class NameModelSweepJob implements JobProvider {
    private static final int BATCH_SIZE = 1000;
    private static final int BATCHES_PER_STATS_LOG = 100;
    private static final Duration FAILURE_BACKOFF = Duration.ofMinutes(1);

    private final NameModelRepository nameModelRepository;
    private final NameResolveService nameResolveService;
    private final List<Integer> lengths;
    private final long candidatesPerLength;
    private final AdaptiveRateLimiter rateLimiter;
    private NameModelRepository.StoredModel storedModel;

    public NameModelSweepJob(
            NameModelRepository nameModelRepository,
            NameResolveService nameResolveService,
            @Value("${mc-utils.name-sweep.model.lengths:}") List<Integer> lengths,
            @Value("${mc-utils.name-sweep.model.candidates-per-length:1000000000}") long candidatesPerLength,
            @Value("${mc-utils.name-sweep.model.requests-per-second:150}") double requestsPerSecond
    ) {
        this.nameModelRepository = nameModelRepository;
        this.nameResolveService = nameResolveService;
        this.lengths = lengths;
        this.candidatesPerLength = candidatesPerLength;
        this.rateLimiter = new AdaptiveRateLimiter("name-model-sweep", requestsPerSecond);
    }

    @Override
    public List<Job> jobs() {
        if (this.lengths.isEmpty()) {
            return List.of();
        }
        return List.of(new ModelSweep());
    }

    /**
     * Loads the shared model, or trains and stores it on first use. Synchronized so the lengths
     * that start together train it once rather than once each.
     */
    private synchronized NameModelRepository.StoredModel sharedModel() {
        if (this.storedModel == null) {
            this.storedModel = nameModelRepository.findModel().orElseGet(this::train);
        }
        return this.storedModel;
    }

    private NameModelRepository.StoredModel train() {
        log.info("Training name model");
        NameModel.Trainer trainer = new NameModel.Trainer();
        long trainedOn = nameModelRepository.train(trainer);
        NameModel trained = trainer.build();
        nameModelRepository.saveModel(trained, trainedOn);
        return new NameModelRepository.StoredModel(trained, trainedOn);
    }

    /**
     * Sweeps every configured length concurrently, each in its own free-running loop. Lengths are
     * never synchronised with one another, so the shared rate limiter stays fed while any length
     * is between batches.
     */
    private class ModelSweep implements Job {
        private final List<LengthSweep> sweeps = lengths.stream().map(LengthSweep::new).toList();

        @Override
        public String name() {
            return "name-model-sweep";
        }

        @Override
        public JobTrigger trigger() {
            return JobTrigger.continuous(Duration.ZERO);
        }

        @Override
        public Duration errorBackoff() {
            return FAILURE_BACKOFF;
        }

        @Override
        public JobResult run(JobContext context) {
            List<Future<?>> loops = this.sweeps.stream()
                    .map((sweep) -> Main.EXECUTOR.submit(() -> sweep.runUntilStopped(context)))
                    .collect(Collectors.toList());
            for (Future<?> loop : loops) {
                try {
                    loop.get();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    loops.forEach((pending) -> pending.cancel(true));
                    return JobResult.IDLE;
                } catch (ExecutionException exception) {
                    log.error("Name model sweep loop ended unexpectedly", exception.getCause());
                }
            }
            return JobResult.IDLE;
        }
    }

    /**
     * Sweeps one name length, one batch per call, resuming from the persisted cursor.
     */
    private class LengthSweep {
        private final int length;
        private NameRanking ranking;
        private NameRanking.Cursor cursor;
        private long consumed;
        private int passes;
        private int batchesSinceLog;
        private long requestsSinceLog;
        private long hitsSinceLog;
        private long walkedSinceLog;

        LengthSweep(int length) {
            this.length = length;
        }

        /**
         * Runs batches back to back until the job stops, so a slow or failing length never holds up
         * the others. A failed batch is retried after a backoff from the persisted cursor.
         */
        void runUntilStopped(JobContext context) {
            while (context.isRunning()) {
                try {
                    runBatch(context);
                } catch (RuntimeException exception) {
                    log.error("Name model sweep for length {} failed, retrying in {}", this.length, FAILURE_BACKOFF, exception);
                    context.sleep(FAILURE_BACKOFF);
                }
            }
        }

        private void runBatch(JobContext context) {
            if (this.ranking == null) {
                load();
            }

            int limit = (int) Math.min(BATCH_SIZE, candidatesPerLength - this.consumed);
            NameRanking.Page page = this.ranking.next(this.cursor, limit);
            NameResolveService.Resolution resolution = nameResolveService.resolve(page.names(), NameSweepChecksMetric.Source.MODEL, this.length, rateLimiter, context);
            if (!context.isRunning()) {
                return;
            }
            logStats(page, resolution);

            this.cursor = page.next();
            this.consumed += page.names().size();
            if (page.exhausted() || this.consumed >= candidatesPerLength) {
                this.cursor = this.ranking.start();
                this.consumed = 0;
                this.passes++;
                log.info("Name model sweep for length {} finished pass {}", this.length, this.passes);
            }
            nameModelRepository.saveProgress(this.length, new NameModelRepository.Progress(this.cursor, this.consumed, this.passes));
        }

        /**
         * Logs the hit rate and cost band the sweep has reached, so a falling yield shows how far
         * down the ranking the length has gone.
         */
        private void logStats(NameRanking.Page page, NameResolveService.Resolution resolution) {
            this.batchesSinceLog++;
            this.requestsSinceLog += resolution.requests();
            this.hitsSinceLog += resolution.hits();
            this.walkedSinceLog += page.names().size();
            if (this.batchesSinceLog < BATCHES_PER_STATS_LOG) {
                return;
            }
            log.info("Name model sweep length {}: {} hits / {} requests ({}/1k) over {} candidates, cost band {}, {}/{} consumed",
                    this.length, this.hitsSinceLog, this.requestsSinceLog,
                    String.format("%.1f", this.requestsSinceLog == 0 ? 0.0 : 1000.0 * this.hitsSinceLog / this.requestsSinceLog),
                    this.walkedSinceLog, page.next().cost(), this.consumed + page.names().size(), candidatesPerLength);
            this.batchesSinceLog = 0;
            this.requestsSinceLog = 0;
            this.hitsSinceLog = 0;
            this.walkedSinceLog = 0;
        }

        private void load() {
            NameModelRepository.StoredModel stored = sharedModel();
            this.ranking = stored.model().ranking(this.length);
            NameModelRepository.Progress progress = nameModelRepository.findProgress(this.length)
                    .orElse(new NameModelRepository.Progress(this.ranking.start(), 0, 0));
            this.cursor = progress.cursor();
            this.consumed = progress.consumed();
            this.passes = progress.passes();
            log.info("Name model sweep for length {} starting at {}/{} candidates (pass {}, model trained on {} names)",
                    this.length, this.consumed, candidatesPerLength, this.passes + 1, stored.trainedOn());
        }
    }
}
