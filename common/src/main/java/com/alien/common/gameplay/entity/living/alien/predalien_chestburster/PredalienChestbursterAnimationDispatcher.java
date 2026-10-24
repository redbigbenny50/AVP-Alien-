package com.alien.common.gameplay.entity.living.alien.predalien_chestburster;

import com.blib.api.client.animation.v1.command.AzCommand;
import com.blib.api.client.animation.v1.command.play_behavior.AzPlayBehaviors;

public class PredalienChestbursterAnimationDispatcher {

    // setSpeed: the cocoon's grow clip slows the head track to a tenth; a track keeps its speed until told otherwise.
    private static final AzCommand<PredalienChestburster> IDLE_HEAD = AzCommand.<PredalienChestburster>idempotent()
        .setSpeed(PredalienChestbursterAnimationRefs.HEAD, 1.0)
        .play(PredalienChestbursterAnimationRefs.HEAD, PredalienChestbursterAnimationRefs.IDLE_HEAD_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienChestburster> IDLE_TAIL = AzCommand.<PredalienChestburster>builder()
        .cancel(PredalienChestbursterAnimationRefs.TAIL)
        .build();

    private static final AzCommand<PredalienChestburster> SLITHER_TAIL = AzCommand.<PredalienChestburster>idempotent()
        .play(PredalienChestbursterAnimationRefs.TAIL, PredalienChestbursterAnimationRefs.SLITHER_TAIL_ANIMATION_NAME, AzPlayBehaviors.LOOP)
        .build();

    private static final AzCommand<PredalienChestburster> IDLE = AzCommand.compose(IDLE_HEAD, IDLE_TAIL);

    private static final AzCommand<PredalienChestburster> SLOW_SLITHER = AzCommand.compose(IDLE_HEAD, SLITHER_TAIL);

    private final PredalienChestburster predalienChestburster;

    public PredalienChestbursterAnimationDispatcher(PredalienChestburster predalienChestburster) {
        this.predalienChestburster = predalienChestburster;
    }

    public void idle() {
        IDLE.dispatchForEntity(predalienChestburster);
    }

    public void slowSlither() {
        SLOW_SLITHER.dispatchForEntity(predalienChestburster);
    }
}
