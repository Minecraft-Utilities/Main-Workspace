package xyz.mcutils.backend.model.domain.server;

import lombok.NonNull;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import xyz.mcutils.backend.common.color.ColorUtils;
import xyz.mcutils.backend.config.AppConfig;

import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;

import java.util.ArrayList;
import java.util.List;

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
        List<Component> lines = splitLines(component);
        return new MOTD(
                lines.stream().map(MiniMessage.miniMessage()::serialize).toArray(String[]::new),
                lines.stream().map(line -> ColorUtils.stripColor(LEGACY.serialize(line))).toArray(String[]::new),
                ColorUtils.toHTML(component),
                AppConfig.INSTANCE.getWebPublicUrl() + "/servers/%s/%s/preview.png".formatted(platform.name().toLowerCase(), hostname));
    }

    /**
     * Splits a component on newlines into self-contained lines. Styles are pushed down onto each
     * piece first, so a style that spans a newline is reopened on the next line instead of leaving
     * an unbalanced tag when the serialized form is cut apart.
     */
    private static List<Component> splitLines(Component component) {
        List<List<Component>> lines = new ArrayList<>();
        lines.add(new ArrayList<>());
        collect(component, Style.empty(), lines);
        return lines.stream().<Component>map(parts -> Component.textOfChildren(parts.toArray(new Component[0]))).toList();
    }

    private static void collect(Component component, Style inherited, List<List<Component>> lines) {
        Style style = component.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text) {
            String[] parts = text.content().split("\n", -1);
            for (int i = 0; i < parts.length; i++) {
                if (i > 0) {
                    lines.add(new ArrayList<>());
                }
                if (!parts[i].isEmpty()) {
                    lines.getLast().add(Component.text(parts[i], style));
                }
            }
        } else {
            lines.getLast().add(component.style(style).children(List.of()));
        }
        for (Component child : component.children()) {
            collect(child, style, lines);
        }
    }
}
