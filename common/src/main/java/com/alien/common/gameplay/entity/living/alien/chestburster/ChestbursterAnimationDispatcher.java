package com.alien.common.gameplay.entity.living.alien.chestburster;

import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

public class ChestbursterAnimationDispatcher {

    // setSpeed: the cocoon's grow clip slows the head track to a tenth and the track keeps that speed, so restore it.
    private static final AzCommand<Chestburster> IDLE_HEAD = AzCommand.<Chestburster>idempotent()
        .setSpeed(ChestbursterAnimationRefs.HEAD, 1.0)
        .play(ChestbursterAnimationRefs.HEAD, ChestbursterAnimationRefs.IDLE_HEAD_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<Chestburster> IDLE_TAIL = AzCommand.<Chestburster>builder()
        .cancel(ChestbursterAnimationRefs.TAIL)
        .build();

    private static final AzCommand<Chestburster> SLITHER_TAIL = AzCommand.<Chestburster>idempotent()
        .play(ChestbursterAnimationRefs.TAIL, ChestbursterAnimationRefs.SLITHER_TAIL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    // Must be replay(), not builder(): builder() has no dispatch mode, so the constructor throws and, as a static
    // field, takes the whole class down. IDLE_TAIL gets away with builder() because cancel() needs no mode.
    private static final AzCommand<Chestburster> BITE_HEAD = AzCommand.<Chestburster>replay()
        .play(ChestbursterAnimationRefs.HEAD, ChestbursterAnimationRefs.BITE_HEAD_ANIMATION_NAME, AzPlayBehaviors.PLAY_ONCE)
        .build();

    private static final AzCommand<Chestburster> IDLE = AzCommand.compose(IDLE_HEAD, IDLE_TAIL);

    private static final AzCommand<Chestburster> SLOW_SLITHER = AzCommand.compose(IDLE_HEAD, SLITHER_TAIL);

    private final Chestburster chestburster;

    public ChestbursterAnimationDispatcher(Chestburster chestburster) {
        this.chestburster = chestburster;
    }

    public void idle() {
        IDLE.dispatchForEntity(chestburster);
    }

    public void slowSlither() {
        SLOW_SLITHER.dispatchForEntity(chestburster);
    }

    /** Snap of the head. Nothing calls it yet: eating a spent egg or facehugger plays only a sound and particles. */
    public void biteAttack() {
        BITE_HEAD.dispatchForEntity(chestburster);
    }
}
