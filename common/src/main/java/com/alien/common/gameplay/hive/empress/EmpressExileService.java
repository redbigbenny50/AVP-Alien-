package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;

/**
 * Sends a fallen empress into exile instead of letting her hive take her with it. She gives up the crown at once (so a
 * successor can be elected after the cooldown) and her ovipositor for good, keeping only a stripped remnant and her
 * royal guard. The remnant stays alive but {@link HiveLocation#isExiled()} removes it from every lineage count. Not
 * used for nukes, which kill her outright; exile is for hives lost by evacuation or decay.
 */
public final class EmpressExileService {

    private EmpressExileService() {}

    /** The castes that stay. Everything else leaves, is lost, or was already drained into the evacuation convoy. */
    public static boolean isRoyalGuard(EntityType<?> type) {
        return type.is(AlienEntityTypeTags.PRAETORIANS)
            || type.is(AlienEntityTypeTags.CRUSHERS)
            || type.is(AlienEntityTypeTags.PREDALIENS);
    }

    /** Whether this location is the seat of a living empress - i.e. whether losing it should exile her. */
    public static boolean isEmpressSeat(HiveLocation location, LineageFactionData lineage) {
        var empressId = lineage.empressId();
        return empressId != null && empressId.equals(location.founderId());
    }

    /**
     * Turns {@code location} into an exiled remnant. Returns false if it was not her seat, in which case the caller
     * carries on (normally deleting the location).
     *
     * @param keptGuardReserves whether the caller already left only the guard castes in local reserves (migration does;
     *                          decay doesn't, so the rest is stripped here)
     */
    public static boolean exile(
        ServerLevel level,
        HiveLocation location,
        LineageFactionData lineage,
        boolean keptGuardReserves
    ) {
        if (location.isExiled() || !isEmpressSeat(location, lineage)) {
            return false;
        }

        var empressId = lineage.empressId();

        if (!keptGuardReserves) {
            stripToGuard(location);
        }
        location.setBiomass(0);
        location.setExiled(true);

        // The crown goes now, not when she dies; the cooldown is all that stands before her replacement.
        lineage.setEmpressId(null);
        lineage.setPendingEmpressSeatId(null);

        var server = level.getServer();
        if (server != null) {
            var cooldown = HiveLocationRegistry.INSTANCE.config().empressCrowningCooldownTicks();
            lineage.setEmpressCooldownUntilTick(server.overworld().getGameTime() + cooldown);
        }
        lineage.markDirty();

        // Take the ovipositor now if she is loaded; otherwise EmpressOvipositorManager latches it from the location
        // flag
        // the first time she ticks here.
        if (empressId != null && level.getEntity(empressId) instanceof Empress empress) {
            empress.exile();
        }

        Alien.LOGGER.info(
            "Hive: empress EXILED at {} (lineage {}) - crown surrendered, remnant left with its royal guard",
            location.id(),
            lineage.factionId()
        );

        return true;
    }

    /** Drops every reserve that is not royal guard. */
    private static void stripToGuard(HiveLocation location) {
        var reserves = location.localReserves();
        for (var type : java.util.List.copyOf(reserves.underlying().getAvailableEntityTypes())) {
            if (isRoyalGuard(type)) {
                continue;
            }
            var count = reserves.getCount(type);
            if (count > 0) {
                reserves.underlying().add(type, -count);
            }
        }
    }
}
