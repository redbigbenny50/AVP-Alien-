package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.gameplay.entity.living.alien.xenomorph.boiler.Boiler;
import com.alien.common.gameplay.hive.faction.FactionMembershipTransfer;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.model.lifecycle.growth.GrowthRequirement;
import com.alien.common.model.lifecycle.growth.GrowthStage;
import com.alien.common.registry.GrowthStageRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.GeneManagerProxy;
import com.blib.api.common.entity.v1.EntityTransitionUtil;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.human.common.gameplay.gene.GeneOperationType;
import com.human.common.gameplay.gene.Genes;
import com.human.common.model.GeneCarrier;
import com.human.common.util.GeneIntegrityUtil;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class GrowthManager implements NBTSerializable {

    private static final String GROWTH_TIME_IN_TICKS_TAG_KEY = "growthTimeInTicks";

    private static final int POST_MOLT_GROWTH_BUFFER_TICKS = 20;

    public static final Set<String> TRANSITION_NBT_KEY_BLACKLIST = Util.make(() -> {
        var set = new HashSet<>(EntityTransitionUtil.DEFAULT_NBT_KEY_BLACKLIST);
        set.add(GROWTH_TIME_IN_TICKS_TAG_KEY);
        set.add(MoltingManager.MOLT_PHASE_INDEX_TAG);
        set.add(MoltingManager.MOLT_PHASE_TICKS_TAG);
        set.add(MoltingManager.MOLT_TARGET_SCALE_REACHED_TICKS_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_STATE_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_TARGET_TYPE_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_ALTERNATE_TYPE_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_SOURCE_TIME_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_DESTINATION_TIME_TAG);
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_ELAPSED_TICKS_TAG);
        // The redirect flag belongs to this molt; carried over, the emerged caste's next molt could never be
        // redirected.
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_REDIRECTED_TAG);
        // The forced-id instruction belongs to this molt only; carried over, a second molt would reuse the first one's
        // id.
        set.add(com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonManager.COCOON_FORCED_ID_TAG);
        // A molt never passes on invulnerability. The empress ritual makes the queen invulnerable in her cocoon, and
        // the vanilla flag is ordinary NBT, so without this the empress came out unkillable.
        set.add("Invulnerable");
        return set;
    });

    private final Alien entity;

    /**
     * Fraction of the current stage one meal skips: 0.10 means ten meals skip a whole stage. Low enough that one lucky
     * chicken doesn't matter but steady hunting does; lower it if a chicken farm matures a brood in a minute.
     */
    public static final float GROWTH_PER_MEAL_FRACTION = 0.10F;

    /** Floor, so a very short stage still moves perceptibly on a meal. */
    private static final int MIN_GROWTH_PER_MEAL_TICKS = 100;

    private boolean growOverTime;

    private int growthTimeInTicks;

    private int growthRetryTimeInTicks;

    private boolean readyToGrow;

    /** Fractional growth carried between ticks by the Accelerated Growth gene. Not saved: at most one tick. */
    private double acceleratedGrowthProgress;

    private @Nullable GrowthStage activeRequirementGrowthStage;

    public GrowthManager(Alien entity) {
        this.entity = entity;
        this.growOverTime = true;
        this.readyToGrow = false;
    }

    public void tick() {
        if (entity.level().isClientSide || canNeverGrow()) {
            return;
        }

        var matchingStage = findActiveOrMatchingGrowthStage();

        if (matchingStage == null) {
            return;
        }

        if (matchingStage.hasRequirements()) {
            tickEffectBasedGrowth(matchingStage);
        } else if (growOverTime) {
            tickTimeBasedGrowth(matchingStage);
        }

        if (!readyToGrow) {
            return;
        }

        if (!entity.getMoltingManager().hasReachedTargetScaleFor(POST_MOLT_GROWTH_BUFFER_TICKS)) {
            return;
        }

        this.growthRetryTimeInTicks = Math.max(growthRetryTimeInTicks - 1, 0);

        if (growthRetryTimeInTicks > 0) {
            return;
        }

        switch (grow(matchingStage)) {
            case GrowthResult.AlreadyFullyGrown ignored -> {/* NO-OP */}
            case GrowthResult.CanNotGrow ignored -> {/* NO-OP */}
            case GrowthResult.CocoonStarted ignored -> {/* NO-OP */}
            case GrowthResult.Success ignored -> {/* NO-OP */}
            case GrowthResult.FailedTransitionResult failedTransitionResult -> {
                if (failedTransitionResult.result instanceof EntityTransitionUtil.EntityTransitionResult.Obstructed) {
                    this.growthRetryTimeInTicks = 20 * 10;
                }
            }
        }
    }

    private @Nullable GrowthStage findActiveOrMatchingGrowthStage() {
        if (activeRequirementGrowthStage != null) {
            return activeRequirementGrowthStage;
        }

        return findMatchingGrowthStage();
    }

    private @Nullable GrowthStage findMatchingGrowthStage() {
        var hostType = entity.getHostType().unwrapOr(null);
        var candidates = GrowthStageRegistry.getCandidates(hostType, entity.getType());

        for (var candidate : candidates) {
            if (!candidate.hasRequirements()) {
                return candidate;
            }

            if (allRequirementsMet(candidate.requirements())) {
                return candidate;
            }
        }

        return null;
    }

    private boolean allRequirementsMet(List<GrowthRequirement> requirements) {
        for (var requirement : requirements) {
            if (!requirement.test(entity)) {
                return false;
            }
        }

        return true;
    }

    private void tickEffectBasedGrowth(GrowthStage stage) {
        var requirementsMet = allRequirementsMet(stage.requirements());

        if (requirementsMet) {
            activeRequirementGrowthStage = stage;
        }

        if (activeRequirementGrowthStage == null) {
            this.readyToGrow = false;
            return;
        }

        if (!requirementsMet && !entity.getMoltingManager().isMolting() && !entity.getMoltingManager().hasReachedTargetScale()) {
            activeRequirementGrowthStage = null;
            this.readyToGrow = false;
            return;
        }

        this.readyToGrow = true;
    }

    /**
     * A meal skips {@link #GROWTH_PER_MEAL_FRACTION} of the current stage. A fraction rather than flat ticks because
     * stages differ in length, so every juvenile needs the same number of meals. Time-based stages only: a stage with
     * requirements waits on a mob effect, not the clock.
     *
     * @return true if the meal actually advanced anything, so the caller can decide whether to play the eat feedback.
     */
    public boolean feedOnMeal() {
        if (entity.level().isClientSide || !growOverTime || canNeverGrow()) {
            return false;
        }

        var stage = findActiveOrMatchingGrowthStage();

        if (stage == null || stage.hasRequirements()) {
            return false;
        }

        var required = stage.growthTimeInTicks();

        if (required <= 0 || growthTimeInTicks >= required) {
            return false;
        }

        var bonus = Math.max(MIN_GROWTH_PER_MEAL_TICKS, Math.round(required * GROWTH_PER_MEAL_FRACTION));

        this.growthTimeInTicks = Math.min(growthTimeInTicks + bonus, required);

        if (growthTimeInTicks >= required) {
            this.readyToGrow = true;
        }

        return true;
    }

    private void tickTimeBasedGrowth(GrowthStage stage) {
        this.growthTimeInTicks++;

        // Accelerated Growth gene (avp_human): +100% growth speed at the cap; a weakness carrier grows slower.
        var growthGene = com.alien.compatibility.avp_human.AlienGeneEffects.acceleratedGrowth(entity);
        if (growthGene != 0) {
            acceleratedGrowthProgress += Math.max(-0.9, growthGene);
            var whole = (int) acceleratedGrowthProgress;
            acceleratedGrowthProgress -= whole;
            this.growthTimeInTicks = Math.max(0, growthTimeInTicks + whole);
        }

        if (growthTimeInTicks >= stage.growthTimeInTicks()) {
            this.readyToGrow = true;
        }
    }

    public GrowthResult grow() {
        var stage = findMatchingGrowthStage();

        if (stage == null) {
            return GrowthResult.AlreadyFullyGrown.INSTANCE;
        }

        return grow(stage);
    }

    /**
     * Force-grows the entity into the stage's {@code to} form, skipping its requirements (e.g. the metamorphosis
     * effect). Used by hive-driven maturation such as
     * {@link com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask}. Still respects {@link #canNeverGrow()}
     * and the xenomorph cocoon pipeline.
     */
    public GrowthResult forceGrow(GrowthStage growthStage) {
        return grow(growthStage);
    }

    public GrowthResult grow(GrowthStage growthStage) {
        this.growthTimeInTicks = 0;
        this.readyToGrow = false;
        this.activeRequirementGrowthStage = null;

        if (canNeverGrow()) {
            return GrowthResult.CanNotGrow.INSTANCE;
        }

        var nextFormType = growthStage.to();
        var cocoonAlternate = growthStage.alternate().orElse(null);

        // A chestburster no longer becomes an adolescent: it cocoons, and the adult its adolescent would have become
        // comes out after the time that adolescent would have taken (ChestbursterCocoon).
        var adultStage = com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon.adultStage(
            entity,
            nextFormType
        );
        com.alien.common.model.lifecycle.growth.CocooningConfig chestbursterCocooning = null;

        if (adultStage != null) {
            nextFormType = adultStage.to();
            cocoonAlternate = adultStage.alternate().orElse(null);
            chestbursterCocooning = new com.alien.common.model.lifecycle.growth.CocooningConfig(
                com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon.FORMED_TICKS
                    + Math.max(adultStage.growthTimeInTicks(), 0),
                // The adult only emerges - the whole wait is spent in the chestburster's cocoon.
                1
            );
        }

        var canBecomeBoiler = canBecomeBoiler(nextFormType);

        if (canBecomeBoiler) {
            // The irradiated strain has no boiler (Boiler.getType returns null), so fall through to its normal adult
            // form. Remove this guard once an irradiated boiler exists.
            var boilerType = Boiler.getType(entity.getVariant());
            if (boilerType != null) {
                nextFormType = boilerType;
            }
        }

        removeRequirementEffects(growthStage);

        if (entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph) {
            // An adolescent carries the whole molt itself: its clips are destination-keyed, so it shows what it is
            // becoming for the full duration, and the adult may have no loop clip at all. Gated on the ADOLESCENTS tag
            // (which covers predalien adolescents) rather than a class list.
            var cocooning = chestbursterCocooning != null
                ? chestbursterCocooning
                : entity.getType().is(AlienEntityTypeTags.ADOLESCENTS)
                    ? growthStage.cocooning().withoutDestinationWindow()
                    : growthStage.cocooning();

            xenomorph.getCocoonManager().prepare(nextFormType, cocoonAlternate, cocooning);
            return GrowthResult.CocoonStarted.INSTANCE;
        }

        // Snapshot hive faction membership before the transition discards the old entity (UUID is in the default
        // blacklist, so the new entity has a fresh id and wouldn't otherwise inherit membership).
        var factionSnapshot = FactionMembershipTransfer.snapshot(entity);

        var transitionResult = EntityTransitionUtil.transitionInto(entity, nextFormType, TRANSITION_NBT_KEY_BLACKLIST);

        Entity nextForm = null;

        if (transitionResult instanceof EntityTransitionUtil.EntityTransitionResult.Success<?> success) {
            nextForm = success.newEntity();
        }

        if (nextForm == null) {
            return new GrowthResult.FailedTransitionResult(transitionResult);
        }

        // Carry over hive membership, and auto-join the parent location if the new form is a xenomorph in territory
        // (covers the chestburster -> adolescent case where the old form wasn't a faction member).
        FactionMembershipTransfer.apply(factionSnapshot, nextForm);
        if (entity.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            LocationMembership.autoJoinAtPosition(nextForm, serverLevel);
        }

        return new GrowthResult.Success(nextForm);
    }

    /**
     * Fills the current time-based growth stage's timer at once, for the metamorphosis effect. Juvenile stages such as
     * {@code adolescent_to_drone} have no effect requirement, so the potion could not move them otherwise. Stages with
     * requirements are left alone: they already answer to the effect.
     *
     * @return true if a timer was actually filled.
     */
    public boolean completeTimeBasedGrowth() {
        if (entity.level().isClientSide || canNeverGrow()) {
            return false;
        }

        var stage = findActiveOrMatchingGrowthStage();

        if (stage == null || stage.hasRequirements()) {
            return false;
        }

        var required = stage.growthTimeInTicks();

        if (required <= 0) {
            return false;
        }

        this.growthTimeInTicks = required;
        this.readyToGrow = true;
        return true;
    }

    private boolean canNeverGrow() {
        return entity.isPoisoned() || entity.isIrradiated();
    }

    private void removeRequirementEffects(GrowthStage stage) {
        for (var requirement : stage.requirements()) {
            if (requirement instanceof GrowthRequirement.MobEffectRequirement effectRequirement) {
                entity.removeEffect(effectRequirement.effect());
            }
        }
    }

    private boolean canBecomeBoiler(EntityType<?> nextFormType) {
        if (!isProperTransition(nextFormType)) {
            return false;
        }

        // Born of an irradiated host: guaranteed, not a roll.
        return entity.isBoilerDestined()
            || shouldBecomeBoilerFromGeneDecay()
            || shouldBecomeBoilerFromAcidVolatility();
    }

    private boolean isProperTransition(EntityType<?> nextFormType) {
        // A chestburster that cocoons goes straight to the adult its adolescent would have been, so it gets the same
        // boiler chance the adolescent would have had.
        var isCurrentlyAdolescent = entity.getType().is(AlienEntityTypeTags.ADOLESCENTS)
            || entity.getType().is(AlienEntityTypeTags.CHESTBURSTERS);
        var willGrowIntoAdult = nextFormType.is(AlienEntityTypeTags.XENOMORPHS);

        return isCurrentlyAdolescent && willGrowIntoAdult;
    }

    private boolean shouldBecomeBoilerFromAcidVolatility() {
        return switch (entity.getGeneManager()) {
            case GeneManagerProxy.EMPTY ignored -> false;
            case GeneManagerProxy.Wrapper wrapper -> {
                var geneContainer = wrapper.geneManager().getGeneContainer();
                var additiveAcidVolatility = geneContainer.getActiveGeneMap()
                    .getValue(Genes.ACID_VOLATILITY, GeneOperationType.ADDITIVE);
                var multiplicativeAcidVolatility = geneContainer.getActiveGeneMap()
                    .getValue(Genes.ACID_VOLATILITY, GeneOperationType.MULTIPLICATIVE);

                var totalAcidVolatility = additiveAcidVolatility + multiplicativeAcidVolatility;

                yield entity.getRandom().nextDouble() < totalAcidVolatility;
            }
        };
    }

    private boolean shouldBecomeBoilerFromGeneDecay() {
        if (!AVPHuman.MOD.isLoaded()) {
            return false;
        }

        var geneCarrier = (GeneCarrier) entity;
        var geneDecayLevel = GeneIntegrityUtil.getGeneDecayLevel(geneCarrier);

        return switch (geneDecayLevel) {
            case FATAL -> true;
            case STABLE, UNSTABLE -> false;
            case VOLATILE -> {
                var totalGeneIntegrity = Math.abs(GeneIntegrityUtil.getTotalGeneticIntegrity(geneCarrier));
                var chance = totalGeneIntegrity - Math.floor(totalGeneIntegrity);
                yield entity.getRandom().nextDouble() < chance;
            }
        };
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(GROWTH_TIME_IN_TICKS_TAG_KEY)) {
            this.growthTimeInTicks = compoundTag.getInt(GROWTH_TIME_IN_TICKS_TAG_KEY);
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putInt(GROWTH_TIME_IN_TICKS_TAG_KEY, growthTimeInTicks);
    }

    public GrowthManager setGrowOverTime(boolean growOverTime) {
        this.growOverTime = growOverTime;
        return this;
    }

    public boolean hasActiveGrowthRequirement() {
        var stage = activeRequirementGrowthStage != null ? activeRequirementGrowthStage : findMatchingGrowthStage();
        return stage != null && stage.hasRequirements() && allRequirementsMet(stage.requirements());
    }

    public sealed interface GrowthResult {

        enum AlreadyFullyGrown implements GrowthResult {
            INSTANCE
        }

        enum CanNotGrow implements GrowthResult {
            INSTANCE
        }

        enum CocoonStarted implements GrowthResult {
            INSTANCE
        }

        record FailedTransitionResult(EntityTransitionUtil.EntityTransitionResult result) implements GrowthResult {}

        record Success(Entity newEntity) implements GrowthResult {}
    }
}
