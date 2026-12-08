package com.alien.common.gameplay.entity.living.alien.xenomorph.harbinger;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Shared launch maths for the harbinger's slam, backhand and kick. The impulse pairs were found by simulating vanilla
 * motion (horizontal drag 0.91, gravity 0.08 with 0.98 drag): 1.30 / 0.70 throws about 11.8 blocks (slam, kick) and
 * 0.95 / 0.45 about 7.2 blocks (backhand). Re-simulate before changing them; distance is very non-linear in the
 * impulse.
 */
public final class HarbingerKnockbackUtil {

    /** ~11.8 blocks. */
    public static final double FAR_THROW_HORIZONTAL = 1.3;

    public static final double FAR_THROW_VERTICAL = 0.7;

    /** ~7.2 blocks. */
    public static final double SWAT_HORIZONTAL = 0.95;

    public static final double SWAT_VERTICAL = 0.45;

    private HarbingerKnockbackUtil() {
        throw new UnsupportedOperationException();
    }

    /**
     * Launches {@code victim} directly away from {@code source} with an upward arc. Call after {@code hurt}: this
     * overwrites vanilla's own knockback so the distance is the tuned one.
     */
    public static void throwOutward(LivingEntity source, LivingEntity victim, double horizontal, double vertical) {
        var resistance = Mth.clamp(victim.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 0.0, 1.0);
        var scale = 1.0 - resistance;

        if (scale <= 0.0) {
            return;
        }

        var deltaX = victim.getX() - source.getX();
        var deltaZ = victim.getZ() - source.getZ();
        var horizontalDistance = Math.sqrt(deltaX * deltaX + deltaZ * deltaZ);

        // Standing exactly on the source: pick a random direction instead of dividing by zero.
        if (horizontalDistance < 1.0E-4) {
            var angle = source.getRandom().nextDouble() * Math.PI * 2;
            deltaX = Math.cos(angle);
            deltaZ = Math.sin(angle);
            horizontalDistance = 1.0;
        }

        launch(victim, deltaX / horizontalDistance, deltaZ / horizontalDistance, horizontal, vertical, scale);
    }

    /** Launches {@code victim} along the direction {@code source} faces, rather than radially. */
    public static void throwForward(LivingEntity source, LivingEntity victim, double horizontal, double vertical) {
        var resistance = Mth.clamp(victim.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE), 0.0, 1.0);
        var scale = 1.0 - resistance;

        if (scale <= 0.0) {
            return;
        }

        var facing = source.getViewVector(1.0F);
        var facingX = facing.x;
        var facingZ = facing.z;
        var facingLength = Math.sqrt(facingX * facingX + facingZ * facingZ);

        // Looking straight up or down: no horizontal facing, so throw radially instead.
        if (facingLength < 1.0E-4) {
            throwOutward(source, victim, horizontal, vertical);
            return;
        }

        launch(victim, facingX / facingLength, facingZ / facingLength, horizontal, vertical, scale);
    }

    private static void launch(
        LivingEntity victim,
        double directionX,
        double directionZ,
        double horizontal,
        double vertical,
        double scale
    ) {
        victim.setDeltaMovement(
            directionX * horizontal * scale,
            vertical * scale,
            directionZ * horizontal * scale
        );

        // Makes the server send the new motion to players.
        victim.hurtMarked = true;
    }
}
