package com.alien.common.gameplay.hive.empress;

import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.server.level.ServerLevel;
import org.jetbrains.annotations.Nullable;

/**
 * Elects which of a lineage's hives becomes the empress seat, deterministically and without loading anything.
 * <p>
 * Ranks locations on persisted state (unloaded queens are never virtualized, so they can't be ranked) and reconciles
 * the body later, like {@link com.alien.common.gameplay.hive.growth.CatchUpEngine}. Candidates are alive, have a seated
 * queen ({@code founderId != null}) and meet {@code config.empressCandidateMinMembers()}. Ranked by most claims, then
 * {@link CastePopulation#totalTrackedPopulation}, then hive age, then the lineage founder's seat, then location id.
 */
public final class EmpressCandidatePicker {

    private EmpressCandidatePicker() {}

    /** Forgets the seat retry times when the server stops; they are game times from the world that stopped. */
    public static void clearForServerStop() {
        SEAT_RETRY_AT.clear();
    }

    /**
     * Seats that were crowned and then surrendered the crown on load, mapped to the tick they may be tried again.
     * <p>
     * Election sees only persisted data, but {@link #resolveSeatedQueen} also needs her alive, founded and not
     * contained or inhibited, which only the loaded entity knows. A seat failing only that would be re-elected every
     * scan, flipping empress influence on and off. Not saved: a restart is a fine moment to reconsider.
     */
    private static final java.util.Map<com.alien.common.gameplay.hive.id.HiveLocationId, Long> SEAT_RETRY_AT =
        new java.util.HashMap<>();

    /** Long enough that a hopeless seat costs one scan per five minutes instead of one every five seconds. */
    private static final long SEAT_RETRY_COOLDOWN_TICKS = 20L * 60L * 5L;

    /** Bench a seat that surrendered the crown, so the next scan does not immediately re-elect it. */
    public static void benchSeat(com.alien.common.gameplay.hive.id.HiveLocationId seatId, long currentTick) {
        SEAT_RETRY_AT.put(seatId, currentTick + SEAT_RETRY_COOLDOWN_TICKS);
    }

    /** Cleared the moment a seat successfully crowns, so a working seat never carries a stale bench entry. */
    public static void clearBench(com.alien.common.gameplay.hive.id.HiveLocationId seatId) {
        SEAT_RETRY_AT.remove(seatId);
    }

    /**
     * The best seat for an empress, or {@code null} if this lineage has no eligible hive with a seated queen. Reads
     * only persisted location state, plus the queen herself when she happens to be loaded.
     */
    public static @Nullable HiveLocation pickSeat(
        LineageFactionData lineage,
        net.minecraft.server.MinecraftServer server,
        long currentTick
    ) {
        var config = HiveLocationRegistry.INSTANCE.config();
        Candidate best = null;

        for (var location : lineage.locationsById().values()) {
            if (!location.isAlive() || location.isExiled()) {
                // An exiled remnant is alive but written off; it can never seat the next empress.
                continue;
            }
            var retryAt = SEAT_RETRY_AT.get(location.id());
            if (retryAt != null) {
                if (currentTick < retryAt) {
                    continue; // benched after surrendering the crown; see SEAT_RETRY_AT
                }
                SEAT_RETRY_AT.remove(location.id());
            }
            if (location.founderId() == null) {
                // Null founder means queenless (set when a queen is inhibited or dies). No seated queen, nobody to
                // crown.
                continue;
            }

            // Ask her directly when she is loaded: a contained or unfounded queen keeps her founder link and passes
            // every persisted test, then fails resolveSeatedQueen on load. When she isn't loaded, the bench catches
            // that case afterwards.
            var seatLevel = server.getLevel(location.dimension());
            if (
                seatLevel != null
                    && seatLevel.getEntity(location.founderId()) != null
                    && resolveSeatedQueen(seatLevel, location) == null
            ) {
                continue;
            }

            // Computed once: it is both the eligibility floor and the second comparator.
            var members = CastePopulation.totalTrackedPopulation(location);
            if (members < config.empressCandidateMinMembers()) {
                // Eligibility floor; defaults to 0 (off).
                continue;
            }

            var candidate = new Candidate(
                location,
                location.claimedChunks().size(),
                members,
                location.ageInTicks()
            );

            if (best == null || compare(candidate, best, lineage) > 0) {
                best = candidate;
            }
        }

        return best == null ? null : best.location();
    }

    /**
     * The living, eligible queen seated at {@code location}, or {@code null}. Called when an elected seat loads; she
     * may have been captured or inhibited since the election, and null tells the caller to release the seat and
     * re-elect.
     */
    public static @Nullable Queen resolveSeatedQueen(ServerLevel serverLevel, HiveLocation location) {
        var founderId = location.founderId();
        if (founderId == null) {
            return null;
        }

        var entity = serverLevel.getEntity(founderId);
        if (!(entity instanceof Queen queen) || !queen.isAlive() || queen.isRemoved()) {
            return null;
        }
        if (!queen.hasOvipositor()) {
            // Only a founded queen may be crowned: the empress pipeline never founds a hive.
            return null;
        }
        if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)) {
            // Bound or inhibited queens can never become empress.
            return null;
        }

        return queen;
    }

    /** Returns &gt; 0 when {@code a} is the better seat. Walks the chain until one differentiates. */
    private static int compare(Candidate a, Candidate b, LineageFactionData lineage) {
        // 1. Most claims wins.
        var claimCmp = Integer.compare(a.claimCount(), b.claimCount());
        if (claimCmp != 0) {
            return claimCmp;
        }

        // 2. Bigger hive wins (tracked members: loaded + reserves).
        var memberCmp = Integer.compare(a.memberCount(), b.memberCount());
        if (memberCmp != 0) {
            return memberCmp;
        }

        // 3. Older hive wins.
        var seatCmp = Long.compare(a.locationAgeTicks(), b.locationAgeTicks());
        if (seatCmp != 0) {
            return seatCmp;
        }

        // 4. The lineage founder's own seat wins.
        var founderId = lineage.founderId();
        if (founderId != null) {
            var aFounder = founderId.equals(a.location().founderId());
            var bFounder = founderId.equals(b.location().founderId());
            if (aFounder != bFounder) {
                return aFounder ? 1 : -1;
            }
        }

        // 5. Location-id lex: lex-greater wins, so the order is total and stable across restarts.
        return a.location().id().value().toString().compareTo(b.location().id().value().toString());
    }

    private record Candidate(
        HiveLocation location,
        int claimCount,
        int memberCount,
        long locationAgeTicks
    ) {}
}
