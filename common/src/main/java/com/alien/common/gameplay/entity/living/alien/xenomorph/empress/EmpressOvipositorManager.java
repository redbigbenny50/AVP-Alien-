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

        // An arena empress grows no egg sack and seats at no founding centre (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(empress)) {
            return;
        }

        ovipositorCreationCooldown.tick();

        var hasOvipositor = hasOvipositor();

        if (!hasOvipositor && hadOvipositorLastTick) {
            ovipositorCreationCooldown.reset();
        }

        this.hadOvipositorLastTick = hasOvipositor;

        // Exile is applied to the location, possibly while she is unloaded, so latch the entity flag the first time
        // she ticks at a remnant. It stays with her if she wanders off.
        if (!empress.isExiled()) {
            var location = currentLocation();
            if (location != null && location.isExiled()) {
                empress.exile();
                return;
            }
        } else if (hasOvipositor) {
            // An exiled empress must never wear a sack.
            abandonOvipositor();
            return;
        }

        if (hasOvipositor) {
            // A sack grown while founding ends founding mode. If it grew off-centre it is dropped once so she can walk
            // to the centre and grow it there.
            var founding = foundingLocationOrNull();
            if (founding != null) {
                if (!com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(founding) && !isSeated(founding)) {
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
                ); // Keep the model offset every tick.
                ovipositor.setXRot(empress.getXRot());
                // Body rotation, plus the sack model offset (one shared dial).
                ovipositor.yBodyRot = empress.yBodyRot
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES;
                // Head rotation.
                ovipositor.yHeadRot = empress.yHeadRot
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES;
            });
            return;
        }

        // A founding empress takes the centre of her new hive before her sack forms, like the queen. Only once the
        // cheap gates pass, so she isn't moved while fighting, on cooldown or poisoned.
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

        // The hive is now reproductive, ending founding mode as a queen's sack does.
        if (founding != null) {
            founding.setReproductiveEstablished(true);
        }
    }

    /** How close to the centre (blocks, horizontally) counts as seated; the queen's founding-move radius. */
    private static final double SEATED_RADIUS = 2.5;

    /**
     * The hive this empress is founding (she is its founder and it isn't reproductive yet), or null. Resolved by
     * founder, not by her chunk, so it works when she is outside the centre chunk.
     */
    private @Nullable HiveLocation foundingLocationOrNull() {
        var empressId = empress.getUUID();
        var dimension = empress.level().dimension();

        for (var location : HiveLocationRegistry.INSTANCE.foundedBy(empressId)) {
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

    /** The cheap half of canCreateOvipositor: everything except her footing and the room. */
    private boolean readyToSit() {
        return !empress.isExiled()
            && empress.getTarget() == null
            && AlienVariantTypes.getFor(empress.getVariant()).canReproduce()
            && !empress.isPoisoned()
            && !ovipositorCreationCooldown.isActive();
    }

    /** Same rule as the queen's: the eggsack can't form until the core is carved. Build-free never excavates. */
    private static boolean foundingCoreStillExcavating(HiveLocation location) {
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return false;
        }

        var carveSite = location.activeCarveSite();
        if (carveSite != null) {
            return carveSite.isFoundingCore() && !carveSite.isFullyExcavated();
        }
        return location.hasActiveCarveSite(); // Loaded from save and not hydrated yet: wait for it.
    }

    /**
     * Seats a founding empress in the middle of her new chamber, on its floor, before her sack forms (as the queen's
     * OvipositorManager does). Lays a 6-block disc of her strain's resin bone first if needed, at no biomass cost. Only
     * within a chunk of the centre, and does nothing once seated. In build-free mode she is not moved: the queen's
     * build-free pad is laid under her where she stands instead.
     */
    private void seatAtFoundingCentre(HiveLocation location) {
        // Build-free: no chamber to seat her in, so lay the same resin pad under her that a build-free queen gets. Her
        // sack needs resin under her and at its support points, and spreading resin is locked until the sack forms.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            if (!isStandingOnVariantResin()) {
                // A pad that laid nothing under her (a protected floor) is not rescanned every tick: again only once
                // she moves or the retry time passes.
                var now = empress.level().getGameTime();
                var feet = empress.blockPosition();
                if (
                    feet.equals(buildFreePadTriedAt)
                        && now
                            - buildFreePadTriedTime < com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.BUILD_FREE_PAD_RETRY_TICKS
                ) {
                    return;
                }
                com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.stampBuildFreePad(
                    empress.level(),
                    feet,
                    strainResinBone().defaultBlockState(),
                    AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag()
                );
                if (isStandingOnVariantResin()) {
                    buildFreePadTriedAt = null;
                } else {
                    buildFreePadTriedAt = feet.immutable();
                    buildFreePadTriedTime = now;
                }
            }
            return;
        }
        if (!isNearHiveCenter(location)) {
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
     * Within 2.5 blocks of the centre chunk's middle, standing on or a block above the hive floor. The vertical slack
     * stops a vein or carpet underfoot from reading as unseated and dropping her sack.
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
                var existing = level.getBlockState(pos);
                // Bedrock, protected blocks and anything holding things stay (HiveBlockProtection).
                if (
                    !existing.is(resinTag)
                        && !com.alien.common.gameplay.hive.structure.HiveBlockProtection.skipForStamp(level, pos, existing)
                ) {
                    level.setBlock(pos, floorState, 3);
                }
            }
        }
    }

    /** Her strain's resin bone, the queen's founding floor block (OvipositorManager.strainResinBone). */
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
     * Where a laid egg appears, as offsets from her body facing. Passed to EntityUtil.getRelativePosition, which takes
     * (LEFT, UP, BACKWARD) and negates the third. Measured in-world, not derived; a marker cube at the exit in
     * empress_ovipositor.geo (like queenattachcube for the ride offset) would settle it exactly.
     */
    private static final double EGG_LAY_LATERAL = 9.5480;

    private static final double EGG_LAY_VERTICAL = 0.0;

    /** See EGG_LAY_LATERAL. The backward offset, negated inside getRelativePosition. */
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
                // Only her own kind of sack, and never one riding another royal: a queen's sack nearby (a plain
                // Ovipositor, which the class query also returns) must survive her death.
                if (ovipositor.getType() != AlienEntityTypes.EMPRESS_OVIPOSITOR.get()) {
                    continue;
                }
                var vehicle = ovipositor.getVehicle();
                if (vehicle == empress || (vehicle == null && ovipositor.distanceToSqr(empress) <= 16.0D)) {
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

            // Body rotation, plus the sack model offset (one shared dial).
            ovipositor.yBodyRot = empress.yBodyRot
                + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.OVIPOSITOR_YAW_OFFSET_DEGREES;
            // Head rotation.
            ovipositor.yHeadRot = empress.yHeadRot;

            empress.level().addFreshEntity(ovipositor);

            // Fresh sitting, fresh bar; see Empress.resetDisturbance.
            empress.resetDisturbance();
        }
    }

    private boolean canCreateOvipositor() {
        return !empress.isExiled()
            && empress.getTarget() == null
            && AlienVariantTypes.getFor(empress.getVariant()).canReproduce()
            && !empress.isPoisoned()
            && !ovipositorCreationCooldown.isActive()
            && hasSackFootingUnderfoot()
            && hasEnoughLocalSupport()
            && canOvipositorFit();
    }

    /** Where a build-free pad last left her without footing, and when. Not saved: a retry after a load is fine. */
    private @Nullable BlockPos buildFreePadTriedAt;

    private long buildFreePadTriedTime;

    /** True when her current hive is build-free, where a protected floor also counts as footing (see the queen's). */
    private boolean isBuildFreeFounder() {
        var location = currentLocation();
        return location != null && com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location);
    }

    private boolean hasSackFootingUnderfoot() {
        if (isStandingOnVariantResin()) {
            return true;
        }
        var below = empress.blockPosition().below();
        return com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.isSackFooting(
            empress.level(),
            below,
            empress.level().getBlockState(below),
            AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag(),
            isBuildFreeFounder()
        );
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
        // Same seat rule as the queen: an empress not seated as this location's founder hasn't established here yet.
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
        // A build-free hive spawns nothing until her sack forms, so while founding there is no one to wait for.
        return loadedXenoCount > 2
            || (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.reproductiveEstablished());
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
     * Support probes, measured: the queen's pattern shifted by the seat-cube delta (+2.9253 lateral, +0.526 forward),
     * since the support structure moved rigidly with the model. The rear supports reshaped further; measured empress
     * rear feet (model units /16) for fine-tuning: left rear (3.92, 0.37), right rear (0.15, 4.74).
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
        var resinTag = AlienVariantTypes.getFor(empress.getVariant()).resinBlockTag();
        var buildFreeFounder = isBuildFreeFounder();

        while (!isSupported && stepsDown < 4) {
            blockPos = blockPos.below();
            var blockState = empress.level().getBlockState(blockPos);

            var aboveBlockState = empress.level().getBlockState(blockPos.above());
            isSupported = (aboveBlockState.isAir() || aboveBlockState.canBeReplaced())
                && com.alien.common.gameplay.entity.living.alien.xenomorph.queen.OvipositorManager.isSackFooting(
                    empress.level(),
                    blockPos,
                    blockState,
                    resinTag,
                    buildFreeFounder
                );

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
