package com.alien.common.gameplay.item;

import com.alien.common.data.AlienAdvancements;
import com.alien.common.registry.init.AlienMobEffects;
import com.blib.api.common.advancement.v1.BLibAdvancement;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Shared rules for eating raw hive jelly. Every dose gives Jelly Sickness I; doses inside a shared sixty-second window
 * (both jellies) climb a rung, up to III, which can't kill. The rung is tracked here, not read off the effect, because
 * rung I wears off long before the window closes. Kept in memory only.
 */
public final class JellyConsumption {

    /** Eat a second jelly inside this window and the sickness ratchets one rung. */
    public static final int SHARED_WINDOW_TICKS = 20 * 60;

    /** Buff duration for both jellies. */
    public static final int BUFF_DURATION_TICKS = 20 * 30;

    /** Amplifier 1 reads as "II" in the HUD. */
    public static final int BUFF_AMPLIFIER = 1;

    /** Hunger icons the jelly costs: it is a stimulant, not a meal. */
    public static final int HUNGER_ICONS_COST = 3;

    /** Two food points per icon on the HUD. */
    private static final int FOOD_POINTS_PER_ICON = 2;

    /** Jelly Sickness durations for rungs I, II and III, matching the Growth Suppression potion's ladder. */
    private static final int[] SICKNESS_DURATION_TICKS = { 200, 240, 300 };

    /** Rung III. {@code JellySicknessStatusEffect} amplifier 3 is the lethal tier and is never reached from eating. */
    private static final int MAX_SICKNESS_AMPLIFIER = 2;

    /** Player UUID to their last dose. Server side only, never persisted. */
    private static final Map<UUID, Dose> LAST_DOSE = new HashMap<>();

    /**
     * When a player's last jelly went down, and which rung of Jelly Sickness it landed on.
     *
     * @param tick game time of that dose
     * @param rung amplifier used, 0-based: 0 is Jelly Sickness I
     */
    private record Dose(
        long tick,
        int rung
    ) {}

    private JellyConsumption() {}

    /** Forgets every dose when the server stops, so sickness never carries into another world. */
    public static void clear() {
        LAST_DOSE.clear();
    }

    /**
     * Runs the shared half of eating a jelly: the hunger cost, then the sickness ratchet. The caller applies its own
     * buffs and advancement.
     */
    public static void consume(LivingEntity eater) {
        if (!(eater instanceof Player player) || player.level().isClientSide) {
            return;
        }

        applyHungerCost(player);

        var now = player.level().getGameTime();
        var previous = LAST_DOSE.get(player.getUUID());
        // A dose from a later game time came from another world, so it doesn't count.
        var withinWindow = previous != null && now >= previous.tick() && now - previous.tick() <= SHARED_WINDOW_TICKS;

        // Every dose lands at least on rung I; only a dose inside the window climbs.
        var rung = withinWindow ? Math.min(previous.rung() + 1, MAX_SICKNESS_AMPLIFIER) : 0;

        LAST_DOSE.put(player.getUUID(), new Dose(now, rung));
        pruneStaleEntries(now);

        player.addEffect(
            new MobEffectInstance(AlienMobEffects.getJellySicknessHolder(), SICKNESS_DURATION_TICKS[rung], rung)
        );
    }

    private static void applyHungerCost(Player player) {
        var foodData = player.getFoodData();
        var cost = HUNGER_ICONS_COST * FOOD_POINTS_PER_ICON;

        foodData.setFoodLevel(Math.max(0, foodData.getFoodLevel() - cost));
        foodData.setSaturation(Math.max(0.0F, foodData.getSaturationLevel() - cost));
    }

    /** Drops entries whose window has long closed, so the map stays small. */
    private static void pruneStaleEntries(long now) {
        LAST_DOSE.entrySet().removeIf(entry -> now < entry.getValue().tick() || now - entry.getValue().tick() > SHARED_WINDOW_TICKS * 2L);
    }

    /** Every edible jelly. The set advancement checks against this, so a new jelly is added here and nowhere else. */
    private static final List<BLibAdvancement> EVERY_JELLY_ADVANCEMENT = List.of(
        AlienAdvancements.EAT_RAW_ROYAL_JELLY,
        AlienAdvancements.EAT_RAW_SCOURGE_JELLY,
        AlienAdvancements.EAT_RAW_IRRADIATED_JELLY,
        AlienAdvancements.EAT_POISON_JELLY
    );

    /**
     * Grants a jelly's own advancement, then the set advancement if that was the last one missing. Checks real
     * advancement progress, so no separate tally is needed.
     */
    public static void grantJellyAdvancement(ServerPlayer serverPlayer, BLibAdvancement advancement) {
        advancement.grant(serverPlayer);

        for (var jellyAdvancement : EVERY_JELLY_ADVANCEMENT) {
            // A jelly whose advancement is not loaded (irradiated jelly without avp_human) is not asked for, so the
            // set can still be finished in that pack. The jelly itself can still be eaten there; only its
            // advancement is missing.
            if (jellyAdvancement.getHolder(serverPlayer) != null && !jellyAdvancement.isGranted(serverPlayer)) {
                return;
            }
        }

        AlienAdvancements.EAT_EVERY_JELLY.grant(serverPlayer);
    }

    /** For the item classes: the eater as a server player, or null. */
    public static ServerPlayer serverPlayerOrNull(LivingEntity eater) {
        return eater instanceof ServerPlayer serverPlayer ? serverPlayer : null;
    }
}
