package com.alien.common.gameplay.capture;

import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorIndex;
import com.blib.api.common.capture.v1.CaptureRules;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

/**
 * The capture chain as one of BLib's shared holds, so a frozen yautja that thaws above 15% breaks out of it like the
 * shackles, cord and lead. Held in a hand, the player lets go; chained to another mob, the chain snaps and drops at the
 * mob; chained to an anchor, it comes off the mob and drops as an item at the anchor.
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
            // The chain drops at the anchor, as on every other break-free path; release alone lost it.
            anchor.releaseAndDrop("a frozen yautja thawed above the capture threshold and broke free");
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
