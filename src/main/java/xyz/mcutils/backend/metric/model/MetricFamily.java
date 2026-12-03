package xyz.mcutils.backend.metric.model;

import lombok.Getter;
import lombok.experimental.Accessors;

/**
 * A family of gauges that share one metric name prefix, plus the labels that identify one series
 * inside it. Declaring a family here is what lets the descriptor reject a series that does not
 * follow the naming convention.
 */
@Getter
@Accessors(fluent = true)
public enum MetricFamily {
    MOJANG_SERVICE("mc_utils_mojang_", new String[]{"service"});

    private final String metricPrefix;
    private final String[] identityLabels;

    MetricFamily(String metricPrefix, String[] identityLabels) {
        this.metricPrefix = metricPrefix;
        this.identityLabels = identityLabels;
    }
}
