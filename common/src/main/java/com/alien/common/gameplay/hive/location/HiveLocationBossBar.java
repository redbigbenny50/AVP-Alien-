package com.alien.common.gameplay.hive.location;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.hive.config.HiveConfig;
import com.alien.common.gameplay.hive.economy.CastePopulation;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.property.AlienProperties;
import com.alien.common.property.AlienPropertyAccess;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.BossEvent;

import java.util.function.Supplier;

/**
 * Per-location boss bar, shown to players within {@link HiveConfig#bossBarDisplayRadiusBlocks()} of the center. The
 * title shows lineage and location numbers and the owned adult count (against the engagement baseline once someone
 * attacks); colour follows the lineage variant, or yellow while evacuating (held for
 * {@link HiveConfig#migrationRallyTicks()}).
 */
public final class HiveLocationBossBar {

    private static final long PEAK_DECAY_INTERVAL_TICKS = 20L * 60L; // 1 per minute

    private static final long VISIBILITY_REEVAL_INTERVAL_TICKS = 20L;

    /**
     * How long the bar keeps the current engagement's baseline after the last player stops watching, so stepping out of
     * range briefly doesn't re-snapshot at whatever is left.
     */
    private static final long ENGAGEMENT_RESET_TICKS = 20L * 60L;

    private final HiveLocation location;

    private final Supplier<HiveConfig> configSupplier;

    private final ServerBossEvent bossEvent;

    /**
     * The hive's population when this engagement began: the bar's denominator. A real headcount, not a cap, so the bar
     * shows how much is left. Memory only; a restart mid-siege re-baselines at whatever is standing.
     */
    private int engagementBaseline;

    /** Ticks since the last player was watching. Drives {@link #ENGAGEMENT_RESET_TICKS}. */
    private long ticksSinceWatched;

    /** How often the territory is searched for intruders. The search covers the whole claim, so not every tick. */
    private static final int INTRUDER_CHECK_INTERVAL_TICKS = 20;

    private int ticksUntilIntruderCheck;

    private boolean intrudersPresent;

    public HiveLocationBossBar(HiveLocation location, AlienVariant variant, Supplier<HiveConfig> configSupplier) {
        this.location = location;
        this.configSupplier = configSupplier;
        this.bossEvent = (ServerBossEvent) new ServerBossEvent(
            titleComponent(ownedXenomorphCount()),
            AlienVariantTypes.getFor(variant).bossBarColor(),
            BossEvent.BossBarOverlay.PROGRESS
        ).setDarkenScreen(AlienPropertyAccess.INSTANCE.getOrThrow(AlienProperties.Hive.DARKEN_SCREEN));
    }

    public void tick(MinecraftServer server, AlienVariant variant, LineageFactionData lineage) {
        decayPeak();
        decayEvacuating();
        // The count walks every identity entry with a faction lookup each, and it ran up to three times a tick for
        // every hive, watched or not. Now once a tick while someone sees the bar, and once a second while nobody does.
        if (!bossEvent.getPlayers().isEmpty() || --ticksUntilUnwatchedCount <= 0 || cachedCount < 0) {
            cachedCount = ownedXenomorphCount();
            ticksUntilUnwatchedCount = UNWATCHED_COUNT_INTERVAL_TICKS;
        }
        updateEngagement(server);
        var xenomorphCount = updateProgress(lineage);
        lastXenomorphCount = xenomorphCount;

        // The title is only built while someone sees the bar: every live hive ticks this, loaded or not, and a new
        // Component per hive per tick with no viewer was pure waste. A player joining gets a fresh one first.
        if (bossEvent.getPlayers().isEmpty()) {
            titleStale = true;
        } else {
            updateColorAndTitle(variant, xenomorphCount);
            titleStale = false;
        }

        updateTrackingPlayers(server, variant);
    }

    private int lastXenomorphCount;

    /** This tick's count (see tick); -1 until the first. */
    private int cachedCount = -1;

    private int ticksUntilUnwatchedCount;

    private static final int UNWATCHED_COUNT_INTERVAL_TICKS = 20;

    private boolean titleStale = true;

    private void decayPeak() {
        var elapsed = location.peakDecayElapsedTicks() + 1L;
        var peak = location.peakXenomorphCount();

        while (elapsed >= PEAK_DECAY_INTERVAL_TICKS) {
            elapsed -= PEAK_DECAY_INTERVAL_TICKS;
            peak = Math.max(1, peak - 1);
        }

        location.setPeakDecayElapsedTicks(elapsed);
        location.setPeakXenomorphCount(peak);
    }

    private void decayEvacuating() {
        var remaining = location.evacuatingRemainingTicks();
        if (remaining > 0) {
            location.setEvacuatingRemainingTicks(remaining - 1);
        }
    }

    /**
     * Opens, holds or closes the current engagement. Triggered by intruders in the territory (the same set the vent
     * response and harbinger reveal use, excluding creative and spectator), not by viewers. With no intruder the
     * baseline tracks the live count (N/N); once attacked it freezes and only the first number moves, so births can
     * show as 68/65 while the fill clamps at full.
     */
    private void updateEngagement(MinecraftServer server) {
        if (--ticksUntilIntruderCheck <= 0) {
            ticksUntilIntruderCheck = INTRUDER_CHECK_INTERVAL_TICKS;
            var level = server.getLevel(location.dimension());
            intrudersPresent = level != null
                && !com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask
                    .intrudersInTerritory(level, location)
                    .isEmpty();
        }

        var underAttack = intrudersPresent;

        if (underAttack) {
            ticksSinceWatched = 0;

            // The fight has started: take the snapshot once, then hold it.
            if (engagementBaseline <= 0) {
                engagementBaseline = Math.max(1, cachedCount);
            }
            return;
        }

        ticksSinceWatched++;
        if (ticksSinceWatched >= ENGAGEMENT_RESET_TICKS) {
            // Nothing is fighting this hive: track live, reading N/N until someone attacks.
            engagementBaseline = 0;
        }

        if (engagementBaseline <= 0) {
            engagementBaseline = Math.max(1, cachedCount);
        }
    }

    private int updateProgress(LineageFactionData lineage) {
        var total = cachedCount;

        // Unused for now; future lineage-level display rules may use it.
        if (lineage == null) {
            return total;
        }

        // The peak is still tracked and persisted; it is the fill's denominator only when there is no engagement.
        var peak = Math.max(location.peakXenomorphCount(), Math.max(1, total));
        location.setPeakXenomorphCount(peak);

        // Fill against the engagement baseline while one is open, otherwise against the peak.
        var baseline = engagementBaseline;
        bossEvent.setProgress(baseline > 0 ? Math.min(1.0F, total / (float) baseline) : total / (float) peak);
        return total;
    }

    /**
     * What this hive owns right now: loaded adults plus all three reserve banks. Inbound convoys are not included, so
     * the bar matches what the death handler tests; they are shown alongside instead.
     */
    private int ownedXenomorphCount() {
        return CastePopulation.totalReliableXenomorphPopulation(location);
    }

    /**
     * Adults on a reinforcement or migration convoy coming here to stay (raids are passing through). Display only:
     * never fold this into CastePopulation.totalReliableXenomorphPopulation, which LineageDeathHandler and
     * LocationDormancyTask use to kill a location at 0; counting inbound members there would keep a wiped hive alive.
     */
    private int inboundConvoyCount() {
        var faction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            return 0;
        }

        var inbound = 0;
        for (var convoy : lineage.convoys()) {
            com.alien.common.gameplay.hive.id.HiveLocationId destination = null;

            if (convoy instanceof com.alien.common.gameplay.hive.convoy.Convoy.Reinforcement reinforcement) {
                destination = reinforcement.destinationLocationId();
            } else if (convoy instanceof com.alien.common.gameplay.hive.convoy.Convoy.Migration migration) {
                destination = migration.destinationLocationId();
            }

            if (destination == null || !destination.equals(location.id())) {
                continue;
            }

            // Same tag test as the owned count, so juveniles are excluded here too.
            inbound += convoy.composition().getCountMatching(type -> type.is(AlienEntityTypeTags.XENOMORPHS));
        }

        return inbound;
    }

    private void updateColorAndTitle(AlienVariant variant, int xenomorphCount) {
        var evacuating = location.evacuatingRemainingTicks() > 0;
        if (evacuating) {
            bossEvent.setColor(BossEvent.BossBarColor.YELLOW);
        } else {
            bossEvent.setColor(AlienVariantTypes.getFor(variant).bossBarColor());
        }
        bossEvent.setName(titleComponent(xenomorphCount));
    }

    /**
     * {@code Hive (lineage, location) - LEFT/AT-ARRIVAL (+N arriving)}, or just the count with no engagement open. Both
     * numbers are adults owned, standing and banked, so killing the first down to zero ends the hive.
     */
    private Component titleComponent(int xenomorphCount) {
        var baseline = engagementBaseline;
        var population = baseline > 0 ? xenomorphCount + "/" + baseline : String.valueOf(xenomorphCount);

        // Outside the fraction: inbound members don't count until they land.
        var inbound = inboundConvoyCount();
        var arriving = inbound > 0 ? " (+" + inbound + " arriving)" : "";

        return Component.literal(
            "Hive (" + locationLineageNumber() + ", " + location.locationNumber() + ") - " + population + arriving
        );
    }

    private long locationLineageNumber() {
        var faction = com.alien.Alien.MOD.factions().get(location.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            return lineage.lineageNumber();
        }
        return -1L;
    }

    private void updateTrackingPlayers(MinecraftServer server, AlienVariant variant) {
        if (location.ageInTicks() % VISIBILITY_REEVAL_INTERVAL_TICKS != 0) {
            return;
        }

        var level = server.getLevel(location.dimension());
        if (level == null) {
            bossEvent.removeAllPlayers();
            return;
        }

        // A recovered legacy hive waiting for its queen to wake shows no bar until she is woken (command or a hit).
        if (com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.isAwaitingLegacyWake(server, location)) {
            bossEvent.removeAllPlayers();
            return;
        }

        var radius = configSupplier.get().bossBarDisplayRadiusBlocks();
        var radiusSqr = (double) radius * radius;

        // Add players newly in range.
        for (var player : level.players()) {
            var inRangeNow = player.blockPosition().distSqr(location.centerPos()) <= radiusSqr
                && AlienPredicates.isValidTarget(variant, player);

            if (inRangeNow && !bossEvent.getPlayers().contains(player)) {
                if (titleStale) {
                    updateColorAndTitle(variant, lastXenomorphCount);
                    titleStale = false;
                }

                bossEvent.addPlayer(player);
            }
        }

        // Remove players who left, changed dimension, or died.
        var toRemove = bossEvent.getPlayers()
            .stream()
            .filter(player -> shouldRemove(player, variant, radiusSqr))
            .toList();

        toRemove.forEach(bossEvent::removePlayer);
    }

    private boolean shouldRemove(ServerPlayer player, AlienVariant variant, double radiusSqr) {
        if (!player.level().dimension().equals(location.dimension())) {
            return true;
        }
        if (!AlienPredicates.isValidTarget(variant, player)) {
            return true;
        }
        return player.blockPosition().distSqr(location.centerPos()) > radiusSqr;
    }

    /** Drops every player from the bar. Called on location removal. */
    public void onRemoved() {
        bossEvent.removeAllPlayers();
    }

    public boolean isAngry() {
        return !bossEvent.getPlayers().isEmpty();
    }

    public boolean isEvacuating() {
        return location.evacuatingRemainingTicks() > 0;
    }

    /** Used by migration dispatch to push the boss bar into the Evacuating window. */
    public void enterEvacuating(long durationTicks) {
        var current = location.evacuatingRemainingTicks();
        location.setEvacuatingRemainingTicks(Math.max(current, durationTicks));
    }
}
