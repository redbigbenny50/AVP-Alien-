package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.EntityCollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Xenomorphs walk through leaves but can still stand on them, as scaffolding and powder snow do: an empty collision
 * shape unless the entity is above the block ({@link EntityCollisionContext#isAbove}). Works together with
 * {@code CrawlingManager.isTightSpace} and BLib's terrain classifier. getCollisionShape is a hot path, so the cheap tag
 * test goes first.
 */
@Mixin(BlockBehaviour.class)
public class MixinBlockBehaviour_XenomorphsIgnoreLeaves {

    @Inject(
        method = "getCollisionShape(Lnet/minecraft/world/level/block/state/BlockState;"
            + "Lnet/minecraft/world/level/BlockGetter;Lnet/minecraft/core/BlockPos;"
            + "Lnet/minecraft/world/phys/shapes/CollisionContext;)Lnet/minecraft/world/phys/shapes/VoxelShape;",
        at = @At("HEAD"), cancellable = true
    )
    private void avp_alien$xenomorphsPushThroughLeaves(
        BlockState blockState,
        BlockGetter blockGetter,
        BlockPos blockPos,
        CollisionContext collisionContext,
        CallbackInfoReturnable<VoxelShape> callbackInfoReturnable
    ) {
        if (!blockState.is(BlockTags.LEAVES)) {
            return;
        }

        if (!(collisionContext instanceof EntityCollisionContext entityCollisionContext)) {
            return;
        }

        if (!(entityCollisionContext.getEntity() instanceof Xenomorph)) {
            return;
        }

        // Above the block: keep it solid so she can stand on the canopy. Anywhere else: walk through it.
        if (entityCollisionContext.isAbove(Shapes.block(), blockPos, false)) {
            return;
        }

        callbackInfoReturnable.setReturnValue(Shapes.empty());
    }
}
