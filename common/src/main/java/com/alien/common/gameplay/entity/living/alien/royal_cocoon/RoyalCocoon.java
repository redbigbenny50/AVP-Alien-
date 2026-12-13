package com.alien.common.gameplay.entity.living.alien.royal_cocoon;

import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.block.AlienResinBlocks;
import com.alien.common.registry.tag.AlienDamageTypesTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

/**
 * The resin "royal cocoon" a creature forms inside while metamorphosing into a queen. A stationary shell like
 * {@code Ovipositor} (non-pushable, no knockback, doesn't drown) but attackable; the molting creature plays its clip
 * inside it. Removed with {@code discard()} when she emerges; destroyed first, it dies, interrupting the change and
 * dropping resin. The strain comes from the entity type, which also picks the texture.
 */
public class RoyalCocoon extends Mob {

    /**
     * Skips the vanilla movement and collision pipeline while genuinely at rest (on the ground, no residual motion),
     * since a cocoon never moves and that collision sweep is costly; anything freshly spawned or falling still settles
     * normally.
     */
    @Override
    public void travel(net.minecraft.world.phys.Vec3 travelVector) {
        // onGround() is only updated by Entity.move(), which this skip bypasses, so check the support block directly or
        // the cocoon hangs in the air when its floor is mined. One block read is still far cheaper than the collision
        // sweep.
        if (
            onGround()
                && getDeltaMovement().lengthSqr() < RESTING_MOTION_EPSILON
                && hasSolidSupportBelow()
        ) {
            setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            calculateEntityAnimation(false);
            return;
        }

        super.travel(travelVector);
    }

    /** Whether the block underneath can hold this up; checked every tick, not cached, to notice a removed floor. */
    private boolean hasSolidSupportBelow() {
        var below = blockPosition().below();

        return level().getBlockState(below).entityCanStandOn(level(), below, this);
    }

    /** Below this squared speed the entity is treated as settled. */
    private static final double RESTING_MOTION_EPSILON = 1.0E-7D;

    /**
     * A nether cocoon does not burn. It is a {@link Mob}, not an {@code Alien}, so it does not inherit
     * {@code Alien.fireImmune()}; driven by entity type tags so new types are covered by data alone.
     */
    @Override
    public boolean fireImmune() {
        // Nether only, as Alien.fireImmune: an irradiated queen burns, so her cocoon does too.
        return getType().is(AlienEntityTypeTags.NETHER_ALIENS) || super.fireImmune();
    }

    /** A cocoon takes exactly what its strain takes - see StrainHazardImmunity. */
    @Override
    public boolean isInvulnerableTo(@NotNull DamageSource damageSource) {
        return com.alien.common.gameplay.entity.living.alien.StrainHazardImmunity.isImmune(getVariant(), damageSource)
            || super.isInvulnerableTo(damageSource);
    }

    /**
     * Oversized culling box, as on the eggsack: the hitbox is smaller than the cage drawn around a molting royal, so it
     * could pop out of view while still on screen. Culling only.
     */
    @Override
    public net.minecraft.world.phys.AABB getBoundingBoxForCulling() {
        return getBoundingBox().inflate(4.0D);
    }

    /** How often the orphan check runs. Rare, because the answer only changes when a molt ends. */
    private static final int ORPHAN_CHECK_INTERVAL_TICKS = 40;

    /**
     * How long an orphaned cage is tolerated before removal. Generous because the source-to-destination cocoon handover
     * is not atomic, so a working molt can leave the cage briefly without an occupant.
     */
    private static final int ORPHAN_GRACE_TICKS = 20 * 10;

    private int orphanTicks;

    /**
     * Removes the cage once it has had no molting occupant for {@link #ORPHAN_GRACE_TICKS}. Otherwise only
     * CocoonManager.discardRoyalCage() removes it, and any broken hand-off (cancelled molt, occupant killed, unload)
     * would leave it standing forever. An occupant that is no longer cocooning counts as orphaned.
     */
    @Override
    public void tick() {
        super.tick();

        if (level().isClientSide || tickCount % ORPHAN_CHECK_INTERVAL_TICKS != 0) {
            return;
        }

        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (!isOrphaned(serverLevel)) {
            orphanTicks = 0;
            return;
        }

        orphanTicks += ORPHAN_CHECK_INTERVAL_TICKS;
        if (orphanTicks < ORPHAN_GRACE_TICKS) {
            return;
        }

        com.alien.Alien.LOGGER.info(
            "Royal cocoon at {} had no molting occupant for {}s - removing the abandoned cage.",
            blockPosition(),
            ORPHAN_GRACE_TICKS / 20
        );

        // Clear the link first so nothing treats the departed occupant as still inside.
        setOccupantId(null);
        discard();
    }

    private boolean isOrphaned(ServerLevel serverLevel) {
        if (occupantId == null) {
            return true;
        }

        if (!(serverLevel.getEntity(occupantId) instanceof Xenomorph occupant) || !occupant.isAlive()) {
            return true;
        }

        return !occupant.getCocoonManager().shouldRunCocoonAction();
    }

    public static AttributeSupplier.Builder createRoyalCocoonAttributes() {
        return createMobAttributes()
            .add(Attributes.MAX_HEALTH, 60)
            .add(Attributes.MOVEMENT_SPEED, 0);
    }

    private static final String OCCUPANT_TAG = "RoyalCocoonOccupant";

    private static final String ADOLESCENT_TAG = "RoyalCocoonAdolescent";

    private static final net.minecraft.network.syncher.EntityDataAccessor<Boolean> ADOLESCENT_SIZED =
        net.minecraft.network.syncher.SynchedEntityData.defineId(
            RoyalCocoon.class,
            net.minecraft.network.syncher.EntityDataSerializers.BOOLEAN
        );

    /**
     * Who is actually inside: set by {@code CocoonManager} at spawn and re-pointed at the source-to-destination swap
     * (the emerging royal is a new entity). Replaces a proximity search that could kill anything else molting nearby.
     */
    private @Nullable UUID occupantId;

    public RoyalCocoon(EntityType<? extends RoyalCocoon> entityType, Level level) {
        super(entityType, level);
    }

    public void setOccupantId(@Nullable UUID occupantId) {
        this.occupantId = occupantId;
    }

    /**
     * Whether this cocoon was grown around an adolescent, which makes it {@link #ADOLESCENT_SCALE} size; adults turning
     * into queens keep the full size. Set from the occupant at spawn (the entity type cannot tell them apart) and
     * synced, because the renderer scales by it.
     */
    public boolean isAdolescentSized() {
        return entityData.get(ADOLESCENT_SIZED);
    }

    public void setAdolescentSized(boolean value) {
        entityData.set(ADOLESCENT_SIZED, value);
        refreshDimensions();
    }

    /** Applied to both the drawn model and the hitbox. */
    public static final float ADOLESCENT_SCALE = 0.6F;

    public @Nullable UUID getOccupantId() {
        return occupantId;
    }

    /** The synced field must be defined here or the entity crashes on spawn. */
    @Override
    protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.@NotNull Builder builder) {
        super.defineSynchedData(builder);
        builder.define(ADOLESCENT_SIZED, false);
    }

    /** The hitbox shrinks with the model, so what you see is what you collide with and hit. */
    @Override
    public net.minecraft.world.entity.@NotNull EntityDimensions getDefaultDimensions(
        net.minecraft.world.entity.@NotNull Pose pose
    ) {
        var dimensions = super.getDefaultDimensions(pose);
        return isAdolescentSized() ? dimensions.scale(ADOLESCENT_SCALE) : dimensions;
    }

    /**
     * The hitbox follows the size flag on both sides. Vanilla only re-measures on a pose or scale change, so the
     * adolescent-sized cocoon was drawn at 60% with a full-size hitbox.
     */
    @Override
    public void onSyncedDataUpdated(@NotNull net.minecraft.network.syncher.EntityDataAccessor<?> key) {
        super.onSyncedDataUpdated(key);

        if (ADOLESCENT_SIZED.equals(key)) {
            refreshDimensions();
        }
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);

        entityData.set(ADOLESCENT_SIZED, compoundTag.getBoolean(ADOLESCENT_TAG));
        refreshDimensions();

        if (compoundTag.hasUUID(OCCUPANT_TAG)) {
            this.occupantId = compoundTag.getUUID(OCCUPANT_TAG);
        }
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);

        if (occupantId != null) {
            compoundTag.putUUID(OCCUPANT_TAG, occupantId);
        }

        compoundTag.putBoolean(ADOLESCENT_TAG, isAdolescentSized());
    }

    /**
     * The strain this cocoon belongs to, from its entity type. Drives strain-aware targeting: xenos ignore their own
     * strain's forming royal and rival strains attack it.
     */
    public AlienVariant getVariant() {
        var type = getType();
        if (type == AlienEntityTypes.ABERRANT_ROYAL_COCOON.get()) {
            return AlienVariant.ABERRANT;
        }
        if (type == AlienEntityTypes.NETHER_ROYAL_COCOON.get()) {
            return AlienVariant.NETHER;
        }
        // Without this an irradiated cocoon reads as NORMAL and strain targeting would be backwards.
        if (type == AlienEntityTypes.IRRADIATED_ROYAL_COCOON.get()) {
            return AlienVariant.IRRADIATED;
        }
        return AlienVariant.NORMAL;
    }

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float amount) {
        if (damageSource.is(AlienDamageTypesTags.DOES_NOT_HURT_ALIENS)) {
            return false;
        }
        return super.hurt(damageSource, amount);
    }

    @Override
    public void knockback(double strength, double x, double z) {}

    @Override
    protected final boolean canAddPassenger(@NotNull Entity passenger) {
        return false;
    }

    @Override
    protected void doPush(@NotNull Entity entity) {}

    @Override
    public boolean isPushable() {
        return false;
    }

    @Override
    public boolean isPushedByFluid() {
        return false;
    }

    @Override
    public int getAirSupply() {
        return Integer.MAX_VALUE;
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        return false;
    }

    @Override
    public void die(@NotNull DamageSource damageSource) {
        // Destroyed before she emerged: interrupt the transformation (killing the forming queen) and scatter resin. A
        // normal emergence uses discard(), which skips die(), so neither fires then.
        interruptMetamorphosis();
        dropResin();
        super.die(damageSource);
    }

    private void interruptMetamorphosis() {
        if (!(level() instanceof ServerLevel)) {
            return;
        }
        // Kill the recorded occupant by identity, and only if it really is mid-molt.
        if (occupantId == null || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (
            serverLevel.getEntity(occupantId) instanceof Xenomorph occupant
                && occupant.cocoonState.get() != CocoonState.NONE
        ) {
            // Removed as killed, not discarded: the hive treats it as a death (seats clear, a successor is crowned).
            // Discarded, a founder queen molting into an empress stayed founder of a hive that then never moved on.
            occupant.remove(net.minecraft.world.entity.Entity.RemovalReason.KILLED);
        }
    }

    private void dropResin() {
        if (!(level() instanceof ServerLevel)) {
            return;
        }
        // The cocoon's own strain of resin, so a nether or irradiated hive's blocks stay its strain.
        var strainType = com.alien.common.data.AlienVariantTypes.getFor(getVariant());
        var resin = strainType == null ? AlienResinBlocks.RESIN.get() : strainType.resin().get();
        spawnAtLocation(resin, 3);
    }
}
