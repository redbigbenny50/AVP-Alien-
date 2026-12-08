package com.alien.common.gameplay.armor;

import com.alien.common.registry.tag.AlienItemTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;

/**
 * Set bonuses for avp_alien armour. A full nether chitin set (plain or plated) gives the fire resistance its tooltip
 * promises; BLib's armour tags never applied it.
 */
public final class ArmorSetEffects {

    private static final EquipmentSlot[] ARMOR_SLOTS = {
        EquipmentSlot.HEAD,
        EquipmentSlot.CHEST,
        EquipmentSlot.LEGS,
        EquipmentSlot.FEET
    };

    private ArmorSetEffects() {
        throw new UnsupportedOperationException();
    }

    /**
     * True when all four armour slots hold nether chitin or plated nether chitin, in any mix. Four pieces, as the
     * tooltip says, so one scavenged helmet doesn't grant immunity.
     */
    public static boolean isWearingFireproofSet(LivingEntity entity) {
        for (var slot : ARMOR_SLOTS) {
            if (!isFireproofPiece(entity.getItemBySlot(slot))) {
                return false;
            }
        }

        return true;
    }

    private static boolean isFireproofPiece(ItemStack stack) {
        return !stack.isEmpty()
            && (stack.is(AlienItemTags.NETHER_CHITIN_ARMOR) || stack.is(AlienItemTags.PLATED_NETHER_CHITIN_ARMOR));
    }
}
