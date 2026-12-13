package com.alien.common.gameplay.entity.living.alien.xenomorph.ascension;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.HiveMemberLocationResolver;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.model.lifecycle.growth.CocooningConfig;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import org.joml.Vector3f;

/**
 * An isolated royal crowns itself. A praetorian or crusher outside any hive for 3 MC days banks jelly at half a queen's
 * rate (saved in NBT) and, at the promotion cost, cocoons into a queen. A self-funded mirror of
 * {@code QueenPromotionService}: same castes and preference, same {@code queenPromotionJellyCost}, same royal cocoon.
 * Afterwards the queen follows the ordinary wild-queen lifecycle.
 */
public final class IsolatedRoyalAscension {

    private static final String NBT_ISOLATED_TICKS = "IsolatedRoyalTicks";

    private static final String NBT_BANKED_JELLY = "IsolatedRoyalJelly";

    /** 3 MC days; one MC day is 24000 ticks. */
    private static final long ISOLATION_REQUIRED_TICKS = 3L * 24_000L;

    /**
     * Half a queen's rate: {@code royalJellyTicksPerProduction} (default 1200) times this, read from the config at
     * runtime so it follows any retuning of the queen.
     */
    private static final int SLOWER_THAN_A_QUEEN = 2;

    /** Ticks between checks; half a second is ample for something measured in MC days. */
    private static final int SCAN_INTERVAL_TICKS = 10;

    /** How long the crowning cocoon takes, matching the default {@code queenPromotionMoltTicks} (30 s). */
    private static final int COCOON_TICKS = 600;

    private static final Vector3f JELLY_PARTICLE_COLOUR = new Vector3f(0.36F, 0.85F, 0.30F);

    private static final float JELLY_PARTICLE_SCALE = 1.1F;

    private final Xenomorph royal;

    private long isolatedTicks;

    private int bankedJelly;

    public IsolatedRoyalAscension(Xenomorph royal) {
        this.royal = royal;
    }

    public void tick() {
        if (!(royal.level() instanceof ServerLevel serverLevel) || !royal.isAlive()) {
            return;
        }

        // An arena praetorian or crusher never banks jelly or crowns itself (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(royal)) {
            return;
        }
        if (royal.tickCount % SCAN_INTERVAL_TICKS != 0) {
            return;
        }
        if (!isEligibleCaste()) {
            return;
        }
        // Irradiated royals have a queen type, but an irradiated queen can never found a hive, so they never crown.
        if (com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(royal)) {
            return;
        }

        // Poison jelly pauses everything: no clock, no jelly, no particles, no crowning. isPoisoned is permanent until
        // Metamorphosis clears it (the only setPoisoned(false) caller), and the bank survives, so a cured royal
        // resumes. Same
        // flag GrowthManager.canNeverGrow uses: no caste change by any route.
        if (royal.isPoisoned()) {
            return;
        }

        if (!isIsolated()) {
            // Taken in: the isolation clock resets. The bank keeps its value until the royal is isolated past the
            // threshold again,
            // then is recomputed from the new clock.
            isolatedTicks = 0L;
            return;
        }

        isolatedTicks += SCAN_INTERVAL_TICKS;
        if (isolatedTicks < ISOLATION_REQUIRED_TICKS) {
            return;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        var ticksPerJelly = Math.max(1L, config.royalJellyTicksPerProduction() * SLOWER_THAN_A_QUEEN);
        var cost = config.queenPromotionJellyCost();

        // The bank is a pure function of time alone past the threshold, so there is no accumulator to drift.
        var earned = (int) ((isolatedTicks - ISOLATION_REQUIRED_TICKS) / ticksPerJelly);
        bankedJelly = Math.min(cost, earned);

        emitJellyParticles(serverLevel);

        if (bankedJelly >= cost) {
            tryCrown(serverLevel);
        }
    }

    /** The same two castes, in the same preference order, that {@code QueenPromotionService.pickPromotable} uses. */
    private boolean isEligibleCaste() {
        return royal.getType().is(AlienEntityTypeTags.PRAETORIANS) || royal.getType().is(AlienEntityTypeTags.CRUSHERS);
    }

    /**
     * Isolated means both: no hive owns it, and it is not standing on anyone's claim. Membership alone misses a dead
     * hive's royal; position alone would crown a hive praetorian out for a walk. A royal already in a cocoon is left
     * alone.
     */
    private boolean isIsolated() {
        if (royal.getCocoonManager().shouldRunCocoonAction()) {
            return false;
        }
        if (HiveMemberLocationResolver.reserveReturnLocation(royal) != null) {
            return false;
        }

        var standingOn = HiveLocationRegistry.INSTANCE.getByChunk(royal.level().dimension(), royal.chunkPosition());
        return standingOn == null || !standingOn.isAlive();
    }

    /** Green dust particles (redstone dust recoloured), not potion swirls. */
    private void emitJellyParticles(ServerLevel serverLevel) {
        serverLevel.sendParticles(
            new DustParticleOptions(JELLY_PARTICLE_COLOUR, JELLY_PARTICLE_SCALE),
            royal.getX(),
            royal.getY() + royal.getBbHeight() * 0.6,
            royal.getZ(),
            3,
            royal.getBbWidth() * 0.45,
            royal.getBbHeight() * 0.35,
            royal.getBbWidth() * 0.45,
            0.0
        );
    }

    private void tryCrown(ServerLevel serverLevel) {
        var queenType = Queen.getType(royal.getVariant());
        if (queenType == null || com.alien.common.gameplay.hive.economy.IrradiatedHiveRules.isIrradiated(royal)) {
            return; // no strain table entry, or irradiated (its queen can't found) - it stays what it is
        }

        royal.getCocoonManager().prepare(queenType, null, new CocooningConfig(COCOON_TICKS, COCOON_TICKS));
        bankedJelly = 0;
        isolatedTicks = 0L;

        Alien.LOGGER.info(
            "Hive: isolated {} at {} banked enough jelly alone and is crowning itself",
            royal.getType().getDescriptionId(),
            royal.blockPosition()
        );

        com.alien.common.gameplay.hive.growth.DaughterQueenAnnouncements.announceRaised(serverLevel, royal);
    }

    public void save(CompoundTag tag) {
        tag.putLong(NBT_ISOLATED_TICKS, isolatedTicks);
        tag.putInt(NBT_BANKED_JELLY, bankedJelly);
    }

    public void load(CompoundTag tag) {
        isolatedTicks = tag.getLong(NBT_ISOLATED_TICKS);
        bankedJelly = tag.getInt(NBT_BANKED_JELLY);
    }

    /** For {@code /hive} inspection and anything that shows progress. */
    public int bankedJelly() {
        return bankedJelly;
    }

    public long isolatedTicks() {
        return isolatedTicks;
    }
}
