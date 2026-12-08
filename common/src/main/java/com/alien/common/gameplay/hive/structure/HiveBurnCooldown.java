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
 * Burnt-resin repair cooldown: gives a player who burns or freezes a hive time to clean up before it heals. Whenever
 * resin in a claim converts, that hive's single timer is set to two MC days (reset on every new burn). While it runs,
 * nothing of the hive's may put resin back over a burnt piece ({@link BurntResin#BURNT_RESIN}); spots no longer burnt
 * can be rebuilt at once. It pauses while any of its xenos in the claim targets something also in the claim. Enforced
 * in one place, {@code Level.setBlock} (MixinLevel_BurntResinHold), so no rebuild path slips past.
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
     * Whether placing {@code next} over {@code current} here is the hive rebuilding over burnt resin during its
     * cooldown. Only resin going onto a burnt piece is held.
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
