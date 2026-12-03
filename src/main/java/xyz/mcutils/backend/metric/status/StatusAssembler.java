package xyz.mcutils.backend.metric.status;

import lombok.experimental.UtilityClass;
import xyz.mcutils.backend.model.dto.response.Status;
import xyz.mcutils.backend.model.dto.response.StatusDay;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;

/**
 * Shapes the hourly shares of offline and degraded checks read from VictoriaMetrics into hour
 * statuses, the daily view and the uptime figure, the way a status page does: one slow check never
 * colours an hour.
 *
 * <p>Hour status: {@link Status#OFFLINE} when the offline share is at least
 * {@value #OFFLINE_SHARE_THRESHOLD}, otherwise {@link Status#DEGRADED} when the offline plus
 * degraded share is at least {@value #IMPAIRED_SHARE_THRESHOLD}, otherwise {@link Status#ONLINE}.
 * Day status is the worst status of its hours.
 *
 * <p>Uptime weights each check {@value #DEGRADED_WEIGHT} when degraded, 1 when online and 0 when
 * offline. Hours are averaged with equal weight: probes run at a fixed interval, so every full
 * hour holds the same number of checks and only the current partial hour is slightly overweighted.
 */
@UtilityClass
public class StatusAssembler {
    /**
     * Share of offline checks in an hour from which the whole hour is offline.
     */
    public static final double OFFLINE_SHARE_THRESHOLD = 0.5;

    /**
     * Combined share of offline and degraded checks in an hour from which the hour is degraded.
     */
    public static final double IMPAIRED_SHARE_THRESHOLD = 0.10;

    /**
     * Uptime credit of a degraded check; online counts 1 and offline 0.
     */
    public static final double DEGRADED_WEIGHT = 0.5;

    /**
     * Builds one hour from the shares of its checks that were offline and degraded.
     */
    public static StatusBucket bucket(Instant start, double offlineShare, double degradedShare, Double pingMs) {
        Status status;
        if (offlineShare >= OFFLINE_SHARE_THRESHOLD) {
            status = Status.OFFLINE;
        } else if (offlineShare + degradedShare >= IMPAIRED_SHARE_THRESHOLD) {
            status = Status.DEGRADED;
        } else {
            status = Status.ONLINE;
        }
        double uptimeFraction = 1.0 - offlineShare - DEGRADED_WEIGHT * degradedShare;
        return new StatusBucket(start, status, uptimeFraction, pingMs);
    }

    /**
     * Joins the per-service series of offline share, degraded share and ping into hourly buckets.
     * The offline-share series decides which hours exist; a missing degraded share counts as 0
     * and a missing ping stays {@code null}.
     */
    public static Map<String, List<StatusBucket>> buckets(
            Map<String, NavigableMap<Instant, Double>> offlineShares,
            Map<String, NavigableMap<Instant, Double>> degradedShares,
            Map<String, NavigableMap<Instant, Double>> ping
    ) {
        Map<String, List<StatusBucket>> buckets = new HashMap<>();
        offlineShares.forEach((serviceId, points) -> {
            NavigableMap<Instant, Double> serviceDegraded = degradedShares.getOrDefault(serviceId, Collections.emptyNavigableMap());
            NavigableMap<Instant, Double> servicePing = ping.getOrDefault(serviceId, Collections.emptyNavigableMap());
            List<StatusBucket> serviceBuckets = new ArrayList<>(points.size());
            points.forEach((bucketStart, offlineShare) -> serviceBuckets.add(bucket(
                    bucketStart, offlineShare, serviceDegraded.getOrDefault(bucketStart, 0.0), servicePing.get(bucketStart))));
            buckets.put(serviceId, serviceBuckets);
        });
        return buckets;
    }

    /**
     * Builds {@code dayCount} UTC days starting at {@code firstDay}. A day's status is the worst
     * status of its hours and its uptime the mean of their uptime; a day without data has a
     * {@code null} status and uptime.
     */
    public static List<StatusDay> days(List<StatusBucket> buckets, LocalDate firstDay, int dayCount) {
        List<StatusDay> days = new ArrayList<>(dayCount);
        for (int offset = 0; offset < dayCount; offset++) {
            LocalDate date = firstDay.plusDays(offset);
            List<StatusBucket> dayBuckets = buckets.stream()
                    .filter(bucket -> bucket.start().atOffset(ZoneOffset.UTC).toLocalDate().equals(date))
                    .toList();
            Status status = dayBuckets.stream().map(StatusBucket::status).reduce(Status::worst).orElse(null);
            days.add(new StatusDay(date, status, uptimePercent(dayBuckets)));
        }
        return days;
    }

    /**
     * Mean uptime over the buckets as a percentage with degraded checks counting
     * {@value #DEGRADED_WEIGHT}, or {@code null} when there are no buckets.
     */
    public static Double uptimePercent(List<StatusBucket> buckets) {
        if (buckets.isEmpty()) {
            return null;
        }
        return buckets.stream().mapToDouble(StatusBucket::uptimeFraction).average().orElseThrow() * 100.0;
    }
}
