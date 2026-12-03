package xyz.mcutils.backend.metric.series;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.status.ProbeResult;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;
import xyz.mcutils.backend.model.dto.response.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MojangServiceSeriesTest {
    @Test
    void writesStatusAndPing() {
        StringBuilder buffer = new StringBuilder();
        MojangServiceSeries.write(new MetricWriteContext(buffer, "test", 10L), "api", new ProbeResult(Status.DEGRADED, 2500L));
        assertEquals("""
                mc_utils_mojang_status{environment="test",service="api"} 1 10
                mc_utils_mojang_ping_ms{environment="test",service="api"} 2500 10
                """, buffer.toString());
    }

    @Test
    void offlineHasNoPing() {
        StringBuilder buffer = new StringBuilder();
        MojangServiceSeries.write(new MetricWriteContext(buffer, "test", 10L), "api", ProbeResult.offline());
        assertEquals("""
                mc_utils_mojang_status{environment="test",service="api"} 0 10
                """, buffer.toString());
    }
}
