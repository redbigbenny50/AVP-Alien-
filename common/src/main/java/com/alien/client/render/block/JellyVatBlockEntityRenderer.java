package com.alien.client.render.block;

import com.alien.AlienResources;
import com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.block.AzBlockEntityRenderer;
import com.blib.api.client.render.v1.block.AzBlockEntityRendererConfig;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

/**
 * Renders a jelly vat. The whole model uses the strain's shell texture, since the wall UVs only exist there; the
 * {@code gStageN} bones are re-textured to the vat's royal, scourge or irradiated fill via per-bone overrides.
 * <p>
 * The bone overrides can't see the vat, so {@link #renderType} stores its fill in a static field first. Safe because
 * block entities render one at a time on the render thread. Only the stage bone matching the fill level is shown.
 */
public class JellyVatBlockEntityRenderer extends AzBlockEntityRenderer<JellyVatBlockEntity> {

    private static final String STAGE_BONE_PREFIX = "gStage";

    private static final ResourceLocation MODEL = AlienResources.blockGeoModelLocation("jelly_vat");

    /** The vat's shell, one per strain. The strain sits in the middle of the name, unlike the fills. */
    private static final ResourceLocation NORMAL_SHELL = AlienResources.blockTextureLocation("jelly_vat");

    private static final ResourceLocation NETHER_SHELL = AlienResources.blockTextureLocation("jelly_nether_vat");

    private static final ResourceLocation ABERRANT_SHELL = AlienResources.blockTextureLocation("jelly_aberrant_vat");

    private static final ResourceLocation IRRADIATED_SHELL =
        AlienResources.blockTextureLocation("jelly_irradiated_vat");

    private static final ResourceLocation ROYAL_FILL = AlienResources.blockTextureLocation("jelly_vat_royal_fill");

    private static final ResourceLocation SCOURGE_FILL = AlienResources.blockTextureLocation("jelly_vat_scourge_fill");

    private static final ResourceLocation IRRADIATED_FILL =
        AlienResources.blockTextureLocation("jelly_vat_irradiated_fill");

    // Set per-render (in renderType) so the bone-only overrides know which fill texture the current vat needs.
    private static ResourceLocation currentFill = ROYAL_FILL;

    public JellyVatBlockEntityRenderer() {
        super(buildConfig());
    }

    private static AzBlockEntityRendererConfig buildConfig() {
        var builder = AzBlockEntityRendererConfig.builder(
            JellyVatBlockEntityRenderer::modelLocation,
            JellyVatBlockEntityRenderer::textureLocation
        );
        builder.setBoneTextureOverrideProvider(JellyVatBlockEntityRenderer::boneTexture);
        builder.setBoneRenderTypeOverrideProvider(JellyVatBlockEntityRenderer::boneRenderType);
        builder.setBoneVisibilityFilter(JellyVatBlockEntityRenderer::shouldHideBone);
        builder.setRenderType(JellyVatBlockEntityRenderer::renderType);
        return builder.build();
    }

    private static ResourceLocation modelLocation(JellyVatBlockEntity vat) {
        return MODEL;
    }

    /** Whole-model base texture = this vat's strain shell, so the walls and veins match the hive. */
    private static ResourceLocation textureLocation(JellyVatBlockEntity vat) {
        return shellFor(vat);
    }

    /**
     * Shell by strain, fill by jelly type: two independent axes, so e.g. a nether hive's scourge vat gets the nether
     * shell with the scourge fill. Read straight off the vat so it doesn't depend on when BLib calls
     * {@link #renderType}.
     */
    private static ResourceLocation shellFor(JellyVatBlockEntity vat) {
        return switch (vat.getStrain()) {
            case NORMAL -> NORMAL_SHELL;
            case NETHER -> NETHER_SHELL;
            case ABERRANT -> ABERRANT_SHELL;
            case IRRADIATED -> IRRADIATED_SHELL;
        };
    }

    /**
     * Base render type on this vat's strain shell (cutout so it draws). Also captures its fill texture into
     * {@link #currentFill} for the bone overrides, since BLib calls this per-vat before processing bones.
     */
    private static RenderType renderType(JellyVatBlockEntity vat) {
        currentFill = switch (vat.getJellyType()) {
            case SCOURGE -> SCOURGE_FILL;
            case IRRADIATED -> IRRADIATED_FILL;
            case ROYAL -> ROYAL_FILL;
        };
        return RenderType.entityCutoutNoCull(shellFor(vat));
    }

    /** Stage bones use the current vat's fill texture; other bones fall through (null) to the base vat texture. */
    private static ResourceLocation boneTexture(AzBone bone) {
        if (bone.getName().startsWith(STAGE_BONE_PREFIX)) {
            return currentFill;
        }
        return null;
    }

    /** Stage bones draw under the current fill render type; other bones fall through (null) to the base render type. */
    private static RenderType boneRenderType(AzBone bone) {
        if (bone.getName().startsWith(STAGE_BONE_PREFIX)) {
            return RenderType.entityCutoutNoCull(currentFill);
        }
        return null;
    }

    /** Show only the stage bone matching the current fill level; hide the rest. Non-stage bones always shown. */
    private static boolean shouldHideBone(AzBone bone, JellyVatBlockEntity vat) {
        String name = bone.getName();
        if (!name.startsWith(STAGE_BONE_PREFIX)) {
            return false;
        }
        return parseStage(name) != vat.getFillLevel();
    }

    private static int parseStage(String boneName) {
        try {
            return Integer.parseInt(boneName.substring(STAGE_BONE_PREFIX.length()));
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}
