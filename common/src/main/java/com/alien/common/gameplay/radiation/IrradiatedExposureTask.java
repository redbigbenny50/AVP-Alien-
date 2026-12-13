package com.alien.common.gameplay.radiation;

import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.init.item.block.AlienBlockItems;
import com.alien.common.registry.tag.AlienBlockTags;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_human.RadiationCompat;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.ChunkPos;

import java.util.Map;

/**
 * Doses players near irradiated hive material once a second: inside an irradiated hive's slab, standing in or on
 * irradiated resin or chitin (stacks with the slab), and per irradiated item carried in the main inventory or off hand.
 * Trophies, head shields and armour are inert; the irradiated chitin armour is the protection. The slab test is a
 * chunk-map lookup.
 */
public final class IrradiatedExposureTask {

    /** Once a second. A dose is a slow pressure, not a per-tick drip. */
    private static final int INTERVAL_TICKS = 20;

    /** Per second inside the hive's slab. At 3600 exposure per sickness level that is six minutes to the first rung. */
    private static final int SLAB_EXPOSURE_PER_SECOND = 10;

    /** Per second, standing in or on the strain's own resin or chitin. Stacks with the slab. */
    private static final int CONTACT_EXPOSURE_PER_SECOND = 10;

    /** Per second, per loose piece carried. A stack of 64 is about a minute to the first rung. */
    private static final int EXPOSURE_PER_CARRIED_PIECE = 1;

    /** Ticks of sickness per point of exposure, for the fallback effect. */
    private static final int FALLBACK_TICKS_PER_EXPOSURE = 4;

    /** However long you linger, the fallback effect tops out here rather than stacking to an unsurvivable timer. */
    private static final int FALLBACK_MAX_DURATION_TICKS = 20 * 60 * 5;

    /** The jelly block is nine raw jellies pressed together, so it doses as nine. */
    private static final int PIECES_PER_JELLY_BLOCK = 9;

    /** Resin and chitin blocks are made from four items, so they weigh four. */
    private static final int PIECES_PER_BUILDING_BLOCK = 4;

    private static long tickCounter;

    /**
     * avp_human's exposure decay with no source marked: 2 a tick (MixinLivingEntity_RadiationDamage), so 40 a second.
     */
    private static final int AVP_HUMAN_DECAY_PER_SECOND = 2 * 20;

    /** avp_human's radiation suit tag, by name (avp_alien adds its irradiated chitin set to it). */
    private static final net.minecraft.tags.TagKey<net.minecraft.world.item.Item> RADIATION_SUIT_TAG =
        net.minecraft.tags.TagKey.create(
            net.minecraft.core.registries.Registries.ITEM,
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("avp_human", "radiation_resistant_armors")
        );

    private IrradiatedExposureTask() {
        throw new UnsupportedOperationException();
    }

    public static void tick(MinecraftServer server) {
        if (++tickCounter % INTERVAL_TICKS != 0) {
            return;
        }

        for (var level : server.getAllLevels()) {
            for (var player : level.players()) {
                doseIfExposed(level, player);
            }
        }
    }

    private static void doseIfExposed(ServerLevel level, ServerPlayer player) {
        // Creative, spectator and a full suit take no dose, so they count as out of the zone: the built-up fallback
        // sickness gets the same cut, rather than hitting at the peak rate for as long as the suit stays on.
        if (player.isCreative() || player.isSpectator()) {
            clearOfZone(player);
            return;
        }

        // A full radiation-resistant suit (the irradiated chitin set, or anything in that tag) is the protection, on
        // both paths. avp_human's own check was skipped by the dose call used here, and the fallback had none.
        if (
            com.blib.api.common.entity.v1.BLibEntityPredicates.hasFullArmorSetMatching(
                player,
                stack -> stack.is(RADIATION_SUIT_TAG)
            )
        ) {
            clearOfZone(player);
            return;
        }

        var exposure = slabExposure(level, player) + contactExposure(level, player) + carriedExposure(player);
        if (exposure <= 0) {
            clearOfZone(player);
            return;
        }

        // RadiationCompat.addExposure does nothing without AVP: Human, so the fallback effect is needed for avp_alien
        // alone.
        // avp_human sheds AVP_HUMAN_DECAY_PER_SECOND each second nothing marks a source, which this once-a-second dose
        // doesn't: the dose covers that decay first, so exposure really climbs by `exposure` a second. Without it, the
        // decay wiped every dose and an irradiated hive did nothing.
        if (AVPHuman.MOD.isLoaded()) {
            RadiationCompat.addExposure(player, exposure + AVP_HUMAN_DECAY_PER_SECOND);
            return;
        }

        applyFallbackSickness(player, exposure);
    }

    /**
     * Our own sickness effect for servers without AVP: Human. Accumulated exposure becomes effect duration, so staying
     * in the hot zone keeps pushing the timer out.
     */
    private static void applyFallbackSickness(ServerPlayer player, int exposure) {
        var existing = player.getEffect(AlienMobEffects.getRadiationSicknessHolder());
        var added = Math.max(1, exposure * FALLBACK_TICKS_PER_EXPOSURE);
        var duration = Math.min(
            FALLBACK_MAX_DURATION_TICKS,
            (existing == null ? 0 : existing.getDuration()) + added
        );

        player.addEffect(new MobEffectInstance(AlienMobEffects.getRadiationSicknessHolder(), duration, 0));
    }

    /** Server stop: restart the interval count. */
    public static void clear() {
        tickCounter = 0;
    }

    /** Not being dosed this second. Only the fallback effect needs the cut; avp_human decays its own exposure. */
    private static void clearOfZone(ServerPlayer player) {
        if (!AVPHuman.MOD.isLoaded()) {
            endPeakOnceClear(player);
        }
    }

    /**
     * Out of the zone, a fallback sickness drops straight onto its falling-off curve. The time built up while dosed
     * only keeps the peak-rate hits going while the player stays; left as it was, it hit at the peak rate for minutes
     * after they left, enough to kill. Every other source (a bite, raw jelly, a detonation) gives exactly the curve's
     * length, so only zone dosing ever runs past it, and the effect's own saved duration is enough to spot it: the cut
     * still happens after a relog or a restart.
     */
    private static void endPeakOnceClear(ServerPlayer player) {
        var holder = AlienMobEffects.getRadiationSicknessHolder();
        var existing = player.getEffect(holder);
        var curve = com.alien.common.gameplay.effect.RadiationSicknessStatusEffect.curveTicks() - 1;

        if (existing == null || existing.getDuration() <= curve) {
            return;
        }

        player.removeEffect(holder);
        player.addEffect(
            new MobEffectInstance(holder, curve, existing.getAmplifier(), existing.isAmbient(), existing.isVisible(), existing.showIcon())
        );
    }

    /** A chunk-map lookup, not a scan: the registry already indexes locations by chunk. */
    private static int slabExposure(ServerLevel level, ServerPlayer player) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(player.blockPosition()));

        if (location == null || !location.isAlive() || location.lineageVariantOrNull() != AlienVariant.IRRADIATED) {
            return 0;
        }

        return location.withinSlab(player.blockPosition().getY()) ? SLAB_EXPOSURE_PER_SECOND : 0;
    }

    /** Feet block and the one below it, so both standing on resin and wading through it count. */
    private static int contactExposure(ServerLevel level, ServerPlayer player) {
        var feet = player.blockPosition();

        return isIrradiatedMaterial(level, feet) || isIrradiatedMaterial(level, feet.below())
            ? CONTACT_EXPOSURE_PER_SECOND
            : 0;
    }

    private static boolean isIrradiatedMaterial(ServerLevel level, BlockPos pos) {
        var state = level.getBlockState(pos);
        return state.is(AlienBlockTags.IRRADIATED_RESIN) || state.is(AlienBlockTags.IRRADIATED_CHITIN);
    }

    /** Counted by piece, so hoarding is what hurts rather than possession. */
    private static int carriedExposure(ServerPlayer player) {
        var pieces = 0;

        for (var stack : player.getInventory().items) {
            pieces += stack.getCount() * weightOf(stack.getItem());
        }

        // The off hand carries too. Armour slots stay inert (see the class doc).
        for (var stack : player.getInventory().offhand) {
            pieces += stack.getCount() * weightOf(stack.getItem());
        }

        return pieces * EXPOSURE_PER_CARRIED_PIECE;
    }

    /**
     * How many loose pieces an item is worth, or zero if inert. Building blocks are resolved by block tag, so new
     * irradiated resin and chitin variants are covered automatically.
     */
    private static int weightOf(Item item) {
        var loose = CARRIED_WEIGHTS.get(item);
        if (loose != null) {
            return loose;
        }

        if (item instanceof net.minecraft.world.item.BlockItem blockItem) {
            var block = blockItem.getBlock().defaultBlockState();
            if (block.is(AlienBlockTags.IRRADIATED_RESIN) || block.is(AlienBlockTags.IRRADIATED_CHITIN)) {
                return PIECES_PER_BUILDING_BLOCK;
            }
        }

        return 0;
    }

    /** The loose material; building blocks are handled by tag in {@link #weightOf}. Anything else is inert. */
    private static final Map<Item, Integer> CARRIED_WEIGHTS = Map.of(
        AlienItems.IRRADIATED_CHITIN.get(),
        1,
        AlienItems.PLATED_IRRADIATED_CHITIN.get(),
        1,
        AlienItems.IRRADIATED_RESIN_BALL.get(),
        1,
        AlienItems.RAW_IRRADIATED_JELLY.get(),
        1,
        AlienBlockItems.IRRADIATED_JELLY_BLOCK.get(),
        PIECES_PER_JELLY_BLOCK
    );
}
