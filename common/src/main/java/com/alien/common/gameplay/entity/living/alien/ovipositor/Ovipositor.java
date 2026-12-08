package com.alien.common.gameplay.entity.living.alien.ovipositor;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.tag.AlienDamageTypesTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.data_sync.v1.model.DataUser;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.NotNull;

/** Implements {@code DataUser} so it can carry its own synced field; the interface supplies the default container. */
public class Ovipositor extends Mob implements DataUser {

    /** A player's kill has a 5% chance to bring out Cameron (see CameronsFolly). */
    @Override
    public void die(@NotNull DamageSource damageSource) {
        super.die(damageSource);

        if (
            level() instanceof net.minecraft.server.level.ServerLevel serverLevel
                && damageSource.getEntity() instanceof net.minecraft.server.level.ServerPlayer killer
        ) {
            CameronsFolly.tryAppear(serverLevel, this, killer);
        }
    }

    /**
     * A static entity does no movement work: when at rest on the ground it skips vanilla's travel and collision
     * pipeline, which profiled as the heaviest part of its tick. Anything spawning or falling still settles normally.
     */
    @Override
    public void travel(net.minecraft.world.phys.Vec3 travelVector) {
        // Worn, it doesn't travel: the royal's positionRider sets its position every tick, so the travel step is
        // wasted.
        if (isPassenger()) {
            setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            return;
        }

        // onGround() is only updated by Entity.move(), which this skip bypasses, so check the support directly or the
        // sack hangs in the air when the block below is mined. One block read per tick.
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

    /**
     * Whether the block underneath can hold this entity up. Checked every tick so a removed floor is noticed at once.
     */
    private boolean hasSolidSupportBelow() {
        var below = blockPosition().below();

        return level().getBlockState(below).entityCanStandOn(level(), below, this);
    }

    /** Below this squared speed the entity is treated as settled. */
    private static final double RESTING_MOTION_EPSILON = 1.0E-7D;

    /**
     * A click on the eggsack is a click on the royal wearing it. The sack's hitbox envelops her, so without this a
     * seated queen couldn't be fed a royal jelly block. Forwards everything, so new item interactions work too.
     */
    @Override
    public @NotNull net.minecraft.world.InteractionResult mobInteract(
        @NotNull net.minecraft.world.entity.player.Player player,
        @NotNull net.minecraft.world.InteractionHand hand
    ) {
        // interact(), not mobInteract() (protected): interact is the public entry and runs the normal handling first,
        // exactly as if the player had clicked her.
        if (getVehicle() instanceof Mob royal) {
            return royal.interact(player, hand);
        }
        return super.mobInteract(player, hand);
    }

    /**
     * The eggsack burns only if its royal does. One ovipositor type serves every strain, so it defers to the royal.
     * Inherited by {@code EmpressOvipositor}.
     */
    @Override
    public boolean fireImmune() {
        return (getVehicle() instanceof com.alien.common.gameplay.entity.living.alien.Alien royal && royal.fireImmune())
            || super.fireImmune();
    }

    public static AttributeSupplier.Builder createOvipositorAttributes() {
        return createMobAttributes()
            .add(Attributes.MAX_HEALTH, 100)
            .add(Attributes.MOVEMENT_SPEED, 0);
    }

    /**
     * The strain of the royal this sack grew from, remembered rather than read live. Refreshed every tick while
     * carried, so an abandoned sack still knows its strain while it lingers.
     */
    public final DataAccessor<Integer> royalVariantId;

    public Ovipositor(EntityType<? extends Ovipositor> entityType, Level level) {
        super(entityType, level);

        this.royalVariantId = new DataAccessor<>(this, AlienDataSyncKeys.OVIPOSITOR_ROYAL_VARIANT_ID.get());
    }

    /** The remembered strain, for the renderer. Never null; an unknown id reads as NORMAL. */
    public AlienVariant getRoyalVariant() {
        return AlienVariant.getById(royalVariantId.get()).unwrapOr(AlienVariant.NORMAL);
    }

    /**
     * How long an abandoned eggsack stays as scenery before it rots away (it yields nothing). 45 seconds, short enough
     * to clear before a queen molting into an empress grows her new sack. Applies whatever the cause; the clock starts
     * the tick it stops being carried.
     */
    public static final int ABANDONED_LINGER_TICKS = 45 * 20;

    /**
     * How far past the hitbox the eggsack may draw before it is culled. Culling uses the collision box, which is much
     * smaller than the rendered sack. Generous on purpose: oversize costs little, undersize makes the model pop out.
     */
    private static final double CULLING_INFLATION_BLOCKS = 6.0D;

    /**
     * An oversized culling box so the sack is culled only once it is out of view. Culling only; collision and hit
     * detection use the real box.
     */
    @Override
    public net.minecraft.world.phys.AABB getBoundingBoxForCulling() {
        return getBoundingBox().inflate(CULLING_INFLATION_BLOCKS);
    }

    /** When it lost its royal, or {@link Long#MIN_VALUE} while it still has one. */
    private long abandonedAtGameTime = Long.MIN_VALUE;

    @Override
    public void tick() {
        super.tick();

        if (level().isClientSide) {
            return;
        }

        if (hasValidRoyalVehicle()) {
            // Still carried, so cancel any abandonment: a rescued queen keeps her sack.
            abandonedAtGameTime = Long.MIN_VALUE;

            // Remember her strain while we can still ask.
            if (getVehicle() instanceof Alien royal) {
                var variantId = royal.getVariant().getId();

                if (royalVariantId.get() != variantId) {
                    royalVariantId.set(variantId);
                }
            }

            return;
        }

        if (abandonedAtGameTime == Long.MIN_VALUE) {
            // Logs the moment it stops being carried. Pairs with OvipositorManager.logEggsackRemoval: this line without
            // one means something dismounted it outside the manager.
            var vehicle = getVehicle();
            // Log its age and surroundings: a sack lost in its first ticks was thrown off (vanilla dismounts riders
            // whose eyes are underwater, for one).
            var eye = net.minecraft.core.BlockPos.containing(getEyePosition());
            com.alien.Alien.LOGGER.info(
                "Eggsack lost its royal at {} - starting the {}s linger. (vehicle={}, age={} ticks, chained={}, fluidAtEye={}, blockAtEye={})",
                blockPosition(),
                ABANDONED_LINGER_TICKS / 20,
                vehicle == null ? "none" : vehicle.getType().toString(),
                tickCount,
                isChainedEggsack(),
                net.minecraft.core.registries.BuiltInRegistries.FLUID.getKey(level().getFluidState(eye).getType()),
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level().getBlockState(eye).getBlock())
            );
            abandonedAtGameTime = level().getGameTime();
            return;
        }

        if (level().getGameTime() - abandonedAtGameTime >= ABANDONED_LINGER_TICKS) {
            discard();
        }
    }

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float amount) {
        if (damageSource.is(AlienDamageTypesTags.DOES_NOT_HURT_ALIENS)) {
            return false;
        }

        return super.hurt(damageSource, amount);
    }

    /**
     * The eggsack takes exactly what its royal's strain takes. One entity type serves every strain, so no entity tag
     * can express it; the remembered variant answers instead.
     */
    @Override
    public boolean isInvulnerableTo(@NotNull DamageSource damageSource) {
        return com.alien.common.gameplay.entity.living.alien.StrainHazardImmunity.isImmune(getRoyalVariant(), damageSource)
            || super.isInvulnerableTo(damageSource);
    }

    @Override
    public void knockback(double strength, double x, double z) {}

    @Override
    protected boolean canRide(@NotNull Entity vehicle) {
        return super.canRide(vehicle) && vehicle.getType().is(AlienEntityTypeTags.QUEENS);
    }

    private boolean hasValidRoyalVehicle() {
        var vehicle = getVehicle();
        return vehicle != null
            && vehicle.isAlive()
            && !vehicle.isRemoved()
            && vehicle.getType().is(AlienEntityTypeTags.QUEENS);
    }

    @Override
    public boolean attackable() {
        return false;
    }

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

    /**
     * True for a captive queen's chained eggsack (grown while inhibited and fully bound), false for a normal founding
     * one. Lets {@code OvipositorManager} swap them. Saved.
     */
    private boolean chainedEggsack = false;

    public boolean isChainedEggsack() {
        return chainedEggsack;
    }

    public void setChainedEggsack(boolean value) {
        this.chainedEggsack = value;
    }

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        compoundTag.putBoolean("ChainedEggsack", chainedEggsack);
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        this.chainedEggsack = compoundTag.getBoolean("ChainedEggsack");
    }
}
