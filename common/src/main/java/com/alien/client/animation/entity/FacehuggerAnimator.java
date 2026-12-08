package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.FacehuggerAnimationRefs;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class FacehuggerAnimator extends AzEntityAnimator<Facehugger> {

    private static final String NAME = "facehugger";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    public FacehuggerAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Facehugger> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, FacehuggerAnimationRefs.LEGS)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, FacehuggerAnimationRefs.LUNGS)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, FacehuggerAnimationRefs.TAIL)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(Facehugger animatable) {
        return ANIMATION;
    }

    /** Edge detection for the lunge one-shot - see runPassiveAnimations. */
    private boolean wasLunging;

    /** Spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Facehugger> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.FACEHUGGER);
        // Procedural stepping test (/avp plantedfeet on|off); weight 0 until switched on.
        com.alien.client.animation.FacehuggerPlantedFeet.register(modifiers);
    }

    @Override
    public void setCustomAnimations(Facehugger animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);

        // Spring tail; rests on its clip while attacking, netted, riding, etc.
        AzAlienTailPhysics.update(context(), animatable, false);
        com.alien.client.animation.FacehuggerPlantedFeet.update(context(), animatable);

        runPassiveAnimations(animatable);
    }

    private static boolean isClimbMoving(Facehugger facehugger) {
        var dx = facehugger.getX() - facehugger.xOld;
        var dy = facehugger.getY() - facehugger.yOld;
        var dz = facehugger.getZ() - facehugger.zOld;

        return dx * dx + dy * dy + dz * dz > 4.0E-4;
    }

    private void runPassiveAnimations(Facehugger facehugger) {
        var attachmentManager = facehugger.getAttachmentManager();
        var dispatcher = facehugger.getAnimationDispatcher();

        if ((!facehugger.isFertile.get() && !attachmentManager.isAttachedToHost()) || facehugger.isDeadOrDying()) {
            dispatcher.infertile();
            return;
        }

        if (attachmentManager.isAttachedToHost() && facehugger.isAlive()) {
            dispatcher.hug();
            return;
        }

        // LUNGE is a replay() one-shot: dispatch it once on the rising edge, not every tick. Re-dispatching restarts it
        // at frame 0, freezing the pose while the mob glides, and the return here would also skip the gait below.
        if (facehugger.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        // No crawl clips: on a wall or ceiling it runs while moving and idles while still.
        var isMovingOnGround = facehugger.blib$getSurfaceClimbState().isAttached()
            ? isClimbMoving(facehugger)
            : facehugger.isMovingHorizontally.get() && facehugger.onGround();

        if (facehugger.isUnderWater()) {
            // TODO: swim
        } else if (isMovingOnGround) {
            dispatcher.run();
        } else {
            dispatcher.idle();
        }
    }
}
