package com.alien.common.gameplay.entity;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.xenomorph.crusher.Crusher;
import com.blib.api.common.data_sync.v1.DataAccessor;
import com.blib.api.common.dismemberment.v1.Dismemberable;
import com.blib.api.common.dismemberment.v1.LimbCategories;
import com.blib.api.common.dismemberment.v1.LimbDefinitionRegistry;
import com.blib.api.common.nbt.v1.model.NBTSerializable;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorUser;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

public class CrawlingManager implements NBTSerializable {

    private static final String NBT_CRAWLING = "crawling";

    private static final ResourceLocation CRAWLING_MOVEMENT_SPEED_MODIFIER = AlienResources.location("crawling_movement_speed");

    /** Matches Xenomorph's shoulder-break run factor, so "running" means the same thing to both systems. */
    private static final double CHARGE_RUN_FACTOR = 1.15;

    private static final float BASE_CRAWL_SLOWDOWN = 0.1F;

    private static final float CRAWL_SLOWDOWN_PER_LOST_LIMB = 0.1F;

    private static final float MAX_CRAWL_SLOWDOWN = 0.5F;

    private final PathfinderMob entity;

    private final DataAccessor<Boolean> isCrawling;

    /** Whether this entity type can crawl at all; the one place movement, animation and dismemberment ask. */
    private final boolean canCrawl;

    /** Allows a giant caste to keep its normal standing behavior but crawl after a leg is detached. */
    private final boolean canCrawlAfterLegLoss;

    /** How long a tight-space answer stays valid for an entity that has not moved, in ticks. */
    private static final int TIGHT_SPACE_CACHE_TICKS = 10;

    private net.minecraft.core.@org.jetbrains.annotations.Nullable BlockPos cachedTightPos;

    private net.minecraft.core.@org.jetbrains.annotations.Nullable BlockPos cachedTightPrevNode;

    private net.minecraft.core.@org.jetbrains.annotations.Nullable BlockPos cachedTightNextNode;

    private int cachedTightTick = Integer.MIN_VALUE;

    private boolean cachedTightResult;

    public CrawlingManager(
        PathfinderMob entity,
        DataAccessor<Boolean> isCrawling,
        boolean canCrawl,
        boolean canCrawlAfterLegLoss
    ) {
        this.entity = entity;
        this.isCrawling = isCrawling;
        this.canCrawl = canCrawl;
        this.canCrawlAfterLegLoss = canCrawlAfterLegLoss;
    }

    public boolean canCrawl() {
        return canCrawl;
    }

    public boolean canCrawlAfterLegLoss() {
        return canCrawlAfterLegLoss;
    }

    /**
     * Last observed crawl value, for edge detection. Null until the first server tick so an entity loaded mid-crawl
     * doesn't replay a drop clip.
     */
    private Boolean lastObservedCrawling;

    /** Game time until which the current posture transition blocks navigation and new attacks (0 = not blocking). */
    private long postureTransitionUntilTick;

    /** True while a crawl enter/exit clip plays: navigation is stopped and AttackType.canUse refuses new attacks. */
    public boolean isPostureTransitioning() {
        return postureTransitionUntilTick > 0L && entity.level().getGameTime() < postureTransitionUntilTick;
    }

    /**
     * Starts the crawl at once, for a climber slipping off a wall into a crawl-height opening. The normal tight-space
     * check keeps it crawling while the opening stays low. Does nothing for a caste that can't crawl.
     */
    public void startCrawlForOpening() {
        if (!canCrawl || isCrawling.get()) {
            return;
        }

        isCrawling.set(true);
        entity.refreshDimensions();
    }

    /** Whether the crawl is forced by a detached leg (the collapse case); also read by the client animators. */
    public boolean isLegForcedCrawl() {
        return canCrawlAfterLegLoss
            && entity instanceof Dismemberable dismemberable
            && hasDetachedLegLimb(dismemberable);
    }

    /**
     * Fires crawl transitions on a real flip; a leg-loss collapse blocks for half as long to match its doubled
     * playback. Runs after the state write each server tick. Castes without the listener flip instantly.
     */
    private void detectPostureFlip() {
        var nowCrawling = isCrawling();
        if (lastObservedCrawling == null) {
            lastObservedCrawling = nowCrawling;
            return;
        }
        if (nowCrawling == lastObservedCrawling) {
            return;
        }
        lastObservedCrawling = nowCrawling;

        if (!(entity instanceof CrawlPostureTransitionListener listener)) {
            return;
        }
        var ticks = listener.crawlPostureTransitionTicks(nowCrawling);
        if (nowCrawling && isLegForcedCrawl()) {
            ticks = Math.max(1, ticks / 2);
        }
        if (ticks <= 0) {
            return;
        }
        postureTransitionUntilTick = entity.level().getGameTime() + ticks;
    }

    public void tick() {
        if (entity.level().isClientSide) {
            return;
        }

        if (!canCrawl && !canCrawlAfterLegLoss) {
            removeMovementSpeedModifier();
            return;
        }

        tryToCrawl();
        detectPostureFlip();
        applyMovementSpeedModifier();

        // Blocking half of the transition: the clip owns the body, so the legs don't slide under it.
        if (isPostureTransitioning()) {
            entity.getNavigation().stop();
        }
    }

    public boolean isCrawling() {
        return isCrawling.get();
    }

    public static float getCrawlSpeedMultiplier(PathfinderMob entity) {
        return 1.0F - getCrawlSlowdown(entity);
    }

    private static float getCrawlSlowdown(PathfinderMob entity) {
        return Mth.clamp(
            BASE_CRAWL_SLOWDOWN + CRAWL_SLOWDOWN_PER_LOST_LIMB * detachedArmOrLegCount(entity),
            BASE_CRAWL_SLOWDOWN,
            MAX_CRAWL_SLOWDOWN
        );
    }

    private void tryToCrawl() {
        var blockPosition = entity.blockPosition();
        var level = entity.level();
        var navigation = entity.getNavigation();

        if (level.isClientSide) {
            return;
        }

        var path = navigation.getPath();

        // The path asking for a crawl (a real low doorway on the route) always wins.
        var pathRequestsCrawl = entity instanceof PathNavigatorUser navigatorUser
            && navigatorUser.getPathNavigator().getPostureView().shouldCrawl();

        // Otherwise crawl only under a sustained low ceiling: the current block, previous and next path nodes must all
        // be low, so a single low arch doesn't drop the body. Only the block scan is cached (keyed on all three
        // positions); the live checks below (lost leg, charge, path request) run every tick.
        var previousNode = path != null && path.getNextNodeIndex() < path.getNodeCount()
            ? path.getPreviousNode()
            : null;
        var previousNodePos = previousNode == null ? null : previousNode.asBlockPos();
        var nextNodePos = path != null && path.getNextNodeIndex() < path.getNodeCount()
            ? path.getNextNode().asBlockPos()
            : null;
        var now = entity.tickCount;

        boolean isTight;

        if (
            blockPosition.equals(cachedTightPos)
                && java.util.Objects.equals(previousNodePos, cachedTightPrevNode)
                && java.util.Objects.equals(nextNodePos, cachedTightNextNode)
                && now >= cachedTightTick
                && now - cachedTightTick < TIGHT_SPACE_CACHE_TICKS
        ) {
            isTight = cachedTightResult;
        } else {
            isTight = isTightSpace(blockPosition);

            if (isTight) {
                if (nextNodePos != null) {
                    if (previousNodePos != null) {
                        isTight = isTightSpace(previousNodePos);
                    }
                    isTight = isTight && isTightSpace(nextNodePos);
                } else {
                    isTight = neighboursAreAlsoLow(blockPosition);
                }
            }

            cachedTightPos = blockPosition.immutable();
            cachedTightPrevNode = previousNodePos == null ? null : previousNodePos.immutable();
            cachedTightNextNode = nextNodePos == null ? null : nextNodePos.immutable();
            cachedTightTick = now;
            cachedTightResult = isTight;
        }

        isTight = isTight || pathRequestsCrawl;

        var hasLegOff = canCrawlAfterLegLoss
            && entity instanceof Dismemberable dismemberable
            && hasDetachedLegLimb(dismemberable);

        // Never squeeze-crawl while holding a wall or ceiling: hanging under a ceiling reads as low space and the crawl
        // would swap the pose out from under the climb. Losing a leg still wins (it also ends the climb).
        var climbing = entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph xenomorph
            && xenomorph.isClimbingSurface();

        var wasCrawling = isCrawling.get();
        var nowCrawling = (canCrawl && isTight && !isChargingATarget() && !climbing) || hasLegOff;
        isCrawling.set(nowCrawling);

        if (wasCrawling != nowCrawling) {
            entity.refreshDimensions();
        }
    }

    /** Pursuing something and moving faster than its own walk pace - a charge, not a patrol. */
    private boolean isChargingATarget() {
        if (!(entity instanceof net.minecraft.world.entity.Mob mob) || mob.getTarget() == null) {
            return false;
        }

        var motion = entity.getDeltaMovement();
        var speed = Math.sqrt(motion.x * motion.x + motion.z * motion.z);
        var walkSpeed = entity.getAttributeValue(Attributes.MOVEMENT_SPEED);

        return speed > walkSpeed * CHARGE_RUN_FACTOR;
    }

    private boolean hasDetachedLegLimb(Dismemberable dismemberable) {
        var manager = dismemberable.getDismembermentManager();

        if (manager == null || !manager.hasAnyDetached()) {
            return false;
        }

        // The crusher collapses on any lost limb except the tail; every other caste only on a leg.
        var collapsesOnAnyLimb = entity instanceof Crusher;

        for (var definition : LimbDefinitionRegistry.getDefinitions(entity.getType())) {
            var category = definition.category();
            var collapses = collapsesOnAnyLimb
                ? !category.equals(LimbCategories.TAIL)
                : category.equals(LimbCategories.LEG);

            if (collapses && manager.isDetached(definition)) {
                return true;
            }
        }

        return false;
    }

    private void applyMovementSpeedModifier() {
        var attributeInstance = entity.getAttribute(Attributes.MOVEMENT_SPEED);

        if (attributeInstance == null) {
            return;
        }

        if (!isCrawling()) {
            attributeInstance.removeModifier(CRAWLING_MOVEMENT_SPEED_MODIFIER);
            return;
        }

        // Changed only when the slowdown does: removing and re-adding it every tick marked the speed changed each time,
        // and every change sends the attribute to everyone watching.
        var amount = -getCrawlSlowdown(entity);
        var current = attributeInstance.getModifier(CRAWLING_MOVEMENT_SPEED_MODIFIER);

        if (current != null && current.amount() == amount && current.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL) {
            return;
        }

        attributeInstance.removeModifier(CRAWLING_MOVEMENT_SPEED_MODIFIER);
        attributeInstance.addTransientModifier(
            new AttributeModifier(CRAWLING_MOVEMENT_SPEED_MODIFIER, amount, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        );
    }

    private void removeMovementSpeedModifier() {
        var attributeInstance = entity.getAttribute(Attributes.MOVEMENT_SPEED);

        if (attributeInstance != null) {
            attributeInstance.removeModifier(CRAWLING_MOVEMENT_SPEED_MODIFIER);
        }
    }

    private static int detachedArmOrLegCount(PathfinderMob entity) {
        if (!(entity instanceof Dismemberable dismemberable)) {
            return 0;
        }

        var manager = dismemberable.getDismembermentManager();

        if (manager == null || !manager.hasAnyDetached()) {
            return 0;
        }

        var count = 0;

        for (var definition : LimbDefinitionRegistry.getDefinitions(entity.getType())) {
            var category = definition.category();

            if (
                (category.equals(LimbCategories.ARM) || category.equals(LimbCategories.LEG))
                    && manager.isDetached(definition)
            ) {
                count++;
            }
        }

        return count;
    }

    /**
     * Whether the low ceiling continues into the open neighbouring tiles. Walls get no vote, so a 1-wide corridor still
     * counts; if every side is walled, its own tile stands as the answer.
     */
    private boolean neighboursAreAlsoLow(BlockPos blockPos) {
        var level = entity.level();
        var openNeighbours = 0;

        for (var direction : net.minecraft.core.Direction.Plane.HORIZONTAL) {
            var neighbour = blockPos.relative(direction);

            if (level.getBlockState(neighbour).entityCanStandOn(level, neighbour, entity)) {
                continue; // a wall at foot level - not somewhere it can be, so it gets no vote
            }

            openNeighbours++;

            if (!isTightSpace(neighbour)) {
                return false; // it opens out right there: a doorway or an arch, not a short hallway
            }
        }

        return true; // every open side was low too (or it is boxed in), so the ceiling genuinely holds
    }

    /**
     * Whether anything solid (not leaves) sits in the column above {@code blockPos} up to the standing height. The
     * height is scaled, since a molting xeno is drawn and boxed at its current size, not its type's.
     */
    private boolean isTightSpace(BlockPos blockPos) {
        var level = entity.level();
        var standingHeight = Math.max(1, Mth.ceil(entity.getType().getDimensions().height() * entity.getScale()));

        for (var offset = 1; offset <= standingHeight - 1; offset++) {
            var pos = blockPos.above(offset);
            var state = level.getBlockState(pos);

            // Leaves are not a ceiling, so xenos don't duck under trees (a collision mixin also lets them walk
            // through).
            if (state.is(net.minecraft.tags.BlockTags.LEAVES)) {
                continue;
            }

            if (!state.isAir() && state.entityCanStandOn(level, pos, entity)) {
                return true;
            }
        }

        return false;
    }

    @Override
    public void load(CompoundTag compoundTag) {
        if (compoundTag.contains(NBT_CRAWLING)) {
            isCrawling.set(compoundTag.getBoolean(NBT_CRAWLING));
        }
    }

    @Override
    public void save(CompoundTag compoundTag) {
        compoundTag.putBoolean(NBT_CRAWLING, isCrawling.get());
    }
}
