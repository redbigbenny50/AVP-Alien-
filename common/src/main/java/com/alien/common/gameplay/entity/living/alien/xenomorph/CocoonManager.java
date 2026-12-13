package com.alien.common.gameplay.entity.living.alien.xenomorph;

import com.alien.common.gameplay.entity.living.alien.GrowthManager;
import com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher;
import com.alien.common.gameplay.entity.living.alien.xenomorph.praetorian.Praetorian;
import com.alien.common.gameplay.hive.faction.FactionMembershipTransfer;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData;
import com.alien.common.model.lifecycle.growth.CocooningConfig;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityTransitionUtil;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

public class CocoonManager implements NBTSerializable {

    public static final String COCOON_STATE_TAG = "cocoonState";

    public static final String COCOON_TARGET_TYPE_TAG = "cocoonTargetType";

    public static final String COCOON_ALTERNATE_TYPE_TAG = "cocoonAlternateType";

    public static final String COCOON_SOURCE_FORM_TAG = "cocoonSourceForm";

    public static final String COCOON_SOURCE_TIME_TAG = "cocoonSourceTimeInTicks";

    public static final String COCOON_DESTINATION_TIME_TAG = "cocoonDestinationTimeInTicks";

    public static final String COCOON_ELAPSED_TICKS_TAG = "cocoonElapsedTicks";

    /** Whether this molt has already been redirected. Persisted, so relogging cannot bank a second redirect. */
    public static final String COCOON_REDIRECTED_TAG = "cocoonRedirected";

    public static final String COCOON_ROYAL_CAGE_TAG = "cocoonRoyalCageId";

    /** The UUID the emerging form must be given, or absent for the ordinary case. Persisted across restarts. */
    public static final String COCOON_FORCED_ID_TAG = "cocoonForcedNewEntityId";

    /**
     * The blacklist used by the forced-id transition: GrowthManager's list plus the forced id itself (or the new form
     * carries a stale instruction) and the ovipositor creation cooldown (queen and empress share the key, so an empress
     * would otherwise inherit the queen's cooldown and sit sackless).
     */
    private static final java.util.Set<String> FORCED_TRANSITION_NBT_KEY_BLACKLIST = buildForcedTransitionBlacklist();

    private static java.util.Set<String> buildForcedTransitionBlacklist() {
        var set = new java.util.HashSet<>(GrowthManager.TRANSITION_NBT_KEY_BLACKLIST);
        set.add(COCOON_FORCED_ID_TAG);
        set.add("ovipositorCreationCooldownInTicks");
        return java.util.Set.copyOf(set);
    }

    /**
     * Must be at least the longest authored emerge clip, or the animation's tail is cut off (the spitter's
     * {@code molt.emerge} is 1.5s). Shorter emerges hold their last frame for the remainder.
     */
    private static final int EMERGE_TIME_IN_TICKS = 30;

    private static final int TRANSITION_RETRY_TIME_IN_TICKS = 10 * 20;

    private final Xenomorph xenomorph;

    private @Nullable EntityType<?> targetType;

    /** The other form this molt could produce, if the stage named one. Swapped with {@link #targetType} on redirect. */
    private @Nullable EntityType<?> alternateType;

    /** Set once {@link #redirectTarget()} has run, so the molt cannot be redirected a second time. */
    private boolean redirected;

    private int sourceTimeInTicks;

    private int destinationTimeInTicks;

    private int elapsedTicks;

    /**
     * The royal cocoon this molt is happening inside, if any (see {@code royalCocoonTypeFor}). Held so the cage is
     * found by identity, both to re-point its occupant at the entity swap and to consume it on emergence. See
     * {@link RoyalCocoon#setOccupantId}.
     */
    private @Nullable java.util.UUID royalCageId;

    /**
     * When set, the emerging form is given this id instead of a fresh one. Ordinary molts mint a new UUID (it is in
     * EntityTransitionUtil.DEFAULT_NBT_KEY_BLACKLIST), but the lineage elects an empress and acts on her id before her
     * body exists, so the queen -> empress molt must keep it or effects like Alien.onEmpressDied are orphaned.
     */
    private @Nullable java.util.UUID forcedNewEntityId;

    private int retryTicks;

    public CocoonManager(Xenomorph xenomorph) {
        this.xenomorph = xenomorph;
        this.sourceTimeInTicks = CocooningConfig.DEFAULT_SOURCE_TIME_IN_TICKS;
        this.destinationTimeInTicks = CocooningConfig.DEFAULT_DESTINATION_TIME_IN_TICKS;
    }

    public void prepare(EntityType<?> targetType, CocooningConfig config) {
        prepare(targetType, null, config);
    }

    public void prepare(EntityType<?> targetType, @Nullable EntityType<?> alternateType, CocooningConfig config) {
        prepare(targetType, alternateType, config, null);
    }

    /**
     * As {@link #prepare(EntityType, EntityType, CocooningConfig)}, but the emerging form is given
     * {@code forcedNewEntityId} rather than a fresh UUID. See {@link #forcedNewEntityId}.
     */
    public void prepare(
        EntityType<?> targetType,
        @Nullable EntityType<?> alternateType,
        CocooningConfig config,
        @Nullable java.util.UUID forcedNewEntityId
    ) {
        if (getState().shouldRunCocoonAction()) {
            return;
        }

        setTargetType(targetType);
        this.alternateType = alternateType;
        this.redirected = false;
        this.forcedNewEntityId = forcedNewEntityId;
        this.sourceTimeInTicks = Math.max(config.sourceTimeInTicks(), 1);
        this.destinationTimeInTicks = Math.max(config.destinationTimeInTicks(), 1);
        this.elapsedTicks = 0;
        this.retryTicks = 0;
        setState(CocoonState.PENDING);
    }

    /** The id the emerging form will be given, or null for an ordinary molt. See {@link #forcedNewEntityId}. */
    public @Nullable java.util.UUID getForcedNewEntityId() {
        return forcedNewEntityId;
    }

    /** Ticks spent in the current cocoon state. Read by the chestburster cocoon's animation clock. */
    public int getElapsedTicks() {
        return elapsedTicks;
    }

    /** Server side only: the client never learns the type. Client code reads {@link #getSyncedTargetPath()}. */
    public @Nullable EntityType<?> getTargetType() {
        return targetType;
    }

    /**
     * The registry path of what this molt will produce ("nether_spitter"), or null when none. Synced, so it is right on
     * the client too, where {@link #getTargetType()} is always null.
     */
    public @Nullable String getSyncedTargetPath() {
        var path = xenomorph.cocoonTargetPath.get();
        return path == null || path.isEmpty() ? null : path;
    }

    private void setTargetType(@Nullable EntityType<?> type) {
        this.targetType = type;
        if (!xenomorph.level().isClientSide) {
            xenomorph.cocoonTargetPath.set(type == null ? "" : BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath());
        }
    }

    /**
     * True while this molt can still be pointed somewhere else.
     * <p>
     * The window closes at the END of SOURCE_COCOONING, not at emergence, because that is where
     * {@code transitionToDestination} actually replaces the entity: from DESTINATION_COCOONING onward the xenomorph IS
     * already its new caste and {@code targetType} has been cleared. "Redirect the molt" therefore has to mean the
     * molt-ENTER phase - there is nothing left to redirect afterwards.
     */
    public boolean canRedirectTarget() {
        // One redirect per molt: once redirected, the second outcome is final and further doses do nothing.
        if (redirected) {
            return false;
        }

        return alternateType != null
            && targetType != null
            && (getState() == CocoonState.PENDING || getState() == CocoonState.SOURCE_COCOONING);
    }

    /** Points this molt at its alternate outcome. Allowed once per molt (see {@link #canRedirectTarget}). */
    public boolean redirectTarget() {
        if (!canRedirectTarget()) {
            return false;
        }

        var previousTarget = targetType;
        setTargetType(alternateType);
        this.alternateType = previousTarget;
        this.redirected = true;
        return true;
    }

    public boolean shouldRunCocoonAction() {
        return getState().shouldRunCocoonAction();
    }

    public boolean isLocked() {
        return getState().isLocked();
    }

    public CocoonState getState() {
        return xenomorph.cocoonState.get();
    }

    public int getAnimationId() {
        return xenomorph.cocoonAnimationId.get();
    }

    public boolean performCocoonTick() {
        stopMovementAndTargeting();

        return switch (getState()) {
            case NONE -> false;
            case PENDING -> {
                beginSourceCocooning();
                yield true;
            }
            case SOURCE_COCOONING -> tickSourceCocooning();
            case DESTINATION_COCOONING -> tickDestinationCocooning();
            case EMERGING -> tickEmerging();
        };
    }

    /**
     * Abandon this molt: the cage is consumed, the state resets and the xenomorph returns to its ordinary graph. Used
     * by the empress ritual when a supervised molt is given back. No-op if nothing is running.
     */
    public void cancel() {
        if (getState() == CocoonState.NONE) {
            return;
        }
        clear();
        incrementAnimationId();
    }

    public void maintainLockedState() {
        if (isLocked()) {
            stopMovementAndTargeting();
        }
    }

    public void beginDestinationCocooning(int destinationTimeInTicks) {
        setTargetType(null);
        this.alternateType = null;
        this.redirected = false;
        this.sourceTimeInTicks = 1;
        this.destinationTimeInTicks = Math.max(destinationTimeInTicks, 1);
        this.elapsedTicks = 0;
        this.retryTicks = 0;
        setState(CocoonState.DESTINATION_COCOONING);
        incrementAnimationId();
        stopMovementAndTargeting();
    }

    private void beginSourceCocooning() {
        this.elapsedTicks = 0;
        setState(CocoonState.SOURCE_COCOONING);
        incrementAnimationId();

        // Royal molts (see royalCocoonTypeFor) form inside a visible resin royal cocoon; other metamorphoses get none
        // (royalCocoonTypeFor returns null).
        EntityType<RoyalCocoon> cocoonType = royalCocoonTypeFor(this.targetType);
        if (cocoonType != null) {
            spawnRoyalCocoon(cocoonType);
        }
    }

    private boolean tickSourceCocooning() {
        elapsedTicks++;

        if (elapsedTicks < sourceTimeInTicks) {
            return true;
        }

        if (retryTicks > 0) {
            retryTicks--;
            return true;
        }

        return transitionToDestination();
    }

    private boolean transitionToDestination() {
        if (targetType == null) {
            clear();
            return false;
        }

        if (forcedNewEntityId != null) {
            return transitionToDestinationWithForcedId(forcedNewEntityId);
        }

        // Snapshot hive faction membership before transitionInto discards the old xenomorph.
        var factionSnapshot = FactionMembershipTransfer.snapshot(xenomorph);

        var transitionResult = EntityTransitionUtil.transitionInto(
            xenomorph,
            targetType,
            GrowthManager.TRANSITION_NBT_KEY_BLACKLIST,
            true
        );

        if (transitionResult instanceof EntityTransitionUtil.EntityTransitionResult.Success<?> success) {
            var newEntity = success.newEntity();

            // Carry over hive faction membership across the new UUID, plus auto-join the parent location if the
            // new form is a xenomorph in territory (handles chestburster -> adolescent).
            FactionMembershipTransfer.apply(factionSnapshot, newEntity);
            // After the transfer (startArrivalGrace uses it to tell a hive-raised daughter, never graced, from a lone
            // royal);
            // before the auto-join below, which asks it. A freshly molted queen outside a hive slab gets a 5-minute
            // grace before
            // she may be adopted, found or dig.
            if (newEntity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen newQueen) {
                com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.startArrivalGrace(newQueen);
            }
            if (xenomorph.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                LocationMembership.autoJoinAtPosition(newEntity, serverLevel);
            }

            if (newEntity instanceof Xenomorph newXenomorph) {
                RoyalCandidateProgress.carryRoyalLineCandidate(xenomorph, newXenomorph);
                newXenomorph.getCocoonManager().beginDestinationCocooning(destinationTimeInTicks);
                handOverRoyalCage(newXenomorph);
                // Record what she emerged from so the client can pick a source-specific emerge animation
                // (queen: molt.prae vs molt.crusher). 'xenomorph' here is the source that is being replaced.
                newXenomorph.cocoonSourceForm.set(sourceFormOf(xenomorph));
            }

            return false;
        }

        if (transitionResult instanceof EntityTransitionUtil.EntityTransitionResult.Obstructed) {
            retryTicks = TRANSITION_RETRY_TIME_IN_TICKS;
            return true;
        }

        clear();
        return false;
    }

    /**
     * The transition done by hand so the emerging form can take a pre-agreed UUID. Same effect as
     * {@link EntityTransitionUtil#transitionInto}, but {@code setUUID} lands between creation and adding, since
     * {@code addFreshEntity} refuses an id already in the world. Order matters: migrate data while the old body is
     * readable, and discard it before adding the new one, because the forced id can be the old body's own id.
     */
    private boolean transitionToDestinationWithForcedId(java.util.UUID forcedId) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            clear();
            return false;
        }

        // The old body goes before the new one is added (it must give up its UUID), so a form whose mod is missing
        // (a predalien without avp_predator) would be refused with the old body already gone. It stays as it is.
        if (com.alien.compatibility.AlienModGates.missingModFor(targetType) != null) {
            return false;
        }

        var created = targetType.create(serverLevel);

        if (!(created instanceof Xenomorph newXenomorph)) {
            if (created != null) {
                created.discard();
            }
            com.alien.Alien.LOGGER.warn(
                "Cocoon: forced-id transition failed - {} did not produce a xenomorph",
                targetType
            );
            clear();
            return false;
        }

        // Snapshot hive faction membership before the old body is discarded, exactly as the ordinary path does.
        var factionSnapshot = FactionMembershipTransfer.snapshot(xenomorph);

        newXenomorph.setPos(xenomorph.position());
        EntityTransitionUtil.migrateEntityData(xenomorph, newXenomorph, FORCED_TRANSITION_NBT_KEY_BLACKLIST);
        newXenomorph.setUUID(forcedId);

        // The kept UUID must not keep a legacy record: legacy-recovery tables are keyed by UUID, and a legacy-dormant
        // queen stands still and does nothing. At promotion she is no longer legacy, so clear it.
        LegacyHiveRecoveryData.getOrCreate(serverLevel.getServer())
            .ifSome(data -> data.forgetLegacyQueen(forcedId));

        // migrateEntityData copies yBodyRot/yHeadRot but not their previous-tick values; left at 0 she would visibly
        // swing
        // round on the first frame.
        newXenomorph.yRotO = newXenomorph.getYRot();
        newXenomorph.yBodyRotO = newXenomorph.yBodyRot;
        newXenomorph.yHeadRotO = newXenomorph.yHeadRot;

        xenomorph.discard();

        if (!serverLevel.addFreshEntity(newXenomorph)) {
            // The old body is already gone, so there is nothing to fall back to. Loud, because it should be
            // impossible: the only id that could collide has just been removed from the world.
            com.alien.Alien.LOGGER.error(
                "Cocoon: forced-id transition FAILED at add - {} could not enter the world as {}. The source body has "
                    + "already been discarded.",
                targetType,
                forcedId
            );
            clear();
            return false;
        }

        FactionMembershipTransfer.apply(factionSnapshot, newXenomorph);
        // Molt grace after the membership transfer (it marks a hive-raised daughter, who is never graced), before the
        // auto-join (which asks it). Applies outside a hive slab only. See QueenCaptivity.startArrivalGrace.
        if (newXenomorph instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen newQueen) {
            com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.startArrivalGrace(newQueen);
        }
        LocationMembership.autoJoinAtPosition(newXenomorph, serverLevel);
        RoyalCandidateProgress.carryRoyalLineCandidate(xenomorph, newXenomorph);
        newXenomorph.getCocoonManager().beginDestinationCocooning(destinationTimeInTicks);
        handOverRoyalCage(newXenomorph);
        newXenomorph.cocoonSourceForm.set(sourceFormOf(xenomorph));

        return false;
    }

    private boolean tickDestinationCocooning() {
        elapsedTicks++;

        if (elapsedTicks < destinationTimeInTicks) {
            return true;
        }

        elapsedTicks = 0;
        setState(CocoonState.EMERGING);
        incrementAnimationId();
        return true;
    }

    private boolean tickEmerging() {
        elapsedTicks++;

        if (elapsedTicks < EMERGE_TIME_IN_TICKS) {
            return true;
        }

        clear();
        return false;
    }

    private static CocoonSourceForm sourceFormOf(Xenomorph source) {
        if (source instanceof Praetorian) {
            return CocoonSourceForm.PRAETORIAN;
        }
        if (source instanceof Crusher) {
            return CocoonSourceForm.CRUSHER;
        }
        return CocoonSourceForm.NONE;
    }

    private void stopMovementAndTargeting() {
        xenomorph.setDeltaMovement(Vec3.ZERO);
        xenomorph.getNavigation().stop();
        xenomorph.setTarget(null);
    }

    private void clear() {
        // She has emerged (or the transition aborted): consume this molt's own cage, found by identity. No-op for
        // non-royal metamorphoses.
        discardRoyalCage();
        setTargetType(null);
        this.alternateType = null;
        this.redirected = false;
        this.forcedNewEntityId = null;
        xenomorph.cocoonSourceForm.set(CocoonSourceForm.NONE);
        this.elapsedTicks = 0;
        this.retryTicks = 0;
        setState(CocoonState.NONE);
    }

    /**
     * Which cocoon type, if any, a molt sits in. Royal adolescents, predalien adolescents and molts into a queen,
     * empress, predalien or harbinger get one; chestbursters never do. The cocoon's strain comes from the molting
     * xenomorph.
     */
    private @Nullable EntityType<RoyalCocoon> royalCocoonTypeFor(@Nullable EntityType<?> target) {
        if (!usesRoyalCocoon(target)) {
            return null;
        }

        return com.alien.common.data.StrainCastes.type(
            com.alien.common.data.StrainCastes.Caste.ROYAL_COCOON,
            xenomorph.getVariant()
        );
    }

    private boolean usesRoyalCocoon(@Nullable EntityType<?> target) {
        // A chestburster's cocoon is its own model, not a cage. A predalien chestburster molts straight to a predalien
        // and
        // would otherwise match PREDALIENS below.
        if (xenomorph.getType().is(AlienEntityTypeTags.CHESTBURSTERS)) {
            return false;
        }

        // A royal adolescent forms inside a cocoon whatever it is on its way to becoming - the source decides.
        if (xenomorph.getType().is(AlienEntityTypeTags.ADOLESCENTS) && xenomorph.isRoyal()) {
            return true;
        }

        if (xenomorph.getType().is(AlienEntityTypeTags.PREDALIEN_ADOLESCENTS)) {
            return true;
        }

        if (target == null) {
            return false;
        }

        // Tags, not a list of entity types, so new strains and destinations are picked up automatically.
        return target.is(AlienEntityTypeTags.QUEENS)
            || target.is(AlienEntityTypeTags.EMPRESSES)
            || target.is(AlienEntityTypeTags.PREDALIENS)
            // Harbingers need their own line, or praetorian -> harbinger would be the one royal molt in the open.
            || target.is(AlienEntityTypeTags.HARBINGERS);
    }

    private void spawnRoyalCocoon(EntityType<RoyalCocoon> type) {
        if (!(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        RoyalCocoon cocoon = type.create(serverLevel);
        if (cocoon == null) {
            return;
        }
        cocoon.moveTo(xenomorph.getX(), xenomorph.getY(), xenomorph.getZ(), xenomorph.getYRot(), 0.0F);
        cocoon.setPersistenceRequired();
        cocoon.setOccupantId(xenomorph.getUUID());

        // Adolescents becoming royals get a 60% cocoon; adults becoming queens keep full size. Every royal cocoon of a
        // strain is the same entity type, so the size can only be recorded here, at creation.
        cocoon.setAdolescentSized(
            xenomorph instanceof com.alien.common.gameplay.entity.living.alien.adolescent.Adolescent
                || xenomorph instanceof com.alien.common.gameplay.entity.living.alien.predalien_adolescent.PredalienAdolescent
        );
        serverLevel.addFreshEntity(cocoon);
        this.royalCageId = cocoon.getUUID();
    }

    /** Hands the cage to the entity that just replaced this one, re-pointing both halves of the link. */
    private void handOverRoyalCage(Xenomorph newXenomorph) {
        if (royalCageId == null || !(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (serverLevel.getEntity(royalCageId) instanceof RoyalCocoon cage) {
            cage.setOccupantId(newXenomorph.getUUID());
        }

        newXenomorph.getCocoonManager().royalCageId = royalCageId;
        this.royalCageId = null;
    }

    /**
     * Removes only this molt's own cage, by identity. A proximity sweep would also delete a neighbouring royal's cage
     * and cancel its molt.
     */
    private void discardRoyalCage() {
        if (royalCageId == null || !(xenomorph.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        if (serverLevel.getEntity(royalCageId) instanceof RoyalCocoon cage) {
            // Clear the link first: the cage kills its occupant when it DIES, and this is a consumption, not a kill.
            cage.setOccupantId(null);
            cage.discard();
        }

        this.royalCageId = null;
    }

    private void setState(CocoonState state) {
        xenomorph.cocoonState.set(state);
    }

    private void incrementAnimationId() {
        xenomorph.cocoonAnimationId.set(xenomorph.cocoonAnimationId.get() + 1);
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(COCOON_STATE_TAG)) {
            // A state name this version doesn't have leaves the state as is; throwing here would make the game delete
            // the alien.
            var savedState = compoundTag.getString(COCOON_STATE_TAG);

            for (var known : CocoonState.values()) {
                if (known.name().equals(savedState)) {
                    setState(known);
                }
            }
        }

        if (compoundTag.contains(COCOON_TARGET_TYPE_TAG)) {
            // An unknown or broken name leaves the type as it was, instead of a pig or a failed load.
            var targetId = ResourceLocation.tryParse(compoundTag.getString(COCOON_TARGET_TYPE_TAG));

            if (targetId != null) {
                BuiltInRegistries.ENTITY_TYPE.getOptional(targetId).ifPresent(this::setTargetType);
            }
        }

        if (compoundTag.contains(COCOON_ALTERNATE_TYPE_TAG)) {
            var alternateId = ResourceLocation.tryParse(compoundTag.getString(COCOON_ALTERNATE_TYPE_TAG));

            if (alternateId != null) {
                BuiltInRegistries.ENTITY_TYPE.getOptional(alternateId).ifPresent(type -> this.alternateType = type);
            }
        }

        if (compoundTag.contains(COCOON_SOURCE_FORM_TAG)) {
            var savedForm = compoundTag.getString(COCOON_SOURCE_FORM_TAG);

            for (var known : CocoonSourceForm.values()) {
                if (known.name().equals(savedForm)) {
                    xenomorph.cocoonSourceForm.set(known);
                }
            }
        }

        if (compoundTag.contains(COCOON_SOURCE_TIME_TAG)) {
            this.sourceTimeInTicks = compoundTag.getInt(COCOON_SOURCE_TIME_TAG);
        }

        if (compoundTag.contains(COCOON_DESTINATION_TIME_TAG)) {
            this.destinationTimeInTicks = compoundTag.getInt(COCOON_DESTINATION_TIME_TAG);
        }

        if (compoundTag.contains(COCOON_ELAPSED_TICKS_TAG)) {
            this.elapsedTicks = compoundTag.getInt(COCOON_ELAPSED_TICKS_TAG);
        }

        this.redirected = compoundTag.getBoolean(COCOON_REDIRECTED_TAG);

        if (compoundTag.hasUUID(COCOON_ROYAL_CAGE_TAG)) {
            this.royalCageId = compoundTag.getUUID(COCOON_ROYAL_CAGE_TAG);
        }

        if (compoundTag.hasUUID(COCOON_FORCED_ID_TAG)) {
            this.forcedNewEntityId = compoundTag.getUUID(COCOON_FORCED_ID_TAG);
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        var state = getState();

        if (state == CocoonState.NONE) {
            return;
        }

        compoundTag.putString(COCOON_STATE_TAG, state.name());

        if (targetType != null) {
            compoundTag.putString(COCOON_TARGET_TYPE_TAG, BuiltInRegistries.ENTITY_TYPE.getKey(targetType).toString());
        }

        if (alternateType != null) {
            compoundTag.putString(COCOON_ALTERNATE_TYPE_TAG, BuiltInRegistries.ENTITY_TYPE.getKey(alternateType).toString());
        }

        compoundTag.putString(COCOON_SOURCE_FORM_TAG, xenomorph.cocoonSourceForm.get().name());

        compoundTag.putInt(COCOON_SOURCE_TIME_TAG, sourceTimeInTicks);
        compoundTag.putInt(COCOON_DESTINATION_TIME_TAG, destinationTimeInTicks);
        compoundTag.putInt(COCOON_ELAPSED_TICKS_TAG, elapsedTicks);
        compoundTag.putBoolean(COCOON_REDIRECTED_TAG, redirected);

        if (royalCageId != null) {
            compoundTag.putUUID(COCOON_ROYAL_CAGE_TAG, royalCageId);
        }

        if (forcedNewEntityId != null) {
            compoundTag.putUUID(COCOON_FORCED_ID_TAG, forcedNewEntityId);
        }
    }
}
