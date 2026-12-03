package xyz.mcutils.backend.model.dto.response;

import java.time.LocalDate;

/**
 * One UTC day of a service's status history.
 *
 * @param date          the UTC day
 * @param status        the day's status, or {@code null} when nothing was recorded that day
 * @param uptimePercent share of the day the service was reachable, or {@code null} when nothing was recorded
 */
public record StatusDay(LocalDate date, Status status, Double uptimePercent) {}
