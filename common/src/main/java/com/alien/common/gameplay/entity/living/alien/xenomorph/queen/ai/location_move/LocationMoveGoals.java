package com.alien.common.gameplay.entity.living.alien.xenomorph.queen.ai.location_move;

import com.blib.api.common.goap.v1.GOAPSensors;
import com.just.ai.goap.condition.expression.Expressions;
import com.just.ai.goap.goal.Goal;

/**
 * Location-phase goal: {@link #BE_AT_ANCHOR} wants a locating queen at her committed anchor. Stands down while she has
 * an attack target, like {@code FoundingMoveGoals.BE_AT_CENTER}; the phase manager keeps her protected for the whole
 * location window, so a fight only pauses the dig.
 */
public final class LocationMoveGoals {

    public static final Goal BE_AT_ANCHOR = Goal.builder("BeAtLocationAnchorGoal")
        .addPrecondition(LocationMoveSensors.IS_LOCATING.key(), Expressions.Boolean.isTrue())
        .addPrecondition(LocationMoveSensors.IS_AT_ANCHOR.key(), Expressions.Boolean.isFalse())
        .addPrecondition(GOAPSensors.HAS_ATTACK_TARGET.key(), Expressions.Boolean.isFalse())
        .addDesiredCondition(LocationMoveSensors.IS_AT_ANCHOR.key().asDerived(), Expressions.Boolean.isTrue())
        .build();

    private LocationMoveGoals() {
        throw new UnsupportedOperationException();
    }
}
