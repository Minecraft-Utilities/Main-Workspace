package xyz.mcutils.backend.job.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.repository.postgres.StatsRepository;

import java.time.Duration;
import java.time.Instant;

/**
 * Every minute, drops per-minute statistics older than the retention. Only the last hour is read for rates,
 * so the rest of the retention is slack for a late check.
 */
@Component
public class StatsMinutelyTrimJob implements Job {
    private static final Logger LOGGER = LoggerFactory.getLogger(StatsMinutelyTrimJob.class);
    private static final Duration RETENTION = Duration.ofHours(2);

    private final StatsRepository statsRepository;

    public StatsMinutelyTrimJob(StatsRepository statsRepository) {
        this.statsRepository = statsRepository;
    }

    @Override
    public String name() {
        return "stats-minutely-trim";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.cron("0 * * * * *");
    }

    @Override
    public JobResult run(JobContext context) {
        int trimmed = this.statsRepository.trimMinutesBefore(Instant.now().minus(RETENTION));
        if (trimmed > 0) {
            LOGGER.info("Trimmed {} per-minute statistics rows", trimmed);
            return JobResult.WORKED;
        }
        return JobResult.IDLE;
    }
}
