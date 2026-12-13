package com.alien.common.gameplay.hive.party;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HostChamberSlots;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.model.alien.FreeMob;
import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.jetbrains.annotations.Nullable;

/**
 * Capture primitives for the host hunt: grab a host, carry it, and hand it off into the host chamber at a vent. The AI
 * that walks the drone lives in {@code CaptureHostAction} / {@code DeliverHostAction}, since movement must be a GOAP
 * action holding the MOVE mask. Mobs don't resist; players use the struggle bar ({@code HostStruggle}).
 */
public final class HostCaptureTask {

    private HostCaptureTask() {}

    /** True if this alien is currently carrying a captured host. */
    public static boolean isCarryingHost(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        return carriedHost(alien) != null;
    }

    /**
     * The host an alien is physically carrying, or null. Excludes the royals' eggsacks (Mobs that aren't Aliens), which
     * would otherwise count as captives and be dropped on any hit by the rescue rule. Excluded by entity type.
     */
    public static @Nullable LivingEntity carriedHost(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        for (var passenger : alien.getPassengers()) {
            if (
                passenger instanceof LivingEntity living
                    && !(living instanceof com.alien.common.gameplay.entity.living.alien.Alien)
                    && !isCarriedProp(living)
            ) {
                return living;
            }
        }
        return null;
    }

    /** Mod-owned things that ride an alien without being its captive. */
    private static boolean isCarriedProp(LivingEntity passenger) {
        // Both royals' eggsacks: queen and empress.
        return passenger.getType() == com.alien.common.registry.init.AlienEntityTypes.OVIPOSITOR.get()
            || passenger.getType() == com.alien.common.registry.init.AlienEntityTypes.EMPRESS_OVIPOSITOR.get();
    }

    /**
     * Whether this entity is the recorded cargo of an alien captor (mid-haul). The one definition of "being carried
     * home"; both host protections (no suffocation, no fighting back) key on it.
     */
    public static boolean isBeingCarriedHome(LivingEntity host) {
        return host.getVehicle() instanceof com.alien.common.gameplay.entity.living.alien.Alien captor
            && carriedHost(captor) == host;
    }

    /** Entity types that refused to be mounted, so the warning fires once per type. */
    private static final java.util.Set<net.minecraft.world.entity.EntityType<?>> REFUSED_MOUNT_TYPES =
        java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * Grabs a host: it rides the captor and, if a mob, stops fighting back. Returns whether the grab took.
     * {@code startRiding(captor, true)} can still be refused (couldAcceptPassenger, a cancelled mount event, a
     * {@code startRiding} override), so a refusal falls back to {@code forceMount} and is logged once per type.
     */
    public static boolean capture(com.alien.common.gameplay.entity.living.alien.Alien captor, LivingEntity host) {
        if ((!host.startRiding(captor, true) || host.getVehicle() != captor) && !forceMount(captor, host)) {
            if (REFUSED_MOUNT_TYPES.add(host.getType())) {
                Alien.LOGGER.warn(
                    "[hostdbg] {} could not be carried even by force (a mount event or the vehicle refused it). It "
                        + "cannot be captured as a host; drones will write it off and hunt something else.",
                    host.getType().getDescriptionId()
                );
            }

            return false;
        }

        if (host instanceof Mob mob && mob instanceof FreeMob freeMob) {
            freeMob.removeFreedom();
        }
        // No permanent persistence flag: the captor stays persistent only while it carries the host
        // (Alien.isPersistenceRequired).
        captor.level()
            .playSound(
                null,
                captor.getX(),
                captor.getY(),
                captor.getZ(),
                AlienSoundEvents.ENTITY_XENOMORPH_GRAB_HOST.get(),
                SoundSource.HOSTILE,
                1.0F,
                1.0F
            );

        return true;
    }

    /**
     * The mount vanilla's {@code startRiding(captor, true)} would do, done directly, for hosts whose own override
     * refuses unknown vehicles (MineColonies citizens; see {@code MixinEntity_ForceMountAccessor}). Same steps as
     * {@code Entity.startRiding} after its gates; {@code Alien.tick} still evicts passengers that can't ride.
     */
    private static boolean forceMount(com.alien.common.gameplay.entity.living.alien.Alien captor, LivingEntity host) {
        var vehicle = (com.alien.mixin.MixinEntity_ForceMountAccessor) captor;

        if (!vehicle.avp_alien$couldAcceptPassenger() || !vehicle.avp_alien$canAddPassenger(host)) {
            return false;
        }

        if (host.isPassenger()) {
            host.stopRiding();
        }

        host.setPose(net.minecraft.world.entity.Pose.STANDING);
        ((com.alien.mixin.MixinEntity_ForceMountAccessor) host).avp_alien$setVehicle(captor);
        ((com.alien.mixin.MixinEntity_ForceMountAccessor) captor).avp_alien$addPassenger(host);

        return host.getVehicle() == captor;
    }

    /**
     * Build-free webs the host in place: web around its feet in the hive's strain, into open or replaceable cells.
     * (Host chambers in normal hives are already webbed.) The web is what holds a parked host: with none, it walks
     * free.
     */
    public static void webInPlace(ServerLevel level, HiveLocation location, net.minecraft.core.BlockPos spot) {
        if (!com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) || location.isEndStyleHive()) {
            return;
        }

        var web = com.alien.common.gameplay.hive.config.BuildFreeClusters.strainWeb(location).defaultBlockState();
        for (var cell : new net.minecraft.core.BlockPos[] { spot, spot.above() }) {
            // Into air, or over grass, ferns or snow layers (the same open cells a host spot may use): a host webbed
            // over grass got no web, so it was released a second later.
            var state = level.getBlockState(cell);
            if (state.is(com.alien.common.registry.tag.AlienBlockTags.RESIN_WEBS)) {
                continue;
            }
            if (state.isAir() || (state.canBeReplaced() && state.getFluidState().isEmpty())) {
                level.setBlock(cell, web, 3);
            }
        }
    }

    /** The hand-off itself: the host is ducted into the hive and webbed into a free host-chamber spot. */
    public static void deliverToHostChamber(
        com.alien.common.gameplay.entity.living.alien.Alien captor,
        LivingEntity carried,
        ServerLevel level,
        HiveLocation location
    ) {
        var spot = HostChamberSlots.firstFreeSpot(level, location);
        if (spot == null) {
            return; // No room: keep hold of it until a spot frees up.
        }
        carried.stopRiding();
        HostParking.embed(level, carried, spot.pos(), spot.facing());
        // One spot fewer and one carrier fewer on its way: recount the hive's room (HostLarder).
        HostLarder.noteDelivered(captor, location);

        webInPlace(level, location, spot.pos());
        level.playSound(
            null,
            spot.pos().getX() + 0.5,
            spot.pos().getY() + 0.5,
            spot.pos().getZ() + 0.5,
            SoundEvents.BEEHIVE_ENTER,
            SoundSource.HOSTILE,
            1.0F,
            0.7F
        );
        Alien.LOGGER.info(
            "Hive at {}: host {} delivered to a host chamber spot at {}.",
            location.centerPos(),
            carried.getName().getString(),
            spot.pos()
        );
    }
}
