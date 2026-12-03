package xyz.mcutils.backend.metric.collector;

import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

/**
 * A source of metric writes that one job pushes to VictoriaMetrics through {@link MetricsPusher}.
 */
public interface MetricsCollector {
    /**
     * Writes this collector's metrics for the current moment.
     */
    void write(MetricWriteContext context);
}
