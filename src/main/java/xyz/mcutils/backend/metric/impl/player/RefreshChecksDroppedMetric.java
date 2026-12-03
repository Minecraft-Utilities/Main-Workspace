package xyz.mcutils.backend.metric.impl.player;

import io.prometheus.metrics.core.metrics.Counter;
import xyz.mcutils.backend.metric.Metric;
import xyz.mcutils.backend.service.MetricService;

/**
 * Refresh check outcomes that never reached ClickHouse, labeled by why: the in-memory queue was full
 * or the insert of a batch failed.
 */
public class RefreshChecksDroppedMetric extends Metric<RefreshChecksDroppedMetric.Holder> {

    public static final String QUEUE_FULL = "queue_full";
    public static final String INSERT_FAILED = "insert_failed";

    public RefreshChecksDroppedMetric() {
        super(new Holder(Counter.builder()
                .name("refresh_checks_dropped")
                .help("Refresh checks dropped before reaching ClickHouse, by reason (queue_full, insert_failed)")
                .labelNames("reason")
                .register(MetricService.REGISTRY)));
    }

    public void record(String reason, long count) {
        getValue().counter.labelValues(reason).inc(count);
    }

    public record Holder(Counter counter) {}
}
