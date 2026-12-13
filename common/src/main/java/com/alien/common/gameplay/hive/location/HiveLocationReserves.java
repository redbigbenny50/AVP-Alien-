package com.alien.common.gameplay.hive.location;

import com.alien.Alien;
import com.alien.common.gameplay.hive.faction.FactionVariantPolicy;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.codec.v1.BLibCodecs;
import com.blib.api.common.entity.v1.EntityReserves;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Variant-aware wrapper around BLib's {@link EntityReserves}; the authoritative store of a location's abstract members.
 * Population caps gate buying and spawning elsewhere; storage itself is uncapped so owned members are never lost when
 * they unload, travel or return.
 */
public final class HiveLocationReserves {

    private static final String NBT_KEY = "EntityReserves";

    private static final String NBT_IDENTITY_KEY = "IdentityEntityReserves";

    private static final String NBT_BROOD_KEY = "BroodEntityReserves";

    private final EntityReserves underlying;

    /**
     * The brood bank: host-born adults the hive absorbed. Uncapped, outside the member cap, drawn on first by every
     * spawn, and usable as wildcards: a brood member converts 1:1 into any caste neither bank holds.
     */
    private final EntityReserves brood;

    private final HiveIdentityReserves identity;

    private final Supplier<AlienVariant> variantSupplier;

    public HiveLocationReserves(Supplier<AlienVariant> variantSupplier) {
        this.underlying = new EntityReserves();
        this.brood = new EntityReserves();
        this.identity = new HiveIdentityReserves();
        this.variantSupplier = variantSupplier;
    }

    /** Adds all of {@code count} to this location's reserves when the type matches the location's variant. */
    public boolean tryAdd(EntityType<?> type, int count) {
        if (count <= 0) {
            return false;
        }
        if (!accepts(type)) {
            var required = variantSupplier.get();
            Alien.LOGGER.warn(
                "Hive: rejected {} local reserve add of {} because it does not match location variant {}.",
                count,
                BuiltInRegistries.ENTITY_TYPE.getKey(type),
                required
            );
            return false;
        }

        underlying.add(type, count);
        return true;
    }

    /** Returns already-owned live members to this location (named apart from buying for readability). */
    public boolean addReturningMember(EntityType<?> type, int count) {
        return tryAdd(type, count);
    }

    /** Returns a persistent owned member to this location, keeping its entity NBT and UUID. */
    public boolean addReturningIdentityMember(Entity entity) {
        if (!accepts(entity.getType())) {
            var required = variantSupplier.get();
            Alien.LOGGER.warn(
                "Hive: rejected identity reserve add of {} ({}) because it does not match location variant {}.",
                entity.getUUID(),
                BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()),
                required
            );
            return false;
        }

        var entry = HiveIdentityReserveEntry.capture(entity);
        if (entry == null) {
            return false;
        }
        return identity.add(entry);
    }

    /**
     * Banks a live member leaving the world. Host-born and persistent xenos carry their own genes and data, so they go
     * in whole (identity entries); others as a count. Either falls back to the uncapped brood bank when full.
     * {@return false} only when this hive refuses the alien outright (another strain): then it must stay in the world.
     */
    public boolean bankLiveMember(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        var carriesUniqueGenes = alien.isPersistenceRequired() || alien.isHostBorn();
        var returned = carriesUniqueGenes ? addReturningIdentityMember(alien) : addReturningMember(alien.getType(), 1);
        return returned || addBrood(alien.getType(), 1);
    }

    /** Banks a host-born member into the brood bank. Uncapped; still variant-gated. */
    public boolean addBrood(EntityType<?> type, int count) {
        if (count <= 0 || !accepts(type)) {
            return false;
        }
        brood.add(type, count);
        return true;
    }

    /** Everything in the brood bank this hive's strain accepts, for inspection. */
    public int broodCount() {
        return brood.getCountMatching(this::accepts);
    }

    /**
     * Consumes one unit for a spawn; false if none is available. Draws brood (same type) first, then the main bank,
     * then any brood member as a wildcard.
     */
    public boolean trySpawn(EntityType<?> type) {
        if (!accepts(type)) {
            return false;
        }
        if (brood.getCount(type) > 0) {
            brood.add(type, -1);
            return true;
        }
        if (underlying.getCount(type) > 0) {
            underlying.add(type, -1);
            return true;
        }
        // Wildcard: convert any brood member of this hive's strain into the requested caste.
        for (var donorType : brood.getAvailableEntityTypes()) {
            if (accepts(donorType)) {
                brood.add(donorType, -1);
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a unit of this type can be spawned, counting the identity list as {@link #getReliableCount(EntityType)}
     * does (not just the abstract bank), plus brood wildcards. Mirrors getReliableCount so the two can't disagree.
     */
    public boolean canSpawn(EntityType<?> type) {
        return accepts(type) && (getReliableCount(type) > 0 || broodCount() > 0);
    }

    /**
     * Takes up to {@code count} of this caste: same-type brood first, then the main bank, the same two
     * {@link #getCount(EntityType)} adds up. {@return how many were taken} Every site that checks getCount and then
     * spends must spend through here: taking from the main bank alone left brood-backed units unspent (BLib clamps the
     * bank at zero), so purchases and promotions were free and members could exist twice.
     */
    public int consume(EntityType<?> type, int count) {
        if (count <= 0) {
            return 0;
        }

        var fromBrood = Math.min(count, brood.getCount(type));

        if (fromBrood > 0) {
            brood.add(type, -fromBrood);
        }

        var fromBank = Math.min(count - fromBrood, underlying.getCount(type));

        if (fromBank > 0) {
            underlying.add(type, -fromBank);
        }

        return fromBrood + fromBank;
    }

    /** Brood members of this caste only. */
    public int broodCount(EntityType<?> type) {
        return brood.getCount(type);
    }

    /** Moves every identity member (full saved data) to {@code to}. {@return how many moved} */
    public int moveIdentityTo(HiveLocationReserves to, Predicate<EntityType<?>> keep) {
        var moved = 0;

        for (var type : identity.getAvailableEntityTypes()) {
            if (keep.test(type)) {
                continue;
            }

            for (var entry = identity.removeFirst(type); entry != null; entry = identity.removeFirst(type)) {
                to.restoreIdentity(entry);
                moved++;
            }
        }

        return moved;
    }

    /** Type-specific availability: main bank plus same-type brood (wildcards aren't counted per type). */
    public int getCount(EntityType<?> type) {
        return accepts(type) ? underlying.getCount(type) + brood.getCount(type) : 0;
    }

    public int getCountMatching(Predicate<EntityType<?>> predicate) {
        return underlying.getCountMatching(type -> accepts(type) && predicate.test(type))
            + brood.getCountMatching(type -> accepts(type) && predicate.test(type));
    }

    public int getCount() {
        return underlying.getCount() + broodCount();
    }

    public List<EntityType<?>> getAvailableEntityTypes() {
        var types = new LinkedHashSet<EntityType<?>>();
        underlying.getAvailableEntityTypes().stream().filter(this::accepts).forEach(types::add);
        brood.getAvailableEntityTypes().stream().filter(this::accepts).forEach(types::add);
        return List.copyOf(types);
    }

    public int getReliableCount(EntityType<?> type) {
        return getCount(type) + identity.getCount(type);
    }

    public int getReliableCountMatching(Predicate<EntityType<?>> predicate) {
        return getCountMatching(predicate) + identity.getCountMatching(type -> accepts(type) && predicate.test(type));
    }

    public int getReliableCount() {
        return getCount() + identity.getCountMatching(this::accepts);
    }

    public List<EntityType<?>> getReliableAvailableEntityTypes() {
        var types = new LinkedHashSet<EntityType<?>>();
        types.addAll(getAvailableEntityTypes());
        for (var type : identity.getAvailableEntityTypes()) {
            if (accepts(type)) {
                types.add(type);
            }
        }
        return List.copyOf(types);
    }

    public @Nullable HiveIdentityReserveEntry removeIdentity(EntityType<?> type) {
        return identity.removeFirst(type);
    }

    public void restoreIdentity(HiveIdentityReserveEntry entry) {
        identity.add(entry);
    }

    public HiveIdentityReserves identity() {
        return identity;
    }

    /** Direct access for callers that work with raw BLib APIs. */
    public EntityReserves underlying() {
        return underlying;
    }

    public void save(CompoundTag tag) {
        tag.put(NBT_KEY, EntityReserves.CODEC.encode(BLibCodecs.Schema.NBT, underlying));
        tag.put(NBT_IDENTITY_KEY, identity.save());
        tag.put(NBT_BROOD_KEY, EntityReserves.CODEC.encode(BLibCodecs.Schema.NBT, brood));
    }

    public void load(CompoundTag tag) {
        if (tag.contains(NBT_KEY)) {
            EntityReserves.CODEC.decode(BLibCodecs.Schema.NBT, tag.getCompound(NBT_KEY))
                .inspectErr(failure -> Alien.LOGGER.error("Failed to load HiveLocationReserves: {}", failure))
                .ifOk(loaded -> {
                    var rejected = 0;
                    for (var entry : loaded.getBackingMap().entrySet()) {
                        var count = Math.max(0, entry.getValue());
                        if (count <= 0) {
                            continue;
                        }
                        if (accepts(entry.getKey())) {
                            underlying.add(entry.getKey(), count);
                        } else {
                            rejected += count;
                        }
                    }
                    if (rejected > 0) {
                        Alien.LOGGER.warn(
                            "Hive: discarded {} variant-mismatched local reserve entries while loading a hive location.",
                            rejected
                        );
                    }
                });
        }

        if (tag.contains(NBT_BROOD_KEY)) {
            EntityReserves.CODEC.decode(BLibCodecs.Schema.NBT, tag.getCompound(NBT_BROOD_KEY))
                .inspectErr(failure -> Alien.LOGGER.error("Failed to load brood bank: {}", failure))
                .ifOk(loaded -> {
                    for (var entry : loaded.getBackingMap().entrySet()) {
                        var count = Math.max(0, entry.getValue());
                        if (count > 0 && accepts(entry.getKey())) {
                            brood.add(entry.getKey(), count);
                        }
                    }
                });
        }

        if (tag.contains(NBT_IDENTITY_KEY, Tag.TAG_LIST)) {
            var rejectedIdentity = identity.load(HiveIdentityReserves.listTag(tag, NBT_IDENTITY_KEY), this::accepts);
            if (rejectedIdentity > 0) {
                Alien.LOGGER.warn(
                    "Hive: discarded {} invalid or variant-mismatched identity reserve entries while loading a hive location.",
                    rejectedIdentity
                );
            }
        }
    }

    public boolean accepts(EntityType<?> type) {
        var required = variantSupplier.get();
        return required == null || FactionVariantPolicy.variantMatches(type, required);
    }

    public int removeVariantMismatches(AlienVariant required) {
        var removed = 0;
        for (var entry : new ArrayList<>(underlying.getBackingMap().entrySet())) {
            if (FactionVariantPolicy.variantMatches(entry.getKey(), required)) {
                continue;
            }
            var count = Math.max(0, entry.getValue());
            if (count <= 0) {
                continue;
            }
            underlying.add(entry.getKey(), -count);
            removed += count;
        }
        // The brood bank too: after a strain change (a nuke conversion) its old-strain units were already carried over
        // in the snapshot, and left here they would still be spent as wildcards, so each would exist twice.
        for (var entry : new ArrayList<>(brood.getBackingMap().entrySet())) {
            if (FactionVariantPolicy.variantMatches(entry.getKey(), required)) {
                continue;
            }
            var count = Math.max(0, entry.getValue());
            if (count <= 0) {
                continue;
            }
            brood.add(entry.getKey(), -count);
            removed += count;
        }
        removed += identity.removeIf(type -> !FactionVariantPolicy.variantMatches(type, required));
        return removed;
    }
}
