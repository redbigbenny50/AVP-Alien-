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
     * match between the two files, so one dispatcher drives both.
     */
    private static final ResourceLocation ROYAL_ANIMATION = AlienResources.entityAnimationLocation(ROYAL_NAME);

    /**
     * Plays the adolescent's molt. Unlike other castes the selectors are keyed by destination: each form it can become
     * has its own enter/loop pair, read from {@code getCocoonManager().getTargetType()}. Enter-oriented, since the
     * adolescent is only ever a molt source.
     */
    private final CocoonAnimationStateTracker<Adolescent> cocoonAnimationStateTracker = new CocoonAnimationStateTracker<>(
        adolescent -> AdolescentAnimationRefs.moltLoopFor(moltFormOf(adolescent)),
        adolescent -> AdolescentAnimationRefs.moltEnterFor(moltFormOf(adolescent)),
        true
    );

    /**
     * The bare caste name of what this adolescent is turning into ("spitter" for {@code avp_alien:nether_spitter}).
     * Clips are per form, not per strain; reuses {@code modelForEntityPath}'s prefix stripping.
     */
    private static String moltFormOf(Adolescent adolescent) {
        var target = adolescent.getCocoonManager().getTargetType();

        if (target == null) {
            return null;
        }

        return AdultXenomorphHitboxCatalog
            .modelForEntityPath(net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(target).getPath())
            .orElse(null);
    }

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
}
