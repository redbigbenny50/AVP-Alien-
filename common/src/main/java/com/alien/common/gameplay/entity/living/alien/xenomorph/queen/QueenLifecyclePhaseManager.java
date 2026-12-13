package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.Alien;
import com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.tag.AlienBlockTags;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Per-queen front-end life cycle: developing -> location -> hibernation -> founding handoff. Owned by {@link Queen},
 * ticked server-side and saved with the other queen managers. In LOCATION she commits an anchor (weighted-Y band plus a
 * spaced XZ search) and the {@code location_move} GOAP package digs her there; she then sleeps and hands off to
 * founding. {@link #isEnabled()} reads the {@code queenFrontEndPhasesEnabled} config flag; when off,
 * {@link #isReadyToFound()} is always true. {@code HiveManager#tryQueenSettlement} waits on {@link #isReadyToFound()}.
 */
public class QueenLifecyclePhaseManager implements NBTSerializable {

    /** 5 minutes after becoming adult. */
    public static final int DEVELOPING_DURATION_TICKS = 5 * 60 * 20;

    /** Sleep length before she wakes and founds: 3 Minecraft days. Zeroed via the hibernation_skip debug command. */
    public static final int HIBERNATION_DURATION_TICKS = 3 * 24000;

    /**
     * Sleep length for a hand-placed queen (spawn egg, command, dispenser): 1 Minecraft day. A natural wild queen keeps
     * {@link #HIBERNATION_DURATION_TICKS}; a hive-raised daughter skips the sleep.
     */
    public static final int PLACED_HIBERNATION_DURATION_TICKS = 24000;

    /**
     * Health she must lose (net of regeneration) before she leaves her post - not damage rolled against her, so armour
     * and absorption count. Her regeneration repays it, so it takes sustained damage or one heavy hit.
     */
    public static final float DISTURBANCE_THRESHOLD = 15.0F;

    /** Net health lost since she was last calm. Repaid by her own regeneration. */
    private float disturbanceAccumulator;

    /** Her health as of the last sample, so the bar can follow the health bar in both directions. */
    private float lastKnownHealth = Float.NaN;

    private float lastKnownMaxHealth = Float.NaN;

    /** She must stay clear of threats this long (out of combat, no survival player in her chunk) before resettling. */
    private static final int HIBERNATION_CALM_TICKS = 10 * 20;

    /** How close to the anchor (blocks) counts as home when walking back after a disturbance. */
    private static final double RETURN_ARRIVAL_RADIUS = 2.0;

    /**
     * Hibernation sub-state. ASLEEP: held at the anchor, sleep clock running. DEFENDING: roused by damage, fighting
     * under normal AI, clock paused. RETURNING: walking back to the anchor after the threat clears.
     */
    public enum HibernationActivity {
        ASLEEP,
        DEFENDING,
        RETURNING
    }

    // ---- Weighted target-Y bands for the location phase. ----
    /**
     * How much ground must sit above a committed anchor. Keeps a rolled band from landing in open air on a shallow or
     * superflat world.
     */
    private static final int MIN_TERRAIN_COVER_BLOCKS = 3;

    private static final int COMMON_Y_MIN = -15;

    private static final int COMMON_Y_MAX = 20;

    private static final int RARE_Y_MIN = -50;

    private static final int RARE_Y_MAX = -25;

    private static final int VERY_RARE_Y_MIN = 25;

    private static final int VERY_RARE_Y_MAX = 45;

    private static final int COMMON_WEIGHT = 70;

    private static final int RARE_WEIGHT = 22;

    private static final int VERY_RARE_WEIGHT = 8;

    /** How far out (in chunks) the anchor search looks for a far-enough spot before giving up and settling in place. */
    private static final int MAX_ANCHOR_SEARCH_RADIUS_CHUNKS = 48;

    /** Arrival radius around the anchor. Must match {@code LocationMoveSensors.AT_ANCHOR_RADIUS}. */
    private static final double ARRIVAL_TOLERANCE = 2.0;

    private static final double ARRIVAL_TOLERANCE_SQ = ARRIVAL_TOLERANCE * ARRIVAL_TOLERANCE;

    /** Anti-suffocation pocket carved on arrival (horizontal radius / height up from the anchor floor). */
    private static final int ARRIVAL_POCKET_RADIUS = 2;

    private static final int ARRIVAL_POCKET_HEIGHT = 5;

    private static final String PHASE_TAG = "lifecyclePhase";

    private static final String DEVELOPING_TICKS_REMAINING_TAG = "lifecycleDevelopingTicksRemaining";

    private static final String ANCHOR_TAG = "lifecycleAnchor";

    private static final String BUILD_FREE_SITE_PENDING_TAG = "buildFreeSitePending";

    private static final String HIBERNATION_TICKS_REMAINING_TAG = "lifecycleHibernationTicksRemaining";

    private static final String RAISED_BY_HIVE_TAG = "lifecycleRaisedByHive";

    private static final String FORCED_EMPRESS_TAG = "lifecycleForcedEmpress";

    private static final String WILD_SPAWNED_TAG = "lifecycleWildSpawned";

    /** How often a hibernating WILD queen checks whether a nearby lineage should adopt her. */
    private static final int WILD_ADOPTION_CHECK_INTERVAL_TICKS = 200;

    /** A hive within this many chunks of a sleeping wild queen wakes and adopts her (matches the spawn margin). */
    private static final int WILD_ADOPTION_RANGE_CHUNKS = 32;

    /** Adoption only proceeds while the lineage is under this member-hive cap. */
    private static final int WILD_ADOPTION_LINEAGE_CAP = 8;

    /** Players within this range hear the awakening broadcast when a wild queen's sleep runs out. */
    private static final double WILD_AWAKENING_BROADCAST_RANGE = 256.0;

    /**
     * A sleeping wild queen whose only same-strain neighbours are at their hive cap wakes and moves out of their reach
     * to found her own. She must clear the same range that would have let them adopt her.
     */
    private static final int CAPPED_LINEAGE_FLEE_CLEARANCE_CHUNKS = WILD_ADOPTION_RANGE_CHUNKS;

    /**
     * Any queen arriving near a sleeper (first-queen guarantee, spawn egg, summon, passing by) wakes her and she
     * leaves. The reaction lives on the sleeper so every arrival is covered. Blocks, not chunks - an entity scan wants
     * a box.
     */
    private static final double RIVAL_QUEEN_WAKE_RANGE_BLOCKS = 128.0;

    /** How far she puts between herself and the queen that woke her (chebyshev chunks). */
    private static final int RIVAL_QUEEN_FLEE_CLEARANCE_CHUNKS = 16;

    private final Queen queen;

    private QueenLifecyclePhase phase;

    private int developingTicksRemaining;

    private int hibernationTicksRemaining;

    /** Hibernation sub-state. Transient: a reload restarts her ASLEEP. */
    private HibernationActivity hibernationActivity = HibernationActivity.ASLEEP;

    /** True for naturally spawned (wild) queens: enables the adoption check and the awakening broadcast. */
    private boolean wildSpawned;

    /** Ticks she has been threat-free while DEFENDING; at {@link #HIBERNATION_CALM_TICKS} she heads back. Transient. */
    private int disturbanceCalmTicks;

    /**
     * Set for one anchor pick when something drove her off this spot (a capped lineage, a rival queen): the chunk she
     * is fleeing and how far she must get from it. Consumed by {@link #pickAnchorChunk()}; transient.
     */
    private @Nullable ChunkPos fleeFromChunk;

    private int fleeClearanceChunks;

    /** The committed hive anchor (chunk-center XZ + target Y) chosen in LOCATION. Null until then; never re-chosen. */
    private @Nullable BlockPos anchor;

    /** How many times the dig to the committed anchor has been stopped by an undiggable block. */
    private int blockedDigAttempts;

    /**
     * How many blocked digs before the site is abandoned and a new one chosen. Low on purpose: the usual cause (another
     * hive's resin in the way) won't clear on its own.
     */
    private static final int MAX_BLOCKED_DIG_ATTEMPTS = 3;

    /**
     * Limits for a queen who keeps hitting undiggable blocks, e.g. standing on bedrock. Only one strike counts per
     * {@link #BLOCKED_DIG_STRIKE_INTERVAL_TICKS}, and after {@link #MAX_BLOCKED_SITES} unreachable sites in a row she
     * rests {@link #BOXED_IN_REST_TICKS} before trying again. Not saved; a reload just restarts the count.
     */
    private static final long BLOCKED_DIG_STRIKE_INTERVAL_TICKS = 100L;

    private static final int MAX_BLOCKED_SITES = 3;

    private static final long BOXED_IN_REST_TICKS = 6000L;

    private long lastBlockedDigGameTime = Long.MIN_VALUE;

    private int blockedSitesInARow;

    private long boxedInUntilGameTime = Long.MIN_VALUE;

    /**
     * Whether this queen has already been cut loose from the hive that raised her. Transient by design - a reload
     * simply re-checks, and the check is idempotent.
     */
    private boolean announcedIndependence;

    /**
     * Set when {@link #releaseFromMotherHive()} cuts her loose, so {@link #enterHibernation()} still knows she is a
     * hive-raised daughter (who skips the sleep) after her location membership is gone. Persisted.
     */
    private boolean raisedByHive;

    /**
     * Fed a royal jelly block and still digging to her forced anchor ({@code ForcedEmpressFounding}): she becomes an
     * empress when she founds. Persisted, so a restart or relog mid-dig does not cost the player the jelly block.
     */
    private boolean forcedEmpressPending;

    /** See {@link #forcedEmpressPending}. */
    public boolean isForcedEmpressPending() {
        return forcedEmpressPending;
    }

    /** See {@link #forcedEmpressPending}. */
    public void setForcedEmpressPending(boolean pending) {
        this.forcedEmpressPending = pending;
    }

    public QueenLifecyclePhaseManager(Queen queen) {
        this.queen = queen;
        this.phase = QueenLifecyclePhase.DEVELOPING;
        this.developingTicksRemaining = DEVELOPING_DURATION_TICKS;
    }

    /**
     * Whether the front-end phase machine is active. Backed by the {@code queenFrontEndPhasesEnabled} hive-config flag.
     */
    public static boolean isEnabled() {
        return HiveLocationRegistry.INSTANCE.config().queenFrontEndPhasesEnabled();
    }

    public QueenLifecyclePhase getPhase() {
        return phase;
    }

    /** The committed anchor, or null if she has not reached LOCATION yet. Read by the location_move package. */
    public @Nullable BlockPos getAnchor() {
        return anchor;
    }

    /** Debug read-out: ticks left in the developing window (only meaningful while in DEVELOPING). */
    public int getDevelopingTicksRemaining() {
        return developingTicksRemaining;
    }

    /** Debug read-out: ticks left in the hibernation sleep (only meaningful while in HIBERNATION). */
    public int getHibernationTicksRemaining() {
        return hibernationTicksRemaining;
    }

    /**
     * Debug: zero the sleep timer so a hibernating queen wakes and moves to FOUNDING_HANDOFF: on her next tick if she
     * is asleep, or once she is back asleep if she is defending or returning. She still founds only after the
     * settlement calm ({@code settlementTicks}). No-op otherwise.
     */
    public void skipHibernation() {
        if (phase == QueenLifecyclePhase.HIBERNATION) {
            hibernationTicksRemaining = 0;
        }
    }

    /**
     * Whether the queen may hand off to the existing founding system. True only once she has completed the front-end
     * (terminal {@code FOUNDING_HANDOFF}), or always when the machine is disabled (preserving today's behaviour).
     */
    public boolean isReadyToFound() {
        return !isEnabled() || phase == QueenLifecyclePhase.FOUNDING_HANDOFF;
    }

    public void tick() {
        if (queen.level().isClientSide) {
            return;
        }

        // An arena queen does not develop, locate, dig or found: she only fights (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(queen)) {
            return;
        }

        if (queen.tickCount % 20 == 0) {
            sampleHealth();
        }

        // Bound or inhibited queens are frozen: no developing, locating, digging, hibernating or handoff. Clear any dig
        // so
        // she stays physical for the bind clamp; otherwise she would resume the LOCATION dig on reload. Captives hold
        // no
        // claim, so without this an inhibited queen would reload as unestablished and start digging.
        if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isCaptive(queen)) {
            if (queen.isDigging()) {
                queen.setDigging(false);
            }
            // Capture (chains, inhibitor or hand-hold) wakes a sleeping queen with the same wake her sleep clock runs,
            // so the
            // sleep is over, not paused: freed later she founds rather than lying back down.
            if (phase == QueenLifecyclePhase.HIBERNATION || queen.isHibernating.get()) {
                wakeFromCapture();
            }
            homelessTicks = 0;
            return;
        }

        // A legacy-dormant queen sleeps until woken by the command or a player's hit. She is parked in the real
        // HIBERNATION / ASLEEP state at the spot she lies, so the hibernation hold and sleep pose apply, but her clock
        // does
        // not run and she is never roused to defend. Her old eggsack is set down; once woken she founds normally.
        if (queen.isLegacyDormant()) {
            holdLegacyDormant();
            homelessTicks = 0;
            return;
        }

        // An irradiated queen has no front-end: HiveLocationFoundingService refuses her strain, so developing and
        // digging
        // would only lead to a refused founding retried forever. She may still join an existing irradiated hive.
        // Shaped like the bound-queen guard above, including clearing a dig left mid-swing.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(queen)) {
            if (queen.isDigging()) {
                queen.setDigging(false);
            }
            // Irradiated while asleep or digging: end the front-end now, as capture does, or the hibernation hold or
            // the dig action keeps her frozen in that phase for good.
            if (
                phase == QueenLifecyclePhase.HIBERNATION
                    || phase == QueenLifecyclePhase.LOCATION
                    || Boolean.TRUE.equals(queen.isHibernating.get())
            ) {
                endFrontEndForIrradiation();
            }
            return;
        }

        // Safety net: the dig action owns the digging state, so this only clears a flag left behind if she left
        // LOCATION
        // without the action's finish firing.
        if (queen.isDigging() && phase != QueenLifecyclePhase.LOCATION) {
            queen.setDigging(false);
        }

        if (!isEnabled()) {
            return;
        }

        // She lost her hive: re-arm the front-end so she digs a new one. FOUNDING_HANDOFF is terminal, so without this
        // a
        // queen whose location went away (migration, decay, war, admin) would found again wherever she stood, often on
        // the
        // surface, which loops: a surface hive can't build, migrates, and re-founds on the surface. Only a queen with
        // an
        // ovipositor can have lost a hive; a daughter leaving her mother's hive is also homeless but has already dug.
        if (phase == QueenLifecyclePhase.FOUNDING_HANDOFF && shouldRearmAfterHiveLoss()) {
            rearmAfterHiveLoss();
            return;
        }

        if (phase == QueenLifecyclePhase.FOUNDING_HANDOFF) {
            return;
        }

        // Already-established guard: a queen who owns a live location or an ovipositor (including pre-lifecycle saves)
        // jumps
        // straight to the terminal state so developing never re-runs.
        if (isAlreadyEstablished()) {
            // Wake her on the way through: a queen can gain a location while still asleep, and the jump below is
            // terminal, so
            // tickHibernation would never run again to clear the sleep flag. Same idiom as tryAdoptIntoLineage.
            if (phase == QueenLifecyclePhase.HIBERNATION) {
                queen.isHibernating.set(false);
                Alien.LOGGER.info(
                    "Queen lifecycle: {} woke from HIBERNATION - she now holds a location, handing off",
                    queen.getUUID()
                );
            }

            phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            return;
        }

        // Pause while she is still inside the molt cocoon: a freshly molted queen exists for the tail of the cocoon
        // before
        // her developing clock should start.
        if (queen.getCocoonManager().shouldRunCocoonAction()) {
            return;
        }

        // A daughter raised inside her mother's hive must be cut loose (and it is logged). QueenPromotionService leaves
        // her a
        // member of the location she was raised in, standing on ground SpreadZoneCheck will always refuse her.
        if (!announcedIndependence) {
            announcedIndependence = true;
            releaseFromMotherHive();
        }

        switch (phase) {
            case DEVELOPING -> tickDeveloping();
            // No digging for 5 minutes after she is freed, released or arrives, outside a hive's slab. Her dig sensor
            // is gated
            // the same way (LocationMoveSensors).
            case LOCATION -> {
                if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isGraceBlocking(queen)) {
                    if (queen.isDigging()) {
                        queen.setDigging(false);
                    }
                } else {
                    tickLocation();
                }
            }
            case HIBERNATION -> tickHibernation();
            case FOUNDING_HANDOFF -> { /* inert */ }
        }
    }

    /**
     * Drops the membership of the hive that raised her, so founding rules treat her as her own queen. Membership only:
     * lineage, genes and variant are untouched. A founder never reaches here (isAlreadyEstablished hands her off
     * first).
     */
    private void releaseFromMotherHive() {
        if (!(queen.level() instanceof ServerLevel)) {
            return;
        }

        var uuid = queen.getUUID();
        var member = com.blib.api.common.faction.v1.FactionMember.entity(queen);
        var released = false;

        for (var factionId : new java.util.ArrayList<>(Alien.MOD.factions().getFactionIds(uuid))) {
            // Location membership only; her lineage stays.
            if (!com.alien.common.gameplay.hive.id.HiveLocationIds.isHiveLocationId(factionId)) {
                continue;
            }

            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null) {
                continue;
            }

            // No founder check needed: isAlreadyEstablished() runs earlier in tick() and hands any founder off.

            faction.membership().removeMember(member);
            com.alien.common.gameplay.hive.location.HiveLocation.forgetMember(factionId, uuid);
            released = true;
        }

        if (released && !queen.isPlayerPlaced()) {
            raisedByHive = true;
        }

        if (released) {
            Alien.LOGGER.info(
                "Queen lifecycle: {} was raised inside another hive and is now her own queen - developing for {}s"
                    + " before she looks for a site.",
                uuid,
                developingTicksRemaining / 20
            );
        }
    }

    private void tickDeveloping() {
        if (developingTicksRemaining > 0) {
            developingTicksRemaining--;
            return;
        }
        enterLocation();
    }

    /**
     * Rescue with a lineage: the freed queen joins the rescuers' lineage as a daughter through the wild-adoption recipe
     * and goes on to found her own location under it. Returns false, changing nothing, when the lineage is at its
     * location cap; the caller then sends the rescuers home and she strikes out alone.
     */
    public boolean tryAdoptIntoLineage(com.alien.common.gameplay.hive.location.HiveLocation location) {
        if (!isEnabled()) {
            return false;
        }
        // Same gate as the join itself, asked first so a refusal changes nothing (no wake, no LOCATION).
        if (!com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.mayJoinHive(queen)) {
            return false;
        }
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction == null
                || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
                || lineage.locationsById().size() >= WILD_ADOPTION_LINEAGE_CAP
        ) {
            return false;
        }
        com.alien.common.gameplay.hive.faction.LocationMembership.join(location, queen);
        queen.isHibernating.set(false);

        // She needs a site, not just a phase: FOUNDING_HANDOFF with a null anchor just waits forever. LOCATION picks a
        // chunk
        // spaced from the lineage's hives, commits a depth and digs.
        enterLocation();
        announceAdoption();
        Alien.LOGGER.info(
            "Queen lifecycle: freed queen {} adopted by lineage {} as a daughter queen — rescue debt honored",
            queen.getUUID(),
            location.lineageFactionId()
        );
        return true;
    }

    /**
     * Succession: this queen takes over an existing hive instead of digging her own, so she goes straight to
     * {@link QueenLifecyclePhase#FOUNDING_HANDOFF} with no locating, digging or sleep. Deliberately not
     * {@code tryAdoptIntoLineage}, whose location cap is for taking in strangers.
     */
    public void assumeVacantThrone(com.alien.common.gameplay.hive.location.HiveLocation location) {
        com.alien.common.gameplay.hive.faction.LocationMembership.join(location, queen);
        queen.isHibernating.set(false);
        this.anchor = location.centerPos();
        this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
        Alien.LOGGER.info(
            "Queen lifecycle: {} has taken the vacant throne of location {} - no relocation, no hibernation",
            queen.getUUID(),
            location.id()
        );
    }

    /**
     * Rescue without a lineage: the freed queen strikes out for a den of her own via {@code enterLocation()}, founding
     * a fresh lineage. No-op if she already holds a location or the machine is disabled.
     */
    public void beginFreedRelocation() {
        if (!isEnabled() || phase == QueenLifecyclePhase.LOCATION || phase == QueenLifecyclePhase.FOUNDING_HANDOFF) {
            return;
        }
        queen.isHibernating.set(false);
        enterLocation();
    }

    /**
     * Entry point for naturally spawned wild queens: she takes root where she spawned and sleeps. The clock only runs
     * while her chunk is entity-ticking, so it is player activity nearby that wakes her. A hit rouses her to defend; a
     * nearby lineage may adopt her (see {@code tryWildAdoption}).
     */
    public void beginWildHibernation() {
        if (!isEnabled()) {
            return;
        }
        this.wildSpawned = true;
        this.anchor = queen.blockPosition();
        this.hibernationTicksRemaining = HIBERNATION_DURATION_TICKS;
        this.hibernationActivity = HibernationActivity.ASLEEP;
        this.phase = QueenLifecyclePhase.HIBERNATION;
        queen.isHibernating.set(true);

        // A sleeping queen taking root nearby gets a quiet italic whisper in her strain's colour; waking her earns the
        // scream.
        broadcastToNearbyPlayers(
            net.minecraft.network.chat.Component
                .literal("Your instincts warn you danger is near...")
                .withStyle(com.alien.common.data.AlienVariantTypes.getFor(queen).chatColor(), net.minecraft.ChatFormatting.ITALIC)
        );
    }

    /**
     * Entry point for the first wild queen of a world: she founds right away where she spawned, announced as the
     * world's hive genesis. Later wild queens use {@link #beginWildHibernation()} and are discovered, not announced.
     */
    public void beginWildImmediateFounding() {
        if (!isEnabled()) {
            return;
        }
        this.wildSpawned = true;
        this.anchor = queen.blockPosition();
        this.hibernationActivity = HibernationActivity.ASLEEP;
        this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
        queen.isHibernating.set(false);
        broadcastToNearbyPlayers(
            net.minecraft.network.chat.Component
                .literal("Something ancient screams towards the heavens...")
                .withStyle(com.alien.common.data.AlienVariantTypes.getFor(queen).chatColor()),
            true
        );
    }

    /**
     * Stop trying: used when the mode has already decided where she founds (build-free "founds where placed") and that
     * spot was refused, so re-entering LOCATION would loop back to it. Logged once per queen. She keeps her anchor, so
     * a mapmaker can move her or clear the neighbouring hive.
     */
    public void haltFoundingInPlace(String reason) {
        // HiveManager reads isHoldingHaltedFounding() and stands her down for HALT_RETRY_TICKS between attempts, so the
        // settlement detector doesn't keep refusing her and re-sending the chat line.
        foundingHaltRetryTick = queen.level().getGameTime() + HALT_RETRY_TICKS;
        if (foundingInPlaceHalted) {
            return;
        }
        foundingInPlaceHalted = true;
        Alien.LOGGER.warn(
            "Queen lifecycle: {} cannot found where she was placed - {}. She will wait here rather than searching;"
                + " move her or remove the neighbouring hive.",
            queen.getUUID(),
            reason
        );
    }

    /** True once she has been refused in place at least once - the refusal line has already been shown. */
    public boolean isFoundingInPlaceHalted() {
        return foundingInPlaceHalted;
    }

    /**
     * True while a halted queen is inside her quiet window: no settlement timer, no founding dust, no chat line. Once
     * the window lapses she gets ONE quiet re-try, so clearing the neighbour (or an emptied throne) is picked up.
     */
    public boolean isHoldingHaltedFounding() {
        return foundingInPlaceHalted && queen.level().getGameTime() < foundingHaltRetryTick;
    }

    /** She founded or took a throne - the refusal no longer describes her. */
    public void clearFoundingHalt() {
        foundingInPlaceHalted = false;
        foundingHaltRetryTick = 0L;
    }

    /** Not persisted: a reload re-tries once. */
    private boolean foundingInPlaceHalted;

    /** Game tick at which a halted queen may try once more. Transient, like the flag. */
    private long foundingHaltRetryTick;

    /** One minute between quiet re-tries for a halted queen. */
    private static final long HALT_RETRY_TICKS = 1200L;

    /**
     * Sends her back through LOCATION with a fresh anchor, used when settlement refuses her committed anchor (typically
     * a neighbour founded nearby while she slept). She re-picks via {@link #pickAnchorChunk()}, digs and re-hibernates;
     * if boxed in, the re-pick returns her current chunk and she retries next cycle.
     */
    public void restartLocationPhase() {
        if (!isEnabled()) {
            return;
        }
        queen.isHibernating.set(false);
        enterLocation();
    }

    /** The ordinary-play "found where standing" config flag. Separate from the build-free one - see HiveConfig. */
    public static boolean foundsWhereStanding() {
        return HiveLocationRegistry.INSTANCE.config().queenFoundsWhereStanding();
    }

    /**
     * Drops her straight into the handoff at her current block from any phase (the poison jelly block's mechanism).
     * Like {@link #beginForcedDescent} but anchored where she is. Clears the dig flag and the settlement timer too, or
     * she could keep digging after founding or found twice.
     */
    public void forceHandoffWhereStanding() {
        this.anchor = queen.blockPosition();
        this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
        this.hibernationTicksRemaining = 0;
        this.hibernationActivity = HibernationActivity.ASLEEP;
        this.disturbanceCalmTicks = 0;
        queen.isHibernating.set(false);
        queen.setDigging(false);
        com.alien.common.gameplay.hive.lifecycle.QueenSettlementDetector.forget(queen.getUUID());

        Alien.LOGGER.info(
            "Queen lifecycle: {} forced into FOUNDING_HANDOFF where standing at {}",
            queen.getUUID(),
            anchor
        );
    }

    /**
     * Sends her down to a specific anchor and makes her dig to it (used by forced founding). Commits the anchor and
     * enters LOCATION; {@code LocationMoveActions} does the actual digging and clips. The caller founds when she
     * arrives (see {@code FOUNDING_HANDOFF}).
     */
    public void beginForcedDescent(BlockPos target) {
        this.anchor = target;
        this.buildFreeSitePending = false;
        this.phase = QueenLifecyclePhase.LOCATION;
        this.hibernationTicksRemaining = 0;
        queen.isHibernating.set(false);
        Alien.LOGGER.info(
            "Queen lifecycle: {} beginning a FORCED descent to {} - she digs down from here",
            queen.getUUID(),
            target
        );
    }

    /** Build-free: the anchor is only the chunk she is heading for, to be searched for open space once it loads. */
    private boolean buildFreeSitePending;

    /** Reads her situation and commits a hive anchor (chunk-center XZ + weighted target Y), then enters LOCATION. */
    private void enterLocation() {
        buildFreeSitePending = false;
        // Build-free + queenFoundsWherePlaced, or the ordinary-play queenFoundsWhereStanding flag: she founds on the
        // spot,
        // like the End branch below. The two flags stay separate because the build-free one also zeroes daughter slots.
        if (
            (com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced() || foundsWhereStanding())
                && queen.level() instanceof ServerLevel
        ) {
            this.anchor = queen.blockPosition();
            this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            queen.isHibernating.set(false);
            Alien.LOGGER.info(
                "Queen lifecycle: {} entering FOUNDING_HANDOFF in place (founds where standing) at {}",
                queen.getUUID(),
                anchor
            );
            return;
        }

        // End-style: only void below the island, so she founds where she stands, skipping LOCATION and hibernation.
        if (
            queen.level() instanceof ServerLevel endCheckLevel
                && com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(endCheckLevel)
        ) {
            this.anchor = queen.blockPosition();
            this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            queen.isHibernating.set(false);
            Alien.LOGGER.info(
                "Queen lifecycle: {} entering FOUNDING_HANDOFF in place (end-style dimension, no dig) at {}",
                queen.getUUID(),
                anchor
            );
            return;
        }
        // Flat worlds: no digging ever (there is only bedrock under a few blocks of dirt). She sleeps in place, so the
        // usual
        // sleep rules still apply.
        if (
            queen.level() instanceof ServerLevel flatCheckLevel
                && com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(flatCheckLevel)
        ) {
            if (queen.isDigging()) {
                queen.setDigging(false);
            }

            // "In place" must be a place she may found, or a refused queen wakes, is refused and sleeps again every
            // second.
            // She walks to the nearest foundable chunk on the surface and sleeps there; a legal spot is unchanged.
            var flatChunk = pickAnchorChunk();
            if (flatChunk.equals(queen.chunkPosition())) {
                this.anchor = queen.blockPosition();
                Alien.LOGGER.info(
                    "Queen lifecycle: {} is on a flat world - no dig, sleeping in place at {}",
                    queen.getUUID(),
                    anchor
                );
                enterHibernation();
                return;
            }

            var flatMiddle = flatChunk.getMiddleBlockPosition(0);
            this.anchor = new BlockPos(
                flatMiddle.getX(),
                com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.groundStandY(
                    flatCheckLevel,
                    flatMiddle.getX(),
                    flatMiddle.getZ()
                ),
                flatMiddle.getZ()
            );
            this.phase = QueenLifecyclePhase.LOCATION;
            blockedDigAttempts = 0;
            Alien.LOGGER.info(
                "Queen lifecycle: {} is on a flat world and cannot found here - walking to {} on the surface (no dig)",
                queen.getUUID(),
                anchor
            );
            return;
        }

        // Build-free, picking her own spot: she never carves, so she settles in an open cavern or other open space with
        // room for her sack (BuildFreeSiteFinder), never inside rock. A chunk not loaded yet is searched once she
        // reaches it.
        if (
            queen.level() instanceof ServerLevel buildFreeLevel
                && com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()
                && !com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(buildFreeLevel)
        ) {
            var openChunk = pickAnchorChunk();
            var found = buildFreeLevel.hasChunk(openChunk.x, openChunk.z)
                ? com.alien.common.gameplay.hive.lifecycle.BuildFreeSiteFinder.find(buildFreeLevel, openChunk, queen.getBlockY())
                : null;
            if (queen.isDigging()) {
                queen.setDigging(false);
            }
            this.buildFreeSitePending = found == null;
            this.anchor = found != null ? found : openChunk.getMiddleBlockPosition(queen.getBlockY());
            this.phase = QueenLifecyclePhase.LOCATION;
            blockedDigAttempts = 0;
            Alien.LOGGER.info(
                "Queen lifecycle: {} (build-free) {} - anchor {}",
                queen.getUUID(),
                found != null ? "found an open space to settle in" : "heading for chunk " + openChunk + " to look for open space",
                anchor
            );
            return;
        }

        var chunk = pickAnchorChunk();
        var targetY = pickTargetY();
        // She digs down or settles level, never rises: if already at or below the rolled depth, anchor at her current
        // Y.
        targetY = Math.min(targetY, queen.blockPosition().getY());
        // Ground safety: in a loaded chunk, walk the anchor up from the rolled Y until the cell, headroom and floor are
        // lava-free. Unloaded chunks are handled on arrival (the pocket carve seals hazards with resin).
        if (
            queen.level() instanceof ServerLevel foundingLevel
                && foundingLevel.isLoaded(chunk.getWorldPosition())
        ) {
            var start = chunk.getMiddleBlockPosition(targetY);
            var probe = start;
            int maxY = queen.blockPosition().getY();
            while (
                probe.getY() < maxY
                    && (foundingLevel.getBlockState(probe).liquid()
                        || foundingLevel.getBlockState(probe.above()).liquid()
                        || foundingLevel.getBlockState(probe.below()).liquid())
            ) {
                probe = probe.above();
            }
            // In the ocean, climbing out walks the anchor to the sea surface, which SpreadZoneCheck refuses. If the
            // climb ends
            // somewhere illegal, search down through the water for the first dry pocket in the seabed instead. Water
            // under a
            // sky only: in a ceiling dimension the liquid is lava, so the climb stands there.
            var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(foundingLevel);
            var waterAtAnchor = foundingLevel.getFluidState(start).is(net.minecraft.tags.FluidTags.WATER)
                || foundingLevel.getFluidState(start.above()).is(net.minecraft.tags.FluidTags.WATER);
            if (
                waterAtAnchor
                    && profile.surfaceMode() == com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.SurfaceMode.SKY_SURFACE
                    && com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isUnfitFoundingSite(foundingLevel, probe)
                    && !com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(foundingLevel)
            ) {
                var lavaSafety = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.needsLavaSafety(
                    profile,
                    queen.getVariant()
                );
                // The terrain floor, not the build floor: under a height mod the build floor is far below the seabed.
                var minY = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(foundingLevel) + 6;
                for (var down = start; down.getY() >= minY; down = down.below()) {
                    if (
                        !foundingLevel.getBlockState(down).liquid()
                            && !foundingLevel.getBlockState(down.above()).liquid()
                            && !foundingLevel.getBlockState(down.below()).liquid()
                            && !com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isUnfitFoundingSite(foundingLevel, down)
                            && !(lavaSafety
                                && !com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.isLavaSafe(foundingLevel, down, 2))
                    ) {
                        probe = down;
                        break;
                    }
                }
            }
            targetY = probe.getY();
        }
        this.anchor = chunk.getMiddleBlockPosition(targetY);
        this.phase = QueenLifecyclePhase.LOCATION;

        // A fresh site gets a fresh budget - the previous failures belonged to the anchor we just abandoned.
        blockedDigAttempts = 0;

        Alien.LOGGER.info(
            "Queen lifecycle: {} entering LOCATION — committed anchor chunk {} target Y {} (anchor {})",
            queen.getUUID(),
            chunk,
            targetY,
            anchor
        );
    }

    private void tickLocation() {
        // Noted so a daughter frozen past the simulation distance is still sent on (TravellingDaughters).
        if (raisedByHive) {
            com.alien.common.gameplay.hive.lifecycle.TravellingDaughters.note(queen);
        }

        // A flat-world queen already mid-dig stops where she is. The one exception is a surface anchor (the walk to a
        // legal chunk, see enterLocation): she walks there and sleeps.
        if (
            queen.level() instanceof ServerLevel flatCheckLevel
                && com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(flatCheckLevel)
        ) {
            if (
                anchor == null
                    || anchor.getY() < com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.groundStandY(
                        flatCheckLevel,
                        anchor.getX(),
                        anchor.getZ()
                    ) - 1
            ) {
                enterLocation();
                return;
            }
            if (!isAtAnchor()) {
                return;
            }
            // On the surface there is no pocket to clear - she is standing in open air already.
            enterHibernation();
            return;
        }

        if (anchor == null) {
            // Defensive: a LOCATION-phase queen with no committed anchor (partial/legacy state) recomputes one.
            enterLocation();
            return;
        }

        // Build-free: the chosen chunk wasn't loaded when she picked it. Once it is, look for the open space in it; if
        // it
        // has none (solid rock all through), the surface above it is open by definition.
        if (buildFreeSitePending && queen.level() instanceof ServerLevel pendingLevel) {
            var pendingChunk = new ChunkPos(anchor);
            if (pendingLevel.hasChunk(pendingChunk.x, pendingChunk.z)) {
                buildFreeSitePending = false;
                var found = com.alien.common.gameplay.hive.lifecycle.BuildFreeSiteFinder.find(pendingLevel, pendingChunk, anchor.getY());
                anchor = found != null
                    ? found
                    : new BlockPos(
                        anchor.getX(),
                        com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.groundStandY(pendingLevel, anchor.getX(), anchor.getZ()),
                        anchor.getZ()
                    );
                Alien.LOGGER.info("Queen lifecycle: {} (build-free) settling at {}", queen.getUUID(), anchor);
            }
        }

        // The location_move GOAP package clip-digs her toward the anchor; wait until she arrives.
        if (!isAtAnchor()) {
            return;
        }

        // Arrived: clear a small air pocket (floor kept) so she doesn't suffocate, then enter HIBERNATION at the
        // anchor.
        blockedSitesInARow = 0;
        clearArrivalPocket();
        enterHibernation();
    }

    /**
     * True when a hive genuinely promoted and sent this queen. Membership alone isn't enough: finalizeSpawn auto-joins
     * any xenomorph spawned in a claim, so a spawn-egg queen would skip her sleep. The player-placed flag breaks the
     * tie, since transitions never call finalizeSpawn.
     */
    public boolean isRaisedDaughter() {
        if (queen.isPlayerPlaced()) {
            return false;
        }
        if (raisedByHive) {
            return true;
        }
        for (var factionId : com.alien.Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (com.alien.common.gameplay.hive.id.HiveLocationIds.isHiveLocationId(factionId)) {
                return true;
            }
            // A daughter saved before raisedByHive existed has lost her location membership but kept her lineage. Wild
            // and
            // player-placed queens are excluded above, so a lineage member here is a hive-raised daughter.
            if (!wildSpawned && com.alien.common.gameplay.hive.id.LineageIds.isLineageId(factionId)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Begins the sleep at the committed anchor. The hibernation GOAP hold pins her here and runs the sleep animation.
     */
    private void enterHibernation() {
        this.phase = QueenLifecyclePhase.HIBERNATION;

        // A hive-raised daughter does not sleep: hibernation is the wild queen's price for founding alone, and the
        // clock only
        // runs while her chunk ticks, so a dispatched daughter could otherwise sleep forever. Zero rather than a
        // skipped
        // phase, so the normal wake-and-handoff runs next tick.
        this.hibernationTicksRemaining = isRaisedDaughter()
            ? 0
            : queen.isPlayerPlaced() ? PLACED_HIBERNATION_DURATION_TICKS : HIBERNATION_DURATION_TICKS;
        this.hibernationActivity = HibernationActivity.ASLEEP;
        this.disturbanceCalmTicks = 0;
        queen.isHibernating.set(true);

        // Snap her down to the pocket floor (anchor Y); she arrives a block or two above it and the hold would
        // otherwise pin
        // her floating.
        if (anchor != null) {
            queen.setPos(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5);
        }

        Alien.LOGGER.info(
            "Queen lifecycle: {} entering HIBERNATION at anchor {} — sleeping {} ticks",
            queen.getUUID(),
            anchor,
            hibernationTicksRemaining
        );
    }

    /** Counts the sleep down; on completion hands off to the founding system. */
    private void tickHibernation() {
        switch (hibernationActivity) {
            case ASLEEP -> tickHibernationAsleep();
            case DEFENDING -> tickHibernationDefending();
            case RETURNING -> tickHibernationReturning();
        }
    }

    /**
     * Keeps a legacy-dormant queen asleep: off her eggsack, not digging, in HIBERNATION / ASLEEP at the spot she lies,
     * with the sleep clock frozen. Re-asserted every tick, so a queen restored mid-anything settles on her first tick.
     * Ended only by {@code LegacyHiveRecovery} waking her, which clears the flag and restarts her location phase.
     */
    private void holdLegacyDormant() {
        if (queen.isDigging()) {
            queen.setDigging(false);
        }

        if (queen.isRidingOvipositor() || queen.getOvipositorManager().hasOvipositor()) {
            queen.getOvipositorManager().abandonOvipositor();
        }

        if (phase != QueenLifecyclePhase.HIBERNATION) {
            anchor = queen.blockPosition();
            phase = QueenLifecyclePhase.HIBERNATION;
            Alien.LOGGER.info(
                "Queen lifecycle: legacy queen {} is asleep at {} until woken by the command or a player's hit",
                queen.getUUID(),
                anchor
            );
        }

        hibernationActivity = HibernationActivity.ASLEEP;
        queen.isHibernating.set(true);
    }

    /** ASLEEP: hold + sleep clock. Re-asserts the synced pose flag each tick (covers a queen restored mid-sleep). */
    private void tickHibernationAsleep() {
        queen.isHibernating.set(true);

        if (wildSpawned && queen.tickCount % WILD_ADOPTION_CHECK_INTERVAL_TICKS == 0) {
            // Adoption first: joining a lineage that has room always beats picking up and moving.
            if (tryWildAdoption() || tryFleeRivalQueen()) {
                return;
            }
        }

        // A daughter who went to sleep under the old rule holds a full 72,000-tick countdown; wake her on her next
        // tick.
        if (hibernationTicksRemaining > 0 && !wildSpawned && isRaisedDaughter()) {
            Alien.LOGGER.info(
                "Queen lifecycle: {} is a hive-raised daughter - skipping the {} tick sleep she should never have had",
                queen.getUUID(),
                hibernationTicksRemaining
            );
            hibernationTicksRemaining = 0;
        }

        // A hand-placed queen that went to sleep under the old 3-day rule keeps only what is left of one day.
        if (queen.isPlayerPlaced() && hibernationTicksRemaining > PLACED_HIBERNATION_DURATION_TICKS) {
            hibernationTicksRemaining = PLACED_HIBERNATION_DURATION_TICKS;
        }

        if (hibernationTicksRemaining > 0) {
            hibernationTicksRemaining--;
            return;
        }

        queen.isHibernating.set(false);
        Alien.LOGGER.info(
            "Queen lifecycle: {} woke from HIBERNATION at anchor {} — handing off to founding",
            queen.getUUID(),
            anchor
        );

        if (wildSpawned) {
            broadcastWildAwakening();
        }

        phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
    }

    /**
     * A sleeping wild queen inside a same-strain lineage's {@link #WILD_ADOPTION_RANGE_CHUNKS}-chunk reach wakes and
     * joins that lineage (variant-gated by {@code LocationMembership.join}), founding as another member hive. Lineages
     * at their member-hive cap leave her sleeping.
     */
    private boolean tryWildAdoption() {
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return false;
        }
        // No adoption during her grace outside a slab; asking here stops a wake for a join that would be refused.
        if (!com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.mayJoinHive(queen)) {
            return false;
        }

        var queenChunk = queen.chunkPosition();
        HiveLocation cappedNeighbour = null;

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.dimension().equals(serverLevel.dimension())) {
                continue;
            }
            if (!java.util.Objects.equals(location.lineageVariantOrNull(), queen.getVariant())) {
                continue;
            }

            var withinRange = false;
            for (var chunk : location.claimedChunks()) {
                if (
                    Math.max(Math.abs(chunk.x - queenChunk.x), Math.abs(chunk.z - queenChunk.z)) <= WILD_ADOPTION_RANGE_CHUNKS
                ) {
                    withinRange = true;
                    break;
                }
            }
            if (!withinRange) {
                continue;
            }

            var faction = Alien.MOD.factions().get(location.lineageFactionId());
            if (
                faction == null
                    || !(faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage)
            ) {
                continue;
            }
            if (lineage.locationsById().size() >= WILD_ADOPTION_LINEAGE_CAP) {
                // Her own strain, in reach, but full. Remember it and keep looking: another same-strain lineage may
                // have room.
                cappedNeighbour = location;
                continue;
            }

            com.alien.common.gameplay.hive.faction.LocationMembership.join(location, queen);
            queen.isHibernating.set(false);

            // Same as tryAdoptIntoLineage: she needs a site, so send her through LOCATION rather than a bare handoff.
            enterLocation();
            announceAdoption();
            Alien.LOGGER.info(
                "Queen lifecycle: wild queen {} adopted by lineage {} — waking to found",
                queen.getUUID(),
                location.lineageFactionId()
            );
            return true;
        }

        if (cappedNeighbour != null) {
            wakeAndFlee(
                new ChunkPos(cappedNeighbour.centerPos()),
                CAPPED_LINEAGE_FLEE_CLEARANCE_CHUNKS,
                "her own strain's lineage " + cappedNeighbour.lineageFactionId() + " is at its hive cap"
            );
            return true;
        }

        return false;
    }

    /**
     * A queen arriving near a sleeper (first-queen guarantee, spawn egg, summon, passing through) wakes her and she
     * leaves, whatever the strain: two queens don't share ground. A hive claim growing over her is handled by
     * DormantQueenPurge.
     */
    private boolean tryFleeRivalQueen() {
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return false;
        }

        var box = queen.getBoundingBox().inflate(RIVAL_QUEEN_WAKE_RANGE_BLOCKS);
        for (var other : serverLevel.getEntitiesOfClass(Queen.class, box)) {
            if (other == queen || !other.isAlive()) {
                continue;
            }
            // Two sleepers side by side is a spawn-spacing matter; only a waking queen moves her.
            if (Boolean.TRUE.equals(other.isHibernating.get())) {
                continue;
            }
            wakeAndFlee(
                other.chunkPosition(),
                RIVAL_QUEEN_FLEE_CLEARANCE_CHUNKS,
                "another queen (" + other.getUUID() + ") took this ground"
            );
            return true;
        }

        return false;
    }

    /**
     * Wakes her out of hibernation and sends her through the ordinary relocation machinery with a no-go zone attached:
     * she re-picks an anchor that clears {@code clearanceChunks} of {@code fleeFrom} as well as the usual hive spacing,
     * clip-digs there, and re-hibernates before founding. If nothing legal exists inside the search radius she settles
     * where she can, exactly as a boxed-in daughter queen does.
     */
    private void wakeAndFlee(ChunkPos fleeFrom, int clearanceChunks, String reason) {
        this.fleeFromChunk = fleeFrom;
        this.fleeClearanceChunks = clearanceChunks;
        Alien.LOGGER.info(
            "Queen lifecycle: wild queen {} woke and is relocating away from {} — {}",
            queen.getUUID(),
            fleeFrom,
            reason
        );
        beginFreedRelocation();
    }

    /** "You have awakened a slumbering nightmare" - sent to every player whose activity accumulated her sleep clock. */
    private void broadcastWildAwakening() {
        broadcastToNearbyPlayers(
            net.minecraft.network.chat.Component
                .literal("You have awakened a slumbering nightmare")
                .withStyle(com.alien.common.data.AlienVariantTypes.getFor(queen).chatColor()),
            true
        );
    }

    /**
     * Both adoption routes announce the same way. Fired after the join and handoff, so only a successful adoption is
     * heard.
     */
    private void announceAdoption() {
        if (queen.level() instanceof ServerLevel adoptionLevel) {
            com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceAdopted(adoptionLevel, queen);
        }
    }

    /** Sends a wild-queen message to every player within {@link #WILD_AWAKENING_BROADCAST_RANGE} blocks of her. */
    private void broadcastToNearbyPlayers(net.minecraft.network.chat.Component message) {
        broadcastToNearbyPlayers(message, false);
    }

    /**
     * As {@link #broadcastToNearbyPlayers(net.minecraft.network.chat.Component)}, optionally led by the queen's scream
     * for the loud tiers (genesis, awakening). Sound and text share one audience. The hibernating whisper stays silent.
     */
    private void broadcastToNearbyPlayers(net.minecraft.network.chat.Component message, boolean withQueenScream) {
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        for (var player : serverLevel.players()) {
            if (player.distanceToSqr(queen) <= WILD_AWAKENING_BROADCAST_RANGE * WILD_AWAKENING_BROADCAST_RANGE) {
                if (withQueenScream) {
                    player.playNotifySound(
                        com.alien.common.registry.init.AlienSoundEvents.ENTITY_QUEEN_SCREAM.get(),
                        net.minecraft.sounds.SoundSource.MASTER,
                        1,
                        1
                    );
                }
                player.sendSystemMessage(message);
            }
        }
    }

    /**
     * DEFENDING: awake and fighting, sleep clock paused. Once threats stay clear long enough, head back to the anchor.
     */
    private void tickHibernationDefending() {
        if (isThreatPresent()) {
            disturbanceCalmTicks = 0;
            return;
        }

        disturbanceCalmTicks++;
        if (disturbanceCalmTicks >= HIBERNATION_CALM_TICKS) {
            hibernationActivity = HibernationActivity.RETURNING;
            Alien.LOGGER.info(
                "Queen lifecycle: {} hibernation threat clear — returning to anchor {}",
                queen.getUUID(),
                anchor
            );
        }
    }

    /**
     * RETURNING: walking back (the GOAP return action drives the steps). Re-disturb on a new threat; sleep on arrival.
     */
    private void tickHibernationReturning() {
        if (isThreatPresent()) {
            hibernationActivity = HibernationActivity.DEFENDING;
            disturbanceCalmTicks = 0;
            return;
        }

        if (anchor == null) {
            resumeSleep();
            return;
        }

        var arrived = queen.distanceToSqr(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5) <= RETURN_ARRIVAL_RADIUS
            * RETURN_ARRIVAL_RADIUS;
        if (arrived) {
            resumeSleep();
        }
    }

    /**
     * Registers a hit against her composure and reports whether it was enough to make her leave her post. The only way
     * up is {@link #DISTURBANCE_THRESHOLD} health lost net of regeneration, so an accidental hit or a syringe never
     * moves her.
     *
     * @return true if she has been roused and should be allowed to retaliate
     */
    public boolean registerDisturbance() {
        sampleHealth();

        if (disturbanceAccumulator >= DISTURBANCE_THRESHOLD) {
            // Logged only on an actual rouse, which is rare.
            Alien.LOGGER.info(
                "Queen roused off her eggsack: {} health lost (threshold {}), now at {}/{}.",
                String.format("%.2f", disturbanceAccumulator),
                DISTURBANCE_THRESHOLD,
                String.format("%.1f", queen.getHealth()),
                String.format("%.1f", queen.getMaxHealth())
            );
            // A player who crosses the threshold ends the hibernation for good; a mob that does only gets a fight and
            // she
            // resettles. The threshold itself is unchanged, so one stray hit still never wakes a wild queen.
            if (queen.wasDisturbedByPlayer() && phase == QueenLifecyclePhase.HIBERNATION) {
                hibernationTicksRemaining = 0;
                Alien.LOGGER.info(
                    "Queen lifecycle: {} was driven off her rest by a player - she will found rather than resettle",
                    queen.getUUID()
                );
            }

            rouse(disturbanceAccumulator, "health lost");
            return true;
        }

        return false;
    }

    /**
     * Follows her health bar both ways: losses add to the debt, regeneration repays it. Called on every hit and once a
     * second from {@link #tick}, which is what lets healing count.
     */
    private void sampleHealth() {
        var health = queen.getHealth();
        var maxHealth = queen.getMaxHealth();

        if (Float.isNaN(lastKnownHealth)) {
            lastKnownHealth = health;
            lastKnownMaxHealth = maxHealth;
            return;
        }

        // A moving maximum is not a wound. Alien.applyDynamicAttributes rescales current health when max health changes
        // (e.g. an empress buff ending), which would read as a big loss and rouse her on the next touch. Re-baseline
        // instead.
        if (maxHealth != lastKnownMaxHealth) {
            lastKnownHealth = health;
            lastKnownMaxHealth = maxHealth;
            return;
        }

        disturbanceAccumulator = Math.max(0.0F, disturbanceAccumulator + (lastKnownHealth - health));
        lastKnownHealth = health;
    }

    /**
     * Wipes the disturbance debt and re-baselines on her current health; called when she settles onto an eggsack, so
     * the threshold means health lost since she sat down. Needed because {@code Alien.canHeal} won't heal her while she
     * has a target or was hurt recently, so with a player nearby an old debt would never unwind.
     */
    public void resetDisturbance() {
        disturbanceAccumulator = 0.0F;
        lastKnownHealth = queen.getHealth();
        lastKnownMaxHealth = queen.getMaxHealth();

        // The player flag clears with the bar: both mean "somebody is currently attacking her".
        queen.clearDisturbedByPlayer();
    }

    private void rouse(float amount, String reason) {
        resetDisturbance();

        if (phase != QueenLifecyclePhase.HIBERNATION || hibernationActivity == HibernationActivity.DEFENDING) {
            return;
        }

        hibernationActivity = HibernationActivity.DEFENDING;
        disturbanceCalmTicks = 0;
        queen.isHibernating.set(false);
        Alien.LOGGER.info(
            "Queen lifecycle: {} disturbed in HIBERNATION ({} health lost, {}) — defending",
            queen.getUUID(),
            amount,
            reason
        );
    }

    /**
     * Called by the return action when there is no walkable route back to the anchor: she abandons the old spot,
     * re-anchors where she is standing, and sleeps there. The paused sleep clock resumes from where it stopped.
     */
    public void onReturnPathBlocked() {
        if (phase != QueenLifecyclePhase.HIBERNATION || hibernationActivity != HibernationActivity.RETURNING) {
            return;
        }
        this.anchor = queen.blockPosition();
        Alien.LOGGER.info(
            "Queen lifecycle: {} could not path back to its anchor — re-anchoring at {}",
            queen.getUUID(),
            anchor
        );
        resumeSleep();
    }

    /** Drops back into the ASLEEP sub-state at the (possibly re-chosen) anchor, preserving the paused sleep clock. */
    private void resumeSleep() {
        hibernationActivity = HibernationActivity.ASLEEP;
        disturbanceCalmTicks = 0;
        if (anchor != null) {
            queen.setPos(anchor.getX() + 0.5, anchor.getY(), anchor.getZ() + 0.5);
        }
        queen.isHibernating.set(true);
        Alien.LOGGER.info(
            "Queen lifecycle: {} resumed HIBERNATION at anchor {} — {} ticks left",
            queen.getUUID(),
            anchor,
            hibernationTicksRemaining
        );
    }

    /**
     * Threat test for the defend/return loop: an attack target, a recent hit, or a survival player in her chunk. Damage
     * itself is the wake trigger ({@link #registerDisturbance}); this only gates when she may resettle.
     */
    private boolean isThreatPresent() {
        if (queen.getTarget() != null) {
            return true;
        }
        if (queen.hurtTime > 0) {
            return true;
        }

        var chunkPos = new ChunkPos(queen.blockPosition());
        var box = new AABB(
            chunkPos.getMinBlockX(),
            queen.getY() - 24.0,
            chunkPos.getMinBlockZ(),
            chunkPos.getMaxBlockX() + 1,
            queen.getY() + 24.0,
            chunkPos.getMaxBlockZ() + 1
        );
        for (var player : queen.level().getEntitiesOfClass(Player.class, box)) {
            if (!player.isCreative() && !player.isSpectator()) {
                return true;
            }
        }
        return false;
    }

    public HibernationActivity getHibernationActivity() {
        return hibernationActivity;
    }

    /** Ticks she has currently been threat-free while DEFENDING (counts toward returning to the anchor). Debug aid. */
    public int getDisturbanceCalmTicks() {
        return disturbanceCalmTicks;
    }

    /** Within {@link #ARRIVAL_TOLERANCE} of the anchor (3D). Must match {@code LocationMoveSensors} so GOAP agrees. */
    private boolean isAtAnchor() {
        if (anchor == null) {
            return false;
        }
        var dx = queen.getX() - (anchor.getX() + 0.5);
        var dy = queen.getY() - anchor.getY();
        var dz = queen.getZ() - (anchor.getZ() + 0.5);
        return (dx * dx + dy * dy + dz * dz) <= ARRIVAL_TOLERANCE_SQ;
    }

    /**
     * Whether the dig may pass through this block: air, {@link AlienBlockTags#RESIN_REPLACEABLE}, or anything aliens
     * can break (no block entity, breakable, not {@link AlienBlockTags#XENOMORPH_IMMUNE}). Mob griefing is deliberately
     * not checked: founding must not depend on it.
     */
    public static boolean isDiggable(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (state.isAir() || state.is(AlienBlockTags.RESIN_REPLACEABLE)) {
            return true;
        }
        return !state.hasBlockEntity()
            && state.getDestroySpeed(level, pos) >= 0.0F
            && !state.is(AlienBlockTags.XENOMORPH_IMMUNE)
            && !state.is(com.blib.api.common.tag.v1.BLibBlockTags.SHOULD_NOT_BE_DESTROYED);
    }

    /**
     * Whether she may clip past this block on her way to her site, without breaking it. Everything diggable, plus any
     * hive's webs and vents (not only her own hive's): a daughter raised inside her mother's hive must be able to leave
     * it, and those are xenomorph-immune only so that xenos don't tear them down. Clipping breaks nothing.
     */
    public static boolean canClipThrough(Level level, BlockPos pos) {
        if (isDiggable(level, pos)) {
            return true;
        }
        var state = level.getBlockState(pos);
        return state.is(AlienBlockTags.RESIN_WEBS) || state.is(AlienBlockTags.RESIN_VENTS);
    }

    /**
     * Called by the dig action when an undiggable block stops her: she stops digging (the anchor is kept) so the
     * navigator can route around it. After {@code MAX_BLOCKED_DIG_ATTEMPTS} strikes she abandons the site and re-picks.
     */
    public void onDigBlocked(BlockPos blocker) {
        if (phase != QueenLifecyclePhase.LOCATION) {
            return;
        }

        // See BLOCKED_DIG_STRIKE_INTERVAL_TICKS: only the first report in each window is a strike, and none count while
        // she
        // rests boxed-in.
        var gameTime = queen.level().getGameTime();
        if (gameTime < boxedInUntilGameTime) {
            queen.setDigging(false);
            return;
        }
        if (lastBlockedDigGameTime != Long.MIN_VALUE && gameTime - lastBlockedDigGameTime < BLOCKED_DIG_STRIKE_INTERVAL_TICKS) {
            queen.setDigging(false);
            return;
        }
        lastBlockedDigGameTime = gameTime;

        // Log which block stopped her: canClipThrough refuses block entities, unbreakable blocks and XENOMORPH_IMMUNE
        // (her
        // hive's own webs and vents aside), and each needs a different answer.
        var state = queen.level().getBlockState(blocker);
        Alien.LOGGER.info(
            "Queen lifecycle: {} stopped digging at {} - {} is undiggable (blockEntity={}, unbreakable={}, immune={}). "
                + "Committed anchor was {}; she settles {} blocks short.",
            queen.getUUID(),
            blocker,
            net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(state.getBlock()),
            state.hasBlockEntity(),
            state.getDestroySpeed(queen.level(), blocker) < 0.0F,
            state.is(com.alien.common.registry.tag.AlienBlockTags.XENOMORPH_IMMUNE),
            anchor,
            anchor == null ? -1 : queen.blockPosition().getY() - anchor.getY()
        );

        // Being blocked is not arriving: keep the committed anchor. Rewriting it to where she got stuck caused an
        // endless
        // hibernate-wake-refuse loop. She stops digging so the navigator can walk around the obstruction.
        blockedDigAttempts++;
        queen.setDigging(false);

        // After enough failures the site itself is the problem (usually another hive's resin in the way): re-pick.
        if (blockedDigAttempts >= MAX_BLOCKED_DIG_ATTEMPTS) {
            Alien.LOGGER.info(
                "Queen lifecycle: {} could not reach her site after {} blocked digs - choosing a different one",
                queen.getUUID(),
                blockedDigAttempts
            );
            blockedDigAttempts = 0;
            blockedSitesInARow++;

            if (blockedSitesInARow >= MAX_BLOCKED_SITES) {
                blockedSitesInARow = 0;
                boxedInUntilGameTime = gameTime + BOXED_IN_REST_TICKS;
                Alien.LOGGER.info(
                    "Queen lifecycle: {} is boxed in at {} - {} sites in a row could not be reached through undiggable blocks. "
                        + "She stays put for {} minutes before looking again.",
                    queen.getUUID(),
                    queen.blockPosition(),
                    MAX_BLOCKED_SITES,
                    BOXED_IN_REST_TICKS / 1200L
                );
            }

            this.anchor = null;
            enterLocation();
        }
    }

    /** Carves a small breathable pocket around the anchor (floor preserved), skipping air and undiggable blocks. */
    private void clearArrivalPocket() {
        clearArrivalPocket(queen, anchor);
    }

    /**
     * As above, at an arbitrary position. Public because HiveManager also calls it for a queen who settles where she
     * stands, so she isn't left sealed in terrain. In build-free mode and on flat worlds nothing solid is cleared (a
     * queen there founds where she stands, often inside a prebuilt base or map); only liquid is still sealed and
     * drained.
     */
    public static void clearArrivalPocket(Queen queen, @Nullable BlockPos anchor) {
        if (anchor == null || !(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        var carveSolid = !com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()
            && !com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.isFlatWorld(serverLevel);

        var resin = com.alien.common.data.AlienVariantTypes.getFor(queen.getVariant())
            .resin()
            .get()
            .defaultBlockState();
        for (var dx = -ARRIVAL_POCKET_RADIUS; dx <= ARRIVAL_POCKET_RADIUS; dx++) {
            for (var dz = -ARRIVAL_POCKET_RADIUS; dz <= ARRIVAL_POCKET_RADIUS; dz++) {
                // FLOOR SEAL: whatever is under each pocket cell, if it is liquid (a lava/water lake edge she
                // dug into) it becomes her resin - the hive seals hazards rather than hibernating on them.
                var floorPos = anchor.offset(dx, -1, dz);
                if (serverLevel.getBlockState(floorPos).liquid()) {
                    serverLevel.setBlock(floorPos, resin, 3);
                }
                // CEILING SEAL: liquid right above the pocket would pour back in once the inside is cleared.
                var ceilingPos = anchor.offset(dx, ARRIVAL_POCKET_HEIGHT, dz);
                if (serverLevel.getBlockState(ceilingPos).liquid()) {
                    serverLevel.setBlock(ceilingPos, resin, 3);
                }
                for (var dy = 0; dy < ARRIVAL_POCKET_HEIGHT; dy++) {
                    var pos = anchor.offset(dx, dy, dz);
                    var state = serverLevel.getBlockState(pos);
                    // Liquid in the pocket is sealed to resin at the rim and cleared inside, so the lake can't re-flood
                    // it.
                    if (state.liquid()) {
                        boolean rim = Math.abs(dx) == ARRIVAL_POCKET_RADIUS || Math.abs(dz) == ARRIVAL_POCKET_RADIUS;
                        serverLevel.setBlock(pos, rim ? resin : Blocks.AIR.defaultBlockState(), 3);
                        continue;
                    }
                    // Nothing to clear for air; never carve undiggable blocks (immune/unbreakable/block-entities), and
                    // nothing solid at all where the hive does not dig.
                    if (!carveSolid || state.isAir() || !isDiggable(serverLevel, pos)) {
                        continue;
                    }
                    serverLevel.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                }
            }
        }
    }

    /**
     * Picks the anchor chunk: her current chunk if it is already far enough from every location, otherwise the nearest
     * far-enough chunk, or her current chunk if boxed in. The far-enough test is the same gate {@code SpreadZoneCheck}
     * enforces, but settlement still has the final say (an unloaded chunk's sky and her final depth are only known
     * there); a refusal sends her to pick again.
     */
    private ChunkPos pickAnchorChunk() {
        var dimension = queen.level().dimension();
        var minimum = HiveLocationRegistry.INSTANCE.config().minimumHiveLocationDistanceChunks();
        var current = queen.chunkPosition();

        // If she can already found where she stands, she does - unless she was driven off this spot.
        if (SpreadZoneCheck.wouldAllow(queen, current) && clearsFleeZone(current)) {
            return clearFleeZone(current);
        }

        // Too close to a hive: aim for the nearest hive's minimum-spacing ring, the closest legal chunk that sits
        // exactly
        // `minimum` chunks from its centre, so she never digs further than she must.
        var nearest = nearestLocation(dimension, current);
        if (nearest != null) {
            var ringPick = nearestFoundableOnSpacingRing(nearest, current, minimum);
            if (ringPick != null && clearsFleeZone(ringPick)) {
                return clearFleeZone(ringPick);
            }
        }

        // Fallback: no hive to space from (or its ring is blocked). Crawl outward from her for the nearest foundable
        // chunk.
        var random = queen.getRandom();
        for (var radius = 1; radius <= MAX_ANCHOR_SEARCH_RADIUS_CHUNKS; radius++) {
            var ring = farEnoughChunksInRing(current, radius, dimension, minimum);
            ring.removeIf(candidate -> !clearsFleeZone(candidate));
            if (!ring.isEmpty()) {
                return clearFleeZone(ring.get(random.nextInt(ring.size())));
            }
        }

        // Boxed in even counting the no-go zone: she settles for what she can get, same as any daughter queen.
        return clearFleeZone(current);
    }

    /** True when no flight is pending, or when this chunk is far enough from whatever drove her off. */
    private boolean clearsFleeZone(ChunkPos candidate) {
        return fleeFromChunk == null
            || Math.max(Math.abs(candidate.x - fleeFromChunk.x), Math.abs(candidate.z - fleeFromChunk.z)) >= fleeClearanceChunks;
    }

    /** One anchor pick per flight: the no-go zone is consumed here so a later re-pick is an ordinary one. */
    private ChunkPos clearFleeZone(ChunkPos picked) {
        fleeFromChunk = null;
        fleeClearanceChunks = 0;
        return picked;
    }

    /** Nearest hive-location centre (Chebyshev, same-dimension) to {@code from}, or null if there are none. */
    private HiveLocation nearestLocation(ResourceKey<Level> dimension, ChunkPos from) {
        HiveLocation best = null;
        var bestDistance = Integer.MAX_VALUE;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (!location.dimension().equals(dimension)) {
                continue;
            }
            var locChunk = new ChunkPos(location.centerPos());
            var distance = Math.max(Math.abs(locChunk.x - from.x), Math.abs(locChunk.z - from.z));
            if (distance < bestDistance) {
                bestDistance = distance;
                best = location;
            }
        }
        return best;
    }

    /**
     * The foundable chunk on {@code hive}'s minimum-spacing ring (Chebyshev radius {@code minimum}) closest to
     * {@code toward}. Walks outward ring by ring if the ideal ring is blocked. Null if nothing up to the search cap
     * works.
     */
    private ChunkPos nearestFoundableOnSpacingRing(HiveLocation hive, ChunkPos toward, int minimum) {
        var centre = new ChunkPos(hive.centerPos());
        ChunkPos best = null;
        var bestToward = Integer.MAX_VALUE;
        for (var radius = minimum; radius <= MAX_ANCHOR_SEARCH_RADIUS_CHUNKS; radius++) {
            for (var dx = -radius; dx <= radius; dx++) {
                for (var dz = -radius; dz <= radius; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                        continue; // ring border only
                    }
                    var candidate = new ChunkPos(centre.x + dx, centre.z + dz);
                    if (!SpreadZoneCheck.wouldAllow(queen, candidate)) {
                        continue;
                    }
                    var distToward = Math.max(
                        Math.abs(candidate.x - toward.x),
                        Math.abs(candidate.z - toward.z)
                    );
                    if (distToward < bestToward) {
                        bestToward = distToward;
                        best = candidate;
                    }
                }
            }
            if (best != null) {
                return best; // closest ring with ANY foundable chunk wins; take the nearest chunk on it
            }
        }
        return null;
    }

    private List<ChunkPos> farEnoughChunksInRing(
        ChunkPos center,
        int radius,
        ResourceKey<Level> dimension,
        int minimum
    ) {
        var out = new ArrayList<ChunkPos>();
        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) != radius) {
                    continue; // border of the ring only
                }
                var candidate = new ChunkPos(center.x + dx, center.z + dz);
                if (SpreadZoneCheck.wouldAllow(queen, candidate)) {
                    out.add(candidate);
                }
            }
        }
        return out;
    }

    /**
     * Wakes an irradiated queen and moves a sleeping or digging one to the handoff, where every irradiated queen sits.
     */
    private void endFrontEndForIrradiation() {
        var oldPhase = phase;
        hibernationTicksRemaining = 0;
        hibernationActivity = HibernationActivity.ASLEEP;
        queen.isHibernating.set(false);
        if (oldPhase == QueenLifecyclePhase.HIBERNATION || oldPhase == QueenLifecyclePhase.LOCATION) {
            phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            Alien.LOGGER.info("Queen lifecycle: {} was irradiated during {} - front-end ended", queen.getUUID(), oldPhase);
        }
    }

    /** Ends HIBERNATION for good because she was captured - the same wake as the end of her sleep clock. */
    private void wakeFromCapture() {
        var wasAsleep = phase == QueenLifecyclePhase.HIBERNATION;
        hibernationTicksRemaining = 0;
        hibernationActivity = HibernationActivity.ASLEEP;
        queen.isHibernating.set(false);
        if (wasAsleep) {
            phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            Alien.LOGGER.info("Queen lifecycle: {} was captured in her sleep - woken, hibernation over", queen.getUUID());
        }
    }

    /**
     * The weighted founding depth every queen on foot digs to, rolled for this queen - shared with
     * {@code DaughterHiveSiting} so a convoy-delivered daughter is sited in the same band as a queen who dug there.
     *
     * @return a target Y in this dimension's founding band
     */
    public int rollFoundingTargetY() {
        return pickTargetY();
    }

    private int pickTargetY() {
        var random = queen.getRandom();
        var roll = random.nextInt(COMMON_WEIGHT + RARE_WEIGHT + VERY_RARE_WEIGHT);
        int rolled;
        if (roll < COMMON_WEIGHT) {
            rolled = randomBetween(random, COMMON_Y_MIN, COMMON_Y_MAX);
        } else if (roll < COMMON_WEIGHT + RARE_WEIGHT) {
            rolled = randomBetween(random, RARE_Y_MIN, RARE_Y_MAX);
        } else {
            rolled = randomBetween(random, VERY_RARE_Y_MIN, VERY_RARE_Y_MAX);
        }
        // The bands are overworld depths; remap the rolled Y into this dimension's own band, keeping the weighting.
        if (queen.level() instanceof ServerLevel bandLevel) {
            var profile = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.get(bandLevel);
            rolled = com.alien.common.gameplay.hive.dimension.DimensionHiveProfiles.remapFromOverworldBand(rolled, profile);

            // The band is a preference; the terrain decides. On a superflat world the rarer bands are open sky, so keep
            // the
            // anchor MIN_TERRAIN_COVER_BLOCKS under the WORLD_SURFACE heightmap (same choice as
            // SpreadZoneCheck.isTooShallow).
            var here = queen.blockPosition();
            var surface = bandLevel.getHeight(
                net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE,
                here.getX(),
                here.getZ()
            );
            var deepestAllowed = surface - MIN_TERRAIN_COVER_BLOCKS;
            // The terrain floor (HiveWorldHeight), not the build floor: same in a normal world, but keeps her out of
            // the void
            // under a height mod.
            var floor = com.alien.common.gameplay.hive.dimension.HiveWorldHeight.terrainBottom(bandLevel) + 1;

            rolled = deepestAllowed < floor ? floor : Math.max(floor, Math.min(rolled, deepestAllowed));
        }
        return rolled;
    }

    private static int randomBetween(RandomSource random, int minInclusive, int maxInclusive) {
        return minInclusive + random.nextInt(maxInclusive - minInclusive + 1);
    }

    /** Consecutive ticks she has been observed homeless. Transient: a reload simply restarts the count. */
    private int homelessTicks;

    /**
     * Grace before a homeless established queen is re-armed. Shorter than {@code settlementTicks} (200) so the re-arm
     * wins the race against her founding where she stands, while absorbing transient registry blips.
     */
    private static final int HOMELESS_REARM_GRACE_TICKS = 60;

    /** True once an established queen has held no live location for {@link #HOMELESS_REARM_GRACE_TICKS}. */
    private boolean shouldRearmAfterHiveLoss() {
        // A captive is not homeless, she is held. Digging while chained, inhibited or downed is never right.
        if (com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isHeld(queen)) {
            homelessTicks = 0;
            return false;
        }
        if (!queen.hasOvipositor() || ownsLiveLocation()) {
            homelessTicks = 0;
            return false;
        }
        homelessTicks++;
        return homelessTicks >= HOMELESS_REARM_GRACE_TICKS;
    }

    /**
     * Puts a queen who has lost her hive back at the start of founding: a fresh weighted-Y anchor and a dig. Her
     * eggsack is dropped first (it makes {@code isAlreadyEstablished()} true) and the settlement timer is forgotten, so
     * she doesn't arrive with it already run down. Public for a second caller: an empress taking a hive displaces its
     * queen, who then needs exactly this, build-free branch included.
     */
    public void rearmAfterHiveLoss() {
        homelessTicks = 0;
        Alien.LOGGER.info(
            "Queen lifecycle: {} has no hive left - dropping her eggsack and re-entering LOCATION to dig a new one",
            queen.getUUID()
        );
        // Build-free + found-where-placed: re-found on the spot. With no carving, LOCATION could never complete.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced() || foundsWhereStanding()) {
            queen.getOvipositorManager().abandonOvipositor();
            this.anchor = queen.blockPosition();
            this.phase = QueenLifecyclePhase.FOUNDING_HANDOFF;
            queen.isHibernating.set(false);
            Alien.LOGGER.info(
                "Queen lifecycle: {} lost her hive and re-founds in place (build-free) at {}",
                queen.getUUID(),
                anchor
            );
            return;
        }

        queen.getOvipositorManager().abandonOvipositor();
        com.alien.common.gameplay.hive.lifecycle.QueenSettlementDetector.forget(queen.getUUID());
        this.anchor = null;
        restartLocationPhase();
    }

    /** A registered, living location naming her as founder. The same test {@code isAlreadyEstablished} uses. */
    private boolean ownsLiveLocation() {
        var dimension = queen.level().dimension();
        var founderId = queen.getUUID();
        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(founderId)) {
            if (location.isAlive() && founderId.equals(location.founderId()) && location.dimension().equals(dimension)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the queen is already past the front-end: she has an ovipositor, or she is the founder of any live
     * location in her dimension. Resolved by founder UUID across the registry, mirroring {@code FoundingMoveSensors}.
     */
    private boolean isAlreadyEstablished() {
        if (queen.hasOvipositor()) {
            return true;
        }

        var dimension = queen.level().dimension();
        var founderId = queen.getUUID();

        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(founderId)) {
            if (location.isAlive() && founderId.equals(location.founderId()) && location.dimension().equals(dimension)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(PHASE_TAG)) {
            this.phase = QueenLifecyclePhase.byNameOrDefault(
                compoundTag.getString(PHASE_TAG),
                QueenLifecyclePhase.DEVELOPING
            );
        } else if (compoundTag.contains("id")) {
            // No phase tag in a tag read from disk means a pre-lifecycle save (the original mod or avp_alien 0.1.4 and
            // earlier); every 0.2.x queen writes it. A molt's copied tag has no "id" and no phase either, and is not
            // legacy. This flag is the only signal, since the phase defaults to DEVELOPING either way.
            queen.markLoadedWithoutLifecycleState();
        }

        if (compoundTag.contains(DEVELOPING_TICKS_REMAINING_TAG)) {
            this.developingTicksRemaining = compoundTag.getInt(DEVELOPING_TICKS_REMAINING_TAG);
        }

        this.anchor = compoundTag.contains(ANCHOR_TAG) ? BlockPos.of(compoundTag.getLong(ANCHOR_TAG)) : null;

        if (compoundTag.contains(HIBERNATION_TICKS_REMAINING_TAG)) {
            this.hibernationTicksRemaining = compoundTag.getInt(HIBERNATION_TICKS_REMAINING_TAG);
        }

        this.wildSpawned = compoundTag.getBoolean(WILD_SPAWNED_TAG);
        this.raisedByHive = compoundTag.getBoolean(RAISED_BY_HIVE_TAG);
        this.forcedEmpressPending = compoundTag.getBoolean(FORCED_EMPRESS_TAG);
        this.buildFreeSitePending = compoundTag.getBoolean(BUILD_FREE_SITE_PENDING_TAG);
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putString(PHASE_TAG, phase.name());
        compoundTag.putInt(DEVELOPING_TICKS_REMAINING_TAG, developingTicksRemaining);
        compoundTag.putInt(HIBERNATION_TICKS_REMAINING_TAG, hibernationTicksRemaining);
        compoundTag.putBoolean(WILD_SPAWNED_TAG, wildSpawned);
        compoundTag.putBoolean(RAISED_BY_HIVE_TAG, raisedByHive);
        compoundTag.putBoolean(FORCED_EMPRESS_TAG, forcedEmpressPending);
        compoundTag.putBoolean(BUILD_FREE_SITE_PENDING_TAG, buildFreeSitePending);
        if (anchor != null) {
            compoundTag.putLong(ANCHOR_TAG, anchor.asLong());
        }
    }
}
