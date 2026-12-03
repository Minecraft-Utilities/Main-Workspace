package xyz.mcutils.backend.metric.status;

import xyz.mcutils.backend.model.dto.response.Status;

import java.time.Instant;

/**
 * One downsampled hour of probe data, as built by {@link StatusAssembler#bucket}.
 *
 * @param start          start of the hour
 * @param status         the hour's status, derived from the share of offline and degraded checks
 * @param uptimeFraction weighted share of checks that were up, 0 to 1, degraded checks counting half
 * @param pingMs         average ping in the hour, or {@code null} when no probe was answered
 */
public record StatusBucket(Instant start, Status status, double uptimeFraction, Double pingMs) {}
