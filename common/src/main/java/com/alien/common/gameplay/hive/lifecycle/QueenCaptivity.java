package com.alien.common.gameplay.hive.lifecycle;

import com.alien.Alien;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LocationMembership;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The one place that decides whether a queen may touch the hive/faction system. A captive (any chain, or the inhibitor)
 * holds no claim, joins nothing, founds nothing and digs nothing; capture severs her from her hive, leaving it
 * queenless with a rescue campaign if she founded it. After release or arrival a queen gets a 5-minute grace before she
 * may be adopted, found or dig, but only outside every hive's slab ({@link HiveLocation#withinSlab}, checked live). A
 * queen freed by her own kin gets a 30-second grace that applies everywhere.
 */
public final class QueenCaptivity {

    /** Release/arrival grace: 5 minutes. */
    public static final int RELEASE_GRACE_TICKS = 5 * 60 * 20;

    /** Grace when her own hive freed her: 30 seconds. */
    public static final int RESCUE_GRACE_TICKS = 30 * 20;

    /** Per strike a rescuer makes on a chain. Rescuers call this about once a second each. */
    public static final double RESCUE_CHAIN_BREAK_CHANCE = 0.10;

    private QueenCaptivity() {}

    // ---- the states ----

    /**
     * Chained (any number), wearing the inhibitor, or held on a capture chain by a player (which counts as one chain).
     */
    public static boolean isCaptive(Queen queen) {
        return queen.isInhibited()
            || queen.getBindManager().hasAnyChain()
            || com.alien.common.gameplay.capture.CaptureHoldManager.isHeld(queen);
    }

    /** Captive, or downed - the three states in which she never founds. */
    public static boolean isHeld(Queen queen) {
        return isCaptive(queen) || queen.isIncapacitated();
    }

    public static boolean isGraceActive(Queen queen) {
        return queen.level().getGameTime() < queen.getCaptiveGraceUntil();
    }

    /**
     * Whether her grace is stopping her right now. The 5-minute release/arrival grace only applies outside every hive's
     * slab; the 30-second kin-rescue grace applies everywhere.
     */
    public static boolean isGraceBlocking(Queen queen) {
        if (!isGraceActive(queen)) {
            return false;
        }
        if (queen.captiveGraceIgnoresSlab()) {
            return true;
        }
        return slabLocationAt(queen.level(), queen.blockPosition()) == null;
    }

    /**
     * Captive or grace-blocked: her LOCATION/dig front-end and carving stand still. Downed is deliberately not
     * included: the incapacitation manager owns her then.
     */
    public static boolean blocksFrontEnd(Queen queen) {
        return isCaptive(queen) || isGraceBlocking(queen);
    }

    /**
     * Whether {@code entity} may be added to a hive's factions. Anything that is not a queen is always allowed; a queen
     * is refused while captive or grace-blocked. Asked by {@link LocationMembership#join}, the choke point every hive
     * join flows through (spawn auto-join, stray adoption, wild adoption, rescue reconciliation).
     */
    public static boolean mayJoinHive(Entity entity) {
        if (!(entity instanceof Queen queen)) {
            return true;
        }
        return !isCaptive(queen) && !isGraceBlocking(queen);
    }

    /**
     * Whether {@code entity} may found a hive or location. Asked by {@link HiveLocationFoundingService}, which every
     * founding route goes through, so new routes are covered automatically.
     */
    public static boolean mayFound(Entity entity) {
        if (!(entity instanceof Queen queen)) {
            return true;
        }
        return !isHeld(queen) && !isGraceBlocking(queen);
    }

    // ---- the slab ----

    /** The live hive whose slab contains {@code pos}, or null. */
    public static @Nullable HiveLocation slabLocationAt(Level level, BlockPos pos) {
        var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), new ChunkPos(pos));
        if (location == null || !location.isAlive() || !location.withinSlab(pos.getY())) {
            return null;
        }
        return location;
    }

    /** The live hive of her own strain whose slab she stands in, or null - where her kin will come for her. */
    public static @Nullable HiveLocation kinSlabLocation(Queen queen) {
        var location = slabLocationAt(queen.level(), queen.blockPosition());
        if (location == null || !java.util.Objects.equals(location.lineageVariantOrNull(), queen.getVariant())) {
            return null;
        }
        return location;
    }

    // ---- events ----

    /** The first chain went on: sever her from every hive, as the inhibitor does. */
    public static void onCaptured(ServerLevel level, Queen queen) {
        QueenInhibitionService.severFromHives(queen);
    }

    /**
     * A queen came into the world by a player's hand (egg, command, bucket, dispenser), or molted into a queen. She
     * gets the arrival grace only outside every hive's slab, and never when she is already a hive-location member (a
     * hive-raised daughter), when build-free {@code queenFoundsWherePlaced} is on, or in an End-style dimension.
     */
    public static void startArrivalGrace(Queen queen) {
        if (slabLocationAt(queen.level(), queen.blockPosition()) != null) {
            return;
        }
        // Not where players place queens on purpose: build-free with queenFoundsWherePlaced, and End-style dimensions.
        // This
        // is only the arrival grace; a queen released from captivity there still gets the release grace.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.queenFoundsWherePlaced()) {
            return;
        }
        if (
            queen.level() instanceof ServerLevel serverLevel
                && com.alien.common.gameplay.hive.dimension.EndStyleHiveRules.isEndStyle(serverLevel)
        ) {
            return;
        }
        // A hive-raised daughter never gets it, wherever she molts. Her carried hive-location membership is the signal.
        for (var factionId : Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (com.alien.common.gameplay.hive.id.HiveLocationIds.isHiveLocationId(factionId)) {
                return;
            }
        }
        queen.startCaptiveGrace(RELEASE_GRACE_TICKS, false);
    }

    /**
     * Per-tick bookkeeping, owned by the queen. Starts her grace the tick she goes from captive to free, and clears out
     * the personal claim an old save may still be carrying.
     */
    public static void tick(Queen queen) {
        if (!(queen.level() instanceof ServerLevel level)) {
            return;
        }

        var captive = isCaptive(queen);
        if (queen.wasCaptive() && !captive) {
            var byKin = queen.consumeFreedByKin();

            // Released by anyone inside the slab of the hive still holding her seat, she takes her throne back at once
            // (the same
            // restore a kin rescue does) and needs no grace. Released anywhere else: unchanged.
            if (!byKin && tryRestoreToOriginalHive(queen, kinSlabLocation(queen))) {
                queen.setWasCaptive(false);
                return;
            }

            queen.startCaptiveGrace(byKin ? RESCUE_GRACE_TICKS : RELEASE_GRACE_TICKS, byKin);
            Alien.LOGGER.info(
                "Captivity: queen {} is free ({}) - {}s before she may join, found or dig",
                queen.getUUID(),
                byKin ? "freed by her kin" : "released",
                (byKin ? RESCUE_GRACE_TICKS : RELEASE_GRACE_TICKS) / 20
            );
        }
        queen.setWasCaptive(captive);

        // Old worlds: an inhibited queen may still own the personal one-chunk claim, and a queen chained earlier was
        // never
        // severed. Once per load is enough.
        if (captive && !queen.isLegacyCaptivityChecked() && queen.tickCount % 20 == 0) {
            queen.setLegacyCaptivityChecked(true);
            QueenInhibitionService.tearDownLegacyPersonalClaim(level, queen);
            QueenInhibitionService.severFromHives(queen);
        }
    }

    // ---- shackles ----

    /** Players within this distance hear about it when she breaks a chain herself. */
    private static final double SHACKLE_ALERT_RANGE = 64.0;

    public static final String SHACKLES_BROKEN_KEY = "message.avp_alien.capture_chain.shackles_broken";

    /**
     * Chat message "The queen breaks her shackles" when she breaks a chain herself (straining, attacking, an impossible
     * rig on load), not when her kin free her. Chat rather than the action bar so it is still there later.
     */
    public static void announceShacklesBroken(Queen queen) {
        if (!(queen.level() instanceof ServerLevel level)) {
            return;
        }
        var message = net.minecraft.network.chat.Component.translatableWithFallback(
            SHACKLES_BROKEN_KEY,
            "The queen breaks her shackles"
        );
        var rangeSqr = SHACKLE_ALERT_RANGE * SHACKLE_ALERT_RANGE;
        for (var player : level.players()) {
            if (player.distanceToSqr(queen) <= rangeSqr) {
                player.sendSystemMessage(message);
            }
        }
        level.playSound(null, queen.blockPosition(), SoundEvents.CHAIN_BREAK, SoundSource.HOSTILE, 1.2F, 0.7F);
    }

    // ---- rescue ----

    /**
     * A rescuer that has reached her tears the inhibitor off; it drops where she stands, as a player's pry-off does.
     * Credited to her kin, so she gets the 30-second grace.
     */
    public static void tearOffInhibitor(LivingEntity rescuer, Queen queen) {
        if (!queen.isInhibited() || !(queen.level() instanceof ServerLevel level)) {
            return;
        }
        rescuer.swing(InteractionHand.MAIN_HAND);
        queen.markFreedByKin();
        queen.setInhibited(false);
        QueenInhibitionService.onReleased(level, queen);
        queen.spawnAtLocation(com.alien.common.registry.init.item.AlienItems.INHIBITOR.get());
        level.playSound(null, queen.blockPosition(), SoundEvents.CHAIN_BREAK, SoundSource.HOSTILE, 1.0F, 1.2F);
        Alien.LOGGER.info("Captivity: kin tore the inhibitor off queen {}", queen.getUUID());
    }

    /** Close enough to her body to tear at her. Measured against her hitbox, so her size does not matter. */
    public static boolean canReach(LivingEntity rescuer, Queen queen) {
        return queen.getBoundingBox().inflate(2.0).intersects(rescuer.getBoundingBox());
    }

    /**
     * One rescue strike: the rescuer swings at the anchor and rolls {@code chance} against the chain on it. On success
     * the chain comes off and the anchor stays for the captor's next attempt. Credits her kin, which earns the short
     * grace.
     *
     * @return true if the chain broke
     */
    public static boolean strikeChain(LivingEntity rescuer, BlockPos anchorPos, double chance) {
        var level = rescuer.level();
        if (level.isClientSide || !(level.getBlockEntity(anchorPos) instanceof AnchorBlockEntity anchor)) {
            return false;
        }
        if (!anchor.hasChain()) {
            return false;
        }
        rescuer.swing(InteractionHand.MAIN_HAND);
        if (rescuer instanceof Mob mob) {
            mob.getLookControl().setLookAt(anchorPos.getX() + 0.5, anchorPos.getY() + 0.5, anchorPos.getZ() + 0.5);
        }
        level.playSound(null, anchorPos, SoundEvents.CHAIN_HIT, SoundSource.HOSTILE, 0.8F, 0.8F);
        if (rescuer.getRandom().nextDouble() >= chance) {
            return false;
        }
        var boundId = anchor.getBoundMobId();
        if (boundId != null && level instanceof ServerLevel serverLevel && serverLevel.getEntity(boundId) instanceof Queen queen) {
            queen.markFreedByKin();
        }
        anchor.release(
            "struck off by a rescuer: "
                + net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(rescuer.getType())
                + " at "
                + rescuer.blockPosition().toShortString()
        );
        return true;
    }

    /**
     * If {@code here} is the hive she was taken from (its rescue campaign names her and her seat is still free), she is
     * put back on its throne as founder and the campaign closes.
     *
     * @return true if she was restored
     */
    public static boolean tryRestoreToOriginalHive(Queen queen, @Nullable HiveLocation here) {
        if (here == null || !here.isAlive() || here.founderId() != null) {
            return false;
        }
        var campaign = here.rescueCampaign();
        // An End-style hive records no campaign (no convoys there), so in the End any empty throne of her own strain
        // takes her back - the same rule as a summoned queen taking over an End hive.
        var endTakeover = campaign == null
            && here.isEndStyleHive()
            && java.util.Objects.equals(here.lineageVariantOrNull(), queen.getVariant());
        if (!endTakeover && (campaign == null || !queen.getUUID().equals(campaign.queenUuid()))) {
            return false;
        }
        if (!mayJoinHive(queen)) {
            return false;
        }

        LocationMembership.join(here, queen);
        here.setFounderId(queen.getUUID());
        here.setRescueCampaign(null);
        var faction = Alien.MOD.factions().get(here.lineageFactionId());
        if (faction != null && faction.data() instanceof LineageFactionData lineage) {
            lineage.markDirty();
        }
        Alien.LOGGER.info("Captivity: queen {} is back on the throne of {}", queen.getUUID(), here.id());
        return true;
    }
}
