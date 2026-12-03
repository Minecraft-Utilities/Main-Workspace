package xyz.mcutils.backend.service;

import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import xyz.mcutils.backend.exception.impl.NotFoundException;
import xyz.mcutils.backend.metric.config.MetricsProperties;
import xyz.mcutils.backend.metric.status.MojangServices;
import xyz.mcutils.backend.metric.series.MojangServiceSeries;
import xyz.mcutils.backend.metric.status.MonitoredService;
import xyz.mcutils.backend.metric.status.StatusAssembler;
import xyz.mcutils.backend.metric.status.StatusBucket;
import xyz.mcutils.backend.metric.vm.VmMetricsReader;
import xyz.mcutils.backend.model.dto.response.MojangStatusResponse;
import xyz.mcutils.backend.model.dto.response.ServiceHistoryResponse;
import xyz.mcutils.backend.model.dto.response.ServiceStatus;
import xyz.mcutils.backend.model.dto.response.Status;
import xyz.mcutils.backend.model.dto.response.StatusPoint;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

/**
 * Serves the Mojang service status stored by {@code MojangStatusJob}. Reads are cached so
 * requests never reach VictoriaMetrics more than once per cache period.
 */
@Service
public class MojangStatusService {
    private static final int HISTORY_DAYS = 30;
    private static final Duration BUCKET = Duration.ofHours(1);
    private static final Duration LATEST_WINDOW = Duration.ofMinutes(2);

    private final VmMetricsReader vmMetricsReader;
    private final Duration probeInterval;

    public MojangStatusService(VmMetricsReader vmMetricsReader, MetricsProperties metricsProperties) {
        this.vmMetricsReader = vmMetricsReader;
        this.probeInterval = metricsProperties.getRefreshInterval();
    }

    /**
     * The latest status and 30 day daily history of every service.
     */
    @Cacheable("mojangStatus")
    public MojangStatusResponse getStatus() {
        Instant now = Instant.now();
        LocalDate firstDay = firstDay(now);

        Map<String, List<StatusBucket>> buckets = readBuckets(null, firstDay, now, false);
        Map<String, Status> latestStatus = new HashMap<>();
        fetchLatest(MojangServiceSeries.STATUS, now)
                .forEach((serviceId, value) -> latestStatus.put(serviceId, Status.fromCode(value)));
        Map<String, Long> latestPing = new HashMap<>();
        fetchLatest(MojangServiceSeries.PING_MS, now)
                .forEach((serviceId, value) -> latestPing.put(serviceId, Math.round(value)));

        List<ServiceStatus> services = new ArrayList<>(MojangServices.ALL.size());
        for (MonitoredService service : MojangServices.ALL) {
            List<StatusBucket> serviceBuckets = buckets.getOrDefault(service.id(), List.of());
            services.add(new ServiceStatus(
                    service.id(),
                    service.name(),
                    service.host(),
                    latestStatus.get(service.id()),
                    latestPing.get(service.id()),
                    StatusAssembler.uptimePercent(serviceBuckets),
                    StatusAssembler.days(serviceBuckets, firstDay, HISTORY_DAYS)
            ));
        }
        return new MojangStatusResponse(now, services);
    }

    /**
     * The last 30 days of one service at hourly resolution.
     *
     * @throws NotFoundException when no service has that id
     */
    @Cacheable("mojangStatusHistory")
    public ServiceHistoryResponse getHistory(String id) {
        MonitoredService service = MojangServices.ALL.stream()
                .filter(candidate -> candidate.id().equals(id))
                .findFirst()
                .orElseThrow(() -> new NotFoundException("Unknown service: " + id));

        Instant now = Instant.now();
        List<StatusBucket> buckets = readBuckets(id, firstDay(now), now, true)
                .getOrDefault(id, List.of());
        List<StatusPoint> points = buckets.stream()
                .map(bucket -> new StatusPoint(bucket.start(), bucket.status(), bucket.pingMs()))
                .toList();
        return new ServiceHistoryResponse(service.id(), service.name(), service.host(), StatusAssembler.uptimePercent(buckets), points);
    }

    /**
     * Downsamples the history from {@code firstDay} to hourly buckets per service.
     *
     * @param serviceId   restricts the read to one service, or {@code null} for all of them
     * @param includePing whether to also read the average ping of each bucket
     */
    private Map<String, List<StatusBucket>> readBuckets(String serviceId, LocalDate firstDay, Instant now, boolean includePing) {
        Instant firstBucket = firstDay.atStartOfDay().toInstant(ZoneOffset.UTC);
        Instant lastBucket = now.truncatedTo(ChronoUnit.HOURS);
        Map<String, String> filters = serviceId == null ? Map.of() : Map.of(MojangServiceSeries.SERVICE_LABEL, serviceId);
        Map<String, NavigableMap<Instant, Double>> ping = includePing
                ? fetchBuckets(MojangServiceSeries.PING_MS, "avg", filters, firstBucket, lastBucket)
                : Map.of();
        return StatusAssembler.buckets(
                fetchShares(Status.OFFLINE, filters, firstBucket, lastBucket),
                fetchShares(Status.DEGRADED, filters, firstBucket, lastBucket),
                ping);
    }

    private Map<String, NavigableMap<Instant, Double>> fetchBuckets(
            MojangServiceSeries series, String function, Map<String, String> filters, Instant firstBucket, Instant lastBucket
    ) {
        return this.vmMetricsReader.fetchBuckets(
                series, MojangServiceSeries.SERVICE_LABEL, filters, function, firstBucket, lastBucket, BUCKET);
    }

    private Map<String, NavigableMap<Instant, Double>> fetchShares(
            Status status, Map<String, String> filters, Instant firstBucket, Instant lastBucket
    ) {
        return this.vmMetricsReader.fetchShareBuckets(
                MojangServiceSeries.STATUS, MojangServiceSeries.SERVICE_LABEL, filters, status.code(), firstBucket, lastBucket, BUCKET, this.probeInterval);
    }

    private Map<String, Double> fetchLatest(MojangServiceSeries series, Instant now) {
        return this.vmMetricsReader.fetchLatest(series, MojangServiceSeries.SERVICE_LABEL, Map.of(), LATEST_WINDOW, now);
    }

    private static LocalDate firstDay(Instant now) {
        return now.atOffset(ZoneOffset.UTC).toLocalDate().minusDays(HISTORY_DAYS - 1);
    }
}
