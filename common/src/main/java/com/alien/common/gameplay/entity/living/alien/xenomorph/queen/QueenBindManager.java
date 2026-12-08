package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.Alien;
import com.alien.common.gameplay.block.entity.capture.anchor.AnchorBlockEntity;
import com.alien.common.gameplay.hive.lifecycle.QueenCaptivity;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;

/**
 * Queen-side capture bind state: up to 8 chains (anchor positions, attach order) and the restraint they apply. The
 * source of truth for her restraint (the anchor's own clamp is off for queens); attach/detach come from
 * {@code AnchorBlockEntity.bind/release}. Each chain is {@value #CHAIN_LENGTH} blocks to the nearest point of her
 * hitbox; on 1-3 chains reaching the end rolls a {@value #CHAIN_SNAP_CHANCE} snap per chain every
 * {@value #CHAIN_SNAP_COOLDOWN_TICKS} ticks, from 4 it is a hard stop. More chains damp outward motion harder, 2+ pull
 * her toward their centre. All corrections go through {@code move()}, never {@code setPos}, so walls stop her.
 */
public class QueenBindManager {

    /** Maximum chains on a queen: 4 to fully bind, plus 4 for extra securement. */
    public static final int MAX_CHAINS = 8;

    /** Chains needed to count as fully bound / contained (the captive-breeder threshold). */
    public static final int FULLY_BOUND_CHAINS = 4;

    /** The end of each chain, in blocks; she cannot get further. */
    public static final double CHAIN_LENGTH = 24.0;

    /** Chance a chain snaps each time she strains against its end (1-3 chains only). */
    public static final double CHAIN_SNAP_CHANCE = 0.10;

    /** Per-chain snap cooldown (2 s), so two straining chains roll independently. */
    public static final int CHAIN_SNAP_COOLDOWN_TICKS = 40;

    /** Slack for the load check, so a queen saved pressed against the end of a chain is not "outside" it. */
    private static final double LOAD_TOLERANCE = 0.1;

    /** How far past the end she must be pressed before it counts as straining (absorbs float noise). */
    private static final double STRAIN_EPSILON = 0.01;

    /**
     * Resistance per chain to motion away from the centre: the outward velocity is multiplied by
     * {@code 1 / (1 + RESISTANCE_PER_CHAIN * chains)} each tick (1 chain keeps ~74%, 2 ~59%, 4 ~42%, 8 ~26%).
     */
    private static final double RESISTANCE_PER_CHAIN = 0.35;

    /** Within this horizontal distance of the centre she is left alone, so she does not jitter on the spot. */
    private static final double CENTRE_SETTLE_RADIUS = 1.0;

    /** Centring pull for a queen walking under her own AI, per block off-centre per chain (velocity, blocks/tick). */
    private static final double PULL_PER_BLOCK_PER_CHAIN = 0.004;

    /** Cap on the centring pull added per tick; roughly a slow walk once friction settles it. */
    private static final double MAX_PULL = 0.06;

    /**
     * A body with no AI of its own is dragged toward the centre at this pace (blocks/tick), like the hand-hold drag.
     */
    private static final double LIMP_DRAG_SPEED = 0.12;

    private static final String TAG_ANCHORS = "BindAnchors";

    /**
     * Written on every save. Its absence on load marks a rig built under the old chunk-centre tether, and only such a
     * rig gets {@link #reconcileAfterLoad}.
     */
    private static final String TAG_RULES_V2 = "BindRulesV2";

    /** The old chunk-centre tether's tag: read and discarded, kept so old saves are recognised. */
    private static final String LEGACY_TAG_BIND_CHUNK = "BindChunk";

    private final Queen queen;

    /** Anchor block positions in attach order. Index doubles as the shackle slot for the geo/render slices. */
    private final List<BlockPos> anchors = new ArrayList<>();

    /** Per-chain snap cooldown: earliest game tick each anchor may roll again. Transient; a reload re-arms. */
    private final Map<BlockPos, Long> nextSnapRollTick = new HashMap<>();

    /** This tick's chain handle per anchor (see {@link #refreshChainPoints}). */
    private final Map<BlockPos, Vec3> chainPoints = new HashMap<>();

    /** Set by {@link #load}; the first server tick runs {@link #reconcileAfterLoad}. */
    private boolean reconcileOnNextTick;

    public QueenBindManager(Queen queen) {
        this.queen = queen;
    }

    // ---- queries ----

    public int chainCount() {
        return anchors.size();
    }

    public boolean hasAnyChain() {
        return !anchors.isEmpty();
    }

    /**
     * The Y she hangs from, or empty if she can't hang: any four anchors sharing a Y above her. The highest qualifying
     * row wins, so the result doesn't depend on attach order.
     */
    public OptionalInt suspensionAnchorY() {
        var size = anchors.size();
        if (size < FULLY_BOUND_CHAINS) {
            return OptionalInt.empty();
        }

        // At most 8 anchors, so counting per anchor is cheaper than building a map (this runs twice a tick).
        var queenY = queen.blockPosition().getY();
        var best = Integer.MIN_VALUE;
        for (int i = 0; i < size; i++) {
            var y = anchors.get(i).getY();
            if (y <= queenY || y <= best) {
                continue;
            }
            var count = 0;
            for (int j = 0; j < size; j++) {
                if (anchors.get(j).getY() == y) {
                    count++;
                }
            }
            if (count >= FULLY_BOUND_CHAINS) {
                best = y;
            }
        }
        return best == Integer.MIN_VALUE ? OptionalInt.empty() : OptionalInt.of(best);
    }

    public boolean isFullyBound() {
        return anchors.size() >= FULLY_BOUND_CHAINS;
    }

    /** Live view of the bound anchors, attach-ordered. */
    public List<BlockPos> anchors() {
        return anchors;
    }

    // ---- attach / detach ----

    /**
     * Chance that securing this chain jolts a downed queen awake. Escalates, so the final securing chain is the
     * riskiest.
     */
    private static double wakeChanceForChain(int chainNumber) {
        return switch (chainNumber) {
            case 1 -> 0.05;
            case 2 -> 0.10;
            case 3 -> 0.20;
            case 4 -> 0.40;
            default -> 0.0; // chains 5-8 are extra on an already-secured queen
        };
    }

    /**
     * Whether a chain from this anchor may go on: the first is measured to her, later ones to the centre of the chains
     * already on her, and both must also reach her, or the new chain would start out straining.
     */
    public boolean canAttachFrom(BlockPos anchorPos) {
        if (anchors.contains(anchorPos)) {
            return true; // re-binding the same anchor is a no-op, not a distance question
        }
        var anchorPoint = chainPoint(queen.level(), anchorPos);
        if (distanceToBody(anchorPoint) > CHAIN_LENGTH) {
            return false;
        }
        if (anchors.isEmpty()) {
            return true;
        }
        return anchorPoint.distanceTo(centre3d(anchors)) <= CHAIN_LENGTH;
    }

    /** Whether one more chain can go on at all. */
    public boolean hasRoomForChain() {
        return anchors.size() < MAX_CHAINS;
    }

    /**
     * Registers a chain from {@code anchorPos}. The first chain severs her from any hive (see {@link QueenCaptivity}).
     */
    public void attach(BlockPos anchorPos) {
        if (anchors.size() >= MAX_CHAINS || anchors.contains(anchorPos)) {
            return;
        }
        var firstChain = anchors.isEmpty();
        anchors.add(anchorPos.immutable());

        // A player putting chains back on her wipes any kin-rescue credit for an earlier, half-finished rescue.
        queen.clearFreedByKin();

        // The first chain is the moment of capture: sever her from her hive, like the inhibitor.
        if (firstChain && queen.level() instanceof ServerLevel serverLevel) {
            QueenCaptivity.onCaptured(serverLevel, queen);
        }

        // Chaining a downed queen is a race: each chain is another roll that she wakes, still wearing the chains on
        // her.
        if (queen.isIncapacitated()) {
            var chance = wakeChanceForChain(anchors.size());
            if (chance > 0.0 && queen.getRandom().nextDouble() < chance) {
                queen.getIncapacitationManager().healRescue();
            }
        }
    }

    /** Drops the chain from {@code anchorPos}. */
    public void detach(BlockPos anchorPos) {
        anchors.remove(anchorPos);
        nextSnapRollTick.remove(anchorPos);
        chainPoints.remove(anchorPos);
    }

    /**
     * Pushes each anchor's slot index to its block entity so the client knows which shackle bone its chain attaches to.
     * Re-run every tick; the setter is change-gated.
     */
    private void resyncShackleSlots() {
        for (int i = 0; i < anchors.size(); i++) {
            if (queen.level().getBlockEntity(anchors.get(i)) instanceof AnchorBlockEntity anchor) {
                anchor.setShackleSlot(i);
            }
        }
    }

    // ---- break-on-attack ----

    /**
     * One break roll per attack she makes: on 1-3 chains each swing may snap the most recently attached chain; at 4+
     * she is locked. Server-only; separate from the strain roll.
     */
    public void onQueenAttack() {
        if (queen.level().isClientSide() || anchors.isEmpty()) {
            return;
        }
        double chance = switch (anchors.size()) {
            case 1 -> 0.05;
            case 2 -> 0.03;
            case 3 -> 0.01;
            default -> 0.0; // 4+ chains: unbreakable
        };
        if (chance <= 0.0 || queen.getRandom().nextDouble() >= chance) {
            return;
        }
        breakOwnChain(anchors.get(anchors.size() - 1));
    }

    /** She broke this chain herself: snap it and tell everyone nearby. */
    private void breakOwnChain(BlockPos anchorPos) {
        snapChain(anchorPos);
        QueenCaptivity.announceShacklesBroken(queen);
    }

    /** Snap one chain: the anchor block survives (just freed) and this bind drops. Nothing is dropped. */
    private void snapChain(BlockPos anchorPos) {
        if (queen.level().getBlockEntity(anchorPos) instanceof AnchorBlockEntity anchor) {
            anchor.release("the queen broke it herself (" + anchors.size() + " chains at the time)"); // clears the
                                                                                                      // anchor's bind
                                                                                                      // and detaches it
                                                                                                      // here through
                                                                                                      // the bind wiring
        } else {
            detach(anchorPos); // fallback: the anchor block is already gone
        }
    }

    // ---- tick ----

    public void tick() {
        if (queen.level().isClientSide()) {
            return;
        }
        // Keep the synced chain count in lockstep so the client (shackle reveal + chain render) sees the right value.
        if (queen.bindChainCount.get() != anchors.size()) {
            queen.bindChainCount.set(anchors.size());
        }
        // Before anything below asks the world about an anchor; see onLoaded.
        verifyLoadedAnchors();
        resyncShackleSlots();
        if (anchors.isEmpty()) {
            nextSnapRollTick.clear();
            reconcileOnNextTick = false;
            return;
        }
        refreshChainPoints();
        if (reconcileOnNextTick) {
            reconcileOnNextTick = false;
            reconcileAfterLoad();
            if (anchors.isEmpty()) {
                return;
            }
            refreshChainPoints();
        }
        applyRestraint();
    }

    /**
     * Looks up every anchor's chain handle once per tick; the restraint needs each handle several times.
     */
    private void refreshChainPoints() {
        chainPoints.clear();
        var level = queen.level();
        for (var anchorPos : anchors) {
            chainPoints.put(anchorPos, chainPoint(level, anchorPos));
        }
    }

    private Vec3 cachedPoint(BlockPos anchorPos) {
        var point = chainPoints.get(anchorPos);
        return point != null ? point : chainPoint(queen.level(), anchorPos);
    }

    /**
     * One-time upgrade for a queen saved under the old tether, run on her first tick (block entities may not exist when
     * her NBT is read). Inside every chain's reach she stays put; otherwise she is moved to the centre of her anchors,
     * and any chain still out of reach breaks. Her next save carries {@link #TAG_RULES_V2}.
     */
    private void reconcileAfterLoad() {
        if (!anyChainOverLength()) {
            return; // within every chain: she stays exactly where she is
        }

        // Move her to the centre of her anchors horizontally. A spot she'd be stuck in is refused; a few blocks up or
        // down
        // are tried before leaving her in place.
        var centre = centre3d(anchors);
        var moved = false;
        for (var dy : new int[] { 0, 1, -1, 2, -2, 3, -3 }) {
            var target = new Vec3(centre.x, queen.getY() + dy, centre.z);
            var box = queen.getDimensions(queen.getPose()).makeBoundingBox(target);
            if (queen.level().noCollision(queen, box)) {
                queen.teleportTo(target.x, target.y, target.z);
                moved = true;
                break;
            }
        }
        Alien.LOGGER.info(
            "Captivity: queen {} loaded outside her chains' reach - {}",
            queen.getUUID(),
            moved ? "moved to the centre of her anchors" : "no free space at the centre, left in place"
        );

        // Whatever is still out of reach from there breaks.
        var brokeAny = false;
        for (var anchorPos : new ArrayList<>(anchors)) {
            if (distanceToBody(cachedPoint(anchorPos)) > CHAIN_LENGTH + LOAD_TOLERANCE) {
                snapChain(anchorPos);
                brokeAny = true;
            }
        }
        if (brokeAny) {
            QueenCaptivity.announceShacklesBroken(queen);
        }
    }

    private boolean anyChainOverLength() {
        for (var anchorPos : anchors) {
            if (distanceToBody(cachedPoint(anchorPos)) > CHAIN_LENGTH + LOAD_TOLERANCE) {
                return true;
            }
        }
        return false;
    }

    private void applyRestraint() {
        var level = queen.level();
        var chains = anchors.size();

        // 1. Resistance and centring: damp motion away from the centre (harder per chain), and with 2+ chains pull her
        // in.
        var moved = false;

        // A captive seated on her chained sack is moved (by fishing rod), she doesn't pull: no centring, no resistance,
        // and each chain is a hard stop with no snap roll. Other chains need no code; each is drawn from anchor to her.
        var seatedCaptive = queen.isInhibited() && queen.isRidingOvipositor();

        var centre = restraintCentre();
        var dx = centre.x - queen.getX();
        var dz = centre.z - queen.getZ();
        var horizontal = Math.sqrt(dx * dx + dz * dz);

        if (horizontal > 1.0e-4) {
            var towardX = dx / horizontal;
            var towardZ = dz / horizontal;

            var velocity = queen.getDeltaMovement();
            var inward = velocity.x * towardX + velocity.z * towardZ;
            if (inward < 0.0 && !seatedCaptive) {
                // Moving outward: keep only a fraction of that component.
                var keep = 1.0 / (1.0 + RESISTANCE_PER_CHAIN * chains);
                var removed = -inward * (1.0 - keep);
                queen.setDeltaMovement(velocity.x + towardX * removed, velocity.y, velocity.z + towardZ * removed);
                moved = true;
            }

            // From two chains up, pull her to the centre between them. One chain is a leash whose "centre" is the
            // anchor.
            // Not for a seated captive.
            if (chains >= 2 && !seatedCaptive && horizontal > CENTRE_SETTLE_RADIUS) {
                if (isLimp()) {
                    var step = Math.min(LIMP_DRAG_SPEED, horizontal - CENTRE_SETTLE_RADIUS);
                    queen.move(MoverType.SELF, new Vec3(towardX * step, 0.0, towardZ * step));
                    moved = true;
                } else {
                    var strength = Math.min(
                        (horizontal - CENTRE_SETTLE_RADIUS) * PULL_PER_BLOCK_PER_CHAIN * chains,
                        MAX_PULL
                    );
                    var v = queen.getDeltaMovement();
                    queen.setDeltaMovement(v.x + towardX * strength, v.y, v.z + towardZ * strength);
                    queen.hasImpulse = true;
                    moved = true;
                }
            }
        }

        // 2. The end of each chain: a hard stop, and a snap roll each time she presses against it.
        var now = level.getGameTime();
        // Only 1-3 chains can snap; from the 4th she is trapped.
        var canSnap = !seatedCaptive && chains < FULLY_BOUND_CHAINS;
        BlockPos toSnap = null;
        for (var anchorPos : new ArrayList<>(anchors)) {
            var overshoot = enforceChainLength(anchorPos);
            if (overshoot <= STRAIN_EPSILON) {
                continue;
            }
            moved = true;
            if (!canSnap) {
                continue; // a hard stop only: seated on her sack, or four chains or more
            }
            var readyAt = nextSnapRollTick.getOrDefault(anchorPos, 0L);
            if (now < readyAt) {
                continue;
            }
            nextSnapRollTick.put(anchorPos, now + CHAIN_SNAP_COOLDOWN_TICKS);
            if (toSnap == null && queen.getRandom().nextDouble() < CHAIN_SNAP_CHANCE) {
                toSnap = anchorPos;
            }
        }
        if (toSnap != null) {
            breakOwnChain(toSnap);
        }
        if (moved) {
            queen.hurtMarked = true; // only when something changed, not a velocity packet every tick
        }
    }

    /**
     * Pulls her back to the end of one chain if she is past it and returns how far past she was (0 if inside), which
     * decides whether the chain is straining. An anchor above her pulls along the chain and stops her fall; one level
     * or below corrects horizontally only.
     */
    private double enforceChainLength(BlockPos anchorPos) {
        var anchorPoint = cachedPoint(anchorPos);
        var nearest = nearestBodyPoint(anchorPoint);
        var distance = anchorPoint.distanceTo(nearest);
        if (distance <= CHAIN_LENGTH) {
            return 0.0;
        }

        var dy = anchorPoint.y - nearest.y;

        // Anchor above her: she hangs at the end of the chain, pulled back along it (up as well as across) with her
        // fall
        // stopped.
        if (dy > 0.0) {
            var toAnchor = anchorPoint.subtract(nearest);
            var length = toAnchor.length();
            if (length > 1.0e-4) {
                var direction = toAnchor.scale(1.0 / length);
                queen.move(MoverType.SELF, direction.scale(length - CHAIN_LENGTH));

                // The chain is taut: no motion may continue away from the anchor, and she is not falling.
                var v = queen.getDeltaMovement();
                var away = -(v.x * direction.x + v.y * direction.y + v.z * direction.z);
                if (away > 0.0) {
                    v = v.add(direction.scale(away));
                }
                queen.setDeltaMovement(v.x, Math.max(0.0, v.y), v.z);
                queen.resetFallDistance();
            }
            return distance - CHAIN_LENGTH;
        }

        // Anchor level with or below her: horizontal only, height is left to gravity. If the vertical gap alone exceeds
        // the
        // chain, it just strains.
        var allowedHorizontal = Math.sqrt(Math.max(0.0, CHAIN_LENGTH * CHAIN_LENGTH - dy * dy));
        var hx = anchorPoint.x - nearest.x;
        var hz = anchorPoint.z - nearest.z;
        var currentHorizontal = Math.sqrt(hx * hx + hz * hz);

        if (currentHorizontal > allowedHorizontal && currentHorizontal > 1.0e-4) {
            var towardX = hx / currentHorizontal;
            var towardZ = hz / currentHorizontal;
            var correction = currentHorizontal - allowedHorizontal;
            queen.move(MoverType.SELF, new Vec3(towardX * correction, 0.0, towardZ * correction));

            // Cancel what is left of her outward motion along that chain.
            var v = queen.getDeltaMovement();
            var outward = -(v.x * towardX + v.z * towardZ);
            if (outward > 0.0) {
                queen.setDeltaMovement(v.x + towardX * outward, v.y, v.z + towardZ * outward);
            }
        }
        return distance - CHAIN_LENGTH;
    }

    /**
     * Where the chains pull her: the horizontal centre of all her anchors, or while she hangs, of the row she hangs
     * from, so a second tier of anchors doesn't drag her sideways.
     */
    private Vec3 restraintCentre() {
        var hangY = suspensionAnchorY();
        List<BlockPos> pulling = anchors;
        if (hangY.isPresent()) {
            var row = new ArrayList<BlockPos>();
            for (var anchor : anchors) {
                if (anchor.getY() == hangY.getAsInt()) {
                    row.add(anchor);
                }
            }
            pulling = row;
        }
        return centre3d(pulling);
    }

    /** Mean of the chain handles of {@code positions}. */
    private Vec3 centre3d(List<BlockPos> positions) {
        double x = 0.0;
        double y = 0.0;
        double z = 0.0;
        for (var pos : positions) {
            var point = cachedPoint(pos);
            x += point.x;
            y += point.y;
            z += point.z;
        }
        var n = Math.max(1, positions.size());
        return new Vec3(x / n, y / n, z / n);
    }

    /** The chain's bind point on its anchor (the {@code gHandle}), or the block centre if the anchor is gone. */
    private static Vec3 chainPoint(Level level, BlockPos anchorPos) {
        if (level.getBlockEntity(anchorPos) instanceof AnchorBlockEntity anchor) {
            return anchor.chainAnchorPoint();
        }
        return Vec3.atCenterOf(anchorPos);
    }

    /** Closest point of her hitbox to {@code point}. */
    private Vec3 nearestBodyPoint(Vec3 point) {
        AABB box = queen.getBoundingBox();
        return new Vec3(
            Math.max(box.minX, Math.min(point.x, box.maxX)),
            Math.max(box.minY, Math.min(point.y, box.maxY)),
            Math.max(box.minZ, Math.min(point.z, box.maxZ))
        );
    }

    private double distanceToBody(Vec3 point) {
        return point.distanceTo(nearestBodyPoint(point));
    }

    /**
     * A body that can't walk is dragged rather than nudged: a downed queen's velocity is damped away, and a captive on
     * her chained sack has horizontal travel frozen by {@code Queen.travel}.
     */
    private boolean isLimp() {
        return !queen.isEffectiveAi() || queen.isIncapacitated() || (queen.isInhibited() && queen.isRidingOvipositor());
    }

    // ---- persistence ----

    public void load(CompoundTag tag) {
        anchors.clear();
        nextSnapRollTick.clear();
        // One-time upgrade only: a save written by this version carries the marker and is never re-checked.
        reconcileOnNextTick = !tag.getBoolean(TAG_RULES_V2);
        if (tag.contains(TAG_ANCHORS)) {
            for (long packed : tag.getLongArray(TAG_ANCHORS)) {
                anchors.add(BlockPos.of(packed));
            }
        }
        // LEGACY_TAG_BIND_CHUNK is ignored and no longer written, so it drops out of the save.
    }

    /**
     * Marks persisted chains for a check against the world after load: an anchor broken while she was unloaded never
     * ran its release(), so she can reload bound to a missing anchor. See verifyLoadedAnchors.
     */
    public void onLoaded() {
        // Nothing is looked up here: this runs while she is read from disk, when her anchors' chunks may not be loaded,
        // and
        // a missing anchor would be wrongly dropped. Each anchor is checked from her tick once its chunk is loaded.
        unverifiedAnchors.clear();
        if (!queen.level().isClientSide()) {
            unverifiedAnchors.addAll(anchors);
        }
    }

    /** Anchors read from her save that have not yet been checked against the world. Not saved. */
    private final java.util.Set<BlockPos> unverifiedAnchors = new java.util.HashSet<>();

    /**
     * Checks each unverified anchor once its chunk is loaded and drops the chain only if the block is no longer an
     * anchor bound to her. Unloaded ones are retried next tick.
     */
    private void verifyLoadedAnchors() {
        if (unverifiedAnchors.isEmpty()) {
            return;
        }
        var level = queen.level();
        for (var iterator = unverifiedAnchors.iterator(); iterator.hasNext();) {
            var anchorPos = iterator.next();
            if (!anchors.contains(anchorPos)) {
                iterator.remove();
                continue;
            }
            if (!level.isLoaded(anchorPos)) {
                continue;
            }
            iterator.remove();
            if (
                level.getBlockEntity(anchorPos) instanceof AnchorBlockEntity anchor
                    && queen.getUUID().equals(anchor.getBoundMobId())
            ) {
                continue;
            }
            Alien.LOGGER.info(
                "Captivity: queen {} at {} lost the chain to {} - after loading, the block there is {} and is not an anchor bound to her",
                queen.getUUID(),
                queen.blockPosition(),
                anchorPos.toShortString(),
                net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(anchorPos).getBlock())
            );
            detach(anchorPos);
        }
    }

    public void save(CompoundTag tag) {
        tag.putBoolean(TAG_RULES_V2, true);
        if (anchors.isEmpty()) {
            return;
        }
        long[] packed = new long[anchors.size()];
        for (int i = 0; i < anchors.size(); i++) {
            packed[i] = anchors.get(i).asLong();
        }
        tag.putLongArray(TAG_ANCHORS, packed);
    }
}
