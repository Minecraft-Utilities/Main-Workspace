package xyz.mcutils.backend.metric.impl.event;

import io.prometheus.metrics.core.metrics.Gauge;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import xyz.mcutils.backend.event.EventReconciler.Check;
import xyz.mcutils.backend.event.EventReconciler.Report;
import xyz.mcutils.backend.metric.Metric;
import xyz.mcutils.backend.service.MetricService;

import java.util.Locale;

/**
 * The number of cosmetic ids on which ClickHouse disagreed with Postgres in the last nightly
 * reconciliation, by check. Anything above zero means the derived tables have drifted.
 */
public class EventReconcileMismatchesMetric extends Metric<Gauge> {

    public EventReconcileMismatchesMetric() {
        this(MetricService.REGISTRY);
    }

    public EventReconcileMismatchesMetric(PrometheusRegistry registry) {
        super(Gauge.builder()
                .name("event_reconcile_mismatches")
                .help("Cosmetic ids ClickHouse disagreed on in the last event store reconciliation, by check")
                .labelNames("check")
                .register(registry));
    }

    public void record(Report report) {
        for (Check check : Check.values()) {
            getValue().labelValues(check.name().toLowerCase(Locale.ROOT)).set(report.counts().getOrDefault(check, 0L));
        }
    }
}
