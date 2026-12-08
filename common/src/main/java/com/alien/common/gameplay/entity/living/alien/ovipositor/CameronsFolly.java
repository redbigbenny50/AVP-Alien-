package com.alien.common.gameplay.entity.living.alien.ovipositor;

import com.alien.common.data.AlienAdvancements;
import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;

/**
 * Easter egg: when a player kills an egg sack (queen's or empress's; a projectile counts as its shooter) there is a
 * {@link #CHANCE} chance a skeleton named Cameron appears holding Raw Royal Jelly instead of a bow, and the killer
 * earns a hidden advancement. He always drops the jelly and never despawns. He carries {@link #TAG}, and alien
 * targeting (AlienPredicates.canContinueTargeting and the setTarget checks on Alien and Xenomorph) refuses him.
 */
public final class CameronsFolly {

    /** The saved entity tag that marks Cameron. */
    public static final String TAG = "avp_alien.cameron";

    /** 5%. */
    public static final float CHANCE = 0.05F;

    private CameronsFolly() {}

    /** Whether this is Cameron - whom no alien targets. */
    public static boolean isCameron(Entity entity) {
        return entity != null && entity.getTags().contains(TAG);
    }

    /** The roll after a player kills an egg sack: Cameron appears where it fell and the killer gets the advancement. */
    public static void tryAppear(ServerLevel level, Ovipositor eggsack, ServerPlayer killer) {
        if (level.getRandom().nextFloat() >= CHANCE) {
            return;
        }

        var cameron = EntityType.SKELETON.create(level);

        if (cameron == null) {
            return;
        }

        cameron.moveTo(eggsack.getX(), eggsack.getY(), eggsack.getZ(), level.getRandom().nextFloat() * 360.0F, 0.0F);
        cameron.setCustomName(Component.literal("Cameron"));
        cameron.setCustomNameVisible(true);
        cameron.addTag(TAG);
        // No finalizeSpawn: that is what hands a skeleton its bow. Setting the main hand also switches the skeleton to
        // its melee goal (AbstractSkeleton.setItemSlot -> reassessWeaponGoal).
        cameron.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(AlienItems.RAW_ROYAL_JELLY.get()));
        cameron.setDropChance(EquipmentSlot.MAINHAND, 2.0F);
        cameron.setPersistenceRequired();
        level.addFreshEntity(cameron);

        AlienAdvancements.CAMERONS_FOLLY.grant(killer);
    }
}
