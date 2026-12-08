package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.founding_move;

import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.goal.Goal;

/**
 * Goal for a founding queen to stand at her hive centre. Only eligible while founding and away from the centre, and
 * like {@code IdleGoals.SATISFY_BOREDOM} it stands down while she has an attack target, so she can defend and then
 * return. Idle patrol still runs at the centre; the cheap {@code GO_TO_CENTER} cost pulls her back when she drifts.
 */
public final class FoundingMoveGoals {

    public static final Goal BE_AT_CENTER = Goal.builder("BeAtFoundingCenterGoal")
        .addPrecondition(FoundingMoveSensors.IS_FOUNDING.key(), Expressions.Boolean.isTrue())
        .addPrecondition(FoundingMoveSensors.IS_AT_CENTER.key(), Expressions.Boolean.isFalse())
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addDesiredCondition(FoundingMoveSensors.IS_AT_CENTER.key().asDerived(), Expressions.Boolean.isTrue())
        .build();

    private FoundingMoveGoals() {
        throw new UnsupportedOperationException();
    }
}
