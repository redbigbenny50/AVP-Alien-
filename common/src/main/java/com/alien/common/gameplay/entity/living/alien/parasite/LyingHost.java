package com.alien.common.gameplay.entity.living.alien.parasite;

import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.phys.Vec3;

/**
 * Nov 14 - where the face is on a host that is lying down: asleep in a bed, or bound to an avp_predator sacrificial
 * altar (it lays its victims out through the vanilla sleeping pose). [stated] "placement of facehuggers on sacrificial
 * altar worshippers needs to be adjusted face huggers not on the face when they land".
 * <p>
 * A lying host's position is not its head. Its hitbox shrinks to the 0.2-block sleeping box, and its body is drawn on
 * its back from that point, so a hugger riding it the normal way (on top of the hitbox) and placed with the standing
 * head profile ended up at the victim's feet. The body layout below is read from vanilla's LivingEntityRenderer and
 * BLib's AzEntityModelRenderer, which agree:
 * <ul>
 * <li>in a bed, the body is drawn shifted (standing eye height - 0.1) toward the foot of the bed and turned by the
 * bed's direction;</li>
 * <li>with no bed (an altar), unshifted and turned by the body yaw;</li>
 * <li>a turn of {@code t} lays the head along (-cos t, 0, sin t), face up.</li>
 * </ul>
 * Used by the facehugger renderer (where it draws) and by MixinEntity_LyingHostRider (where its hitbox sits).
 */
public final class LyingHost {

    private LyingHost() {
        throw new UnsupportedOperationException();
    }

    /**
     * Whether this host is lying down.
     *
     * @param host the host
     * @return true if it is in the sleeping pose
     */
    public static boolean isLyingDown(LivingEntity host) {
        return host.hasPose(Pose.SLEEPING);
    }

    /**
     * The turn both renderers give a sleeper in a bed facing this way.
     *
     * @param bed the bed's direction
     * @return the turn in degrees
     */
    public static float sleepTurn(Direction bed) {
        return switch (bed) {
            case SOUTH -> 90.0F;
            case NORTH -> 270.0F;
            case EAST -> 180.0F;
            default -> 0.0F;
        };
    }

    /**
     * Where the face of a lying host is, at the height of its face: its eye point along the body, raised by most of the
     * half-width (the face of a body on its back looks up).
     *
     * @param host a lying host
     * @return the point in the world
     */
    public static Vec3 facePoint(LivingEntity host) {
        var standing = host.getDimensions(Pose.STANDING);
        var eye = host.getEyeHeight(Pose.STANDING);
        var bed = host.getBedOrientation();
        var x = host.getX();
        var z = host.getZ();
        float turn;

        if (bed != null) {
            var shift = eye - 0.1F;
            x -= bed.getStepX() * shift;
            z -= bed.getStepZ() * shift;
            turn = sleepTurn(bed);
        } else {
            turn = host.yBodyRot;
        }

        var radians = turn * Mth.DEG_TO_RAD;
        return new Vec3(
            x - Mth.cos(radians) * eye,
            host.getY() + standing.width() * 0.4D,
            z + Mth.sin(radians) * eye
        );
    }
}
