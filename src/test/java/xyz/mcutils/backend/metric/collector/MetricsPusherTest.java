package xyz.mcutils.backend.metric.collector;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.vm.VictoriaMetricsWriteClient;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsProperties;
import xyz.mcutils.backend.metric.vm.query.VmCallObserver;
import xyz.mcutils.backend.metric.vm.write.MetricWriteContext;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsPusherTest {
    @Test
    void pushesCollectorOutputOnce() {
        StubWriteClient writeClient = new StubWriteClient();
        MetricsPusher pusher = new MetricsPusher(writeClient, "test");
        CountingCollector collector = new CountingCollector(context -> context.gauge("test_gauge", 1));

        pusher.push(collector);

        assertEquals(1, collector.writes);
        assertEquals(1, writeClient.flushedBodies.size());
        assertTrue(writeClient.flushedBodies.getFirst().contains("test_gauge{environment=\"test\"} 1"));
    }

    @Test
    void skipsCollectorThatWroteNothing() {
        StubWriteClient writeClient = new StubWriteClient();
        MetricsPusher pusher = new MetricsPusher(writeClient, "test");

        pusher.push(new CountingCollector(context -> {}));

        assertEquals(0, writeClient.flushedBodies.size());
    }

    @Test
    void swallowsFlushFailure() {
        StubWriteClient writeClient = new StubWriteClient(new IllegalStateException("VictoriaMetrics is down"));
        MetricsPusher pusher = new MetricsPusher(writeClient, "test");

        assertDoesNotThrow(() -> pusher.push(new CountingCollector(context -> context.gauge("test_gauge", 1))));
        assertEquals(1, writeClient.attempts);
    }

    private static final class CountingCollector implements MetricsCollector {
        private final Consumer<MetricWriteContext> writer;
        private int writes;

        private CountingCollector(Consumer<MetricWriteContext> writer) {
            this.writer = writer;
        }

        @Override
        public void write(MetricWriteContext context) {
            this.writes++;
            this.writer.accept(context);
        }
    }

    private static final class StubWriteClient extends VictoriaMetricsWriteClient {
        private final List<String> flushedBodies = new ArrayList<>();
        private final RuntimeException failure;
        private int attempts;

        private StubWriteClient() {
            this(null);
        }

        private StubWriteClient(RuntimeException failure) {
            super(new VictoriaMetricsProperties(), new VmCallObserver() {
                @Override
                public void recordVmQuery(long durationMs, boolean success) {
                }

                @Override
                public void recordVmWrite(long durationMs, boolean success) {
                }
            });
            this.failure = failure;
        }

        @Override
        public void flush(String body) {
            this.attempts++;
            if (this.failure != null) {
                throw this.failure;
            }
            this.flushedBodies.add(body);
        }
    }
}
