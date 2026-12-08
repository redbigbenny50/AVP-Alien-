package com.alien.client.render.layer;

import com.alien.client.render.QueenShackleAnchorCache;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/**
 * Publishes the world positions of the queen's three shackle bones every frame, so capture chains attach to the
 * animated points instead of fixed offsets. As a render layer it runs after posing, so
 * {@link AzBone#getWorldPosition()} is this frame's; matrix tracking is enabled in {@code QueenAnimator}. Hidden bones
 * are skipped.
 */
public class ShackleAnchorLayer<T> implements AzRenderLayer<UUID, T> {

    @Override
    public void preRender(AzRendererPipelineContext<UUID, T> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, T> context) {
        if (!(context.animatable() instanceof Queen queen)) {
            return;
        }
        var model = context.bakedModel();
        publish(queen.getId(), QueenShackleAnchorCache.LEFT_ARM, model.getBoneOrNull("gLeftArmShackle"));
        publish(queen.getId(), QueenShackleAnchorCache.RIGHT_ARM, model.getBoneOrNull("gRightArmShackle"));
        publish(queen.getId(), QueenShackleAnchorCache.NECK, model.getBoneOrNull("gNeckShackle"));
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, T> context, AzBone bone) {}

    private static void publish(int entityId, int boneIndex, AzBone bone) {
        if (bone == null || bone.isHidden()) {
            return;
        }
        var wp = bone.getWorldPosition();
        QueenShackleAnchorCache.put(entityId, boneIndex, new Vec3(wp.x, wp.y, wp.z));
    }
}
