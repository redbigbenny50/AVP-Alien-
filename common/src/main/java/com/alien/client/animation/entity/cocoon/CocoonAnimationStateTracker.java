package com.alien.client.animation.entity.cocoon;

import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.util.AzAlienAnimationUtil;
import com.alien.compatibility.avp_predator.PredatorNetProxy;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

import java.util.function.Function;

public class CocoonAnimationStateTracker<T extends Xenomorph> {

    /**
     * The shared molt clip (an entity wrapping itself up). Emerging plays it backwards; there is no shared emerge clip.
     */
    private static final String MOLT_ANIMATION_NAME = "molt.enter";

    private static final String COCOON_LOOP_ANIMATION_NAME = "molting";

    /** The shared in-cocoon loop name, for castes with a custom emerge but the ordinary loop (the spitter). */
    public static String defaultLoopAnimationName() {
        return COCOON_LOOP_ANIMATION_NAME;
    }

    private static final int TRANSITION_ANIMATION_TICKS = 20;

    /** Picks the in-cocoon loop per entity. Defaults to {@code molting}; the queen picks a source-specific loop. */
    private final Function<T, String> loopAnimationSelector;

    /**
     * Picks the emerge clip per entity. The default constructor passes {@code molt.enter}, played reversed; the queen
     * picks {@code emerge.prae} / {@code emerge.crusher}.
     */
    private final Function<T, String> emergeAnimationSelector;

    /**
     * Which way round the authored clip runs. Enter-oriented clips play forwards to cocoon and backwards to emerge;
     * emerge-oriented ones (the queen's) the reverse. Getting this wrong runs the whole molt backwards.
     */
    private final boolean clipIsEnterOriented;

    /**
     * A separately authored enter clip, for castes that ship both halves (the praetorian). Null otherwise. When set,
     * both clips play forwards and {@code clipIsEnterOriented} doesn't matter.
     */
    private final Function<T, String> enterAnimationSelector;

    private int previousAnimationId = Integer.MIN_VALUE;

    private CocoonState previousState = CocoonState.NONE;

    private int transitionAnimationStartTick = Integer.MIN_VALUE;

    /** Whether the in-cocoon loop has already been started for the current cocooning, so it isn't re-sent per frame. */
    private boolean loopStarted = false;

    /** Whether the last run saw the entity in a capture net. */
    private boolean nettedPrevious = false;

    /** Tick until which the post-net emerge owns the body track. */
    private int emergeOwnsBodyUntil = Integer.MIN_VALUE;

    /** Default: the shared {@code molt.enter} / {@code molting} pair, authored enter-first. */
    public CocoonAnimationStateTracker() {
        this(xenomorph -> COCOON_LOOP_ANIMATION_NAME, xenomorph -> MOLT_ANIMATION_NAME, true);
    }

    /** Custom clips authored emerge-first (the queen's {@code emerge.prae} / {@code emerge.crusher}). */
    public CocoonAnimationStateTracker(
        Function<T, String> loopAnimationSelector,
        Function<T, String> emergeAnimationSelector
    ) {
        this(loopAnimationSelector, emergeAnimationSelector, false);
    }

    public CocoonAnimationStateTracker(
        Function<T, String> loopAnimationSelector,
        Function<T, String> emergeAnimationSelector,
        boolean clipIsEnterOriented
    ) {
        this(loopAnimationSelector, emergeAnimationSelector, clipIsEnterOriented, null);
    }

    /** Both halves authored: each plays forwards in its own state, with no reversal. */
    public CocoonAnimationStateTracker(
        Function<T, String> loopAnimationSelector,
        Function<T, String> emergeAnimationSelector,
        Function<T, String> enterAnimationSelector
    ) {
        this(loopAnimationSelector, emergeAnimationSelector, true, enterAnimationSelector);
    }

    private CocoonAnimationStateTracker(
        Function<T, String> loopAnimationSelector,
        Function<T, String> emergeAnimationSelector,
        boolean clipIsEnterOriented,
        Function<T, String> enterAnimationSelector
    ) {
        this.loopAnimationSelector = loopAnimationSelector;
        this.emergeAnimationSelector = emergeAnimationSelector;
        this.clipIsEnterOriented = clipIsEnterOriented;
        this.enterAnimationSelector = enterAnimationSelector;
    }

    public boolean run(T xenomorph) {
        var state = xenomorph.getCocoonManager().getState();
        var animationId = xenomorph.getCocoonManager().getAnimationId();

        // A netted (or resonator-asleep) xenomorph that isn't cocooning plays the same enter, loop, emerge sequence.
        // Real cocooning always wins: any state but NONE/PENDING skips this.
        if (state == CocoonState.NONE || state == CocoonState.PENDING) {
            var netted = PredatorNetProxy.isNetted(xenomorph) || xenomorph.isResonanceAsleep();

            if (netted) {
                if (!nettedPrevious) {
                    playEnter(xenomorph);
                    transitionAnimationStartTick = xenomorph.tickCount;
                    loopStarted = false;
                    nettedPrevious = true;
                } else if (!loopStarted && hasTransitionAnimationFinished(xenomorph)) {
                    playLoop(xenomorph);
                    loopStarted = true;
                }

                previousState = state;

                return true;
            }

            if (nettedPrevious) {
                // Freed: the escape is the cocoon's emerge, and it keeps the track until it has had time to play.
                nettedPrevious = false;
                loopStarted = false;
                playEmerge(xenomorph);
                emergeOwnsBodyUntil = xenomorph.tickCount + TRANSITION_ANIMATION_TICKS;
            }

            if (xenomorph.tickCount < emergeOwnsBodyUntil) {
                previousState = state;

                return true;
            }
        }

        return switch (state) {
            case NONE, PENDING -> {
                previousState = state;
                loopStarted = false;
                yield false;
            }
            case SOURCE_COCOONING -> {
                if (previousState != state || previousAnimationId != animationId) {
                    playEnter(xenomorph);
                    transitionAnimationStartTick = xenomorph.tickCount;
                    previousAnimationId = animationId;
                    loopStarted = false;
                } else if (!loopStarted && hasTransitionAnimationFinished(xenomorph)) {
                    // Start the loop once, not every render frame.
                    playLoop(xenomorph);
                    loopStarted = true;
                }

                previousState = state;
                yield true;
            }
            case DESTINATION_COCOONING -> {
                // Only on a real state change: run() is called every render frame, and re-dispatching built a new
                // command (and logged a lookup failure for missing clips) each frame.
                if (previousState != state || previousAnimationId != animationId) {
                    playLoop(xenomorph);
                    loopStarted = true;
                }
                previousState = state;
                previousAnimationId = animationId;
                yield true;
            }
            case EMERGING -> {
                if (previousState != state || previousAnimationId != animationId) {
                    playEmerge(xenomorph);
                    transitionAnimationStartTick = xenomorph.tickCount;
                    previousAnimationId = animationId;
                }

                previousState = state;
                yield true;
            }
        };
    }

    private boolean hasTransitionAnimationFinished(Xenomorph xenomorph) {
        return xenomorph.tickCount - transitionAnimationStartTick >= TRANSITION_ANIMATION_TICKS;
    }

    /** Cocooning in: forwards for an enter-authored clip, backwards for an emerge-authored one. */
    private void playEnter(T xenomorph) {
        // Both halves authored: play the real enter clip forwards and never reverse anything.
        if (enterAnimationSelector != null) {
            AzCommand.<Xenomorph>replay()
                .play(AzAlienAnimationUtil.BODY, enterAnimationSelector.apply(xenomorph), AzPlayBehaviors.PLAY_ONCE)
                .build()
                .dispatchForEntity(xenomorph);
            return;
        }

        playOnce(xenomorph, emergeAnimationSelector.apply(xenomorph), !clipIsEnterOriented);
    }

    private void playLoop(T xenomorph) {
        AzCommand.<Xenomorph>idempotent()
            .play(AzAlienAnimationUtil.BODY, loopAnimationSelector.apply(xenomorph), AzPlayBehaviors.LOOP)
            .build()
            .dispatchForEntity(xenomorph);
    }

    /** Emerging: the mirror of {@link #playEnter}. */
    private void playEmerge(T xenomorph) {
        playOnce(xenomorph, emergeAnimationSelector.apply(xenomorph), enterAnimationSelector == null && clipIsEnterOriented);
    }

    /**
     * Plays one clip, reversed if asked. The reverse is set on this clip only, and the track is reset to forwards:
     * reversing the whole track made every later clip (walk, run, attacks) play backwards for the mob's life.
     */
    private static void playOnce(Xenomorph xenomorph, String clip, boolean reversed) {
        AzCommand.<Xenomorph>replay()
            .setReverseAnimation(AzAlienAnimationUtil.BODY, false)
            .playSequence(
                AzAlienAnimationUtil.BODY,
                sequence -> sequence.queue(
                    clip,
                    properties -> properties.withPlayBehavior(AzPlayBehaviors.PLAY_ONCE).withShouldReverse(reversed)
                )
            )
            .build()
            .dispatchForEntity(xenomorph);
    }
}
