package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.Alien;
import com.alien.common.data.AlienVariantTypes;
import com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienEntityTypes;
import com.blib.api.common.entity.v1.EntityUtil;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.blib.api.common.time.v1.Cooldown;
import com.just.core.functional.option.Option;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.List;

public class OvipositorManager implements NBTSerializable {

    /**
     * Yaw applied to the eggsack on top of the royal's facing. Zero on purpose: the sack rides at an offset derived
     * from the seat cube (see {@code Queen.positionRider}), and yawing the model about its origin swings the seat off
     * centre. Orientation is an art decision; if this is ever non-zero, the ride offsets in Queen.positionRider and the
     * empress's OVIPOSITOR_RIDE_LATERAL / _DISTANCE must be rotated to match.
     */
    public static final float OVIPOSITOR_YAW_OFFSET_DEGREES = 0.0F;

    /**
     * How long after losing an eggsack before she can grow another. Started the tick she stops carrying one, so it runs
     * alongside the abandoned sack's own decay rather than after it.
     */
    public static final Duration OVIPOSITOR_REGROWTH_COOLDOWN = Duration.ofSeconds(180);

    private final Cooldown ovipositorCreationCooldown;

    private final Queen queen;

    /** The founding-floor bone block matching a queen's strain. */
    private static net.minecraft.world.level.block.Block strainResinBone(Queen queen) {
        var type = com.alien.common.data.AlienVariantTypes.getFor(queen.getVariant());

        if (type == com.alien.common.data.AlienVariantTypes.ABERRANT) {
            return com.alien.common.registry.init.block.AberrantAlienResinBlocks.ABERRANT_RESIN_BONE.get();
        }
        if (type == com.alien.common.data.AlienVariantTypes.NETHER) {
            return com.alien.common.registry.init.block.NetherAlienResinBlocks.NETHER_RESIN_BONE.get();
        }
        if (type == com.alien.common.data.AlienVariantTypes.IRRADIATED) {
            return com.alien.common.registry.init.block.IrradiatedAlienResinBlocks.IRRADIATED_RESIN_BONE.get();
        }

        return com.alien.common.registry.init.block.AlienResinBlocks.RESIN_BONE.get();
    }

    private boolean hadOvipositorLastTick;

    public OvipositorManager(Queen queen) {
        this.ovipositorCreationCooldown = Cooldown.withCooldownTime(
            "ovipositorCreationCooldownInTicks",
            OVIPOSITOR_REGROWTH_COOLDOWN
        );
        this.queen = queen;
    }

    public void tick() {
        if (queen.level().isClientSide) {
            return;
        }

        // An arena queen grows no egg sack and carves no founding chamber (see ArenaMobs).
        if (com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(queen)) {
            return;
        }

        // A sleeping legacy queen grows nothing. A recovered legacy hive seats her as founder, so every gate below
        // would
        // pass and she would carve, pay for a sack and have it set down again each tick. Nothing runs until she is
        // woken.
        if (queen.isLegacyDormant()) {
            return;
        }

        ovipositorCreationCooldown.tick();

        var hasOvipositor = hasOvipositor();

        if (!hasOvipositor && hadOvipositorLastTick) {
            ovipositorCreationCooldown.reset();
        }

        if (hasOvipositor && !hadOvipositorLastTick) {
            onMounted();
        }

        this.hadOvipositorLastTick = hasOvipositor;

        if (hasOvipositor) {
            // A queen on her eggsack never fights. Anything that should make her fight rouses her off the sack first
            // (Queen.hurt -> abandonOvipositor), so a target held while still on it is always stale.
            if (queen.getTarget() != null) {
                queen.setTarget(null);
                queen.setLastHurtByMob(null);
            }

            // Released: a chained eggsack on a queen no longer inhibited (inhibitor pried off) is dropped.
            if (!queen.isInhibited() && getOvipositor().isSomeAnd(Ovipositor::isChainedEggsack)) {
                logEggsackRemoval("chained eggsack on a no-longer-inhibited queen");
                getOvipositor().ifSome(ovipositor -> ovipositor.discard());
                return;
            }

            // Captured-queen eggsack handling. Reads the persisted anchor count (isFullyBound), not the synced
            // isContained(),
            // which reads 0 for a tick after reload and would tear the eggsack down on every reload.
            if (queen.isInhibited()) {
                // Inhibited but not contained (chains stripped) produces nothing.
                if (!queen.getBindManager().isFullyBound()) {
                    logEggsackRemoval("inhibited but not fully bound (chains stripped)");
                    getOvipositor().ifSome(ovipositor -> ovipositor.discard());
                    return;
                }

                // Inhibited and contained: she belongs on the chained eggsack. If still riding a founding ovipositor,
                // drop it so
                // canCreateChainedEggsack below grows the chained one in its place.
                if (!getOvipositor().isSomeAnd(Ovipositor::isChainedEggsack)) {
                    logEggsackRemoval("captured queen still on her founding eggsack");
                    getOvipositor().ifSome(ovipositor -> ovipositor.discard());
                    return;
                }
            }
            getOvipositor().ifSome(ovipositor -> {
                // Per-tick rotation must use the same model offset as the attach sites, or the sack snaps off-centre a
                // tick later.
                ovipositor.setYRot(queen.getYRot() + OVIPOSITOR_YAW_OFFSET_DEGREES);
                ovipositor.setXRot(queen.getXRot());
                ovipositor.yBodyRot = queen.yBodyRot + OVIPOSITOR_YAW_OFFSET_DEGREES;
                ovipositor.yHeadRot = queen.yHeadRot + OVIPOSITOR_YAW_OFFSET_DEGREES;
            });
            return;
        }

        // Contained captive (four capture chains): grows a chained eggsack instead of a founding ovipositor - no resin,
        // biomass or founding chamber. Runs before the founding prep and normal gate, which don't apply to captives.
        if (canCreateChainedEggsack()) {
            createChainedEggsack();
            ovipositorCreationCooldown.reset();
            return;
        }

        // A convoy daughter is seated at a placeholder centre (the ground, or the seabed). Until DaughterHiveSiting has
        // moved her to a real site, a founding pad or eggsack here would found the hive on the surface for good.
        if (queen.getPendingDaughterLocationId() != null && !queen.isDaughterSitingDone()) {
            return;
        }

        // Founding prep: with a full biomass tank near her center, she prepares the chamber before the creation gate,
        // because canCreateOvipositor() requires the resin floor and room that this prep provides. Runs once.
        prepareFoundingChamberIfNeeded();

        // Same core-carve rule: the eggsack does not form while her founding core is still being excavated.
        if (foundingCoreStillExcavating()) {
            return;
        }

        if (!canCreateOvipositor()) {
            return;
        }

        if (!tryPayCreationCost()) {
            return;
        }

        createOvipositor();
        ovipositorCreationCooldown.reset();
    }

    /**
     * If she is founding, near her center and her founding biomass tank is full, prepares the space the creation gate
     * needs (resin underfoot, clear room) - once - and spends the resin-floor share of the biomass.
     */
    private void prepareFoundingChamberIfNeeded() {
        var location = currentLocation();
        if (
            location == null
                || location.founderId() == null
                // Hers, not merely someone's - see hasSuitableHiveLocation.
                || !location.founderId().equals(queen.getUUID())
                || location.reproductiveEstablished()
                || !isNearHiveCenter(location)
        ) {
            return;
        }
        // The eggsack cannot form until the core is carved. Checked before the standing-on-resin test so resin that
        // ends up
        // under her mid-dig doesn't read as "already prepared".
        if (foundingCoreStillExcavating()) {
            return;
        }

        // Already prepared? (resin already under her)
        if (isStandingOnVariantResin()) {
            return;
        }
        // Tank must be full (the founding target) before committing the prep spend.
        var target = com.alien.common.gameplay.hive.growth.BiomassIncome.foundingBiomassTarget(
            HiveLocationRegistry.INSTANCE.config()
        );
        // End-style dimensions have no biomass generation, so the tank requirement is waived or she would never grow a
        // sack.
        if (!location.isEndStyleHive() && location.biomass() < target) {
            return;
        }

        // Build-free: stamp resin under her own feet and leave her there. hiveFloorY() is the bottom of the band, deep
        // in
        // rock, so the normal path below would bury her.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location) && !location.isEndStyleHive()) {
            // A pad that laid nothing under her (a protected or block-entity floor) is not retried every tick: the
            // scan is 300+ columns. Again only once she moves or BUILD_FREE_PAD_RETRY_TICKS pass.
            var now = queen.level().getGameTime();
            var feet = queen.blockPosition();
            if (feet.equals(buildFreePadTriedAt) && now - buildFreePadTriedTime < BUILD_FREE_PAD_RETRY_TICKS) {
                return;
            }
            stampBuildFreeResinGround(location);
            if (isStandingOnVariantResin()) {
                buildFreePadTriedAt = null;
            } else {
                buildFreePadTriedAt = feet.immutable();
                buildFreePadTriedTime = now;
            }
            return;
        }

        // No hollowing: the carve system has already built the chamber and dome, so only the floor pad is stamped.
        // The stamp replaces the floor layer, so spawners are harvested first (the core skips HiveRouter.place()).
        if (queen.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            com.alien.common.gameplay.hive.structure.HarvestSpawnerCapture.captureBeforeStamp(
                serverLevel,
                location,
                java.util.List.of(new ChunkPos(location.centerPos()))
            );
        }
        stampFoundingResinFloor();

        // Put her at the chunk center on the fresh bone floor so the resin and fit gates pass regardless of where she
        // wandered within the center area.
        var centerChunk = new ChunkPos(location.centerPos());
        queen.moveTo(
            centerChunk.getMiddleBlockX() + 0.5,
            location.hiveFloorY() + 1,
            centerChunk.getMiddleBlockZ() + 0.5,
            queen.getYRot(),
            queen.getXRot()
        );
    }

    /** Left offset of the gEggHole marker on the chained sack, in blocks. */
    private static final double CHAINED_EGG_LAY_LEFT = 5.44;

    /** Backward offset of the same marker. */
    private static final double CHAINED_EGG_LAY_BACKWARD = 2.21;

    /**
     * Where her egg emerges. A captive lays from her chained sack, which has a different shape: the {@code gEggHole}
     * marker in chained_eggsack.geo.json sits 5.44 blocks left and 2.21 behind, against the free ovipositor's 6.0 and
     * 2.5. Height is 0: the egg is laid at her foot level and drops if there's nothing under it.
     */
    public Vec3 getEggLayingPosition() {
        if (queen.isInhibited()) {
            return EntityUtil.getRelativePosition(queen, CHAINED_EGG_LAY_LEFT, 0, CHAINED_EGG_LAY_BACKWARD);
        }

        return EntityUtil.getRelativePosition(queen, 6, 0, 2.5);
    }

    public @Nullable Ovipositor getOvipositorOrNull() {
        return (Ovipositor) queen.getPassengers()
            .stream()
            .filter(passenger -> passenger.getType() == AlienEntityTypes.OVIPOSITOR.get())
            .findFirst()
            .orElse(null);
    }

    public Option<Ovipositor> getOvipositor() {
        return Option.ofNullable(getOvipositorOrNull());
    }

    public boolean hasOvipositor() {
        return getOvipositorOrNull() != null;
    }

    /**
     * The eggsack has just attached: drop whatever she was doing. The graph swap alone doesn't stop a running plan -
     * {@code Agent.update(graph)} only supplies a plan when none is running - so a combat plan from the wide graph
     * would keep executing on the sack. The plan is abandoned here explicitly.
     */
    private void onMounted() {
        var agent = queen.blib$getGOAPAgentOrNull();

        if (agent != null) {
            agent.getBackingAgent().abandonPlan();
        }

        queen.getNavigation().stop();
        queen.setTarget(null);
        queen.setLastHurtByMob(null);
    }

    /**
     * Diagnostic for "the queen got off her eggsack": every server path that ends a ride logs itself. If none logs and
     * she still appears to stand, the problem is client-side. Fires once per removal.
     */
    private void logEggsackRemoval(String reason) {
        Alien.LOGGER.info(
            "Queen eggsack removed at {}: {}. (inhibited={}, fullyBound={}, health={}/{})",
            queen.blockPosition(),
            reason,
            queen.isInhibited(),
            queen.getBindManager().isFullyBound(),
            String.format("%.1f", queen.getHealth()),
            String.format("%.1f", queen.getMaxHealth())
        );
    }

    /**
     * She stands up and leaves the eggsack behind. Dismount only: the sack rots on its own timer
     * ({@link Ovipositor#ABANDONED_LINGER_TICKS}) and yields nothing. The discards in {@link #tick} are captive-state
     * corrections where the sack is being replaced, so they don't go through here.
     */
    public void abandonOvipositor() {
        // Nothing to abandon: this is called on every hit from the rouse path, so skip the log and entity query when
        // she
        // has no sack and no passengers. The orphan sweep below still runs whenever she does.
        if (!queen.hasOvipositor() && queen.getPassengers().isEmpty()) {
            return;
        }

        logEggsackRemoval("abandonOvipositor - she was roused or lost her ability to reproduce");
        getOvipositor().ifSome(Entity::stopRiding);

        for (var passenger : List.copyOf(queen.getPassengers())) {
            if (passenger.getType() == AlienEntityTypes.OVIPOSITOR.get()) {
                passenger.stopRiding();
            }
        }

        if (!queen.level().isClientSide) {
            var area = queen.getBoundingBox().inflate(8.0D);
            for (var ovipositor : queen.level().getEntitiesOfClass(Ovipositor.class, area)) {
                // Only a queen's sack, and never one riding another royal: the class query also returns empress sacks
                // (EmpressOvipositor extends Ovipositor), and unseating one would cost a nearby empress her sack.
                if (ovipositor.getType() != AlienEntityTypes.OVIPOSITOR.get()) {
                    continue;
                }
                var vehicle = ovipositor.getVehicle();
                if (vehicle == queen || (vehicle == null && ovipositor.distanceToSqr(queen) <= 16.0D)) {
                    ovipositor.stopRiding();
                }
            }
        }
    }

    /**
     * Debug-only: runs each ovipositor-creation gate separately and returns a readable pass/fail report for
     * {@code /avp hive here ovipositor}. Creates nothing and spends nothing.
     */
    public String debugReport() {
        if (hasOvipositor()) {
            return "Queen ALREADY HAS an ovipositor (should be laying).";
        }
        // A captive grows the chained eggsack through different gates (canCreateChainedEggsack), so report those
        // instead.
        if (queen.isInhibited() || queen.getBindManager().chainCount() > 0) {
            var chains = queen.getBindManager().chainCount();
            var target = queen.getTarget();
            var captive = new StringBuilder("CAPTIVE queen - chained eggsack gates (all must be true):\n");
            captive.append("  wearing an inhibitor:   ").append(queen.isInhibited()).append('\n');
            captive.append("  chains attached:        ")
                .append(chains)
                .append(" of ")
                .append(QueenBindManager.FULLY_BOUND_CHAINS)
                .append(" needed -> ")
                .append(queen.getBindManager().isFullyBound())
                .append('\n');
            captive.append("  not targeting anything: ").append(target == null);
            if (target != null) {
                captive.append("  (she is targeting ").append(target.getName().getString()).append(')');
            }
            captive.append('\n');
            captive.append("  strain can reproduce:   ")
                .append(AlienVariantTypes.getFor(queen.getVariant()).canReproduce())
                .append('\n');
            captive.append("  regrow wait is over:    ")
                .append(!ovipositorCreationCooldown.isActive())
                .append("  (3 minutes after she loses an eggsack)\n");
            captive.append("  not in a molting cocoon: ").append(!queen.getCocoonManager().shouldRunCocoonAction()).append('\n');
            captive.append("  not an arena queen:     ")
                .append(!com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(queen))
                .append('\n');
            captive.append("  not a sleeping legacy queen: ").append(!queen.isLegacyDormant()).append('\n');
            captive.append("  => can grow it now:     ")
                .append(
                    canCreateChainedEggsack()
                        && !queen.getCocoonManager().shouldRunCocoonAction()
                        && !com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(queen)
                        && !queen.isLegacyDormant()
                );
            return captive.toString();
        }

        var sb = new StringBuilder("Ovipositor gates for nearest queen:\n");
        sb.append("  no target:          ").append(queen.getTarget() == null).append('\n');
        sb.append("  variant canReproduce: ").append(AlienVariantTypes.getFor(queen.getVariant()).canReproduce()).append('\n');
        sb.append("  cooldown ready:     ").append(!ovipositorCreationCooldown.isActive()).append('\n');
        sb.append("  on variant resin:   ").append(isStandingOnVariantResin()).append('\n');
        sb.append("  suitable location:  ").append(hasSuitableHiveLocation()).append('\n');
        sb.append("  ovipositor fits:    ").append(canOvipositorFit()).append('\n');
        sb.append("  => canCreate:       ").append(canCreateOvipositor()).append('\n');
        var loc = currentLocation();
        var cost = HiveLocationRegistry.INSTANCE.config().ovipositorCreationBiomassCost();
        var biomass = loc != null ? loc.biomass() : -1;
        sb.append("  biomass: ")
            .append(biomass)
            .append(" / cost ")
            .append(cost)
            .append(biomass >= cost ? "  (CAN PAY)" : "  (TOO POOR - this is the blocker)");
        return sb.toString();
    }

    private void createOvipositor() {
        // The chamber and floor were prepared before the gate (see prepareFoundingChamberIfNeeded); this just creates
        // the
        // ovipositor and finalizes.
        var ovipositor = AlienEntityTypes.OVIPOSITOR.get().create(queen.level());

        if (ovipositor != null) {
            ovipositor.moveTo(
                queen.position(),
                queen.getYRot() + OVIPOSITOR_YAW_OFFSET_DEGREES,
                queen.getXRot()
            );
            ovipositor.startRiding(queen, true);

            // Body rotation - offset so the sack model sits centered on her (see OVIPOSITOR_YAW_OFFSET_DEGREES).
            ovipositor.yBodyRot = queen.yBodyRot + OVIPOSITOR_YAW_OFFSET_DEGREES;
            // Head rotation.
            ovipositor.yHeadRot = queen.yHeadRot;

            queen.level().addFreshEntity(ovipositor);

            // Fresh sitting, fresh disturbance bar (health lost since she settled). See
            // QueenLifecyclePhaseManager.resetDisturbance for why regeneration can't be relied on to clear it.
            queen.getLifecyclePhaseManager().resetDisturbance();

            // The hive is now reproductive: founding mode ends, the cap reverts to the normal formula and the location
            // may
            // resume claims, resin spread and spawning.
            var loc = currentLocation();
            if (loc != null) {
                loc.setReproductiveEstablished(true);
            }
        }
    }

    /**
     * True while this queen's founding-core carve site is still excavating (or is loaded but not yet hydrated).
     * Everything eggsack-shaped waits on this.
     */
    private boolean foundingCoreStillExcavating() {
        var location = currentLocation();
        if (location == null || location.founderId() == null || location.reproductiveEstablished()) {
            return false;
        }
        // Build-free: nothing is ever excavated, so nothing may wait on excavation. Founding only ends when the
        // ovipositor
        // is created, so a build-free queen waiting on a carve would never lay, and the hive would never get workers.
        if (com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)) {
            return false;
        }

        var carveSite = location.activeCarveSite();
        if (carveSite != null) {
            return carveSite.isFoundingCore() && !carveSite.isFullyExcavated();
        }
        return location.hasActiveCarveSite(); // loaded from save, not yet hydrated - wait for it to resolve
    }

    /**
     * Stamps a resin-bone floor disc at the center chunk's slab floor, in her strain's resin, and spends the
     * resin-floor share of the founding biomass. Gives the ovipositor support points a valid resin surface.
     */
    private void stampFoundingResinFloor() {
        var location = currentLocation();
        if (location == null) {
            return;
        }
        var level = queen.level();
        // Resin bone in her own strain's resin; a normal-strain floor would fail a nether/aberrant/irradiated queen's
        // "on variant resin" and support-point gates.
        var floorState = strainResinBone(queen).defaultBlockState();

        // Anchor the disc to the center chunk's middle at the slab floor, not under the queen, and fill every cell
        // (including cave gaps) so the floor is complete.
        var centerChunk = new ChunkPos(location.centerPos());
        var centerX = centerChunk.getMiddleBlockX();
        var centerZ = centerChunk.getMiddleBlockZ();
        var floorY = location.hiveFloorY();

        // Circular pad, radius 6, sized to cover the ovipositor support-point reach (~8 back / 6 side).
        var radius = 6;
        var radiusSq = radius * radius;
        var resinTag = AlienVariantTypes.getFor(queen.getVariant()).resinBlockTag();
        var pos = new BlockPos.MutableBlockPos();
        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue; // outside the circle
                }
                pos.set(centerX + dx, floorY, centerZ + dz);
                // Fill any cell that isn't already this strain's resin, solid or air; leave existing strain resin
                // alone.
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

        // Spend the resin-floor share of the founding biomass (same as the ovipositor cost, so founding costs 2x).
        var floorCost = HiveLocationRegistry.INSTANCE.config().ovipositorCreationBiomassCost();
        location.setBiomass(Math.max(0, location.biomass() - floorCost));
    }

    /**
     * Build-free founding pad: re-skins the existing ground around her with her strain's resin out to
     * {@link #BUILD_FREE_PAD_RADIUS}, enough to reach every eggsack support point. Nothing is carved, filled or
     * floated: per column only the top solid block with open space above is changed, and empty columns are left alone.
     */
    private void stampBuildFreeResinGround(HiveLocation location) {
        var stamped = stampBuildFreePad(
            queen.level(),
            queen.blockPosition(),
            strainResinBone(queen).defaultBlockState(),
            AlienVariantTypes.getFor(queen.getVariant()).resinBlockTag()
        );

        // Charged only when resin was actually laid: a pad already down (or nowhere to lay one) used to cost the full
        // floor share again on every refill of the founding tank.
        if (stamped > 0) {
            var floorCost = HiveLocationRegistry.INSTANCE.config().ovipositorCreationBiomassCost();
            location.setBiomass(Math.max(0, location.biomass() - floorCost));
        }
    }

    /**
     * The build-free pad itself, shared with the empress: re-skins the ground around {@code feet} out to
     * {@link #BUILD_FREE_PAD_RADIUS}. Per column only the top solid block with open space above is changed (looking a
     * block up and four down), and protected or block-entity blocks are kept. Returns how many blocks were laid.
     */
    public static int stampBuildFreePad(
        net.minecraft.world.level.Level level,
        BlockPos feet,
        net.minecraft.world.level.block.state.BlockState floorState,
        net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> resinTag
    ) {
        var radiusSq = BUILD_FREE_PAD_RADIUS * BUILD_FREE_PAD_RADIUS;
        var pos = new BlockPos.MutableBlockPos();
        var above = new BlockPos.MutableBlockPos();
        var stamped = 0;

        for (var dx = -BUILD_FREE_PAD_RADIUS; dx <= BUILD_FREE_PAD_RADIUS; dx++) {
            for (var dz = -BUILD_FREE_PAD_RADIUS; dz <= BUILD_FREE_PAD_RADIUS; dz++) {
                if (dx * dx + dz * dz > radiusSq) {
                    continue;
                }
                for (var y = feet.getY() + 1; y >= feet.getY() - 4; y--) {
                    pos.set(feet.getX() + dx, y, feet.getZ() + dz);
                    if (!level.hasChunkAt(pos)) {
                        break;
                    }
                    var state = level.getBlockState(pos);
                    if (state.getCollisionShape(level, pos).isEmpty() || !state.getFluidState().isEmpty()) {
                        continue; // still in the open - keep looking down
                    }
                    above.set(pos.getX(), y + 1, pos.getZ());
                    var aboveState = level.getBlockState(above);
                    if (!(aboveState.isAir() || aboveState.canBeReplaced())) {
                        break; // buried - not a floor surface
                    }
                    // Keeps a map maker's #blib:should_not_be_destroyed floors, as carving and cluster stamps do.
                    if (
                        !state.is(resinTag)
                            && !com.alien.common.gameplay.hive.structure.HiveBlockProtection.skipForStamp(level, pos, state)
                    ) {
                        level.setBlock(pos, floorState, 3);
                        stamped++;
                    }
                    break;
                }
            }
        }
        return stamped;
    }

    /** Covers every eggsack support point ({@code canOvipositorFit}). */
    private static final int BUILD_FREE_PAD_RADIUS = 10;

    /** How long a build-free pad that laid nothing under her waits before trying again on the same spot. */
    public static final long BUILD_FREE_PAD_RETRY_TICKS = 200L;

    /**
     * Where a build-free pad last left her without resin underfoot, and when. Not saved: a retry after a load is fine.
     */
    private @Nullable BlockPos buildFreePadTriedAt;

    private long buildFreePadTriedTime;

    /**
     * Footing a founder's sack may stand on: her strain's resin, or, for a build-free founder only, a solid block the
     * pad is never allowed to re-skin (a map maker's protected floor or a block entity). Without that a build-free hive
     * founded on such a floor could never grow its sack.
     */
    public static boolean isSackFooting(
        net.minecraft.world.level.Level level,
        BlockPos pos,
        net.minecraft.world.level.block.state.BlockState state,
        net.minecraft.tags.TagKey<net.minecraft.world.level.block.Block> resinTag,
        boolean buildFreeFounder
    ) {
        if (state.is(resinTag)) {
            return true;
        }
        return buildFreeFounder
            && !state.getCollisionShape(level, pos).isEmpty()
            && com.alien.common.gameplay.hive.structure.HiveBlockProtection.skipForStamp(level, pos, state);
    }

    /** True when her current hive is a build-free one that she founds without carving (not an End hive). */
    private boolean isBuildFreeFounder() {
        var location = currentLocation();
        return location != null
            && com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled(location)
            && !location.isEndStyleHive();
    }

    /**
     * Captive eggsack gate: an inhibited, contained queen with no combat target may grow a chained eggsack. Skips the
     * founding gates (resin, hive center, biomass). She holds no claim, so she lays into her single slot.
     */
    private boolean canCreateChainedEggsack() {
        return queen.isInhibited()
            && queen.getBindManager().isFullyBound()
            && queen.getTarget() == null
            && AlienVariantTypes.getFor(queen.getVariant()).canReproduce()
            && !ovipositorCreationCooldown.isActive();
    }

    /**
     * Creates the chained eggsack: the same ovipositor entity, minted free - no biomass spend and no
     * {@code reproductiveEstablished} flip. The chained look is chosen at render time from her captive state.
     */
    private void createChainedEggsack() {
        // Finish her growth first: ride offsets and support probes are fixed block figures, so a sack on an undersized
        // queen would sit wrong for good.
        queen.getMoltingManager().matureImmediately();

        var ovipositor = AlienEntityTypes.OVIPOSITOR.get().create(queen.level());
        if (ovipositor != null) {
            // Unify yRot / yBodyRot / yHeadRot before attaching, so the eggsack (which copies her rotation) and the
            // client's
            // contained-rotation lock agree exactly.
            var settledYaw = queen.yBodyRot;
            queen.setYRot(settledYaw);
            queen.yBodyRot = settledYaw;
            queen.yHeadRot = settledYaw;

            ovipositor.moveTo(
                queen.position(),
                settledYaw + OVIPOSITOR_YAW_OFFSET_DEGREES,
                queen.getXRot()
            );
            // The mount result must be checked: a refused mount left a loose eggsack and silently restarted her wait. A
            // forced
            // mount can only be refused by another mod cancelling the mount event, so log that and spawn nothing.
            var mounted = ovipositor.startRiding(queen, true);
            if (!mounted) {
                com.alien.Alien.LOGGER.warn(
                    "Captive queen {} at {}: her chained eggsack was REFUSED the mount - another mod cancelled it. No eggsack was made; she tries again in {} s.",
                    queen.getUUID(),
                    queen.blockPosition(),
                    OVIPOSITOR_REGROWTH_COOLDOWN.toSeconds()
                );
                return;
            }
            ovipositor.yBodyRot = settledYaw + OVIPOSITOR_YAW_OFFSET_DEGREES;
            ovipositor.yHeadRot = settledYaw;
            // A captive's eggsack must not despawn while she's contained; the teardown above is the only thing that
            // removes it.
            ovipositor.setPersistenceRequired();
            ovipositor.setChainedEggsack(true);
            queen.level().addFreshEntity(ovipositor);

            // Fresh sitting, fresh disturbance bar. See QueenLifecyclePhaseManager.resetDisturbance.
            queen.getLifecyclePhaseManager().resetDisturbance();

            // If something refused the new entity (a spawn limit, a cancelled join), say so; otherwise she silently
            // retries
            // every three minutes.
            if (!hasOvipositor()) {
                com.alien.Alien.LOGGER.warn(
                    "Captive queen {} at {} tried to grow her chained eggsack but it did not attach - something refused the eggsack entity",
                    queen.getUUID(),
                    queen.blockPosition()
                );
            }
        }
    }

    private boolean canCreateOvipositor() {
        return !queen.isInhibited()
            && queen.getTarget() == null
            && AlienVariantTypes.getFor(queen.getVariant()).canReproduce()
            && !ovipositorCreationCooldown.isActive()
            && hasSackFootingUnderfoot()
            && hasSuitableHiveLocation()
            && canOvipositorFit();
    }

    private boolean hasSackFootingUnderfoot() {
        if (isStandingOnVariantResin()) {
            return true;
        }
        var below = queen.blockPosition().below();
        return isSackFooting(
            queen.level(),
            below,
            queen.level().getBlockState(below),
            AlienVariantTypes.getFor(queen.getVariant()).resinBlockTag(),
            isBuildFreeFounder()
        );
    }

    private boolean isStandingOnVariantResin() {
        return queen.level()
            .getBlockState(queen.blockPosition().below())
            .is(AlienVariantTypes.getFor(queen.getVariant()).resinBlockTag());
    }

    /** The queen must be the seated founder of an alive, calm hive location and standing near its center. */
    private boolean hasSuitableHiveLocation() {
        var location = currentLocation();
        if (location == null || !location.isAlive()) {
            return false;
        }
        // She must be the seated founder of this location, not just in an unowned one: a queen in a claim with a vacant
        // seat would otherwise lay there instead of founding. Every legitimate laying queen is seated by
        // HiveLocationFoundingService, ConvoyArrival, HiveLoadedSpawner or LegacyHiveRecovery.
        var founderId = location.founderId();
        if (founderId == null || !founderId.equals(queen.getUUID())) {
            return false;
        }
        if (!isNearHiveCenter(location)) {
            return false;
        }
        var bossBar = location.bossBar();
        if (bossBar != null && bossBar.isAngry()) {
            return false;
        }
        return true;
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
        return HiveLocationRegistry.INSTANCE.getByChunk(queen.level().dimension(), new ChunkPos(queen.blockPosition()));
    }

    private boolean isNearHiveCenter(HiveLocation location) {
        var centerChunk = new ChunkPos(location.centerPos());
        var queenChunk = new ChunkPos(queen.blockPosition());
        var dx = Math.abs(centerChunk.x - queenChunk.x);
        var dz = Math.abs(centerChunk.z - queenChunk.z);
        return Math.max(dx, dz) <= 1;
    }

    private boolean canOvipositorFit() {
        var leftBottomSupport = EntityUtil.getRelativePosition(queen, 1.5, 0, 2.5);
        var rightBottomSupport = EntityUtil.getRelativePosition(queen, -2, 0, 2);
        var farLeftBottomSupport = EntityUtil.getRelativePosition(queen, 5.7, 0, 8.25);
        var backBottomSupport = EntityUtil.getRelativePosition(queen, 0, 0, 7);

        return canOvipositorSupportExistAt(leftBottomSupport)
            && canOvipositorSupportExistAt(rightBottomSupport)
            && canOvipositorSupportExistAt(farLeftBottomSupport)
            && canOvipositorSupportExistAt(backBottomSupport)
            && isEggLayingPositionValid();
    }

    private boolean isEggLayingPositionValid() {
        var eggLayingPosition = getEggLayingPosition();
        var blockState = queen.level().getBlockState(BlockPos.containing(eggLayingPosition));
        var isClearForEgg = blockState.isAir() || blockState.canBeReplaced();

        return isClearForEgg && EntityUtil.canMobSeeBlock(queen, eggLayingPosition);
    }

    private boolean canOvipositorSupportExistAt(Vec3 vec3) {
        var blockPos = BlockPos.containing(vec3);

        var isSupported = false;
        var stepsDown = 0;
        var resinTag = AlienVariantTypes.getFor(queen.getVariant()).resinBlockTag();
        var buildFreeFounder = isBuildFreeFounder();

        while (!isSupported && stepsDown < 4) {
            blockPos = blockPos.below();
            var blockState = queen.level().getBlockState(blockPos);

            var aboveBlockState = queen.level().getBlockState(blockPos.above());
            isSupported = (aboveBlockState.isAir() || aboveBlockState.canBeReplaced())
                && isSackFooting(queen.level(), blockPos, blockState, resinTag, buildFreeFounder);

            stepsDown++;
        }

        return isSupported && EntityUtil.canMobSeeBlock(queen, vec3);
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
