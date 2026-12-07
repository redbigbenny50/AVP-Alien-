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
 * Block entity for the capture anchor. Renders the custom geo, exposes the chain bind point
 * ({@link #chainAnchorPoint()} — the {@code gHandle} pivot in world space), and owns one capture chain: it stores the
 * bound mob, holds it within the chain's length each tick, and renders the chain to it.
 * <p>
 * The link lives only on the anchor side (the bound mob's UUID), so no mob classes are touched. Queens drive their own
 * multi-anchor restriction elsewhere; this entity applies the generic single-chain clamp (Layer 1).
 */
public class AnchorBlockEntity extends BlockEntity implements com.blib.api.common.block.v1.StructurePlacedBlockEntity {

    /** Height of the {@code gHandle} pivot ([0, 9.8, 0]) above the mount surface, in blocks (9.8 / 16). */
    private static final double HANDLE_OFFSET = 9.8 / 16.0;

    /** Generic tether length for non-queen mobs, in blocks — a hard stop, not an elastic leash. */
    public static final double DEFAULT_CHAIN_LENGTH = 10.0;

    private static final String TAG_BOUND_MOB = "ChainBoundMob";

    /** Oct 22 - the metal of the capture chain on this anchor (see CaptureChainMetal). Saved and sent to clients. */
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
     * Which queen shackle slot this anchor occupies, mirrored to clients for the shackle-bone chain render. Re-asserted
     * every queen tick from her bind order, so it tracks mid-list releases. {@code -1} = not a queen shackle (the chain
     * then attaches to the generic body point).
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
        // Clank of the capture chain locking on. Played at the anchor (server-side so it carries to nearby
        // clients); bind() is the single choke point every chain attach flows through, so this fires once per
        // chain regardless of whether it's a queen shackle or a generic body attach.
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
     * As {@link #release()}, saying why. 🚨 Nov 23 - a captive queen lost a chain and nobody could say how: six
     * different things can take a chain off an anchor and not one of them wrote a line. Every one now passes its reason
     * here, so the server log names the cause the next time.
     */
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
     * Whether this anchor has announced itself to {@link AnchorIndex} yet. Registration happens on the first server
     * tick rather than in a load hook: vanilla {@code BlockEntity} has no {@code onLoad} (that is a NeoForge addition,
     * unavailable in common multiloader code), and ticking is the first point at which the level is reliably present.
     */
    private boolean indexed = false;

    /** Covers unload and destruction alike - either way this anchor stops being a target for hive defenders. */
    @Override
    public void setRemoved() {
        if (level != null) {
            AnchorIndex.remove(level, getBlockPos());
        }
        indexed = false;
        super.setRemoved();
    }

    /** How often a missing bound mob is looked for, and how long it must stay missing before the chain lets go. */
    private static final int MISSING_CHECK_INTERVAL_TICKS = 20;

    private static final int MISSING_RELEASE_TICKS = 600;

    /** Consecutive checks at which the bound mob was missing with its whole area loaded. Not saved. */
    private int missingChecks;

    /** Where the bound mob last stood, while it could be found. Not saved: after a load the anchor itself is used. */
    private net.minecraft.core.BlockPos lastBoundMobPos;

    /**
     * Whether a missing mob could only be missing because it is gone: entities are loaded in every chunk within two
     * chunks of where it last stood (or of this anchor, before it has been seen since loading - a chain is at most 24
     * blocks, so that still covers it).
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
        // Announce to the index once. Defenders search that index rather than scanning the world for anchor
        // blocks, which would be far too costly from a GOAP sensor.
        if (!indexed && level != null) {
            AnchorIndex.add(level, getBlockPos());
            indexed = true;
        }
        if (boundMobId == null || !(level instanceof ServerLevel server)) {
            return;
        }
        Entity entity = server.getEntity(boundMobId);

        // 🚨🚨 Nov 23 BUG FIX - "NOT FOUND" IS NOT "DEAD". This used to release the chain the first tick the bound mob
        // could not be found - and a mob that is simply NOT LOADED cannot be found. Mobs are read from disk on their
        // own schedule, separately from blocks: after a restart or a chunk reload this anchor can be ticking a few
        // ticks (more on a busy server) before the queen it holds has been read back in. The chain was dropped, the
        // queen arrived to an anchor no longer bound to her, and her side then dropped it too. Field report: a
        // captive queen "had a broken chain ... and no one seems to have caused it".
        //
        // * FOUND AND DEAD releases at once, as before (a dying mob stays in the world for its death animation).
        // * NOT FOUND releases only after the mob has been missing for MISSING_RELEASE_TICKS while every chunk it
        // could be standing in has its entities loaded - i.e. it really is gone (killed outright, despawned, taken
        // by a capture tool). While any of those chunks is still loading, the clock does not run.
        if (entity instanceof LivingEntity found && (!found.isAlive() || found.isRemoved())) {
            release("the bound mob died");
            return;
        }
        if (!(entity instanceof LivingEntity mob)) {
            if (server.getGameTime() % MISSING_CHECK_INTERVAL_TICKS == 0) {
                if (boundMobAreaLoaded(server)) {
                    missingChecks++;
                    if (missingChecks * MISSING_CHECK_INTERVAL_TICKS >= MISSING_RELEASE_TICKS) {
                        missingChecks = 0;
                        release(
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
        // The queen runs her own multi-anchor restriction (Layer 2); the generic per-anchor clamp is for other mobs.
        if (!(mob instanceof Queen)) {
            enforceTether(mob);
        }
    }

    /**
     * Hard stop: if the mob passes the chain length it is pulled back to the boundary and its outward motion cancelled.
     */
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
     * World position of the {@code gHandle} pivot — where a capture chain binds. The handle sits {@link #HANDLE_OFFSET}
     * blocks out from the mount surface along its normal, centred on the face.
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

        // Oct 10 - the UUID too, so the client can tell its bound mob from a different entity that was later handed the
        // same network id (ids are reused) - otherwise the anchor's chain could be drawn to a stranger.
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
     * Dec 7 - placed by a structure: the saved bound mob is an entity in the world the structure was built in. A
     * structure gives every entity it places a new id, so the binding can never match - the anchor starts free.
     */
    @Override
    public void onStructurePlaced(net.minecraft.world.level.block.Mirror mirror, net.minecraft.world.level.block.Rotation rotation) {
        boundMobId = null;
        setChanged();
    }
}
