package xyz.mcutils.backend.common;

import com.google.common.hash.Hashing;
import lombok.experimental.UtilityClass;
import xyz.mcutils.backend.Constants;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Builds strong ETags for responses whose content comes from the renderers.
 */
@UtilityClass
public class ETags {
    /**
     * Builds a strong ETag for the given parts. The current renderer version is always part of the
     * input, so a renderer change produces new ETags for unchanged content.
     *
     * @param parts the values identifying the representation, hashed in order; array values are hashed
     *              by content rather than by identity, and nulls are hashed as "null"
     * @return a quoted strong ETag, for example {@code "3f7c1a9e0b2d4c6a8e5f7b9d1c3a5e70"}
     */
    public static String of(Object... parts) {
        String input = Constants.RENDERER_VERSION + Arrays.deepToString(parts);
        return '"' + Hashing.sha256().hashString(input, StandardCharsets.UTF_8).toString().substring(0, 32) + '"';
    }
}
