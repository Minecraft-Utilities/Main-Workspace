package xyz.mcutils.backend.model.dto.response;

import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Locale;

/**
 * How reachable a probed service was. The code is what gets stored in VictoriaMetrics; a lower
 * code is a worse status, so the worst of several statuses is their minimum code.
 */
public enum Status {
    OFFLINE(0),
    DEGRADED(1),
    ONLINE(2);

    private final int code;

    Status(int code) {
        this.code = code;
    }

    public int code() {
        return this.code;
    }

    /**
     * Serialized as {@code online}, {@code degraded} or {@code offline}.
     */
    @JsonValue
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Status fromCode(double code) {
        long rounded = Math.round(code);
        for (Status status : values()) {
            if (status.code == rounded) {
                return status;
            }
        }
        throw new IllegalArgumentException("Unknown status code: " + code);
    }

    public static Status worst(Status first, Status second) {
        return first.code <= second.code ? first : second;
    }
}
