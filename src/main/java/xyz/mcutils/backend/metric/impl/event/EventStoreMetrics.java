package xyz.mcutils.backend.metric.impl.event;

import io.prometheus.metrics.core.metrics.Counter;
import io.prometheus.metrics.core.metrics.Gauge;
import io.prometheus.metrics.core.metrics.Histogram;
import io.prometheus.metrics.model.registry.PrometheusRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.event.EventOutboxRepository.OutboxStats;
import xyz.mcutils.backend.repository.clickhouse.RankingRefreshRepository.RefreshState;
import xyz.mcutils.backend.service.MetricService;

import java.time.Clock;
import java.util.List;

/**
 * The health signals of the event store: how deep and old the outbox is, how the relay's batches
 * go and fail, and how fresh each ranking is. The outbox and ranking gauges are snapshots written
 * by the event store metrics job, so a scrape never queries a database.
 */
@Component
public class EventStoreMetrics {
    private final Clock clock;
    private final Counter relayFailures;
    private final Histogram batchEvents;
    private final Histogram batchDuration;
    private final Gauge outboxRows;
    private final Gauge outboxOldestAge;
    private final Gauge rankingAge;
    private final Gauge rankingRefreshDuration;
    private final Gauge rankingFailing;

    @Autowired
    public EventStoreMetrics() {
        this(MetricService.REGISTRY, Clock.systemUTC());
    }

    public EventStoreMetrics(PrometheusRegistry registry, Clock clock) {
        this.clock = clock;
        this.relayFailures = Counter.builder()
                .name("event_relay_failures_total")
                .help("Relay runs that ended in an exception")
                .register(registry);
        this.batchEvents = Histogram.builder()
                .name("event_relay_batch_events")
                .help("Events in each relayed batch")
                .classicUpperBounds(1, 10, 100, 1_000, 5_000, 10_000, 25_000, 50_000)
                .register(registry);
        this.batchDuration = Histogram.builder()
                .name("event_relay_batch_duration_seconds")
                .help("Time to compute and insert one batch into ClickHouse")
                .classicUpperBounds(0.05, 0.1, 0.25, 0.5, 1, 2.5, 5, 10, 30, 60)
                .register(registry);
        this.outboxRows = Gauge.builder()
                .name("event_outbox_rows")
                .help("Rows waiting in the outbox, saturating at one million")
                .register(registry);
        this.outboxOldestAge = Gauge.builder()
                .name("event_outbox_oldest_age_seconds")
                .help("Age of the oldest outbox row, 0 when it is empty")
                .register(registry);
        this.rankingAge = Gauge.builder()
                .name("ranking_refresh_age_seconds")
                .help("Seconds since the ranking's last successful refresh, -1 if it never succeeded")
                .labelNames("ranking")
                .register(registry);
        this.rankingRefreshDuration = Gauge.builder()
                .name("ranking_refresh_duration_seconds")
                .help("Duration of the ranking's last successful refresh")
                .labelNames("ranking")
                .register(registry);
        this.rankingFailing = Gauge.builder()
                .name("ranking_refresh_failing")
                .help("1 if the ranking's latest refresh failed, so the old ranking is still served")
                .labelNames("ranking")
                .register(registry);
    }

    public void recordRelayFailure() {
        this.relayFailures.inc();
    }

    public void recordBatch(int events, double durationSeconds) {
        this.batchEvents.observe(events);
        this.batchDuration.observe(durationSeconds);
    }

    public void recordOutbox(OutboxStats stats) {
        this.outboxRows.set(stats.depth());
        this.outboxOldestAge.set(stats.oldestAgeSeconds());
    }

    public void recordRankings(List<RefreshState> refreshes) {
        long now = this.clock.instant().getEpochSecond();
        for (RefreshState refresh : refreshes) {
            this.rankingAge.labelValues(refresh.view()).set(refresh.lastSuccessEpochSeconds() == 0 ? -1 : now - refresh.lastSuccessEpochSeconds());
            this.rankingRefreshDuration.labelValues(refresh.view()).set(refresh.lastDurationMillis() / 1000.0);
            this.rankingFailing.labelValues(refresh.view()).set(refresh.failing() ? 1 : 0);
        }
    }
}
