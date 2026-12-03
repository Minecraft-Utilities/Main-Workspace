package xyz.mcutils.backend.metric.vm;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.metric.vm.query.MetricQueryWindow;
import xyz.mcutils.backend.metric.vm.query.Promql;
import xyz.mcutils.backend.metric.vm.query.PromqlQueryBuilder;
import xyz.mcutils.backend.metric.vm.query.VictoriaMetricsQuery;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PromqlTest {
    @Test
    void selectorWithoutLabelsIsTheBareName() {
        assertEquals("metric", Promql.selector("metric", Map.of()));
    }

    @Test
    void selectorEscapesLabelValues() {
        Map<String, String> labels = new LinkedHashMap<>();
        labels.put("a", "x\"y\\z\n");
        assertEquals("metric{a=\"x\\\"y\\\\z\\n\"}", Promql.selector("metric", labels));
    }

    @Test
    void builderWrapsASelectorInOverTime() {
        String selector = Promql.selector("m", Map.of("environment", "prod"));
        assertEquals("min_over_time(m{environment=\"prod\"}[1h])",
                PromqlQueryBuilder.metric(selector).overTime("min", "1h").build());
    }

    @Test
    void stepIsFormattedInTheLargestWholeUnit() {
        assertEquals("1h", step(Duration.ofHours(1)));
        assertEquals("90m", step(Duration.ofMinutes(90)));
        assertEquals("45s", step(Duration.ofSeconds(45)));
    }

    @Test
    void rangeRejectsInvalidWindows() {
        Instant now = Instant.now();
        assertThrows(IllegalArgumentException.class, () -> VictoriaMetricsQuery.range("m", new MetricQueryWindow(now, now, Duration.ofHours(1))));
        assertThrows(IllegalArgumentException.class, () -> VictoriaMetricsQuery.range("m", new MetricQueryWindow(now, now.plusSeconds(1), Duration.ZERO)));
    }

    private static String step(Duration step) {
        Instant from = Instant.ofEpochSecond(0);
        return VictoriaMetricsQuery.range("m", new MetricQueryWindow(from, from.plusSeconds(10), step)).stepParam();
    }
}
