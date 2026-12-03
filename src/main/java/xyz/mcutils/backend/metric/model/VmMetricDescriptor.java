package xyz.mcutils.backend.metric.model;

/**
 * The name and family a constant of a {@link VmMetricFamily} enum declares, so every enum stores
 * them once instead of repeating the fields and the family accessors. The prefix is validated
 * here so a constant that does not follow its family's naming convention fails when the enum
 * loads, rather than being stored under a name the readers never look for.
 */
public record VmMetricDescriptor(String metricName, MetricFamily metricFamily) {
    public VmMetricDescriptor {
        if (!metricName.startsWith(metricFamily.metricPrefix())) {
            throw new IllegalStateException(
                    "Metric %s does not start with its family prefix %s".formatted(metricName, metricFamily.metricPrefix()));
        }
    }
}
