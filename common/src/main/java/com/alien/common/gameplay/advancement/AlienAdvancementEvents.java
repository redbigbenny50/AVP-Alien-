package com.alien.common.gameplay.advancement;

import com.alien.Alien;
import com.alien.common.data.AlienAdvancements;
import com.alien.compatibility.avp_human.AVPHuman;
import com.blib.api.common.advancement.v1.BLibAdvancement;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.server.level.ServerPlayer;

public final class AlienAdvancementEvents {

    private static final BLibAdvancement[] VARIANT_XENOCIDE_ADVANCEMENTS = {
        AlienAdvancements.KILL_ALL_NORMAL_ALIENS,
        AlienAdvancements.KILL_ALL_ABERRANT_ALIENS,
        AlienAdvancements.KILL_ALL_NETHER_ALIENS,
        AlienAdvancements.KILL_ALL_IRRADIATED_ALIENS
    };

    public static void initialize() {
        Alien.MOD.events().onPlayerAdvancementAward().register(AlienAdvancementEvents::grantXenocideIfComplete);
    }

    private static void grantXenocideIfComplete(
        ServerPlayer player,
        AdvancementHolder advancementHolder,
        String criterionKey
    ) {
        if (AlienAdvancements.KILL_ALL_ALIENS.isGranted(player)) {
            return;
        }

        for (var advancement : VARIANT_XENOCIDE_ADVANCEMENTS) {
            if (!isRequiredVariantXenocideAdvancement(advancement)) {
                continue;
            }

            if (!advancement.isGranted(player)) {
                return;
            }
        }

        AlienAdvancements.KILL_ALL_ALIENS.grant(player);
    }

    /**
     * On join, without avp_predator: the predalien kills in the xenocide advancements are ticked off, since predaliens
     * never spawn without it. With it installed they are asked for as normal.
     */
    public static void onPlayerJoin(ServerPlayer player) {
        if (com.alien.compatibility.avp_predator.AVPPredator.MOD.isLoaded()) {
            return;
        }

        for (var advancement : VARIANT_XENOCIDE_ADVANCEMENTS) {
            var holder = advancement.getHolder(player);

            if (holder == null) {
                continue;
            }

            var progress = player.getAdvancements().getOrStartProgress(holder);

            if (progress.isDone()) {
                continue;
            }

            for (var criterion : progress.getRemainingCriteria()) {
                if (criterion.contains("predalien")) {
                    player.getAdvancements().award(holder, criterion);
                }
            }
        }

        // The variant ones may have just finished; the overall one follows them.
        grantXenocideIfComplete(player, null, "");
    }

    private static boolean isRequiredVariantXenocideAdvancement(BLibAdvancement advancement) {
        return !AlienAdvancements.KILL_ALL_IRRADIATED_ALIENS.equals(advancement) || AVPHuman.MOD.isLoaded();
    }

    private AlienAdvancementEvents() {}
}
