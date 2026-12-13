package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.util.RandomSource;

import java.util.UUID;

/**
 * When two empires meet, the aggressor tries to absorb the defender's lineage. If the defender wins the roll, the
 * caller's ordinary war follows. Without this, same-strain empires with free seats never fight or merge. The roll
 * weighs relative network size and banked biomass, so a big empire rarely swallows a healthy rival but mops up dying
 * ones.
 */
public final class EmpressAbsorption {

    /** Floor and ceiling on the defender's odds, so neither outcome is ever certain. */
    private static final double MIN_DEFEND_CHANCE = 0.10;

    private static final double MAX_DEFEND_CHANCE = 0.90;

    private EmpressAbsorption() {}

    /**
     * One roll for two empires meeting. The larger empire is the aggressor (a coin toss on a tie), so the odds don't
     * depend on which hive the caller names first, and a refused absorption is never retried the other way round.
     *
     * @return true if one empire absorbed the other; false means the caller's ordinary war follows
     */
    public static boolean resolveMeeting(long gameTime, HiveLocation firstSeat, HiveLocation secondSeat) {
        var firstLineage = lineageOf(firstSeat);
        var secondLineage = lineageOf(secondSeat);
        if (firstLineage == null || secondLineage == null) {
            return false;
        }

        var firstEmpress = firstLineage.empressId();
        var secondEmpress = secondLineage.empressId();
        if (firstEmpress == null || secondEmpress == null || firstEmpress.equals(secondEmpress)) {
            return false; // one crown or none: not a meeting of empires
        }

        var firstScore = empireScore(firstEmpress);
        var secondScore = empireScore(secondEmpress);
        var secondIsAggressor = secondScore > firstScore
            || (secondScore == firstScore && RandomSource.create().nextBoolean());

        return secondIsAggressor
            ? tryResolveMeeting(gameTime, secondSeat, firstSeat)
            : tryResolveMeeting(gameTime, firstSeat, secondSeat);
    }

    /**
     * Attempts an absorption between two empire hives that have just met.
     *
     * @return true if the defender was absorbed; false if this isn't a meeting of two empires, the defender is in
     *         schism grace, or she held (the caller then declares the ordinary war)
     */
    public static boolean tryResolveMeeting(long gameTime, HiveLocation aggressorSeat, HiveLocation defenderSeat) {
        var aggressorLineage = lineageOf(aggressorSeat);
        var defenderLineage = lineageOf(defenderSeat);
        if (aggressorLineage == null || defenderLineage == null) {
            return false;
        }

        var aggressorEmpress = aggressorLineage.empressId();
        var defenderEmpress = defenderLineage.empressId();
        if (aggressorEmpress == null || defenderEmpress == null || aggressorEmpress.equals(defenderEmpress)) {
            return false; // one crown or none: not a meeting of empires
        }

        // A breakaway empress is safe during her schism grace; otherwise a new one-hive empire is swallowed at once.
        if (defenderLineage.isInSchismGrace(gameTime)) {
            return false;
        }

        // A fresh roll each meeting. Seeded by the seat alone it was the same number every time, so one seat always
        // absorbed (or always failed) and the clamp that keeps both outcomes possible did nothing.
        var random = RandomSource.create();

        if (random.nextDouble() < defendChance(aggressorEmpress, defenderEmpress)) {
            // She held: no merge, and the caller's ordinary war follows.
            Alien.LOGGER.info(
                "Empress absorption REFUSED - {} held against {}; proxy war opens at {} / {}",
                defenderEmpress,
                aggressorEmpress,
                defenderSeat.id(),
                aggressorSeat.id()
            );
            return false; // the caller declares the ordinary war
        }

        absorb(aggressorEmpress, defenderLineage);
        Alien.LOGGER.info(
            "Empress absorption SUCCEEDED - {} swallowed the empire of {}",
            aggressorEmpress,
            defenderEmpress
        );
        return true;
    }

    /**
     * The defender's chance to refuse: her share of the two empires' combined score, clamped. Relative, so the same
     * empire is strong against one neighbour and prey to another.
     */
    private static double defendChance(UUID aggressor, UUID defender) {
        var aggressorScore = empireScore(aggressor);
        var defenderScore = empireScore(defender);
        var total = aggressorScore + defenderScore;
        if (total <= 0.0) {
            return 0.5; // two empty empires: a coin toss
        }
        return Math.clamp(defenderScore / total, MIN_DEFEND_CHANCE, MAX_DEFEND_CHANCE);
    }

    /**
     * Score of everything answering to one empress: 1 per living hive plus biomass / 500, so territory dominates and
     * biomass mostly breaks ties.
     */
    private static double empireScore(UUID empressId) {
        var score = 0.0;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.isAlive()) {
                continue;
            }
            var lineage = lineageOf(location);
            if (lineage == null || !empressId.equals(lineage.empressId())) {
                continue;
            }
            score += 1.0;
            score += location.biomass() / 500.0;
        }
        return score;
    }

    /**
     * Hands the defender's lineage to the aggressor's crown by changing only its {@code empressId}, the same mechanism
     * {@code EmpressNetworkSync} uses to adopt empressless lineages. No member changes faction and no location moves. A
     * pending seat is cleared so a queued crowning can't complete under the new crown.
     */
    private static void absorb(UUID aggressorEmpress, LineageFactionData defenderLineage) {
        defenderLineage.setEmpressId(aggressorEmpress);
        defenderLineage.setPendingEmpressSeatId(null);
        defenderLineage.markDirty();
    }

    private static @org.jetbrains.annotations.Nullable LineageFactionData lineageOf(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        return faction != null && faction.data() instanceof LineageFactionData lineage ? lineage : null;
    }
}
