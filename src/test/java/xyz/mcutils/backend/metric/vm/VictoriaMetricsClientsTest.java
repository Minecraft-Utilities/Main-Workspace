package xyz.mcutils.backend.metric.vm;

import xyz.mcutils.backend.metric.vm.query.VmCallObserver;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQueryClient;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.vm.query.MetricQueryWindow;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQuery;
import xyz.mcutils.backend.metric.vm.query.VmQueryResponse;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VictoriaMetricsClientsTest {
    private static final VmCallObserver NO_OP = new VmCallObserver() {
        @Override
        public void recordVmQuery(long durationMs, boolean success) {}

        @Override
        public void recordVmWrite(long durationMs, boolean success) {}
    };

    @Test
    void writePostsTextToTheImportUrl() throws Exception {
        try (VmTestServer server = new VmTestServer(204, "")) {
            new VictoriaMetricsWriteClient(server.properties(), NO_OP).flush("metric{a=\"b\"} 1 100\n");
            assertEquals("/api/v1/import/prometheus", server.lastPath.get());
            assertEquals("metric{a=\"b\"} 1 100\n", server.lastBody.get());
            assertEquals("text/plain", server.lastContentType.get());
        }
    }

    @Test
    void writeSkipsAnEmptyBody() throws Exception {
        try (VmTestServer server = new VmTestServer(204, "")) {
            new VictoriaMetricsWriteClient(server.properties(), NO_OP).flush("");
            assertNull(server.lastPath.get());
        }
    }

    @Test
    void writeFailureIsThrownAndObserved() throws Exception {
        AtomicInteger failures = new AtomicInteger();
        VmCallObserver observer = new VmCallObserver() {
            @Override
            public void recordVmQuery(long durationMs, boolean success) {}

            @Override
            public void recordVmWrite(long durationMs, boolean success) {
                if (!success) {
                    failures.incrementAndGet();
                }
            }
        };
        try (VmTestServer server = new VmTestServer(500, "boom")) {
            VictoriaMetricsWriteClient client = new VictoriaMetricsWriteClient(server.properties(), observer);
            assertThrows(IllegalStateException.class, () -> client.flush("m 1 1\n"));
            assertEquals(1, failures.get());
        }
    }

    @Test
    void rangeQueryUsesQueryRangeWithStep() throws Exception {
        String body = "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                + "{\"metric\":{\"service\":\"api\"},\"values\":[[3600,\"2\"],[7200,\"1\"]]}]}}";
        try (VmTestServer server = new VmTestServer(200, body)) {
            VmQueryResponse response = new VictoriaMetricsQueryClient(server.properties(), NO_OP).execute(
                    VictoriaMetricsQuery.range("up", new MetricQueryWindow(Instant.ofEpochSecond(3600), Instant.ofEpochSecond(7200), Duration.ofHours(1))));
            assertEquals("/api/v1/query_range", server.lastPath.get());
            assertTrue(server.lastQuery.get().contains("step=1h"));
            assertTrue(server.lastQuery.get().contains("start=3600"));
            assertEquals(2, response.timeSeries().getFirst().samples().size());
        }
    }

    @Test
    void instantQueryUsesQueryAndParsesSingleValue() throws Exception {
        String body = "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
                + "{\"metric\":{\"service\":\"api\"},\"value\":[100,\"42.5\"]}]}}";
        try (VmTestServer server = new VmTestServer(200, body)) {
            VmQueryResponse response = new VictoriaMetricsQueryClient(server.properties(), NO_OP)
                    .execute(VictoriaMetricsQuery.builder().query("up").at(Instant.ofEpochSecond(100)).build());
            assertEquals("/api/v1/query", server.lastPath.get());
            assertEquals(42.5, response.timeSeries().getFirst().samples().getFirst().value());
        }
    }

    @Test
    void errorStatusInTheBodyThrows() throws Exception {
        try (VmTestServer server = new VmTestServer(200, "{\"status\":\"error\",\"error\":\"bad\"}")) {
            VictoriaMetricsQueryClient client = new VictoriaMetricsQueryClient(server.properties(), NO_OP);
            assertThrows(IllegalStateException.class, () -> client.execute(VictoriaMetricsQuery.builder().query("up").build()));
        }
    }
}
