package xyz.mcutils.backend.model.dto.response;

import java.time.Instant;

/**
 * One downsampled hour of a service's history.
 *
 * @param time   start of the hour
 * @param status the worst status seen during the hour
 * @param pingMs average ping during the hour, or {@code null} when the service never answered
 */
public record StatusPoint(Instant time, Status status, Double pingMs) {}
