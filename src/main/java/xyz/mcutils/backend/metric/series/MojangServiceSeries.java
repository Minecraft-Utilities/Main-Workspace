package xyz.mcutils.backend.metric.series;

import lombok.Getter;
import lombok.experimental.Accessors;
import xyz.mcutils.backend.metric.model.ExtractedSeries;
import xyz.mcutils.backend.metric.model.MetricFamily;
import xyz.mcutils.backend.metric.model.VmMetricDescriptor;
import xyz.mcutils.backend.metric.model.VmMetricFamily;
import xyz.mcutils.backend.metric.status.ProbeResult;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import java.util.function.Function;

/**
 * What one probe of a Mojang service stores, labelled with the probed service. The status
 * series is all a status page needs; ping exists so the latency chart does not have to be
 * derived from it.
 */
@Getter
@Accessors(fluent = true)
public enum MojangServiceSeries implements VmMetricFamily, ExtractedSeries<ProbeResult> {
    STATUS("mc_utils_mojang_status", result -> result.status().code()),
    PING_MS("mc_utils_mojang_ping_ms", ProbeResult::latencyMs);

    public static final String SERVICE_LABEL = MetricFamily.MOJANG_SERVICE.identityLabels()[0];

    private final VmMetricDescriptor descriptor;
    private final Function<ProbeResult, Number> extractor;

    MojangServiceSeries(String metricName, Function<ProbeResult, Number> extractor) {
        this.descriptor = new VmMetricDescriptor(metricName, MetricFamily.MOJANG_SERVICE);
        this.extractor = extractor;
    }

    /**
     * Writes one probe's status and ping gauges under the probed service's label.
     */
    public static void write(MetricWriteContext context, String serviceId, ProbeResult result) {
        ExtractedSeries.writeAll(context.withLabel(SERVICE_LABEL, serviceId), values(), result);
    }
}
