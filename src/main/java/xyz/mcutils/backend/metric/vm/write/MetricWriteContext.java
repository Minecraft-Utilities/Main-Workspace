package xyz.mcutils.backend.metric.vm.write;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Label context for writing gauges: it stamps the environment on every sample, adds per-entity
 * labels with {@link #withLabel(String, String)} so nested writers never repeat them, and hands
 * the merged set to the {@link PrometheusWriteContext}.
 */
public final class MetricWriteContext {
    public static final String ENVIRONMENT_LABEL = "environment";

    private final PrometheusWriteContext writer;
    private final String environment;
    private final Map<String, String> labels;

    public MetricWriteContext(StringBuilder buffer, String environment, long epochSeconds) {
        this(new PrometheusWriteContext(buffer, epochSeconds), environment, Map.of());
    }

    private MetricWriteContext(PrometheusWriteContext writer, String environment, Map<String, String> labels) {
        this.writer = writer;
        this.environment = environment;
        this.labels = labels;
    }

    /**
     * Copy of this context with one more label, so nested writers never mutate a shared context.
     */
    public MetricWriteContext withLabel(String key, String value) {
        Map<String, String> next = new LinkedHashMap<>(this.labels);
        next.put(key, value);
        return new MetricWriteContext(this.writer, this.environment, next);
    }

    /**
     * Writes one gauge sample with the environment and the current labels.
     */
    public void gauge(String metricName, double value) {
        this.writer.gauge(metricName, value, mergedLabels());
    }

    /**
     * Writes one integer gauge sample with the environment and the current labels.
     */
    public void gauge(String metricName, long value) {
        this.writer.gauge(metricName, value, mergedLabels());
    }

    private Map<String, String> mergedLabels() {
        Map<String, String> merged = new LinkedHashMap<>();
        merged.put(ENVIRONMENT_LABEL, this.environment);
        merged.putAll(this.labels);
        return merged;
    }
}
