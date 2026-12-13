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
 * What counts as fire for resin, and resin burning beside non-vanilla fire. {@code avp_alien:resin_burners} is
 * vanilla's fire tag plus Burnt's (optional); data packs can add other mods' flames. Those flames don't consume
 * neighbours like vanilla fire, so resin beside one is removed after a few seconds and its own removal hooks turn it to
 * basalt ({@link BurntResin}). Vanilla fire is untouched; nether resin never burns.
 */
public final class ResinFire {

    public static final TagKey<Block> RESIN_BURNERS = TagKey.create(
        Registries.BLOCK,
        ResourceLocation.fromNamespaceAndPath("avp_alien", "resin_burners")
    );

    /** Delay before resin beside a non-vanilla flame burns: 2-4 seconds, like vanilla fire. */
    private static final int MIN_DELAY_MS = 2_000;

    private static final int EXTRA_DELAY_MS = 2_000;

    /**
     * Queued burns (key to the game tick queued), so the same resin is never queued twice. Entries older than
     * {@link #PENDING_EXPIRY_TICKS} are ignored: ServerScheduler drops its queue when the world is left, and this
     * static map outlives the world.
     */
    private static final Map<String, Long> PENDING = new ConcurrentHashMap<>();

    private static final long PENDING_EXPIRY_TICKS = 200L;

    /**
     * Blocks a player is mining right now (a stack, since one mined block can mine others). Resin a player mines beside
     * fire was not burnt by it: the player gets the resin drop and the spot must not refill with burnt resin.
     */
    private static final ThreadLocal<java.util.ArrayDeque<BlockPos>> PLAYER_MINING =
        ThreadLocal.withInitial(java.util.ArrayDeque::new);

    private ResinFire() {}

    /** Called when a player starts destroying a block (server side). */
    public static void beginPlayerMining(BlockPos pos) {
        PLAYER_MINING.get().push(pos.immutable());
    }

    /** Called when that destroy returns. */
    public static void endPlayerMining() {
        var stack = PLAYER_MINING.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    /** Whether a player is mining this block right now, so its removal is not a burn. */
    public static boolean isPlayerMining(BlockPos pos) {
        var stack = PLAYER_MINING.get();
        return !stack.isEmpty() && stack.contains(pos);
    }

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
        // Removed like vanilla fire removes it; the resin's own removal hooks then turn it to basalt, etc.
        level.removeBlock(pos, false);
    }
}
