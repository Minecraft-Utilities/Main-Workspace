package xyz.mcutils.backend.common.renderer.impl.server;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import lombok.extern.slf4j.Slf4j;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.Style;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.springframework.stereotype.Component;
import xyz.mcutils.backend.Main;
import xyz.mcutils.backend.common.ETags;
import xyz.mcutils.backend.common.Fonts;
import xyz.mcutils.backend.common.GraphicsUtils;
import xyz.mcutils.backend.common.ImageUtils;
import xyz.mcutils.backend.common.MinecraftColor;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.common.renderer.Renderer;
import xyz.mcutils.backend.config.CacheProperties;
import xyz.mcutils.backend.model.domain.server.MinecraftServer;
import xyz.mcutils.backend.model.domain.server.Players;
import xyz.mcutils.backend.service.ServerService;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
public class ServerPreviewRenderer extends Renderer<MinecraftServer> {

    private static final int SCALE = 3;
    private static final int PADDING = 5;
    public static final int ROW_WIDTH = (305 * SCALE) + (PADDING * 2);
    private static final int ROW_HEIGHT = (32 * SCALE) + (PADDING * 2);
    private static final int ICON_SIZE = 32 * SCALE;
    private static final int ICON_TEXT_GAP = 3 * SCALE;
    private static final int STATUS_ICON_WIDTH = 10 * SCALE;
    private static final int STATUS_ICON_HEIGHT = 8 * SCALE;
    private static final int RIGHT_SPACING = 5 * SCALE;

    private static BufferedImage SERVER_BACKGROUND;
    private static BufferedImage PING_ICON;
    private static BufferedImage PING_ICON_SCALED;

    static {
        try {
            SERVER_BACKGROUND = ImageIO.read(new ByteArrayInputStream(Objects.requireNonNull(Main.class.getResourceAsStream("/icons/server_background.png")).readAllBytes()));
            PING_ICON = ImageIO.read(new ByteArrayInputStream(Objects.requireNonNull(Main.class.getResourceAsStream("/icons/ping.png")).readAllBytes()));
            PING_ICON_SCALED = ImageUtils.resize(PING_ICON, SCALE);
        } catch (Exception exception) {
            log.error("Failed to load server preview assets", exception);
        }
    }

    private final Cache<String, BufferedImage> faviconCache;

    public ServerPreviewRenderer(CacheProperties cacheProperties) {
        // Caffeine evicts on an executor; run it inline so a zero-sized cache (master switch off) never
        // serves an entry on the very next read.
        this.faviconCache = Caffeine.newBuilder()
                .executor(Runnable::run)
                .maximumSize(cacheProperties.limit(256))
                .expireAfterAccess(10, TimeUnit.MINUTES)
                .build();
    }

    @Override
    public BufferedImage render(MinecraftServer server, int size, RenderOptions options) {
        return resize(renderCanonical(server), size);
    }

    /**
     * Scales a canonical preview to the requested width.
     *
     * @param canonical the image from {@link #renderCanonical(MinecraftServer)}
     * @param size      the target width in pixels
     * @return the scaled image, the canonical one when the width already matches
     */
    public static BufferedImage resize(BufferedImage canonical, int size) {
        if (size == canonical.getWidth()) {
            return canonical;
        }
        return ImageUtils.resize(ImageUtils.toIntArgb(canonical), (double) size / canonical.getWidth());
    }

    /**
     * Builds the ETag of a preview. It must list every input {@link #renderCanonical(MinecraftServer)}
     * reads, plus the requested size, or changed artwork would keep its previous ETag.
     *
     * @param server        the server to build the ETag for
     * @param faviconBase64 the base64 icon the server is drawn with
     * @param size          the requested preview width
     * @return the quoted strong ETag
     */
    public String etag(MinecraftServer server, String faviconBase64, int size) {
        return ETags.of(server.getHostname(), server.getPort(), server.getMotd().raw(),
                server.getPlayers().online(), server.getPlayers().max(), faviconBase64, size);
    }

    /**
     * Draws the preview at its native {@value #ROW_WIDTH}px width, independent of any requested size.
     *
     * @param server the server to draw
     * @return the canonical preview
     */
    public BufferedImage renderCanonical(MinecraftServer server) {
        BufferedImage texture = new BufferedImage(ROW_WIDTH, ROW_HEIGHT, BufferedImage.TYPE_INT_ARGB);
        BufferedImage favicon = getServerFavicon(server);

        Graphics2D graphics = texture.createGraphics();

        // Draw the background
        for (int backgroundX = 0; backgroundX < ROW_WIDTH + SERVER_BACKGROUND.getWidth(); backgroundX += SERVER_BACKGROUND.getWidth()) {
            for (int backgroundY = 0; backgroundY < ROW_HEIGHT + SERVER_BACKGROUND.getHeight(); backgroundY += SERVER_BACKGROUND.getHeight()) {
                graphics.drawImage(SERVER_BACKGROUND, backgroundX, backgroundY, null);
            }
        }
        graphics.setColor(new Color(0, 0, 0, 80));
        graphics.fillRect(0, 0, ROW_WIDTH, ROW_HEIGHT);

        int textX = PADDING + ICON_SIZE + ICON_TEXT_GAP;
        int fontAscent = Fonts.MINECRAFT.ascent();

        // Favicon
        BufferedImage faviconScaled = ImageUtils.resize(favicon, (double) ICON_SIZE / favicon.getWidth());
        graphics.drawImage(faviconScaled, PADDING, PADDING, ICON_SIZE, ICON_SIZE, null);

        // Hostname
        graphics.setColor(MinecraftColor.WHITE.toAwtColor());
        GraphicsUtils.drawStringWithStyle(graphics, Fonts.MINECRAFT, server.getHostname(), textX, PADDING + SCALE + fontAscent * SCALE, true, false, false, false, false, SCALE);

        // MOTD
        int motdLine1Top = PADDING + (12 * SCALE);
        int motdLine2Top = PADDING + (21 * SCALE);
        String[] rawMotd = server.getMotd().raw();
        if (rawMotd != null && rawMotd.length > 0) {
            drawMotdLine(graphics, rawMotd[0], textX, motdLine1Top + fontAscent * SCALE);
            if (rawMotd.length > 1) {
                drawMotdLine(graphics, rawMotd[1], textX, motdLine2Top + fontAscent * SCALE);
            }
        }

        // Status area: ping icon at right, status text (player count) to its left
        int statusIconX = ROW_WIDTH - STATUS_ICON_WIDTH - RIGHT_SPACING;
        graphics.drawImage(PING_ICON_SCALED, statusIconX, PADDING, STATUS_ICON_WIDTH, STATUS_ICON_HEIGHT, null);

        // Player count
        Players players = server.getPlayers();
        String playersOnline = players.online() + "";
        String playersMax = players.max() + "";
        int onlineWidth = GraphicsUtils.stringWidthAtScale(Fonts.MINECRAFT, playersOnline, SCALE) + GraphicsUtils.stringWidthAtScale(Fonts.MINECRAFT, "/", SCALE) + GraphicsUtils.stringWidthAtScale(Fonts.MINECRAFT, playersMax, SCALE);
        int statusTextX = statusIconX - onlineWidth - RIGHT_SPACING;
        int statusTextY = PADDING + SCALE + fontAscent * SCALE;

        graphics.setColor(MinecraftColor.GRAY.toAwtColor());
        statusTextX = GraphicsUtils.drawStringWithStyle(graphics, Fonts.MINECRAFT, playersOnline, statusTextX, statusTextY, true, false, false, false, false, SCALE);
        graphics.setColor(MinecraftColor.DARK_GRAY.toAwtColor());
        statusTextX = GraphicsUtils.drawStringWithStyle(graphics, Fonts.MINECRAFT, "/", statusTextX, statusTextY, true, false, false, false, false, SCALE);
        graphics.setColor(MinecraftColor.GRAY.toAwtColor());
        GraphicsUtils.drawStringWithStyle(graphics, Fonts.MINECRAFT, playersMax, statusTextX, statusTextY, true, false, false, false, false, SCALE);

        graphics.dispose();
        return texture;
    }

    private void drawMotdLine(Graphics2D graphics, String miniMessage, int x, int y) {
        drawMotdComponent(graphics, MiniMessage.miniMessage().deserialize(miniMessage), Style.empty(), new int[]{x}, y);
    }

    private void drawMotdComponent(Graphics2D graphics, net.kyori.adventure.text.Component component, Style inherited, int[] drawX, int y) {
        Style style = component.style().merge(inherited, Style.Merge.Strategy.IF_ABSENT_ON_TARGET);
        if (component instanceof TextComponent text && !text.content().isEmpty()) {
            TextColor color = style.color();
            graphics.setColor(color == null ? MinecraftColor.GRAY.toAwtColor() : new Color(color.value()));
            // ┃ (U+2503) → ASCII pipe so it uses the font's | glyph
            drawX[0] = GraphicsUtils.drawStringWithStyle(graphics, Fonts.MINECRAFT, text.content().replace('\u2503', '|'), drawX[0], y, true,
                    style.decoration(TextDecoration.BOLD) == TextDecoration.State.TRUE,
                    style.decoration(TextDecoration.ITALIC) == TextDecoration.State.TRUE,
                    style.decoration(TextDecoration.UNDERLINED) == TextDecoration.State.TRUE,
                    style.decoration(TextDecoration.STRIKETHROUGH) == TextDecoration.State.TRUE, SCALE);
        }
        for (net.kyori.adventure.text.Component child : component.children()) {
            drawMotdComponent(graphics, child, style, drawX, y);
        }
    }

    /**
     * Get the favicon of a server.
     *
     * @param server the server to get the favicon of
     * @return the server favicon
     */
    public BufferedImage getServerFavicon(MinecraftServer server) {
        // Favicons repeat across every render of the same server; decoding is the expensive part.
        return this.faviconCache.get(ServerService.faviconBase64(server), ImageUtils::base64ToImage);
    }
}