package com.alien.common.gameplay.hive.faction;

import com.alien.Alien;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.faction.v1.Faction;
import com.blib.api.common.faction.v1.FactionMember;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Carries hive faction membership (lineage + location) across an
 * {@link com.blib.api.common.entity.v1.EntityTransitionUtil#transitionInto entity transition}, which mints a new UUID.
 * Snapshot before {@code transitionInto} (it discards the old entity, which removes it from its factions), then
 * {@link #apply} to the new entity on {@code Success}.
 */
public final class FactionMembershipTransfer {

    private FactionMembershipTransfer() {}

    /**
     * Returns the set of lineage + location faction ids the entity is currently a member of. Order is insertion-stable.
     */
    public static Set<ResourceLocation> snapshot(Entity entity) {
        var snapshot = new LinkedHashSet<ResourceLocation>();
        for (var factionId : Alien.MOD.factions().getFactionIds(entity.getUUID())) {
            if (LineageIds.isLineageId(factionId) || HiveLocationIds.isHiveLocationId(factionId)) {
                snapshot.add(factionId);
            }
        }
        return snapshot;
    }

    /**
     * Adds {@code newEntity} to every snapshot faction it isn't already in, skipping those whose variant doesn't match
     * (expected on the {@code transitionIntoVariant} path, e.g. drone to irradiated drone).
     */
    public static void apply(Set<ResourceLocation> snapshot, Entity newEntity) {
        var factions = Alien.MOD.factions();
        var member = FactionMember.entity(newEntity);

        // Lineage first, location second. LocationFactionData.onMemberAdded evicts anyone not already in the parent
        // lineage,
        // so a location-first add is thrown straight back out. The snapshot is a Set, so order must be forced here.
        addAll(snapshot, newEntity, factions, member, true);
        addAll(snapshot, newEntity, factions, member, false);
    }

    private static void addAll(
        Set<ResourceLocation> snapshot,
        Entity newEntity,
        com.blib.api.common.faction.v1.FactionManager factions,
        FactionMember member,
        boolean lineagePass
    ) {
        for (var factionId : snapshot) {
            if (LineageIds.isLineageId(factionId) != lineagePass) {
                continue;
            }

            var faction = factions.get(factionId);
            if (faction == null || faction.membership().hasMember(member)) {
                continue;
            }

            var factionVariant = variantOfFaction(faction);
            if (factionVariant != null && !FactionVariantPolicy.variantMatches(newEntity, factionVariant)) {
                continue;
            }

            faction.membership().addEntity(newEntity);
        }
    }

    private static @Nullable AlienVariant variantOfFaction(Faction<?> faction) {
        if (faction.data() instanceof LineageFactionData lineage) {
            return lineage.variant();
        }
        if (HiveLocationIds.isHiveLocationId(faction.id())) {
            var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(faction.id()));
            if (location == null) {
                return null;
            }
            var parent = Alien.MOD.factions().get(location.lineageFactionId());
            if (parent != null && parent.data() instanceof LineageFactionData parentLineage) {
                return parentLineage.variant();
            }
        }
        return null;
    }
}
