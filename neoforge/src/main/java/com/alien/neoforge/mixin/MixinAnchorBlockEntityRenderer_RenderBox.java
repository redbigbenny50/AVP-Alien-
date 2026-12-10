package com.alien.neoforge.mixin;

import com.alien.client.render.block.AnchorBlockEntityRenderer;
import net.minecraft.world.level.block.entity.BlockEntity;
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
     * Merged into the renderer (not an @Overwrite: the class doesn't declare it). It takes the erased
     * {@link BlockEntity} parameter because NeoForge calls the interface method by that signature, and a mixin gets no
     * bridge method: with the anchor's own type it was never called, and the chain was still culled.
     */
    public AABB getRenderBoundingBox(BlockEntity blockEntity) {
        return AABB.INFINITE;
    }
}
