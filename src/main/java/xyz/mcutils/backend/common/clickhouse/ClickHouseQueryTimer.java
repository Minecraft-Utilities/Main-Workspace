package xyz.mcutils.backend.common.clickhouse;

import io.prometheus.metrics.core.metrics.Histogram;
import xyz.mcutils.backend.service.MetricService;

import java.util.function.Supplier;

/**
 * Records how long each repository's ClickHouse calls take, as the {@code clickhouse_query_duration_seconds}
 * histogram labelled by repository. Failed calls are recorded too, because a timeout is the latency
 * that matters most.
 *
 * <p>The histogram is static so a repository needs no extra constructor argument and a test that builds
 * one by hand needs no registry.
 */
public final class ClickHouseQueryTimer {
    private static final Histogram DURATION = Histogram.builder()
            .name("clickhouse_query_duration_seconds")
            .help("ClickHouse query duration in seconds, by repository")
            .labelNames("repository")
            .classicUpperBounds(0.001, 0.0025, 0.005, 0.01, 0.025, 0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10)
            .register(MetricService.REGISTRY);

    private ClickHouseQueryTimer() {
    }

    public static <T> T time(String repository, Supplier<T> query) {
        long start = System.nanoTime();
        try {
            return query.get();
        } finally {
            DURATION.labelValues(repository).observe((System.nanoTime() - start) / 1_000_000_000.0);
        }
    }
}
