package xyz.mcutils.backend.common.renderer.impl.skin;

import xyz.mcutils.backend.common.ImageUtils;
import xyz.mcutils.backend.common.RendererUtils;
import xyz.mcutils.backend.common.renderer.RenderOptions;
import xyz.mcutils.backend.common.renderer.SkinRenderer;
import xyz.mcutils.backend.common.renderer.texture.PlayerModelCoordinates;
import xyz.mcutils.backend.model.domain.skin.Skin;
import xyz.mcutils.backend.service.SkinService;

import java.awt.*;
import java.awt.image.BufferedImage;

/**
 * Shared scaffold for flat (2D) full-body skin renderers.
 * Subclasses supply a {@link PartLayout} that selects the correct texture coordinates
 * and leg-column positions for their side (front or back).
 */
public abstract class AbstractFlatBodyRenderer extends SkinRenderer {
    private static final int LOGICAL_W = 16;
    private static final int LOGICAL_H = 32;

    /**
     * Describes which texture coordinates and leg x-positions to use for a given side. Arms are
     * named by the output column they fill, because the camera decides which model arm lands there.
     *
     * @param head           head texture coordinate
     * @param body           body texture coordinate
     * @param screenLeftArm  arm texture drawn in the left output column
     * @param screenRightArm arm texture drawn in the right output column
     * @param leftLeg        left-leg texture coordinate
     * @param leftLegX       left-leg output column (in logical pixels)
     * @param rightLeg       right-leg texture coordinate
     * @param rightLegX      right-leg output column (in logical pixels)
     */
    protected record PartLayout(
            PlayerModelCoordinates.Skin head,
            PlayerModelCoordinates.Skin body,
            PlayerModelCoordinates.Skin screenLeftArm,
            PlayerModelCoordinates.Skin screenRightArm,
            PlayerModelCoordinates.Skin leftLeg,
            int leftLegX,
            PlayerModelCoordinates.Skin rightLeg,
            int rightLegX
    ) {}

    protected abstract PartLayout getLayout();

    @Override
    public BufferedImage render(Skin skin, int size, RenderOptions options) {
        byte[] skinBytes = SkinService.INSTANCE.getSkinTexture(skin.getTextureId(), skin.getRawTextureUrl(), true);
        BufferedImage skinImage = ImageUtils.decodeImage(skinBytes);
        boolean slim = skin.getModel() == Skin.Model.SLIM;
        boolean overlays = options.renderOverlays();

        return compose(skinImage, slim, overlays, size);
    }

    /**
     * Lays out the head, body, arms and legs from a decoded skin texture. Split out of
     * {@link #render} so the placement can be checked against a synthetic skin without a skin service.
     *
     * @param skinImage the decoded 64-wide skin texture
     * @param slim      whether the arms use the 3px slim width
     * @param overlays  whether second-layer overlays are drawn over each part
     * @param size      output height in pixels
     * @return the composed body image
     */
    public BufferedImage compose(BufferedImage skinImage, boolean slim, boolean overlays, int size) {
        double scale = (double) size / LOGICAL_H;
        int outW = Math.max(1, (int) (LOGICAL_W * scale));
        int outH = Math.max(1, size);
        BufferedImage out = new BufferedImage(outW, outH, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();

        // Arms sit flush against the 8px body: the left column ends at x=4, the right one starts at x=12.
        int screenLeftArmX = slim ? 1 : 0;
        int screenRightArmX = 12;
        int armW = slim ? 3 : 4;
        PartLayout layout = getLayout();

        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(4, scale),        RendererUtils.scaleLogicalCoord(0, scale),  RendererUtils.scaleLogical(8, scale),    RendererUtils.scaleLogical(8, scale),    layout.head(),     slim, overlays);
        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(4, scale),        RendererUtils.scaleLogicalCoord(8, scale),  RendererUtils.scaleLogical(8, scale),    RendererUtils.scaleLogical(12, scale),   layout.body(),     slim, overlays);
        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(screenLeftArmX, scale),  RendererUtils.scaleLogicalCoord(8, scale), RendererUtils.scaleLogical(armW, scale), RendererUtils.scaleLogical(12, scale), layout.screenLeftArm(),  slim, overlays);
        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(screenRightArmX, scale), RendererUtils.scaleLogicalCoord(8, scale), RendererUtils.scaleLogical(armW, scale), RendererUtils.scaleLogical(12, scale), layout.screenRightArm(), slim, overlays);
        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(layout.leftLegX(),  scale), RendererUtils.scaleLogicalCoord(20, scale), RendererUtils.scaleLogical(4, scale), RendererUtils.scaleLogical(12, scale), layout.leftLeg(),  slim, overlays);
        drawVanillaPart(g, skinImage, RendererUtils.scaleLogicalCoord(layout.rightLegX(), scale), RendererUtils.scaleLogicalCoord(20, scale), RendererUtils.scaleLogical(4, scale), RendererUtils.scaleLogical(12, scale), layout.rightLeg(), slim, overlays);

        g.dispose();
        return out;
    }
}
