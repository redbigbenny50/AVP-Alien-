package com.alien.mixin;

import com.alien.common.gameplay.hive.lifecycle.NukeStrike;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tells the hive system a nuke went off. A hive dies if the blast or the irradiated biome radius reaches its territory,
 * so this needs the detonation point and both radii, which AVP: Human's entity callback doesn't give. {@code @Pseudo}
 * lets Mixin skip it when AVP: Human (the target's mod) is absent. {@code NukeStrike} decides who each hive blames.
 */
@Pseudo
@Mixin(targets = "com.human.util.NuclearExplosionUtil", remap = false)
public abstract class MixinNuclearExplosionUtil_HiveStrike {

    @Inject(method = "createNuclearExplosion", at = @At("HEAD"), remap = false)
    private static void avp_alien$reactToNuke(
        ServerLevel level,
        Vec3 center,
        int radius,
        int maxKnockback,
        CallbackInfoReturnable<Object> callbackInfo
    ) {
        // The target's arguments are the crater radius and the knockback strength, not two radii. The fallout biome
        // reach is AVP: Human's FALLOUT_RADIUS_IN_CHUNKS (16 chunks), mirrored in NukeStrike.
        NukeStrike.onDetonation(level, center, NukeStrike.FALLOUT_REACH_BLOCKS, radius);
    }
}
