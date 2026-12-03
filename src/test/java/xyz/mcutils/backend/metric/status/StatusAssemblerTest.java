package xyz.mcutils.backend.metric.status;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.model.dto.response.Status;
import xyz.mcutils.backend.model.dto.response.StatusDay;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StatusAssemblerTest {
    private static final LocalDate DAY = LocalDate.of(2026, 1, 10);
    private static final double CHECKS_PER_HOUR = 120.0;

    private static Instant hourStart(LocalDate date, int hour) {
        return date.atStartOfDay().plusHours(hour).toInstant(ZoneOffset.UTC);
    }

    private static StatusBucket bucket(LocalDate date, int hour, double offlineShare, double degradedShare) {
        return StatusAssembler.bucket(hourStart(date, hour), offlineShare, degradedShare, null);
    }

    private static List<StatusBucket> cleanDay(int hours) {
        List<StatusBucket> buckets = new ArrayList<>();
        for (int hour = 0; hour < hours; hour++) {
            buckets.add(bucket(DAY, hour, 0.0, 0.0));
        }
        return buckets;
    }

    @Test
    void loneDegradedCheckKeepsTheHourOnline() {
        StatusBucket hour = bucket(DAY, 0, 0.0, 1.0 / CHECKS_PER_HOUR);
        assertEquals(Status.ONLINE, hour.status());
    }

    @Test
    void tenPercentDegradedChecksMakeTheHourDegraded() {
        assertEquals(Status.DEGRADED, bucket(DAY, 0, 0.0, 0.10).status());
        assertEquals(Status.DEGRADED, bucket(DAY, 0, 0.04, 0.06).status());
    }

    @Test
    void halfOfflineChecksMakeTheHourOffline() {
        assertEquals(Status.OFFLINE, bucket(DAY, 0, 0.5, 0.0).status());
        assertEquals(Status.DEGRADED, bucket(DAY, 0, 0.49, 0.0).status());
    }

    @Test
    void degradedChecksCountHalfInUptime() {
        assertEquals(0.95, bucket(DAY, 0, 0.0, 0.10).uptimeFraction(), 1e-9);
        assertEquals(0.5, bucket(DAY, 0, 0.5, 0.0).uptimeFraction(), 1e-9);
        assertEquals(0.4, bucket(DAY, 0, 0.4, 0.4).uptimeFraction(), 1e-9);
    }

    @Test
    void degradedDayUptimeIsBelowOneHundred() {
        List<StatusBucket> buckets = cleanDay(24);
        buckets.set(5, bucket(DAY, 5, 0.0, 0.5));
        StatusDay day = StatusAssembler.days(buckets, DAY, 1).getFirst();
        assertEquals(Status.DEGRADED, day.status());
        assertTrue(day.uptimePercent() < 100.0);
        assertEquals((23 + 0.75) / 24 * 100.0, day.uptimePercent(), 1e-9);
    }

    @Test
    void dayIsTheWorstHour() {
        List<StatusBucket> buckets = cleanDay(24);
        buckets.set(3, bucket(DAY, 3, 0.0, 0.2));
        assertEquals(Status.DEGRADED, StatusAssembler.days(buckets, DAY, 1).getFirst().status());
        buckets.set(4, bucket(DAY, 4, 0.9, 0.0));
        assertEquals(Status.OFFLINE, StatusAssembler.days(buckets, DAY, 1).getFirst().status());
    }

    @Test
    void dayWithOnlyHealthyHoursIsOnlineAtFullUptime() {
        StatusDay day = StatusAssembler.days(cleanDay(24), DAY, 1).getFirst();
        assertEquals(Status.ONLINE, day.status());
        assertEquals(100.0, day.uptimePercent());
    }

    @Test
    void daysWithoutDataHaveNullStatusAndUptime() {
        List<StatusDay> days = StatusAssembler.days(List.of(), DAY, 3);
        assertEquals(3, days.size());
        assertEquals(DAY, days.getFirst().date());
        assertNull(days.getFirst().status());
        assertNull(days.getFirst().uptimePercent());
        assertNull(StatusAssembler.uptimePercent(List.of()));
    }

    @Test
    void bucketsAreAssignedToTheirUtcDay() {
        List<StatusBucket> buckets = List.of(bucket(DAY, 23, 0.0, 0.0), bucket(DAY.plusDays(1), 0, 1.0, 0.0));
        List<StatusDay> days = StatusAssembler.days(buckets, DAY, 2);
        assertEquals(Status.ONLINE, days.get(0).status());
        assertEquals(Status.OFFLINE, days.get(1).status());
    }

    @Test
    void bucketsJoinSharesAndPingPerHourAndDefaultMissingDegradedShareToZero() {
        Instant start = Instant.ofEpochSecond(3600);
        Map<String, NavigableMap<Instant, Double>> offline = Map.of("api", new TreeMap<>(Map.of(start, 0.0)));
        Map<String, NavigableMap<Instant, Double>> ping = Map.of("api", new TreeMap<>(Map.of(start, 80.0)));
        StatusBucket missingDegraded = StatusAssembler.buckets(offline, Map.of(), ping).get("api").getFirst();
        assertEquals(Status.ONLINE, missingDegraded.status());
        assertEquals(1.0, missingDegraded.uptimeFraction());
        assertEquals(80.0, missingDegraded.pingMs());

        Map<String, NavigableMap<Instant, Double>> degraded = Map.of("api", new TreeMap<>(Map.of(start, 0.2)));
        StatusBucket withDegraded = StatusAssembler.buckets(offline, degraded, Map.of()).get("api").getFirst();
        assertEquals(Status.DEGRADED, withDegraded.status());
        assertNull(withDegraded.pingMs());
    }
}
