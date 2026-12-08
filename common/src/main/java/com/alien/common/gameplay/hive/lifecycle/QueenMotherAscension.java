package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.VariantFactionData;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.model.alien.variant.AlienVariant;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;

import java.util.UUID;

/**
 * A queen mother taking the species tier. A hive may seed only {@code maxDaughterHivesPerLocation} daughters in its
 * lifetime, which with the lineage cap converges 1 -&gt; 3 -&gt; 7 -&gt; 8. A queen mother (one per
 * {@link AlienVariant} per dimension) gives every hive of her strain that allowance back, so the empire expands again.
 * Nothing calls this yet; record her through here so the reset can't be forgotten.
 */
public final class QueenMotherAscension {

    private QueenMotherAscension() {}

    /**
     * Record {@code queenMotherId} as the queen mother for this variant in {@code dimension}, and hand every hive of
     * that strain its daughter allowance back.
     *
     * @return how many locations had their allowance restored, for logging by the caller.
     */
    public static int ascend(
        VariantFactionData variantData,
        ResourceKey<Level> dimension,
        UUID queenMotherId
    ) {
        variantData.setQueenMother(dimension, queenMotherId);

        var restored = 0;

        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            // Her strain and her dimension only.
            if (lineage.variant() != variantData.variant() || !dimension.equals(lineage.dimension())) {
                continue;
            }

            for (var location : lineage.locationsById().values()) {
                // Exiled remnants are excluded; they are barred from spreading anyway.
                if (!location.isAlive() || location.isExiled() || location.daughterHivesFounded() == 0) {
                    continue;
                }
                location.setDaughterHivesFounded(0);
                restored++;
            }

            lineage.markDirty();
        }

        Alien.LOGGER.info(
            "Hive: QUEEN MOTHER ascended for {} in {} - daughter allowance restored at {} hives",
            variantData.variant(),
            dimension.location(),
            restored
        );

        return restored;
    }
}
