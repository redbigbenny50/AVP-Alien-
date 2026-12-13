package com.alien.mixin;

import com.alien.common.data.AlienAdvancements;
import com.alien.common.model.alien.Host;
import com.alien.common.util.AlienEmbryoUtil;
import com.alien.common.util.AlienPredicates;
import com.alien.mixin_util.MixinItem_ChorusEmbryo$Compatibility;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ChorusFruitItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.gameevent.GameEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChorusFruitItem.class)
public class MixinItem_ChorusEmbryo {

    @Inject(method = "finishUsingItem", at = @At("HEAD"), cancellable = true)
    private void removeEmbryo(ItemStack stack, Level level, LivingEntity livingEntity, CallbackInfoReturnable<ItemStack> cir) {
        if (
            // Not a host,
            !(livingEntity instanceof Host host)
                // or client side,
                || level.isClientSide()
                // or no embryo:
                || !AlienPredicates.hasEmbryo(livingEntity)
        ) {
            // let the normal chorus fruit behaviour play out.
            return;
        }

        var embryos = AlienEmbryoUtil.birthEmbryos(livingEntity);

        embryos.forEach(embryo -> {
            if (embryo instanceof LivingEntity livingEmbryo) {
                // Put the embryo at the host's position first, so a failed teleport still leaves it at the host's feet.
                livingEmbryo.setPos(livingEntity.position());
                // Attempt teleportation; the result isn't needed.
                tryTeleportingEntity(livingEmbryo);

                MixinItem_ChorusEmbryo$Compatibility.addWarpGene(livingEmbryo);
            }
        });

        if (!embryos.isEmpty()) {
            if (livingEntity instanceof Player player) {
                player.resetCurrentImpulseContext();
                player.getCooldowns().addCooldown(stack.getItem(), 20);
            }

            // Removes the embryo without any side effects.
            host.removeEmbryo();

            if (livingEntity instanceof ServerPlayer serverPlayer) {
                // Grant advancement for removing the embryo with chorus fruit.
                AlienAdvancements.REMOVE_EMBRYO_WITH_CHORUS_FRUIT.grant(serverPlayer);
            }

            // Still eat the fruit (use it up and feed), then return so the host itself isn't teleported by the rest of
            // the chorus fruit behaviour.
            cir.setReturnValue(livingEntity.eat(level, stack));
        }
    }

    // Largely based on ChorusFruitItem#finishUsingItem (Mojang mappings).
    @Unique
    private static void tryTeleportingEntity(LivingEntity livingEntity) {
        var level = livingEntity.level();

        // Sanity check for if the level is server-side, in case this function is ever moved or publicized.
        if (level.isClientSide) {
            return;
        }

        if (livingEntity.isPassenger()) {
            livingEntity.stopRiding();
        }

        var entityPos = livingEntity.position();

        for (var i = 0; i < 16; i++) {
            var xOffset = livingEntity.getX() + (livingEntity.getRandom().nextDouble() - 0.5) * 16.0;
            var yOffset = Mth.clamp(
                livingEntity.getY() + (double) (livingEntity.getRandom().nextInt(16) - 8),
                level.getMinBuildHeight(),
                level.getMinBuildHeight() + ((ServerLevel) level).getLogicalHeight() - 1
            );
            var zOffset = livingEntity.getZ() + (livingEntity.getRandom().nextDouble() - 0.5) * 16.0;

            if (!livingEntity.randomTeleport(xOffset, yOffset, zOffset, true)) {
                // Failed to teleport, continue to the next attempt.
                continue;
            }

            // Teleported successfully, run events/sound effects and reset the entity's fall distance.
            level.gameEvent(GameEvent.TELEPORT, entityPos, GameEvent.Context.of(livingEntity));
            level.playSound(
                null,
                livingEntity.getX(),
                livingEntity.getY(),
                livingEntity.getZ(),
                SoundEvents.CHORUS_FRUIT_TELEPORT,
                SoundSource.PLAYERS
            );
            livingEntity.resetFallDistance();
            // One teleport, as vanilla's chorus fruit: the loop went on and chained up to 16.
            break;
        }
    }
}
