package com.alien.common.gameplay.block.entity.capture.anchor;

import com.alien.common.gameplay.block.capture.anchor.AnchorBlock;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.FaceAttachedHorizontalDirectionalBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * Block entity for the capture anchor. Gives the chain bind point ({@link #chainAnchorPoint()}) and owns one capture
 * chain: it stores the bound mob's UUID and keeps non-queen mobs within the chain length each tick. Queens enforce
 * their own multi-anchor restriction.
 */
public class AnchorBlockEntity extends BlockEntity implements com.blib.api.common.block.v1.StructurePlacedBlockEntity {

    /** Height of the {@code gHandle} pivot ([0, 9.8, 0]) above the mount surface, in blocks (9.8 / 16). */
    private static final double HANDLE_OFFSET = 9.8 / 16.0;

    /** Tether length for non-queen mobs, in blocks: a hard stop, not an elastic leash. */
    public static final double DEFAULT_CHAIN_LENGTH = 10.0;

    private static final String TAG_BOUND_MOB = "ChainBoundMob";

    /** The capture chain's metal (see CaptureChainMetal). Saved and sent to clients. */
    private static final String TAG_CHAIN_METAL = "ChainMetal";

    private int chainMetal;

    private static final String TAG_CLIENT_MOB_ID = "ChainMobNetId";

    private static final String TAG_CLIENT_SHACKLE_SLOT = "ChainShackleSlot";

    /** Persisted: which mob this chain holds (null = no chain). */
    @Nullable
    private UUID boundMobId;

    /** Server-side cache of the bound mob's network id, mirrored to clients for rendering (-1 = none). */
    private int boundMobNetId = -1;

    /**
     * Which queen shackle slot this anchor holds, sent to clients for the chain render. The queen re-sets it every tick
     * from her bind order. {@code -1} = not a queen shackle (chain attaches to the generic body point).
     */
    private int shackleSlot = -1;

    public AnchorBlockEntity(BlockPos pos, BlockState state) {
        super(AlienBlockEntityTypes.ANCHOR.get(), pos, state);
    }

    // ---- chain link ----------------------------------------------------------------------------------------------

    public boolean hasChain() {
        return boundMobId != null;
    }

    @Nullable
    public UUID getBoundMobId() {
        return boundMobId;
    }

    /** Network id of the bound mob for client rendering (-1 if none / not loaded). */
    public int getBoundMobNetId() {
        return boundMobNetId;
    }

    /** Queen shackle slot for the chain render (-1 = generic body attach). */
    public int getShackleSlot() {
        return shackleSlot;
    }

    /** Set by the queen each tick from her bind order; syncs to clients only when it actually changes. */
    public void setShackleSlot(int slot) {
        if (this.shackleSlot != slot) {
            this.shackleSlot = slot;
            setChanged();
            syncToClients();
        }
    }

    /** The metal of the chain on this anchor (0 = the original look). */
    public int getChainMetal() {
        return chainMetal;
    }

    /** Attach this anchor's chain to the given mob, in the original look. */
    public void bind(LivingEntity mob) {
        bind(mob, 0);
    }

    /** Attach this anchor's chain to the given mob - a capture chain of this metal (see CaptureChainMetal). */
    public void bind(LivingEntity mob, int metal) {
        this.chainMetal = com.alien.common.gameplay.capture.CaptureChainMetal.valid(metal);
        this.boundMobId = mob.getUUID();
        this.boundMobNetId = mob.getId();
        if (mob instanceof Queen queen) {
            queen.getBindManager().attach(getBlockPos());
        }
        // Chain clank, played server-side at the anchor. Every attach goes through here, so it plays once per chain.
        if (level != null && !level.isClientSide) {
            var p = getBlockPos();
            level.playSound(null, p, SoundEvents.CHAIN_PLACE, SoundSource.BLOCKS, 1.0F, 1.0F);
        }
        setChanged();
        syncToClients();
    }

    /** Drop this anchor's chain (frees the mob; the mob keeps whatever AI/state it had). */
    public void release() {
        release("no reason given");
    }

    /**
     * As {@link #release(String)}, and the chain drops at the anchor as the metal it went on as, the way a lead drops
     * when it comes off. For the anchor being broken or crouch-clicked, and the bound mob dying or going missing; those
     * paths used to free the mob and lose the chain.
     */
    public void releaseAndDrop(String reason) {
        if (!hasChain() || !(level instanceof ServerLevel server)) {
            release(reason);
            return;
        }

        var metal = getChainMetal();
        release(reason);
        net.minecraft.world.level.block.Block.popResource(
            server,
            getBlockPos(),
            com.alien.common.gameplay.capture.CaptureChainMetal.stack(metal)
        );
    }

    /** As {@link #release()}, logging the reason so a lost chain can be traced in the server log. */
    public void release(String reason) {
        if (boundMobId != null && level != null && !level.isClientSide) {
            com.alien.Alien.LOGGER.info(
                "Captivity: chain released from the anchor at {} (bound to {}) - {}",
                getBlockPos().toShortString(),
                boundMobId,
                reason
            );
        }
        if (
            boundMobId != null
                && level instanceof ServerLevel server
                && server.getEntity(boundMobId) instanceof Queen queen
        ) {
            queen.getBindManager().detach(getBlockPos());
        }
        // Chain comes off the anchor. Guarded on boundMobId so a no-op release stays silent.
        if (boundMobId != null && level != null && !level.isClientSide) {
            level.playSound(null, getBlockPos(), SoundEvents.CHAIN_BREAK, SoundSource.BLOCKS, 1.0F, 1.0F);
        }
        this.boundMobId = null;
        this.boundMobNetId = -1;
        this.chainMetal = 0;
        setChanged();
        syncToClients();
    }

    // ---- tick ----------------------------------------------------------------------------------------------------

    /**
     * Whether this anchor is registered with {@link AnchorIndex}. Done on the first server tick because vanilla
     * {@code BlockEntity} has no load hook usable from common code.
     */
    private boolean indexed = false;

    /** Unload or destruction: either way the anchor stops being a target for hive defenders. */
    @Override
    public void setRemoved() {
        if (level != null) {
            AnchorIndex.remove(level, getBlockPos());
        }
        indexed = false;
        super.setRemoved();
    }

    /** How often (ticks) a missing bound mob is checked, and how long (ticks) it must stay missing before release. */
    private static final int MISSING_CHECK_INTERVAL_TICKS = 20;

    private static final int MISSING_RELEASE_TICKS = 600;

    /** Consecutive checks at which the bound mob was missing with its whole area loaded. Not saved. */
    private int missingChecks;

    /** Where the bound mob last stood, while it could be found. Not saved: after a load the anchor itself is used. */
    private net.minecraft.core.BlockPos lastBoundMobPos;

    /**
     * Whether entities are loaded in every chunk within two chunks of where the bound mob last stood (or of this anchor
     * if it hasn't been seen since loading; the longest chain is 24 blocks, so that still covers it).
     */
    private boolean boundMobAreaLoaded(ServerLevel server) {
        var centre = new net.minecraft.world.level.ChunkPos(lastBoundMobPos != null ? lastBoundMobPos : getBlockPos());
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (!server.areEntitiesLoaded(net.minecraft.world.level.ChunkPos.asLong(centre.x + dx, centre.z + dz))) {
                    return false;
                }
            }
        }
        return true;
    }

    public void serverTick() {
        // Register once; defenders search the index instead of scanning the world for anchors.
        if (!indexed && level != null) {
            AnchorIndex.add(level, getBlockPos());
            indexed = true;
        }
        if (boundMobId == null || !(level instanceof ServerLevel server)) {
            return;
        }
        Entity entity = server.getEntity(boundMobId);

        // Not found is not dead: after a restart or chunk reload the mob may load a few ticks after this anchor.
        // A found-but-dead mob releases at once. A missing mob releases only after MISSING_RELEASE_TICKS with
        // every chunk it could be in loaded; while any is still loading, the clock doesn't run.
        if (entity instanceof LivingEntity found && (!found.isAlive() || found.isRemoved())) {
            releaseAndDrop("the bound mob died");
            return;
        }
        if (!(entity instanceof LivingEntity mob)) {
            if (server.getGameTime() % MISSING_CHECK_INTERVAL_TICKS == 0) {
                // Held in peaceful stasis is not gone: the chain waits for it to come back.
                if (
                    level instanceof net.minecraft.server.level.ServerLevel serverLevel
                        && com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.holdsAny(serverLevel)
                ) {
                    missingChecks = 0;
                } else if (boundMobAreaLoaded(server)) {
                    missingChecks++;
                    if (missingChecks * MISSING_CHECK_INTERVAL_TICKS >= MISSING_RELEASE_TICKS) {
                        missingChecks = 0;
                        releaseAndDrop(
                            "the bound mob is gone - every chunk in chain reach is loaded and it has been missing for "
                                + MISSING_RELEASE_TICKS / 20 + " seconds"
                        );
                    }
                } else {
                    missingChecks = 0;
                }
            }
            return;
        }
        missingChecks = 0;
        lastBoundMobPos = mob.blockPosition();
        if (boundMobNetId != mob.getId()) {
            boundMobNetId = mob.getId();
            syncToClients();
        }
        // Queens run their own multi-anchor restriction; the per-anchor clamp is for other mobs.
        if (!(mob instanceof Queen)) {
            enforceTether(mob);
        }
    }

    /** Hard stop: a mob past the chain length is pulled back to it and its outward motion cancelled. */
    private void enforceTether(LivingEntity mob) {
        Vec3 anchor = chainAnchorPoint();
        Vec3 pos = mob.position();
        double dist = pos.distanceTo(anchor);
        if (dist <= DEFAULT_CHAIN_LENGTH || dist == 0.0) {
            return;
        }
        Vec3 dir = pos.subtract(anchor).scale(1.0 / dist);
        Vec3 clamped = anchor.add(dir.scale(DEFAULT_CHAIN_LENGTH));
        mob.setPos(clamped.x, clamped.y, clamped.z);
        Vec3 v = mob.getDeltaMovement();
        double outward = v.dot(dir);
        if (outward > 0.0) {
            mob.setDeltaMovement(v.subtract(dir.scale(outward)));
        }
        mob.hurtMarked = true;
    }

    // ---- bind point ----------------------------------------------------------------------------------------------

    /**
     * World position of the {@code gHandle} pivot, where a chain binds: {@link #HANDLE_OFFSET} blocks out from the
     * mount surface, centred on the face.
     */
    public Vec3 chainAnchorPoint() {
        var pos = getBlockPos();
        var state = getBlockState();
        double cx = pos.getX() + 0.5;
        double cz = pos.getZ() + 0.5;

        if (!(state.getBlock() instanceof AnchorBlock)) {
            return new Vec3(cx, pos.getY() + 0.5, cz);
        }

        return switch (state.getValue(FaceAttachedHorizontalDirectionalBlock.FACE)) {
            case FLOOR -> new Vec3(cx, pos.getY() + HANDLE_OFFSET, cz);
            case CEILING -> new Vec3(cx, pos.getY() + 1.0 - HANDLE_OFFSET, cz);
            case WALL -> {
                var normal = state.getValue(HorizontalDirectionalBlock.FACING).getNormal();
                yield new Vec3(
                    cx + normal.getX() * (HANDLE_OFFSET - 0.5),
                    pos.getY() + 0.5,
                    cz + normal.getZ() * (HANDLE_OFFSET - 0.5)
                );
            }
        };
    }

    // ---- persistence + sync --------------------------------------------------------------------------------------

    private void syncToClients() {
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(getBlockPos(), getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (boundMobId != null) {
            tag.putUUID(TAG_BOUND_MOB, boundMobId);
        }
        if (chainMetal != 0) {
            tag.putInt(TAG_CHAIN_METAL, chainMetal);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        boundMobId = tag.hasUUID(TAG_BOUND_MOB) ? tag.getUUID(TAG_BOUND_MOB) : null;
        chainMetal = com.alien.common.gameplay.capture.CaptureChainMetal.valid(tag.getInt(TAG_CHAIN_METAL));
        if (tag.contains(TAG_CLIENT_MOB_ID)) {
            boundMobNetId = tag.getInt(TAG_CLIENT_MOB_ID);
        }
        if (tag.contains(TAG_CLIENT_SHACKLE_SLOT)) {
            shackleSlot = tag.getInt(TAG_CLIENT_SHACKLE_SLOT);
        }
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        var tag = new CompoundTag();
        tag.putInt(TAG_CLIENT_MOB_ID, boundMobNetId);
        tag.putInt(TAG_CLIENT_SHACKLE_SLOT, shackleSlot);
        tag.putInt(TAG_CHAIN_METAL, chainMetal);

        // The UUID too: network ids are reused, so the client needs it to avoid drawing the chain to a stranger.
        if (boundMobId != null) {
            tag.putUUID(TAG_BOUND_MOB, boundMobId);
        }

        return tag;
    }

    @Override
    public @Nullable Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    /**
     * Placed by a structure: the saved bound mob belongs to another world and can never match, so start free.
     */
    @Override
    public void onStructurePlaced(net.minecraft.world.level.block.Mirror mirror, net.minecraft.world.level.block.Rotation rotation) {
        boundMobId = null;
        setChanged();
    }
}
