package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;

/**
 * Sends a resolved party's members home; the single implementation behind the surface, biomass-hunt, host-hunt and
 * attack party resolutions. Members on egg or host duty are not banked: they stay in the world as ordinary members with
 * their party membership cleared (other hive jobs skip anything still in a party), and are moved to the vent only if a
 * vent is given and they are outside the hive.
 */
public final class PartyReturn {

    private PartyReturn() {
        throw new UnsupportedOperationException();
    }

    /**
     * Returns every member and the unspawned remainder of {@code party} to {@code location}.
     *
     * @param dutyHomeVent where a member still carrying an egg or a host is moved to, or null to leave it where it is
     * @return the block position of the last live member seen, or null if none was loaded
     */
    public static @Nullable BlockPos returnHome(
        ServerLevel level,
        HiveLocation location,
        HiveParty party,
        @Nullable BlockPos dutyHomeVent
    ) {
        BlockPos lastKnownPos = null;

        for (var entry : new ArrayList<>(party.materializedMembers().entrySet())) {
            var entity = level.getEntity(entry.getKey());
            party.untrackMaterializedMember(entry.getKey());

            // Not loaded. Members that unload mid-party are virtualised and untracked by
            // HiveIdentityReserveUnloadHandler, and deaths are untracked too, so an id still listed here is still saved
            // in its chunk (a server stop, or an unload the handler refused). It comes back when that chunk loads, as a
            // member of this hive (every party member joins the hive that sent it), so it is only untracked here.
            // Banking it as well made it twice.
            if (entity == null) {
                continue;
            }

            if (!entity.isAlive()) {
                continue;
            }

            lastKnownPos = entity.blockPosition();

            if (entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien) {
                alien.clearPartyMembership();
            }

            if (isOnDuty(entity)) {
                // A carrier already inside the hive stays where it is instead of being moved out to the vent. So does
                // one whose vent chunk is unloaded: teleporting there would drop it into a chunk nobody ticks.
                if (
                    dutyHomeVent != null && !isInsideHive(location, entity)
                        && level.hasChunk(dutyHomeVent.getX() >> 4, dutyHomeVent.getZ() >> 4)
                ) {
                    // Onto the clear spot at the vent's mouth, not into the vent block; falls back to just above the
                    // vent.
                    var mouth = com.alien.common.gameplay.hive.vent.HiveVents.emergencePosNear(entity.level(), dutyHomeVent);
                    var landing = mouth != null ? mouth : dutyHomeVent.above();
                    entity.teleportTo(landing.getX() + 0.5, landing.getY(), landing.getZ() + 0.5);
                }

                continue;
            }

            if (com.alien.common.gameplay.hive.location.HiveCaptives.mustStayInWorld(entity)) {
                continue; // frozen, netted or captured: released from the party, left where it is
            }
            location.localReserves().addReturningMember(entry.getValue(), 1);
            entity.discard();
        }

        for (var type : new ArrayList<>(party.composition().getAvailableEntityTypes())) {
            var count = party.composition().getCount(type);

            if (count <= 0) {
                continue;
            }

            location.localReserves().addReturningMember(type, count);
            party.composition().add(type, -count);
        }

        return lastKnownPos;
    }

    /** {@return whether this member is standing in the hive's built interior} */
    private static boolean isInsideHive(HiveLocation location, net.minecraft.world.entity.Entity entity) {
        return entity instanceof net.minecraft.world.entity.LivingEntity living
            && com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.InteriorSweepDuty.isInsideHive(location, living);
    }

    /**
     * Carrying an egg or a captured host. EggDutyGuard covers passengers in the egg or host tags; the HostCaptureTask
     * check also catches a captive the capture rules took in, so it isn't left on the ground still restrained.
     */
    private static boolean isOnDuty(net.minecraft.world.entity.Entity entity) {
        return EggDutyGuard.isOnEggDuty(entity)
            || entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien
                && HostCaptureTask.isCarryingHost(alien);
    }
}
