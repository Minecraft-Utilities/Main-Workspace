package xyz.mcutils.backend.job.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.service.RefreshCheckLog;

import java.time.Duration;

/**
 * Writes the queued refresh check outcomes to ClickHouse.
 */
@Component
public class RefreshCheckFlushJob implements Job {
    private final RefreshCheckLog refreshCheckLog;
    private final Duration interval;

    public RefreshCheckFlushJob(
            RefreshCheckLog refreshCheckLog,
            @Value("${mc-utils.player-refresh.check-log.flush-interval:30s}") Duration interval
    ) {
        this.refreshCheckLog = refreshCheckLog;
        this.interval = interval;
    }

    @Override
    public String name() {
        return "refresh-check-flush";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(this.interval, this.interval);
    }

    @Override
    public JobResult run(JobContext context) {
        return this.refreshCheckLog.flush() > 0 ? JobResult.WORKED : JobResult.IDLE;
    }
}
