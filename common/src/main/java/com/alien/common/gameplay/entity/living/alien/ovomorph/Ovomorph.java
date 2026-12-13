package com.alien.common.gameplay.entity.living.alien.ovomorph;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.GrowthManager;
import com.alien.common.gameplay.entity.living.alien.IrradiatedDetonation;
import com.alien.common.gameplay.entity.living.alien.ovomorph.ai.OvomorphGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.QueenEggZone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.convoy.ConvoyMemberTracker;
import com.alien.common.model.alien.HatchState;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.entity.v1.vibration.VibrationSystemManager;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.graph.Graph;
import com.just.core.functional.option.Option;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LightningBolt;
import net.minecraft.world.entity.Shearable;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.DynamicGameEventListener;
import net.minecraft.world.level.gameevent.GameEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

public class Ovomorph extends Alien implements GOAPUser<Ovomorph>, Shearable {

    public static final HatchState DEFAULT_HATCH_STATE = HatchState.SLEEPING;

    private static final int HOST_VIBRATION_RADIUS = 8;

    private static final double RAID_FRENZY_HATCH_CONTEXT_RADIUS_BLOCKS = 32.0D;

    public static AttributeSupplier.Builder createOvomorphAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 0f)
            .add(Attributes.ARMOR_TOUGHNESS, 0f)
            .add(Attributes.ATTACK_DAMAGE, 0f)
            .add(Attributes.FOLLOW_RANGE, 0f)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 1.5F)
            .add(Attributes.MOVEMENT_SPEED, 0f);
    }

    public final DataAccessor<Byte> hatchStateId;

    public final DataAccessor<Byte> maxSpawnCount;

    public final DataAccessor<Boolean> isRooted;

    /** Tied shut: 0 no, 1 with a lead, 2 with avp_human's titanium capture cord. */
    public final DataAccessor<Byte> tiedWith;

    public static final byte TIED_NONE = 0;

    public static final byte TIED_LEAD = 1;

    public static final byte TIED_CORD = 2;

    private static final net.minecraft.resources.ResourceLocation CAPTURE_CORD = net.minecraft.resources.ResourceLocation
        .fromNamespaceAndPath("avp_human", "titanium_capture_cord");

    private final GrowthManager growthManager;

    private final OvomorphAnimationDispatcher animationDispatcher;

    private final VibrationSystemManager vibrationSystemManager;

    private final HatchManager hatchManager;

    /** How long a reserved-but-uncollected egg waits before it re-broadcasts for a carrier (30s). */
    private static final int PICKUP_CLAIM_TIMEOUT_TICKS = 20 * 30;

    public boolean pickupRequestAcknowledged;

    /**
     * The carrier holding the current claim, or null. Only that carrier may release the claim, so a carrier whose claim
     * lapsed and was taken by another can't reopen the egg for a third. Not saved: claims never outlive a reload.
     */
    public @org.jetbrains.annotations.Nullable java.util.UUID pickupClaimer;

    /**
     * Ticks this egg has sat reserved without being collected. An acknowledged egg stops broadcasting, so if its
     * claimer dies or wanders off the claim lapses after {@link #PICKUP_CLAIM_TIMEOUT_TICKS} and it calls for a carrier
     * again.
     */
    private int pickupClaimTicks;

    public boolean wantsPickup;

    /**
     * Host-delivery stamp: the host-chamber drop cell this egg is designated for, or null. It lives on the egg so it
     * survives reloads and hand-offs, and it is the only thing the inbound-egg gate counts. Set by the ferry on release
     * (or a carrier claiming a drop); cleared on rooting or when the delivery is abandoned.
     */
    @Nullable
    private BlockPos hostDropTarget;

    public Ovomorph(EntityType<? extends Ovomorph> entityType, Level level) {
        super(entityType, level);

        this.hatchStateId = new DataAccessor<>(this, AlienDataSyncKeys.OVOMORPH_HATCH_STATE.get());
        this.maxSpawnCount = new DataAccessor<>(this, AlienDataSyncKeys.OVOMORPH_MAXIMUM_SPAWN_COUNT.get());
        this.isRooted = new DataAccessor<>(this, AlienDataSyncKeys.OVOMORPH_IS_ROOTED.get());
        this.tiedWith = new DataAccessor<>(this, AlienDataSyncKeys.OVOMORPH_TIE.get());

        this.growthManager = new GrowthManager(this);
        this.animationDispatcher = new OvomorphAnimationDispatcher(this);
        this.hatchManager = new HatchManager(this, 3 * 20, 3 * 20);
        this.wantsPickup = false;
        this.vibrationSystemManager = new VibrationSystemManager(this, 2.5F, HOST_VIBRATION_RADIUS);
    }

    @Override
    public void updateDynamicGameEventListener(@NotNull BiConsumer<DynamicGameEventListener<?>, ServerLevel> biConsumer) {
        vibrationSystemManager.updateDynamicGameEventListener(biConsumer);
    }

    /**
     * An egg only runs GOAP when it wants to hatch; otherwise this returns null, and a null graph skips the agent
     * entirely (see MixinLivingEntity_GOAPUser). Eggs are the most numerous mob in a hive, so a plan cycle every tick
     * was costly. HatchDesireManager still runs from the entity tick every 20 ticks, so an egg still notices a host.
     */
    @Override
    public @Nullable Graph<Ovomorph> blib$getGOAPGraphOrNull() {
        if (hatchManager.isHatched() || !hatchManager.getHatchDesireManager().wantsToHatch()) {
            return null;
        }

        return OvomorphGOAP.GRAPH;
    }

    /**
     * A settled egg skips vanilla movement (travel, move, collide) entirely. Eggs are the largest population in a hive,
     * so the collision sweep for a zero delta was a heavy cost. Only applies on the ground with no residual motion; a
     * falling or pushed egg travels normally.
     */
    @Override
    public void travel(net.minecraft.world.phys.Vec3 travelVector) {
        // onGround() is only updated by Entity.move(), which this skips, so check the support directly; otherwise an
        // egg would hang in the air after its block is mined. One block read is still far cheaper than the sweep.
        if (
            onGround()
                && getDeltaMovement().lengthSqr() < RESTING_MOTION_EPSILON
                && hasSolidSupportBelow()
        ) {
            // Match what travel() would have left behind for a stationary entity, without the collision sweep.
            setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            calculateEntityAnimation(false);
            return;
        }

        super.travel(travelVector);
    }

    /** Whether the block underneath can hold this entity up. Not cached: the point is to notice the floor going. */
    private boolean hasSolidSupportBelow() {
        var below = blockPosition().below();

        return level().getBlockState(below).entityCanStandOn(level(), below, this);
    }

    /** Below this squared speed an egg is treated as settled. Well under a single tick of gravity. */
    private static final double RESTING_MOTION_EPSILON = 1.0E-7D;

    @Override
    public @Nullable EntityType<? extends Alien> getTypeForVariant(AlienVariant alienVariant) {
        return getType(alienVariant, isRoyal());
    }

    /**
     * Gets an egg out from under a royal's hitbox, where no hauler can reach it. Moves it to a free cell in her clutch
     * zone, or banks it if there is none. Xenomorphs no longer push eggs (Xenomorph.doPush), so this catches older
     * buried eggs and other routes. Runs once a second and only while intersecting a royal.
     */
    private void rescueFromRoyalHitbox() {
        if (tickCount % ROYAL_RESCUE_INTERVAL_TICKS != 0 || isPassenger() || !isAlive()) {
            return;
        }

        // Rooted eggs stay put: they are never collected (they hatch in place), so being under her costs nothing, and
        // moving them dragged chamber eggs into her clutch.
        if (isRooted.get()) {
            return;
        }

        // A queen or an empress: both are ringed with eggs, so one can end up under either.
        net.minecraft.world.entity.LivingEntity queen = null;
        var royals = level().getEntitiesOfClass(Queen.class, getBoundingBox().inflate(0.05));

        if (!royals.isEmpty()) {
            queen = royals.get(0);
        } else {
            var empresses = level().getEntitiesOfClass(
                com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress.class,
                getBoundingBox().inflate(0.05)
            );

            if (empresses.isEmpty()) {
                return;
            }

            queen = empresses.get(0);
        }

        for (var candidate : QueenEggZone.candidates(level(), queen)) {
            // The candidate must not be under her either, or the egg is re-buried and the rescue shuffles forever.
            var target = new net.minecraft.world.phys.Vec3(
                candidate.getX() + 0.5,
                candidate.getY(),
                candidate.getZ() + 0.5
            );

            // The whole egg must clear her by a margin, not just its centre, and never land on another egg. Otherwise
            // it is rescued again next second, and since her clutch zone follows her facing it keeps jumping.
            var eggBox = getDimensions(getPose()).makeBoundingBox(target);

            if (queen.getBoundingBox().inflate(RESCUE_CLEARANCE).intersects(eggBox)) {
                continue;
            }

            if (!level().getEntitiesOfClass(Ovomorph.class, eggBox, other -> other != this).isEmpty()) {
                continue;
            }

            moveTo(target.x, target.y, target.z, getYRot(), getXRot());
            return;
        }

        // Nowhere in her clutch to put it - hand the egg back to the hive as stock rather than leave it unreachable.
        bankAndRemove();
    }

    /** Returns this egg to the hive's reserves and removes the entity. No hive to return to = leave it alone. */
    private void bankAndRemove() {
        var location = com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver.reserveReturnLocation(this);

        if (location == null) {
            return;
        }

        location.localReserves().addBrood(getType(), 1);
        discard();
    }

    /** How far a rescued egg must clear the royal's hitbox, in blocks - so it is not under her again next second. */
    private static final double RESCUE_CLEARANCE = 0.25D;

    /** How often a buried egg checks whether it is inside a royal. One second - this is a rescue, not a hot path. */
    private static final int ROYAL_RESCUE_INTERVAL_TICKS = 20;

    /**
     * How far a player must be before an idle egg is throttled. Vanilla's own "nobody is around" distance for mob
     * despawning is 32/128; 64 sits between, and is well beyond where anyone could watch an egg closely.
     */
    private static final double IDLE_PLAYER_DISTANCE = 64.0D;

    /**
     * An idle egg runs its full tick on this beat (every second), aligned so every %20 gate in the tick still fires.
     */
    private static final int IDLE_FULL_TICK_INTERVAL = 20;

    /** Refreshed on every full tick: whether any (non-spectator) player is within {@link #IDLE_PLAYER_DISTANCE}. */
    private boolean playerNearby = true;

    /**
     * An idle egg runs the inherited mob tick (base tick, effects, AI step) once a second, landing on tickCount % 20 so
     * once-a-second gates still fire. This class's own half (growth, hatching, hatch desire, timers, pickup requests)
     * still runs every tick. Never idle while dying, unrooted, carried, hurt, burning, in fluid, under an effect,
     * hatching, moving, or with a player within {@link #IDLE_PLAYER_DISTANCE}.
     */
    private boolean isIdleThrottled() {
        if (tickCount % IDLE_FULL_TICK_INTERVAL == 0) {
            return false;
        }
        return !playerNearby
            && isAlive()
            && !isDeadOrDying()
            && isRooted.get()
            && !isPassenger()
            && !isVehicle()
            && hurtTime == 0
            && invulnerableTime == 0
            && !isOnFire()
            && !isInWaterOrBubble()
            && !isInLava()
            && getActiveEffects().isEmpty()
            && !hatchManager.isHatching()
            && !hatchManager.isHatched()
            && !hatchManager.getHatchDesireManager().wantsToHatch()
            && onGround()
            && getDeltaMovement().lengthSqr() < RESTING_MOTION_EPSILON;
    }

    @Override
    public void tick() {
        if (!level().isClientSide) {
            if (isIdleThrottled()) {
                tickEggParts();
                return;
            }
            if (tickCount % IDLE_FULL_TICK_INTERVAL == 0) {
                playerNearby = level().hasNearbyAlivePlayer(getX(), getY(), getZ(), IDLE_PLAYER_DISTANCE);
            }
        }

        super.tick();
        tickEggParts();
    }

    /** This class's own half of the tick - see {@link #isIdleThrottled()} for why it runs even on idle ticks. */
    private void tickEggParts() {
        // Profiler laps; free while no session runs.
        var perfLap = com.blib.api.common.perf.v1.BLibPerf.start();
        // No built-in stage starts from an egg (royalty comes from jelly); a datapack may add one.
        if (com.alien.common.registry.GrowthStageRegistry.hasStagesFor(getType())) {
            growthManager.tick();
        }
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "ovomorph.growth", perfLap);
        hatchManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "ovomorph.hatch", perfLap);
        vibrationSystemManager.tick();
        perfLap = com.blib.api.common.perf.v1.BLibPerf.lap(this, "ovomorph.vibration", perfLap);
        // Spent shell (already hatched): despawns after a Minecraft day if nothing eats it.
        com.alien.common.gameplay.entity.living.alien.MoltFeeding.tickRemainsLifetime(this);

        if (!level().isClientSide) {
            rescueFromRoyalHitbox();
            tryRaidFrenzyHatch();

            this.wantsPickup = canBePickedUp();

            // Lapse a stale reservation: a claim that never turns into an actual pickup must not mute this egg
            // forever (the claimer may have died, unloaded, or been pulled onto other work).
            if (pickupRequestAcknowledged && wantsPickup && !isPassenger()) {
                if (++pickupClaimTicks > PICKUP_CLAIM_TIMEOUT_TICKS) {
                    this.pickupRequestAcknowledged = false;
                    this.pickupClaimer = null;
                    this.pickupClaimTicks = 0;
                }
            } else {
                this.pickupClaimTicks = 0;
            }

            if (!pickupRequestAcknowledged && wantsPickup && tickCount % 20 == 0) {
                var alienVariantType = AlienVariantTypes.getFor(this);
                var deferredHolder = alienVariantType.eggPickupRequestEvent();

                if (deferredHolder != null) {
                    gameEvent(deferredHolder);
                }
            }

            if (isPassenger()) {
                this.pickupRequestAcknowledged = false;
                this.pickupClaimer = null;
            }

            com.blib.api.common.perf.v1.BLibPerf.lap(this, "ovomorph.remains+raid+pickup", perfLap);
        }
    }

    private void tryRaidFrenzyHatch() {
        if (!hasEffect(AlienMobEffects.getFrenzyHolder())) {
            return;
        }
        if (!ConvoyMemberTracker.isNearActiveRaidContext(this, RAID_FRENZY_HATCH_CONTEXT_RADIUS_BLOCKS)) {
            return;
        }
        tryHatch();
    }

    public @Nullable BlockPos getHostDropTarget() {
        return hostDropTarget;
    }

    public void setHostDropTarget(@Nullable BlockPos hostDropTarget) {
        this.hostDropTarget = hostDropTarget == null ? null : hostDropTarget.immutable();
    }

    /**
     * True while this egg is the designated in-flight delivery for {@code dropCell}: stamped for that exact cell, still
     * deliverable (unhatched), and not yet rooted - either loose awaiting pickup or riding a hauler. This is the
     * identity test the inbound-egg gate runs; proximity alone never counts.
     */
    public boolean isHostBoundInTransit(BlockPos dropCell) {
        return dropCell.equals(hostDropTarget)
            && isAlive()
            && getHatchState().contains(HatchState.SLEEPING)
            && (!isRooted.get() || isPassenger());
    }

    private static final String NBT_HOST_DROP_TARGET = "HostDropTarget";

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        if (hostDropTarget != null) {
            compoundTag.putLong(NBT_HOST_DROP_TARGET, hostDropTarget.asLong());
        }
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        this.hostDropTarget = compoundTag.contains(NBT_HOST_DROP_TARGET)
            ? BlockPos.of(compoundTag.getLong(NBT_HOST_DROP_TARGET))
            : null;
    }

    /**
     * Lightning turns a normal or nether egg into an aberrant one (royal into royal aberrant), like villager-to-witch.
     * The only way to get aberrants in avp_alien without avp_human's genetics. Eggs only; aberrant and irradiated eggs
     * take the strike like any other mob. See {@code replaceWith} for what carries over.
     */
    @Override
    public void thunderHit(@NotNull ServerLevel serverLevel, @NotNull LightningBolt lightningBolt) {
        var target = aberrantConversionTarget();

        if (target == null) {
            super.thunderHit(serverLevel, lightningBolt);
            return;
        }

        if (replaceWith(serverLevel, target) == null) {
            super.thunderHit(serverLevel, lightningBolt);
        }
    }

    /**
     * Turns this egg into an irradiated one. There is no royal irradiated line, so a royal egg caught by a nuke becomes
     * a plain irradiated one, the same trade the jelly-fed conversion makes. Returns false when already irradiated.
     */
    public boolean convertToIrradiated(ServerLevel serverLevel) {
        if (getVariant() == AlienVariant.IRRADIATED) {
            return false;
        }

        var target = getType(AlienVariant.IRRADIATED, false);
        return target != null && replaceWith(serverLevel, target) != null;
    }

    /**
     * Swaps this egg for one of another type in place, keeping hatch progress, spawn count, rooting, the tie, name,
     * persistence, genes and attribute modifiers. Drops hive-logistics state and lineage: the variant faction re-homes
     * the new egg on load. Shared by every egg conversion. Returns the new egg, or null if it could not be created.
     */
    private @Nullable Ovomorph replaceWith(ServerLevel serverLevel, EntityType<? extends Ovomorph> target) {
        var converted = target.create(serverLevel);

        if (converted == null) {
            return null;
        }

        converted.copyPosition(this);
        converted.hatchStateId.set(this.hatchStateId.get());
        converted.maxSpawnCount.set(this.maxSpawnCount.get());
        hatchManager.copyProgressTo(converted.getHatchManager());
        converted.isRooted.set(this.isRooted.get());
        converted.tiedWith.set(this.tiedWith.get());

        if (hasCustomName()) {
            converted.setCustomName(getCustomName());
            converted.setCustomNameVisible(isCustomNameVisible());
        }

        if (isPersistenceRequired()) {
            converted.setPersistenceRequired();
        }

        // Genes carry across: a promoted or converted egg is the same egg with a new type. A.transfer(B) pushes A's
        // genes into B; false keeps dormant genes dormant. No-op without avp_human.
        getGeneManager().transfer(converted.getGeneManager(), false);

        // Attribute modifiers carry across too. A large egg is the avp_human bonus-parasite gene applied as a SCALE
        // modifier, and target.create() starts with a fresh AttributeMap, so without this a fed egg shrinks back. Safe
        // because every ovomorph type shares one attribute supplier.
        converted.getAttributes().assignAllValues(getAttributes());

        serverLevel.addFreshEntity(converted);
        discard();

        return converted;
    }

    /**
     * The aberrant egg type a lightning strike turns this egg into, or {@code null} when this egg's strain does not
     * convert (aberrant and irradiated lines).
     */
    private @Nullable EntityType<Ovomorph> aberrantConversionTarget() {
        var type = getType();

        if (type == AlienEntityTypes.OVOMORPH.get() || type == AlienEntityTypes.NETHER_OVOMORPH.get()) {
            return AlienEntityTypes.ABERRANT_OVOMORPH.get();
        }

        if (type == AlienEntityTypes.ROYAL_OVOMORPH.get() || type == AlienEntityTypes.ROYAL_NETHER_OVOMORPH.get()) {
            return AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH.get();
        }

        return null;
    }

    public boolean canBeHeld() {
        return isAlive()
            && !isDeadOrDying()
            && !isRooted.get()
            && getHatchState().contains(HatchState.SLEEPING);
    }

    public boolean canBePickedUp() {
        return canBeHeld()
            && onGround()
            && !isPassenger();
    }

    /** Tied shut with a lead or the capture cord: it cannot open. */
    public boolean isTied() {
        return tiedWith.get() != TIED_NONE;
    }

    /** Frozen eggs can't open until thawed (avp_human's Frozen Solid). */
    public boolean isFrozenSolid() {
        return com.alien.common.util.AlienFrozenSolid.isFrozen(this);
    }

    /** The last resonator pulse that reached this egg (game time; not saved). */
    private long resonatedAt;

    /** A powered resonator's field holds it shut. Set by Resonance.pulse. */
    public void setResonatedAt(long gameTime) {
        resonatedAt = gameTime;
    }

    public boolean isResonated() {
        return !level().isClientSide && com.alien.common.gameplay.resonance.Resonance.isFresh(level().getGameTime(), resonatedAt);
    }

    /**
     * A predator net holds the egg shut like a tie. The net only stops serverAiStep and GOAP, but an egg opens from its
     * own tick, so the hatch paths check this: no hatch starts, an opening one pauses, until the net is cut or broken.
     */
    public boolean isNetted() {
        return !level().isClientSide && com.alien.compatibility.avp_predator.PredatorNetServerProxy.isNetted(this);
    }

    /** Whether anything is holding it shut. A shut egg starts no hatch, and one already opening pauses. */
    public boolean isHeldShut() {
        return isTied() || isFrozenSolid() || isNetted() || isResonated();
    }

    /**
     * Never a vanilla leash: a lead used on an egg ties it shut (mobInteract). Vanilla tries the leash first, so
     * without this avp_human's "frozen mobs can be leashed" rule would leash a frozen egg instead.
     */
    @Override
    public boolean canHaveALeashAttachedToIt() {
        return false;
    }

    public void tryHatch() {
        if (isHeldShut()) {
            return;
        }

        if (
            !level().isClientSide
                && !hatchManager.isHatching()
                && !hatchManager.isHatched()
                && !isIrradiated()
        ) {
            hatchManager.hatch();
        }
    }

    @Override
    public @NotNull InteractionResult mobInteract(@NotNull Player player, @NotNull InteractionHand interactionHand) {
        if (level().isClientSide) {
            return super.mobInteract(player, interactionHand);
        }

        // Putting a carried egg down is crouch + right-click whatever is in your hand (the hand may have changed since
        // pickup). Swallow the repeats of a held right-click just after a pickup or put-down (see carryToggledAt).
        if (interactionHand == InteractionHand.MAIN_HAND && player.isShiftKeyDown() && isInCarryTogglePause()) {
            return InteractionResult.SUCCESS;
        }

        if (interactionHand == InteractionHand.MAIN_HAND && player.isShiftKeyDown() && getVehicle() == player) {
            EggCarrying.putDown(player, this);
            return InteractionResult.SUCCESS;
        }

        // Crouch + empty main hand picks an egg up.
        if (interactionHand == InteractionHand.MAIN_HAND && player.isShiftKeyDown() && player.getMainHandItem().isEmpty()) {

            // A rooted egg needs shears: with shears anywhere in the inventory, the pickup cuts it loose too (1
            // damage). Without, it refuses and says why. A tied egg is left to the normal shears-in-hand untie.
            if (isRooted.get() && !isTied() && player.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                var shears = EggCarrying.shearsInInventory(player);
                if (!shears.isEmpty()) {
                    shear(SoundSource.PLAYERS);
                    gameEvent(GameEvent.SHEAR, player);
                    shears.hurtAndBreak(
                        1,
                        serverLevel,
                        player instanceof net.minecraft.server.level.ServerPlayer serverPlayer ? serverPlayer : null,
                        item -> {}
                    );
                }
            }

            if (EggCarrying.canPickUp(player, this)) {
                EggCarrying.pickUp(player, this);
                return InteractionResult.SUCCESS;
            }

            // Most eggs are rooted, so a refused pickup says why.
            var reason = EggCarrying.whyNot(player, this);
            if (reason != null) {
                player.displayClientMessage(reason, true);
                return InteractionResult.SUCCESS;
            }

        }

        // Carrying: a plain right-click on the egg in your arms goes through to the block behind it (doors, buttons,
        // the pedestal). Crouching puts it down (above).
        if (interactionHand == InteractionHand.MAIN_HAND && getVehicle() == player && !player.isShiftKeyDown()) {
            return EggCarrying.useBlockBehind(player);
        }

        var itemStack = player.getItemInHand(interactionHand);
        var resinBallItem = AlienVariantTypes.getFor(this).resinBall().get();
        var isCord = CAPTURE_CORD.equals(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(itemStack.getItem()));

        // A lead or capture cord ties a closed egg shut, once; the item is used up while it holds.
        if (!isTied() && (itemStack.is(Items.LEAD) || isCord) && getHatchState().contains(HatchState.SLEEPING)) {
            tiedWith.set(isCord ? TIED_CORD : TIED_LEAD);
            itemStack.consume(1, player);
            level().playSound(null, this, SoundEvents.LEASH_KNOT_PLACE, SoundSource.PLAYERS, 1.0F, 1.0F);
            return InteractionResult.SUCCESS;
        }

        // Shears cut the tie first (handing back what tied it), before they would cut the egg's resin.
        if (isTied() && itemStack.is(Items.SHEARS)) {
            untie(player);
            itemStack.hurtAndBreak(1, player, getSlotForHand(interactionHand));
            return InteractionResult.SUCCESS;
        }

        if (isRooted.get() && itemStack.is(Items.SHEARS)) {
            shear(SoundSource.PLAYERS);
            gameEvent(GameEvent.SHEAR, player);
            itemStack.hurtAndBreak(1, player, getSlotForHand(interactionHand));

            return InteractionResult.SUCCESS;
        } else if (
            !isRoyal()
                && getHatchState().contains(HatchState.SLEEPING)
                && itemStack.is(com.alien.common.registry.init.item.AlienItems.RAW_ROYAL_JELLY.get())
        ) {
            // Royal jelly makes an ordinary egg royal, one egg and one jelly at a time. Irradiated eggs have no royal
            // form, so getType returns null and the jelly stays in hand. Only a closed egg takes it: an opening or
            // spent shell would waste the jelly.
            var royalType = getType(getVariant(), true);

            if (royalType != null && level() instanceof ServerLevel serverLevel) {
                if (replaceWith(serverLevel, royalType) != null) {
                    itemStack.consume(1, player);
                    return InteractionResult.SUCCESS;
                }
            }
        } else if (
            getVariant() != AlienVariant.IRRADIATED
                && getHatchState().contains(HatchState.SLEEPING)
                && itemStack.is(com.alien.common.registry.init.item.AlienItems.RAW_IRRADIATED_JELLY.get())
        ) {
            // Irradiation: the same one-egg-one-item investment, aimed at strain instead of rank. Normal, nether and
            // aberrant eggs take it. Royalty does not survive: there is no royal irradiated line (getType(IRRADIATED,
            // true) is null).
            var irradiatedType = getType(AlienVariant.IRRADIATED, false);

            if (irradiatedType != null && level() instanceof ServerLevel serverLevel) {
                if (replaceWith(serverLevel, irradiatedType) != null) {
                    itemStack.consume(1, player);
                    return InteractionResult.SUCCESS;
                }
            }
        } else if (!isRooted.get() && itemStack.is(resinBallItem)) {
            level().playSound(null, this, AlienSoundEvents.ENTITY_OVOMORPH_ROOT.get(), SoundSource.PLAYERS, 1.0F, 1.0F);
            isRooted.set(true);
            itemStack.consume(1, player);
        }

        return super.mobInteract(player, interactionHand);
    }

    /**
     * The carrier's walked distance at the last roll (-1 = not yet). Uses vanilla's walkDist, which only grows from the
     * carrier's own walking (about 0.6 per block), so riding a horse, boat or Create ship doesn't roll the egg open.
     */
    private float carryWalkFrom = -1.0F;

    private static final float WALK_PER_BLOCK = 0.6F;

    /**
     * Game time of the last pickup or put-down. Vanilla repeats a held right-click every 4 ticks, which would lift a
     * just-placed egg straight back up (or drop a just-lifted one), so crouch-clicks on this egg are ignored for a
     * short pause after each. Not saved.
     */
    private long carryToggledAt = Long.MIN_VALUE;

    /** A little over a second: long enough to release the button, short enough not to be felt. */
    private static final long CARRY_TOGGLE_PAUSE_TICKS = 25L;

    /**
     * Clears vanilla's 60-tick boarding cooldown as the egg is lifted. A forced startRiding ignores canRide, but
     * Alien.tick re-checks canRide every tick and would dismount an egg picked up again within 3 seconds of being put
     * down.
     */
    public void clearBoardingCooldown() {
        this.boardingCooldown = 0;
    }

    /** Called by EggCarrying when this egg has just been picked up or put down. */
    public void markCarryToggled() {
        carryToggledAt = level().getGameTime();
    }

    public boolean isInCarryTogglePause() {
        return carryToggledAt != Long.MIN_VALUE && level().getGameTime() - carryToggledAt < CARRY_TOGGLE_PAUSE_TICKS;
    }

    /** Carried in a player's arms: held in front of them, and every whole block they walk is a roll to open. */
    @Override
    public void rideTick() {
        super.rideTick();

        if (!(getVehicle() instanceof Player player)) {
            carryWalkFrom = -1.0F;
            return;
        }

        EggCarrying.hold(player, this);

        if (!(level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            return;
        }

        EggCarrying.applySlow(player);

        var walked = player.walkDist;

        // Riding (or just started carrying): nothing counts; pick up the count from here.
        if (carryWalkFrom < 0.0F || player.isPassenger() || walked < carryWalkFrom) {
            carryWalkFrom = walked;
            return;
        }

        if (walked - carryWalkFrom >= WALK_PER_BLOCK) {
            carryWalkFrom = walked;
            EggCarrying.step(serverLevel, player, this);
        }
    }

    /** Let go of (put down, opened, or its carrier gone): the carrier is no longer slowed. */
    @Override
    public void removeVehicle() {
        if (getVehicle() instanceof Player player) {
            EggCarrying.removeSlow(player);
        }

        carryWalkFrom = -1.0F;
        super.removeVehicle();
    }

    /** A tied egg that dies drops what tied it. */
    @Override
    protected void dropCustomDeathLoot(
        @NotNull net.minecraft.server.level.ServerLevel serverLevel,
        @NotNull net.minecraft.world.damagesource.DamageSource damageSource,
        boolean recentlyHit
    ) {
        super.dropCustomDeathLoot(serverLevel, damageSource, recentlyHit);
        untie(null);
    }

    /** Cuts the tie and hands back the lead or cord - to the player, or on the floor if they have no room. */
    public void untie(@org.jetbrains.annotations.Nullable Player player) {
        var tie = tiedWith.get();

        if (tie == TIED_NONE) {
            return;
        }

        tiedWith.set(TIED_NONE);

        var item = tie == TIED_CORD
            ? net.minecraft.core.registries.BuiltInRegistries.ITEM.get(CAPTURE_CORD)
            : Items.LEAD;
        var returned = new net.minecraft.world.item.ItemStack(item);

        if (player == null) {
            spawnAtLocation(returned);
        } else if (!player.getAbilities().instabuild && !player.getInventory().add(returned)) {
            spawnAtLocation(returned);
        }

        level().playSound(null, this, SoundEvents.LEASH_KNOT_BREAK, SoundSource.PLAYERS, 1.0F, 1.0F);
    }

    @Override
    public void shear(@NotNull SoundSource soundSource) {
        isRooted.set(false);
        level().playSound(null, this, SoundEvents.SHEEP_SHEAR, soundSource, 1.0F, 1.0F);
        level().playSound(null, this, AlienSoundEvents.ENTITY_OVOMORPH_SHEAR.get(), soundSource, 1.0F, 1.0F);
        var resinBallItem = AlienVariantTypes.getFor(this).resinBall().get();

        var itemEntity = this.spawnAtLocation(resinBallItem, 1);

        if (itemEntity != null) {
            itemEntity.setDeltaMovement(
                itemEntity.getDeltaMovement()
                    .add(
                        (random.nextFloat() - random.nextFloat()) * 0.1F,
                        random.nextFloat() * 0.05F,
                        (random.nextFloat() - random.nextFloat()) * 0.1F
                    )
            );
        }
    }

    @Override
    public boolean readyForShearing() {
        return isRooted.get();
    }

    /** Set once an irradiated egg goes off, so a nested blast in the same chain cannot set it off again. */
    private boolean detonated;

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float damage) {
        // A detonated egg is already gone; the blast loop it started can still reach it before the discard lands.
        if (detonated || isRemoved()) {
            return false;
        }

        var isHurt = super.hurt(damageSource, damage);

        if (!level().isClientSide && isHurt && damageSource.getEntity() != null) {
            // An irradiated egg is ordnance: damage sets it off instead of hatching it. Shearing never damages the egg,
            // so harvesting one is as safe as for any other strain.
            if (getVariant() == AlienVariant.IRRADIATED) {
                detonated = true;
                IrradiatedDetonation.detonate(this);
                // The lead or cord it was tied with comes back first: discard skips the death loot that returns it.
                untie(null);
                discard();
                return isHurt;
            }

            tryHatch();
        }

        return isHurt;
    }

    /**
     * A rooted egg does no push work. Vanilla runs two entity AABB queries per living entity per tick here, and a hive
     * holds hundreds of rooted eggs. A rooted egg is already unpushable ({@link #isPushable()}), so egg stacking is
     * unaffected: only loose eggs ever pushed each other.
     */
    @Override
    protected void pushEntities() {
        if (isRooted.get()) {
            return;
        }

        super.pushEntities();
    }

    @Override
    protected void doPush(@NotNull Entity entity) {
        if (entity instanceof Player player && (player.isCreative() || player.isSpectator())) {
            super.doPush(entity);
            return;
        }

        if (AlienPredicates.isFreeHost(this, entity)) {
            tryHatch();
        }

        // Eggs push each other on purpose; don't optimise this away. Repulsion spreads loose eggs into a line instead
        // of an endless stack, and players build sensor machines on those chains. The O(N^2) cost only applies to loose
        // eggs; rooted ones skip pushEntities.
        if (
            // Entity is not an alien...
            !entity.getType().is(AlienEntityTypeTags.ALIENS)
                // OR entity is an ovomorph.
                || entity.getType().is(AlienEntityTypeTags.OVOMORPHS)
        ) {
            super.doPush(entity);
        }
    }

    @Override
    protected boolean canBleedAcid() {
        return !hatchManager.isHatching()
            && !hatchManager.isHatched();
    }

    @Override
    public boolean isPushedByFluid() {
        return !isRooted.get();
    }

    @Override
    public boolean isPushable() {
        return !isRooted.get();
    }

    @Override
    public boolean isPersistenceRequired() {
        if (hatchManager.isHatched()) {
            // If the ovomorph is hatched, then defer to super and no other factors.
            return super.isPersistenceRequired();
        }

        // Otherwise if super check passes or if ovomorph is not rooted, then persist the ovomorph.
        return super.isPersistenceRequired() || !isRooted.get();
    }

    @Override
    protected boolean canHeal() {
        return !hatchManager.isHatching()
            && !hatchManager.isHatched()
            && super.canHeal();
    }

    @Override
    protected boolean canAlienRideVehicle(@NotNull Entity vehicle) {
        return !isRooted.get();
    }

    @Override
    protected float getHealthRegenPerSecond() {
        return 0.5F;
    }

    public HatchManager getHatchManager() {
        return hatchManager;
    }

    public Option<HatchState> getHatchState() {
        var id = (int) hatchStateId.get();
        return Option.ofNullable(HatchState.ID_TO_HATCH_STATE_MAP.get(id));
    }

    public void setHatchState(HatchState hatchState) {
        hatchStateId.set((byte) hatchState.getId());
    }

    public OvomorphAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    public VibrationSystemManager getVibrationSystemManager() {
        return vibrationSystemManager;
    }

    public static @Nullable EntityType<? extends Ovomorph> getType(AlienVariant alienVariant, boolean isRoyal) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return isRoyal
            ? com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.ROYAL_OVOMORPH, alienVariant)
            : com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.OVOMORPH, alienVariant);
    }
}
