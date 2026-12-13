package com.alien.common.registry.init;

import com.alien.Alien;
import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.ovomorph.Ovomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonSourceForm;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.model.alien.variant.AlienVariant;
import com.blib.api.common.data_sync.v1.model.DataSyncKey;
import com.blib.api.common.registry.v1.BLibBuiltInRegistries;
import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.registry.v1.BLibRegistry;
import com.just.codec.stream.impl.StreamCodecs;
import com.mojang.serialization.Codec;

import java.util.function.Function;

public class AlienDataSyncKeys {

    private static final BLibRegistry<DataSyncKey<?>> REGISTRY = Alien.MOD.registries().create(BLibBuiltInRegistries.DATA_SYNC_KEYS);

    public static final BLibHolder<DataSyncKey<Integer>> ACID_MULTIPLIER = create(
        "acid_multiplier",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("Multiplier", Codec.INT)
            .build(1)
    );

    public static final BLibHolder<DataSyncKey<Integer>> ACID_TICK_COUNT_FOR_MULTIPLIER = create(
        "acid_tick_count_for_multiplier",
        builder -> builder.persistent("TickCountForMultiplier", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> ADOLESCENT_HAS_DORSAL_TUBES = create(
        "adolescent_has_dorsal_tubes",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(true)
    );

    public static final BLibHolder<DataSyncKey<Float>> ALIEN_MOLT_ALPHA = create(
        "alien_molt_alpha",
        builder -> builder.networkSynchronized(StreamCodecs.FLOAT)
            .build(0F)
    );

    /**
     * The host blood a chestburster is born covered in: 0xAARRGGBB, where A = 0xFF marks glowing blood (yautja) and A =
     * 0x01 ordinary; 0 = none. Set once at birth. See Alien.setBirthBlood.
     */
    public static final BLibHolder<DataSyncKey<Integer>> ALIEN_BIRTH_BLOOD = create(
        "alien_birth_blood",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("avpBirthBlood", Codec.INT)
            .build(0)
    );

    /** Ticks of that blood left before it has all dried and faded (counts down, synced once a second). */
    public static final BLibHolder<DataSyncKey<Integer>> ALIEN_BIRTH_BLOOD_TICKS = create(
        "alien_birth_blood_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("avpBirthBloodTicks", Codec.INT)
            .build(0)
    );

    /** Asleep in a resonator's field (the client draws the side-on molt pose). Not saved: wakes on load. */
    public static final BLibHolder<DataSyncKey<Boolean>> ALIEN_RESONANCE_ASLEEP = create(
        "alien_resonance_asleep",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /**
     * Born of an irradiated host: grows into a boiler instead of a drone/runner. Saved and not transition-blacklisted,
     * so it lasts to the transition that reads it. Networked so the chestburster can show it.
     */
    public static final BLibHolder<DataSyncKey<Boolean>> ALIEN_IS_BOILER_DESTINED = create(
        "alien_is_boiler_destined",
        // Also sent to clients: a boiler-destined chestburster wears the boiler texture.
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("avpBoilerDestined", Codec.BOOL)
            .build(false)
    );

    /**
     * Withered mark: wither-immune, black smoke aura, attacks inflict wither. Saved and not in
     * {@code GrowthManager.TRANSITION_NBT_KEY_BLACKLIST}, so it rides every growth transition.
     */
    public static final BLibHolder<DataSyncKey<Boolean>> ALIEN_IS_WITHERED = create(
        "alien_is_withered",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("avpWithered", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> ALIEN_IS_POISONED = create(
        "alien_is_poisoned",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isPoisoned", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> ALIEN_IS_MOVING_QUICKLY = create(
        "alien_is_moving_quickly",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Integer>> OVOMORPH_DESIRE_TO_HATCH = create(
        "ovomorph_desire_to_hatch",
        builder -> builder.persistent("desireToHatch", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Integer>> OVOMORPH_HATCH_DURATION_IN_TICKS = create(
        "ovomorph_hatch_duration_in_ticks",
        builder -> builder.persistent("hatchDurationInTicks", Codec.INT)
            .build(-1)
    );

    public static final BLibHolder<DataSyncKey<Byte>> OVOMORPH_HATCH_STATE = create(
        "ovomorph_hatch_state",
        builder -> builder.networkSynchronized(StreamCodecs.BYTE)
            .persistent("hatchState", Codec.BYTE)
            .build((byte) Ovomorph.DEFAULT_HATCH_STATE.getId())
    );

    public static final BLibHolder<DataSyncKey<Boolean>> OVOMORPH_IS_ROOTED = create(
        "ovomorph_is_rooted",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isRooted", Codec.BOOL)
            .build(true)
    );

    /**
     * How many ticks into its cocoon a chestburster is, or -1 when it is not cocooning ({@code ChestbursterCocoon}).
     * Not persistent: the cocoon manager saves the real count and the server re-sends it from that.
     */
    public static final BLibHolder<DataSyncKey<Integer>> CHESTBURSTER_COCOON_TICKS = create(
        "chestburster_cocoon_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.VAR_INT)
            .build(-1)
    );

    /**
     * What an egg is tied shut with: 0 nothing, 1 a lead, 2 avp_human's titanium capture cord. Synced for the strap
     * overlay; saved so a tied egg stays tied.
     */
    public static final BLibHolder<DataSyncKey<Byte>> OVOMORPH_TIE = create(
        "ovomorph_tie",
        builder -> builder.networkSynchronized(StreamCodecs.BYTE)
            .persistent("tiedWith", Codec.BYTE)
            .build((byte) 0)
    );

    public static final BLibHolder<DataSyncKey<Byte>> OVOMORPH_MAXIMUM_SPAWN_COUNT = create(
        "ovomorph_maximum_spawn_count",
        builder -> builder.networkSynchronized(StreamCodecs.BYTE)
            .persistent("maximumSpawnCount", Codec.BYTE)
            .build((byte) 1)
    );

    public static final BLibHolder<DataSyncKey<Integer>> OVOMORPH_REMAINING_SPAWN_DELAY_IN_TICKS = create(
        "ovomorph_remaining_spawn_delay_in_ticks",
        builder -> builder.persistent("remainingSpawnDelayInTicks", Codec.INT)
            .build(-1)
    );

    public static final BLibHolder<DataSyncKey<Integer>> OVOMORPH_SPAWN_COUNT = create(
        "ovomorph_spawn_count",
        builder -> builder.persistent("spawnCount", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> FACEHUGGER_IS_LUNGING = create(
        "facehugger_is_lunging",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> PARASITE_IS_FERTILE = create(
        "parasite_is_fertile",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isFertile", Codec.BOOL)
            .build(true)
    );

    public static final BLibHolder<DataSyncKey<Integer>> PARASITE_TICKS_ATTACHED_TO_HOST = create(
        "parasite_ticks_attached_to_host",
        builder -> builder.persistent("ticksAttachedToHost", Codec.INT)
            .build(0)
    );

    /**
     * The server's own record of a parasite's attachment: the host's entity id, or -1 when detached. Not saved (entity
     * ids are per session); clients self-heal stale passenger lists from it in {@code Parasite.tick}.
     */
    public static final BLibHolder<DataSyncKey<Integer>> PARASITE_ATTACHED_HOST_ID = create(
        "parasite_attached_host_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(-1)
    );

    public static final BLibHolder<DataSyncKey<Integer>> QUEEN_BIND_CHAIN_COUNT = create(
        "queen_bind_chain_count",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    /**
     * How far a xenomorph's attempt to revive a downed royal is, 0 to 1. Networked but not saved: a rescuer that
     * unloads mid-channel comes back doing nothing.
     */
    public static final BLibHolder<DataSyncKey<Float>> RESCUE_CHANNEL_PROGRESS = create(
        "rescue_channel_progress",
        builder -> builder.networkSynchronized(StreamCodecs.FLOAT).build(0.0F)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_HAS_INHIBITOR = create(
        "queen_has_inhibitor",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("hasInhibitor", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_IS_INCAPACITATED = create(
        "queen_is_incapacitated",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isIncapacitated", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_IS_TRACKED = create(
        "queen_is_tracked",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isTracked", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Integer>> XENOMORPH_ATTACK_DURATION_IN_TICKS = create(
        "xenomorph_attack_duration_in_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Integer>> XENOMORPH_ATTACK_ID = create(
        "xenomorph_attack_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Integer>> XENOMORPH_ATTACK_STARTED_AT_GAME_TIME = create(
        "xenomorph_attack_started_at_game_time",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> CHRYSALIS_IS_ROLLING = create(
        "chrysalis_is_rolling",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Float>> CHRYSALIS_ROLL_YAW = create(
        "chrysalis_roll_yaw",
        builder -> builder.networkSynchronized(StreamCodecs.FLOAT)
            .build(0F)
    );

    public static final BLibHolder<DataSyncKey<Integer>> CHRYSALIS_ROLL_COOLDOWN_TICKS = create(
        "chrysalis_roll_cooldown_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("rollCooldownTicks", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> CHRYSALIS_ROLL_WAS_SMASHED = create(
        "chrysalis_roll_was_smashed",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /** The razor claw dodge buff: ticks remaining. Networked (the animator gates the flurry on it) and saved. */
    public static final BLibHolder<DataSyncKey<Integer>> RAZOR_CLAW_DODGE_BUFF_TICKS = create(
        "razor_claw_dodge_buff_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("dodgeBuffTicks", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Integer>> RAZOR_CLAW_DODGE_COOLDOWN_TICKS = create(
        "razor_claw_dodge_cooldown_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("dodgeCooldownTicks", Codec.INT)
            .build(0)
    );

    /** Bumped on every dodge so the animator can edge-detect and play the clip once. */
    public static final BLibHolder<DataSyncKey<Integer>> RAZOR_CLAW_DODGE_ID = create(
        "razor_claw_dodge_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    /** The empress's scream. Her own keys: she is not a Queen subclass and shares no state. */
    public static final BLibHolder<DataSyncKey<Integer>> EMPRESS_SCREAM_COOLDOWN_TICKS = create(
        "empress_scream_cooldown_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("screamCooldownTicks", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> EMPRESS_SCREAMED_AT_FIRST_THRESHOLD = create(
        "empress_screamed_at_first_threshold",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("screamedAtFirstThreshold", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> EMPRESS_SCREAMED_AT_SECOND_THRESHOLD = create(
        "empress_screamed_at_second_threshold",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("screamedAtSecondThreshold", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Integer>> EMPRESS_SCREAM_ID = create(
        "empress_scream_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT).build(0)
    );

    /** The queen's scream: cooldown and the two threshold latches. Saved so a reload can't re-trigger it. */
    public static final BLibHolder<DataSyncKey<Integer>> QUEEN_SCREAM_COOLDOWN_TICKS = create(
        "queen_scream_cooldown_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("screamCooldownTicks", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_SCREAMED_AT_FIRST_THRESHOLD = create(
        "queen_screamed_at_first_threshold",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("screamedAtFirstThreshold", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_SCREAMED_AT_SECOND_THRESHOLD = create(
        "queen_screamed_at_second_threshold",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("screamedAtSecondThreshold", Codec.BOOL)
            .build(false)
    );

    /** Bumped on every scream so the animator can edge-detect and play the clip once. */
    public static final BLibHolder<DataSyncKey<Integer>> QUEEN_SCREAM_ID = create(
        "queen_scream_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT).build(0)
    );

    /** The defensive curl. Networked for the animator, saved so it survives a reload. */
    public static final BLibHolder<DataSyncKey<Boolean>> CHRYSALIS_IS_DEFENDING = create(
        "chrysalis_is_defending",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .persistent("isDefending", Codec.BOOL)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Integer>> CHRYSALIS_DEFENSE_TICKS_REMAINING = create(
        "chrysalis_defense_ticks_remaining",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("defenseTicksRemaining", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Integer>> CHRYSALIS_DEFENSE_COOLDOWN_TICKS = create(
        "chrysalis_defense_cooldown_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("defenseCooldownTicks", Codec.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> CHRYSALIS_IS_STUNNED = create(
        "chrysalis_is_stunned",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Integer>> CHRYSALIS_STUN_DURATION_TICKS = create(
        "chrysalis_stun_duration_ticks",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<AttackType>> ATTACK_TYPE = create(
        "attack_type",
        builder -> builder.networkSynchronized(AttackType.CODEC)
            .build(AttackType.NONE)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> XENOMORPH_IS_LUNGING = create(
        "xenomorph_is_lunging",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /**
     * The spitter's posture: true = on all fours. Synced because both sides need it: the client picks clips from it and
     * the server replays the same attack clip to place limb hitboxes. Not saved; it re-derives within a tick or two.
     */
    public static final BLibHolder<DataSyncKey<Boolean>> SPITTER_IS_QUAD_POSTURE = create(
        "spitter_is_quad_posture",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /**
     * Entity id of what a spitter aims at while holding a wall or ceiling, or -1. Only its head turns, and mob targets
     * aren't sent to clients, so this tells SpitterAnimator where to look. Not saved; set again the next tick it aims.
     */
    public static final BLibHolder<DataSyncKey<Integer>> SPITTER_SURFACE_AIM_TARGET_ID = create(
        "spitter_surface_aim_target_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(-1)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> XENOMORPH_IS_HIBERNATING = create(
        "xenomorph_is_hibernating",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> XENOMORPH_IS_DIGGING = create(
        "xenomorph_is_digging",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /**
     * True while the queen carves her founding chamber. Synced, not saved (the carve site re-derives it). QueenAnimator
     * plays the digStandStart / standDigging / digStandStop clips off its edges.
     */
    public static final BLibHolder<DataSyncKey<Boolean>> QUEEN_IS_STAND_DIGGING = create(
        "queen_is_stand_digging",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    /**
     * Carve-crew dig gait: 0 = not on a crew, 1 = digger, 2 = placer. Synced, not saved (crews are re-sourced after a
     * reload). DroneAnimator folds it into locomotion.
     */
    public static final BLibHolder<DataSyncKey<Integer>> DRONE_CARVE_DIG_MODE = create(
        "drone_carve_dig_mode",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    /** Runner counterpart of {@link #DRONE_CARVE_DIG_MODE} - runners crew the same digs, placements and repairs. */
    public static final BLibHolder<DataSyncKey<Integer>> RUNNER_CARVE_DIG_MODE = create(
        "runner_carve_dig_mode",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    public static final BLibHolder<DataSyncKey<Boolean>> XENOMORPH_IS_CRAWLING = create(
        "xenomorph_is_crawling",
        builder -> builder.networkSynchronized(StreamCodecs.BOOLEAN)
            .build(false)
    );

    public static final BLibHolder<DataSyncKey<CocoonState>> XENOMORPH_COCOON_STATE = create(
        "xenomorph_cocoon_state",
        builder -> builder.networkSynchronized(CocoonState.STREAM_CODEC)
            .build(CocoonState.NONE)
    );

    public static final BLibHolder<DataSyncKey<CocoonSourceForm>> XENOMORPH_COCOON_SOURCE_FORM = create(
        "xenomorph_cocoon_source_form",
        builder -> builder.networkSynchronized(CocoonSourceForm.STREAM_CODEC)
            .build(CocoonSourceForm.NONE)
    );

    /**
     * The registry path of the form a molt will produce ("nether_spitter"), or "" when none. The target type itself is
     * server-only, and the client picks the adolescent's molt clip from it. Synced, not saved (the cocoon's own NBT
     * restores it).
     */
    public static final BLibHolder<DataSyncKey<String>> XENOMORPH_COCOON_TARGET_PATH = create(
        "xenomorph_cocoon_target_path",
        builder -> builder.networkSynchronized(StreamCodecs.STRING_UTF8)
            .build("")
    );

    public static final BLibHolder<DataSyncKey<Integer>> XENOMORPH_COCOON_ANIMATION_ID = create(
        "xenomorph_cocoon_animation_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .build(0)
    );

    /**
     * The strain of the royal an eggsack grew from, as an {@link AlienVariant} id. There is one ovipositor type for all
     * strains, and an abandoned sack has no queen to read the strain from. Synced for the client texture and saved so
     * an abandoned sack keeps it after a reload.
     */
    public static final BLibHolder<DataSyncKey<Integer>> OVIPOSITOR_ROYAL_VARIANT_ID = create(
        "ovipositor_royal_variant_id",
        builder -> builder.networkSynchronized(StreamCodecs.INT)
            .persistent("RoyalVariantId", Codec.INT)
            .build(AlienVariant.NORMAL.getId())
    );

    private static <T> BLibHolder<DataSyncKey<T>> create(String path, Function<DataSyncKey.Builder<T>, DataSyncKey<T>> factory) {
        var resourceLocation = AlienResources.location(path);
        return REGISTRY.createHolder(path, () -> factory.apply(new DataSyncKey.Builder<>(resourceLocation)));
    }

    public static void initialize() {
        REGISTRY.registerAll();
    }
}
