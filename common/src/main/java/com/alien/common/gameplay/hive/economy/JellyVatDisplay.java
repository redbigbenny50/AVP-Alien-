package com.alien.common.gameplay.hive.economy;

import com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity;
import com.alien.common.gameplay.block.jelly.JellyType;
import com.alien.common.gameplay.block.jelly.JellyVatBlock;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.structure.HiveChamberSlots;
import com.alien.common.registry.init.block.AlienBlocks;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.List;

/**
 * Keeps the physical jelly vats in step with the hive's royal and scourge jelly banks. Surplus above a working reserve
 * trickles into vats each growth cycle (bulk catch-up on the first sync after load); stray vats are pruned and salvaged
 * into the bank; missing slot vats regrow. Shortfalls are pulled back from vats ({@link #coverShortfall},
 * {@link #coverScourgeShortfall}), royal vaults before royal chambers. Jelly raided from vats is really gone.
 */
public final class JellyVatDisplay {

    private static final int TRICKLE_PER_CYCLE = 3; // bank -> vats per growth cycle (the "interest" pacing)

    // Liquid jelly the bank keeps; only surplus goes to storage. Kept small because coverShortfall pulls jelly back on
    // demand, and a large reserve left vats visibly empty for hours.
    private static final int BANK_WORKING_RESERVE = 5;

    /** Per-hive, per-bank: whether the first-sync bulk catch-up fill has run since load. */
    private static final java.util.Map<HiveLocation, java.util.Set<JellyType>> CAUGHT_UP =
        java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private JellyVatDisplay() {}

    /** Maintains vats and trickles bank surplus into them, for BOTH banks. Runs on the growth cadence. */
    public static void sync(ServerLevel level, HiveLocation location) {
        // A converted (irradiated) hive's vats are left alone in both directions: nothing pushed out, nothing drawn
        // back.
        if (IrradiatedHiveRules.isIrradiated(location)) {
            return;
        }

        syncBank(level, location, JellyType.ROYAL);
        syncBank(level, location, JellyType.SCOURGE);
    }

    private static void syncBank(ServerLevel level, HiveLocation location, JellyType type) {
        var chambers = chambersFor(level, location, type);
        if (chambers.isEmpty()) {
            return;
        }
        var vatBlock = AlienBlocks.JELLY_VAT.get();

        // Furniture maintenance: prune stray vats (salvaging their contents into this bank - never destroy jelly),
        // regrow missing vats on their slots, and keep slot vats typed to the chamber's jelly.
        for (ChunkPos chamber : chambers) {
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            var slots = HiveChamberSlots.vatSlots(level, location, chamber);
            // Per chamber, not per hive: in build-free hiveFloorY() is the bottom of the band, deep in rock.
            int slotRow;
            if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
                var clusterFloor = com.alien.common.gameplay.hive.config.BuildFreeClusters.clusterFloorY(level, location, chamber);
                if (clusterFloor == HiveLocation.NO_GROUND) {
                    continue;
                }
                slotRow = clusterFloor + 1;
            } else {
                slotRow = location.hiveFloorY() + 1;
            }
            var scan = new BlockPos.MutableBlockPos();
            for (int x = chamber.getMinBlockX(); x <= chamber.getMaxBlockX(); x++) {
                for (int z = chamber.getMinBlockZ(); z <= chamber.getMaxBlockZ(); z++) {
                    scan.set(x, slotRow, z);
                    if (level.getBlockState(scan).is(vatBlock) && !slots.contains(scan)) {
                        if (level.getBlockEntity(scan) instanceof JellyVatBlockEntity stray && stray.getFillLevel() > 0) {
                            bankSet(location, type, bankGet(location, type) + stray.getFillLevel());
                            // Emptied first: the vat drops whatever it still holds when removed, which would pay the
                            // same jelly twice (bank and ground).
                            stray.setFillLevel(0);
                        }
                        level.setBlock(scan.immutable(), Blocks.AIR.defaultBlockState(), 3);
                    }
                }
            }
            for (var slot : slots) {
                var state = level.getBlockState(slot);
                if (state.isAir()) {
                    level.setBlock(slot, vatBlock.defaultBlockState(), 3);
                    state = level.getBlockState(slot);
                }
                if (state.is(vatBlock) && state.getValue(JellyVatBlock.JELLY_TYPE) != type) {
                    level.setBlock(slot, state.setValue(JellyVatBlock.JELLY_TYPE, type), 3);
                }
            }
        }

        // Trickle: surplus above the working reserve flows into vats with free space (royal: royal chambers first).
        // The first sync after load has no budget cap - the catch-up fill for what accrued while unloaded.
        boolean catchUp = CAUGHT_UP
            .computeIfAbsent(location, $ -> java.util.Collections.synchronizedSet(java.util.EnumSet.noneOf(JellyType.class)))
            .add(type);
        int budget = catchUp ? Integer.MAX_VALUE : TRICKLE_PER_CYCLE;
        int surplus = bankGet(location, type) - BANK_WORKING_RESERVE;
        if (surplus <= 0) {
            return;
        }
        int moved = 0;
        outer:
        for (ChunkPos chamber : chambers) {
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var slot : HiveChamberSlots.vatSlots(level, location, chamber)) {
                if (moved >= budget || moved >= surplus) {
                    break outer;
                }
                if (!(level.getBlockEntity(slot) instanceof JellyVatBlockEntity vat)) {
                    continue;
                }
                int space = JellyVatBlockEntity.MAX_FILL - vat.getFillLevel();
                if (space <= 0) {
                    continue;
                }
                int add = Math.min(space, Math.min(budget, surplus) - moved);
                vat.setFillLevel(vat.getFillLevel() + add);
                moved += add;
            }
        }
        if (moved > 0) {
            bankSet(location, type, bankGet(location, type) - moved);
        }
    }

    /**
     * Whether the bank plus this hive's loaded vats hold {@code needed} jelly of this type, without moving any. Spend
     * sites ask this alongside their other gates and call a cover method only once the spend is certain, so vats are
     * not drained into the bank for a purchase that then fails (the next sync would only trickle it back). An
     * irradiated hive never draws on its vats, so only its bank counts.
     */
    public static boolean canCover(ServerLevel level, HiveLocation location, int needed, JellyType type) {
        var have = bankGet(location, type);
        if (have >= needed) {
            return true;
        }
        if (IrradiatedHiveRules.isIrradiated(location)) {
            return false;
        }
        for (ChunkPos chamber : chambersFor(level, location, type)) {
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var slot : HiveChamberSlots.vatSlots(level, location, chamber)) {
                if (level.getBlockEntity(slot) instanceof JellyVatBlockEntity vat) {
                    have += vat.getFillLevel();
                    if (have >= needed) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Overload resolving the location's level from the server (spend sites often lack a level in scope). */
    public static void coverShortfall(MinecraftServer server, HiveLocation location, int needed) {
        var level = server.getLevel(location.dimension());
        if (level != null) {
            coverShortfall(level, location, needed);
        }
    }

    /** Royal-bank shortfall cover: vaults drain before royal chambers - the queen's stores go last. */
    public static void coverShortfall(ServerLevel level, HiveLocation location, int needed) {
        // A converted hive never draws from its vats.
        if (IrradiatedHiveRules.isIrradiated(location)) {
            return;
        }

        cover(level, location, needed, JellyType.ROYAL);
    }

    /** Scourge-bank shortfall cover from the scourge chamber's vats. */
    public static void coverScourgeShortfall(MinecraftServer server, HiveLocation location, int needed) {
        var level = server.getLevel(location.dimension());
        if (level != null) {
            cover(level, location, needed, JellyType.SCOURGE);
        }
    }

    private static void cover(ServerLevel level, HiveLocation location, int needed, JellyType type) {
        // Every shortfall path funnels through here, so one gate covers royal and scourge and both overloads of each.
        if (IrradiatedHiveRules.isIrradiated(location)) {
            return;
        }

        int missing = needed - bankGet(location, type);
        if (missing <= 0) {
            return;
        }
        var chambers = chambersFor(level, location, type);
        java.util.Collections.reverse(chambers); // royal: vaults first, royal chambers last
        int withdrawn = 0;
        for (ChunkPos chamber : chambers) {
            if (withdrawn >= missing) {
                break;
            }
            if (!level.isLoaded(chamber.getWorldPosition())) {
                continue;
            }
            for (var slot : HiveChamberSlots.vatSlots(level, location, chamber)) {
                if (withdrawn >= missing) {
                    break;
                }
                if (!(level.getBlockEntity(slot) instanceof JellyVatBlockEntity vat) || vat.getFillLevel() <= 0) {
                    continue;
                }
                int take = Math.min(vat.getFillLevel(), missing - withdrawn);
                vat.setFillLevel(vat.getFillLevel() - take);
                withdrawn += take;
            }
        }
        if (withdrawn > 0) {
            bankSet(location, type, bankGet(location, type) + withdrawn);
        }
    }

    private static int bankGet(HiveLocation location, JellyType type) {
        return type == JellyType.ROYAL ? location.royalJelly() : location.scourgeJelly();
    }

    private static void bankSet(HiveLocation location, JellyType type, int value) {
        if (type == JellyType.ROYAL) {
            location.setRoyalJelly(value);
        } else {
            location.setScourgeJelly(value);
        }
    }

    /**
     * The chambers displaying a bank. ROYAL: royal chambers first (fill first, drain last), then vaults. SCOURGE: the
     * scourge chamber(s). Stable order.
     */
    private static List<ChunkPos> chambersFor(ServerLevel level, HiveLocation location, JellyType type) {
        // Build-free: scattered vat clusters instead of vault chambers. They exist so NukeConversion has vats to
        // retint, and
        // they double as loot. Every vat operation goes through this method, so routing the mode here covers them all.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            var center = new ChunkPos(location.centerPos());
            var clusters = type == JellyType.ROYAL
                ? com.alien.common.gameplay.hive.config.BuildFreeClusters.jellyClusterChunks(location, center)
                : com.alien.common.gameplay.hive.config.BuildFreeClusters.scourgeClusterChunks(location, center);
            for (var cluster : clusters) {
                if (level.isLoaded(cluster.getWorldPosition())) {
                    com.alien.common.gameplay.hive.config.BuildFreeClusters
                        .stampJellyCluster(level, location, cluster);
                }
            }
            return clusters;
        }

        var primary = new ArrayList<ChunkPos>();
        var secondary = new ArrayList<ChunkPos>();
        for (var entry : location.structurePieceByChunk().entrySet()) {
            if (type == JellyType.ROYAL) {
                if (entry.getValue().contains("chamber_jelly_royal")) {
                    primary.add(entry.getKey());
                } else if (entry.getValue().contains("chamber_jelly_vault")) {
                    secondary.add(entry.getKey());
                }
            } else if (entry.getValue().contains("chamber_scourge")) {
                primary.add(entry.getKey());
            }
        }
        primary.sort((a, b) -> Long.compare(a.toLong(), b.toLong()));
        secondary.sort((a, b) -> Long.compare(a.toLong(), b.toLong()));
        primary.addAll(secondary);
        return primary;
    }
}
