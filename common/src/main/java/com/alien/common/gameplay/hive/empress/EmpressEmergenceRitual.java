package com.alien.common.gameplay.hive.empress;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.TrackedQueenRegistry;
import com.alien.common.model.lifecycle.growth.CocooningConfig;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * Supervises a queen's molt into an empress. {@link #start} makes her invulnerable and persistent and starts a royal
 * cocoon toward the matching {@link Empress} with the lineage's agreed empress id; the cocoon owns the timing
 * ({@link com.alien.common.gameplay.hive.config.HiveConfig#empressMoltDurationTicks()} per stage, default 30 s). This
 * class notices when she arrives and points the lineage and seat at her. State is in memory only; the cocoon persists,
 * so {@link #tryMaterialize} adopts an empress that finished unsupervised after a reload.
 */
public final class EmpressEmergenceRitual {

    /** How far around the emerging empress to look for the husk she left behind. */
    private static final double CLUTCH_SWEEP_RADIUS = 8.0D;

    private static final Map<UUID, EmergenceState> states = new HashMap<>();

    /**
     * Loaded ticks an elected seat has waited for its queen to appear, keyed by lineage. Bounded, so a seat whose queen
     * is gone can't hold the crown forever.
     */
    private static final Map<ResourceLocation, Integer> materializeWaits = new HashMap<>();

    private static final int MAX_MATERIALIZE_WAIT_TICKS = 200;

    private EmpressEmergenceRitual() {}

    /**
     * Clears the "my queen is evolving" flag on the hive the royal stands in. Takes an Entity because it runs after the
     * swap, when only the empress is left, in the same chunk.
     */
    private static void clearEvolvingMarker(Entity royal) {
        var location = com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE
            .getByChunk(royal.level().dimension(), royal.chunkPosition());
        if (location != null && location.isQueenEvolving()) {
            location.setQueenEvolving(false);
        }
    }

    public static void clear() {
        states.clear();
        materializeWaits.clear();
    }

    /**
     * Abandons any in-flight molt for {@code lineageFactionId} and gives the queen her body back (invulnerable and
     * no-AI cleared, cocoon cancelled). Restored rather than killed: a half-molted queen is still a working queen.
     */
    public static void cancelFor(MinecraftServer server, ResourceLocation lineageFactionId) {
        materializeWaits.remove(lineageFactionId);
        var iterator = states.entrySet().iterator();
        while (iterator.hasNext()) {
            var state = iterator.next().getValue();
            if (!state.lineageFactionId().equals(lineageFactionId)) {
                continue;
            }
            restoreQueen(server, state);
            iterator.remove();
        }
    }

    /** Undoes the molt flags on the queen named by {@code state}, if she is still around. */
    private static void restoreQueen(MinecraftServer server, EmergenceState state) {
        var serverLevel = server.getLevel(state.dimension());
        if (serverLevel == null) {
            return;
        }
        if (serverLevel.getEntity(state.queenId()) instanceof Queen queen) {
            queen.setInvulnerable(false);
            queen.setNoAi(false);
            // Cancel the cocoon too, or she stays wrapped up with nothing driving it.
            queen.getCocoonManager().cancel();
            Alien.LOGGER.info("Hive: empress molt cancelled - queen {} restored", state.queenId());
        }
    }

    /** Whether some queen of {@code lineageFactionId} is currently in the emergence ritual. */
    public static boolean isEmergingFor(ResourceLocation lineageFactionId) {
        for (var state : states.values()) {
            if (state.lineageFactionId().equals(lineageFactionId)) {
                return true;
            }
        }
        return false;
    }

    /** Read-only snapshot for debug commands. */
    public static Map<UUID, EmergenceState> snapshot() {
        return Collections.unmodifiableMap(new HashMap<>(states));
    }

    /**
     * Gives an already-elected empress her body if her seat is loaded and she is still eligible. Called from the seat's
     * loaded tick; waits for the queen to tick in and re-checks capture. If she is gone or ineligible the seat and
     * {@code empressId} are released, and the next {@link EmpressEmergenceTask} scan elects elsewhere.
     */
    public static void tryMaterialize(
        ServerLevel serverLevel,
        com.alien.common.gameplay.hive.location.HiveLocation location,
        LineageFactionData lineage
    ) {
        var lineageFactionId = lineage.factionId();
        if (lineageFactionId == null || isEmergingFor(lineageFactionId)) {
            return;
        }

        var founderId = location.founderId();
        if (founderId != null && serverLevel.getEntity(founderId) == null) {
            // A loaded claim is not a loaded queen: border chunks hold no entities. Only count the wait while her
            // seat's chunk
            // has entities loaded, or the crown would be released and re-elected forever.
            var seatChunk = net.minecraft.world.level.ChunkPos.asLong(location.centerPos());
            if (!serverLevel.areEntitiesLoaded(seatChunk)) {
                materializeWaits.remove(lineageFactionId);
                return;
            }
            // Chunks loaded but she hasn't ticked in yet: wait, but only for a bounded time.
            var waited = materializeWaits.merge(lineageFactionId, 1, Integer::sum);
            if (waited < MAX_MATERIALIZE_WAIT_TICKS) {
                return;
            }
        }

        // She may already be an empress: a world reloaded mid-molt finishes the persisted cocoon unsupervised.
        var alreadyCrowned = lineage.empressId() == null ? null : serverLevel.getEntity(lineage.empressId());
        if (alreadyCrowned instanceof Empress standing && standing.isAlive()) {
            materializeWaits.remove(lineageFactionId);
            EmpressCandidatePicker.clearBench(location.id());
            adopt(lineage, standing, location.founderId());
            Alien.LOGGER.info(
                "Hive: adopted an already-emerged empress {} at seat {} - her molt completed across a reload",
                standing.getUUID(),
                location.id()
            );
            return;
        }

        // She may still be inside the cocoon after a reload (the cocoon persists, the states map doesn't). Re-register
        // the
        // supervision from the cocoon, which carries the agreed id, instead of releasing the crown.
        var seatFounderId = location.founderId();
        var seated = seatFounderId == null ? null : serverLevel.getEntity(seatFounderId);
        if (seated instanceof Queen molting && molting.isAlive() && !molting.isRemoved()) {
            var cocoon = molting.getCocoonManager();
            var forcedId = cocoon.getForcedNewEntityId();
            var target = cocoon.getTargetType();

            if (cocoon.shouldRunCocoonAction() && forcedId != null && target != null && target.is(AlienEntityTypeTags.EMPRESSES)) {
                materializeWaits.remove(lineageFactionId);
                EmpressCandidatePicker.clearBench(location.id());
                // Repair the crown if a previous pass released it; the cocoon knows which id is about to walk out.
                lineage.setEmpressId(forcedId);
                states.put(
                    molting.getUUID(),
                    new EmergenceState(
                        molting.getUUID(),
                        forcedId,
                        lineageFactionId,
                        serverLevel.dimension(),
                        serverLevel.getGameTime()
                    )
                );
                Alien.LOGGER.info(
                    "Hive: resumed supervision of queen {}'s empress molt at seat {} - it was still running across a "
                        + "reload",
                    molting.getUUID(),
                    location.id()
                );
                return;
            }
        }

        var queen = EmpressCandidatePicker.resolveSeatedQueen(serverLevel, location);
        if (queen == null) {
            materializeWaits.remove(lineageFactionId);
            Alien.LOGGER.info(
                "Hive: empress election released - elected seat {} has no eligible queen on load (dead, captured or "
                    + "inhibited); surrendering the crown for re-election",
                location.id()
            );
            lineage.setPendingEmpressSeatId(null);
            lineage.setEmpressId(null);
            // Bench the seat, or the next scan re-elects it at once: pickSeat only sees persisted data.
            EmpressCandidatePicker.benchSeat(location.id(), serverLevel.getGameTime());
            return;
        }

        materializeWaits.remove(lineageFactionId);
        EmpressCandidatePicker.clearBench(location.id());
        start(queen, lineageFactionId, serverLevel.getGameTime());
    }

    /** Begins the molt for {@code queen}. Idempotent: a queen already in the map is left alone. */
    public static void start(Queen queen, ResourceLocation lineageFactionId, long currentTick) {
        var uuid = queen.getUUID();
        if (states.containsKey(uuid)) {
            return;
        }

        // Already in some other metamorphosis; prepare() would silently no-op.
        if (queen.getCocoonManager().shouldRunCocoonAction()) {
            Alien.LOGGER.warn(
                "Hive: empress emergence refused for queen {} - she is already mid-cocoon toward {}",
                uuid,
                queen.getCocoonManager().getTargetType()
            );
            return;
        }

        var faction = Alien.MOD.factions().get(lineageFactionId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            Alien.LOGGER.warn("Hive: empress emergence refused - lineage {} is missing", lineageFactionId);
            return;
        }

        // The id is agreed before the body exists: the lineage published the empress id at election, and the cocoon
        // gives
        // the emerging empress exactly that id. If none is published yet (forced/evolve-in-place routes), mint and
        // publish
        // one now.
        var electedId = lineage.empressId();
        // A pretender (evolving in place while the lineage already has a sovereign) keeps her own id, as her pretender
        // record has it. The lineage's empressId is the sovereign's: given to her, the molt either "finished" on the
        // sitting sovereign at once or made a second entity with the sovereign's UUID.
        if (lineage.pretenders().contains(queen.getUUID())) {
            electedId = queen.getUUID();
        } else if (electedId == null) {
            electedId = UUID.randomUUID();
            lineage.setEmpressId(electedId);
        }

        var empressType = Empress.getType(queen.getVariant());

        // She gets off her eggsack. The husk rots on Ovipositor.ABANDONED_LINGER_TICKS, and finish() clears it anyway.
        queen.getOvipositorManager().abandonOvipositor();

        // Invulnerable and persistent, but not setNoAi(true): performCocoonTick() is a GOAP action and wouldn't run
        // under
        // noAi. The cocoon graph immobilises her itself.
        queen.setInvulnerable(true);
        queen.setPersistenceRequired();

        var moltTicks = (int) Math.max(1L, HiveLocationRegistry.INSTANCE.config().empressMoltDurationTicks());

        // Same shape as the praetorian-to-queen promotion: the window as a queen wrapping up, the same again as an
        // empress
        // in her in-cocoon loop, then the emerge.
        queen.getCocoonManager().prepare(empressType, null, new CocooningConfig(moltTicks, moltTicks), electedId);

        states.put(
            uuid,
            new EmergenceState(uuid, electedId, lineageFactionId, queen.level().dimension(), currentTick)
        );

        Alien.LOGGER.info(
            "Hive: empress emergence started for queen {} (lineage {}) - royal cocoon molt {}t + {}t, emerging as {}",
            uuid,
            lineageFactionId,
            moltTicks,
            moltTicks,
            electedId
        );
    }

    /**
     * Per-server-tick driver. Walks every emerging queen; drops those whose entity is gone and finishes those whose
     * empress has arrived.
     */
    public static void tick(MinecraftServer server) {
        if (states.isEmpty()) {
            return;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        Iterator<Map.Entry<UUID, EmergenceState>> iterator = states.entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var state = entry.getValue();
            var serverLevel = server.getLevel(state.dimension());

            if (serverLevel == null) {
                Alien.LOGGER.info(
                    "Hive: empress emergence aborted for queen {} — dimension {} unloaded",
                    state.queenId(),
                    state.dimension().location()
                );
                iterator.remove();
                continue;
            }

            // The cocoon owns the schedule; this just notices when the empress has arrived. In the evolve-in-place
            // route the
            // agreed id is the queen's own, so instanceof (not the id) tells them apart.
            if (serverLevel.getEntity(state.empressId()) instanceof Empress empress) {
                iterator.remove();
                finish(empress, state);
                continue;
            }

            var entity = serverLevel.getEntity(state.queenId());
            if (!(entity instanceof Queen queen) || !queen.isAlive() || queen.isRemoved()) {
                Alien.LOGGER.info("Hive: empress emergence aborted - queen {} no longer present", state.queenId());
                iterator.remove();
                continue;
            }

            // Her cocoon ended without producing an empress (obstructed, cleared or cancelled): give her back.
            if (!queen.getCocoonManager().shouldRunCocoonAction()) {
                Alien.LOGGER.info(
                    "Hive: empress emergence aborted - queen {} left the cocoon without emerging",
                    state.queenId()
                );
                iterator.remove();
                restoreQueen(server, state);
                releaseCrownAfterAbort(serverLevel, queen, state);
                continue;
            }

            // Bounded supervision: the cocoon retries on obstruction, so a queen that can't fit as an empress would
            // otherwise
            // hold the crown forever.
            var elapsed = serverLevel.getGameTime() - state.startedAtTick();
            if (elapsed > config.empressMoltDurationTicks() * 4L + 600L) {
                Alien.LOGGER.warn(
                    "Hive: empress emergence gave up on queen {} after {}t - the cocoon never completed (most likely "
                        + "she cannot fit as an empress where she is standing)",
                    state.queenId(),
                    elapsed
                );
                iterator.remove();
                restoreQueen(server, state);
                releaseCrownAfterAbort(serverLevel, queen, state);
            }
        }
    }

    /**
     * A molt that ended without an empress must not leave the lineage crowned with the id of an empress who never
     * arrived: no election would run, the queen would get empire caps and annex neighbours as an empress seat, and the
     * crown would outlive her. Releases the crown (and benches the elected seat so the same queen isn't re-elected into
     * the same failed molt at once), drops her pretender record and clears her hive's "evolving" marker.
     */
    private static void releaseCrownAfterAbort(ServerLevel serverLevel, Queen queen, EmergenceState state) {
        clearEvolvingMarker(queen);

        var faction = Alien.MOD.factions().get(state.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return;
        }

        lineage.removePretender(state.queenId());

        var crown = lineage.empressId();
        var crownIsThisMolt = crown != null && (crown.equals(state.empressId()) || crown.equals(state.queenId()));
        if (!crownIsThisMolt || serverLevel.getEntity(crown) instanceof Empress) {
            return;
        }

        var seat = lineage.pendingEmpressSeatId();
        if (seat != null) {
            EmpressCandidatePicker.benchSeat(seat, serverLevel.getGameTime());
        }
        lineage.setPendingEmpressSeatId(null);
        lineage.setEmpressId(null);
        materializeWaits.remove(state.lineageFactionId());
        Alien.LOGGER.info(
            "Hive: released lineage {}'s crown - queen {}'s empress molt ended without an empress",
            state.lineageFactionId(),
            state.queenId()
        );
    }

    /**
     * Removes the queen's abandoned eggsack when the empress steps out, rather than relying on the linger timer to beat
     * the molt. Only abandoned sacks near her; a carried sack belongs to a living royal.
     */
    private static void clearTheOldClutch(Empress empress) {
        if (!(empress.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var area = empress.getBoundingBox().inflate(CLUTCH_SWEEP_RADIUS);

        for (
            var sack : serverLevel.getEntitiesOfClass(
                com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor.class,
                area
            )
        ) {
            if (sack.getVehicle() != null) {
                continue; // a living royal is still on it
            }

            Alien.LOGGER.info(
                "Hive: cleared the queen's abandoned eggsack at {} - the empress has emerged",
                sack.blockPosition()
            );
            sack.discard();
        }

        // And the cage: any royal cocoon still here is the one she came out of. Backs up RoyalCocoon's own orphan
        // check.
        for (
            var cage : serverLevel.getEntitiesOfClass(
                com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon.class,
                area
            )
        ) {
            var occupant = cage.getOccupantId();
            if (occupant != null && !occupant.equals(empress.getUUID())) {
                continue; // somebody else is molting in there
            }

            Alien.LOGGER.info("Hive: consumed the royal cocoon at {} - the empress has emerged", cage.blockPosition());
            cage.setOccupantId(null);
            cage.discard();
        }
    }

    /**
     * Bookkeeping only: the cocoon already built the empress with her agreed id and the queen's NBT. Points the lineage
     * and seat at her.
     */
    private static void finish(Empress empress, EmergenceState state) {
        // She arrives mortal and awake whatever the cocoon carried over (see GrowthManager's blacklist).
        empress.setInvulnerable(false);
        empress.setNoAi(false);

        clearTheOldClutch(empress);

        var faction = Alien.MOD.factions().get(state.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            Alien.LOGGER.warn(
                "Hive: empress {} emerged but lineage {} is missing - she stands, uncrowned",
                empress.getUUID(),
                state.lineageFactionId()
            );
            return;
        }

        // The queen is gone from the world: stop tracking her as a queen and clear the hive's "queen is changing"
        // marker.
        if (empress.level() instanceof ServerLevel serverLevel) {
            TrackedQueenRegistry.markLostAndAnnounce(serverLevel, state.queenId(), TrackedQueenRegistry.REASON_EMPRESS);
        }
        clearEvolvingMarker(empress);

        adopt(lineage, empress, state.queenId());

        Alien.LOGGER.info(
            "Hive: empress emergence completed - queen {} -> empress {} (variant {}, lineage {})",
            state.queenId(),
            empress.getUUID(),
            empress.getVariant(),
            state.lineageFactionId()
        );
    }

    /**
     * Hands the lineage and the vacated seat over to {@code empress}. Separate from {@link #finish} so tryMaterialize
     * can call it for an empress that finished unsupervised after a reload.
     */
    private static void adopt(LineageFactionData lineage, Empress empress, @Nullable UUID formerQueenId) {
        var sovereign = lineage.empressId();
        // A pretender (crowned while a sovereign reigns) takes her own seat only: the lineage's crown and its election
        // flags stay with the sovereign.
        if (sovereign == null || sovereign.equals(empress.getUUID()) || !lineage.pretenders().contains(empress.getUUID())) {
            lineage.setEmpressId(empress.getUUID());
            lineage.setPendingEmpressEmergence(false);
            // The body has caught up with the crown; the seat reservation has done its job.
            lineage.setPendingEmpressSeatId(null);
            materializeWaits.remove(lineage.factionId());
        }

        // Hand the seat's founder pointer to the empress; leaving it on the replaced queen would name an entity that no
        // longer exists, which reads as "has a queen" to growth and economy and as a crownable seat to the next
        // election.
        for (var location : lineage.locationsById().values()) {
            var founder = location.founderId();
            var isFormerSeat = formerQueenId != null && formerQueenId.equals(founder);

            if (isFormerSeat || empress.getUUID().equals(founder)) {
                location.setFounderId(empress.getUUID());
                // Record the seat: succession and schism occupancy checks read this rather than scanning entities.
                location.setSittingEmpressId(empress.getUUID());
            }
        }
    }

    public record EmergenceState(
        UUID queenId,
        UUID empressId,
        ResourceLocation lineageFactionId,
        net.minecraft.resources.ResourceKey<net.minecraft.world.level.Level> dimension,
        long startedAtTick
    ) {}
}
