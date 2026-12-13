package com.alien.common.util;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor;
import com.alien.common.gameplay.entity.living.alien.parasite.HuggerImmunity;
import com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.growth.BiomassIncome;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.hive.party.HostCaptureTask;
import com.alien.common.gameplay.hive.structure.HostParking;
import com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem;
import com.alien.common.model.alien.Host;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.tag.AlienBlockTags;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.registry.tag.AlienItemTags;
import com.blib.api.common.entity.v1.BLibEntityPredicates;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

public class AlienPredicates {

    private static final float LOW_BIOMASS_TARGET_THRESHOLD = 0.25F;

    /**
     * Whether the hive ignores this entity entirely: creative and spectator players register nothing on its books
     * (threat, campaigns, siege clock, respites). A game-mode test, not a hostility test; see
     * {@link #isTargetThreatAllowed} for that.
     */
    public static boolean isIgnoredByHive(@org.jetbrains.annotations.Nullable Entity entity) {
        return entity instanceof Player player && (player.isCreative() || player.isSpectator());
    }

    /**
     * Vanilla's {@code Level.hasNearbyAlivePlayer}, but ignoring creative players as well as spectators. Every "is a
     * player too close for the hive to do this" gate should use it, or a creative builder silences the hive around
     * them.
     */
    public static boolean hasNearbyRealPlayer(
        net.minecraft.world.level.Level level,
        double x,
        double y,
        double z,
        double radius
    ) {
        var radiusSqr = radius * radius;
        for (var player : level.players()) {
            if (!player.isAlive() || isIgnoredByHive(player)) {
                continue;
            }
            if (player.distanceToSqr(x, y, z) < radiusSqr) {
                return true;
            }
        }
        return false;
    }

    /** How long an alien holds a retaliation grudge against something that hurt it (10s). */
    private static final int RETALIATION_GRUDGE_TICKS = 200;

    /**
     * Adolescents are hive members but never conscripted into parties or defences. Tag-backed ({@code ADOLESCENTS}
     * covers both adolescent classes and every strain). Don't fix a conscription site by adding them to
     * {@code avp_alien:xenomorphs}: most hive logic filters on that tag, which is what keeps them out.
     */
    public static boolean isJuvenile(@NotNull Entity entity) {
        return entity.getType().is(AlienEntityTypeTags.ADOLESCENTS);
    }

    public static boolean canTarget(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return canContinueTargeting(alien, potentialTarget)
            && isTargetThreatAllowed(alien, potentialTarget);
    }

    /**
     * Whether a sweeping blow (ravager cleave, queen head ram) should pass over this: its own hive and what the hive
     * keeps, meaning allied or same-side aliens, its royals' eggsacks, captured and webbed hosts, hosts carrying its
     * embryos and anything with a facehugger on it. Everything else in the swing is hit, even what the xeno would never
     * choose to hunt (a creeper, a villager while the hive isn't hungry).
     */
    public static boolean isSparedBySweep(@NotNull Alien alien, @NotNull LivingEntity victim) {
        if (alien.isAlliedTo(victim) || isCapturedHost(victim) || isParasiteAttached(victim)) {
            return true;
        }

        if (victim instanceof Ovipositor eggsack) {
            return !isEnemyEggsack(alien, eggsack);
        }

        if (victim instanceof Alien other) {
            return !areAliensEnemies(alien, other);
        }

        return hasEmbryo(victim)
            && !doesTargetHaveEnemyVariantEmbryo(alien.getVariant(), victim)
            && !com.alien.common.gameplay.entity.living.alien.HostMercy.isLifted(alien, victim);
    }

    public static boolean canAcquireTarget(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // A target this alien just proved it can't reach is left alone for a while (ChaseGiveUp); checked before the
        // expensive line-of-sight raycast.
        return canTarget(alien, potentialTarget)
            && !com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isGivenUp(alien, potentialTarget)
            && alien.getSensing().hasLineOfSight(potentialTarget);
    }

    public static boolean canContinueTargeting(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // No strain targets Cameron (CameronsFolly).
        if (com.alien.common.gameplay.entity.living.alien.ovipositor.CameronsFolly.isCameron(potentialTarget)) {
            return false;
        }

        // A fully-bound queen (4+ capture chains) is subdued: she can neither acquire nor keep a combat target.
        if (alien instanceof Queen boundQueen && boundQueen.getBindManager().isFullyBound()) {
            return false;
        }
        if (isHelplessKinQueen(alien, potentialTarget) || isHelplessQueenStrikingKin(alien, potentialTarget)) {
            return false;
        }
        // A host on a drone's back is cargo, not prey. This gates continuation too, so hunters drop it once it's picked
        // up, and it sits above the retaliation override. The carrier stays a valid target; hitting it is how a rescue
        // works.
        if (isCapturedHost(potentialTarget)) {
            return false;
        }
        // The target must still be valid, or be a host this alien no longer spares (HostMercy)...
        return (isValidTarget(alien.getVariant(), potentialTarget) || isUnsparedHost(alien, potentialTarget))
            // ...and not an alien unless an enemy one (strain or hive membership can change mid-targeting)...
            && (!(potentialTarget instanceof Alien targetedAlien) || areAliensEnemies(alien, targetedAlien))
            // ...and for a royal-change cocoon (strain in its entity type), only a rival strain may attack it...
            && (!(potentialTarget instanceof RoyalCocoon cocoon) || alien.getVariant() != cocoon.getVariant())
            // ...and a royal's eggsack (queen or empress) only by an enemy of that royal, or a freshly founded hive's
            // starving workers would harvest their own queen's sack as prey.
            && (!(potentialTarget instanceof Ovipositor eggsack) || isEnemyEggsack(alien, eggsack));
    }

    /**
     * An eggsack's hive identity is the royal it rides: attacking it is allowed exactly when attacking her would be.
     * Matches any {@link Alien} carrier, since the empress isn't a Queen. An orphaned eggsack is never a target.
     */
    private static boolean isEnemyEggsack(@NotNull Alien alien, @NotNull Ovipositor eggsack) {
        return eggsack.getVehicle() instanceof Alien carrier && areAliensEnemies(alien, carrier);
    }

    /**
     * How far above a ground alien a hunting target may be before it counts as unreachable: about what a xenomorph can
     * close by jumping or walking up terrain.
     */
    private static final double MAX_HUNTABLE_HEIGHT_ABOVE = 4.0;

    /** True while this entity is a captured host: on a drone's back (not an ovomorph) or webbed in a host chamber. */
    private static boolean isCapturedHost(@NotNull LivingEntity potentialTarget) {
        // On a drone's back, on its way home.
        if (
            potentialTarget.getVehicle() instanceof Alien captor
                && HostCaptureTask.carriedHost(captor) == potentialTarget
        ) {
            return true;
        }

        // Or webbed in a host chamber waiting for its egg: stored captives are never targets, whatever their faction.
        return HostParking.isParked(potentialTarget);
    }

    /**
     * Stops a ground caste committing to prey it can never reach (phantoms, blazes, any modded flyer). A height check
     * rather than pathfinding, since this runs in target selection. Only for proactive hunting: retaliation is checked
     * earlier. Climbers and swimmers are exempt.
     */
    private static boolean isReachableForHunting(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        if (alien.onClimbable() || alien.isInWater() || potentialTarget.isInWater()) {
            return true;
        }

        // A climber that can climb walls right now hunts anything standing above it (roof, ledge, tower); something
        // hovering in the air is still out of reach.
        if (
            alien instanceof com.blib.api.common.pathfinding.v1.movement.PathSurfaceClimber climber
                && climber.blib$canClimbSurfacesNow()
                && (potentialTarget.onGround() || potentialTarget.isPassenger() || potentialTarget.onClimbable())
        ) {
            return true;
        }

        return potentialTarget.getY() - alien.getY() <= MAX_HUNTABLE_HEIGHT_ABOVE;
    }

    /**
     * {@return whether {@code potentialTarget} hurt this alien recently enough to count as a fight} 10 s, or 25 s for
     * an attacker above it (ChaseGiveUp.ELEVATED_PERSIST_TICKS), counted from the leash-refreshed stamp: an attacker
     * that stays alive within AlienRetaliation.PERSIST_RADIUS keeps counting for as long as it stays, and the window
     * only runs once it dies or leaves. Giving up the chase is ChaseGiveUp's job, from the real-hit time. Shared by the
     * retaliation override and the target sensor's self-defence priority.
     */
    public static boolean isRecentAttacker(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        var grudgeTicks = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isElevated(alien, potentialTarget)
            ? com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.ELEVATED_PERSIST_TICKS
            : RETALIATION_GRUDGE_TICKS;
        return potentialTarget == alien.getLastHurtByMob()
            && alien.tickCount - alien.getLastHurtByMobTimestamp() < grudgeTicks;
    }

    private static boolean isTargetThreatAllowed(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // Retaliation override: something that recently hurt this alien is a valid target whatever the tiers say. The
        // ally rules in canContinueTargeting still apply, so friendly fire never starts a civil war.
        if (isRecentAttacker(alien, potentialTarget)) {
            return true;
        }

        if (isAlienTarget(alien, potentialTarget)) {
            return true;
        }

        // Vermin rule: non-alien monsters inside a hive's slab are always huntable, whatever the prey tiers.
        if (
            potentialTarget instanceof net.minecraft.world.entity.monster.Monster
                && !com.alien.Alien.MOD_ID.equals(
                    net.minecraft.world.entity.EntityType.getKey(potentialTarget.getType()).getNamespace()
                )
        ) {
            var verminLocation = HiveLocationRegistry.INSTANCE.getByChunk(
                potentialTarget.level().dimension(),
                potentialTarget.chunkPosition()
            );
            if (verminLocation != null && verminLocation.withinSlab(potentialTarget.blockPosition().getY())) {
                return true;
            }
        }

        if (isHated(alien, potentialTarget)) {
            return true;
        }

        if (potentialTarget.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_3_HIGH_DANGER)) {
            return true;
        }

        if (potentialTarget.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_2_LOW_DANGER)) {
            return isReachableForHunting(alien, potentialTarget)
                && (isHiveLowOnBiomass(alien) || isActiveBiomassHuntingPartyMember(alien));
        }

        if (potentialTarget.getType().is(AlienEntityTypeTags.XENOMORPH_THREAT_1_PASSIVE)) {
            return false;
        }

        // Anything valid and not ignored, passive or high-danger counts as low danger, so modded hostiles enter the
        // biomass-gated prey pool without a tag.
        return isReachableForHunting(alien, potentialTarget)
            && (isHiveLowOnBiomass(alien) || isActiveBiomassHuntingPartyMember(alien));
    }

    /**
     * True when {@code alien} is a materialized member of an active {@code HiveParty.BiomassHunting} party; those hunt
     * proactively without waiting for {@link #isHiveLowOnBiomass}.
     */
    private static boolean isActiveBiomassHuntingPartyMember(@NotNull Alien alien) {
        var membership = alien.partyMembership();
        if (membership == null) {
            return false;
        }
        var location = HiveLocationRegistry.INSTANCE.get(membership.sourceLocationId());
        if (location == null) {
            return false;
        }
        for (var party : location.parties()) {
            if (party.id().equals(membership.partyId())) {
                return party instanceof com.alien.common.gameplay.hive.party.HiveParty.BiomassHunting;
            }
        }
        return false;
    }

    private static boolean isHiveLowOnBiomass(@NotNull Alien alien) {
        var location = findHomeLocation(alien);
        return location != null && isLocationLowOnBiomass(location);
    }

    /**
     * True when {@code location}'s biomass is at or below {@link #LOW_BIOMASS_TARGET_THRESHOLD} of its cap. Public so
     * location-level callers without a live alien share the same definition.
     */
    public static boolean isLocationLowOnBiomass(@NotNull HiveLocation location) {
        var cap = BiomassIncome.biomassCap(location, HiveLocationRegistry.INSTANCE.config());
        return cap > 0 && location.biomass() <= Math.ceil(cap * LOW_BIOMASS_TARGET_THRESHOLD);
    }

    private static HiveLocation findHomeLocation(@NotNull Alien alien) {
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(alien.getUUID())) {
            if (!HiveLocationIds.isHiveLocationId(factionId)) {
                continue;
            }

            var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(factionId));

            if (location != null && location.isAlive()) {
                return location;
            }
        }

        return null;
    }

    public static boolean isAlienTarget(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // The target is tagged as an alien...
        return potentialTarget.getType().is(AlienEntityTypeTags.ALIENS)
            // ...is an Alien...
            && potentialTarget instanceof Alien potentialAlienTarget
            // ...and the two are enemies (opposing hives or strains).
            && areAliensEnemies(alien, potentialAlienTarget);
    }

    public static boolean areAliensEnemies(Alien first, Alien second) {
        // The irradiated strain is allied across lineages and hostile to everything else. Checked before the lineage
        // test because each converted hive is its own lineage of one.
        if (isIrradiated(first) && isIrradiated(second)) {
            return false;
        }

        // Different strains always fight; same-strain hives fight unless united under the same empress.
        return areAliensDifferentStrains(first, second)
            || AlienTerritoryWarSystem.areAlienLineagesEnemies(first, second);
    }

    private static boolean isIrradiated(Alien alien) {
        return alien.getVariant() == com.alien.common.model.alien.variant.AlienVariant.IRRADIATED;
    }

    /**
     * Whether this is a helpless royal: a chained queen, or an incapacitated queen or empress (the QUEENS tag includes
     * empresses, which don't extend Queen).
     */
    private static boolean isHelplessRoyal(@NotNull LivingEntity entity) {
        if (!entity.getType().is(AlienEntityTypeTags.QUEENS)) {
            return false;
        }

        // Only the queen can be chained (BindManager); incapacitation is shared via IncapacitatableRoyal.
        if (entity instanceof Queen chained && chained.getBindManager().hasAnyChain()) {
            return true;
        }

        return entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
            && royal.isIncapacitated();
    }

    /**
     * Kin mercy the other way: a helpless royal never strikes her own strain, whatever the lineage, since rescuers
     * recruit on strain alone. Lapses once she is free.
     */
    public static boolean isHelplessQueenStrikingKin(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return isHelplessRoyal(alien)
            && potentialTarget instanceof Alien kin
            && !areAliensDifferentStrains(alien, kin);
    }

    /**
     * Kin mercy: a helpless royal of the attacker's own strain is never a valid target, even for a rival lineage at war
     * (her kind break chains, not necks). Rival strains may still execute her. Enforced both in targeting and in
     * {@code Alien.setTarget}, which callers can reach directly.
     */
    public static boolean isHelplessKinQueen(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return isHelplessRoyal(potentialTarget)
            && potentialTarget instanceof Alien helplessRoyal
            && !areAliensDifferentStrains(alien, helplessRoyal);
    }

    /**
     * A hive never attacks its own queen (or empress): members of her lineage never target her, whatever the strain
     * bookkeeping says. A safety net for legacy queens whose recorded variant may not match; a queen in another
     * lineage's territory is still fair game.
     */
    public static boolean isOwnLineageQueen(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // The QUEENS tag, not instanceof: it includes empresses.
        if (!potentialTarget.getType().is(AlienEntityTypeTags.QUEENS)) {
            return false;
        }
        var alienLineage = AlienTerritoryWarSystem.lineageOf(alien.getUUID());
        var queenLineage = AlienTerritoryWarSystem.lineageOf(potentialTarget.getUUID());
        return alienLineage != null && alienLineage.equals(queenLineage);
    }

    private static boolean areAliensDifferentStrains(Alien first, Alien second) {
        return !Objects.equals(first.isAberrant(), second.isAberrant())
            || !Objects.equals(first.isIrradiated(), second.isIrradiated())
            || !Objects.equals(first.isNetherAfflicted(), second.isNetherAfflicted());
    }

    public static boolean isValidTarget(AlienVariant selfVariant, @NotNull LivingEntity potentialTarget) {
        return isValidIgnoringEmbryo(potentialTarget)
            // ...and shouldn't attack hosts carrying an embryo (unless it's an enemy strain's).
            && (!AlienPredicates.hasEmbryo(potentialTarget) || doesTargetHaveEnemyVariantEmbryo(selfVariant, potentialTarget));
    }

    /**
     * {@return whether this host has lost the hive's mercy with this alien} (it struck an alien, or attacked a queen).
     * Only the embryo exemption is set aside; every other validity rule still applies.
     */
    private static boolean isUnsparedHost(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return hasEmbryo(potentialTarget)
            && isValidIgnoringEmbryo(potentialTarget)
            && com.alien.common.gameplay.entity.living.alien.HostMercy.isLifted(alien, potentialTarget);
    }

    /** Every validity rule except the embryo exemption. */
    private static boolean isValidIgnoringEmbryo(@NotNull LivingEntity potentialTarget) {
        // Not on the data-driven ignore list (bats, creepers, anything packs add)...
        return !potentialTarget.getType().is(AlienEntityTypeTags.IGNORED_BY_XENOMORPHS)
            // ...alive...
            && potentialTarget.isAlive()
            // ...attackable...
            && potentialTarget.attackable()
            // ...not an invulnerable player...
            && (!(potentialTarget instanceof Player) || !BLibEntityPredicates.isInvulnerable(potentialTarget))
            // ...and no parasite attached.
            && !AlienPredicates.isParasiteAttached(potentialTarget);
    }

    private static boolean doesTargetHaveEnemyVariantEmbryo(AlienVariant selfVariant, @NotNull LivingEntity potentialTarget) {
        return potentialTarget instanceof Host host && host.getEmbryoType()
            .isSomeAnd(
                embryoType -> AlienVariantTypes.getFor(embryoType)
                    .isSomeAnd(alienVariantType -> !Objects.equals(selfVariant, alienVariantType.variant()))
            );
    }

    public static boolean isTargetingHiveMember(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // A mob...
        return potentialTarget instanceof Mob mob
            // ...with a target...
            && mob.getTarget() != null
            // ...that is an alien...
            && mob.getTarget() instanceof Alien targetedAlien
            // ...of this alien's hive.
            && areAliensSameHive(alien, targetedAlien);
    }

    public static boolean areAliensSameHive(@NotNull Alien alien, @NotNull Alien otherAlien) {
        var hiveSignatureOption = alien.getHiveManager().signature();
        var otherHiveSignatureOption = otherAlien.getHiveManager().signature();

        // Aliens without a hive are never in the same hive.
        return hiveSignatureOption.isSome()
            && otherHiveSignatureOption.isSome()
            && Objects.equals(hiveSignatureOption, otherHiveSignatureOption);
    }

    public static boolean isStandingOnResin(@NotNull LivingEntity potentialTarget) {
        var basePos = potentialTarget.blockPosition();
        var belowPos = basePos.below();
        var baseBlockState = potentialTarget.level().getBlockState(basePos);
        var belowBlockState = potentialTarget.level().getBlockState(belowPos);

        return baseBlockState.is(AlienBlockTags.RESIN) || belowBlockState.is(AlienBlockTags.RESIN);
    }

    private static boolean isHated(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        if (BLibEntityPredicates.isInvulnerable(potentialTarget)) {
            // Can't hate an invulnerable target.
            return false;
        }

        return potentialTarget.getType().is(AlienEntityTypeTags.HATED_BY_XENOMORPHS)
            || isTargetingHiveMember(alien, potentialTarget);
    }

    public static boolean hasEmbryo(Entity target) {
        return target instanceof Host host && host.getEmbryoType().isSome();
    }

    public static boolean isFreeHost(Entity parasite, Entity hostTarget) {
        return BLibEntityPredicates.isAlive(hostTarget) &&
            isHost(hostTarget) &&
            !hasEmbryo(hostTarget) &&
            !isSelfOrOtherParasiteAttached(parasite, hostTarget)
            && !hasFacehuggerResistantHelmet((LivingEntity) hostTarget)
            // A host that just tore a hugger off gets 30 seconds before the next. This is the one choke point every
            // route onto a face passes through.
            && !HuggerImmunity.isImmune(hostTarget)
            // ...and never a creative or spectator player.
            && !isIgnoredByHive(hostTarget);
    }

    /**
     * Entity tag avp_predator puts on a victim bound to a sarcophagus. While bound it counts as a host whatever its
     * type, and facehuggers smell it from further and prefer it (FacehuggerGOAP). A plain string so there is no
     * dependency; keep it equal to SacrificeBinding.BOUND_TAG.
     */
    public static final String BOUND_SACRIFICE_TAG = "avp_predator.bound_sacrifice";

    /**
     * Whether an entity is bound to a sarcophagus.
     *
     * @param target any entity
     * @return true if bound
     */
    public static boolean isBoundSacrifice(Entity target) {
        return target.getTags().contains(BOUND_SACRIFICE_TAG);
    }

    public static boolean isHost(Entity target) {
        return (target.getType().is(AlienEntityTypeTags.HOSTS) || isBoundSacrifice(target)) &&
            BLibEntityPredicates.isAlive(target) &&
            !BLibEntityPredicates.isBaby(target) &&
            !BLibEntityPredicates.isInvulnerable(target);
    }

    public static boolean isParasiteAttached(Entity target) {
        return target.hasPassenger(passenger -> passenger.getType().is(AlienEntityTypeTags.PARASITES));
    }

    public static boolean isSelfOrOtherParasiteAttached(Entity parasite, Entity target) {
        return target.hasPassenger(
            passenger -> passenger.equals(parasite) || passenger.getType().is(AlienEntityTypeTags.PARASITES)
        );
    }

    public static boolean hasFacehuggerResistantHelmet(LivingEntity livingEntity) {
        return livingEntity.getItemBySlot(EquipmentSlot.HEAD)
            .is(AlienItemTags.FACEHUGGER_RESISTANT_HELMETS);
    }
}
