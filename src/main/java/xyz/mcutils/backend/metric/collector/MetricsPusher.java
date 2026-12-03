package xyz.mcutils.backend.metric.collector;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.metric.vm.VictoriaMetricsWriteClient;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import java.time.Instant;

/**
 * Pushes one {@link MetricsCollector} to VictoriaMetrics in a single batch. Every series is tagged
 * with the environment, so one VictoriaMetrics instance can serve several deployments.
 */
@Component
@Slf4j
public class MetricsPusher {
    private final VictoriaMetricsWriteClient victoriaMetricsWriteClient;
    private final String environment;

    public MetricsPusher(
            VictoriaMetricsWriteClient victoriaMetricsWriteClient,
            @Value("${mc-utils.environment:development}") String environment
    ) {
        this.victoriaMetricsWriteClient = victoriaMetricsWriteClient;
        this.environment = environment;
    }

    /**
     * Builds a payload from the given collector and flushes it. A collector that wrote nothing is
     * skipped, and a failed write is logged rather than thrown, because the next push carries
     * fresh values anyway.
     */
    public void push(MetricsCollector collector) {
        StringBuilder buffer = new StringBuilder();
        MetricWriteContext context = new MetricWriteContext(buffer, this.environment, Instant.now().getEpochSecond());
        collector.write(context);
        if (buffer.isEmpty()) {
            return;
        }
        try {
            this.victoriaMetricsWriteClient.flush(buffer.toString());
        } catch (Exception exception) {
            log.warn("Failed to push metrics to VictoriaMetrics: {}", exception.getMessage());
        }
    }
}
