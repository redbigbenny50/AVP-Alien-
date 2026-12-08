package com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.util.AlienPredicates;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

/**
 * Targeting diagnostic: answers "why is this not fighting, and why is nothing fighting it". Walks the actual predicate
 * chain on a live entity, in both directions per candidate (a mutual ignore is two separate failures), and reports
 * which gate says no. Read-only: it calls the same public predicates target selection uses.
 */
public final class XenomorphTargetingDiagnostics {

    /** Candidate radius, independent of the sense cache, so the report shows what the cache missed. */
    private static final double CANDIDATE_RADIUS = 40.0;

    private XenomorphTargetingDiagnostics() {
        throw new UnsupportedOperationException();
    }

    public static List<String> report(Xenomorph subject) {
        var lines = new ArrayList<String>();

        lines.add("=== TARGETING DIAG: " + subject.getType().getDescriptionId() + " " + subject.getUUID() + " ===");
        lines.add(describeSubject(subject));

        // Target selection iterates the sense cache; if it is empty with candidates clearly nearby, the fault is
        // upstream of
        // every predicate below.
        var sensed = subject.getEntitySenseCache().getByClass(LivingEntity.class);
        lines.add("senseCache: " + sensed.size() + " living entities");

        var candidates = subject.level()
            .getEntitiesOfClass(
                LivingEntity.class,
                subject.getBoundingBox().inflate(CANDIDATE_RADIUS),
                candidate -> candidate != subject && candidate.isAlive()
            );

        lines.add("within " + (int) CANDIDATE_RADIUS + " blocks: " + candidates.size() + " living entities");

        if (candidates.isEmpty()) {
            lines.add("  (nothing to test against)");
            return lines;
        }

        for (var candidate : candidates) {
            lines.add(describeCandidate(subject, candidate, sensed.contains(candidate)));
        }

        return lines;
    }

    private static String describeSubject(Xenomorph subject) {
        var target = subject.getTarget();
        var location = HiveLocationRegistry.INSTANCE.getByChunk(
            subject.level().dimension(),
            new ChunkPos(subject.blockPosition())
        );

        return "  variant=" + subject.getVariant()
            + " scale=" + String.format("%.2f", subject.getScale())
            + " invulnerable=" + subject.isInvulnerable()
            + " noAi=" + subject.isNoAi()
            + " attackable=" + subject.attackable()
            + " canBeSeenAsEnemy=" + subject.canBeSeenAsEnemy()
            + " deadOrDying=" + subject.isDeadOrDying()
            + "\n  target=" + (target == null ? "none" : target.getType().getDescriptionId())
            + " party=" + (subject.partyMembership() == null ? "none" : "yes")
            + " crawling=" + subject.getCrawlingManager().isCrawling()
            + "\n  passengers=" + describePassengers(subject)
            + " (an EMPRESS_OVIPOSITOR passenger swaps her onto the egg-laying-ONLY graph, which has no combat"
            + " package at all - she would walk to resin spots and never fight anything)"
            // What it is actually doing: errands (egg hauling, host stalking) look exactly like charging at nothing.
            // inWater is
            // printed because the swim actions use navigation directly and do not show up in the pathing stats.
            + "\n  inWater=" + subject.isInWater()
            + " navigationDone=" + subject.getNavigation().isDone()
            + "\n  errand: haulingEggAt=" + describeHaulTarget(subject)
            + " carryingHost=" + com.alien.common.gameplay.hive.party.HostCaptureTask.isCarryingHost(subject)
            + " onHostHunt=" + com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostHuntDuty
                .isOnHostHunt(subject)
            + " quarry=" + describeQuarry(subject)
            // A worker marked for reserve return counts as busy to every carve site, so print it: otherwise a hive
            // reports
            // "unstaffed" while its drones stand idle.
            + " leaving=" + describeReserveReturn(subject)
            + "\n  standingInLocation=" + (location == null ? "none" : location.id() + " alive=" + location.isAlive())
            + " (a LIVE location here arms the hive-worker leash, which strips every target outside its structure chunks)";
    }

    /**
     * Whether this worker is marked to fold back into the reserve, and how long ago. An old mark means the walk to a
     * vent failed and it is stuck neither working nor banked.
     */
    private static String describeReserveReturn(Xenomorph subject) {
        if (!subject.isMarkedForReserveReturn()) {
            return "false";
        }

        return "true (marked " + (subject.level().getGameTime() - subject.reserveReturnMarkedAtTick()) + "t ago)";
    }

    /**
     * The egg this xenomorph has been sent to fetch, if any, as a position, so you can tell whether what it is charging
     * at is off screen.
     */
    private static String describeHaulTarget(Xenomorph subject) {
        if (
            !(subject instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg_laying.EggLayer)
                && !(subject instanceof com.alien.common.gameplay.entity.living.alien.EggCarrier)
        ) {
            return "n/a";
        }
        if (subject instanceof com.alien.common.gameplay.entity.living.alien.EggCarrier carrier) {
            var egg = carrier.getEggPickupManager().getTargetOvomorphOrNull();
            return egg == null ? "none" : egg.blockPosition().toShortString();
        }
        return "none";
    }

    /** The host it is stalking, if any: the other errand that looks like unprovoked charging. */
    private static String describeQuarry(Xenomorph subject) {
        var quarry = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostSensors
            .findCaptureTarget(subject);
        return quarry == null
            ? "none"
            : quarry.getType().getDescription().getString()
                + " @" + quarry.blockPosition().toShortString();
    }

    private static String describePassengers(Xenomorph subject) {
        if (subject.getPassengers().isEmpty()) {
            return "none";
        }

        var names = new ArrayList<String>();

        for (var passenger : subject.getPassengers()) {
            names.add(passenger.getType().getDescriptionId());
        }

        return String.join(",", names);
    }

    /**
     * One candidate, both directions. The outbound chain is reported gate by gate in evaluation order, so the first
     * false is the answer.
     */
    private static String describeCandidate(Xenomorph subject, LivingEntity candidate, boolean sensed) {
        var line = new StringBuilder();

        line.append("  - ")
            .append(candidate.getType().getDescriptionId())
            .append(" @ ")
            .append(String.format("%.1f", subject.distanceTo(candidate)))
            .append("m")
            .append(" sensed=")
            .append(sensed);

        // OUTBOUND: can the subject target this?
        var valid = AlienPredicates.isValidTarget(subject.getVariant(), candidate);
        var canContinue = AlienPredicates.canContinueTargeting(subject, candidate);
        var canTarget = AlienPredicates.canTarget(subject, candidate);
        var canAcquire = AlienPredicates.canAcquireTarget(subject, candidate);
        var los = subject.getSensing().hasLineOfSight(candidate);

        line.append("\n      OUT: isValidTarget=")
            .append(valid)
            .append(" canContinueTargeting=")
            .append(canContinue)
            .append(" canTarget=")
            .append(canTarget)
            .append(" canAcquireTarget=")
            .append(canAcquire)
            .append(" lineOfSight=")
            .append(los);

        // canTarget is canContinueTargeting AND the threat-tier gate, so this isolates the tier check without
        // needing to make the private predicate public.
        if (canContinue && !canTarget) {
            line.append("  <-- THREAT-TIER GATE rejected it");
        } else if (!canContinue) {
            line.append("  <-- canContinueTargeting rejected it");
        } else if (canTarget && !canAcquire) {
            line.append("  <-- acquisition rejected it (line of sight)");
        }

        if (candidate instanceof Alien alienCandidate) {
            // Print the lineage ids: same-strain aliens with different lineages are enemies unless united under one
            // empress, so a
            // queen whose lineage differs from her members' is attacked by her own hive and the targeting is behaving
            // correctly.
            var subjectLineage = com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem
                .lineageOf(subject.getUUID());
            var candidateLineage = com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem
                .lineageOf(alienCandidate.getUUID());
            line.append("\n      alien-vs-alien: enemies=")
                .append(AlienPredicates.areAliensEnemies(subject, alienCandidate))
                .append(" theirVariant=")
                .append(alienCandidate.getVariant())
                .append(" (false here means they read as ALLIES and will never fight)")
                .append("\n      lineage: mine=")
                .append(subjectLineage == null ? "NONE" : subjectLineage.getPath())
                .append(" theirs=")
                .append(candidateLineage == null ? "NONE" : candidateLineage.getPath())
                .append(
                    java.util.Objects.equals(subjectLineage, candidateLineage)
                        ? " (SAME)"
                        : "  <-- DIFFERENT LINEAGES: this alone makes them enemies"
                );
        }

        // Inbound: can this target the subject? Only meaningful for our own castes; other mods' mobs run their own
        // selection.
        if (candidate instanceof Xenomorph xenoCandidate) {
            line.append("\n      IN:  theirCanAcquire=")
                .append(AlienPredicates.canAcquireTarget(xenoCandidate, subject))
                .append(" theirCanTarget=")
                .append(AlienPredicates.canTarget(xenoCandidate, subject))
                .append(" theirTarget=")
                .append(xenoCandidate.getTarget() == null ? "none" : xenoCandidate.getTarget().getType().getDescriptionId());
        }

        return line.toString();
    }
}
