package xyz.mcutils.backend.event;

/**
 * The kinds of event the store records. The codes are persisted in the outbox, so they never
 * change or get reused.
 */
public enum EventKind {
    SKIN(1, EventPayload.SkinPayload.class),
    CAPE(2, EventPayload.CapePayload.class),
    NAME(3, EventPayload.NamePayload.class);

    private final short code;
    private final Class<? extends EventPayload> payloadType;

    EventKind(int code, Class<? extends EventPayload> payloadType) {
        this.code = (short) code;
        this.payloadType = payloadType;
    }

    public short code() {
        return this.code;
    }

    public Class<? extends EventPayload> payloadType() {
        return this.payloadType;
    }

    /**
     * @throws IllegalArgumentException if no kind has this code, which means the outbox holds a row
     *                                  this version of the app cannot interpret
     */
    public static EventKind fromCode(short code) {
        for (EventKind kind : values()) {
            if (kind.code == code) {
                return kind;
            }
        }
        throw new IllegalArgumentException("Unknown event kind code " + code);
    }
}
