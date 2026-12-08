package com.alien.client.animation.entity.cocoon;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterAnimationRefs;
import com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon;
import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

/**
 * The chestburster cocoon's clips ({@link ChestbursterCocoon}), shared by the chestburster, its royal and the predalien
 * chestburster. All play on the head track with the tail track cancelled so the slither cannot pull the tail out.
 * {@code cocoon.grow} runs at a tenth speed; BLib keeps a track's speed until told otherwise, so the others reset it.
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
