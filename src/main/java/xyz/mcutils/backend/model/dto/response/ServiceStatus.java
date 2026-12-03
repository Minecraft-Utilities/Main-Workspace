package xyz.mcutils.backend.model.dto.response;

import java.util.List;

/**
 * The current state and 30 day daily history of one probed service.
 *
 * @param id            stable identifier of the service
 * @param name          human-readable name of the service
 * @param host          the hostname that is probed
 * @param status        the latest recorded status, or {@code null} when there is no recent probe
 * @param pingMs        ping of the latest probe, or {@code null} when it is unknown or the service is offline
 * @param uptimePercent share of the last 30 days the service was reachable, degraded counting as reachable,
 *                      or {@code null} when nothing was recorded
 * @param days          one entry per UTC day, oldest first, ending with today
 */
public record ServiceStatus(
        String id,
        String name,
        String host,
        Status status,
        Long pingMs,
        Double uptimePercent,
        List<StatusDay> days
) {}
