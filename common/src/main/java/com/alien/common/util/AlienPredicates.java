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
     * ⭐⭐ THE HIVE DOES NOT SEE THIS ENTITY AT ALL.
     * <p>
     * [stated] "creative and spectator shouldnt build up anything or threat level. hive should treat these players as
     * if they arent even there."
     * </p>
     * <p>
     * The stance already existed in about a dozen places, each written out by hand as
     * {@code player.isCreative() || player.isSpectator()} - and the ones that had been MISSED were the expensive kind:
     * an admin swinging a sword in creative was stamping attack campaigns, feeding the siege clock, arming combat
     * respites and earning himself a retribution raid. One named predicate, so a new hive system asks the question
     * instead of remembering to write the check.
     * </p>
     * <p>
     * ⚠ THIS IS A GAMEMODE TEST, NOT A HOSTILITY TEST. It says nothing about whether a mob is a valid target - that is
     * {@link #isTargetThreatAllowed}. It answers only "should this player's presence and actions register on the hive's
     * books at all", and for creative and spectator the answer is no.
     * </p>
     */
    public static boolean isIgnoredByHive(@org.jetbrains.annotations.Nullable Entity entity) {
        return entity instanceof Player player && (player.isCreative() || player.isSpectator());
    }

    /**
     * Vanilla's {@code Level.hasNearbyAlivePlayer} with creative players removed as well as spectators.
     * <p>
     * ⚠⚠ EVERY "is a player too close for the hive to do this" GATE MUST USE THIS. Vanilla's version drops spectators
     * and keeps creative, so a builder flying around in creative silently suppressed surface parties, vent planting and
     * reserve materialisation for 32 blocks in every direction - the hive going quiet for exactly the person most
     * likely to be watching it.
     * </p>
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
     * ⭐⭐ A CHILD. [stated] "adolescents should be exempt from most if not all hive parties they arent attackers or
     * workers or builders they are children whos only job is growing into adults."
     * <p>
     * They ARE hive members - they live there, they are counted, they are protected - but they are never CONSCRIPTED.
     * This became necessary the moment they were reparented onto {@code Xenomorph} so their molt would run: every hive
     * system that selects by class rather than by caste tag suddenly saw them.
     * </p>
     * <p>
     * ⚠ TAG-BACKED ON PURPOSE. There are two adolescent classes ({@code Adolescent}, which also backs the royal, and
     * {@code PredalienAdolescent}), so an instanceof list would rot; {@code ADOLESCENTS} already covers both plus every
     * strain. ⚠ AND THE CONVERSE: do NOT "fix" a conscription site by adding adolescents to the
     * {@code avp_alien:xenomorphs} tag - most hive logic filters on THAT, and it is what keeps them out of raid wave
     * pools, attack/host-hunt/biomass/surface parties, throne defence and the dormant-queen purge for free.
     * </p>
     */
    public static boolean isJuvenile(@NotNull Entity entity) {
        return entity.getType().is(AlienEntityTypeTags.ADOLESCENTS);
    }

    public static boolean canTarget(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return canContinueTargeting(alien, potentialTarget)
            && isTargetThreatAllowed(alien, potentialTarget);
    }

    public static boolean canAcquireTarget(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // Oct 7: a target this alien just proved it cannot reach is left alone for a while (ChaseGiveUp) - checked
        // before the line-of-sight raycast, which is the expensive part.
        return canTarget(alien, potentialTarget)
            && !com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isGivenUp(alien, potentialTarget)
            && alien.getSensing().hasLineOfSight(potentialTarget);
    }

    public static boolean canContinueTargeting(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // Nov 7 - [stated] "all alien strains do not target this mob even if its in the hive" (CameronsFolly).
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
        // A host on a drone's back is CARGO, not prey. The hive spent a whole party fetching it and is carrying it
        // home to a chamber to be implanted - killing it on the way is pure self-sabotage. A tester watched a spitter
        // shoot the wolf a drone was hauling, purely because a wolf reads as a low-tier threat.
        //
        // This gates CONTINUATION as well as acquisition (canAcquireTarget runs through here), so a xenomorph that was
        // already hunting the wolf DROPS it the moment a drone picks it up. It also sits ABOVE the retaliation
        // override in isTargetThreatAllowed, which is ANDed with this - so even a captive that lashes out on the way
        // home does not get itself shot by the escort. The carrier itself stays a valid target: hitting IT is how a
        // rescue works.
        if (isCapturedHost(potentialTarget)) {
            return false;
        }
        // Target must still be valid - OR be a host this alien no longer spares (HostMercy: it struck this alien, or
        // attacked a royal of its lineage)...
        return (isValidTarget(alien.getVariant(), potentialTarget) || isUnsparedHost(alien, potentialTarget))
            // AND is not an alien OR if it is an alien, is an enemy alien.
            // We add this check here because the target alien might change strain or hive membership mid-targeting.
            && (!(potentialTarget instanceof Alien targetedAlien) || areAliensEnemies(alien, targetedAlien))
            // AND, for a royal-change cocoon (a plain Mob with its strain encoded in its entity type), only a rival
            // strain may attack it -- a xenomorph never strikes its own strain's forming royal.
            && (!(potentialTarget instanceof RoyalCocoon cocoon) || alien.getVariant() != cocoon.getVariant())
            // AND, for a royal's eggsack - queen OR empress (a plain Mob riding her, so no ally shield applies) - only
            // an
            // ENEMY of that queen may attack it. Untagged, the eggsack fell through every threat tier to the
            // "low-danger prey" fallback - harmless around a rich hive, but a FRESHLY FOUNDED hive is biomass-starved,
            // so the second queen's own newly spawned workers entered prey mode and harvested her brand-new eggsack
            // (reading as "the hive attacking her"). Ally rules sit above the retaliation override, so her own side
            // can never attack it even after friendly fire; rival strains/lineages still can - hive war intact.
            // [Flag for teammate review: aggression/threat targeting flow.]
            && (!(potentialTarget instanceof Ovipositor eggsack) || isEnemyEggsack(alien, eggsack));
    }

    /**
     * An eggsack's hive identity is the ROYAL it rides: attacking it is allowed exactly when attacking HER would be.
     * The carrier is matched as any {@link Alien} (not just {@link Queen}) because the EMPRESS carries the same
     * Ovipositor entity but extends Xenomorph, not Queen - a Queen-only match would have made her eggsack untouchable
     * even for rival lineages. An orphaned eggsack (royal dead/gone) is never a target - it self-discards within a tick
     * anyway.
     */
    private static boolean isEnemyEggsack(@NotNull Alien alien, @NotNull Ovipositor eggsack) {
        return eggsack.getVehicle() instanceof Alien carrier && areAliensEnemies(alien, carrier);
    }

    /**
     * True if this entity is currently being carried off by a xenomorph as a captured host.
     * <p>
     * Deliberately routed through {@code HostCaptureTask.carriedHost}, which only ever returns a NON-alien passenger,
     * so this covers captives without also shielding an ovomorph riding an egg-hauler from a rival hive's attention.
     */
    /**
     * How far above a ground alien a hunting target may sit before it counts as unreachable. Roughly the height a
     * xenomorph can close on by jumping or by walking up terrain; anything hovering higher is never caught.
     */
    private static final double MAX_HUNTABLE_HEIGHT_ABOVE = 4.0;

    private static boolean isCapturedHost(@NotNull LivingEntity potentialTarget) {
        // On a drone's back, on its way home.
        if (
            potentialTarget.getVehicle() instanceof Alien captor
                && HostCaptureTask.carriedHost(captor) == potentialTarget
        ) {
            return true;
        }

        // Or webbed to the wall of a host chamber, waiting for its egg. A captive is MEAT IN STORAGE, not an enemy on
        // the field - and that holds however much the hive hates what it is. A marine the hive went to the trouble of
        // dragging home got executed in its own chamber, purely because marines are a hated faction. Killing the thing
        // you captured is the same self-sabotage as the spitter shooting the wolf a drone was carrying.
        return HostParking.isParked(potentialTarget);
    }

    /**
     * Blocks a GROUND caste from committing to prey it can never actually reach.
     * <p>
     * A biomass hunting party that aggros a phantom walks under it forever: the target is legitimate, the pathing is
     * legitimate, and the party circles beneath it until something else interrupts. Blaze, breeze and ghast do the same
     * thing, and the catch-all at the bottom of the tier check sweeps every modded flyer into the same trap, so naming
     * the four in a tag would only fix the four we happen to know about.
     * <p>
     * Height rather than pathfinding on purpose: this runs inside target selection, and building a Path per candidate
     * per scan is far too expensive for what it buys. A hoverer sits well above its pursuer, so the gap is the cheap
     * tell.
     * <p>
     * Applies ONLY to proactive HUNTING. Retaliation is checked earlier and is untouched - something that hurts this
     * alien stays a valid target however far out of reach it is, which is what keeps a spitter shooting back at a blaze
     * instead of ignoring it. Climbers are exempt: a xenomorph on a wall reaches things a drone on the floor cannot.
     */
    private static boolean isReachableForHunting(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        if (alien.onClimbable() || alien.isInWater() || potentialTarget.isInWater()) {
            return true;
        }

        // 🚨 Nov 10 - A WALL CLIMBER REACHES WHAT STANDS ABOVE IT. [tester] drones at the jungle temple "not after the
        // villagers" on its roof, "not even trying to path or climb": a villager more than 4 blocks up was not huntable
        // at all - the rule above was written before xenomorphs could climb, and its only climber exemption was a
        // vanilla LADDER. A xenomorph (or facehugger) that can climb walls right now hunts anything STANDING up there -
        // on a roof, a ledge, a tower. Something hovering in the air (a phantom, a blaze) still is not: a climber
        // cannot
        // reach the sky any more than a walker can, which is what this rule exists to stop.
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
     * {@return whether {@code potentialTarget} hurt this alien recently enough to count as a fight it is in} The one
     * definition of "just hurt me": 10 s, or 25 s for an attacker standing above it
     * (ChaseGiveUp.ELEVATED_PERSIST_TICKS, so a shooter on a ledge does not read as "too high to hunt" between its own
     * shots). Shared by the retaliation override below and the target sensor's self-defence priority.
     */
    public static boolean isRecentAttacker(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        var grudgeTicks = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.isElevated(alien, potentialTarget)
            ? com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.ChaseGiveUp.ELEVATED_PERSIST_TICKS
            : RETALIATION_GRUDGE_TICKS;
        return potentialTarget == alien.getLastHurtByMob()
            && alien.tickCount - alien.getLastHurtByMobTimestamp() < grudgeTicks;
    }

    private static boolean isTargetThreatAllowed(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // RETALIATION OVERRIDE: whatever the threat tiers say, something that recently hurt this alien is a
        // valid target - an iron golem beating on the queen dies, ignore-list or not. The validity/ally rules
        // in canContinueTargeting still apply on top of this, so friendly fire from the alien's own side never
        // escalates into a civil war; only the tier gating below is bypassed.
        // Oct 17: a target ABOVE (shooting down from a ledge) is remembered for 25 s, not 10 - otherwise it reads as
        // "too high to hunt" again between its own shots. See ChaseGiveUp.ELEVATED_PERSIST_TICKS.
        if (isRecentAttacker(alien, potentialTarget)) {
            return true;
        }

        if (isAlienTarget(alien, potentialTarget)) {
            return true;
        }

        // VERMIN RULE: non-alien monsters INSIDE a hive's slab are always huntable - the hive keeps its own
        // halls clean (and turns intruding vermin into biomass) regardless of the prey tiers below. Covers
        // mobs that bypass natural-spawn suppression (event/horde mods, pre-construction cave survivors).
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

        // Match the old 1.21.1 aggro baseline: anything valid and not explicitly ignored/passive/high-danger is
        // treated as low danger, so modded hostile mobs still enter the biomass-gated prey pool without a data tag.
        return isReachableForHunting(alien, potentialTarget)
            && (isHiveLowOnBiomass(alien) || isActiveBiomassHuntingPartyMember(alien));
    }

    /**
     * True when {@code alien} is a currently-materialized member of an active {@code HiveParty.BiomassHunting} party.
     * Unlike the passive hive-wide biomass gate above, this party's whole purpose is proactive THREAT_2 hunting, so its
     * members bypass {@link #isHiveLowOnBiomass} entirely rather than only engaging once the hive is already
     * struggling.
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
     * True when {@code location}'s current biomass is at or below {@link #LOW_BIOMASS_TARGET_THRESHOLD} (25%) of its
     * cap. Public so location-level callers that don't have a live {@link Alien} entity — e.g.
     * {@code SurfacePartyLifecycleTask}'s opportunistic-claim gating — can use the exact same "low biomass" definition
     * as the hive-wide threat-tier gate above, rather than maintaining a second, differently-shaped threshold.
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
        // If a target is tagged as an alien...
        return potentialTarget.getType().is(AlienEntityTypeTags.ALIENS)
            // AND target is a typed alien...
            && potentialTarget instanceof Alien potentialAlienTarget
            // AND aliens are enemies (either opposing hives or opposing strains).
            && areAliensEnemies(alien, potentialAlienTarget);
    }

    // This function is here for semantics reasons.
    public static boolean areAliensEnemies(Alien first, Alien second) {
        // BONDED THROUGH PAIN. The irradiated strain is the one exception to hive war: every irradiated alien is
        // allied to every other irradiated alien REGARDLESS OF LINEAGE, and hostile to everything else.
        //
        // This has to short-circuit BEFORE the lineage comparison, and that is the whole point. Each converted hive is
        // minted its own lineage of one - it is an island - so by the ordinary rule two irradiated hives read as rival
        // lineages and would fight. They do not. Note this also makes the strain's rescue behaviour work: any
        // irradiated xenomorph will come for any other, which is the same fact seen from the other side.
        if (isIrradiated(first) && isIrradiated(second)) {
            return false;
        }

        // Different strains always fight. Same-strain hives also fight when their lineages are not unified under the
        // same empress authority.
        return areAliensDifferentStrains(first, second)
            || AlienTerritoryWarSystem.areAlienLineagesEnemies(first, second);
    }

    private static boolean isIrradiated(Alien alien) {
        return alien.getVariant() == com.alien.common.model.alien.variant.AlienVariant.IRRADIATED;
    }

    /**
     * KIN MERCY: a HELPLESS queen of the attacker's OWN STRAIN - chained OR incapacitated (downed) - is never a valid
     * target, not even for a rival lineage at war with hers. Helpless royalty transcends the hive feud: her kind break
     * chains ({@code QueenRescueManager}), never necks. Rival STRAINS retain execution rights - a helpless rival queen
     * is a war prize. Consequence, accepted by design: a same-strain hive war cannot finish a DOWNED queen; she must be
     * beaten while standing.
     * <p>
     * Public and named because it is enforced in TWO places that cannot see each other. The targeting pipeline asks it
     * through {@link #canContinueTargeting}, which every sensor path funnels into - but {@code Alien.setTarget} trusts
     * its caller completely, so anything holding an entity reference can force a target past the sensors entirely.
     * Convoy dispatch, hive aggro and the cry-for-help listener all do exactly that, and the listener's
     * {@code retargetIfPossible} copies whatever the crier was already fighting straight onto a freshly summoned
     * defender. One definition, enforced at both doors.
     */
    /**
     * KIN MERCY, the other way round: a HELPLESS queen does not strike her own strain, whatever their lineage.
     * <p>
     * {@code QueenRescueManager.isEligibleRescuer} recruits on STRAIN ALONE - lineage is not consulted, because kin
     * cross hive lines to free captive royalty. Her own hostility test does not: {@link #areAliensEnemies} counts a
     * rival lineage as an enemy. So a rescuer from another lineage was simultaneously entitled to break her chains and
     * a legitimate target for her while doing it, and she would maul whichever of her rescuers happened to be at war
     * with her - intermittently, since the ones sharing her lineage were never valid targets anyway.
     * <p>
     * Mercy has to run both ways or it is not mercy. If her kind will cross the feud to free her, she does not get to
     * open them up for it while they work. This lapses the moment she is free, and rival STRAINS are untouched by it -
     * they were never coming to help.
     */
    /**
     * ⚠⚠ THE EMPRESS WAS NOT COVERED BY ANY OF THE THREE MERCY RULES. She extends Xenomorph and NOT Queen, so every
     * {@code instanceof Queen} here fell straight through for her: a downed empress could strike the kin coming to free
     * her, her own kin would attack her while she lay there, and her own lineage was free to target her.
     * XenomorphTargetSensors.applyHiveWorkerLeash already learned this exact lesson - the QUEENS tag CONTAINS
     * #avp_alien:empresses - and the fix never reached this file.
     */
    private static boolean isHelplessRoyal(@NotNull LivingEntity entity) {
        if (!entity.getType().is(AlienEntityTypeTags.QUEENS)) {
            return false;
        }

        // ⚠ CHAINS ARE THE QUEEN'S ALONE - only she has a BindManager - but incapacitation is shared through
        // IncapacitatableRoyal, which the empress DOES implement.
        if (entity instanceof Queen chained && chained.getBindManager().hasAnyChain()) {
            return true;
        }

        return entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal royal
            && royal.isIncapacitated();
    }

    public static boolean isHelplessQueenStrikingKin(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return isHelplessRoyal(alien)
            && potentialTarget instanceof Alien kin
            && !areAliensDifferentStrains(alien, kin);
    }

    public static boolean isHelplessKinQueen(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return isHelplessRoyal(potentialTarget)
            && potentialTarget instanceof Alien helplessRoyal
            && !areAliensDifferentStrains(alien, helplessRoyal);
    }

    /**
     * ⭐⭐⭐ A HIVE NEVER ATTACKS ITS OWN QUEEN. NOT WHEN SHE IS HELPLESS - EVER.
     * <p>
     * [stated] "got a hive killing it's own queen again" and "saw the queen off her sack killing her xenos", both on a
     * LEGACY queen.
     * </p>
     * <p>
     * ⚠⚠ THE EXISTING MERCY ONLY COVERS A HELPLESS QUEEN - chained or incapacitated - and everything else relies on
     * variant and lineage bookkeeping agreeing. A legacy queen is exactly the case where that bookkeeping is least
     * trustworthy: she predates the lineage system, and if her recorded variant or lineage does not line up with the
     * hive around her, {@code areAliensDifferentStrains} reads her as a rival strain and the whole hive turns on her.
     * </p>
     * <p>
     * ⭐ SHARING A LINEAGE IS THE TEST, and it is a safety net rather than a replacement: a queen who invades somebody
     * else's territory has a DIFFERENT lineage, so she is still fair game. This only says that members of her own
     * lineage may never aim at her, whatever the strain bookkeeping thinks.
     * </p>
     */
    public static boolean isOwnLineageQueen(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        // ⚠ THE QUEENS TAG, NOT instanceof - it contains #avp_alien:empresses, and "a hive never attacks its own
        // queen" was never meant to exclude the royal who outranks her.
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
            // AND *shouldn't* attack entities with an embryo inside them.
            && (!AlienPredicates.hasEmbryo(potentialTarget) || doesTargetHaveEnemyVariantEmbryo(selfVariant, potentialTarget));
    }

    /**
     * {@return whether this host has lost the hive's mercy with this alien} Oct 17 - [stated] "any host that hits an
     * alien gets attacked. any host that attacks an alien queen their ignore is lifted and the whole hive attacks." ⚠
     * Every OTHER validity rule still applies - only the embryo exemption is set aside; a parasite still on its face
     * keeps it spared.
     */
    private static boolean isUnsparedHost(@NotNull Alien alien, @NotNull LivingEntity potentialTarget) {
        return hasEmbryo(potentialTarget)
            && isValidIgnoringEmbryo(potentialTarget)
            && com.alien.common.gameplay.entity.living.alien.HostMercy.isLifted(alien, potentialTarget);
    }

    /** Every validity rule except the embryo exemption. */
    private static boolean isValidIgnoringEmbryo(@NotNull LivingEntity potentialTarget) {
        // Pacifist list (bats, creepers, anything modpacks add) is data-driven via the tag.
        return !potentialTarget.getType().is(AlienEntityTypeTags.IGNORED_BY_XENOMORPHS)
            // AND the target must be alive in order for it to be killed (duh).
            && potentialTarget.isAlive()
            // AND can't attack what can't be attacked (duh).
            && potentialTarget.attackable()
            // AND can't attack immortal players.
            && (!(potentialTarget instanceof Player) || !BLibEntityPredicates.isInvulnerable(potentialTarget))
            // AND *shouldn't* attack entities with a parasite attached.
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
        // Mobs hold targeting behavior...
        return potentialTarget instanceof Mob mob
            // AND the target must not be null.
            && mob.getTarget() != null
            // AND the mob's target is an alien.
            && mob.getTarget() instanceof Alien targetedAlien
            // AND the mob's targeted alien is the same hive as this alien.
            && areAliensSameHive(alien, targetedAlien);
    }

    public static boolean areAliensSameHive(@NotNull Alien alien, @NotNull Alien otherAlien) {
        var hiveSignatureOption = alien.getHiveManager().signature();
        var otherHiveSignatureOption = otherAlien.getHiveManager().signature();

        // Two aliens with null/missing hives are not considered part of the same hive.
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
            // If the target is immortal, then alien can't "hate" them.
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
            // A host that has just torn a hugger off its face gets 30 seconds before the next one may try. This is the
            // one choke point every route onto a face passes through - GOAP targeting, an ovomorph's hatch desire, and
            // Parasite's attach-on-touch / attach-on-hit - so gating it here covers all of them at once.
            && !HuggerImmunity.isImmune(hostTarget)
            // ⚠ Oct 2 - AND NEVER A CREATIVE OR SPECTATOR PLAYER. [stated] "in all modes creative and spectator players
            // are never seen as an intruder or anything like that." Nothing here checked game mode, so a hugger could
            // latch onto a creative player by touch, and an egg would open for one standing next to it. This is the
            // single choke point for every route onto a face, so one line covers them all.
            && !isIgnoredByHive(hostTarget);
    }

    /**
     * Nov 9 - a victim bound to a sarcophagus by avp_predator (its sacrificial altar) carries this entity tag. While
     * bound it is a host whatever its type ([stated] "Also draws facehuggers to the bound victim") - a bound worshipper
     * included - and facehuggers smell it from further and go for it first (FacehuggerGOAP). Plain string: avp_alien
     * does not depend on avp_predator. Keep it equal to SacrificeBinding.BOUND_TAG.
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
