package xyz.mcutils.backend.model.domain.skin;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.*;
import lombok.extern.slf4j.Slf4j;
import xyz.mcutils.backend.common.renderer.PartRenderable;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.common.renderer.SkinRenderer;
import xyz.mcutils.backend.common.renderer.impl.skin.BackRenderer;
import xyz.mcutils.backend.common.renderer.impl.skin.BodyRenderer;
import xyz.mcutils.backend.common.renderer.impl.skin.FaceRenderer;
import xyz.mcutils.backend.common.renderer.impl.skin.isometric.BustIsoRenderer;
import xyz.mcutils.backend.common.renderer.impl.skin.isometric.FullBodyIsoRendererBack;
import xyz.mcutils.backend.common.renderer.impl.skin.isometric.FullBodyIsoRendererFront;
import xyz.mcutils.backend.common.renderer.impl.skin.isometric.HeadIsoRenderer;
import xyz.mcutils.backend.config.AppConfig;
import xyz.mcutils.backend.model.domain.Texture;
import xyz.mcutils.backend.model.persistence.postgres.SkinRow;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.*;

@AllArgsConstructor
@NoArgsConstructor
@Getter
@Slf4j
@EqualsAndHashCode(callSuper = false)
public class Skin extends Texture implements PartRenderable<Skin, Skin.SkinPart> {
    public static final String CDN_URL = "https://textures.minecraft.net/texture/%s";

    /**
     * The id of this skin.
     */
    private long id;

    /**
     * The number of accounts that have used this skin.
     */
    private long uniqueOwners;

    /**
     * The date this skin was first seen.
     */
    @Setter
    private Instant firstSeen;

    /**
     * The number of players currently using this skin (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long currentOwners;

    /**
     * The first player seen using this skin (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String firstSeenUsing;

    /**
     * The accounts currently using this skin (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<String> accountsSeenUsing;

    /**
     * The model for the skin
     */
    private Model model;

    /**
     * The legacy status of the skin
     */
    @Setter
    private boolean legacy;

    /**
     * The parts of the skin
     */
    @Setter
    private Map<String, String> parts;

    public Skin(long id, String textureId, Model model, long uniqueOwners, boolean legacy, Instant firstSeen) {
        this(id, textureId, model, uniqueOwners, legacy, firstSeen, true);
    }

    private Skin(long id, String textureId, Model model, long uniqueOwners, boolean legacy, Instant firstSeen,
                 boolean includeParts) {
        super(AppConfig.INSTANCE.getWebPublicUrl() + "/skins/" + id + "/texture.png", textureId,
                "https://textures.minecraft.net/texture/" + textureId);
        this.id = id;
        this.model = model;
        this.uniqueOwners = uniqueOwners;
        this.legacy = legacy;
        this.firstSeen = firstSeen;
        this.parts = includeParts ? buildParts(AppConfig.INSTANCE.getWebPublicUrl(), id) : Map.of();
    }

    private static Map<String, String> buildParts(String publicUrl, Object query) {
        Map<String, String> parts = new HashMap<>();
        for (SkinPart part : SkinPart.values()) {
            parts.put(part.name(), partUrl(publicUrl, query, part));
        }
        return parts;
    }

    /**
     * Rewrites the texture and rendered part URLs to resolve through the owning player's UUID.
     */
    public void usePlayerUrls(UUID playerId) {
        String publicUrl = AppConfig.INSTANCE.getWebPublicUrl();
        setTextureUrl(publicUrl + "/skins/" + playerId + "/texture.png");
        Map<String, String> playerParts = new HashMap<>();
        for (SkinPart part : SkinPart.values()) {
            playerParts.put(part.name(), partUrl(publicUrl, playerId, part));
        }
        this.parts = playerParts;
    }

    private static String partUrl(String publicUrl, Object query, SkinPart part) {
        return publicUrl + "/skins/" + query + "/" + part.name().toLowerCase(Locale.ROOT) + ".png";
    }

    /**
     * Human-readable filename for a rendered skin part (e.g. {@code Notch Face.png}).
     */
    public static String partFileName(String username, SkinPart part) {
        return username + " " + formatPartName(part) + ".png";
    }

    private static String formatPartName(SkinPart part) {
        String[] tokens = part.name().split("_");
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                name.append(' ');
            }
            String token = tokens[i];
            name.append(Character.toUpperCase(token.charAt(0))).append(token.substring(1).toLowerCase());
        }
        return name.toString();
    }

    @Override
    public Set<SkinPart> getSupportedParts() {
        return EnumSet.allOf(SkinPart.class);
    }

    @Override
    public BufferedImage render(SkinPart part, int size, RenderOptions options) {
        return part.getRenderer().render(this, size, options);
    }

    /**
     * The model of the skin.
     */
    public enum Model {
        DEFAULT, SLIM
    }

    @Getter
    public enum SkinPart {
        // 2D
        FACE(FaceRenderer.INSTANCE),
        BODY(BodyRenderer.INSTANCE),
        BACK(BackRenderer.INSTANCE),

        // Isometric
        HEAD_ISO(HeadIsoRenderer.INSTANCE),
        BUST_ISO(BustIsoRenderer.INSTANCE),
        FULLBODY_ISO_FRONT(FullBodyIsoRendererFront.INSTANCE),
        FULLBODY_ISO_BACK(FullBodyIsoRendererBack.INSTANCE);

        private final SkinRenderer renderer;

        SkinPart(SkinRenderer renderer) {
            this.renderer = renderer;
        }

        public boolean supportsCape() {
            return this == FULLBODY_ISO_FRONT || this == FULLBODY_ISO_BACK;
        }
    }

    public static Skin fromRow(SkinRow skinRow, long uniqueOwners) {
        return new Skin(
                skinRow.getId(),
                skinRow.getTextureId(),
                skinRow.getModel(),
                uniqueOwners,
                skinRow.isLegacy(),
                skinRow.getFirstSeen()
        );
    }

    /**
     * A skin that is only rendered or fetched as a texture, never serialized, so no owner count is read for it.
     */
    public static Skin fromRowForRender(SkinRow skinRow) {
        return new Skin(
                skinRow.getId(),
                skinRow.getTextureId(),
                skinRow.getModel(),
                0,
                skinRow.isLegacy(),
                skinRow.getFirstSeen(),
                false
        );
    }

    public static Skin fromRowForPlayer(SkinRow skinRow, UUID playerId, long uniqueOwners) {
        Skin skin = fromRow(skinRow, uniqueOwners);
        skin.usePlayerUrls(playerId);
        return skin;
    }
}
