package com.alien.common.gameplay.entity.living.alien;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.VariantFactionRegistry;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.lifecycle.HiveLocationFoundingService;
import com.alien.common.gameplay.hive.lifecycle.QueenSettlementDetector;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneResult;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.faction.v1.FactionMember;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.just.core.functional.option.Option;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.joml.Vector3f;

/**
 * Per-alien hive manager: drives queen settlement ({@link QueenSettlementDetector}, {@link SpreadZoneCheck}, then
 * {@link HiveLocationFoundingService}) and the lineage shed timer, and exposes the variant-faction join entry point.
 * Persists {@code lastInsideLineageChunkTick}; hive membership itself lives entirely in BLib's faction system.
 */
public class HiveManager implements NBTSerializable {

    private static final String LAST_INSIDE_LINEAGE_CHUNK_TICK_KEY = "LastInsideLineageChunkTick";

    /** Sentinel meaning "never set"; initialized lazily to the current game time on first tick. */
    private static final long UNSET_TIMESTAMP = 0L;

    /**
     * Member shedding is switched off for good (owner ruling). Its two settings stay in the config but nothing reads
     * them while this is false, whatever they are set to.
     */
    private static final boolean SHEDDING_ENABLED = false;

    private final com.alien.common.gameplay.entity.living.alien.Alien alien;

    /**
     * Last game tick this alien stood in any of its lineages' claimed chunks, for the shed timer in
     * {@link #tryShedFromLineages(long)}. Persisted.
     */
    private long lastInsideLineageChunkTick;

    public HiveManager(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        this.alien = alien;
        this.lastInsideLineageChunkTick = UNSET_TIMESTAMP;
    }

    public void tick() {
        var level = alien.level();

        if (level.isClientSide) {
            return;
        }

        // An arena mob never settles to found a hive and has no lineage to track (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(alien)) {
            return;
        }

        // Settlement detection runs every tick; it is cheap, and the queen settles exactly SETTLEMENT_TICKS after she
        // stops.
        if (alien instanceof Queen queen) {
            tryQueenSettlement(queen, level.getGameTime());
        }

        // The presence timer only feeds the shed check, so neither runs while shedding is off.
        if (SHEDDING_ENABLED && alien.tickCount % (20 * 10) == 0) {
            refreshLineageChunkPresence(level.getGameTime());
            tryShedFromLineages(level.getGameTime());
        }
    }

    /**
     * Drives the per-tick queen-settlement check. When {@link QueenSettlementDetector} reports the queen has stood
     * still in a chunk long enough, evaluates {@link SpreadZoneCheck} and (if permitted) hands off to
     * {@link HiveLocationFoundingService} to mint a new lineage or location.
     */
    private void tryQueenSettlement(Queen queen, long currentGameTime) {
        // A captive queen (being chained, bound, inhibited or incapacitated), or one in her release grace outside a
        // hive's slab, must not found. The gate lives here because capture applies in any lifecycle phase. forget()
        // also cancels a running settlement timer so she doesn't found the moment she's freed.
        if (!com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.mayFound(queen)) {
            QueenSettlementDetector.forget(queen.getUUID());
            return;
        }

        // She must finish developing, location and hibernation first. Always true when the phase machine is off.
        if (!queen.getLifecyclePhaseManager().isReadyToFound()) {
            return;
        }

        // Already the founder of a registered location: stop settling and drop the founding aura, or she re-fires the
        // ritual forever. Founder, not lineage membership: a hive-born daughter is a lineage member from birth, and
        // founding a new location in that lineage is exactly her job.
        if (hasFoundedLocation(queen)) {
            QueenSettlementDetector.forget(queen.getUUID());
            return;
        }

        // A queen refused in place stands down instead of re-running the ritual every cycle. While she waits, only
        // check whether the hive she stands in has an empty throne she may take (build-free only).
        if (queen.getLifecyclePhaseManager().isHoldingHaltedFounding()) {
            QueenSettlementDetector.forget(queen.getUUID());
            if (queen.tickCount % HALTED_THRONE_CHECK_TICKS == 0) {
                com.alien.common.gameplay.hive.lifecycle.BuildFreeVacantThrone.tryTake(
                    queen,
                    HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), new ChunkPos(queen.blockPosition()))
                );
            }
            return;
        }

        // One queen per location: in a location that already has a different living queen she must not settle. forget()
        // every tick stops her banking a founding there; she wanders off and founds once she reaches free ground.
        if (standingInQueenOccupiedLocation(queen)) {
            QueenSettlementDetector.forget(queen.getUUID());
            return;
        }

        var settlementPos = QueenSettlementDetector.observe(queen, currentGameTime);
        if (settlementPos == null) {
            // Still counting down the settlement timer: trail founding particles so it is visible. Founding itself is
            // instant.
            if (QueenSettlementDetector.isSettling(queen.getUUID())) {
                spawnFoundingParticles(queen);
            }
            return;
        }

        // Check the ground last: she must not found on a water surface. In an ocean she goes down to the seabed if it
        // can be reached.
        var resolvedPos = com.alien.common.gameplay.hive.lifecycle.SettlementSite.resolve(queen, settlementPos);

        if (resolvedPos == null) {
            // Deep water with no reachable seabed. Forget the banked time and let her keep walking.
            QueenSettlementDetector.forget(queen.getUUID());
            queen.getLifecyclePhaseManager().restartLocationPhase();

            return;
        }

        if (!resolvedPos.equals(settlementPos)) {
            // She was on or over water: put her on the seabed she founds on. The pocket carve below dams and drains the
            // rest.
            queen.asMob().teleportTo(resolvedPos.getX() + 0.5, resolvedPos.getY(), resolvedPos.getZ() + 0.5);
        }

        var settlementPosResolved = resolvedPos;
        var result = SpreadZoneCheck.evaluate(queen, settlementPosResolved);
        if (result instanceof SpreadZoneResult.Blocked blocked) {
            // Tell nearby players why she walked off when a sleeping legacy hive blocks her, since they can fix that
            // (kill, wake or inhibit the old queen).
            if (
                // And when the claim is a live hive: players can't see that a burned-out hive still has members in the
                // field.
                (com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.LEGACY_SLEEPER_REASON.equals(blocked.reason())
                    || blocked.reason().contains("already claimed by location"))
                    // Once, not every retry: a halted queen has already told everyone nearby.
                    && !queen.getLifecyclePhaseManager().isFoundingInPlaceHalted()
                    // Not when she is about to take this hive's empty throne instead; see below.
                    && !wouldTakeVacantThrone(queen, settlementPosResolved)
                    && queen.level() instanceof net.minecraft.server.level.ServerLevel announceLevel
            ) {
                for (
                    var nearby : announceLevel.getPlayers(
                        p -> p.distanceToSqr(queen) <= LEGACY_ECHO_ANNOUNCE_RADIUS * LEGACY_ECHO_ANNOUNCE_RADIUS
                    )
                ) {
                    nearby.displayClientMessage(
                        net.minecraft.network.chat.Component
                            .literal(
                                com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.LEGACY_SLEEPER_REASON
                                    .equals(blocked.reason())
                                        ? com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.LEGACY_SLEEPER_REASON
                                        // A different message: this hive is awake and defended, not a sleeping echo.
                                        : "This hive still lives - the brood returns to its search"
                            )
                            .withStyle(net.minecraft.ChatFormatting.DARK_PURPLE),
                        true
                    );
                }
            }

            Alien.LOGGER.info(
                "Queen lifecycle: {} was refused founding at {} - {} - re-picking an anchor",
                queen.getUUID(),
                settlementPosResolved,
                blocked.reason()
            );
            // The anchor is no longer foundable, usually because a neighbour founded during her hibernation. In
            // build-free, first try the empty throne of a same-strain hive she stands in. If she founds where placed,
            // halt instead of re-picking: re-picking returns her to the same spot forever and she never lays. Otherwise
            // re-pick a fresh anchor.
            if (
                com.alien.common.gameplay.hive.lifecycle.BuildFreeVacantThrone.tryTake(
                    queen,
                    HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), new ChunkPos(settlementPosResolved))
                )
            ) {
                return;
            }

            if (com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced()) {
                queen.getLifecyclePhaseManager().haltFoundingInPlace(blocked.reason());
                return;
            }

            queen.getLifecyclePhaseManager().restartLocationPhase();
            return;
        }

        // She got somewhere: reset her surface-refusal count so a later relocation searches properly again.
        queen.clearSurfaceFoundingAttempts();

        // Dig her out before the hive exists, the same carve a dug hive gets at its anchor, so she can't found sealed
        // in terrain. It also seals liquid at the rim so a seabed hive doesn't re-flood.
        com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager
            .clearArrivalPocket(queen, settlementPosResolved);

        var foundedId = HiveLocationFoundingService.foundFromResult(queen, settlementPosResolved, result);

        // A queen fed a jelly block becomes an empress here, once a hive actually exists; crowning her when fed would
        // leave an empress on the surface beside an undug hive.
        if (foundedId != null && queen.level() instanceof ServerLevel foundedLevel) {
            var foundedLocation = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
                .get(foundedId);
            if (foundedLocation != null) {
                com.alien.common.gameplay.hive.empress.ForcedEmpressFounding
                    .onFounded(foundedLevel, queen, foundedLocation);
            }
        }
    }

    /** How close a player must be to be told why she was refused. */
    private static final double LEGACY_ECHO_ANNOUNCE_RADIUS = 48.0;

    /** How often a halted queen glances at whether the hive she waits in has lost its queen. Five seconds. */
    private static final int HALTED_THRONE_CHECK_TICKS = 100;

    /**
     * Loose pre-check for the announcement only: would {@code BuildFreeVacantThrone} plausibly seat her here? A false
     * yes only skips one chat line.
     */
    private static boolean wouldTakeVacantThrone(Queen queen, net.minecraft.core.BlockPos pos) {
        var here = HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), new ChunkPos(pos));
        return here != null && here.founderId() == null && com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(here);
    }

    /**
     * True once she has founded: some registered location's {@code founderId} is her UUID. Not faction membership,
     * since daughter queens are members of their birth hive and must still found their own.
     */
    private static boolean hasFoundedLocation(Queen queen) {
        var uuid = queen.getUUID();
        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(uuid)) {
            if (uuid.equals(location.founderId())) {
                return true;
            }
        }
        return false;
    }

    /**
     * True if the location whose claim she stands in already has a live queen member other than her. Membership-based,
     * so summoned and daughter queens both count.
     */
    private static boolean standingInQueenOccupiedLocation(Queen queen) {
        var here = HiveLocationRegistry.INSTANCE.getByChunk(
            queen.level().dimension(),
            new ChunkPos(queen.blockPosition())
        );
        if (here == null || !here.isAlive()) {
            return false;
        }
        var queens = here.loadedMembersByType();
        for (var entry : queens.entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.QUEENS)) {
                continue;
            }
            for (var memberId : entry.getValue()) {
                if (!memberId.equals(queen.getUUID())) {
                    return true; // another queen already holds this location
                }
            }
        }
        return false;
    }

    /** Near-black founding motes. */
    private static final DustParticleOptions FOUNDING_DUST = new DustParticleOptions(new Vector3f(0.05F, 0.05F, 0.05F), 1.0F);

    /** Black dust aura while she is actively settling, throttled so it reads as a gentle aura rather than a fog. */
    private void spawnFoundingParticles(Queen queen) {
        if (queen.tickCount % 4 != 0 || !(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var width = queen.getBbWidth();
        var height = queen.getBbHeight();
        serverLevel.sendParticles(
            FOUNDING_DUST,
            queen.getX(),
            queen.getY() + height * 0.6,
            queen.getZ(),
            4,
            width * 0.6,
            height * 0.5,
            width * 0.6,
            0.02
        );
    }

    /**
     * Idempotently adds this alien to its variant's BLib faction. Called from
     * {@link com.alien.common.gameplay.entity.living.alien.Alien#finalizeSpawn} and BLib's {@code onEntityLoad}
     * listener; duplicate calls are free. Variant membership is sticky: a mutated alien keeps its original variant
     * faction.
     */
    public void ensureVariantFactionMembership() {
        var variant = alien.getVariant();
        if (variant == null) {
            return;
        }

        var faction = VariantFactionRegistry.getOrCreate(variant);
        if (faction.membership().hasMember(FactionMember.entity(alien))) {
            return;
        }

        faction.membership().addEntity(alien);
    }

    /**
     * Updates {@link #lastInsideLineageChunkTick} from chunk presence. The first call also starts a fresh grace window,
     * so a new lineage member isn't shed at once because the timestamp is still 0.
     */
    private void refreshLineageChunkPresence(long currentTick) {
        if (lastInsideLineageChunkTick == UNSET_TIMESTAMP) {
            lastInsideLineageChunkTick = currentTick;
        }

        if (!alien.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
            return;
        }

        var alienChunk = new ChunkPos(alien.blockPosition());
        var dimension = alien.level().dimension();
        var hit = HiveLocationRegistry.INSTANCE.getByChunk(dimension, alienChunk);
        if (hit == null) {
            return;
        }

        // Only count the chunk as "inside" if the location belongs to a lineage this alien is in.
        for (var lineageId : Alien.MOD.factions().getFactionIds(alien.getUUID())) {
            if (!LineageIds.isLineageId(lineageId)) {
                continue;
            }
            if (lineageId.equals(hit.lineageFactionId())) {
                lastInsideLineageChunkTick = currentTick;
                return;
            }
        }
    }

    /**
     * Per-lineage shed check: an alien that stays outside its lineage territory too long is removed and returned to its
     * hive location's reserves. Empresses, queens and location leaders are exempt.
     * <p>
     * Switched off by {@link #SHEDDING_ENABLED}: this always returns false and nothing is ever shed (the shed_check
     * debug command included), whatever the shedding settings say. Kept off on purpose: switched on, it would bank
     * raiders, party members, captives, named pets and specimens, which it does not exclude.
     */
    public boolean tryShedFromLineages(long currentTick) {
        if (!SHEDDING_ENABLED) {
            return false;
        }

        // Royalty is never shed: a founding queen often stands outside her tiny new claim, and shedding her leaves the
        // lineage queenless.
        if (
            alien.getType().is(AlienEntityTypeTags.EMPRESSES)
                || alien.getType().is(AlienEntityTypeTags.QUEENS)
        ) {
            return false;
        }

        if (!alien.isAlive() || alien.isRemoved()) {
            return false;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        if (currentTick - lastInsideLineageChunkTick < config.shedGraceTicks()) {
            return false;
        }

        var returnLocation = HiveMemberLocationResolver.reserveReturnLocation(alien);
        if (returnLocation == null) {
            return false;
        }

        var faction = Alien.MOD.factions().get(returnLocation.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return false;
        }

        if (!shouldShed(lineage, currentTick, config.minLineageAgeForShedding())) {
            return false;
        }

        // Whole when it carries its own genes (host-born or persistent), as the unload handler banks them.
        var banked = alien.isPersistenceRequired() || alien.isHostBorn()
            ? returnLocation.localReserves().addReturningIdentityMember(alien)
            : returnLocation.localReserves().addReturningMember(alien.getType(), 1);

        if (!banked) {
            return false;
        }

        // Leave every location faction of this lineage first, keeping the location-subset invariant.
        for (var location : lineage.locationsById().values()) {
            var locationFaction = Alien.MOD.factions().get(location.id().value());
            if (locationFaction != null) {
                locationFaction.membership().removeMember(FactionMember.entity(alien));
            }
        }

        // Remove from lineage membership; BLib's onMemberRemoved clears loadedMembersByType.
        faction.membership().removeMember(FactionMember.entity(alien));

        // Despawn the entity entirely; the unit is now stored in the hive location reserves.
        alien.discard();

        return true;
    }

    private boolean shouldShed(LineageFactionData lineage, long currentTick, long minLineageAge) {
        if (lineage.locationsById().isEmpty()) {
            return false;
        }

        if (lineage.ageInTicks() < minLineageAge) {
            return false;
        }

        // Leader of any of this lineage's locations is exempt.
        var alienUuid = alien.getUUID();
        for (var location : lineage.locationsById().values()) {
            if (location.leadership().isLeader(alienUuid)) {
                return false;
            }
        }

        return true;
    }

    /** Test/debug seam: jumps the timestamp into the past so the next periodic shed check fires immediately. */
    public void debugForceShedEligible() {
        this.lastInsideLineageChunkTick = 1L;
    }

    public long lastInsideLineageChunkTick() {
        return lastInsideLineageChunkTick;
    }

    /**
     * This alien's lineage faction id, its hive signature for same-hive checks (e.g. {@code
     * AlienPredicates.areAliensSameHive}). A location membership names one lineage unambiguously, so it wins over a
     * bare lineage membership. Mirrors {@code AlienTerritoryWarSystem.lineageFor}.
     */
    public Option<ResourceLocation> signature() {
        ResourceLocation lineageFallback = null;
        for (var factionId : Alien.MOD.factions().getFactionIds(alien.getUUID())) {
            if (HiveLocationIds.isHiveLocationId(factionId)) {
                var location = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(factionId));
                if (location != null) {
                    return Option.some(location.lineageFactionId());
                }
            } else if (lineageFallback == null && LineageIds.isLineageId(factionId)) {
                lineageFallback = factionId; // remember, but keep looking for a location membership
            }
        }
        return lineageFallback == null ? Option.none() : Option.some(lineageFallback);
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(LAST_INSIDE_LINEAGE_CHUNK_TICK_KEY)) {
            this.lastInsideLineageChunkTick = compoundTag.getLong(LAST_INSIDE_LINEAGE_CHUNK_TICK_KEY);
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putLong(LAST_INSIDE_LINEAGE_CHUNK_TICK_KEY, lastInsideLineageChunkTick);
    }
}
