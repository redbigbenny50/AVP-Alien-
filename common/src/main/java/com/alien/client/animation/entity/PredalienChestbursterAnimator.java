package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.common.gameplay.entity.living.alien.predalien_chestburster.PredalienChestburster;
import com.alien.common.gameplay.entity.living.alien.predalien_chestburster.PredalienChestbursterAnimationRefs;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class PredalienChestbursterAnimator extends AzEntityAnimator<PredalienChestburster> {

    private static final String NAME = "predalien_chestburster";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    public PredalienChestbursterAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<PredalienChestburster> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, PredalienChestbursterAnimationRefs.HEAD)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, PredalienChestbursterAnimationRefs.TAIL)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(PredalienChestburster animatable) {
        return ANIMATION;
    }

    /** BLib pose system (Oct 31) - spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<PredalienChestburster> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.CHESTBURSTER);
    }

    @Override
    public void setCustomAnimations(PredalienChestburster animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);

        // [stated] Oct 19 - the chestburster cocoon replaces the adolescent: while cocooning it plays the cocoon
        // clips instead of its idle / slither, and does not turn its head to look at things.
        var posedByClip = com.alien.client.animation.entity.cocoon.ChestbursterCocoonAnimations.run(animatable, partialTicks);

        // BLib pose system (Oct 31) - spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(PredalienChestburster chestburster) {
        var dispatcher = chestburster.getAnimationDispatcher();
        var isMovingOnGround = chestburster.isMovingHorizontally.get() && chestburster.onGround();
        Runnable animFunction;

        // if (isUnderWater()) {
        // // TODO: idle swim
        // animFunction = dispatcher::swim;
        // } else

        if (isMovingOnGround) {
            animFunction = dispatcher::slowSlither;
        } else {
            animFunction = dispatcher::idle;
        }

        animFunction.run();
    }
}
