package com.alien.common.gameplay.capture;

import com.alien.Alien;
import com.alien.common.network.payload.S2CCaptureHoldPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Server-side registry of mob-to-mob capture chains (two mobs tied to each other rather than to an anchor). A per-tick
 * mutual tether keeps them within {@link #CHAIN_LENGTH}; the chain breaks (and drops) past {@link #BREAK_DISTANCE}, if
 * either mob dies, or if one stays missing while everywhere it could be is loaded. Each mob saves its partner and the
 * chain's metal in its own data, so a pair survives unloading and restarts together. Each pair is drawn through the
 * held-chain render, announced once via {@link S2CCaptureHoldPayload} in a canonical direction so only one ribbon is
 * drawn.
 */
public final class MobChainManager {

    /** Soft length: past this the mutual pull kicks in. */
    private static final double CHAIN_LENGTH = 8.0;

    /** Hard ceiling: past this the chain snaps, both mobs are freed and the chain drops. */
    private static final double BREAK_DISTANCE = 24.0;

    private static final double MAX_PULL = 0.35;

    private static final double SYNC_RANGE_SQR = 128.0 * 128.0;

    private static final int RELEASE = -1;

    private static final int RESYNC_INTERVAL = 20;

    /** Bidirectional: a -> b and b -> a, so partner/isLinked are O(1). */
    private static final Map<UUID, UUID> PARTNER = new HashMap<>();

    private static int resyncTick;

    /**
     * How long one mob may be missing (its chunk not loaded yet) while the other is loaded, before the chain breaks.
     */
    private static final long MISSING_GRACE_TICKS = 200L;

    /** When each pair (keyed by either mob) was first seen with one side missing. */
    private static final Map<UUID, Long> MISSING_SINCE = new HashMap<>();

    /**
     * Saved pairs with only one side loaded so far: mob to the partner its save names. A pair is only put back when
     * both mobs' saves name each other. One side alone re-linked a chain that had already broken and dropped its item
     * (the other mob was saved without it), so every unload and reload dropped another chain.
     */
    private static final Map<UUID, UUID> PENDING = new HashMap<>();

    /** {@return this mob's chained partner} or null. */
    public static @Nullable UUID partnerOf(UUID mob) {
        return PARTNER.get(mob);
    }

    /**
     * {@return the partner to save for this mob}: its live pair, or one its save named whose partner has not loaded
     * yet, so a save in between does not lose it.
     */
    public static @Nullable UUID savedPartnerOf(UUID mob) {
        var partner = PARTNER.get(mob);
        return partner != null ? partner : PENDING.get(mob);
    }

    /** A loaded mob's saved pair: put back once the partner's save names this mob too. */
    public static void restore(UUID mob, UUID partner, int metal) {
        if (PARTNER.containsKey(mob)) {
            return;
        }

        metal = CaptureChainMetal.valid(metal);
        METAL.put(mob, metal);

        if (!mob.equals(PENDING.get(partner))) {
            PENDING.put(mob, partner);
            return;
        }

        PENDING.remove(partner);
        PENDING.remove(mob);
        PARTNER.put(mob, partner);
        PARTNER.put(partner, mob);
        METAL.put(partner, metal);
    }

    private MobChainManager() {}

    public static boolean isLinked(Mob mob) {
        return PARTNER.containsKey(mob.getUUID());
    }

    /** The metal of the chain joining each linked pair, kept under both mobs (see CaptureChainMetal). */
    private static final Map<UUID, Integer> METAL = new HashMap<>();

    public static int metalOf(Mob mob) {
        return METAL.getOrDefault(mob.getUUID(), 0);
    }

    public static void link(Mob a, Mob b) {
        link(a, b, 0);
    }

    /** Chain two mobs together with a capture chain of this metal; both are made persistent so neither despawns. */
    public static void link(Mob a, Mob b, int metal) {
        metal = CaptureChainMetal.valid(metal);
        PENDING.remove(a.getUUID());
        PENDING.remove(b.getUUID());
        METAL.put(a.getUUID(), metal);
        METAL.put(b.getUUID(), metal);
        PARTNER.put(a.getUUID(), b.getUUID());
        PARTNER.put(b.getUUID(), a.getUUID());
        a.setPersistenceRequired();
        b.setPersistenceRequired();
        // Chain clank when two mobs are chained together (played once, at the mob being linked to).
        if (!b.level().isClientSide) {
            b.level().playSound(null, b.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.NEUTRAL, 1.0F, 1.0F);
        }
        broadcastPair(a, b);
    }

    /**
     * Break the chain containing {@code mob}; returns the former partner's UUID, or {@code null} if it was not chained.
     */
    @Nullable
    public static UUID unlink(Mob mob) {
        PENDING.remove(mob.getUUID());
        UUID partnerId = PARTNER.remove(mob.getUUID());
        if (partnerId == null) {
            return null;
        }
        PARTNER.remove(partnerId);
        METAL.remove(mob.getUUID());
        METAL.remove(partnerId);
        // Chain snaps apart between the two mobs.
        if (!mob.level().isClientSide) {
            mob.level().playSound(null, mob.blockPosition(), SoundEvents.CHAIN_BREAK, SoundSource.NEUTRAL, 1.0F, 1.0F);
        }
        broadcast(mob, RELEASE);
        if (mob.level() instanceof ServerLevel level && level.getEntity(partnerId) instanceof Mob partner) {
            broadcast(partner, RELEASE);
        }
        return partnerId;
    }

    /** Drive the mutual tether for every chained pair; break pairs whose mobs are gone, dead, or too far apart. */
    public static void tick(MinecraftServer server) {
        // A one-sided saved pair whose mob has unloaded again: its save still names the partner, and loading it calls
        // restore again, so the entry is dropped here rather than kept until the server stops.
        if (!PENDING.isEmpty() && server.getTickCount() % RESYNC_INTERVAL == 0) {
            var it = PENDING.keySet().iterator();
            while (it.hasNext()) {
                var id = it.next();
                if (resolve(server, id) == null) {
                    it.remove();
                    if (!PARTNER.containsKey(id)) {
                        METAL.remove(id);
                    }
                }
            }
        }
        if (PARTNER.isEmpty()) {
            return;
        }
        boolean resync = (++resyncTick % RESYNC_INTERVAL) == 0;
        Set<UUID> processed = new HashSet<>();
        Set<UUID> toRemove = new HashSet<>();

        for (Map.Entry<UUID, UUID> entry : new HashMap<>(PARTNER).entrySet()) {
            UUID aId = entry.getKey();
            UUID bId = entry.getValue();
            if (!processed.add(aId)) {
                continue;
            }
            processed.add(bId);

            Entity ea = resolve(server, aId);
            Entity eb = resolve(server, bId);
            Mob a = ea instanceof Mob m ? m : null;
            Mob b = eb instanceof Mob m ? m : null;

            // Both unloaded: the pair is saved in both mobs and waits for them. One missing while the other is here:
            // its chunk may load in a moment, so only a pair still apart after the grace breaks.
            if (a == null && b == null) {
                MISSING_SINCE.remove(aId);
                MISSING_SINCE.remove(bId);
                continue;
            }

            var present = a != null ? a : b;

            // The missing one may be held in peaceful stasis: the pair waits for it to come back.
            if (
                (a == null || b == null)
                    && present.level() instanceof net.minecraft.server.level.ServerLevel presentLevel
                    && com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.holdsAny(presentLevel)
            ) {
                MISSING_SINCE.remove(aId);
                continue;
            }

            if ((a == null || b == null) && present.isAlive()) {
                // The missing mob may sit just past the edge of the loaded area, within chain reach of this one. The
                // clock only runs while every chunk it could be in has its entities loaded, as the anchor does.
                if (!reachLoaded(present)) {
                    MISSING_SINCE.remove(aId);
                    continue;
                }

                var now = server.getTickCount();
                var since = MISSING_SINCE.computeIfAbsent(aId, $ -> (long) now);

                if (now - since < MISSING_GRACE_TICKS) {
                    continue;
                }
            }

            MISSING_SINCE.remove(aId);
            MISSING_SINCE.remove(bId);

            if (a == null || b == null || !a.isAlive() || !b.isAlive() || a.level() != b.level()) {
                toRemove.add(aId);
                toRemove.add(bId);
                dropChain(a != null ? a : b, aId);
                if (a != null) {
                    broadcast(a, RELEASE);
                }
                if (b != null) {
                    broadcast(b, RELEASE);
                }
                continue;
            }

            double dist = a.distanceTo(b);
            if (dist > BREAK_DISTANCE) {
                toRemove.add(aId);
                toRemove.add(bId);
                dropChain(a, aId);
                broadcast(a, RELEASE);
                broadcast(b, RELEASE);
                continue;
            }

            if (resync) {
                broadcastPair(a, b);
            }

            if (dist > CHAIN_LENGTH) {
                Vec3 dir = b.position().subtract(a.position());
                double len = dir.length();
                if (len > 1.0e-4) {
                    Vec3 n = dir.scale(1.0 / len);
                    double strength = Math.min((dist - CHAIN_LENGTH) * 0.08, MAX_PULL);
                    a.setDeltaMovement(a.getDeltaMovement().add(n.scale(strength)));
                    a.hasImpulse = true;
                    b.setDeltaMovement(b.getDeltaMovement().subtract(n.scale(strength)));
                    b.hasImpulse = true;
                }
            }
        }

        for (UUID id : toRemove) {
            PARTNER.remove(id);
            METAL.remove(id);
        }
    }

    /** {@return whether every chunk within {@link #BREAK_DISTANCE} of this mob has its entities loaded} */
    private static boolean reachLoaded(Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return true;
        }

        var centre = mob.chunkPosition();
        var reach = (int) Math.ceil(BREAK_DISTANCE / 16.0);
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (!level.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(centre.x + dx, centre.z + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * The chain comes off whole when a pair breaks apart, at the mob still here, the way a lead drops. These paths used
     * to free both mobs and lose the chain.
     */
    private static void dropChain(@Nullable Mob at, UUID pairId) {
        if (at == null || at.level().isClientSide()) {
            return;
        }

        var metal = METAL.getOrDefault(pairId, 0);
        at.spawnAtLocation(CaptureChainMetal.stack(metal), 0.5F);
    }

    /** Forgets every pair when the server stops, so the next world does not re-tether mobs with the same ids. */
    public static void clear() {
        PARTNER.clear();
        PENDING.clear();
        METAL.clear();
        MISSING_SINCE.clear();
    }

    /** Announce a pair in one canonical direction (smaller entity id is the "mob", the other the "holder"). */
    private static void broadcastPair(Mob a, Mob b) {
        Mob mob = a.getId() <= b.getId() ? a : b;
        Mob holder = a.getId() <= b.getId() ? b : a;
        broadcast(mob, holder.getId());
    }

    private static void broadcast(Mob mob, int holderId) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return;
        }
        S2CCaptureHoldPayload payload = new S2CCaptureHoldPayload(mob.getId(), holderId, metalOf(mob));
        for (ServerPlayer player : level.players()) {
            if (player.distanceToSqr(mob) <= SYNC_RANGE_SQR) {
                Alien.MOD.networking().sendToClient(player, payload);
            }
        }
    }

    @Nullable
    private static Entity resolve(MinecraftServer server, UUID uuid) {
        for (ServerLevel level : server.getAllLevels()) {
            Entity e = level.getEntity(uuid);
            if (e != null) {
                return e;
            }
        }
        return null;
    }
}
