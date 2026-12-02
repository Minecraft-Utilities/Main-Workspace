package xyz.mcutils.backend.common;

import lombok.experimental.UtilityClass;
import lombok.extern.slf4j.Slf4j;
import xyz.mcutils.backend.exception.impl.BadRequestException;

import java.awt.Color;
import java.util.UUID;

@UtilityClass
@Slf4j
public class PlayerUtils {

    /**
     * Gets the colour Minecraft draws a player's locator bar dot in when no colour override is set.
     * <p>
     * Mirrors {@code LocatorBar}: the low 24 bits of {@link UUID#hashCode()} with the HSB
     * brightness forced to 0.9.
     * </p>
     *
     * @param uuid the player's UUID
     * @return the colour as a {@code #rrggbb} hex string
     */
    public static String getLocatorBarColor(UUID uuid) {
        int hash = uuid.hashCode();
        float[] hsb = Color.RGBtoHSB((hash >> 16) & 0xFF, (hash >> 8) & 0xFF, hash & 0xFF, null);
        int rgb = Color.HSBtoRGB(hsb[0], hsb[1], 0.9F) & 0xFFFFFF;
        return "#%06x".formatted(rgb);
    }

    /**
     * Gets the UUID from the string.
     *
     * @param id the id string
     * @return the UUID
     */
    public static UUID getUuidFromString(String id) {
        UUID uuid;
        boolean isFullUuid = id.length() == 36;
        if (id.length() == 32 || isFullUuid) {
            try {
                uuid = isFullUuid ? UUID.fromString(id) : UUIDUtils.addDashes(id);
            } catch (IllegalArgumentException exception) {
                throw new BadRequestException("Invalid UUID provided: '%s'".formatted(id));
            }
            return uuid;
        }
        return null;
    }
}
