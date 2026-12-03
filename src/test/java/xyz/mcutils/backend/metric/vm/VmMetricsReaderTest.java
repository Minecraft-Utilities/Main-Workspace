package xyz.mcutils.backend.metric.vm;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.model.VmGaugeSeries;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQueryClient;
import xyz.mcutils.backend.metric.vm.query.VmCallObserver;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.NavigableMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VmMetricsReaderTest {
    private static final VmCallObserver NO_OP = new VmCallObserver() {
        @Override
        public void recordVmQuery(long durationMs, boolean success) {}

        @Override
        public void recordVmWrite(long durationMs, boolean success) {}
    };
    private static final VmGaugeSeries SERIES = () -> "test_metric";

    @Test
    void bucketsAreKeyedByTheirStartAndFilteredByEnvironmentAndExtraLabels() throws Exception {
        String body = "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                + "{\"metric\":{\"group\":\"a\"},\"values\":[[7200,\"1\"],[10800,\"2\"]]},"
                + "{\"metric\":{\"group\":\"b\"},\"values\":[[7200,\"3\"]]}]}}";
        try (VmTestServer server = new VmTestServer(200, body)) {
            VmMetricsReader reader = new VmMetricsReader(new VictoriaMetricsQueryClient(server.properties(), NO_OP), "production");
            Map<String, NavigableMap<Instant, Double>> result = reader.fetchBuckets(
                    SERIES, "group", Map.of("kind", "x"), "avg", Instant.ofEpochSecond(3600), Instant.ofEpochSecond(7200), Duration.ofHours(1));
            String query = URLDecoder.decode(server.lastQuery.get(), StandardCharsets.UTF_8);
            assertTrue(query.contains("avg_over_time(test_metric{"), query);
            assertTrue(query.contains("environment=\"production\""), query);
            assertTrue(query.contains("kind=\"x\""), query);
            assertTrue(query.contains("[1h])"), query);
            assertEquals(Map.of(Instant.ofEpochSecond(3600), 1.0, Instant.ofEpochSecond(7200), 2.0), result.get("a"));
            assertEquals(Instant.ofEpochSecond(3600), result.get("b").firstKey());
        }
    }

    @Test
    void shareBucketsAverageABooleanComparisonOfTheSeries() throws Exception {
        String body = "{\"status\":\"success\",\"data\":{\"resultType\":\"matrix\",\"result\":["
                + "{\"metric\":{\"group\":\"a\"},\"values\":[[7200,\"0.25\"]]}]}}";
        try (VmTestServer server = new VmTestServer(200, body)) {
            VmMetricsReader reader = new VmMetricsReader(new VictoriaMetricsQueryClient(server.properties(), NO_OP), "production");
            Map<String, NavigableMap<Instant, Double>> result = reader.fetchShareBuckets(
                    SERIES, "group", Map.of(), 0, Instant.ofEpochSecond(3600), Instant.ofEpochSecond(7200), Duration.ofHours(1), Duration.ofMinutes(1));
            String query = URLDecoder.decode(server.lastQuery.get(), StandardCharsets.UTF_8);
            assertEquals("avg_over_time((test_metric{environment=\"production\"} == bool 0)[1h:1m])", query.split("&")[0].replaceFirst("^query=", ""));
            assertEquals(0.25, result.get("a").get(Instant.ofEpochSecond(3600)));
        }
    }

    @Test
    void latestTakesTheLastSampleOfEachGroupAndSkipsEmptySeries() throws Exception {
        String body = "{\"status\":\"success\",\"data\":{\"resultType\":\"vector\",\"result\":["
                + "{\"metric\":{\"group\":\"a\"},\"value\":[100,\"4.5\"]},"
                + "{\"metric\":{\"group\":\"b\"},\"values\":[]}]}}";
        try (VmTestServer server = new VmTestServer(200, body)) {
            VmMetricsReader reader = new VmMetricsReader(new VictoriaMetricsQueryClient(server.properties(), NO_OP), "development");
            Map<String, Double> latest = reader.fetchLatest(SERIES, "group", Map.of(), Duration.ofMinutes(2), Instant.now());
            String query = URLDecoder.decode(server.lastQuery.get(), StandardCharsets.UTF_8);
            assertTrue(query.contains("last_over_time(test_metric{environment=\"development\"}[2m])"), query);
            assertEquals(4.5, latest.get("a"));
            assertFalse(latest.containsKey("b"));
        }
    }
}
