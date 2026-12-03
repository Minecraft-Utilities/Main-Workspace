package xyz.mcutils.backend.metric.impl.vm;

import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.Histogram;
import xyz.mcutils.backend.metric.Metric;
import xyz.mcutils.backend.service.MetricService;

/**
 * Tracks the calls made to VictoriaMetrics by operation and outcome, plus their latency.
 */
public class VictoriaMetricsCallsMetric extends Metric<VictoriaMetricsCallsMetric.Holder> {
    public static final String QUERY = "query";
    public static final String WRITE = "write";

    public VictoriaMetricsCallsMetric() {
        super(new Holder(
                Counter.builder()
                        .name("victoria_metrics_calls_total")
                        .help("Total VictoriaMetrics calls by operation and status")
                        .labelNames("operation", "status")
                        .register(MetricService.REGISTRY),
                Histogram.builder()
                        .name("victoria_metrics_call_duration_milliseconds")
                        .help("VictoriaMetrics call duration in milliseconds")
                        .labelNames("operation")
                        .classicUpperBounds(5, 10, 25, 50, 100, 250, 500, 1000, 2500, 5000)
                        .register(MetricService.REGISTRY)
        ));
    }

    public void record(String operation, boolean success, long durationMs) {
        getValue().counter.labelValues(operation, success ? "success" : "failure").inc();
        getValue().histogram.labelValues(operation).observe(durationMs);
    }

    public record Holder(Counter counter, Histogram histogram) {}
}
