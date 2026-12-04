package xyz.mcutils.backend.model.domain.server;

import lombok.NonNull;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import xyz.mcutils.backend.common.color.ColorUtils;
import xyz.mcutils.backend.config.AppConfig;

import java.util.Arrays;

/**
 * @param raw     The motd lines in MiniMessage format
 * @param clean   The clean motd lines
 * @param html    The html motd lines
 * @param preview The URL to the server preview image.
 */
public record MOTD(String[] raw, String[] clean, String[] html, String preview) {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character(LegacyComponentSerializer.SECTION_CHAR).hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    /**
     * Create a new MOTD from a legacy (section sign) colored string.
     *
     * @param legacy the legacy motd string
     * @return the new motd
     */
    @NonNull
    public static MOTD create(@NonNull String hostname, @NonNull Platform platform, @NonNull String legacy) {
        return create(hostname, platform, LEGACY.deserialize(legacy));
    }

    /**
     * Create a new MOTD from a component. MiniMessage is produced straight from the component so
     * nothing is lost to a legacy round trip; legacy is only used for the clean view.
     *
     * @param component the motd component
     * @return the new motd
     */
    @NonNull
    public static MOTD create(@NonNull String hostname, @NonNull Platform platform, @NonNull Component component) {
        String[] legacyLines = LEGACY.serialize(component).split("\n");
        return new MOTD(
                MiniMessage.miniMessage().serialize(component).split("\n"),
                Arrays.stream(legacyLines).map(ColorUtils::stripColor).toArray(String[]::new),
                ColorUtils.toHTML(component),
                AppConfig.INSTANCE.getWebPublicUrl() + "/servers/%s/%s/preview.png".formatted(platform.name().toLowerCase(), hostname));
    }
}
