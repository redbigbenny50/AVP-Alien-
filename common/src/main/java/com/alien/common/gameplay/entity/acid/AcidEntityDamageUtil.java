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

import java.util.Objects;

/**
 * What a pool of alien blood does to whatever stands in it.
 * <ul>
 * <li>ACID (normal, aberrant, nether): every 10 ticks, acid damage. Boots soak it and wear (acid-immune boots stop it
 * whole); acid-immune mobs - every alien - are never touched. Nether blood also sets them alight.</li>
 * <li>IRRADIATED blood is not an acid: it never burns and never eats boots - it FREEZES, as powder snow does.</li>
 * </ul>
 * <h2>⚠⚠ Oct 19 - irradiated blood froze nothing</h2> [stated] "Acid immune should not protect from irradiated blood".
 * Two faults, both fixed:
 * <ol>
 * <li>It ran behind the acid immunities, so acid-immune boots (chitin, the predator suit) and every alien - all are in
 * {@code acid_immune} - walked through it untouched. The freeze now ignores acid immunity entirely. Only the irradiated
 * strain itself shrugs it off ([stated] irradiated xenos are immune to cold), and creative players.</li>
 * <li>It set "in powder snow" only once every 10 ticks. Vanilla clears that flag every tick, adds one tick of frost
 * while it is set and melts two while it is not - so one tick on, nine off, the frost never built at all, on ANYONE.
 * The freeze now runs every tick a mob stands in it, exactly as powder snow does. The acid damage keeps its 10-tick
 * beat.</li>
 * </ol>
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
                    if (otherAcid.isAlive() && Objects.equals(acid.isNetherAfflicted(), otherAcid.isNetherAfflicted())) {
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

            entity.setIsInPowderSnow(true);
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
