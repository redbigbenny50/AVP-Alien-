package com.alien.common.gameplay.entity.acid;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.property.AlienProperties;
import com.alien.common.property.AlienPropertyAccess;
import com.alien.common.registry.key.AlienDamageTypeKeys;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.registry.tag.AlienItemTags;
import com.blib.api.common.entity.v1.BLibEntityPredicates;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;

/**
 * What a pool of alien blood does to whatever stands in it. Acid blood (normal, aberrant, nether) deals acid damage
 * every 10 ticks; boots soak and wear, acid-immune boots and mobs are untouched, and nether blood also sets them
 * alight. Irradiated blood is not acid: it freezes like powder snow, every tick, ignoring acid immunity. Only
 * irradiated aliens and invulnerable players are spared.
 */
public class AcidEntityDamageUtil {

    public static void damageEntities(Acid acid) {
        var level = acid.level();

        // Entity damage should only be done server-side.
        if (level.isClientSide || acid.isInWater()) {
            return;
        }

        // Irradiated blood freezes every tick - see the class notes.
        if (acid.isIrradiated()) {
            freezeEntities(acid);
        }

        if (acid.tickCount % 10 != 0) {
            return;
        }

        level.getEntities(
            acid,
            acid.getBoundingBox(),
            entity -> BLibEntityPredicates.isAlive(entity) || entity instanceof Acid
        )
            .stream()
            .filter(entity -> {
                if (entity instanceof Acid otherAcid) {
                    // Only the same kind of acid merges: irradiated acid freezes and normal acid burns, so merging them
                    // would silently drop one effect.
                    if (
                        otherAcid.isAlive()
                            && acid.isNetherAfflicted() == otherAcid.isNetherAfflicted()
                            && acid.isIrradiated() == otherAcid.isIrradiated()
                    ) {
                        otherAcid.remove(Entity.RemovalReason.DISCARDED);
                        acid.setMultiplier(acid.getMultiplier() + otherAcid.getMultiplier());
                    }

                    return false;
                }

                var isImmortalPlayer = entity instanceof Player player && BLibEntityPredicates.isInvulnerable(player);

                return entity.isAlive() && !isImmortalPlayer;
            })
            .forEach(entity -> damageEntity(acid, entity));
    }

    /** Irradiated blood: powder snow's freeze on everything standing in it, every tick, whatever its acid immunity. */
    private static void freezeEntities(Acid acid) {
        for (var entity : acid.level().getEntities(acid, acid.getBoundingBox(), BLibEntityPredicates::isAlive)) {
            if (entity instanceof Player player && BLibEntityPredicates.isInvulnerable(player)) {
                continue;
            }

            if (entity instanceof Alien alien && alien.getVariant() == AlienVariant.IRRADIATED) {
                continue;
            }

            // Frost is added directly. The powder-snow flag does nothing from here: the victim's own tick clears it
            // before reading it, so nothing ever froze. +3 a tick against vanilla's thaw of 2 builds frost at powder
            // snow's rate of 1.
            if (entity.canFreeze()) {
                // The cap sits 2 past fully frozen, so vanilla's thaw (which runs before its freeze-damage check) still
                // leaves
                // it fully frozen and the cold hurts as powder snow does.
                entity.setTicksFrozen(Math.min(entity.getTicksRequiredToFreeze() + 2, entity.getTicksFrozen() + 3));
            }
        }
    }

    private static void damageEntity(Acid acid, Entity entity) {
        // Irradiated blood does no acid damage at all; its freeze is freezeEntities, above.
        if (acid.isIrradiated()) {
            return;
        }

        if (entity instanceof LivingEntity livingEntity) {
            var itemStack = livingEntity.getItemBySlot(EquipmentSlot.FEET);

            if (itemStack.is(AlienItemTags.ACID_IMMUNE)) {
                return;
            }

            if (!itemStack.isEmpty()) {
                damageFootwear(acid, itemStack);
                return;
            }
        }

        if (entity.getType().is(AlienEntityTypeTags.ACID_IMMUNE)) {
            return;
        }

        var damage = AlienPropertyAccess.INSTANCE.getOrThrow(AlienProperties.Entities.Acid.ATTACK_DAMAGE);
        var registry = acid.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
        var damageSource = new DamageSource(registry.getHolderOrThrow(AlienDamageTypeKeys.ACID));

        if (acid.isNetherAfflicted()) {
            entity.igniteForTicks(5 * 20);
        }

        entity.hurt(damageSource, damage * acid.getMultiplier());
    }

    private static void damageFootwear(Acid acid, ItemStack itemStack) {
        var level = (ServerLevel) acid.level();
        var damage = (acid.getRandom().nextInt(3) + 3) * acid.getMultiplier();

        itemStack.hurtAndBreak(damage, level, null, item -> {});
    }
}
