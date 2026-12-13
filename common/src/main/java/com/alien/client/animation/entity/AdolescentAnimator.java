package com.alien.client.animation.entity;

import com.alien.AlienResources;
import com.alien.client.animation.AzAlienTailPhysics;
import com.alien.client.animation.entity.cocoon.CocoonAnimationStateTracker;
import com.alien.common.gameplay.entity.dismemberment.AdultXenomorphHitboxCatalog;
import com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent;
import com.alien.common.gameplay.entity.living.alien.adolescent.AdolescentAnimationRefs;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.common.util.AzAlienHeadAnimationUtil;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzEntityAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseModifierRegistry;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import com.blib.api.client.model.v1.AzBakedModel;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

public class AdolescentAnimator extends AzEntityAnimator<Adolescent> {

    private static final String NAME = "adolescent";

    private static final ResourceLocation ANIMATION = AlienResources.entityAnimationLocation(NAME);

    private static final String ROYAL_NAME = "royal_adolescent";

    /**
     * The royal adolescent is the same entity and renderer with its own texture, geo and animation file. Clip names
     * match between the two files except the molt clips (the royal file has only praetorian/crusher), so one dispatcher
     * drives both.
     */
    private static final ResourceLocation ROYAL_ANIMATION = AlienResources.entityAnimationLocation(ROYAL_NAME);

    /**
     * Plays the adolescent's molt. Unlike other castes the selectors are keyed by destination: each form it can become
     * has its own enter/loop pair, read from {@code getCocoonManager().getSyncedTargetPath()}. Enter-oriented, since
     * the adolescent is only ever a molt source.
     */
    private final CocoonAnimationStateTracker<Adolescent> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        adolescent -> AdolescentAnimationRefs.moltLoopFor(moltFormOf(adolescent), moltFormsOf(adolescent)),
        adolescent -> AdolescentAnimationRefs.moltEnterFor(moltFormOf(adolescent), moltFormsOf(adolescent)),
        true
    );

    /** The forms the adolescent's own animation file has clips for (the royal one has only praetorian/crusher). */
    private static java.util.List<String> moltFormsOf(Adolescent adolescent) {
        return adolescent.isRoyal()
            ? AdolescentAnimationRefs.ROYAL_ADOLESCENT_FORMS
            : AdolescentAnimationRefs.ADOLESCENT_FORMS;
    }

    /**
     * The bare caste name of what this adolescent is turning into ("spitter" for {@code avp_alien:nether_spitter}).
     * Clips are per form, not per strain; reuses {@code modelForEntityPath}'s prefix stripping.
     */
    private static String moltFormOf(Adolescent adolescent) {
        // The synced path: the target type itself is server-only and always null here.
        var targetPath = adolescent.getCocoonManager().getSyncedTargetPath();

        if (targetPath == null) {
            return null;
        }

        return AdultXenomorphHitboxCatalog
            .modelForEntityPath(targetPath)
            .orElse(null);
    }

    /** The last attack id played, so each swing starts once. */
    private int previousAttackId = Integer.MIN_VALUE;

    public AdolescentAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<Adolescent> animationTrackContainer) {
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
    public @NotNull ResourceLocation getAnimationLocation(Adolescent animatable) {
        return animatable.isRoyal() ? ROYAL_ANIMATION : ANIMATION;
    }

    /** Spring physics on the tail via the BLib pose system; see {@link AzAlienTailPhysics}. */
    @Override
    protected void registerPoseModifiers(AzPoseModifierRegistry<Adolescent> modifiers) {
        AzAlienTailPhysics.register(modifiers, AzAlienTailPhysics.Profile.JUVENILE);
    }

    @Override
    public void setCustomAnimations(Adolescent animatable, float partialTicks) {
        super.setCustomAnimations(animatable, partialTicks);

        // Ahead of everything: a molting adolescent is doing nothing else.
        var posedByClip = cocoonAnimationStateTracker.run(animatable);

        // Spring tail; rests on its clip while posedByClip, attacking, netted, etc.
        AzAlienTailPhysics.update(context(), animatable, posedByClip);

        if (posedByClip) {
            return;
        }

        AzAlienHeadAnimationUtil.applyHeadLookFromBindPose(animatable, context(), partialTicks, "gNeck");

        // TODO: belongs in rendering, not animation.
        showDorsalTubes(animatable);

        runPassiveAnimations(animatable);
    }

    // TODO: belongs in rendering, not animation.
    private void showDorsalTubes(Adolescent entity) {
        var bakedModel = context().boneCache().getBakedModel();
        hideDorsalTube(entity, bakedModel, "gLeftUpperDorsalTubeNub");
        hideDorsalTube(entity, bakedModel, "gRightUpperDorsalTubeNub");
        hideDorsalTube(entity, bakedModel, "gLeftLowerDorsalTubeNub");
        hideDorsalTube(entity, bakedModel, "gRightLowerDorsalTubeNub");
    }

    // TODO: belongs in rendering, not animation.
    private static void hideDorsalTube(Adolescent entity, AzBakedModel bakedModel, String dorsalTubeBoneName) {
        var dorsalTubeNub = bakedModel.getBoneOrNull(dorsalTubeBoneName);

        if (dorsalTubeNub != null) {
            dorsalTubeNub.setHidden(!entity.hasDorsalTubes.get());
        }
    }

    private void runPassiveAnimations(Adolescent adolescent) {
        var dispatcher = adolescent.getAnimationDispatcher();

        // Attacks: the server sets the synced attack type and id (JuvenileMeleeGoal, MoltFeeding). Play each new one
        // once, sized to the synced length, and let it own the body until the attack ends.
        var attackType = adolescent.attackType.get();

        if (!attackType.isNone()) {
            var attackId = adolescent.attackId.get();

            if (attackId != previousAttackId) {
                previousAttackId = attackId;

                if (attackType == Adolescent.SWIPE) {
                    dispatcher.rightClawAttack(calculateAttackSpeed(adolescent, AdolescentAnimationRefs.ATTACK_SWIPE_ANIMATION_NAME));
                } else if (attackType == Adolescent.BITE) {
                    if (adolescent.isUnderWater()) {
                        dispatcher.swimBiteAttack(
                            calculateAttackSpeed(adolescent, AdolescentAnimationRefs.SWIM_ATTACK_BITE_ANIMATION_NAME)
                        );
                    } else {
                        dispatcher.biteAttack(calculateAttackSpeed(adolescent, AdolescentAnimationRefs.ATTACK_BITE_ANIMATION_NAME));
                    }
                }
            }
            return;
        }

        var isMovingOnGround = adolescent.isMovingHorizontally.get() && adolescent.onGround();
        Runnable animFunction;

        if (adolescent.isUnderWater()) {
            // TODO: idle swim
            animFunction = dispatcher::swim;
        } else if (isMovingOnGround) {
            if (adolescent.isMovingQuickly.get()) {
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
    private float calculateAttackSpeed(Adolescent adolescent, String animationName) {
        var durationInTicks = adolescent.attackDurationInTicks.get();

        if (durationInTicks <= 0) {
            return 1.0f;
        }

        var animation = getAnimation(adolescent, animationName);

        // A clip the loader discarded is null; never NPE the render thread.
        if (animation == null) {
            return 1.0f;
        }

        return (float) (animation.length() / durationInTicks);
    }
}
