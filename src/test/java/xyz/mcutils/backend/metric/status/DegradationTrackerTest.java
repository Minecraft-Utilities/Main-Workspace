package xyz.mcutils.backend.metric.status;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.model.dto.response.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DegradationTrackerTest {
    private static final String API = "api";
    private static final String SESSION = "session";
    private static final long SLOW_LATENCY_MS = ServiceProbe.SLOW_LATENCY_MS + 1;

    private final DegradationTracker tracker = new DegradationTracker();

    @Test
    void twoSlowProbesDoNotDegrade() {
        assertEquals(Status.ONLINE, apply(API, SLOW_LATENCY_MS));
        assertEquals(Status.ONLINE, apply(API, SLOW_LATENCY_MS));
    }

    @Test
    void thirdConsecutiveSlowProbeDegrades() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);
        assertEquals(Status.DEGRADED, apply(API, SLOW_LATENCY_MS));
    }

    @Test
    void fastProbeEndsDegraded() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);

        assertEquals(Status.ONLINE, apply(API, ServiceProbe.SLOW_LATENCY_MS));
    }

    @Test
    void probeAtTheThresholdCountsAsFast() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);

        assertEquals(Status.ONLINE, apply(API, ServiceProbe.SLOW_LATENCY_MS));
    }

    @Test
    void offlineProbeResetsSlowStreak() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);
        assertEquals(Status.OFFLINE, tracker.apply(API, ProbeResult.offline()));

        assertEquals(Status.ONLINE, apply(API, SLOW_LATENCY_MS));
    }

    @Test
    void servicesKeepIndependentStreaks() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);
        apply(SESSION, SLOW_LATENCY_MS);

        assertEquals(Status.DEGRADED, apply(API, SLOW_LATENCY_MS));
        assertEquals(Status.ONLINE, apply(SESSION, SLOW_LATENCY_MS));
    }

    @Test
    void unappliedRoundLeavesStreaksUntouched() {
        apply(API, SLOW_LATENCY_MS);
        apply(API, SLOW_LATENCY_MS);

        // A discarded round is never applied, so the next kept slow probe is still the third.
        assertEquals(Status.DEGRADED, apply(API, SLOW_LATENCY_MS));
    }

    private Status apply(String serviceId, long latencyMs) {
        return this.tracker.apply(serviceId, new ProbeResult(Status.DEGRADED, latencyMs));
    }
}
