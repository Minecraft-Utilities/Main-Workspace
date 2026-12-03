package xyz.mcutils.backend.job.impl;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.event.EventReconciler;
import xyz.mcutils.backend.event.EventReconciler.Report;
import xyz.mcutils.backend.job.Job;
import xyz.mcutils.backend.job.JobContext;
import xyz.mcutils.backend.job.JobResult;
import xyz.mcutils.backend.job.JobTrigger;
import xyz.mcutils.backend.metric.impl.event.EventReconcileMismatchesMetric;
import xyz.mcutils.backend.service.MetricService;

import java.util.Optional;

/**
 * Compares the ClickHouse owner counts with Postgres every night and reports the drift as a log line
 * and the {@code event_reconcile_mismatches} metric. It never repairs anything.
 */
@Component
public class EventReconcileJob implements Job {
    private static final Logger LOGGER = LoggerFactory.getLogger(EventReconcileJob.class);

    private final EventReconciler reconciler;

    public EventReconcileJob(EventReconciler reconciler) {
        this.reconciler = reconciler;
    }

    @Override
    public String name() {
        return "event-reconcile";
    }

    @Override
    public JobTrigger trigger() {
        return JobTrigger.cron("0 30 4 * * *");
    }

    @Override
    public JobResult run(JobContext context) throws Exception {
        Optional<Report> report = this.reconciler.reconcile();
        if (report.isEmpty()) {
            LOGGER.info("Event reconciliation skipped, the relay lock is held");
            return JobResult.IDLE;
        }
        MetricService.getMetric(EventReconcileMismatchesMetric.class).record(report.get());
        if (report.get().total() == 0) {
            LOGGER.info("Event reconciliation found no mismatches");
        } else {
            LOGGER.warn("Event reconciliation found {} mismatches {}, showing up to {}: {}",
                    report.get().total(), report.get().counts(), report.get().examples().size(), report.get().examples());
        }
        return JobResult.WORKED;
    }
}
