package xyz.mcutils.backend.metric.model;

/**
 * A gauge series that belongs to one {@link MetricFamily}. Every implementing enum holds a single
 * {@link VmMetricDescriptor}; the defaults below expose it as the series and family metadata.
 */
public interface VmMetricFamily extends VmGaugeSeries {
    /**
     * Descriptor holding this series' name and family.
     */
    VmMetricDescriptor descriptor();

    @Override
    default String metricName() {
        return descriptor().metricName();
    }

    /**
     * Family this series belongs to, taken from its descriptor.
     */
    default MetricFamily metricFamily() {
        return descriptor().metricFamily();
    }
}
