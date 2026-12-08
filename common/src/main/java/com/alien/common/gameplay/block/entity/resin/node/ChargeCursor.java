package com.alien.common.gameplay.block.entity.resin.node;

import com.alien.common.gameplay.block.entity.resin.node.behavior.VeinSpreadBehavior;
import com.alien.common.registry.init.AlienSoundEvents;
import com.google.common.collect.Lists;
import com.google.common.collect.Sets;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.MultifaceBlock;
import org.jetbrains.annotations.Nullable;

import java.util.Optional;
import java.util.Set;

public class ChargeCursor {

    private static final Codec<Set<Direction>> DIRECTION_SET = Direction.CODEC.listOf()
        .xmap(list -> Sets.newEnumSet(list, Direction.class), Lists::newArrayList);

    private static final Codec<SpreadCost> SPREAD_COST_CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            ResourceLocation.CODEC.fieldOf("location_id").forGetter(SpreadCost::locationId),
            Codec.INT.fieldOf("biomass_cost").forGetter(SpreadCost::biomassCost)
        )
            .apply(instance, SpreadCost::new)
    );

    public static final Codec<ChargeCursor> CODEC = RecordCodecBuilder.create(
        instance -> instance.group(
            BlockPos.CODEC.fieldOf("pos").forGetter(ChargeCursor::getPos),
            Codec.intRange(0, 1000).fieldOf("charge").orElse(0).forGetter(ChargeCursor::getCharge),
            Codec.intRange(0, 1).fieldOf("decay_delay").orElse(1).forGetter(ChargeCursor::getDecayDelay),
            Codec.intRange(0, Integer.MAX_VALUE)
                .fieldOf("update_delay")
                .orElse(0)
                .forGetter(chargeCursor -> chargeCursor.updateDelayInTicks),
            DIRECTION_SET.lenientOptionalFieldOf("facings").forGetter(chargeCursor -> Optional.ofNullable(chargeCursor.getFacingData())),
            SPREAD_COST_CODEC.optionalFieldOf("spread_cost").forGetter(chargeCursor -> Optional.ofNullable(chargeCursor.getSpreadCost()))
        )
            .apply(instance, ChargeCursor::new)
    );

    private BlockPos pos;

    int charge;

    private int updateDelayInTicks;

    private int decayDelay;

    @Nullable
    private Set<Direction> facings;

    @Nullable
    private SpreadCost spreadCost;

    private ChargeCursor(
        BlockPos blockPos,
        int charge,
        int decayDelay,
        int updateDelayInTicks,
        Optional<Set<Direction>> facingsOptional,
        Optional<SpreadCost> spreadCost
    ) {
        this.pos = blockPos;
        this.charge = charge;
        this.decayDelay = decayDelay;
        this.updateDelayInTicks = updateDelayInTicks;
        this.facings = facingsOptional.orElse(null);
        this.spreadCost = spreadCost.orElse(null);
    }

    public ChargeCursor(BlockPos blockPos, int i) {
        this(blockPos, i, null);
    }

    public ChargeCursor(BlockPos blockPos, int charge, @Nullable SpreadCost spreadCost) {
        this(blockPos, charge, 1, 0, Optional.empty(), Optional.ofNullable(spreadCost));
    }

    public void update(
        LevelAccessor levelAccessor,
        BlockPos nodePos,
        RandomSource randomSource,
        ResinSpreader resinSpreader
    ) {
        if (!shouldUpdate(levelAccessor, nodePos)) {
            return;
        }

        if (updateDelayInTicks > 0) {
            updateDelayInTicks--;
            return;
        }

        var blockState = levelAccessor.getBlockState(pos);
        // Falls back to the default resin spread behaviour when the block state defines none.
        var resinBehavior = ChargeCursorUtil.getSpreadBehavior(blockState);

        if (resinBehavior.attemptSpreadVein(nodePos, levelAccessor, pos, blockState, facings)) {
            resinSpreader.recordSuccessfulConversion(this);

            if (resinBehavior.canChangeBlockStateOnSpread()) {
                blockState = levelAccessor.getBlockState(pos);
                resinBehavior = ChargeCursorUtil.getSpreadBehavior(blockState);
            }

            levelAccessor.playSound(null, pos, AlienSoundEvents.BLOCK_RESIN_SPREAD.get(), SoundSource.BLOCKS, 1.0F, 1.0F);
        }

        this.charge = resinBehavior.attemptUseCharge(this, levelAccessor, nodePos, randomSource, resinSpreader);

        if (charge > 0) {
            var validMovementPos = ChargeCursorUtil.getValidMovementPos(levelAccessor, pos, randomSource);

            if (validMovementPos != null) {
                this.pos = validMovementPos.immutable();
                blockState = levelAccessor.getBlockState(validMovementPos);
            }

            if (blockState.getBlock() instanceof VeinSpreadBehavior) {
                this.facings = MultifaceBlock.availableFaces(blockState);
            }

            this.decayDelay = resinBehavior.updateDecayDelay(decayDelay);
            this.updateDelayInTicks = resinBehavior.getResinSpreadDelayInTicks();
        }
    }

    private boolean shouldUpdate(LevelAccessor levelAccessor, BlockPos blockPos) {
        return charge > 0
            && levelAccessor instanceof ServerLevel serverLevel
            // Needs charge left, a server level, and a chunk that can tick.
            && serverLevel.shouldTickBlocksAt(blockPos);
    }

    /* package-private */ void mergeWith(ChargeCursor chargeCursor) {
        this.charge = charge + chargeCursor.charge;
        chargeCursor.charge = 0;
        // Keep whichever update delay is shorter.
        this.updateDelayInTicks = Math.min(updateDelayInTicks, chargeCursor.updateDelayInTicks);
    }

    public BlockPos getPos() {
        return pos;
    }

    public int getCharge() {
        return charge;
    }

    public int getDecayDelay() {
        return decayDelay;
    }

    @Nullable
    public Set<Direction> getFacingData() {
        return facings;
    }

    @Nullable
    public SpreadCost getSpreadCost() {
        return spreadCost;
    }

    @Nullable
    SpreadCost consumeSpreadCost() {
        var cost = spreadCost;
        spreadCost = null;
        return cost;
    }

    public record SpreadCost(
        ResourceLocation locationId,
        int biomassCost
    ) {}
}
