package com.alien.mixin;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.util.AlienEmbryoUtil;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A chestburster comes out covered in its host's blood (Alien.setBirthBlood, drawn by ChestbursterBloodLayer). Hooked
 * on the way out of the one place embryos are born, so the host is still known.
 */
@Mixin(AlienEmbryoUtil.class)
public abstract class MixinAlienEmbryoUtil_BirthBlood {

    /** The two-argument form: every birth goes through it (the one-argument form just delegates). */
    @Inject(
        method = "alienEmbryoFactory(Lnet/minecraft/world/entity/LivingEntity;Z)Lnet/minecraft/world/entity/Entity;",
        at = @At("RETURN"),
        remap = false
    )
    private static void avp_alien$birthBlood(
        LivingEntity hostEntity,
        boolean preferAberrantEmbryo,
        CallbackInfoReturnable<Entity> cir
    ) {
        // Every chestburster: normal, royal and predalien (which only comes from a yautja, so always glowing green).
        if (
            cir.getReturnValue() instanceof Alien newborn
                && newborn instanceof com.alien.common.gameplay.entity.living.alien.chestburster.ChestbursterCocoon.Holder
        ) {
            newborn.setBirthBlood(hostEntity);
        }
    }
}
