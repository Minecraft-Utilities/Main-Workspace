package xyz.mcutils.backend.metric.vm.write;

import lombok.RequiredArgsConstructor;
import xyz.mcutils.backend.metric.vm.query.Promql;

import java.util.Map;

/**
 * Appends gauge samples in Prometheus exposition format, all stamped with one shared timestamp so a
 * batch is stored as a single consistent snapshot.
 */
@RequiredArgsConstructor
public final class PrometheusWriteContext {
    private final StringBuilder buffer;
    private final long epochSeconds;

    public void gauge(String metricName, double value, Map<String, String> labels) {
        appendMetric(metricName, labels);
        this.buffer.append(' ').append(value);
        appendTimestamp();
    }

    public void gauge(String metricName, long value, Map<String, String> labels) {
        appendMetric(metricName, labels);
        this.buffer.append(' ').append(value);
        appendTimestamp();
    }

    private void appendMetric(String metricName, Map<String, String> labels) {
        this.buffer.append(metricName);
        if (labels.isEmpty()) {
            return;
        }
        this.buffer.append('{');
        boolean first = true;
        for (Map.Entry<String, String> label : labels.entrySet()) {
            if (!first) {
                this.buffer.append(',');
            }
            first = false;
            this.buffer.append(label.getKey()).append("=\"");
            Promql.appendEscapedLabelValue(this.buffer, label.getValue());
            this.buffer.append('"');
        }
        this.buffer.append('}');
    }

    private void appendTimestamp() {
        this.buffer.append(' ').append(this.epochSeconds).append('\n');
    }
}
