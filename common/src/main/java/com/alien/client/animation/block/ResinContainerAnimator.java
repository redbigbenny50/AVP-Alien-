package com.alien.client.animation.block;

import com.alien.common.gameplay.block.entity.container.ResinContainerAnimationRefs;
import com.alien.common.gameplay.block.entity.container.ResinContainerBlockEntity;
import com.blib.api.client.animation.v1.animator.AzAnimatorConfig;
import com.blib.api.client.animation.v1.animator.AzBlockAnimator;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;
import com.blib.api.client.animation.v1.track.AzAnimationTrack;
import com.blib.api.client.animation.v1.track.AzAnimationTrackContainer;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.NotNull;

/**
 * Drives the container's ribs: closed, opening, open, closing.
 * <p>
 * The transitions are one-shots, so they fire only when the open state flips (re-dispatching restarts them at frame 0),
 * then hold the track for the clip's length. The first observation just settles into the resting loop, so a container
 * loaded with someone inside doesn't play the opening clip.
 */
public class ResinContainerAnimator extends AzBlockAnimator<ResinContainerBlockEntity> {

    private static final ResourceLocation ANIMATION =
        ResourceLocation.fromNamespaceAndPath("avp_alien", "animations/block/resin_container.animation.json");

    private static final AzCommand<ResinContainerBlockEntity> OPENING = AzCommand
        .<ResinContainerBlockEntity>replay()
        .play(ResinContainerAnimationRefs.BODY, ResinContainerAnimationRefs.OPENING, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<ResinContainerBlockEntity> OPEN = AzCommand
        .<ResinContainerBlockEntity>idempotent()
        .play(ResinContainerAnimationRefs.BODY, ResinContainerAnimationRefs.OPEN, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<ResinContainerBlockEntity> CLOSING = AzCommand
        .<ResinContainerBlockEntity>replay()
        .play(ResinContainerAnimationRefs.BODY, ResinContainerAnimationRefs.CLOSING, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<ResinContainerBlockEntity> CLOSED = AzCommand
        .<ResinContainerBlockEntity>idempotent()
        .play(ResinContainerAnimationRefs.BODY, ResinContainerAnimationRefs.CLOSED, AzPlayBehaviors.LOOP)
        .build();

    private Boolean previousOpen;

    private int transitionHoldTicks;

    public ResinContainerAnimator() {
        super(AzAnimatorConfig.defaultConfig());
    }

    @Override
    public void registerTracks(AzAnimationTrackContainer<ResinContainerBlockEntity> trackContainer) {
        trackContainer.add(
            AzAnimationTrack.builder(this, ResinContainerAnimationRefs.BODY)
                .setTransitionLength(3)
                .build()
        );
    }

    @Override
    public @NotNull ResourceLocation getAnimationLocation(ResinContainerBlockEntity animatable) {
        return ANIMATION;
    }

    private final com.alien.client.animation.AnimationTickGate tickGate = new com.alien.client.animation.AnimationTickGate();

    @Override
    public void setCustomAnimations(ResinContainerBlockEntity container, float partialTicks) {
        super.setCustomAnimations(container, partialTicks);
        // Counters below count game ticks, not frames (see AnimationTickGate).
        tickGate.update(container.getLevel());

        var open = container.isOpen();

        if (previousOpen == null) {
            // Loaded from disk, or seen for the first time: settle into the resting pose without a transition.
            previousOpen = open;
            (open ? OPEN : CLOSED).dispatchForBlockEntity(container);
            return;
        }

        if (transitionHoldTicks > 0) {
            transitionHoldTicks -= tickGate.step();
            return;
        }

        if (previousOpen != open) {
            previousOpen = open;
            (open ? OPENING : CLOSING).dispatchForBlockEntity(container);
            transitionHoldTicks = ResinContainerAnimationRefs.TRANSITION_TICKS;
            return;
        }

        (open ? OPEN : CLOSED).dispatchForBlockEntity(container);
    }
}
