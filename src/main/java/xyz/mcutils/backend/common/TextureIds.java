package xyz.mcutils.backend.common;

import lombok.experimental.UtilityClass;

import java.math.BigInteger;
import java.util.Arrays;

/**
 * Converts texture ids between the lowercase hex strings the domain uses and the fixed 32 byte
 * form stored in the database.
 *
 * <p>Mojang texture ids are SHA-256 hashes rendered via {@link BigInteger}, so leading zero
 * digits are dropped and the string length varies. Padding to 64 digits before decoding keeps the
 * conversion lossless, and trimming leading zeros on the way back reproduces the original string.
 */
@UtilityClass
public class TextureIds {
    private static final int BYTE_LENGTH = 32;

    /**
     * @return the 32 byte value, or null when {@code textureId} is null
     * @throws IllegalArgumentException when the id is not hex or does not fit in 32 bytes
     */
    public static byte[] toBytes(String textureId) {
        if (textureId == null) {
            return null;
        }
        byte[] magnitude = new BigInteger(textureId, 16).toByteArray();
        if (magnitude.length > BYTE_LENGTH + 1 || (magnitude.length == BYTE_LENGTH + 1 && magnitude[0] != 0)) {
            throw new IllegalArgumentException("Texture id '%s' does not fit in %d bytes".formatted(textureId, BYTE_LENGTH));
        }
        byte[] bytes = new byte[BYTE_LENGTH];
        int copied = Math.min(magnitude.length, BYTE_LENGTH);
        System.arraycopy(magnitude, magnitude.length - copied, bytes, BYTE_LENGTH - copied, copied);
        return bytes;
    }

    /**
     * @return the lowercase hex string without leading zeros, or null when {@code bytes} is null
     */
    public static String fromBytes(byte[] bytes) {
        if (bytes == null) {
            return null;
        }
        return new BigInteger(1, Arrays.copyOf(bytes, bytes.length)).toString(16);
    }
}
