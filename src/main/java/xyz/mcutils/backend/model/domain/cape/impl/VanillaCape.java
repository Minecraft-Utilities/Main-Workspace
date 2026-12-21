package xyz.mcutils.backend.model.domain.cape.impl;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;
import lombok.extern.slf4j.Slf4j;
import xyz.mcutils.backend.common.EnumUtils;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.common.renderer.Renderer;
import xyz.mcutils.backend.common.renderer.impl.cape.VanillaCapeIsoRenderer;
import xyz.mcutils.backend.common.renderer.impl.cape.VanillaCapeRenderer;
import xyz.mcutils.backend.config.AppConfig;
import xyz.mcutils.backend.model.domain.cape.Cape;
import xyz.mcutils.backend.model.persistence.postgres.CapeRow;

import java.awt.image.BufferedImage;
import java.time.Instant;
import java.util.*;

@Getter
@Slf4j
@NoArgsConstructor
public class VanillaCape extends Cape<VanillaCape.Part> {
    private static final String CDN_URL = "https://textures.minecraft.net/texture/%s";

    /**
     * The id of this cape.
     */
    private long id;

    /**
     * The accounts currently owning this cape (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private List<String> accountsSeenOwning;

    /**
     * The number of players currently wearing this cape (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Long currentOwners;

    /**
     * The first player seen using this cape (only set on detail responses).
     */
    @Setter
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String firstSeenUsing;

    /**
     * The name of this cape.
     */
    @Nullable
    private String name;

    /**
     * The number of accounts that have this cape owned.
     */
    private long uniqueOwners;

    /**
     * The date this cape was first seen.
     */
    @Setter
    private Instant firstSeen;

    public VanillaCape(long id, String name, String textureId, long uniqueOwners, Instant firstSeen) {
        this(id, name, textureId, uniqueOwners, firstSeen, buildParts(id));
    }

    private VanillaCape(long id, String name, String textureId, long uniqueOwners, Instant firstSeen,
                        Map<String, String> parts) {
        super(textureId, "https://textures.minecraft.net/texture/" + textureId,
                AppConfig.INSTANCE.getWebPublicUrl() + "/capes/" + id + "/texture.png", parts);
        this.id = id;
        this.name = name;
        this.uniqueOwners = uniqueOwners;
        this.firstSeen = firstSeen;
    }

    /**
     * Builds the parts map (render type name -> URL) for this cape id.
     */
    public static Map<String, String> buildParts(long capeId) {
        Map<String, String> parts = new HashMap<>();
        String base = AppConfig.INSTANCE.getWebPublicUrl() + "/capes/" + capeId;
        for (Part p : Part.values()) {
            parts.put(p.name(), base + "/" + p.name().toLowerCase(Locale.ROOT) + ".png");
        }
        return parts;
    }

    private static Map<String, String> buildPlayerParts(UUID playerId) {
        Map<String, String> parts = new HashMap<>();
        String base = AppConfig.INSTANCE.getWebPublicUrl() + "/capes/" + playerId;
        for (Part p : Part.values()) {
            parts.put(p.name(), base + "/" + p.name().toLowerCase(Locale.ROOT) + ".png");
        }
        return parts;
    }

    @Override
    public Set<Part> getSupportedParts() {
        return EnumSet.of(Part.FRONT, Part.ISO);
    }

    @Override
    public Part fromPartName(String name) {
        return EnumUtils.getEnumConstant(Part.class, name);
    }

    @Override
    public BufferedImage render(Part part, int size, RenderOptions options) {
        return part.getRenderer().render(this, size, options);
    }

    @Getter
    public enum Part {
        FRONT(VanillaCapeRenderer.INSTANCE),
        ISO(VanillaCapeIsoRenderer.INSTANCE);

        private final Renderer<VanillaCape> renderer;

        Part(Renderer<VanillaCape> renderer) {
            this.renderer = renderer;
        }
    }

    public static VanillaCape fromRowForPlayer(CapeRow capeRow, UUID playerId, long uniqueOwners) {
        VanillaCape cape = new VanillaCape(
                capeRow.getId(),
                capeRow.getName(),
                capeRow.getTextureId(),
                uniqueOwners,
                capeRow.getFirstSeen(),
                buildPlayerParts(playerId)
        );
        cape.setTextureUrl(AppConfig.INSTANCE.getWebPublicUrl() + "/capes/" + playerId + "/texture.png");
        return cape;
    }

    /**
     * A cape that is only rendered or fetched as a texture, never serialized, so no owner count is read for it.
     */
    public static VanillaCape fromRowForRender(CapeRow capeRow) {
        return new VanillaCape(
                capeRow.getId(),
                capeRow.getName(),
                capeRow.getTextureId(),
                0,
                capeRow.getFirstSeen(),
                Map.of()
        );
    }

    public static VanillaCape fromRow(CapeRow capeRow, long uniqueOwners) {
        return new VanillaCape(
                capeRow.getId(),
                capeRow.getName(),
                capeRow.getTextureId(),
                uniqueOwners,
                capeRow.getFirstSeen()
        );
    }
}
