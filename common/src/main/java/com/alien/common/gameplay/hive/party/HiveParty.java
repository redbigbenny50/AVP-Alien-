package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * A group of xenomorphs one hive location sends out for a purpose. Unlike the empress-gated cross-hive {@code Convoy},
 * any hive can raise one from its own reserves. Sealed so codecs can dispatch on subtype: {@link SurfaceSpawn},
 * {@link BiomassHunting}, {@link HostHunt} and {@link AttackParty}. All share {@link #composition} (members still owed
 * to the world), {@link #materializedMembers} (live members by UUID, so resolution needs no entity scan) and
 * {@link #dispatchedTick}.
 */
public sealed interface HiveParty {

    HivePartyId id();

    HiveLocationId sourceLocationId();

    ResourceKey<Level> dimension();

    EntityReserves composition();

    Map<UUID, EntityType<?>> materializedMembers();

    void trackMaterializedMember(UUID memberId, EntityType<?> entityType);

    @Nullable
    EntityType<?> untrackMaterializedMember(UUID memberId);

    int materializedCountMatching(Predicate<EntityType<?>> predicate);

    long dispatchedTick();

    /**
     * The night "general surface spawn" party: all runners, out on the surface at night, back to reserves at dawn. It
     * seeds the surface vents the other three parties need. Combat uses normal targeting (the hive-wide biomass-gated
     * threat tiers already apply). {@link #economyBias} is re-evaluated while active: {@link EconomyBias#EXPAND} may
     * claim the chunk a member stands in. At dawn survivors refund, and a {@code surfacePartyVentDropChance} roll may
     * leave a vent at the last surface position (see {@code SurfacePartyLifecycleTask}).
     */
    final class SurfaceSpawn implements HiveParty {

        private final HivePartyId id;

        private final HiveLocationId sourceLocationId;

        private final ResourceKey<Level> dimension;

        private final EntityReserves composition;

        private final Map<UUID, EntityType<?>> materializedMembers;

        private final long dispatchedTick;

        private EconomyBias economyBias;

        private long lastEconomyCheckTick;

        public SurfaceSpawn(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            long dispatchedTick
        ) {
            this(id, sourceLocationId, dimension, composition, new HashMap<>(), dispatchedTick, EconomyBias.HARVEST, -1L);
        }

        public SurfaceSpawn(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            Map<UUID, EntityType<?>> materializedMembers,
            long dispatchedTick,
            EconomyBias economyBias,
            long lastEconomyCheckTick
        ) {
            this.id = id;
            this.sourceLocationId = sourceLocationId;
            this.dimension = dimension;
            this.composition = composition;
            this.materializedMembers = new HashMap<>(materializedMembers);
            this.dispatchedTick = dispatchedTick;
            this.economyBias = economyBias;
            this.lastEconomyCheckTick = lastEconomyCheckTick;
        }

        @Override
        public HivePartyId id() {
            return id;
        }

        @Override
        public HiveLocationId sourceLocationId() {
            return sourceLocationId;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return dimension;
        }

        @Override
        public EntityReserves composition() {
            return composition;
        }

        @Override
        public Map<UUID, EntityType<?>> materializedMembers() {
            return materializedMembers;
        }

        @Override
        public void trackMaterializedMember(UUID memberId, EntityType<?> entityType) {
            materializedMembers.put(memberId, entityType);
        }

        @Override
        public @Nullable EntityType<?> untrackMaterializedMember(UUID memberId) {
            return materializedMembers.remove(memberId);
        }

        @Override
        public int materializedCountMatching(Predicate<EntityType<?>> predicate) {
            var count = 0;
            for (var type : materializedMembers.values()) {
                if (predicate.test(type)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public long dispatchedTick() {
            return dispatchedTick;
        }

        public EconomyBias economyBias() {
            return economyBias;
        }

        public void setEconomyBias(EconomyBias economyBias) {
            this.economyBias = economyBias;
        }

        public long lastEconomyCheckTick() {
            return lastEconomyCheckTick;
        }

        public void setLastEconomyCheckTick(long lastEconomyCheckTick) {
            this.lastEconomyCheckTick = lastEconomyCheckTick;
        }
    }

    /**
     * Prowlers and warriors (plus bonus spitters if available) hunting biomass. Vent-dependent: spawns at a surface
     * vent and teleports home through it. Kills feed the hive through the normal biomass events. Members carry a
     * {@link PartyMembership} so {@code AlienPredicates#isTargetThreatAllowed} lets them hunt low-danger targets
     * regardless of the biomass gate. Runs for {@code config.biomassHuntingPartyDurationTicks()} from
     * {@link #dispatchedTick()}.
     */
    final class BiomassHunting implements HiveParty {

        private final HivePartyId id;

        private final HiveLocationId sourceLocationId;

        private final ResourceKey<Level> dimension;

        private final EntityReserves composition;

        private final Map<UUID, EntityType<?>> materializedMembers;

        private final long dispatchedTick;

        public BiomassHunting(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            long dispatchedTick
        ) {
            this(id, sourceLocationId, dimension, composition, new HashMap<>(), dispatchedTick);
        }

        public BiomassHunting(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            Map<UUID, EntityType<?>> materializedMembers,
            long dispatchedTick
        ) {
            this.id = id;
            this.sourceLocationId = sourceLocationId;
            this.dimension = dimension;
            this.composition = composition;
            this.materializedMembers = new HashMap<>(materializedMembers);
            this.dispatchedTick = dispatchedTick;
        }

        @Override
        public HivePartyId id() {
            return id;
        }

        @Override
        public HiveLocationId sourceLocationId() {
            return sourceLocationId;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return dimension;
        }

        @Override
        public EntityReserves composition() {
            return composition;
        }

        @Override
        public Map<UUID, EntityType<?>> materializedMembers() {
            return materializedMembers;
        }

        @Override
        public void trackMaterializedMember(UUID memberId, EntityType<?> entityType) {
            materializedMembers.put(memberId, entityType);
        }

        @Override
        public @Nullable EntityType<?> untrackMaterializedMember(UUID memberId) {
            return materializedMembers.remove(memberId);
        }

        @Override
        public int materializedCountMatching(Predicate<EntityType<?>> predicate) {
            var count = 0;
            for (var type : materializedMembers.values()) {
                if (predicate.test(type)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public long dispatchedTick() {
            return dispatchedTick;
        }
    }

    /**
     * Drones sent out to bring back a live host for the egg pipeline. Vent-dependent: spawns at a near-surface vent.
     * They capture rather than kill and only take host-list creatures; a captured host rides its captor to the nearest
     * surface vent, the hand-off into the hive's host chambers. Resolves like {@link BiomassHunting}: fixed duration,
     * then vent-teleport home and refund (see {@code HostHuntPartyLifecycleTask}).
     */
    final class HostHunt implements HiveParty {

        private final HivePartyId id;

        private final HiveLocationId sourceLocationId;

        private final ResourceKey<Level> dimension;

        private final EntityReserves composition;

        private final Map<UUID, EntityType<?>> materializedMembers;

        private final long dispatchedTick;

        public HostHunt(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            long dispatchedTick
        ) {
            this(id, sourceLocationId, dimension, composition, new HashMap<>(), dispatchedTick);
        }

        public HostHunt(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            Map<UUID, EntityType<?>> materializedMembers,
            long dispatchedTick
        ) {
            this.id = id;
            this.sourceLocationId = sourceLocationId;
            this.dimension = dimension;
            this.composition = composition;
            this.materializedMembers = new HashMap<>(materializedMembers);
            this.dispatchedTick = dispatchedTick;
        }

        @Override
        public HivePartyId id() {
            return id;
        }

        @Override
        public HiveLocationId sourceLocationId() {
            return sourceLocationId;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return dimension;
        }

        @Override
        public EntityReserves composition() {
            return composition;
        }

        @Override
        public Map<UUID, EntityType<?>> materializedMembers() {
            return materializedMembers;
        }

        @Override
        public void trackMaterializedMember(UUID memberId, EntityType<?> entityType) {
            materializedMembers.put(memberId, entityType);
        }

        @Override
        public @Nullable EntityType<?> untrackMaterializedMember(UUID memberId) {
            return materializedMembers.remove(memberId);
        }

        @Override
        public int materializedCountMatching(Predicate<EntityType<?>> predicate) {
            var count = 0;
            for (var type : materializedMembers.values()) {
                if (predicate.test(type)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public long dispatchedTick() {
            return dispatchedTick;
        }
    }

    /**
     * Retribution party (mostly warriors and prowlers, also crushers and praetorians) sent against a player who
     * breached this hive's claim and lingered while fighting (see {@code AttackCampaign}). Vent-dependent. Campaign
     * state lives on {@code HiveLocation#attackCampaigns}, since it spans waves. Resolves like {@link HostHunt}, or
     * early once {@link #targetPlayerId} is confirmed dead (see {@code AttackPartyLifecycleTask}).
     */
    final class AttackParty implements HiveParty {

        private final HivePartyId id;

        private final HiveLocationId sourceLocationId;

        private final ResourceKey<Level> dimension;

        private final EntityReserves composition;

        private final Map<UUID, EntityType<?>> materializedMembers;

        private final long dispatchedTick;

        private final UUID targetPlayerId;

        public AttackParty(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            long dispatchedTick,
            UUID targetPlayerId
        ) {
            this(id, sourceLocationId, dimension, composition, new HashMap<>(), dispatchedTick, targetPlayerId);
        }

        public AttackParty(
            HivePartyId id,
            HiveLocationId sourceLocationId,
            ResourceKey<Level> dimension,
            EntityReserves composition,
            Map<UUID, EntityType<?>> materializedMembers,
            long dispatchedTick,
            UUID targetPlayerId
        ) {
            this.id = id;
            this.sourceLocationId = sourceLocationId;
            this.dimension = dimension;
            this.composition = composition;
            this.materializedMembers = new HashMap<>(materializedMembers);
            this.dispatchedTick = dispatchedTick;
            this.targetPlayerId = targetPlayerId;
        }

        @Override
        public HivePartyId id() {
            return id;
        }

        @Override
        public HiveLocationId sourceLocationId() {
            return sourceLocationId;
        }

        @Override
        public ResourceKey<Level> dimension() {
            return dimension;
        }

        @Override
        public EntityReserves composition() {
            return composition;
        }

        @Override
        public Map<UUID, EntityType<?>> materializedMembers() {
            return materializedMembers;
        }

        @Override
        public void trackMaterializedMember(UUID memberId, EntityType<?> entityType) {
            materializedMembers.put(memberId, entityType);
        }

        @Override
        public @Nullable EntityType<?> untrackMaterializedMember(UUID memberId) {
            return materializedMembers.remove(memberId);
        }

        @Override
        public int materializedCountMatching(Predicate<EntityType<?>> predicate) {
            var count = 0;
            for (var type : materializedMembers.values()) {
                if (predicate.test(type)) {
                    count++;
                }
            }
            return count;
        }

        @Override
        public long dispatchedTick() {
            return dispatchedTick;
        }

        public UUID targetPlayerId() {
            return targetPlayerId;
        }
    }

    /**
     * Economic posture for {@link SurfaceSpawn}, re-evaluated while active. {@code HARVEST} when the source hive is at
     * or below 25% of its biomass cap ({@code AlienPredicates.isLocationLowOnBiomass}); currently does nothing extra.
     * {@code EXPAND} otherwise: may opportunistically claim.
     */
    enum EconomyBias {
        HARVEST,
        EXPAND
    }
}
