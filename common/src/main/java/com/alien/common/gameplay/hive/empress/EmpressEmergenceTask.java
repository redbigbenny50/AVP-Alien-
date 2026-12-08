package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import net.minecraft.server.MinecraftServer;

/**
 * Periodic scan that elects an empress seat ({@link EmpressCandidatePicker#pickSeat}) when a lineage has 4+ locations,
 * no empress, no emergence in flight, and a seated queen somewhere. {@code empressId} is assigned at once, so the
 * lineage gets empress effects before her body exists; {@link EmpressEmergenceRitual#tryMaterialize} runs the molt when
 * the seat loads. A stale election (seat dead or queenless) is released here.
 */
public final class EmpressEmergenceTask {

    private EmpressEmergenceTask() {}

    public static void scanAndStart(MinecraftServer server) {
        var currentTick = server.overworld().getGameTime();

        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getAllIds())) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage) || !lineage.isAlive()) {
                continue;
            }
            // An election already stands: wait for the seat to load, or surrender the crown if the seat died or lost
            // its queen.
            var seatId = lineage.pendingEmpressSeatId();
            if (seatId != null) {
                var seat = lineage.locationsById().get(seatId);
                if (seat != null && seat.isAlive() && seat.founderId() != null) {
                    continue;
                }
                Alien.LOGGER.info(
                    "Hive: empress election released for lineage {} - elected seat {} died or lost its queen before "
                        + "she could molt; re-electing",
                    factionId,
                    seatId
                );
                // If she was mid-molt, give the queen her body back first: the invulnerable/noAi flags persist, the
                // timer doesn't.
                EmpressEmergenceRitual.cancelFor(server, factionId);
                lineage.setPendingEmpressSeatId(null);
                lineage.setEmpressId(null);
                // A successor must not inherit her predecessor's exposure.
                lineage.setEmpressRevealed(false);
            }

            if (currentTick < lineage.empressCooldownUntilTick()) {
                // An empress of this lineage died recently: no new crown until the cooldown ends.
                continue;
            }
            if (lineage.activeLocationCount() < 4) {
                continue;
            }
            if (lineage.empressId() != null) {
                // Already crowned and materialized (a standing election was handled above).
                continue;
            }
            if (EmpressEmergenceRitual.isEmergingFor(factionId)) {
                continue;
            }

            var seat = EmpressCandidatePicker.pickSeat(lineage, server, currentTick);
            if (seat == null) {
                // No hive in the lineage has a seated queen; retry next scan.
                continue;
            }

            // The id is pre-allocated because the crown is real before the body; the molt later forces the spawned
            // empress onto this UUID.
            lineage.setEmpressId(java.util.UUID.randomUUID());
            lineage.setPendingEmpressSeatId(seat.id());
            lineage.setPendingEmpressEmergence(false);

            Alien.LOGGER.info(
                "Hive: empress ELECTED for lineage {} - seat {} ({} claims, {} members); she rules now, the molt "
                    + "happens when that hive next loads",
                factionId,
                seat.id(),
                seat.claimedChunks().size(),
                com.alien.common.gameplay.hive.economy.CastePopulation.totalTrackedPopulation(seat)
            );
        }
    }
}
