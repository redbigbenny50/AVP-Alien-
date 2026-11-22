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

    /** BLib pose system (Oct 31) - spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Facehugger> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.FACEHUGGER);
        // Nov 10 - procedural stepping test (/avp plantedfeet on|off); weight 0 until switched on.
        com.alien.client.animation.FacehuggerPlantedFeet.register(modifiers);
    }

    @Override
    public void setCustomAnimations(Facehugger animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);

        // BLib pose system (Oct 31) - spring tail; rests on its clip while attacking, netted, riding, etc.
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

        // ⭐⭐ THE LUNGE IS A ONE-SHOT AND MUST BE DISPATCHED ONCE, NOT EVERY TICK.
        //
        // ⚠⚠ LUNGE is an AzCommand.replay() - re-dispatching RESTARTS it from frame 0. Sending it on every tick of
        // the lunge state pinned the body to the opening frame for the whole leap, so the mob slid along in a
        // FROZEN POSE. [stated] "it seems to start but it just glides without moving its limbs." It also RETURNS,
        // so the gait below never ran either - which is why walk and idle looked missing entirely while run and
        // crawl (reached in other states) were fine.
        //
        // ⚠ Same trap as the jump clips: edge-detect the flip, then let the clip own the track for its length.
        if (facehugger.isLunging.get()) {
            if (!wasLunging) {
                dispatcher.lunge();
                wasLunging = true;
            }
            return;
        }

        wasLunging = false;

        // Nov 9 - no crawl clips: on a wall or ceiling it runs while moving and idles while still.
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
