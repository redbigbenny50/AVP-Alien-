package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.party.AttackCampaign;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * An empress remembers: when a hive under her influence is nuked and destroyed, a Minecraft day later her lineage opens
 * an {@link AttackCampaign} against the culprit from whichever surviving hive can field the most, exactly as an
 * intrusion would. Persisted, so the debt survives restarts; it is forgotten only if the lineage dies.
 */
public final class NukeRetribution extends SavedData {

    private static final String DATA_NAME = "avp_alien_nuke_retribution";

    private static final String NBT_PENDING = "Pending";

    private static final String NBT_DUE = "Due";

    private static final String NBT_TARGET = "Target";

    private static final String NBT_LINEAGE = "Lineage";

    /** One Minecraft day. */
    public static final long RETRIBUTION_DELAY_TICKS = 24000L;

    private final List<Pending> pending;

    private record Pending(
        long dueTick,
        UUID target,
        String lineageFactionId
    ) {}

    public NukeRetribution() {
        this.pending = new ArrayList<>();
    }

    private NukeRetribution(List<Pending> pending) {
        this.pending = pending;
    }

    /** How long a debt waits before re-checking when the lineage survives but no hive can field the raid. */
    private static final long STAGING_RETRY_TICKS = 5L * 60L * 20L;

    public static void schedule(ServerLevel level, String lineageFactionId, UUID target) {
        var data = getOrCreate(level);
        data.pending.add(new Pending(level.getGameTime() + RETRIBUTION_DELAY_TICKS, target, lineageFactionId));
        data.setDirty();

        Alien.LOGGER.info(
            "Nuke: lineage {} will answer for its lost hive in {} ticks",
            lineageFactionId,
            RETRIBUTION_DELAY_TICKS
        );
    }

    /** Fires anything due. Cheap when nothing is pending, which is almost always. */
    public static void tick(MinecraftServer server) {
        for (var level : server.getAllLevels()) {
            var data = level.getDataStorage().get(factory(), DATA_NAME);
            if (data == null || data.pending.isEmpty()) {
                continue;
            }

            var now = level.getGameTime();
            var due = new ArrayList<Pending>();
            data.pending.removeIf(entry -> {
                if (entry.dueTick() > now) {
                    return false;
                }
                // Offline targets are re-queued, not dropped: the debt fires the moment they log back in.
                if (level.getServer().getPlayerList().getPlayer(entry.target()) == null) {
                    return false;
                }
                due.add(entry);
                return true;
            });

            if (due.isEmpty()) {
                continue;
            }

            data.setDirty();
            for (var entry : due) {
                if (!answer(level, entry)) {
                    // Deferred, not forgiven: re-queued with a later due tick so the re-check runs lazily. The debt
                    // dies only with the lineage.
                    data.pending.add(new Pending(now + STAGING_RETRY_TICKS, entry.target(), entry.lineageFactionId()));
                }
            }
        }
    }

    /**
     * @return true when the debt is consumed (campaign opened, or the lineage is dead); false when it must wait (no
     *         hive can field the raid yet, or the target went offline) and the caller re-queues it
     */
    private static boolean answer(ServerLevel level, Pending entry) {
        var faction = Alien.MOD.factions().get(net.minecraft.resources.ResourceLocation.parse(entry.lineageFactionId()));
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
            // She did not survive to collect: the only way a debt is forgotten.
            return true;
        }

        var staging = strongestHive(lineage);
        if (staging == null) {
            // Alive but spent: every hive is too depleted to answer. The caller re-queues.
            return false;
        }

        var player = level.getServer().getPlayerList().getPlayer(entry.target());
        if (player == null) {
            // They went offline between tick()'s presence check and this call. The debt stands; re-queue.
            return false;
        }

        var campaign = staging.attackCampaigns().computeIfAbsent(entry.target(), ignored -> new AttackCampaign());
        campaign.setLastHostileTick(level.getGameTime());
        campaign.beginCampaign(level.getGameTime());

        player.displayClientMessage(
            Component.literal("A scream pierces your mind calling for retribution").withStyle(ChatFormatting.DARK_RED),
            false
        );

        Alien.LOGGER.info(
            "Nuke: lineage {} opened a retribution campaign against {} from location {}",
            entry.lineageFactionId(),
            entry.target(),
            staging.id().value()
        );
        return true;
    }

    /** Whichever of her hives can field the most raid members. */
    private static HiveLocation strongestHive(LineageFactionData lineage) {
        HiveLocation best = null;
        var bestCount = -1;

        for (var location : lineage.locationsById().values()) {
            if (!location.isAlive()) {
                continue;
            }

            var count = location.localReserves().getCount();
            if (count > bestCount) {
                bestCount = count;
                best = location;
            }
        }

        return bestCount <= 0 ? null : best;
    }

    public static NukeRetribution getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(factory(), DATA_NAME);
    }

    /** Cached: asked for every tick per level, and the factory is immutable. */
    private static final Factory<NukeRetribution> FACTORY = new Factory<>(NukeRetribution::new, NukeRetribution::load, null);

    private static Factory<NukeRetribution> factory() {
        return FACTORY;
    }

    private static NukeRetribution load(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var pending = new ArrayList<Pending>();
        var list = tag.getList(NBT_PENDING, Tag.TAG_COMPOUND);

        for (var index = 0; index < list.size(); index++) {
            var entry = list.getCompound(index);
            pending.add(new Pending(entry.getLong(NBT_DUE), entry.getUUID(NBT_TARGET), entry.getString(NBT_LINEAGE)));
        }

        return new NukeRetribution(pending);
    }

    @Override
    public CompoundTag save(CompoundTag tag, net.minecraft.core.HolderLookup.Provider registries) {
        var list = new ListTag();

        for (var entry : pending) {
            var entryTag = new CompoundTag();
            entryTag.putLong(NBT_DUE, entry.dueTick());
            entryTag.putUUID(NBT_TARGET, entry.target());
            entryTag.putString(NBT_LINEAGE, entry.lineageFactionId());
            list.add(entryTag);
        }

        tag.put(NBT_PENDING, list);
        return tag;
    }
}
