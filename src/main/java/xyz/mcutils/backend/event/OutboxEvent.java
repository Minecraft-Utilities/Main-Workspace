package xyz.mcutils.backend.event;

import java.time.Instant;

/**
 * An event to append to the outbox, in the same transaction as the state change it describes.
 */
public record OutboxEvent(long pid, EventPayload payload, Instant at) {
}
