package com.alien.common.server;

import com.alien.common.registry.init.item.AlienItems;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * Hands every player a field manual once, on their first join. A player tag (saved with the player) makes it once per
 * player, so a relog gives no second copy. With a full inventory the manual drops at their feet rather than vanishing.
 */
public final class FieldManualGrant {

    private static final String GRANT_TAG = "avp_alien.field_manual_received";

    private FieldManualGrant() {
        throw new UnsupportedOperationException();
    }

    public static void grantIfNeeded(ServerPlayer player) {
        if (player == null || player.getTags().contains(GRANT_TAG)) {
            return;
        }

        var manual = new ItemStack(AlienItems.FIELD_MANUAL.get());

        if (!player.getInventory().add(manual)) {
            player.drop(manual, false);
        }

        player.addTag(GRANT_TAG);
    }
}
