package com.alien.common.gameplay.block.resin;

import com.alien.common.registry.tag.AlienBlockTags;
import com.blib.api.common.server.v1.ServerScheduler;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What counts as FIRE for resin, and resin burning beside fire that is not vanilla's.
 * <p>
 * 🚨 Oct 24 - [stated] "a compat issue fire when burnt is installed doesnt seem to count as fire for burning things for
 * example our resin. please add compat for this." Two holes, both found in Burnt's own jars (Fabric 0.1.6.3 and
 * NeoForge "Burnt Basic" 1.10.5.3):
 * </p>
 * <ol>
 * <li>Burnt's flames (wood fire, stairs fire, grass flames, smouldering crops and the rest) are their own blocks, in
 * Burnt's own {@code burnt:fire} tag and NOT in {@code minecraft:fire} - so "is there fire next to this resin?" said
 * no.</li>
 * <li>They are not vanilla fire blocks either: they do not consume the blocks around them the way vanilla fire does, so
 * resin beside them was never even removed for the burn to happen.</li>
 * </ol>
 * <p>
 * So: {@code avp_alien:resin_burners} - vanilla's fire tag plus Burnt's (optional, so nothing breaks without Burnt) -
 * is what counts as fire, and a data pack can add any other mod's flames to it. And resin that finds itself beside a
 * NON-vanilla burner is consumed by it after a few seconds, the way vanilla fire would have consumed it - and the
 * resin's own removal hooks turn it to basalt in its own shape (BurntResin), veins and webs burn away, nodes become
 * basalt, exactly as with vanilla fire. Vanilla fire is left to do exactly what it always did. Nether resin is
 * fire-native and never burns.
 * </p>
 */
public final class ResinFire {

    public static final TagKey<Block> RESIN_BURNERS = TagKey.create(
        Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("avp_alien", "resin_burners")
    );

    /** How long resin sits beside a non-vanilla flame before it burns: 2-4 seconds, like vanilla fire's pace. */
    private static final int MIN_DELAY_MS = 2_000;

    private static final int EXTRA_DELAY_MS = 2_000;

    /**
     * Burns already waiting (key to the game tick it was queued), so a flame flickering beside the same resin never
     * queues it twice.
     * <p>
     * ⚠ An entry older than {@link #PENDING_EXPIRY_TICKS} is treated as gone. ServerScheduler DROPS its queue when the
     * world is left, so a burn queued just before quitting never runs and never removes its key - without the expiry,
     * that resin could never burn again in the next session (the map is static and outlives the world).
     * </p>
     */
    private static final Map<String, Long> PENDING = new ConcurrentHashMap<>();

    private static final long PENDING_EXPIRY_TICKS = 200L;

    private ResinFire() {}

    /** Whether any fire - vanilla's or a burner's - touches this block. */
    public static boolean isFireAdjacent(Level level, BlockPos pos) {
        for (var direction : Direction.values()) {
            var neighbour = level.getBlockState(pos.relative(direction));
            if (neighbour.is(BlockTags.FIRE) || neighbour.is(RESIN_BURNERS)) {
                return true;
            }
        }
        return false;
    }

    /** A burner that vanilla fire's own burning does not cover. */
    private static boolean isForeignBurner(BlockState state) {
        return state.is(RESIN_BURNERS) && !state.is(BlockTags.FIRE);
    }

    private static boolean burns(BlockState state) {
        return state.is(AlienBlockTags.RESIN) && !state.is(AlienBlockTags.NETHER_RESIN);
    }

    /** A block was placed: a burner lights the resin around it; resin placed beside a burner catches. */
    public static void onPlaced(BlockState placed, Level level, BlockPos pos) {
        if (level.isClientSide) {
            return;
        }
        if (isForeignBurner(placed)) {
            for (var direction : Direction.values()) {
                var neighbour = pos.relative(direction);
                if (burns(level.getBlockState(neighbour))) {
                    schedule(level, neighbour);
                }
            }
        } else if (burns(placed)) {
            checkResin(placed, level, pos);
        }
    }

    /** Something next to this resin changed: if it is now a burner, it catches. */
    public static void checkResin(BlockState resin, Level level, BlockPos pos) {
        if (level.isClientSide || !burns(resin)) {
            return;
        }
        for (var direction : Direction.values()) {
            if (isForeignBurner(level.getBlockState(pos.relative(direction)))) {
                schedule(level, pos);
                return;
            }
        }
    }

    private static void schedule(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        var target = pos.immutable();
        var key = serverLevel.dimension().location() + "|" + target.asLong();
        var now = serverLevel.getGameTime();
        var queued = PENDING.get(key);

        if (queued != null && now - queued < PENDING_EXPIRY_TICKS && now >= queued) {
            return;
        }

        PENDING.put(key, now);
        var delay = MIN_DELAY_MS + serverLevel.getRandom().nextInt(EXTRA_DELAY_MS);
        ServerScheduler.schedule(() -> {
            PENDING.remove(key);
            try {
                burn(serverLevel, target);
            } catch (RuntimeException exception) {
                com.alien.Alien.LOGGER.warn("avp_alien: resin at {} could not burn", target, exception);
            }
        }, Duration.ofMillis(delay));
    }

    /** The burn itself - only if the resin is still there and a flame still touches it. */
    private static void burn(ServerLevel level, BlockPos pos) {
        if (!level.isLoaded(pos)) {
            return;
        }
        var state = level.getBlockState(pos);
        if (!burns(state) || !isFireAdjacent(level, pos)) {
            return;
        }
        // Consumed exactly as vanilla fire consumes it: removed, with a flame beside it. The resin's own removal hooks
        // then do the rest, the same as they always have for vanilla fire - basalt in its own shape (and the hive's
        // repair cooldown), nodes to basalt, veins and webs gone. One burning rule, not two.
        level.removeBlock(pos, false);
    }
}
