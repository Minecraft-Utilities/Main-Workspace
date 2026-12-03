package xyz.mcutils.backend.metric.impl.vm;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.metric.vm.query.VmCallObserver;
import xyz.mcutils.backend.service.MetricService;

@Component
public class MetricServiceVmCallObserver implements VmCallObserver {

    @Override
    public void recordVmQuery(long durationMs, boolean success) {
        MetricService.getMetric(VictoriaMetricsCallsMetric.class).record(VictoriaMetricsCallsMetric.QUERY, success, durationMs);
    }

    @Override
    public void recordVmWrite(long durationMs, boolean success) {
        MetricService.getMetric(VictoriaMetricsCallsMetric.class).record(VictoriaMetricsCallsMetric.WRITE, success, durationMs);
    }
}
