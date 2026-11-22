package com.alien.common.gameplay.entity.living.alien.xenomorph.empress;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.blib.api.common.entity.v1.EntityUtil;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.blib.api.common.time.v1.Cooldown;
import com.just.core.functional.option.Option;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;

public class EmpressOvipositorManager implements NBTSerializable {

    private final Cooldown ovipositorCreationCooldown;

    private final Empress empress;

    private boolean hadOvipositorLastTick;

    public EmpressOvipositorManager(Empress empress) {
        this.ovipositorCreationCooldown = Cooldown.withCooldownTime("ovipositorCreationCooldownInTicks", Duration.ofMinutes(1));
        this.empress = empress;
    }

    public void tick() {
        if (empress.level().isClientSide) {
            return;
        }

        // Nov 8 - an arena empress grows no egg sack and seats at no founding centre (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(empress)) {
            return;
        }

        ovipositorCreationCooldown.tick();

        var hasOvipositor = hasOvipositor();

        if (!hasOvipositor && hadOvipositorLastTick) {
            ovipositorCreationCooldown.reset();
        }

        this.hadOvipositorLastTick = hasOvipositor;

        // Exile is applied to the LOCATION, which can happen while she is unloaded - so the entity-side flag is
        // latched here, the first time she ticks at a remnant. Once latched it is permanent and travels with her
        // even if she wanders off the ruin.
        if (!empress.isExiled()) {
            var location = currentLocation();
            if (location != null && location.isExiled()) {
                empress.exile();
                return;
            }
        } else if (hasOvipositor) {
            // Defensive: an exiled empress must never be wearing one.
            abandonOvipositor();
            return;
        }

        if (hasOvipositor) {
            // Oct 24 - a sack grown while she was still FOUNDING settles the founding. If it grew off-centre (every
            // forced empress before this fix - the sack gate only asked for "within a chunk of the centre"), it is
            // dropped once so she can walk to the centre and grow it there; seated, it simply ends founding mode.
            var founding = foundingLocationOrNull();
            if (founding != null) {
                if (!com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled() && !isSeated(founding)) {
                    com.alien.Alien.LOGGER.info(
                        "Empress {} grew her sack off the centre of her founding hive - dropping it to re-seat",
                        empress.getUUID()
                    );
                    abandonOvipositor();
                    return;
                }
                founding.setReproductiveEstablished(true);
            }

            getOvipositor().ifSome(ovipositor -> {
                ovipositor.setYRot(
                    empress.getYRot()
                        + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES
                ); // keep the model offset every tick
                ovipositor.setXRot(empress.getXRot());
                // Body rotation.
                ovipositor.yBodyRot = empress.yBodyRot
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES; // sack
                                                                                                                                     // model
                                                                                                                                     // offset
                                                                                                                                     // -
                                                                                                                                     // one
                                                                                                                                     // shared
                                                                                                                                     // dial
                // Head rotation.
                ovipositor.yHeadRot = empress.yHeadRot
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES;
            });
            return;
        }

        // Oct 24 - a FOUNDING empress takes the centre of her new hive before her sack forms, exactly as the queen
        // does (see seatAtFoundingCentre). Only once the cheap gates pass, so she is not moved while fighting, on
        // cooldown or poisoned.
        var founding = foundingLocationOrNull();
        if (founding != null) {
            if (foundingCoreStillExcavating(founding)) {
                return;
            }
            if (readyToSit()) {
                seatAtFoundingCentre(founding);
            }
        }

        if (!canCreateOvipositor()) {
            return;
        }

        if (!tryPayCreationCost()) {
            return;
        }

        createOvipositor();
        ovipositorCreationCooldown.reset();

        // The hive is now reproductive - founding mode ends, exactly as it does when a queen's sack forms. Without
        // this a forced empress's hive stayed a "founding" hive forever.
        if (founding != null) {
            founding.setReproductiveEstablished(true);
        }
    }

    /** How close to the centre (blocks, horizontally) already counts as seated - the queen's founding-move radius. */
    private static final double SEATED_RADIUS = 2.5;

    /**
     * The hive this empress is FOUNDING: she is its founder and it is not reproductive yet. Null otherwise.
     * <p>
     * Resolved by founder over the registry, not by her chunk, so it still answers when she is standing outside the
     * centre chunk - which is the whole problem being solved.
     * </p>
     */
    private @Nullable HiveLocation foundingLocationOrNull() {
        var empressId = empress.getUUID();
        var dimension = empress.level().dimension();

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (
                location.isAlive()
                    && empressId.equals(location.founderId())
                    && !location.reproductiveEstablished()
                    && location.dimension().equals(dimension)
            ) {
                return location;
            }
        }

        return null;
    }

    /** The cheap half of canCreateOvipositor - everything except her footing and the room. */
    private boolean readyToSit() {
        return !empress.isExiled()
            && empress.getTarget() == null
            && AlienVariantTypes.getFor(empress.getVariant()).canReproduce()
            && !empress.isPoisoned()
            && !ovipositorCreationCooldown.isActive();
    }

    /**
     * The same rule as the queen's: "the eggsack cannot form until the core is carved". Build-free never excavates, so
     * nothing there may wait on excavation.
     */
    private static boolean foundingCoreStillExcavating(HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()) {
            return false;
        }

        var carveSite = location.activeCarveSite();
        if (carveSite != null) {
            return carveSite.isFoundingCore() && !carveSite.isFullyExcavated();
        }
        return location.hasActiveCarveSite(); // loaded from save, not hydrated yet - wait for it
    }

    /**
     * Puts a founding empress in the middle of her new chamber, on its floor, before her sack forms.
     * <p>
     * [stated] Oct 24 - "she doesnt center when making a hive when forced like the queen will". The queen has two
     * things the empress never had: a walk-to-centre goal while founding (now added to EmpressGOAP as well) and, as the
     * backstop, a snap to the centre chunk's middle on the hive floor at the moment her sack is about to form
     * (OvipositorManager.prepareFoundingChamberIfNeeded). The empress's sack gate only asked for "within one chunk of
     * the centre", so a forced empress grew her sack wherever she happened to be - in the tester's video eight blocks
     * above the floor and nine off centre, in the cave above her own chamber.
     * </p>
     * <p>
     * Same placement as the queen: the centre chunk's middle, standing on the hive floor. If that floor is not her
     * strain's resin, a 6-block-radius pad of her strain's resin bone is laid first, as the queen's is - the sack's
     * support probes need it. Unlike the queen's pad it costs no biomass: an empress's royal chamber is already free
     * ([stated] "the carving biomass for royal chamber is free for empress").
     * </p>
     * <ul>
     * <li>Only within a chunk of the centre, the same reach as the sack gate; further out the founding-move goal walks
     * her in, and nothing is teleported across the world.</li>
     * <li>Never in build-free mode, where every royal founds and stays where she stands.</li>
     * <li>Once seated (within 2.5 blocks, on the floor) this does nothing, so it never fights her own movement.</li>
     * </ul>
     */
    private void seatAtFoundingCentre(HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled() || !isNearHiveCenter(location)) {
            return;
        }

        if (isSeated(location)) {
            return;
        }

        var centreChunk = new ChunkPos(location.centerPos());
        var centreX = centreChunk.getMiddleBlockX() + 0.5;
        var centreZ = centreChunk.getMiddleBlockZ() + 0.5;
        var floorY = location.hiveFloorY();
        var standY = floorY + 1;
        var dx = empress.getX() - centreX;
        var dz = empress.getZ() - centreZ;

        stampFoundingFloorIfNeeded(centreChunk, floorY);

        empress.moveTo(centreX, standY, centreZ, empress.getYRot(), empress.getXRot());
        empress.getNavigation().stop();

        com.alien.Alien.LOGGER.info(
            "Empress {} took the centre of her founding hive at {} (was {} blocks off)",
            empress.getUUID(),
            BlockPos.containing(centreX, standY, centreZ),
            (int) Math.sqrt(dx * dx + dz * dz)
        );
    }

    /**
     * Within 2.5 blocks of the centre chunk's middle, standing on (or a block off) the hive floor.
     * <p>
     * ⚠ The block of vertical slack is deliberate: a vein or carpet on the floor lifts her a fraction, and an exact-Y
     * test would then call a seated empress unseated - and the sack rule above would drop her sack every minute.
     * </p>
     */
    private boolean isSeated(HiveLocation location) {
        var centreChunk = new ChunkPos(location.centerPos());
        var dx = empress.getX() - (centreChunk.getMiddleBlockX() + 0.5);
        var dz = empress.getZ() - (centreChunk.getMiddleBlockZ() + 0.5);
        return dx * dx + dz * dz <= SEATED_RADIUS * SEATED_RADIUS
            && Math.abs(empress.getBlockY() - (location.hiveFloorY() + 1)) <= 1;
    }

    /** A disc of her strain's resin bone on the chamber floor, filling any cell that is not already her resin. */
    private void stampFoundingFloorIfNeeded(ChunkPos centreChunk, int floorY) {
        var level = empress.level();
        var resinTag = AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag();
        var floorState = strainResinBone().defaultBlockState();
        var centreX = centreChunk.getMiddleBlockX();
        var centreZ = centreChunk.getMiddleBlockZ();
        var radius = 6;
        var radiusSq = radius * radius;
        var pos = new BlockPos.MutableBlockPos();

        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                pos.set(centreX + dx, floorY, centreZ + dz);
                if (!level.getBlockState(pos).is(resinTag)) {
                    level.setBlock(pos, floorState, 3);
                }
            }
        }
    }

    /** Her own strain's resin bone - the queen's founding floor block (OvipositorManager.strainResinBone). */
    private net.minecraft.world.level.block.Block strainResinBone() {
        var type = AlienVariantTypes.getFor(empress.getVariant());

        if (type == AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.ABERRANT_RESIN_BONE.get();
        }
        if (type == AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.NETHER_RESIN_BONE.get();
        }
        if (type == AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.IRRADIATED_RESIN_BONE.get();
        }

        return com.alien.common.registry.init.block.AlienResinBlocks.RESIN_BONE.get();
    }

    /**
     * Where a laid egg appears, as (LATERAL, VERTICAL, FORWARD) from her body facing.
     * <p>
     * Was {@code (6, 0, 2.5)} - the queen's numbers, copied verbatim exactly like the ride offset in
     * {@code Empress.positionRider} was.
     * <p>
     * CORRECTED EMPIRICALLY, from markers he placed in-world: gold where the queen values put the egg, diamond where my
     * first correction put it. The diamond landed FURTHER from the sack's exit than the gold, so the offset had to move
     * the OPPOSITE way - these are the queen values shifted by the same magnitude in the other direction.
     * <p>
     * My reasoning for the first attempt was that the egg offset and the ride offset are both measured from the royal,
     * so shifting the egg by however much the ride shifted would keep the egg in the same spot ON the sack. The
     * in-world result says otherwise, which means the exit does NOT sit at the same place on her sack as it does on the
     * queen's - her sack is longer (tail tip 247.1u against the queen's 190.8u) and reshaped.
     * <p>
     * So this is a measured correction, not a derived one, and it is only as good as the two markers. Naming the exit
     * bone would settle it exactly, the way queenattachcube settled the ride offset in a single pass.
     */
    /**
     * ⚠ SECOND MEASURED CORRECTION (28 Aug). Eggs were landing one block off in world X with the empress at yaw
     * 231.48611 - gold marker at [-12535, 39, -2410], the sack's exit at [-12536, 39, -2410].
     * <p>
     * Decomposed against the REAL parameter meaning rather than the names: EntityUtil.getRelativePosition takes (LEFT,
     * UP, BACKWARD) and NEGATES the third, so "forward" here is really a backward offset. At that yaw the one-block -X
     * error resolves to LEFT +0.6227 and BACKWARD +0.7825.
     * </p>
     * <p>
     * ⚠⚠ STILL A MEASURED PATCH, NOT A DERIVED ONE - the same caveat the previous correction carried, and it drifted.
     * The permanent fix is a marker cube in empress_ovipositor.geo at the exit, the way queenattachcube settled the
     * ride offset in one pass. Until that exists this will keep needing re-measuring.
     * </p>
     */
    private static final double EGG_LAY_LATERAL = 9.5480;

    private static final double EGG_LAY_VERTICAL = 0.0;

    /**
     * See EGG_LAY_LATERAL. 3.026 + 0.7825, from the same measurement. This is the BACKWARD param, negated inside
     * getRelativePosition.
     */
    private static final double EGG_LAY_FORWARD = 3.8085;

    public Vec3 getEggLayingPosition() {
        return EntityUtil.getRelativePosition(empress, EGG_LAY_LATERAL, EGG_LAY_VERTICAL, EGG_LAY_FORWARD);
    }

    public @Nullable Ovipositor getOvipositorOrNull() {
        return (Ovipositor) empress.getPassengers()
            .stream()
            .filter(passenger -> passenger.getType() == AlienEntityTypes.EMPRESS_OVIPOSITOR.get())
            .findFirst()
            .orElse(null);
    }

    public Option<Ovipositor> getOvipositor() {
        return Option.ofNullable(getOvipositorOrNull());
    }

    public boolean hasOvipositor() {
        return getOvipositorOrNull() != null;
    }

    public void abandonOvipositor() {
        getOvipositor().ifSome(ovipositor -> {
            ovipositor.stopRiding();
            ovipositor.discard();
        });
        for (var passenger : List.copyOf(empress.getPassengers())) {
            if (passenger.getType() == AlienEntityTypes.EMPRESS_OVIPOSITOR.get()) {
                passenger.stopRiding();
                passenger.discard();
            }
        }
        if (!empress.level().isClientSide) {
            var area = empress.getBoundingBox().inflate(8.0D);
            for (var ovipositor : empress.level().getEntitiesOfClass(Ovipositor.class, area)) {
                if (ovipositor.getVehicle() == empress || ovipositor.distanceToSqr(empress) <= 16.0D) {
                    ovipositor.stopRiding();
                    ovipositor.discard();
                }
            }
        }
    }

    private void createOvipositor() {
        var ovipositor = AlienEntityTypes.EMPRESS_OVIPOSITOR.get().create(empress.level());

        if (ovipositor != null) {
            ovipositor.moveTo(
                empress.position(),
                empress.getYRot()
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES,
                empress.getXRot()
            );
            ovipositor.startRiding(empress, true);

            // Body rotation.
            ovipositor.yBodyRot = empress.yBodyRot
                + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES; // sack
                                                                                                                                 // model
                                                                                                                                 // offset
                                                                                                                                 // -
                                                                                                                                 // one
                                                                                                                                 // shared
                                                                                                                                 // dial
            // Head rotation.
            ovipositor.yHeadRot = empress.yHeadRot;

            empress.level().addFreshEntity(ovipositor);

            // Fresh sitting, fresh bar - see Empress.resetDisturbance.
            empress.resetDisturbance();
        }
    }

    private boolean canCreateOvipositor() {
        return !empress.isExiled()
            && empress.getTarget() == null
            && AlienVariantTypes.getFor(empress.getVariant()).canReproduce()
            && !empress.isPoisoned()
            && !ovipositorCreationCooldown.isActive()
            && isStandingOnVariantResin()
            && hasEnoughLocalSupport()
            && canOvipositorFit();
    }

    private boolean isStandingOnVariantResin() {
        return empress.level()
            .getBlockState(empress.blockPosition().below())
            .is(AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag());
    }

    private boolean hasEnoughLocalSupport() {
        var location = currentLocation();
        if (location == null || !location.isAlive()) {
            return false;
        }
        // ⭐ SAME SEAT RULE AS THE QUEEN. An empress who has not been seated as this location's founder has not
        // established here yet, and an unseated royal laying on someone else's (or nobody's) resin is the same
        // bug in a bigger body - she just has a higher bar to clear otherwise, which is why it never showed.
        var founderId = location.founderId();
        if (founderId == null || !founderId.equals(empress.getUUID())) {
            return false;
        }
        if (!isNearHiveCenter(location)) {
            return false;
        }
        var bossBar = location.bossBar();
        if (bossBar != null && bossBar.isAngry()) {
            return false;
        }
        var loadedXenoCount = location.loadedMembersByType()
            .entrySet()
            .stream()
            .filter(entry -> entry.getKey().is(AlienEntityTypeTags.XENOMORPHS))
            .mapToInt(entry -> entry.getValue().size())
            .sum();
        return loadedXenoCount > 2;
    }

    private boolean tryPayCreationCost() {
        var location = currentLocation();
        if (location == null || !location.isAlive()) {
            return false;
        }

        var cost = HiveLocationRegistry.INSTANCE.config().ovipositorCreationBiomassCost();
        if (cost <= 0) {
            return true;
        }
        if (location.biomass() < cost) {
            return false;
        }

        location.setBiomass(location.biomass() - cost);
        return true;
    }

    private @Nullable HiveLocation currentLocation() {
        return HiveLocationRegistry.INSTANCE.getByChunk(empress.level().dimension(), new ChunkPos(empress.blockPosition()));
    }

    private boolean isNearHiveCenter(HiveLocation location) {
        var centerChunk = new ChunkPos(location.centerPos());
        var empressChunk = new ChunkPos(empress.blockPosition());
        var dx = Math.abs(centerChunk.x - empressChunk.x);
        var dz = Math.abs(centerChunk.z - empressChunk.z);
        return Math.max(dx, dz) <= 1;
    }

    /**
     * Support probes MEASURED, no longer the queen's verbatim (they were 1.5/2.5, -2/2, 5.7/8.25, 0/7 - her exact
     * four). Correction applied: the SEAT-CUBE DELTA (+2.9253 lateral, +0.526 forward blocks), the same rule that fixed
     * the ride offset and the egg-laying position, and it is verified three independent ways: (1) his in-world
     * gold/diamond egg markers settled the sign and magnitude; (2) the ride seat (queenattachcube) moved by exactly
     * this in the geo; (3) measured differentially for THIS fix, the throne and outer support families' ground feet
     * moved by exactly (+2.92, +0.53) blocks between ovipositor.geo and empress_ovipositor.geo - the support structure
     * shifted RIGIDLY with the model re-centering, so the queen's probe pattern translated by the seat delta lands on
     * her actual supports.
     * <p>
     * The REAR support family alone reshaped beyond the rigid move (her sack is longer, 247.1u vs 190.8u tail tip).
     * Measured empress rear feet, model units /16, for a one-pass in-game fine-tune of the far/back probes if they ever
     * misbehave: left rear (3.92, 0.37), right rear (0.15, 4.74).
     */
    private boolean canOvipositorFit() {
        var leftBottomSupport = EntityUtil.getRelativePosition(empress, 4.4253, 0, 3.026);
        var rightBottomSupport = EntityUtil.getRelativePosition(empress, 0.9253, 0, 2.526);
        var farLeftBottomSupport = EntityUtil.getRelativePosition(empress, 8.6253, 0, 8.776);
        var backBottomSupport = EntityUtil.getRelativePosition(empress, 2.9253, 0, 7.526);

        return canOvipositorSupportExistAt(leftBottomSupport)
            && canOvipositorSupportExistAt(rightBottomSupport)
            && canOvipositorSupportExistAt(farLeftBottomSupport)
            && canOvipositorSupportExistAt(backBottomSupport)
            && isEggLayingPositionValid();
    }

    private boolean isEggLayingPositionValid() {
        var eggLayingPosition = getEggLayingPosition();
        var blockState = empress.level().getBlockState(BlockPos.containing(eggLayingPosition));
        var isClearForEgg = blockState.isAir() || blockState.canBeReplaced();

        return isClearForEgg && EntityUtil.canMobSeeBlock(empress, eggLayingPosition);
    }

    private boolean canOvipositorSupportExistAt(Vec3 vec3) {
        var blockPos = BlockPos.containing(vec3);

        var isSupported = false;
        var stepsDown = 0;

        while (!isSupported && stepsDown < 4) {
            blockPos = blockPos.below();
            var blockState = empress.level().getBlockState(blockPos);

            var aboveBlockState = empress.level().getBlockState(blockPos.above());
            isSupported = (aboveBlockState.isAir() || aboveBlockState.canBeReplaced())
                && blockState.is(AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag());

            stepsDown++;
        }

        return isSupported && EntityUtil.canMobSeeBlock(empress, vec3);
    }

    @Override
    public void load(CompoundTag compoundTag) {
        ovipositorCreationCooldown.load(compoundTag);
    }

    @Override
    public void save(CompoundTag compoundTag) {
        ovipositorCreationCooldown.save(compoundTag);
    }
}
