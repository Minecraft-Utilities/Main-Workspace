package xyz.mcutils.backend.event;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * What changed, as stored in the outbox. The previous ids and {@code initial} are only known to the
 * writer and are what the relay needs to compute counts, so they travel with the event.
 *
 * <p>Every key is always serialized, nulls included, so a stored payload never depends on the
 * application-wide inclusion setting.
 */
public sealed interface EventPayload {

    EventKind kind();

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record SkinPayload(long skinId, Long previousSkinId) implements EventPayload {
        @Override
        public EventKind kind() {
            return EventKind.SKIN;
        }
    }

    /**
     * A null {@code capeId} means the cape was removed.
     */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    record CapePayload(Long capeId, Long previousCapeId) implements EventPayload {
        @Override
        public EventKind kind() {
            return EventKind.CAPE;
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record NamePayload(String name, boolean initial) implements EventPayload {
        @Override
        public EventKind kind() {
            return EventKind.NAME;
        }
    }
}
