package com.alien.neoforge.mixin;

import com.alien.client.render.block.AnchorBlockEntityRenderer;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Stops NeoForge frustum-culling an anchor whose chain reaches off screen. Vanilla renders global block entities
 * ({@code shouldRenderOffScreen}) without a frustum test, but NeoForge still tests {@code getRenderBoundingBox}, which
 * defaults to the anchor's own block, so the chain vanished with it. That method only exists on NeoForge's
 * {@code IBlockEntityRendererExtension}, hence a loader mixin. {@link AABB#INFINITE} is NeoForge's documented "visible
 * everywhere"; an unbound anchor draws nothing anyway.
 */
@Mixin(AnchorBlockEntityRenderer.class)
public class MixinAnchorBlockEntityRenderer_RenderBox {

    /**
     * Merged into the renderer (not an @Overwrite: the class doesn't declare it). It takes precedence over the
     * interface default like a normal override.
     */
    public AABB getRenderBoundingBox(AnchorBlockEntity blockEntity) {
        return AABB.INFINITE;
    }
}
