package com.alien.common.gameplay.block.entity.jelly;

import com.alien.common.gameplay.block.jelly.JellyType;
import com.alien.common.gameplay.block.jelly.JellyVatBlock;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * A jelly vat: a floor block that visibly fills with jelly. The fill level (0..{@link #MAX_FILL}) lives here because it
 * changes often; the jelly type is a block-state property ({@link JellyVatBlock#JELLY_TYPE}) so structure palettes can
 * read it. Rising plays a slime place sound, falling a slime break sound; the level syncs to clients for the renderer.
 */
public class JellyVatBlockEntity extends BlockEntity {

    public static final int MAX_FILL = 9;

    private static final String TAG_FILL_LEVEL = "FillLevel";

    private static final String TAG_COMMITTED = "TypeCommitted";

    private static final String TAG_HIVE_VISIBLE = "HiveVisible";

    private static final String TAG_STRAIN = "Strain";

    private int fillLevel;

    /**
     * Whether the jelly type is locked in. A player-placed vat starts uncommitted and its first fill commits the type;
     * emptying it clears the commitment. Structure-placed vats commit once they hold jelly.
     */
    private boolean typeCommitted;

    /** Whether the hive may see this vat as jelly storage. Set for player-placed vats; nothing reads it yet. */
    private boolean hiveVisible;

    /**
     * Which hive strain this vat belongs to; cosmetic only (picks the shell texture), so unlike the flags above it is
     * synced. Adopted from the owning hive's chunk; a vat outside any hive stays NORMAL.
     */
    private AlienVariant strain = AlienVariant.NORMAL;

    public JellyVatBlockEntity(BlockPos pos, BlockState state) {
        super(AlienBlockEntityTypes.JELLY_VAT.get(), pos, state);
    }

    public int getFillLevel() {
        return fillLevel;
    }

    public boolean isTypeCommitted() {
        return typeCommitted;
    }

    public boolean isHiveVisible() {
        return hiveVisible;
    }

    /** Marks this vat as hive-visible storage (groundwork for the jelly economy). */
    public void setHiveVisible(boolean hiveVisible) {
        this.hiveVisible = hiveVisible;
        setChanged();
    }

    /** The jelly type this vat holds, read from its block state. */
    public JellyType getJellyType() {
        return getBlockState().getValue(JellyVatBlock.JELLY_TYPE);
    }

    /**
     * Sets the fill level (clamped to 0..{@link #MAX_FILL}). Plays a slime place/break sound when the level
     * rises/falls, syncs the change to clients, and marks the block entity dirty. No-op if the level is unchanged.
     */
    public void setFillLevel(int newLevel) {
        int clamped = Math.max(0, Math.min(MAX_FILL, newLevel));
        if (clamped == fillLevel) {
            return;
        }
        boolean rising = clamped > fillLevel;
        this.fillLevel = clamped;

        if (level != null && !level.isClientSide) {
            var sound = rising ? SoundEvents.SLIME_BLOCK_PLACE : SoundEvents.SLIME_BLOCK_BREAK;
            level.playSound(null, getBlockPos(), sound, SoundSource.BLOCKS, 0.8F, 1.0F);
            setChanged();
            level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    /** Raises the fill by one level (the bank-trickle step). */
    public void addOneLevel() {
        setFillLevel(fillLevel + 1);
    }

    /** Lowers the fill by one level (the drain step). */
    public void removeOneLevel() {
        setFillLevel(fillLevel - 1);
    }

    public boolean isFull() {
        return fillLevel >= MAX_FILL;
    }

    public boolean isEmpty() {
        return fillLevel <= 0;
    }

    /**
     * Commits this vat to a jelly type (updates the block-state property and locks it). Called on the first fill of an
     * uncommitted vat. No-op if already committed to that type; ignored if the requested type differs from a committed
     * one (callers should check {@link #canAccept(JellyType)} first).
     */
    public void commitType(JellyType type) {
        if (typeCommitted && getJellyType() == type) {
            return;
        }
        this.typeCommitted = true;
        adoptHiveStrain();
        if (level != null && getJellyType() != type) {
            level.setBlock(getBlockPos(), getBlockState().setValue(JellyVatBlock.JELLY_TYPE, type), Block.UPDATE_CLIENTS);
        }
        setChanged();
    }

    public AlienVariant getStrain() {
        return strain;
    }

    /**
     * Vats that joined a server level before the hive registry was built. Spawn and force-loaded chunks load before
     * factions do, so their lookup would find no hive and reset the strain to normal; they wait here instead and are
     * handled by {@link #onHiveRegistryBuilt} once factions load.
     */
    private static final java.util.List<JellyVatBlockEntity> AWAITING_REGISTRY = new java.util.ArrayList<>();

    /**
     * Adopts the hive strain whenever the block entity joins a level, so fresh, player-placed and existing vats all
     * pick up the right shell (and re-adopt after a hive is converted). setLevel rather than onLoad: onLoad is a
     * NeoForge patch and is not available in the common module.
     */
    @Override
    public void setLevel(net.minecraft.world.level.Level level) {
        super.setLevel(level);
        if (level instanceof ServerLevel && !HiveLocationRegistry.INSTANCE.hasRebuilt()) {
            synchronized (AWAITING_REGISTRY) {
                AWAITING_REGISTRY.add(this);
            }
            return;
        }
        adoptHiveStrain();
        catchUpOnStrainConversion();
    }

    /** Runs the strain adopt and conversion catch-up for vats that loaded before the hive registry was built. */
    public static void onHiveRegistryBuilt(net.minecraft.server.MinecraftServer server) {
        java.util.List<JellyVatBlockEntity> pending;
        synchronized (AWAITING_REGISTRY) {
            if (AWAITING_REGISTRY.isEmpty()) {
                return;
            }
            pending = new java.util.ArrayList<>(AWAITING_REGISTRY);
            AWAITING_REGISTRY.clear();
        }

        for (var vat : pending) {
            if (vat.isRemoved() || !(vat.level instanceof ServerLevel serverLevel) || serverLevel.getServer() != server) {
                continue;
            }
            if (serverLevel.getBlockEntity(vat.getBlockPos()) != vat) {
                continue;
            }
            vat.adoptHiveStrain();
            vat.catchUpOnStrainConversion();
        }
    }

    /** Drops waiting vats when the server stops, so a closed world is not kept in memory. */
    public static void clearAwaitingRegistry() {
        synchronized (AWAITING_REGISTRY) {
            AWAITING_REGISTRY.clear();
        }
    }

    /**
     * Finishes a conversion this vat missed while unloaded: {@code NukeConversion.convertVats} only reaches loaded
     * chunks. A vat now in an irradiated hive but still committed to another type halves its fill and becomes
     * irradiated, which makes a second run a no-op. Deferred to the next tick, since {@link #commitType} writes a block
     * state and the vat is still joining the chunk; the strain is re-adopted there in case the lookup missed during
     * load.
     */
    private void catchUpOnStrainConversion() {
        if (!(level instanceof ServerLevel serverLevel) || serverLevel.getServer() == null) {
            return;
        }

        var server = serverLevel.getServer();

        // tell(), not execute(): execute() runs inline when called on the server thread, which re-entered setLevel
        // mid-load and recursed into a StackOverflowError.
        server.tell(new TickTask(server.getTickCount() + 1, () -> {
            // Re-check everything: between scheduling and running, the vat may have been broken or replaced.
            if (isRemoved() || !(this.level instanceof ServerLevel liveLevel)) {
                return;
            }
            if (liveLevel.getBlockEntity(getBlockPos()) != this) {
                return;
            }

            adoptHiveStrain();

            if (strain != AlienVariant.IRRADIATED || getJellyType() == JellyType.IRRADIATED) {
                return;
            }

            if (fillLevel > 0) {
                setFillLevel(fillLevel / 2);
            }
            commitType(JellyType.IRRADIATED);
        }));
    }

    /**
     * Takes the strain of whichever hive owns this chunk, if any. Server side only; pushes a block update so the client
     * renderer picks up the new shell.
     */
    public void adoptHiveStrain() {
        if (!(level instanceof ServerLevel serverLevel)) {
            return;
        }
        // Before factions load the registry is empty and every vat would read as normal; keep the saved strain.
        if (!HiveLocationRegistry.INSTANCE.hasRebuilt()) {
            return;
        }

        var location = HiveLocationRegistry.INSTANCE.getByChunk(serverLevel.dimension(), new ChunkPos(getBlockPos()));
        var variant = location == null ? AlienVariant.NORMAL : location.lineageVariantOrNull();
        var resolved = variant == null ? AlienVariant.NORMAL : variant;
        if (resolved == strain) {
            return;
        }

        this.strain = resolved;
        setChanged();
        serverLevel.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    /** True if this vat can accept the given jelly type: either uncommitted, or committed to that same type. */
    public boolean canAccept(JellyType type) {
        return !typeCommitted || getJellyType() == type;
    }

    /** Empties the vat and clears its type commitment so it can be re-typed. Plays the drain sound if it held jelly. */
    public void emptyAndUncommit() {
        setFillLevel(0);
        this.typeCommitted = false;
        setChanged();
    }

    @Override
    protected void loadAdditional(@NotNull CompoundTag tag, @NotNull HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        this.fillLevel = Math.max(0, Math.min(MAX_FILL, tag.getInt(TAG_FILL_LEVEL)));
        this.typeCommitted = tag.getBoolean(TAG_COMMITTED);
        this.hiveVisible = tag.getBoolean(TAG_HIVE_VISIBLE);
        this.strain = AlienVariant.getById(tag.getInt(TAG_STRAIN)).unwrapOr(AlienVariant.NORMAL);
    }

    @Override
    protected void saveAdditional(@NotNull CompoundTag tag, @NotNull HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        tag.putInt(TAG_FILL_LEVEL, fillLevel);
        tag.putBoolean(TAG_COMMITTED, typeCommitted);
        tag.putBoolean(TAG_HIVE_VISIBLE, hiveVisible);
        tag.putInt(TAG_STRAIN, strain.getId());
    }

    @Override
    public @NotNull CompoundTag getUpdateTag(@NotNull HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt(TAG_FILL_LEVEL, fillLevel);
        // The shell texture is chosen client side, so the strain has to ride along with the fill level.
        tag.putInt(TAG_STRAIN, strain.getId());
        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
