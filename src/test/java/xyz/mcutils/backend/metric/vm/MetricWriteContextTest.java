package xyz.mcutils.backend.metric.vm;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.collector.MetricsCollector;
import xyz.mcutils.backend.metric.collector.MetricsPusher;
import xyz.mcutils.backend.metric.vm.query.VmCallObserver;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricWriteContextTest {
    @Test
    void writesNameLabelsValueAndEpochSeconds() {
        StringBuilder buffer = new StringBuilder();
        new MetricWriteContext(buffer, "test", 1700000000L).withLabel("a", "b").gauge("m", 5L);
        assertEquals("m{environment=\"test\",a=\"b\"} 5 1700000000\n", buffer.toString());
    }

    @Test
    void escapesLabelValues() {
        StringBuilder buffer = new StringBuilder();
        new MetricWriteContext(buffer, "test", 1L).withLabel("a", "q\"\\\n").gauge("m", 1L);
        assertEquals("m{environment=\"test\",a=\"q\\\"\\\\\\n\"} 1 1\n", buffer.toString());
    }

    @Test
    void withLabelDoesNotMutateTheParent() {
        StringBuilder buffer = new StringBuilder();
        MetricWriteContext root = new MetricWriteContext(buffer, "test", 1L);
        root.withLabel("a", "b");
        root.gauge("m", 1L);
        assertEquals("m{environment=\"test\"} 1 1\n", buffer.toString());
    }

    @Test
    void pusherStampsTheEnvironmentOnEverySeries() throws Exception {
        MetricsCollector collector = context -> {
            context.withLabel("service", "api").gauge("m", 1L);
            context.gauge("n", 2L);
        };
        try (VmTestServer server = new VmTestServer(204, "")) {
            VictoriaMetricsWriteClient client = new VictoriaMetricsWriteClient(server.properties(), new VmCallObserver() {
                @Override
                public void recordVmQuery(long durationMs, boolean success) {}

                @Override
                public void recordVmWrite(long durationMs, boolean success) {}
            });
            new MetricsPusher(client, "production").push(collector);
            String body = server.lastBody.get();
            assertTrue(body.contains("m{environment=\"production\",service=\"api\"} 1 "));
            assertTrue(body.contains("n{environment=\"production\"} 2 "));
        }
    }
}
