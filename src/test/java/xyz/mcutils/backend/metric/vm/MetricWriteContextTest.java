package xyz.mcutils.backend.metric.vm;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import static org.junit.jupiter.api.Assertions.assertEquals;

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
}
