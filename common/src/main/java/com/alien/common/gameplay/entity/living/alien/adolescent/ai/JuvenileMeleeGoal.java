package com.alien.common.gameplay.entity.living.alien.adolescent.ai;

import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import net.minecraft.world.entity.ai.goal.Goal;

import java.util.EnumSet;

/**
 * Closes on the current target and swings. Deliberately not vanilla's {@code MeleeAttackGoal}, which deals damage on
 * its own timer: like the GOAP {@code MeleeAttackAction} it calls {@code runAttackAnimations()}, so the attack's
 * DamageApplicator lands the hit on the clip's contact frame and the AttackType limb requirements still apply. Juvenile
 * GOAP graphs (JuvenileGOAP) hold no melee action, so this vanilla goal is that action's twin.
 */
public class JuvenileMeleeGoal extends Goal {

    /** Extra reach, added to vanilla's squared melee reach, so it is in squared blocks. */
    private static final double REACH_PADDING = 2.0D;

    private final Xenomorph xenomorph;

    private final double speedModifier;

    private int repathCooldown;

    public JuvenileMeleeGoal(Xenomorph xenomorph, double speedModifier) {
        this.xenomorph = xenomorph;
        this.speedModifier = speedModifier;
        setFlags(EnumSet.of(Flag.MOVE, Flag.LOOK));
    }

    @Override
    public boolean canUse() {
        var target = xenomorph.getTarget();
        return target != null && target.isAlive();
    }

    @Override
    public boolean canContinueToUse() {
        return canUse();
    }

    @Override
    public void stop() {
        xenomorph.getNavigation().stop();
        repathCooldown = 0;
    }

    @Override
    public boolean requiresUpdateEveryTick() {
        return true;
    }

    @Override
    public void tick() {
        var target = xenomorph.getTarget();

        if (target == null) {
            return;
        }

        xenomorph.getLookControl().setLookAt(target, 30.0F, 30.0F);

        if (--repathCooldown <= 0) {
            repathCooldown = 10;
            xenomorph.getNavigation().moveTo(target, speedModifier);
        }

        // Already mid-swing: let the clip finish rather than restarting it, as MeleeAttackAction does.
        if (xenomorph.isAttacking()) {
            return;
        }

        var reach = xenomorph.getBbWidth() * 2.0F * xenomorph.getBbWidth() * 2.0F + target.getBbWidth() + REACH_PADDING;

        if (xenomorph.distanceToSqr(target.getX(), target.getY(), target.getZ()) <= reach) {
            xenomorph.runAttackAnimations();
        }
    }
}
