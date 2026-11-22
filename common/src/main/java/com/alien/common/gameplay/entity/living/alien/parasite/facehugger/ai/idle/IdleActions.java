package com.alien.common.gameplay.entity.living.alien.parasite.facehugger.ai.idle;

import com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger;
import com.blib.api.common.goap.v1.GOAPSensors;
import com.blib.api.common.goap.v1.action.ActionMasks;
import com.blib.api.common.goap.v1.action.BLibAction;
import com.blib.api.common.goap.v1.action.impl.NeoWanderAction;
import com.just.ai.goap.action.Action;
import com.just.ai.goap.condition.expression.Expressions;

public class IdleActions {

    public static final Action<Facehugger> WANDER = BLibAction.<Facehugger>builder("WanderAction")
        .addMasks(ActionMasks.MOVE)
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addPrecondition(IdleSensors.IS_BORED.key(), Expressions.Boolean.isTrue())
        .addEffect(IdleSensors.IS_BORED.key().asDerived(), false)
        .withPerformCallback(
            context -> NeoWanderAction.perform(
                context,
                10,
                7,
                0.5,
                ctx -> ctx.getActor().getData().resetTicksUntilBored()
            )
        )
        .withFinishCallback(NeoWanderAction::onFinish)
        .build();

    private IdleActions() {
        throw new UnsupportedOperationException();
    }
}
