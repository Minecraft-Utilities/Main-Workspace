package xyz.mcutils.backend.common.renderer.impl.skin.isometric;

import lombok.SneakyThrows;
import xyz.mcutils.backend.common.ImageUtils;
import xyz.mcutils.backend.common.math.Vector3;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.common.renderer.SkinRenderer;
import xyz.mcutils.backend.common.renderer.model.impl.PlayerModel;
import xyz.mcutils.backend.common.renderer.raster.Face;
import xyz.mcutils.backend.common.renderer.raster.Isometric3DRenderer;
import xyz.mcutils.backend.common.renderer.raster.Isometric3DRenderer.ViewParams;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.service.SkinService;

import java.awt.image.BufferedImage;
import java.util.List;

/**
 * Renders a head, torso and both arms bust in an isometric three-quarter view.
 * The view stays close to the front, so both arms and the face read at a glance,
 * which is the avatar look skin sites use rather than the 45-degree full-body angle.
 */
public class BustIsoRenderer extends SkinRenderer {
    public static final BustIsoRenderer INSTANCE = new BustIsoRenderer();

    /** A 20-degree turn off dead-on front, matching the near-front three-quarter bust look. */
    private static final double YAW_DEG = 200.0;
    /** Small downward camera tilt so the top of the head and shoulders show. */
    private static final double PITCH_DEG = -8.0;
    private static final double ASPECT_RATIO = 0.83;
    /** Vertical center between the waist and the top of the hat layer. */
    private static final Vector3 BUST_TARGET = new Vector3(0, 22, 0);
    private static final Vector3 BUST_EYE = new Vector3(0, 22, -45);

    @Override
    @SneakyThrows
    public BufferedImage render(Skin skin, int size, RenderOptions options) {
        byte[] skinBytes = SkinService.INSTANCE.getSkinTexture(skin.getTextureId(), skin.getRawTextureUrl(), true);
        return render(ImageUtils.decodeImage(skinBytes), skin, options.renderOverlays(), size);
    }

    /**
     * Renders the bust from an already decoded skin image.
     *
     * @param skinImage      the decoded skin texture
     * @param skin           the skin (determines slim/classic arm width)
     * @param renderOverlays whether to include the overlay layer
     * @param size           output height in pixels
     * @return the rendered image
     */
    static BufferedImage render(BufferedImage skinImage, Skin skin, boolean renderOverlays, int size) {
        List<Face> faces = PlayerModel.buildBustFaces(skin, renderOverlays);
        ViewParams view = new ViewParams(BUST_EYE, BUST_TARGET, YAW_DEG, PITCH_DEG, ASPECT_RATIO);
        return Isometric3DRenderer.INSTANCE.render(skinImage, faces, view, size);
    }
}
