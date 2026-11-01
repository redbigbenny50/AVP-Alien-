package com.alien.common.gameplay.entity.dismemberment;

import com.alien.AlienResources;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxImpacts;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;

/**
 * [stated] Oct 31: "Shields cover melee and arrow too" - the plated heads (crusher, chrysalis, queen, empress,
 * harbinger) and the chrysalis's plated arms turn aside blades and projectiles as well as bullets.
 * <p>
 * Uses the same caliber table as guns ({@link BulletResistance}), so all plating rules stay in one place. Melee and
 * projectiles are given a caliber by how heavy they are, from two lists anyone can add to:
 * </p>
 * <ul>
 * <li>Projectiles: {@code small} (arrows, darts, shurikens) unless listed in
 * {@code data/avp_alien/tags/entity_type/heavy_projectiles.json}, which count as {@code caseless}.</li>
 * <li>Melee: {@code medium} (swords, axes, knives) unless listed in {@code data/avp_alien/tags/item/heavy_melee.json},
 * which count as {@code caseless}.</li>
 * </ul>
 * <p>
 * So on a crusher's or chrysalis's plates an arrow bounces off, a sword does three quarters, a plasma sword the lot; on
 * a royal head arrows and swords bounce off and only heavy weapons get through, at three quarters. Unplated limbs - and
 * every other caste - are untouched.
 * </p>
 */
public final class PlatedLimbImpacts {

    /** Melee weapons heavy enough to count as {@code caseless} against plating. */
    public static final TagKey<Item> HEAVY_MELEE = TagKey.create(Registries.ITEM, AlienResources.location("heavy_melee"));

    /** Projectiles heavy enough to count as {@code caseless} against plating. */
    public static final TagKey<EntityType<?>> HEAVY_PROJECTILES = TagKey.create(
        Registries.ENTITY_TYPE,
        AlienResources.location("heavy_projectiles")
    );

    private static boolean registered;

    /** Called once, with the rest of the xenomorph hitboxes. */
    public static void register() {
        if (registered) {
            return;
        }

        registered = true;
        LimbHitboxImpacts.registerModifier(PlatedLimbImpacts::multiplier);
    }

    private static float multiplier(LivingEntity target, LimbHitboxRegistry.Hit hit, DamageSource source) {
        return BulletResistance.damageMultiplier(target, hit.volume().limbId().getPath(), caliberOf(source));
    }

    private static String caliberOf(DamageSource source) {
        if (source.getDirectEntity() instanceof Projectile projectile) {
            return projectile.getType().is(HEAVY_PROJECTILES) ? BulletResistance.CALIBER_CASELESS : BulletResistance.CALIBER_SMALL;
        }

        if (source.getDirectEntity() instanceof LivingEntity attacker && attacker.getMainHandItem().is(HEAVY_MELEE)) {
            return BulletResistance.CALIBER_CASELESS;
        }

        return BulletResistance.CALIBER_MEDIUM;
    }

    private PlatedLimbImpacts() {}
}
