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

        if (!player.isCreative() || !player.isSpectator()) {
            itemStack.hurtAndBreak(1, player, livingEntity.getEquipmentSlotForItem(itemStack));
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
