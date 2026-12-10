package com.alien.mixin;

import com.alien.Alien;
import com.alien.compatibility.AlienModGates;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Refuses to add an irradiated alien or a predalien to a server level while its sibling mod is missing (see
 * {@link AlienModGates}). {@code addFreshEntity} is the door every new entity comes through. Chunk loading and
 * teleports are deliberately not covered, so mobs already in a save are kept. Silent; the summon command and spawn egg
 * mixins explain the refusal to players.
 */
@Mixin(ServerLevel.class)
public abstract class MixinServerLevel_GatedEntitySpawnDeny {

    /** Game tick of the last refusal logged, so a spawner pointed at a gated type cannot fill the log. */
    private static long avp_alien$lastRefusalLogTick = Long.MIN_VALUE / 2;

    private static final long avp_alien$REFUSAL_LOG_INTERVAL_TICKS = 200L;

    @Inject(method = "addFreshEntity", at = @At("HEAD"), cancellable = true)
    private void avp_alien$denySpawnsNeedingAMissingMod(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        var missingMod = AlienModGates.missingModFor(entity.getType());
        if (missingMod == null) {
            return;
        }

        var level = (ServerLevel) (Object) this;
        var now = level.getGameTime();
        if (now - avp_alien$lastRefusalLogTick >= avp_alien$REFUSAL_LOG_INTERVAL_TICKS) {
            avp_alien$lastRefusalLogTick = now;
            Alien.LOGGER.info(
                "Refused to spawn {} at {}: {} is not installed.",
                BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()),
                entity.blockPosition(),
                missingMod
            );
        }

        cir.setReturnValue(false);
    }
}
