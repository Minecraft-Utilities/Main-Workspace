package xyz.mcutils.backend.job.impl;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.event.RankingRebuilder;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;

import java.time.Duration;

/**
 * Updates the Redis rankings from Postgres, applying the dirty queue and refreshing time-based lists.
 */
@Component
public class RankingsRefreshJob implements Job {
    private final RankingRebuilder rankingRebuilder;
    private final Duration interval;

    public RankingsRefreshJob(
            RankingRebuilder rankingRebuilder,
            @Value("${mc-utils.rankings.refresh-interval:5m}") Duration interval
    ) {
        this.rankingRebuilder = rankingRebuilder;
        this.interval = interval;
    }

    @Override
    public String name() {
        return "rankings-refresh";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(this.interval, Duration.ZERO);
    }

    @Override
    public JobResult run(JobContext context) {
        this.rankingRebuilder.refresh();
        return JobResult.WORKED;
    }
}
