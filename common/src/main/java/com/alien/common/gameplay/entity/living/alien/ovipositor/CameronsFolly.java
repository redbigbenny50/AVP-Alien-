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
 * ⭐ CAMERON. Nov 7 - [stated] "a fun random chance if you kill an alien eggsack ovipositor there is a 5% chance that a
 * skeleton spawns with the name cameron it wont be holding a bow it will be holding a royal jelly item", with a purple
 * advancement - titled "If you know you know..." ("He followed his dreams"), hidden until earned - and "all alien
 * strains do not target this mob even if its in the hive".
 * <p>
 * <ul>
 * <li><b>Who triggers it.</b> A PLAYER killing an egg sack - the queen's, or the empress's (EmpressOvipositor is an
 * Ovipositor). A projectile counts as its shooter. Any other death of the sack never rolls.</li>
 * <li><b>Cameron.</b> A plain vanilla skeleton, his name always shown, Raw Royal Jelly in his main hand and no bow - so
 * the skeleton's own AI fights hand to hand. [stated] He always drops the jelly: a drop chance above 1.0 is vanilla's
 * "guaranteed, undamaged, whatever killed him" (Mob.dropCustomDeathLoot). Named, so he never despawns.</li>
 * <li><b>Aliens leave him alone.</b> He carries {@link #TAG} (saved with the entity), and the targeting pipeline
 * (AlienPredicates.canContinueTargeting) and the setTarget doors on Alien and Xenomorph all refuse him - so no strain
 * picks him, no direct hive dispatch hands him over, and a xeno does not even hiss at him.</li>
 * </ul>
 */
public final class CameronsFolly {

    /** The saved entity tag that marks Cameron. */
    public static final String TAG = "avp_alien.cameron";

    /** [stated] 5%. */
    public static final float CHANCE = 0.05F;

    private CameronsFolly() {}

    /** Whether this is Cameron - whom no alien targets. */
    public static boolean isCameron(Entity entity) {
        return entity != null && entity.getTags().contains(TAG);
    }

    /**
     * The 5% roll after a player kills an egg sack: Cameron appears where it fell, and the killer earns the
     * advancement.
     */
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
        // No finalizeSpawn: that is what hands a skeleton its bow. Setting the main hand also makes the skeleton switch
        // to its melee goal (AbstractSkeleton.setItemSlot -> reassessWeaponGoal).
        cameron.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(AlienItems.RAW_ROYAL_JELLY.get()));
        cameron.setDropChance(EquipmentSlot.MAINHAND, 2.0F);
        cameron.setPersistenceRequired();
        level.addFreshEntity(cameron);

        AlienAdvancements.CAMERONS_FOLLY.grant(killer);
    }
}
