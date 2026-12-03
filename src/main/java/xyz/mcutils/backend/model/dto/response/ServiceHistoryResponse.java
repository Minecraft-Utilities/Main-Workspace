package xyz.mcutils.backend.model.dto.response;

import java.util.List;

/**
 * The last 30 days of one service at hourly resolution.
 *
 * @param id            stable identifier of the service
 * @param name          human-readable name of the service
 * @param host          the hostname that is probed
 * @param uptimePercent share of the period the service was reachable, or {@code null} when nothing was recorded
 * @param points        hourly points, oldest first; hours without data are absent
 */
public record ServiceHistoryResponse(
        String id,
        String name,
        String host,
        Double uptimePercent,
        List<StatusPoint> points
) {}
