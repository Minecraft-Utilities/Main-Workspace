package xyz.mcutils.backend.common;


import lombok.NonNull;
import lombok.experimental.UtilityClass;
import xyz.mcutils.backend.exception.impl.BadRequestException;

import java.util.UUID;
import java.util.regex.Pattern;

@UtilityClass
public class UUIDUtils {
    private static final Pattern UUID_PATTERN = Pattern.compile(
            "[0-9a-fA-F]{32}|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /**
     * Add dashes to a UUID.
     *
     * @param trimmed the UUID without dashes
     * @return the UUID with dashes
     */
    @NonNull
    public static UUID addDashes(@NonNull String trimmed) {
        StringBuilder builder = new StringBuilder(trimmed);
        for (int i = 0, pos = 20; i < 4; i++, pos -= 4) {
            builder.insert(pos, "-");
        }
        return UUID.fromString(builder.toString());
    }

    /**
     * Tests whether a string is a UUID: either 32 hexadecimal characters without dashes, or the
     * canonical 36-character form with dashes in the 8-4-4-4-12 positions. Both are accepted
     * case-insensitively, and a null value is not a UUID. No other layout or character set
     * qualifies, so a username of the same length is not mistaken for one.
     *
     * @param value the string to test
     * @return true only when the whole string is a UUID in one of those two forms
     */
    public static boolean isUuid(String value) {
        return value != null && UUID_PATTERN.matcher(value).matches();
    }

    /**
     * Parses a string as a UUID (32 hex chars or 36 with dashes). Returns null if invalid.
     */
    public static UUID parseUuid(String uuidString) {
        if (uuidString == null || (uuidString.length() != 32 && uuidString.length() != 36)) {
            throw new BadRequestException("Invalid UUID string '%s'".formatted(uuidString));
        }
        try {
            return uuidString.length() == 36 ? UUID.fromString(uuidString) : addDashes(uuidString);
        } catch (IllegalArgumentException e) {
            throw new BadRequestException("Invalid UUID string '%s'".formatted(uuidString));
        }
    }
}
