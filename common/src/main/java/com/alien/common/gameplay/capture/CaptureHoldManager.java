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
 * Server-side registry of mobs held by a player on a capture chain, replacing vanilla leashing (no rope, no dropped
 * lead). A per-tick tether pulls the held mob toward its holder and snaps past a hard distance; binding to an anchor
 * clears the hold. Never persisted, so a restart frees the mob. Grabs and releases are sent to nearby clients via
 * {@link S2CCaptureHoldPayload} so they can draw the chain.
 */
public final class CaptureHoldManager {

    /** Beyond this distance from the holder the mob starts being reeled in. */
    private static final double FOLLOW_DISTANCE = 6.0;

    /** Hard ceiling: past this the hold snaps and the mob is freed. A little longer than a vanilla lead. */
    private static final double BREAK_DISTANCE = 16.0;

    /** Per-tick pull acceleration cap, in blocks/tick added to the mob's velocity. */
    private static final double MAX_PULL = 0.35;

    /** Follow distance for a limp body; it stays at heel rather than trailing like a led animal. */
    private static final double LIMP_FOLLOW_DISTANCE = 2.5;

    /** Blocks per tick a dragged body is hauled; roughly walking pace. */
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
     * A held queen counts as captive (QueenCaptivity.isCaptive) and her hold never snaps: past this many blocks she is
     * dragged after her holder instead.
     */
    private static final double QUEEN_HOLD_LENGTH = 24.0;

    /** Safety valve: a holder who teleports this far away lets go, rather than stretching a chain across the map. */
    private static final double QUEEN_HOLD_TELEPORT_RELEASE = 64.0;

    /** The capture chain metal of each held mob (see CaptureChainMetal). Absent means the original look. */
    private static final Map<UUID, Integer> METAL = new HashMap<>();

    /** Forgets every hold when the server stops, so the next world does not re-tether mobs with the same ids. */
    public static void clear() {
        HELD.clear();
        METAL.clear();
    }

    public static int metalOf(Mob mob) {
        return METAL.getOrDefault(mob.getUUID(), 0);
    }

    public static void hold(Mob mob, Player player) {
        hold(mob, player, 0);
    }

    /** Takes hold of a mob with a capture chain of this metal, replacing any prior holder. */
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
        // Chain clank for the hand-held hold (the anchor path plays its own in AnchorBlockEntity.bind).
        if (!mob.level().isClientSide) {
            mob.level().playSound(null, mob.blockPosition(), SoundEvents.CHAIN_PLACE, SoundSource.NEUTRAL, 1.0F, 1.0F);
        }
        broadcast(mob, player.getId());
    }

    /** Releases {@code mob} from whoever holds it. No-op if it was not held. */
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

    /** Drives the tether for every held mob; prunes stale, dead, cross-dimension or out-of-range entries. */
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
                // A dead mob still has its id: tell clients the hold is over so a later entity reusing the id doesn't
                // inherit the
                // chain. Unloaded mobs (null here) are expired by the client itself.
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
            // Periodic re-announce so a player who entered range mid-hold sees the chain; idempotent on clients.
            if (resync) {
                broadcast(mob, holder.getId());
            }
            // A body with no AI, or a netted one, is dragged rather than led: vanilla damps a no-AI mob's velocity, so
            // the
            // tether below can't move it. Hauling the position through move() still respects walls and collisions. The
            // net
            // keeps isEffectiveAi() true, so it is asked via avp_predator (false when that mod is absent).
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

    /** Tells every player near {@code mob} about a grab ({@code holderId} = the holder) or release ({@code -1}). */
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
