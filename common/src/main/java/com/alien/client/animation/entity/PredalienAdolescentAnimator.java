package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.dismemberment.AdultXenomorphHitboxCatalog;
import com.alien.common.gameplay.entity.living.alien.adolescent.AdolescentAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class PredalienAdolescentAnimator extends AzEntityAnimator<PredalienAdolescent> {

    private static final String NAME = "predalien_adolescent";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    /**
     * The molt, wired like the normal adolescent's. Destination-keyed even with one destination, so both adolescents
     * resolve clips through the same helper. Enter-only: nothing molts into a predalien adolescent except a
     * chestburster, which does not cocoon.
     */
    private final CocoonAnimationStateTracker<PredalienAdolescent> cocoonAnimationStateTracker =
        new CocoonAnimationStateTracker<>(
            adolescent -> AdolescentAnimationRefs.moltLoopFor(
                moltFormOf(adolescent),
                AdolescentAnimationRefs.PREDALIEN_ADOLESCENT_FORMS
            ),
            adolescent -> AdolescentAnimationRefs.moltEnterFor(
                moltFormOf(adolescent),
                AdolescentAnimationRefs.PREDALIEN_ADOLESCENT_FORMS
            ),
            true
        );

    private static String moltFormOf(PredalienAdolescent predalienAdolescent) {
        // The synced path: the target type itself is server-only and always null here.
        var targetPath = predalienAdolescent.getCocoonManager().getSyncedTargetPath();

        if (targetPath == null) {
            return null;
        }

        return AdultXenomorphHitboxCatalog
            .modelForEntityPath(targetPath)
            .orElse(null);
    }

    /** The last attack id played, so each swing starts once. */
    private int previousAttackId = Integer.MIN_VALUE;

    public PredalienAdolescentAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<PredalienAdolescent> animationTrackContainer) {
        animationTrackContainer.add(
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.BODY)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.HEAD)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.LEFT_ARM)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.LEFT_LEG)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.RIGHT_ARM)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.RIGHT_LEG)
                .setTransitionLength(5)
                .build(),
            AzAnimationTrack.builder(this, AzAlienAnimationUtil.TAIL)
                .setTransitionLength(5)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(PredalienAdolescent animatable) {
        return ANIMATION;
    }

    /** BLib pose system: spring physics on the tail; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<PredalienAdolescent> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.JUVENILE);
    }

    @Override
    public void setCustomAnimations(PredalienAdolescent animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);

        // Ahead of everything: a molting adolescent is doing nothing else.
        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        runPassiveAnimations(animatable);
    }

    private void runPassiveAnimations(PredalienAdolescent predalienAdolescent) {
        var dispatcher = predalienAdolescent.getAnimationDispatcher();

        // Attacks: the server sets the synced attack type and id (JuvenileMeleeGoal, MoltFeeding). Play each new one
        // once, sized to the synced length, and let it own the body until the attack ends.
        var attackType = predalienAdolescent.attackType.get();

        if (!attackType.isNone()) {
            var attackId = predalienAdolescent.attackId.get();

            if (attackId != previousAttackId) {
                previousAttackId = attackId;

                if (attackType == PredalienAdolescent.SWIPE) {
                    dispatcher.rightClawAttack(
                        calculateAttackSpeed(predalienAdolescent, AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME)
                    );
                } else if (attackType == PredalienAdolescent.BITE) {
                    if (predalienAdolescent.isUnderWater()) {
                        dispatcher.swimBiteAttack(
                            calculateAttackSpeed(predalienAdolescent, AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME)
                        );
                    } else {
                        dispatcher.biteAttack(
                            calculateAttackSpeed(predalienAdolescent, AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME)
                        );
                    }
                }
            }
            return;
        }

        var isMovingOnGround = predalienAdolescent.isMovingHorizontally.get() && predalienAdolescent.onGround();
        Runnable animFunction;

        if (predalienAdolescent.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (predalienAdolescent.isMovingQuickly.get()) {
                animFunction = dispatcher::run;
            } else {
                animFunction = dispatcher::walk;
            }
        } else {
            animFunction = dispatcher::idle;
        }

        animFunction.run();
    }

    /** Clip length over the synced attack length, so the swing ends when the server's attack does. */
    private float calculateAttackSpeed(PredalienAdolescent predalienAdolescent, String animationName) {
        var durationInTicks = predalienAdolescent.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(predalienAdolescent, animationName);

        // A clip the loader discarded is null; never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
