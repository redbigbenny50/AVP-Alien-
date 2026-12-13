package com.alien.common.gameplay.entity.living.alien.xenomorph.empress;

import com.alien.common.gameplay.entity.dismemberment.MirroredAttackSide;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ScaledDamage;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphAttackConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.XenomorphPathConfig;
import com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.ai.EmpressGOAP;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenHeadRamAttack;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenScreamDefense;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.entity.v1.PlayerStatConstants;
import com.blib.api.common.goap.v1.GOAPUser;
import com.just.ai.goap.Agent;
import com.just.ai.goap.graph.Graph;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Entity.RemovalReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

public class Empress extends Xenomorph implements GOAPUser<Empress>, EggLayer, com.alien.common.gameplay.entity.CrawlPostureTransitionListener, QueenScreamDefense.ScreamingRoyal, com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal, com.alien.common.gameplay.entity.living.alien.xenomorph.CarvingRoyal {

    @Override
    public int crawlPostureTransitionTicks(boolean enteringCrawl) {
        return enteringCrawl ? EmpressAnimationRefs.CRAWL_DROP_TICKS : EmpressAnimationRefs.CRAWL_RISE_TICKS;
    }

    /**
     * Swim claws use both arms, like the ravager's double claw: half damage with one arm missing, unusable with none.
     * {@code requiresAnyArm()} covers the "none" half and this penalty the other; {@code requiresBothArms()} would lose
     * the half-damage case.
     */
    private static final float SWIM_CLAWS_MISSING_ARM_PENALTY = 0.5F;

    /** Same shape as the queen's: AOE shove and wall break, 120 s cooldown. See QueenHeadRamAttack. */
    public static final AttackType HEAD_RAM = QueenHeadRamAttack.create("empress_head_ram", 120 * 20, 22);

    /**
     * Her bite, and her fallback: every other attack needs an arm or a tail, so with both arms gone the bite is all the
     * limb gate still allows.
     */
    public static final AttackType BITE = AttackType.builder("empress_bite")
        .requiresHead()
        .defaultDurationInTicks(14)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType CRAWL_BITE = AttackType.builder("empress_crawl_bite")
        .crawlAttack()
        .requiresHead()
        .defaultDurationInTicks(14)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType CRAWL_ATTACK = AttackType.builder("empress_crawl_attack")
        .crawlAttack()
        .requiresAnyArm()
        .defaultDurationInTicks(18)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType SWIM_CLAWS = AttackType.builder("empress_swim_claws")
        .requiresAnyArm()
        // Swim clip only makes sense in the water; on land she uses her standing attacks.
        .activationCondition(xenomorph -> xenomorph.isUnderWater())
        .defaultDurationInTicks(18)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .damageApplicator(Empress::applySwimClawsDamage)
        .build();

    private static void applySwimClawsDamage(Xenomorph xenomorph, LivingEntity target) {
        if (!ScaledDamage.canReach(xenomorph, target)) {
            return;
        }

        var bothArms = !MirroredAttackSide.isArmDetached(xenomorph, true)
            && !MirroredAttackSide.isArmDetached(xenomorph, false);

        xenomorph.swing(InteractionHand.MAIN_HAND);
        ScaledDamage.hurtScaled(xenomorph, target, bothArms ? 1.0F : SWIM_CLAWS_MISSING_ARM_PENALTY);
    }

    public static final AttackType SWIPE_DOWN = AttackType.builder("empress_swipe_down")
        .requiresAnyArm()
        .defaultDurationInTicks(18)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType BACKHAND = AttackType.builder("empress_backhand")
        .requiresAnyArm()
        .defaultDurationInTicks(15)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    public static final AttackType TAIL_STRIKE = AttackType.builder("empress_tail_strike")
        .requiresTail()
        .defaultDurationInTicks(20)
        .sound(AlienSoundEvents.ENTITY_XENOMORPH_ATTACK)
        .build();

    private static final XenomorphConfig CONFIG = XenomorphConfig.builder(XenomorphPathConfig.WIDE_TALL, Empress::getType)
        .attackConfig(
            XenomorphAttackConfig.builder()
                .addRegular(SWIPE_DOWN)
                .addRegular(BACKHAND)
                .addRegular(TAIL_STRIKE)
                .addRegular(SWIM_CLAWS)
                .addRegular(HEAD_RAM)
                .addRegular(BITE)
                .addRegular(CRAWL_BITE)
                .addRegular(CRAWL_ATTACK)
                .build()
        )
        // 0.8/sec instead of the inherited 0.5. This also paces her incapacitation bar (maxHealth / regen): at 0.5 her
        // 500 health took about 17 minutes on the floor, at 0.8 about 10.5. It speeds ordinary healing equally.
        .healthRegenPerSecond(0.8F)
        .parallelDigCount(4)
        .pushedByFluid(false)
        .build();

    public static AttributeSupplier.Builder createEmpressAttributes() {
        return Alien.createAlienAttributes()
            .add(Attributes.ARMOR, 20.0F)
            .add(Attributes.ARMOR_TOUGHNESS, 20.0F)
            .add(Attributes.ATTACK_DAMAGE, PlayerStatConstants.BASE_HEALTH * 1.5F)
            .add(Attributes.FOLLOW_RANGE, 35F)
            .add(Attributes.KNOCKBACK_RESISTANCE, 1f)
            .add(Attributes.MAX_HEALTH, PlayerStatConstants.BASE_HEALTH * 25F)
            .add(Attributes.MOVEMENT_SPEED, PlayerStatConstants.BASE_WALK_SPEED * 0.9F);
    }

    public final DataAccessor<Integer> screamCooldownTicks;

    public final DataAccessor<Boolean> screamedAtFirstThreshold;

    public final DataAccessor<Boolean> screamedAtSecondThreshold;

    public final DataAccessor<Integer> screamId;

    private final EmpressAnimationDispatcher animationDispatcher;

    private final EmpressOvipositorManager empressOvipositorManager;

    private final EmpressData empressData;

    public Empress(EntityType<? extends Empress> entityType, Level level) {
        super(entityType, level, CONFIG);
        this.screamCooldownTicks = new DataAccessor<>(this, AlienDataSyncKeys.EMPRESS_SCREAM_COOLDOWN_TICKS.get());
        this.screamedAtFirstThreshold =
            new DataAccessor<>(this, AlienDataSyncKeys.EMPRESS_SCREAMED_AT_FIRST_THRESHOLD.get());
        this.screamedAtSecondThreshold =
            new DataAccessor<>(this, AlienDataSyncKeys.EMPRESS_SCREAMED_AT_SECOND_THRESHOLD.get());
        this.screamId = new DataAccessor<>(this, AlienDataSyncKeys.EMPRESS_SCREAM_ID.get());
        this.isDiggingSynced = new DataAccessor<>(this, AlienDataSyncKeys.XENOMORPH_IS_DIGGING.get());
        this.animationDispatcher = new EmpressAnimationDispatcher(this);
        this.empressOvipositorManager = new EmpressOvipositorManager(this);
        this.empressData = new EmpressData();
    }

    @Override
    public Agent.Builder<Empress> blib$applyGOAPAgentProperties(Agent.Builder<Empress> agentBuilder) {
        return EmpressGOAP.applyAgentProperties(agentBuilder);
    }

    @Override
    public @Nullable Graph<Empress> blib$getGOAPGraphOrNull() {
        return getActiveGOAPGraph(isOnOvipositor() ? EmpressGOAP.OVIPOSITOR_GRAPH : EmpressGOAP.GRAPH);
    }

    private boolean isOnOvipositor() {
        return empressOvipositorManager != null && empressOvipositorManager.hasOvipositor();
    }

    /**
     * Registers this empress as a member of the hive she is sitting in, not just its lineage, so population counts, the
     * egg-lay anchor and the restock cap can see her. Done on her own tick so every seating path (emergence, schism,
     * forced founding, takeover) is covered. Throttled and idempotent. Only a hive that is hers counts: one she founded
     * or sits in, or one of a lineage she already belongs to. Walking into a neighbouring lineage's claim never makes
     * her its member.
     */
    private void ensureSeatLocationMembership() {
        if (tickCount % SEAT_MEMBERSHIP_INTERVAL_TICKS != 0 || !(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
            .getByChunk(serverLevel.dimension(), new net.minecraft.world.level.ChunkPos(blockPosition()));

        if (location == null || !location.isAlive()) {
            return;
        }

        var ownsSeat = getUUID().equals(location.founderId()) || getUUID().equals(location.sittingEmpressId());
        var lineageId = location.lineageFactionId();
        var inLineage = lineageId != null && com.alien.Alien.MOD.factions().getFactionIds(getUUID()).contains(lineageId);
        if (!ownsSeat && !inLineage) {
            return;
        }

        com.alien.common.gameplay.hive.faction.LocationMembership.join(location, this);
    }

    /** How often the empress re-checks that she is on the roster of the hive she is sitting in. */
    private static final int SEAT_MEMBERSHIP_INTERVAL_TICKS = 100;

    @Override
    public void tick() {
        super.tick();

        // Self-heal a stuck molt flag: capturing a mid-molt cocoon re-creates the entity, so the ritual can't undo the
        // invulnerability and the molt copies it onto her. Nothing makes an empress invulnerable, so clear it once a
        // second.
        if (!level().isClientSide && tickCount % 20 == 0 && isInvulnerable()) {
            setInvulnerable(false);
        }

        // A royal on her sack doesn't move or turn, same as the queen; idle look control would twist her against the
        // sack.
        if (isRidingEmpressOvipositor()) {
            if (seatedYRotLock == null) {
                seatedYRotLock = yBodyRot;
            }

            setYRot(seatedYRotLock);
            yBodyRot = seatedYRotLock;
            yHeadRot = seatedYRotLock;
        } else if (seatedYRotLock != null) {
            seatedYRotLock = null;
        }

        tickForcedDescent();

        if (!level().isClientSide) {
            incapacitationManager.tick();
            ensureSeatLocationMembership();
        }

        // The scream, shared with the queen through QueenScreamDefense.ScreamingRoyal; she summons five.
        if (!level().isClientSide && QueenScreamDefense.tick(this)) {
            screamId.set(screamId.get() + 1);
        }

        // Once a second, so her regeneration repays the disturbance debt.
        if (!level().isClientSide && tickCount % 20 == 0) {
            sampleHealth();

            // An empress standing in a crownless hive with a queen takes it over. Checked on her tick because she is
            // spawned by
            // a player, so there is no interaction to hook; one registry lookup when nothing is happening.
            com.alien.common.gameplay.hive.empress.ForcedEmpressFounding.tryClaimCrownlessHive(this);
        }

        // Nothing grows inside the cocoon: the ovipositor manager runs off the entity tick, not the GOAP graph, so a
        // mid-molt royal would grow a sack that pushes her out of her own cage.
        if (!getCocoonManager().shouldRunCocoonAction()) {
            empressOvipositorManager.tick();
        }
        empressData.tick();
        tickCrownAdoption();
        tickLoneFounding();
    }

    @Override
    protected boolean canEntityRideAlien(@NotNull Entity passenger) {
        return Objects.equals(passenger.getType(), AlienEntityTypes.EMPRESS_OVIPOSITOR.get());
    }

    // Where her eggsack rides. EntityUtil.getRelativePosition takes (lateral, vertical, forward) relative to body
    // facing.
    // Measured from the seat cube in gFullSack: the empress seat is 2.9253 blocks less lateral and 0.5260 blocks
    // further
    // back than the queen's, so the queen's values (3, 0.01, 5.25) are adjusted by that delta.

    /** 3 - 2.9253. Her seat is centred where the queen's is not, so this collapses to almost nothing. */
    private static final double OVIPOSITOR_RIDE_LATERAL = 0.0747;

    /** Unchanged: the seat is at the same height on both models (Y 24.1 on each). */
    private static final double OVIPOSITOR_RIDE_LIFT = 0.01;

    /** 5.25 - 0.5260. Her seat sits slightly further back along the sack. */
    private static final double OVIPOSITOR_RIDE_DISTANCE = 4.724;

    @Override
    protected void positionRider(@NotNull Entity passenger, @NotNull MoveFunction callback) {
        if (passenger.getType() == AlienEntityTypes.EMPRESS_OVIPOSITOR.get()) {
            var relativePos = com.blib.api.common.entity.v1.EntityUtil.getRelativePosition(
                this,
                OVIPOSITOR_RIDE_LATERAL,
                OVIPOSITOR_RIDE_LIFT,
                OVIPOSITOR_RIDE_DISTANCE
            );
            callback.accept(passenger, relativePos.x, relativePos.y, relativePos.z);
            return;
        }

        super.positionRider(passenger, callback);
    }

    @Override
    public float maxUpStep() {
        return 2.5F;
    }

    @Override
    protected @Nullable SoundEvent getAmbientSound() {
        return AlienSoundEvents.ENTITY_EMPRESS_IDLE.get();
    }

    @Override
    protected @NotNull SoundEvent getDeathSound() {
        return AlienSoundEvents.ENTITY_EMPRESS_DEATH.get();
    }

    @Override
    protected @NotNull SoundEvent getHurtSound(@NotNull DamageSource damageSource) {
        return AlienSoundEvents.ENTITY_EMPRESS_HURT.get();
    }

    @Override
    protected void doPush(@NotNull Entity entity) {
        if (
            !empressOvipositorManager.hasOvipositor()
                || !entity.getType().is(AlienEntityTypeTags.ALIENS)
        ) {
            super.doPush(entity);
        }
    }

    @Override
    public boolean isPersistenceRequired() {
        return true;
    }

    public EmpressAnimationDispatcher getAnimationDispatcher() {
        return animationDispatcher;
    }

    /**
     * Whether she is digging, synced. She needs her own descent because she has no lifecycle phase manager (the queen's
     * dig is gated on her LOCATION phase); {@code XENOMORPH_IS_DIGGING} is shared with the queen so the animators
     * agree.
     */
    public final DataAccessor<Boolean> isDiggingSynced;

    private boolean digging;

    private @Nullable BlockPos descentAnchor;

    public boolean isDigging() {
        return digging;
    }

    public void setDigging(boolean value) {
        // The synced flag is compared too, so a value set on a fresh entity still reaches clients.
        if (isDiggingSynced.get() != value) {
            isDiggingSynced.set(value);
        }

        if (this.digging == value) {
            return;
        }
        // Off any wall before the dig takes the gravity flag (see Queen.setDigging).
        com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController.detach(this);
        this.digging = value;
        this.noPhysics = value;
        setNoGravity(value);
        isDiggingSynced.set(value);
    }

    /**
     * Sends her digging down to an anchor; she founds when she arrives, so the spread checks run where she ends up.
     */
    public void beginForcedDescent(BlockPos anchor) {
        this.descentAnchor = anchor;
        setDigging(true);
    }

    public @Nullable BlockPos descentAnchor() {
        return descentAnchor;
    }

    public void clearDescent() {
        this.descentAnchor = null;
        setDigging(false);
    }

    /**
     * Carries her down to her anchor and founds on arrival, at the queen's dig speed, air-drop speed and arrival
     * tolerance. Unsupported over a gap she drops straight down at air speed instead of flying the diagonal (still
     * noclip, no real gravity).
     */
    private void tickForcedDescent() {
        if (level().isClientSide || descentAnchor == null) {
            return;
        }
        if (!(level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var target = new Vec3(descentAnchor.getX() + 0.5, descentAnchor.getY(), descentAnchor.getZ() + 0.5);
        var delta = target.subtract(position());

        if (delta.length() <= DESCENT_ARRIVAL_EPSILON) {
            arriveAtDescentAnchor(serverLevel);
            return;
        }

        var feetAir = level().getBlockState(blockPosition()).isAir();
        var belowAir = level().getBlockState(blockPosition().below()).isAir();
        if (feetAir && belowAir && position().y > target.y) {
            setDeltaMovement(0.0, -AIR_DESCENT_SPEED, 0.0);
            return;
        }

        setDeltaMovement(delta.normalize().scale(DESCENT_SPEED));
    }

    /**
     * She has reached the anchor: found here and stop digging. The spread check runs at the anchor, since the ground
     * may have been claimed while she dug.
     */
    private void arriveAtDescentAnchor(ServerLevel serverLevel) {
        var anchor = descentAnchor;
        clearDescent();
        if (anchor == null) {
            return;
        }

        setPos(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5);

        var result = com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.evaluate(this, anchor);
        var locationId = com.alien.common.gameplay.hive.lifecycle.HiveLocationFoundingService
            .foundFromResult(this, anchor, result);

        if (locationId == null) {
            // Back off before retrying: clearDescent() already ran, so without a cooldown she'd be sent again every
            // second.
            foundingRetryCooldown = FOUNDING_RETRY_COOLDOWN_TICKS;
            com.alien.Alien.LOGGER.info(
                "Empress {} dug to {} and was refused founding - waiting {}t before trying again",
                getUUID(),
                anchor,
                FOUNDING_RETRY_COOLDOWN_TICKS
            );
            return;
        }

        // She is empress of what she just founded (a new lineage, or her own with no sovereign); founding for a lineage
        // whose sovereign reigns elsewhere files her behind that sovereign instead of usurping her. A breakaway's grace
        // period starts now, when the lineage exists.
        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.get(locationId);
        if (location != null) {
            var faction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
            ) {
                // Ranked by when she first became an empress, so the oldest really does rule next.
                lineage.addPretender(getUUID(), crownedAtGameTime != 0L ? crownedAtGameTime : serverLevel.getGameTime());
                lineage.markDirty();
                location.setSittingEmpressId(getUUID());
                com.alien.common.gameplay.hive.empress.EmpressSchism.onFounded(serverLevel, getUUID(), lineage);
            }
        }

        com.alien.Alien.LOGGER.info("Empress {} founded {} after her descent", getUUID(), locationId);
    }

    /** The queen's numbers, shared on purpose. */
    private static final double DESCENT_SPEED = 0.1;

    private static final double AIR_DESCENT_SPEED = 0.6;

    private static final double DESCENT_ARRIVAL_EPSILON = 0.3;

    public EmpressOvipositorManager getEmpressOvipositorManager() {
        return empressOvipositorManager;
    }

    /**
     * Health she must lose before she leaves her eggsack (not damage dealt). Higher than the queen's
     * {@link QueenLifecyclePhaseManager#DISTURBANCE_THRESHOLD}, since she is the apex of the lineage.
     */
    private static final float DISTURBANCE_THRESHOLD = 25.0F;

    /** Net health lost since she was last calm. Repaid by her own regeneration. */
    private float disturbanceAccumulator;

    /** Her health as of the last sample, so the bar can follow the health bar in both directions. */
    private float lastKnownHealth = Float.NaN;

    private float lastKnownMaxHealth = Float.NaN;

    /** True once her hive has fallen and the lineage has left her behind. See {@link EmpressData}. */
    public boolean isExiled() {
        return empressData.isExiled();
    }

    /** Sends her into exile. One-way: it takes her ovipositor, and she guards the chamber without laying again. */
    public void exile() {
        if (empressData.isExiled()) {
            return;
        }
        empressData.setExiled();
        empressOvipositorManager.abandonOvipositor();
    }

    public EmpressData getEmpressData() {
        return empressData;
    }

    @Override
    public boolean hurt(@NotNull DamageSource damageSource, float amount) {
        // A host that attacks an empress loses the hive's mercy. Before the finisher bar can absorb the blow and
        // return.
        com.alien.common.gameplay.entity.living.alien.HostMercy.onRoyalStruck(this, damageSource);

        // While down, damage drains the finisher bar instead of her health, like the queen. Checked before super.hurt.
        if (!level().isClientSide && isIncapacitated()) {
            // When the bar hits zero (onDamageWhileDown returns true) she must actually die, as on the queen. An
            // operator kill (/kill, the void) ends her outright so a stuck empress can always be removed.
            var downedAttacker = damageSource.getEntity();
            var downedDirect = damageSource.getDirectEntity();

            if (damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_INVULNERABILITY)) {
                setIncapacitated(false);
                setNoAi(false);
                return finishingHurt(damageSource);
            }

            // Damage she is immune to never works the bar, attacker or not, as on the queen.
            if (isInvulnerableTo(damageSource)) {
                return false;
            }

            // Other damage with no attacker (fire, lava, falls, poison) is ignored while she is down, as on the queen.
            if (downedAttacker == null && downedDirect == null) {
                return false;
            }

            if (incapacitationManager.onDamageWhileDown(amount)) {
                setIncapacitated(false);
                setNoAi(false);
                // The finisher must end her even if something reduced the blow (bullet armour, another mod's hook): use
                // the /kill
                // damage, which ignores armour and Resistance. The blow made the player her last attacker, so
                // player-kill loot counts.
                var finished = finishingHurt(damageSource);
                if (isAlive() && !isDeadOrDying()) {
                    // The blow above started the hurt cooldown, which would swallow an equal second blow.
                    invulnerableTime = 0;
                    finished |= finishingHurt(damageSources().genericKill());
                }
                return finished;
            }

            return true; // absorbed by the bar
        }

        // Lethal damage puts her down instead of killing her: decided in actuallyHurt, where the damage is final.
        var wasHurt = super.hurt(damageSource, amount);
        // Put down by this blow: nothing more to do, as before the check moved into actuallyHurt.
        if (wasHurt && !level().isClientSide && !isIncapacitated()) {
            // Only enough disturbance (one hard blow or many small hits) tears her off her eggsack; below that she
            // keeps
            // working, and the retaliation is cleared so her sensors don't pull her off a tick later.
            if (registerDisturbance()) {
                empressOvipositorManager.abandonOvipositor();
            } else if (empressOvipositorManager.hasOvipositor()) {
                setLastHurtByMob(null);
                setTarget(null);
            }
        }
        return wasHurt;
    }

    /**
     * Her own copy of the disturbance bar (she has no lifecycle phase manager), with a higher threshold than the
     * queen's. A heavy hit simply fills the bar at once.
     */
    private boolean registerDisturbance() {
        sampleHealth();

        if (disturbanceAccumulator >= DISTURBANCE_THRESHOLD) {
            resetDisturbance();
            return true;
        }

        return false;
    }

    /**
     * Wipes the disturbance debt and re-baselines on her current health, so the threshold measures health lost since
     * she settled. The debt only repays through regeneration, which {@code Alien.canHeal} refuses while she has a
     * target.
     */
    public void resetDisturbance() {
        disturbanceAccumulator = 0.0F;
        lastKnownHealth = getHealth();
        lastKnownMaxHealth = getMaxHealth();
    }

    /**
     * Follows her health in both directions: losses add to the debt, regeneration repays it. Called on every hit and
     * once a second from {@link #tick}.
     */
    private void sampleHealth() {
        var health = getHealth();
        var maxHealth = getMaxHealth();

        if (Float.isNaN(lastKnownHealth)) {
            lastKnownHealth = health;
            lastKnownMaxHealth = maxHealth;
            return;
        }

        // A changed maximum is not a wound: Alien.applyDynamicAttributes rescales health when a buff changes the max.
        if (maxHealth != lastKnownMaxHealth) {
            lastKnownHealth = health;
            lastKnownMaxHealth = maxHealth;
            return;
        }

        disturbanceAccumulator = Math.max(0.0F, disturbanceAccumulator + (lastKnownHealth - health));
        lastKnownHealth = health;
    }

    @Override
    public void remove(@NotNull RemovalReason removalReason) {
        if (!level().isClientSide) {
            empressOvipositorManager.abandonOvipositor();
            incapacitationManager.onRemoved();
        }
        super.remove(removalReason);
    }

    @Override
    public Entity asEntity() {
        return this;
    }

    @Override
    public boolean isEggLayCooldownReady() {
        return empressData.isEggLayCooldownReady();
    }

    @Override
    public void resetEggLayCooldown() {
        empressData.resetEggLayCooldown();
    }

    @Override
    public boolean hasOvipositor() {
        return empressOvipositorManager.hasOvipositor();
    }

    @Override
    public Vec3 getEggLayingPosition() {
        return empressOvipositorManager.getEggLayingPosition();
    }

    @Override
    public void readAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.readAdditionalSaveData(compoundTag);
        incapacitationManager.load(compoundTag);
        // A downed empress must not come back with her AI switched on.
        incapacitationManager.onLoaded();
        this.crownedAtGameTime = compoundTag.getLong("CrownedAtGameTime");
        empressOvipositorManager.load(compoundTag);
        empressData.load(compoundTag);

        // A descent in progress carries on after a reload. Before, only vanilla's NoGravity was saved: she came back
        // floating with no dig and no anchor, and never founded. Older saves without the clean mark drop the flag.
        if (compoundTag.contains(DESCENT_ANCHOR_TAG)) {
            beginForcedDescent(BlockPos.of(compoundTag.getLong(DESCENT_ANCHOR_TAG)));
        } else if (!compoundTag.getBoolean(NO_GRAVITY_CLEAN_TAG)) {
            setNoGravity(false);
        }
    }

    private static final String DESCENT_ANCHOR_TAG = "DescentAnchor";

    /** Marks a save whose NoGravity flag is her own (a dig's is never written), as for the queen. */
    private static final String NO_GRAVITY_CLEAN_TAG = "NoGravityClean";

    @Override
    public void addAdditionalSaveData(@NotNull CompoundTag compoundTag) {
        super.addAdditionalSaveData(compoundTag);
        compoundTag.putLong("CrownedAtGameTime", crownedAtGameTime);
        empressOvipositorManager.save(compoundTag);
        empressData.save(compoundTag);
        // Save the down state too, or a downed empress stands back up on relog with her bar reset.
        incapacitationManager.save(compoundTag);

        if (descentAnchor != null) {
            compoundTag.putLong(DESCENT_ANCHOR_TAG, descentAnchor.asLong());
        }

        // A dig turns her gravity off and sets it again itself, so its flag is not written.
        if (digging) {
            compoundTag.remove("NoGravity");
        }

        compoundTag.putBoolean(NO_GRAVITY_CLEAN_TAG, true);
    }

    public static EntityType<? extends Alien> getType(AlienVariant alienVariant) {
        // The strain table (StrainCastes) lists every strain's castes in one place.
        return com.alien.common.data.StrainCastes.type(com.alien.common.data.StrainCastes.Caste.EMPRESS, alienVariant);
    }

    /**
     * When she first held a crown, for dual-empress seniority (larger is junior, and the junior goes into exile). An
     * end-style summoned empress adopts her lineage's crown if it has none.
     */
    private long crownedAtGameTime;

    /** Ticks of calm banked toward a lone empress founding. Transient; a reload starts the wait again. */
    private int loneSettleTicks;

    /** Ticks left before a refused founding may be attempted again. */
    private int foundingRetryCooldown;

    /**
     * How long she waits after a refusal before digging again: cheap for a permanently illegal spot, quick to use
     * ground freed by a nearby hive dying.
     */
    private static final int FOUNDING_RETRY_COOLDOWN_TICKS = 20 * 30;

    /**
     * A lone empress (spawn-egged or summoned with no lineage) settles, digs to the forced band and founds her own
     * hive, like a queen but without hibernation. Only when she belongs nowhere; a lineage member is handled by
     * tickCrownAdoption or the schism.
     */
    private void tickLoneFounding() {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel serverLevel) || tickCount % 40 != 0) {
            return;
        }

        if (foundingRetryCooldown > 0) {
            foundingRetryCooldown = Math.max(0, foundingRetryCooldown - 40);
            return;
        }

        if (isDigging() || isExiled() || isIncapacitated() || isInhibited() || descentAnchor() != null) {
            loneSettleTicks = 0;
            return;
        }

        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(getUUID())) {
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData
            ) {
                loneSettleTicks = 0;
                return; // she belongs somewhere; crown adoption or the schism owns her
            }
        }

        loneSettleTicks += 40;
        if (
            loneSettleTicks < com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
                .config()
                .settlementTicks()
        ) {
            return;
        }

        loneSettleTicks = 0;
        com.alien.Alien.LOGGER.info("Empress {} has no lineage - digging down to found her own", getUUID());
        com.alien.common.gameplay.hive.empress.EmpressSchism.foundAlone(serverLevel, this);
    }

    public long crownedAtGameTime() {
        return crownedAtGameTime;
    }

    /**
     * A summoned empress claims a vacant crown (empressId null) in the lineage she auto-joined on spawn, End or
     * overworld, so a force-summoned empress inside a hive becomes a working ruler. Never usurps an existing empress,
     * and exiles never re-crown.
     */
    private void tickCrownAdoption() {
        if (!(level() instanceof net.minecraft.server.level.ServerLevel serverLevel) || tickCount % 40 != 0) {
            return;
        }
        var alreadyCrowned = false;
        var factionIds = com.alien.Alien.MOD.factions().getFactionIds(getUUID());
        // Check every lineage for her crown first, so one she already rules is never joined by a second vacant one
        // that happens to come earlier in the set.
        for (var factionId : factionIds) {
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
                    && getUUID().equals(lineage.empressId())
            ) {
                alreadyCrowned = true;
                break;
            }
        }
        for (var factionId : alreadyCrowned ? java.util.Set.<net.minecraft.resources.ResourceLocation>of() : factionIds) {
            var faction = com.alien.Alien.MOD.factions().get(factionId);
            if (
                faction != null
                    && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
            ) {
                if (lineage.empressId() == null && !isExiled()) {
                    lineage.setEmpressId(getUUID());
                    lineage.markDirty();
                    alreadyCrowned = true;
                    com.alien.Alien.LOGGER.info(
                        "Empress {} adopted lineage {} - the vacant crown is hers.",
                        getUUID(),
                        factionId
                    );
                    break;
                }
            }
        }
        if (alreadyCrowned && crownedAtGameTime == 0L) {
            this.crownedAtGameTime = serverLevel.getGameTime();
        }
    }

    @Override
    public boolean removeWhenFarAway(double distanceToClosestPlayer) {
        // An empress rules a lineage of hives; she must never despawn.
        return false;
    }

    @Override
    public DataAccessor<Integer> screamCooldownTicks() {
        return screamCooldownTicks;
    }

    @Override
    public DataAccessor<Boolean> screamedAtFirstThreshold() {
        return screamedAtFirstThreshold;
    }

    @Override
    public DataAccessor<Boolean> screamedAtSecondThreshold() {
        return screamedAtSecondThreshold;
    }

    /** Her scream summons 5 praetorians instead of 3. */
    @Override
    public int praetoriansSummoned() {
        return 5;
    }

    /**
     * She goes down like the queen: bar, rescue and finisher, via the shared incapacitation manager. Chaining and
     * inhibiting are queen-only and not part of it.
     */
    private final com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenIncapacitationManager<Empress> incapacitationManager =
        new com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenIncapacitationManager<>(this);

    public com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenIncapacitationManager<Empress> getIncapacitationManager() {
        return incapacitationManager;
    }

    public final DataAccessor<Boolean> isIncapacitatedSynced =
        new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_IS_INCAPACITATED.get());

    @Override
    public boolean isIncapacitated() {
        return isIncapacitatedSynced.get();
    }

    @Override
    public void setIncapacitated(boolean value) {
        isIncapacitatedSynced.set(value);
    }

    /** Bridge for her sack manager, which is a different type from the queen's. */
    @Override
    public void abandonOvipositorForIncapacitation() {
        getEmpressOvipositorManager().abandonOvipositor();
    }

    /**
     * Whether she is carving her own chamber, synced. Shares QUEEN_IS_STAND_DIGGING with the queen so the two animators
     * agree.
     */
    public final DataAccessor<Boolean> standDiggingSynced =
        new DataAccessor<>(this, AlienDataSyncKeys.QUEEN_IS_STAND_DIGGING.get());

    @Override
    public boolean isStandDigging() {
        return standDiggingSynced.get();
    }

    @Override
    public void setStandDigging(boolean value) {
        standDiggingSynced.set(value);
    }

    /** Always true: she can't be inhibited or chained. */
    @Override
    public boolean canCarve() {
        return true;
    }

    /** Her own copy of the queen's founding crew spawn: same size, drone type resolution and persistence. */
    @Override
    public void spawnFoundingCrewForCarve() {
        if (level().isClientSide) {
            return;
        }
        var droneType = com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone.getType(getVariant());
        if (droneType == null) {
            return;
        }
        for (var i = 0; i < FOUNDING_CREW_SIZE; i++) {
            var drone = droneType.spawn(
                (ServerLevel) level(),
                blockPosition(),
                net.minecraft.world.entity.MobSpawnType.NATURAL
            );
            if (drone != null) {
                drone.setPersistenceRequired();
            }
        }
    }

    /** Matches the queen's founding crew. */
    private static final int FOUNDING_CREW_SIZE = 4;

    @Override
    public net.minecraft.world.entity.Mob asMob() {
        return this;
    }

    /** Her facing while seated on her eggsack (null when not seated). */
    private @org.jetbrains.annotations.Nullable Float seatedYRotLock;

    /**
     * Whether she is riding her eggsack. Safe on the client: the sack is her passenger, and passengers are synced
     * (unlike the server-only EmpressOvipositorManager).
     */
    public boolean isRidingEmpressOvipositor() {
        return getPassengers()
            .stream()
            .anyMatch(passenger -> passenger.getType() == AlienEntityTypes.EMPRESS_OVIPOSITOR.get());
    }

    /** No movement at all on the sack; vertical velocity is kept so gravity still settles her. */
    @Override
    public void travel(@org.jetbrains.annotations.NotNull net.minecraft.world.phys.Vec3 vec3) {
        if (isRidingEmpressOvipositor()) {
            var velocity = getDeltaMovement();
            setDeltaMovement(0.0, velocity.y, 0.0);
            super.travel(net.minecraft.world.phys.Vec3.ZERO);
            return;
        }

        super.travel(vec3);
    }

    /** True while hurt() lands a finishing or /kill blow, so actuallyHurt lets it kill her instead of downing her. */
    private boolean finishing;

    /** Lands a lethal blow that must kill her, never down her again. */
    private boolean finishingHurt(DamageSource damageSource) {
        var wasFinishing = finishing;
        finishing = true;
        try {
            return super.hurt(damageSource, com.alien.common.util.LethalDamage.AMOUNT);
        } finally {
            finishing = wasFinishing;
        }
    }

    /**
     * Lethal damage puts her down instead of killing her, unless the manager refuses (headless, or past MAX_DOWNS).
     * Decided here rather than in hurt(), because this is the damage actually dealt: after Alien.hurt's strain
     * fire/cold/radiation multipliers and gun-mod scaling, after immunities, fire resistance and the hurt cooldown, and
     * after other mods' changes. Deciding on the raw amount let a doubled fire tick kill her outright.
     */
    @Override
    protected void actuallyHurt(DamageSource damageSource, float amount) {
        if (
            !finishing
                && !level().isClientSide
                && !isInvulnerableTo(damageSource)
                && wouldKill(damageSource, amount)
                && incapacitationManager.onLethalDamage()
        ) {
            return;
        }
        super.actuallyHurt(damageSource, amount);
    }

    /**
     * The hit after her armour, toughness and Resistance, as vanilla will apply it: a raw number would put her down
     * from a blow her armour cuts to a scratch.
     */
    private boolean wouldKill(DamageSource damageSource, float amount) {
        // Worked out here rather than through vanilla's absorb helpers: those wear armour and, on NeoForge, record
        // reductions in the damage container, so calling them here as well would apply both twice.
        var damage = amount;

        if (!damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR)) {
            damage = net.minecraft.world.damagesource.CombatRules.getDamageAfterAbsorb(
                this,
                damage,
                damageSource,
                (float) getArmorValue(),
                (float) getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR_TOUGHNESS)
            );
        }

        var resistance = getEffect(net.minecraft.world.effect.MobEffects.DAMAGE_RESISTANCE);

        if (
            resistance != null
                && !damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_EFFECTS)
                && !damageSource.is(net.minecraft.tags.DamageTypeTags.BYPASSES_RESISTANCE)
        ) {
            damage = Math.max(damage * (25 - (resistance.getAmplifier() + 1) * 5) / 25.0F, 0.0F);
        }

        return damage >= getHealth() + getAbsorptionAmount();
    }
}
