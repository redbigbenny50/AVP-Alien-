package com.alien.common.gameplay.capture;

import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorIndex;
import com.blib.api.common.capture.v1.CaptureRules;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

/**
 * Nov 30 - the capture chain as one of BLib's shared holds, so a frozen yautja that thaws over 15% breaks out of it as
 * it does the shackles, cord and lead ([stated] "if they thaw and are over 15% they break out of the binding"). Three
 * ways the chain holds a mob, all covered:
 * <ul>
 * <li>held in a player's hand - let go;</li>
 * <li>chained to another mob - the chain snaps and drops at the mob, as a sneak-release does;</li>
 * <li>chained to an anchor block - the chain comes off the mob and stays on the anchor.</li>
 * </ul>
 */
public final class CaptureChainBinding implements CaptureRules.Binding {

    private CaptureChainBinding() {}

    public static void register() {
        CaptureRules.registerBinding(new CaptureChainBinding());
    }

    @Override
    public boolean holds(Mob mob) {
        return CaptureHoldManager.isHeld(mob) || MobChainManager.isLinked(mob) || anchorOf(mob) != null;
    }

    @Override
    public void breakOut(Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return;
        }

        CaptureHoldManager.release(mob);

        if (MobChainManager.isLinked(mob)) {
            var metal = MobChainManager.metalOf(mob);

            MobChainManager.unlink(mob);
            Block.popResource(level, mob.blockPosition(), CaptureChainMetal.stack(metal));
        }

        var anchor = anchorOf(mob);

        while (anchor != null) {
            anchor.release("a frozen yautja thawed above the capture threshold and broke free");
            anchor = anchorOf(mob);
        }
    }

    /**
     * The loaded anchor whose chain is on this mob, or null. Anchors are few, and this runs only on a capture or a
     * thaw.
     */
    private static @Nullable AnchorBlockEntity anchorOf(Mob mob) {
        if (!(mob.level() instanceof ServerLevel level)) {
            return null;
        }

        for (var pos : AnchorIndex.loadedIn(level)) {
            if (
                level.isLoaded(pos)
                    && level.getBlockEntity(pos) instanceof AnchorBlockEntity anchor
                    && mob.getUUID().equals(anchor.getBoundMobId())
            ) {
                return anchor;
            }
        }

        return null;
    }
}
