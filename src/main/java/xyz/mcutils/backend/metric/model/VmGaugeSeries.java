package xyz.mcutils.backend.metric.model;

import org.jetbrains.annotations.Nullable;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

/**
 * A single gauge series that knows its metric name and can write a sample of itself. Defining a
 * new stored metric is one enum implementing this (or {@link ExtractedSeries}), nothing more.
 */
public interface VmGaugeSeries {
    /**
     * Metric name this series is stored under.
     */
    String metricName();

    /**
     * Writes one sample of this series with the value in the context's current label set.
     */
    default void write(MetricWriteContext context, double value) {
        context.gauge(metricName(), value);
    }

    /**
     * Writes one sample of this series with the value in the context's current label set.
     */
    default void write(MetricWriteContext context, long value) {
        context.gauge(metricName(), value);
    }

    /**
     * Writes the sample only when the value is present, leaving a gap for a metric that was not
     * reported. Floating point values keep their decimals; every other number is written as an integer.
     */
    default void writeValue(MetricWriteContext context, @Nullable Number value) {
        if (value == null) {
            return;
        }
        if (value instanceof Double || value instanceof Float) {
            write(context, value.doubleValue());
        } else {
            write(context, value.longValue());
        }
    }
}
