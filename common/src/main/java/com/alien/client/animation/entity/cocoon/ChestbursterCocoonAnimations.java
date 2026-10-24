package com.alien.client.animation.entity.cocoon;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * The chestburster cocoon's clips ({@link ChestbursterCocoon}), shared by the chestburster (and its royal) and the
 * predalien chestburster - every one of their animation files carries the same three clips.
 * <p>
 * All three play on the HEAD track with the tail track cancelled, so the slither can never pull the tail out of the
 * cocoon. The track's speed is part of each command: {@code cocoon.grow} runs at a tenth ([stated] "slowed to 10%"),
 * and BLib keeps a track's speed until it is told otherwise, so the others set it back to normal.
 * </p>
 */
public final class ChestbursterCocoonAnimations {

    private static final String START = "cocoon.start";

    private static final String GROW = "cocoon.grow";

    private static final String PULSE = "cocoon.pulse.loop";

    private static final AzCommand<Alien> COCOON_START = AzCommand.<Alien>idempotent()
        .cancel(ChestbursterAnimationRefs.TAIL)
        .setSpeed(ChestbursterAnimationRefs.HEAD, 1.0)
        .play(ChestbursterAnimationRefs.HEAD, START, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<Alien> COCOON_GROW = AzCommand.<Alien>idempotent()
        .cancel(ChestbursterAnimationRefs.TAIL)
        .setSpeed(ChestbursterAnimationRefs.HEAD, ChestbursterCocoon.GROW_SPEED)
        .play(ChestbursterAnimationRefs.HEAD, GROW, AzPlayBehaviors.HOLD_ON_LAST_FRAME)
        .build();

    private static final AzCommand<Alien> COCOON_PULSE = AzCommand.<Alien>idempotent()
        .cancel(ChestbursterAnimationRefs.TAIL)
        .setSpeed(ChestbursterAnimationRefs.HEAD, 1.0)
        .play(ChestbursterAnimationRefs.HEAD, PULSE, AzPlayBehaviors.LOOP)
        .build();

    private ChestbursterCocoonAnimations() {}

    /**
     * Plays the stage of the cocoon {@code ticks} in. Returns false when the chestburster is not cocooning, so the
     * caller runs its normal idle / slither instead.
     */
    public static <T extends Alien & ChestbursterCocoon.Holder> boolean run(T chestburster, float partialTick) {
        var clock = chestburster.getCocoonClock();

        if (!clock.isCocooning()) {
            return false;
        }

        var ticks = clock.ticks(partialTick);

        if (ticks < ChestbursterCocoon.START_TICKS) {
            COCOON_START.dispatchForEntity(chestburster);
        } else if (ticks < ChestbursterCocoon.FORMED_TICKS) {
            COCOON_GROW.dispatchForEntity(chestburster);
        } else {
            COCOON_PULSE.dispatchForEntity(chestburster);
        }

        return true;
    }
}
