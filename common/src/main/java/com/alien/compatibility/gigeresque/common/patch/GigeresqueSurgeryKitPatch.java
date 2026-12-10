package com.alien.compatibility.gigeresque.common.patch;

import com.alien.common.model.alien.Host;
import com.alien.common.util.AlienEmbryoUtil;
import com.alien.common.util.AlienPredicates;
import com.alien.compatibility.gigeresque.Gigeresque;
import mods.cybercat.gigeresque.CommonMod;
import mods.cybercat.gigeresque.common.item.GigItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

public class GigeresqueSurgeryKitPatch {

    public static void removeParasite(Player player, LivingEntity livingEntity, ItemStack itemStack) {
        if (
            // Not a host, client side, no embryo, or not a Gigeresque surgery kit.
            !(livingEntity instanceof Host host)
                || player.level().isClientSide()
                || !AlienPredicates.hasEmbryo(livingEntity)
                || !itemStack.is(GigItems.SURGERY_KIT.get())
        ) {
            return;
        }

        var embryos = AlienEmbryoUtil.birthEmbryos(livingEntity);

        if (!embryos.isEmpty()) {
            // Remove the embryo without side effects, then apply the surgery kit's own behaviour.
            host.removeEmbryo();
            applySurgeryKitBehavior(player, livingEntity, itemStack);
        }
    }

    private static void applySurgeryKitBehavior(Player player, LivingEntity livingEntity, ItemStack itemStack) {
        player.getCooldowns().addCooldown(itemStack.getItem(), CommonMod.config.generalConfigs.surgeryKitCooldownTicks);

        // Creative and spectator players don't wear the kit down ("||" made this always true), and the wear goes to the
        // hand the player used, not a slot worked out from the patient.
        if (!player.isCreative() && !player.isSpectator()) {
            var slot = player.getMainHandItem() == itemStack
                ? net.minecraft.world.entity.EquipmentSlot.MAINHAND
                : net.minecraft.world.entity.EquipmentSlot.OFFHAND;
            itemStack.hurtAndBreak(1, player, slot);
        }

        if (player instanceof ServerPlayer serverPlayer) {
            var advancement = serverPlayer.server.getAdvancements().get(Gigeresque.MOD.resources().createLocation("surgery_kit"));

            if (advancement != null && !serverPlayer.getAdvancements().getOrStartProgress(advancement).isDone()) {
                for (var s : serverPlayer.getAdvancements().getOrStartProgress(advancement).getRemainingCriteria()) {
                    serverPlayer.getAdvancements().award(advancement, s);
                }
            }
        }
    }
}
