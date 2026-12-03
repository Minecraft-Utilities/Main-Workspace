package xyz.mcutils.backend.metric.status;

import xyz.mcutils.backend.model.dto.response.Status;

/**
 * The outcome of one probe.
 *
 * @param status    how reachable the service was
 * @param latencyMs how long it took to answer, or {@code null} when it did not answer
 */
public record ProbeResult(Status status, Long latencyMs) {

    public static ProbeResult offline() {
        return new ProbeResult(Status.OFFLINE, null);
    }
}
