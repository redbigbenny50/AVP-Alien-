package com.alien.common.gameplay.entity.living.alien.chestburster;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.CocoonState;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.model.lifecycle.growth.GrowthStage;
import com.alien.common.registry.GrowthStageRegistry;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.data_sync.v1.DataAccessor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * The chestburster cocoon, which replaces the adolescent stage: every chestburster (normal, royal, predalien) cocoons
 * where it stands and the adult comes out. It plays {@code cocoon.start}, then {@code cocoon.grow} at a tenth speed
 * while the cocoon texture fades in, then {@code cocoon.pulse.loop}; the adult then emerges through the normal molt.
 * Duration and adult come from the skipped adolescent's own growth stage. Runner and spitter hosts burst adolescents
 * directly and are unaffected.
 */
public final class ChestbursterCocoon {

    /** {@code cocoon.start}: 2 seconds. */
    public static final int START_TICKS = 40;

    /** {@code cocoon.grow} plays at this speed. */
    public static final double GROW_SPEED = 0.1;

    /** {@code cocoon.grow}: a 3-second clip at a tenth speed, and the cocoon texture's fade-in. */
    public static final int GROW_TICKS = 600;

    /** From the first tick of the cocoon until it is fully formed and starts to pulse. */
    public static final int FORMED_TICKS = START_TICKS + GROW_TICKS;

    /** How often the server tells clients how far in a cocoon is; they count the ticks in between themselves. */
    private static final int SYNC_INTERVAL_TICKS = 20;

    private ChestbursterCocoon() {}

    public static boolean isChestburster(Entity entity) {
        return entity.getType().is(AlienEntityTypeTags.CHESTBURSTERS);
    }

    /**
     * The growth stage the skipped adolescent would have used, when {@code entity} is a chestburster about to become an
     * adolescent. Null otherwise, or if that adolescent has no plain timed stage; the caller then grows into the
     * adolescent as normal.
     */
    public static @Nullable GrowthStage adultStage(Alien entity, EntityType<?> nextFormType) {
        if (!isChestburster(entity) || !nextFormType.is(AlienEntityTypeTags.ADOLESCENTS)) {
            return null;
        }

        var host = entity.getHostType().unwrapOr(null);

        for (var candidate : GrowthStageRegistry.getCandidates(host, nextFormType)) {
            if (!candidate.hasRequirements()) {
                return candidate;
            }
        }

        return null;
    }

    /** How solid the cocoon texture is, {@code ticks} into the cocoon: none until the grow, solid once formed. */
    public static float fade(float ticks) {
        return Mth.clamp((ticks - START_TICKS) / GROW_TICKS, 0.0F, 1.0F);
    }

    /** Implemented by both chestburster classes so the client side can share one clock, animation and layer. */
    public interface Holder {

        Clock getCocoonClock();
    }

    /**
     * How far into its cocoon a chestburster is. The server's count is the cocoon manager's (saved); it is synced once
     * a second and the client counts the ticks in between.
     */
    public static final class Clock {

        private final Xenomorph owner;

        private final DataAccessor<Integer> synced;

        private int lastSynced = -1;

        private int clientTicks;

        public Clock(Xenomorph owner) {
            this.owner = owner;
            this.synced = new DataAccessor<>(owner, AlienDataSyncKeys.CHESTBURSTER_COCOON_TICKS.get());
        }

        public void tick() {
            if (!owner.level().isClientSide) {
                if (owner.getCocoonManager().getState() != CocoonState.SOURCE_COCOONING) {
                    if (synced.get() != -1) {
                        synced.set(-1);
                    }

                    return;
                }

                var elapsed = owner.getCocoonManager().getElapsedTicks();

                if (synced.get() < 0 || elapsed % SYNC_INTERVAL_TICKS == 0) {
                    synced.set(elapsed);
                }

                return;
            }

            var value = synced.get();

            if (value < 0) {
                lastSynced = -1;
                clientTicks = 0;
                return;
            }

            if (value != lastSynced) {
                lastSynced = value;
                clientTicks = value;
            } else {
                clientTicks++;
            }
        }

        public boolean isCocooning() {
            return synced.get() >= 0;
        }

        /** Client: ticks into the cocoon, smoothed by the frame's partial tick. */
        public float ticks(float partialTick) {
            return clientTicks + partialTick;
        }
    }
}
