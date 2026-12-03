package xyz.mcutils.backend.job.impl;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.event.EventOutboxRepository;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.impl.event.EventStoreMetrics;
import xyz.mcutils.backend.repository.clickhouse.RankingRefreshRepository;

import java.time.Duration;

/**
 * Samples the outbox and the ranking refreshes into {@link EventStoreMetrics}. The outbox is read
 * even when ClickHouse is down, which is exactly when its depth matters.
 */
@Component
public class EventStoreMetricsJob implements Job {
    private static final Duration INTERVAL = Duration.ofSeconds(15);

    private final EventOutboxRepository outbox;
    private final RankingRefreshRepository rankings;
    private final EventStoreMetrics metrics;

    public EventStoreMetricsJob(EventOutboxRepository outbox, RankingRefreshRepository rankings, EventStoreMetrics metrics) {
        this.outbox = outbox;
        this.rankings = rankings;
        this.metrics = metrics;
    }

    @Override
    public String name() {
        return "event-store-metrics";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.periodic(INTERVAL, INTERVAL);
    }

    @Override
    public JobResult run(JobContext context) {
        this.metrics.recordOutbox(this.outbox.stats());
        this.metrics.recordRankings(this.rankings.refreshes());
        return JobResult.WORKED;
    }
}
