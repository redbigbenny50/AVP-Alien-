package com.alien.common.gameplay.hive.structure;

import com.alien.common.gameplay.block.resin.BurntResin;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLocationSpawnGate;
import com.alien.common.registry.tag.AlienBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * [stated] Oct 20 - the burnt-resin repair cooldown, to give a player who burns or freezes a hive a chance to clean up
 * and weaken it before it heals:
 * <ul>
 * <li>Whenever resin inside a hive's claim converts (burns to basalt, freezes to netherrack - any shape, any source),
 * that hive's ONE hive-wide timer is set to two Minecraft days. More burning resets it to the full two days again.</li>
 * <li>While it runs, nothing of the hive's may put resin back over a spot that still holds a burnt piece
 * ({@link BurntResin#BURNT_RESIN}): repair, upkeep, room stamps, carving, node spread - all of it. A spot that is no
 * longer a burnt piece (a player broke it, it became air or anything else) is the hive's to rebuild at once.</li>
 * <li>It counts down only while the hive is at peace: it is PAUSED while any of its xenos inside the claim has a live
 * target that is also inside the claim. Xenos fighting outside the claim do not pause it.</li>
 * </ul>
 * One integer per hive, saved with it; checked once a second. The hold is enforced in one place - every resin placement
 * over a burnt piece goes through {@code Level.setBlock} (MixinLevel_BurntResinHold) - so no rebuild path can slip past
 * it.
 */
public final class HiveBurnCooldown {

    /** Two Minecraft days. */
    public static final int COOLDOWN_TICKS = 2 * 24000;

    /** The countdown runs once a second. */
    public static final int TICK_INTERVAL = 20;

    private HiveBurnCooldown() {}

    /** Resin at this spot has just burnt or frozen: the hive whose claim it is in starts (or restarts) its cooldown. */
    public static void onConverted(Level level, BlockPos pos) {
        if (level.isClientSide) {
            return;
        }

        var location = HiveLocationSpawnGate.locationContaining(level, pos);

        if (location != null) {
            location.setBurnRepairCooldownTicks(COOLDOWN_TICKS);
        }
    }

    /**
     * Whether placing {@code next} over {@code current} at this spot is a hive rebuilding over its burnt resin while
     * its cooldown runs - which must not happen. Only RESIN going onto a BURNT piece is ever held.
     */
    public static boolean holds(Level level, BlockPos pos, BlockState current, BlockState next) {
        if (!next.is(AlienBlockTags.RESIN) || !current.is(BurntResin.BURNT_RESIN)) {
            return false;
        }

        var location = HiveLocationSpawnGate.locationContaining(level, pos);
        return location != null && location.burnRepairCooldownTicks() > 0;
    }

    /** Once a second from the loaded-hive tick: count down, unless the hive is fighting inside its own claim. */
    public static void tick(ServerLevel level, HiveLocation location, long cadenceTick) {
        if (location.burnRepairCooldownTicks() <= 0 || cadenceTick % TICK_INTERVAL != 0) {
            return;
        }

        if (isFightingInClaim(level, location)) {
            return;
        }

        location.setBurnRepairCooldownTicks(location.burnRepairCooldownTicks() - TICK_INTERVAL);
    }

    /** Any loaded member standing in the claim with a live target that is also in the claim. */
    private static boolean isFightingInClaim(ServerLevel level, HiveLocation location) {
        var claim = location.claimedChunks();

        for (var members : location.loadedMembersByType().values()) {
            for (var uuid : members) {
                if (!(level.getEntity(uuid) instanceof Mob member) || !member.isAlive()) {
                    continue;
                }

                LivingEntity target = member.getTarget();

                if (target == null || !target.isAlive()) {
                    continue;
                }

                if (claim.contains(new ChunkPos(member.blockPosition())) && claim.contains(new ChunkPos(target.blockPosition()))) {
                    return true;
                }
            }
        }

        return false;
    }
}
