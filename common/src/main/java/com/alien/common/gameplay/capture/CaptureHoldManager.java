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
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side registry of mobs currently held by a player via the capture chain.
 * <p>
 * This is the clean replacement for vanilla leashing during the player-held window. Instead of {@code
 * setLeashedTo} — which draws a vanilla rope and hard-spawns a {@code minecraft:lead} when it snaps — the chain
 * registers the hold here. A per-tick tether gently pulls the held mob toward its holder and breaks the hold past a
 * hard distance. Binding the mob to an anchor hands ownership to the anchor and clears the hold.
 * <p>
 * State is transient and server-authoritative: it is never persisted, so a server restart (or the holder/mob leaving)
 * simply frees the mob. Every grab and release is mirrored to nearby clients via {@link S2CCaptureHoldPayload} so the
 * chain can be drawn client-side; the manager itself never touches render state.
 */
public final class CaptureHoldManager {

    /** Beyond this distance from the holder the mob starts being reeled in. */
    private static final double FOLLOW_DISTANCE = 6.0;

    /** Hard ceiling: past this the hold snaps and the mob is freed. A little longer than a vanilla lead. */
    private static final double BREAK_DISTANCE = 16.0;

    /** Per-tick pull acceleration cap, in blocks/tick added to the mob's velocity. */
    private static final double MAX_PULL = 0.35;

    /** Follow distance for a limp body - it should stay at heel, not trail six blocks behind like a led animal. */
    private static final double LIMP_FOLLOW_DISTANCE = 2.5;

    /** Blocks per tick a dragged body is hauled. Roughly walking pace, so it reads as effort rather than a yank. */
    private static final double LIMP_DRAG_SPEED = 0.18;

    /** Players within this distance of a held mob receive its grab/release packets. */
    private static final double SYNC_RANGE_SQR = 128.0 * 128.0;

    /** Sentinel holder id meaning "the hold ended". */
    private static final int RELEASE = -1;

    /** How often (in ticks) each active hold is re-announced, so players who came into range mid-hold see the chain. */
    private static final int RESYNC_INTERVAL = 20;

    /** mob UUID -> holding player UUID. */
    private static final Map<UUID, UUID> HELD = new HashMap<>();

    /** Rolling tick counter that gates the periodic re-announce. */
    private static int resyncTick;

    private CaptureHoldManager() {}

    /**
     * \u2b50 Oct 3 - A HELD QUEEN. [stated] "When held it counts as 1 chain with a 24 block limit but it doesnt break
     * at 24 shes being pulled." Held counts as captive (QueenCaptivity.isCaptive), and the hold never snaps for her:
     * past {@value #QUEEN_HOLD_LENGTH} blocks she is dragged after her holder instead.
     */
    private static final double QUEEN_HOLD_LENGTH = 24.0;

    /**
     * Safety valve, not a rule: a holder who TELEPORTS this far (ender pearl, command, portal-free warp) cannot drag
     * her through the world, so the hold lets go rather than leaving a chain stretched across the map.
     */
    private static final double QUEEN_HOLD_TELEPORT_RELEASE = 64.0;

    /** Register {@code mob} as held by {@code player}, replacing any prior holder. */
    /**
     * Oct 22 - the metal of the capture chain each held mob is on (see CaptureChainMetal). Absent = the original look.
     */
    private static final Map<UUID, Integer> METAL = new HashMap<>();

    public static int metalOf(Mob mob) {
        return METAL.getOrDefault(mob.getUUID(), 0);
    }

    public static void hold(Mob mob, Player player) {
        hold(mob, player, 0);
    }

    /** Take hold of a mob with a capture chain of this metal. */
    public static void hold(Mob mob, Player player, int metal) {
        METAL.put(mob.getUUID(), CaptureChainMetal.valid(metal));
        HELD.put(mob.getUUID(), player.getUUID());
        // A held queen counts as one chain, and the first chain is the moment of capture: sever her from her hive.
        if (
            mob instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
                && mob.level() instanceof ServerLevel serverLevel
        ) {
            com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.onCaptured(serverLevel, queen);
        }
        // Chain clank when the mob is grabbed to be walked around (the anchor path plays its own in
        // AnchorBlockEntity.bind; this covers the hand-held hold, which never touches an anchor).
        if (!mob.level().isClientSide) {
            mob.level().playSound(null, mob.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.NEUTRAL, 1.0F, 1.0F);
        }
        broadcast(mob, player.getId());
    }

    /** Release {@code mob} from whoever holds it. No-op if it was not held. */
    public static void release(Mob mob) {
        if (HELD.remove(mob.getUUID()) != null) {
            METAL.remove(mob.getUUID());
            // Chain rattles loose as the hold is dropped.
            if (!mob.level().isClientSide) {
                mob.level().playSound(null, mob.blockPosition(), SoundEvents.CHAIN_BREAK, SoundSource.NEUTRAL, 1.0F, 1.0F);
            }
            broadcast(mob, RELEASE);
        }
    }

    /** Whether {@code mob} is currently held by any player. */
    public static boolean isHeld(Mob mob) {
        return HELD.containsKey(mob.getUUID());
    }

    /** Whether {@code mob} is currently held specifically by {@code player}. */
    public static boolean isHeldBy(Mob mob, Player player) {
        return player.getUUID().equals(HELD.get(mob.getUUID()));
    }

    /**
     * The mob held by {@code player} in {@code level} that is nearest to them, or {@code null} if the player is not
     * holding anything resolvable in that level. Used when handing a held mob off to an anchor.
     */
    @Nullable
    public static Mob heldBy(ServerLevel level, Player player) {
        UUID holder = player.getUUID();
        Mob nearest = null;
        double best = Double.MAX_VALUE;
        for (Map.Entry<UUID, UUID> entry : HELD.entrySet()) {
            if (!holder.equals(entry.getValue())) {
                continue;
            }
            if (level.getEntity(entry.getKey()) instanceof Mob mob && mob.isAlive()) {
                double d = mob.distanceToSqr(player);
                if (d < best) {
                    best = d;
                    nearest = mob;
                }
            }
        }
        return nearest;
    }

    /** Drive the tether for every held mob; prune stale, dead, cross-dimension, or out-of-range entries. */
    public static void tick(MinecraftServer server) {
        if (HELD.isEmpty()) {
            return;
        }
        boolean resync = (++resyncTick % RESYNC_INTERVAL) == 0;
        Iterator<Map.Entry<UUID, UUID>> it = HELD.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, UUID> entry = it.next();
            ServerPlayer holder = server.getPlayerList().getPlayer(entry.getValue());
            Entity mobEntity = resolve(server, entry.getKey());
            Mob mob = mobEntity instanceof Mob m ? m : null;

            if (
                holder == null
                    || !holder.isAlive()
                    || mob == null
                    || !mob.isAlive()
                    || mob.level() != holder.level()
            ) {
                it.remove();
                METAL.remove(entry.getKey());
                // Oct 10 - a DEAD mob still has its id; tell clients the hold is over so they cannot keep a stale entry
                // that a later entity reusing that id would inherit (a chain drawn to a random mob). Only an unloaded
                // mob
                // (null here) cannot be named - the client expires those on its own.
                if (mob != null) {
                    broadcast(mob, RELEASE);
                }
                continue;
            }

            double dist = mob.distanceTo(holder);
            if (mob instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen) {
                if (dist > QUEEN_HOLD_TELEPORT_RELEASE) {
                    it.remove();
                    METAL.remove(entry.getKey());
                    METAL.remove(entry.getKey());
                    broadcast(mob, RELEASE);
                    continue;
                }
                if (dist > QUEEN_HOLD_LENGTH) {
                    // The end of her chain: drag her the rest of the way, with collision. No break.
                    Vec3 toHolder = holder.position().subtract(mob.position());
                    double len = toHolder.length();
                    if (len > 1.0e-4) {
                        Vec3 haul = toHolder.scale((dist - QUEEN_HOLD_LENGTH) / len);
                        mob.move(MoverType.SELF, new Vec3(haul.x, 0.0, haul.z));
                        mob.hasImpulse = true;
                        mob.hurtMarked = true;
                    }
                }
            } else if (dist > BREAK_DISTANCE) {
                it.remove();
                METAL.remove(entry.getKey());
                broadcast(mob, RELEASE);
                continue;
            }
            // Periodic re-announce so a player who entered range mid-hold picks up the chain. Idempotent for clients
            // that already have it (the client map just overwrites the same entry).
            if (resync) {
                broadcast(mob, holder.getId());
            }
            // A body with no AI of its own is DRAGGED, not led.
            //
            // The velocity tether below assumes the mob helps: it nudges delta movement and lets the mob's own
            // movement carry it. An entity that is out cold has no effective AI, so vanilla damps its velocity
            // every tick before travel even runs, and ground friction takes most of what is left - an
            // incapacitated queen simply sat there no matter how hard she was pulled, and a fishing rod could not
            // shift her either. Hauling the position directly sidesteps all of that. It still goes through
            // move(), so walls, ledges and collisions behave normally - she is dragged along the floor, not
            // teleported through it.
            // ⭐ A NETTED MOB IS DRAGGED LIMP TOO - [stated] "netted mobs should be dragged limp." The net no longer
            // uses setNoAi (it cancels serverAiStep instead, Sep 16), so isEffectiveAi() stays TRUE for a netted mob
            // and it fell through to the velocity tether below - led like a dog on a lead instead of hauled. Asked of
            // avp_predator through a server-side gate; false whenever the net mod is absent.
            if (!mob.isEffectiveAi() || com.alien.compatibility.avp_predator.PredatorNetServerProxy.isNetted(mob)) {
                if (dist > LIMP_FOLLOW_DISTANCE) {
                    Vec3 toHolder = holder.position().subtract(mob.position());
                    double len = toHolder.length();
                    if (len > 1.0e-4) {
                        double step = Math.min(LIMP_DRAG_SPEED, dist - LIMP_FOLLOW_DISTANCE);
                        Vec3 haul = toHolder.scale(step / len);
                        mob.move(MoverType.SELF, new Vec3(haul.x, 0.0, haul.z));
                        mob.hasImpulse = true;
                    }
                }
                continue;
            }

            if (dist > FOLLOW_DISTANCE) {
                Vec3 pull = holder.position().subtract(mob.position());
                double len = pull.length();
                if (len > 1.0e-4) {
                    double strength = Math.min((dist - FOLLOW_DISTANCE) * 0.08, MAX_PULL);
                    mob.setDeltaMovement(mob.getDeltaMovement().add(pull.scale(strength / len)));
                    mob.hasImpulse = true;
                }
            }
        }
    }

    /** Tell every player near {@code mob} about a grab ({@code holderId} = the holder) or release ({@code -1}). */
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
