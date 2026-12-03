package xyz.mcutils.backend.metric.status;

import org.junit.jupiter.api.Test;
import xyz.mcutils.backend.model.dto.response.Status;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ServiceProbeTest {
    @Test
    void serverErrorsAreOffline() {
        ProbeResult result = ServiceProbe.classify(503, 100);
        assertEquals(Status.OFFLINE, result.status());
        assertNull(result.latencyMs());
    }

    @Test
    void rateLimitedAnswersAreOnline() {
        assertEquals(Status.ONLINE, ServiceProbe.classify(429, 50).status());
    }

    @Test
    void rateLimitedSlowAnswersAreDegraded() {
        assertEquals(Status.DEGRADED, ServiceProbe.classify(429, ServiceProbe.SLOW_LATENCY_MS + 1).status());
    }

    @Test
    void slowAnswersAreClassifiedDegradedBeforeTheStreakIsApplied() {
        assertEquals(Status.DEGRADED, ServiceProbe.classify(200, ServiceProbe.SLOW_LATENCY_MS + 1).status());
    }

    @Test
    void fastSuccessAndClientErrorsAreOnline() {
        assertEquals(Status.ONLINE, ServiceProbe.classify(200, ServiceProbe.SLOW_LATENCY_MS).status());
        assertEquals(Status.ONLINE, ServiceProbe.classify(404, 10).status());
        assertEquals(10L, ServiceProbe.classify(404, 10).latencyMs());
    }
}
