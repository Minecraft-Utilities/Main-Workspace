package xyz.mcutils.backend.event;

import java.time.Instant;

/**
 * An outbox row as read back by the relay; {@code id} orders events and is the ClickHouse event id.
 */
public record StoredEvent(long id, long pid, EventPayload payload, Instant at) {
}
