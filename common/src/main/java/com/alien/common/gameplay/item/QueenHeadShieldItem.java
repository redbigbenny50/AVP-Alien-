package com.alien.common.gameplay.item;

import com.alien.common.data.AlienAdvancements;
import com.alien.common.registry.key.AlienDamageTypeKeys;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.shield.v1.BLibShieldConfig;
import com.blib.api.common.shield.v1.BLibShieldItem;
import com.blib.api.common.shield.v1.BlockResult;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.AxeItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * The shield crafted from a {@link QueenHeadItem} and a vanilla shield. Plain shield behaviour (blocks, takes
 * durability, can be disabled by axes and the like); not wearable or placeable, and there is no recipe back to the
 * wearable head.
 */
public class QueenHeadShieldItem extends Item implements BLibShieldItem {

    private static final BLibShieldConfig CONFIG = new BLibShieldConfig(
        72000,
        180f,
        SoundEvents.SHIELD_BLOCK
    );

    public QueenHeadShieldItem(Properties properties) {
        super(properties);
    }

    @Override
    public BLibShieldConfig getShieldConfig() {
        return CONFIG;
    }

    @Override
    public BlockResult onBlocked(LivingEntity user, ItemStack stack, DamageSource source, float damage) {
        // Xenomorph shields block acid spit without taking damage.
        if (source.is(AlienDamageTypeKeys.ACID_SPIT)) {
            grantSpitBlockAdvancement(user, source);
            return BlockResult.fullBlock();
        }

        var damageDealt = (int) Math.max(1, Math.ceil(damage));
        // The hand actually holding the shield: on a break, the right hand's animation and item effects.
        stack.hurtAndBreak(damageDealt, user, user.getOffhandItem() == stack ? EquipmentSlot.OFFHAND : EquipmentSlot.MAINHAND);

        if (source.is(DamageTypeTags.IS_EXPLOSION)) {
            return BlockResult.blockedAndDisabled(60);
        }

        if (
            source.getDirectEntity() instanceof LivingEntity attacker
                && (attacker.getMainHandItem().getItem() instanceof AxeItem
                    || attacker.canDisableShield())
        ) {
            return BlockResult.blockedAndDisabled(100);
        }

        return BlockResult.fullBlock();
    }

    private static void grantSpitBlockAdvancement(LivingEntity user, DamageSource source) {
        if (!(user instanceof ServerPlayer player)) {
            return;
        }

        var attacker = source.getEntity();
        if (attacker != null && attacker.getType().is(AlienEntityTypeTags.SPITTERS)) {
            AlienAdvancements.BLOCK_SPITTER_SPIT_WITH_HEAD_SHIELD.grant(player);
        }
    }
}
