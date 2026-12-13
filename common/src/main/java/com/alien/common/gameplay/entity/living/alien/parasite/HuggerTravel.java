package com.alien.common.gameplay.entity.living.alien.parasite;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps a facehugger on a player's face through a dimension change and a logout, with its implant timer.
 * <p>
 * Vanilla drops a player's passengers when the player leaves a level (portal, cross-dimension teleport, the End
 * credits, logout), and a passenger is never saved with its chunk, so the hugger fell off at the portal and never came
 * back after a relog. Here the hugger is saved and taken out of the old level as the player leaves it, then rebuilt
 * from that save and put back on the player's face once the player is in a level again. While a hugger is waiting it is
 * also written to the player's own file, so a logout or a crash in between keeps it. Only one copy ever exists: the old
 * hugger is removed before its copy is made, and a copy whose UUID is already in the level is dropped.
 */
public final class HuggerTravel {

    /** The player-file key holding the attached and waiting huggers. */
    public static final String NBT_HELD_HUGGERS = "avp_alien:HeldHuggers";

    /** Huggers waiting to go back on their player, by player UUID. Server thread only. */
    private static final Map<UUID, ListTag> PENDING = new HashMap<>();

    private HuggerTravel() {
        throw new UnsupportedOperationException();
    }

    /** The parasites latched onto this player right now. */
    private static List<Parasite> attached(ServerPlayer player) {
        List<Parasite> list = null;

        for (var passenger : player.getPassengers()) {
            if (passenger instanceof Parasite parasite && !parasite.isRemoved() && parasite.getAttachmentManager().isAttachedToHost()) {
                if (list == null) {
                    list = new ArrayList<>(1);
                }

                list.add(parasite);
            }
        }

        return list == null ? List.of() : list;
    }

    /**
     * The player is leaving its level. Runs before vanilla dismounts the passengers. A dimension change (or the End
     * credits) keeps the huggers here until the player is placed again; a logout has already written them into the
     * player file (vanilla saves the player first), so they only need removing.
     */
    public static void onPlayerRemoved(ServerPlayer player, Entity.RemovalReason reason) {
        if (player.level().isClientSide) {
            return;
        }

        var huggers = attached(player);

        if (reason == Entity.RemovalReason.UNLOADED_WITH_PLAYER) {
            // The file already holds them (and anything still waiting), so nothing stays in memory for an offline
            // player, and the old copies leave without being saved to the chunk.
            PENDING.remove(player.getUUID());

            for (var hugger : huggers) {
                hugger.remove(Entity.RemovalReason.UNLOADED_WITH_PLAYER);
            }

            return;
        }

        if (reason != Entity.RemovalReason.CHANGED_DIMENSION || huggers.isEmpty()) {
            return;
        }

        var list = PENDING.computeIfAbsent(player.getUUID(), uuid -> new ListTag());

        for (var hugger : huggers) {
            var tag = new CompoundTag();

            if (hugger.saveAsPassenger(tag)) {
                list.add(tag);
            }

            // Removed as a dimension change, as vanilla does for any mob going through a portal: not saved, and its
            // faction counts it as unloaded rather than dead.
            hugger.remove(Entity.RemovalReason.CHANGED_DIMENSION);
        }

        if (list.isEmpty()) {
            PENDING.remove(player.getUUID());
        }
    }

    /** Writes the player's attached and waiting huggers into its save. */
    public static void save(ServerPlayer player, CompoundTag playerTag) {
        var waiting = PENDING.get(player.getUUID());
        var huggers = attached(player);

        if (huggers.isEmpty() && (waiting == null || waiting.isEmpty())) {
            return;
        }

        var list = new ListTag();

        if (waiting != null) {
            for (var tag : waiting) {
                list.add(tag.copy());
            }
        }

        for (var hugger : huggers) {
            var tag = new CompoundTag();

            if (hugger.saveAsPassenger(tag)) {
                list.add(tag);
            }
        }

        playerTag.put(NBT_HELD_HUGGERS, list);
    }

    /** Reads the huggers from the player's save; they go back on once the player is in a level. */
    public static void load(ServerPlayer player, CompoundTag playerTag) {
        if (player.level().isClientSide || !playerTag.contains(NBT_HELD_HUGGERS, Tag.TAG_LIST)) {
            return;
        }

        var list = playerTag.getList(NBT_HELD_HUGGERS, Tag.TAG_COMPOUND);

        if (list.isEmpty()) {
            return;
        }

        // Replaces anything waiting: the file is the newer record for a player who is just logging in.
        PENDING.put(player.getUUID(), list.copy());
    }

    /** Registered against {@code postLevelTick}. Puts waiting huggers back on players now in this level. */
    public static void tickLevel(Level level) {
        if (PENDING.isEmpty() || !(level instanceof ServerLevel serverLevel)) {
            return;
        }

        var iterator = PENDING.entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var player = serverLevel.getServer().getPlayerList().getPlayer(entry.getKey());

            // Offline, or between levels (the End credits): wait.
            if (player == null || player.isRemoved() || player.connection == null || player.serverLevel() != serverLevel) {
                continue;
            }

            iterator.remove();

            // Died before it could go back on: nothing to cling to.
            if (player.isDeadOrDying()) {
                continue;
            }

            for (var element : entry.getValue()) {
                if (element instanceof CompoundTag tag) {
                    restore(serverLevel, player, tag);
                }
            }
        }
    }

    private static void restore(ServerLevel level, ServerPlayer player, CompoundTag tag) {
        try {
            if (tag.hasUUID("UUID") && level.getEntity(tag.getUUID("UUID")) != null) {
                // Already in this level: never make a second copy.
                return;
            }

            var created = EntityType.create(tag, level).orElse(null);

            if (!(created instanceof Parasite hugger)) {
                // Unknown type (its mod was removed) or not a parasite: dropped.
                return;
            }

            hugger.moveTo(player.getX(), player.getY(), player.getZ(), player.getYRot(), 0.0F);

            if (!level.addFreshEntity(hugger)) {
                return;
            }

            hugger.startRiding(player, true);
        } catch (RuntimeException exception) {
            com.alien.Alien.LOGGER.warn("Could not put a facehugger back on {}", player.getGameProfile().getName(), exception);
        }
    }

    /** Forgets everything waiting when the server stops; each player's file still holds theirs. */
    public static void clear() {
        PENDING.clear();
    }
}
