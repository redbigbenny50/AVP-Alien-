package com.alien.common.gameplay.entity.acid;

import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienBlockTags;
import com.blib.api.common.block.v1.BlockBreakProgressManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

public class AcidBlockDamageUtil {

    /**
     * Blocks that resist acid three times longer (avp_human's composite, steel and plastic). Named by id so avp_alien
     * needs nothing from avp_human; without it the tag is just empty.
     */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> ACID_RESISTANT_3X =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.BLOCK,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "acid_resistant_3x")
        );

    /** How much slower acid eats an {@link #ACID_RESISTANT_3X} block. */
    private static final float ACID_RESISTANT_3X_FACTOR = 3.0F;

    /**
     * Acid eats blocks every {@value} ticks on the server, each bite that many times larger and ageing the acid as
     * much, so melt speed and lifetime are unchanged. Also cuts the crack-progress packets sent to nearby players by
     * the same factor. The client keeps its every-tick smoke.
     */
    static final int SERVER_BITE_INTERVAL_TICKS = 4;

    public static void damageBlocks(Acid acid) {
        var level = acid.level();

        // Offset by id so a splash of pools does not all bite on the same tick.
        if (!level.isClientSide && (acid.tickCount + acid.getId()) % SERVER_BITE_INTERVAL_TICKS != 0) {
            return;
        }

        BlockPos.betweenClosedStream(acid.getBoundingBox().inflate(0, 0.1, 0))
            .filter(blockPos -> canAcidDestroyBlock(acid, blockPos, level))
            .forEach(blockPos -> tryDestroyBlock(acid, blockPos, level));
    }

    private static void tryDestroyBlock(Acid acid, BlockPos blockPos, Level level) {
        if (!level.isClientSide) {
            if (acid.isInWater() || !acid.onGround()) {
                return;
            }

            // Acid eats blocks only where mobs may grief: not with mobGriefing off, and not in a player's claim.
            if (!mayEat(level, blockPos)) {
                return;
            }

            damageBlock(acid, blockPos, level);
        } else {
            spawnClientSideParticles(acid, level);
        }
    }

    private static void damageBlock(Acid acid, BlockPos blockPos, Level level) {
        var blockStateBeforeDamage = level.getBlockState(blockPos);
        var amount = 0.2F * acid.getMultiplier() * SERVER_BITE_INTERVAL_TICKS;

        // Acid-resistant blocks take a third of the damage per tick, so they last exactly three times as long.
        if (blockStateBeforeDamage.is(ACID_RESISTANT_3X)) {
            amount /= ACID_RESISTANT_3X_FACTOR;
        }

        var result = BlockBreakProgressManager.damage(level, blockPos, amount);

        switch (result) {
            case DAMAGED -> {

                if (acid.isNetherAfflicted()) {
                    var above = blockPos.above();

                    if (level.getBlockState(above).isAir()) {
                        level.setBlockAndUpdate(above, Blocks.FIRE.defaultBlockState());
                    }
                }
            }
            case DESTROYED -> {
                if (acid.isIrradiated()) {
                    // Freezing blood: veins and webs it destroys simply perish; solid nether resin becomes
                    // netherrack; anything else it eats through freezes over as blue ice.
                    if (
                        blockStateBeforeDamage.is(AlienBlockTags.RESIN_VEINS)
                            || blockStateBeforeDamage.is(AlienBlockTags.RESIN_WEBS)
                    ) {
                        break;
                    }

                    // A nether resin facade keeps its shape, disguised as netherrack.
                    if (
                        blockStateBeforeDamage.getBlock() instanceof com.alien.common.gameplay.block.resin.facade.ResinFacadeBlock
                            && blockStateBeforeDamage.is(AlienBlockTags.NETHER_RESIN)
                    ) {
                        com.alien.common.gameplay.block.resin.facade.ResinFacades.burnOrFreeze(
                            level,
                            blockPos,
                            blockStateBeforeDamage,
                            true
                        );
                        break;
                    }

                    // Nether resin freezes to netherrack in its own shape (BurntResin).
                    var frozenState = blockStateBeforeDamage.is(AlienBlockTags.NETHER_RESIN)
                        ? com.alien.common.gameplay.block.resin.BurntResin.frozen(blockStateBeforeDamage)
                        : Blocks.BLUE_ICE.defaultBlockState();

                    level.setBlockAndUpdate(blockPos, frozenState);
                }
            }
        }

        if (result != BlockBreakProgressManager.Result.NOT_DAMAGED) {
            // One bite covers several ticks, so a 1-in-10 roll per bite keeps the burn sound at its usual rate.
            if (acid.getRandom().nextInt(10) == 0) {
                level.playSound(null, acid, AlienSoundEvents.BLOCK_ACID_BURN.get(), SoundSource.NEUTRAL, 1F, 1F);
            }

            for (var i = 0; i < SERVER_BITE_INTERVAL_TICKS; i++) {
                acid.age();
            }
        }
    }

    private static boolean mayEat(Level level, BlockPos blockPos) {
        if (!level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_MOBGRIEFING)) {
            return false;
        }

        return !(level instanceof net.minecraft.server.level.ServerLevel serverLevel)
            || !com.alien.Alien.MOD.territory().isPlayerClaimed(serverLevel, new net.minecraft.world.level.ChunkPos(blockPos));
    }

    private static void spawnClientSideParticles(Acid acid, Level level) {
        if (acid.isIrradiated()) {
            return;
        }

        level.addAlwaysVisibleParticle(
            ParticleTypes.SMOKE,
            acid.getRandomX(0.5),
            acid.getRandomY(),
            acid.getRandomZ(0.5),
            0,
            0,
            0
        );
    }

    private static boolean canAcidDestroyBlock(Acid acid, BlockPos blockPos, Level level) {
        var blockState = level.getBlockState(blockPos);

        // Nor anything that holds things: the block is broken without drops, so a shulker box or a modded storage block
        // lost everything in it. Every xenomorph breaking path skips block entities for the same reason.
        if (blockState.isAir() || blockState.hasBlockEntity()) {
            return false;
        }

        if (acid.isNetherAfflicted()) {
            return !blockState.is(AlienBlockTags.NETHER_ACID_IMMUNE);
        }

        if (acid.isIrradiated()) {
            // Nether resin is excluded from the irradiated-blood immunity: the freezing blood turns it to netherrack
            // (see damageBlock).
            return blockState.is(AlienBlockTags.NETHER_RESIN) || !blockState.is(AlienBlockTags.IRRADIATED_ACID_IMMUNE);
        }

        return !blockState.is(AlienBlockTags.ACID_IMMUNE);
    }
}
