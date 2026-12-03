package xyz.mcutils.backend.job.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.repository.postgres.PlayerViewRepository;

import java.time.Instant;

/**
 * Every minute, drops views that left the 30-day window and takes them off the players' monthly counts.
 */
@Component
public class MonthlyViewsExpiryJob implements Job {
    private static final Logger LOGGER = LoggerFactory.getLogger(MonthlyViewsExpiryJob.class);
    private static final int BATCH_SIZE = 10_000;

    private final PlayerViewRepository playerViewRepository;

    public MonthlyViewsExpiryJob(PlayerViewRepository playerViewRepository) {
        this.playerViewRepository = playerViewRepository;
    }

    @Override
    public String name() {
        return "monthly-views-expiry";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.cron("0 * * * * *");
    }

    @Override
    public JobResult run(JobContext context) {
        long total = 0;
        int expired;
        do {
            expired = this.playerViewRepository.expire(Instant.now(), BATCH_SIZE);
            total += expired;
        } while (expired == BATCH_SIZE && context.isRunning());
        if (total > 0) {
            LOGGER.info("Expired {} monthly views", total);
            return JobResult.WORKED;
        }
        return JobResult.IDLE;
    }
}
