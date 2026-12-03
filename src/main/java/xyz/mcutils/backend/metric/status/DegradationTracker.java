package xyz.mcutils.backend.metric.status;

import org.springframework.stereotype.Component;
import xyz.mcutils.backend.model.dto.response.Status;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Turns a run of slow probes into a degraded status instead of a single slow answer, so a brief
 * latency spike never colours the status page. A slow probe is one above
 * {@link ServiceProbe#SLOW_LATENCY_MS}; the service turns degraded on the
 * {@value #SLOW_STREAK_TO_DEGRADE}th consecutive slow probe and stays degraded until a probe
 * answers at or under that latency. An offline probe resets the run and is recorded straight away.
 *
 * <p>Only probes of a kept round are applied, so a round discarded because this host is offline
 * leaves every run as it was. The state is held in memory and resets on restart.
 */
@Component
public class DegradationTracker {
    /**
     * Consecutive slow probes a service needs before it is shown as degraded.
     */
    public static final int SLOW_STREAK_TO_DEGRADE = 3;

    private final Map<String, Integer> slowStreaks = new ConcurrentHashMap<>();

    /**
     * Folds one probe into the service's run of slow answers and returns the status to record.
     * The probe's latency is not touched, so a slow service that is not yet degraded still
     * records its real ping.
     */
    public Status apply(String serviceId, ProbeResult rawResult) {
        if (rawResult.status() == Status.OFFLINE) {
            this.slowStreaks.remove(serviceId);
            return Status.OFFLINE;
        }
        Long latencyMs = rawResult.latencyMs();
        if (latencyMs == null || latencyMs <= ServiceProbe.SLOW_LATENCY_MS) {
            this.slowStreaks.remove(serviceId);
            return Status.ONLINE;
        }
        int slowStreak = this.slowStreaks.merge(serviceId, 1, Integer::sum);
        return slowStreak >= SLOW_STREAK_TO_DEGRADE ? Status.DEGRADED : Status.ONLINE;
    }
}
