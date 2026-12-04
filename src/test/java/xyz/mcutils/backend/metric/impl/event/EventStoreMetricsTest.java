package xyz.mcutils.backend.metric.impl.event;

import io.prometheus.metrics.model.registry.PrometheusRegistry;
import io.prometheus.metrics.model.snapshots.CounterSnapshot;
import io.prometheus.metrics.model.snapshots.GaugeSnapshot;
import io.prometheus.metrics.model.snapshots.HistogramSnapshot;
import io.prometheus.metrics.model.snapshots.MetricSnapshot;
import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.event.EventOutboxRepository.OutboxStats;
import xyz.mcutils.backend.repository.clickhouse.RankingRefreshRepository.RefreshState;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class EventStoreMetricsTest {
    private static final Instant NOW = Instant.parse("2026-06-01T12:00:00Z");

    private final PrometheusRegistry registry = new PrometheusRegistry();
    private final EventStoreMetrics metrics = new EventStoreMetrics(this.registry, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void relayFailuresAndBatchesAreCounted() {
        this.metrics.recordRelayFailure();
        this.metrics.recordRelayFailure();
        this.metrics.recordBatch(500, 1.5);

        CounterSnapshot failures = snapshot("event_relay_failures", CounterSnapshot.class);
        assertEquals(2.0, failures.getDataPoints().getFirst().getValue());
        HistogramSnapshot events = snapshot("event_relay_batch_events", HistogramSnapshot.class);
        assertEquals(1, events.getDataPoints().getFirst().getCount());
        assertEquals(500.0, events.getDataPoints().getFirst().getSum());
    }

    @Test
    void outboxDepthAndAgeAreGauges() {
        this.metrics.recordOutbox(new OutboxStats(1234, 42.5));

        assertEquals(1234.0, snapshot("event_outbox_rows", GaugeSnapshot.class).getDataPoints().getFirst().getValue());
        assertEquals(42.5, snapshot("event_outbox_oldest_age_seconds", GaugeSnapshot.class).getDataPoints().getFirst().getValue());
    }

    @Test
    void rankingAgeIsMeasuredFromTheLastSuccessAndNeverRefreshedIsMinusOne() {
        this.metrics.recordRankings(List.of(
                new RefreshState("skin_trending_7d_ranking_refresh", NOW.getEpochSecond() - 90, 2500, false),
                new RefreshState("unrefreshed_ranking_refresh", 0, 0, true)));

        GaugeSnapshot age = snapshot("ranking_refresh_age_seconds", GaugeSnapshot.class);
        assertEquals(90.0, value(age, "skin_trending_7d_ranking_refresh"));
        assertEquals(-1.0, value(age, "unrefreshed_ranking_refresh"));
        GaugeSnapshot failing = snapshot("ranking_refresh_failing", GaugeSnapshot.class);
        assertEquals(0.0, value(failing, "skin_trending_7d_ranking_refresh"));
        assertEquals(1.0, value(failing, "unrefreshed_ranking_refresh"));
        assertEquals(2.5, value(snapshot("ranking_refresh_duration_seconds", GaugeSnapshot.class), "skin_trending_7d_ranking_refresh"));
    }

    private static double value(GaugeSnapshot gauge, String ranking) {
        return gauge.getDataPoints().stream()
                .filter((point) -> ranking.equals(point.getLabels().get("ranking")))
                .findFirst()
                .orElseThrow()
                .getValue();
    }

    private <T extends MetricSnapshot> T snapshot(String name, Class<T> type) {
        for (MetricSnapshot snapshot : this.registry.scrape()) {
            if (snapshot.getMetadata().getName().equals(name)) {
                return type.cast(snapshot);
            }
        }
        throw new AssertionError("No metric named " + name);
    }
}
