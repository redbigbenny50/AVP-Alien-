package com.alien.common.gameplay.entity.dismemberment;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.Drone;
import com.alien.common.gameplay.entity.living.alien.xenomorph.drone.DroneAnimationRefs;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxRegistry;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxVolume;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Drone's additive firearm limb hurtboxes, evaluated from its authored geometry and animations. */
public final class DroneLimbHitboxes {

    public static final ResourceLocation HEAD = AlienResources.location("drone_head");

    public static final ResourceLocation LEFT_ARM = AlienResources.location("drone_left_arm");

    public static final ResourceLocation RIGHT_ARM = AlienResources.location("drone_right_arm");

    public static final ResourceLocation LEFT_LEG = AlienResources.location("drone_left_leg");

    public static final ResourceLocation RIGHT_LEG = AlienResources.location("drone_right_leg");

    public static final ResourceLocation TAIL = AlienResources.location("drone_tail");

    private static final Map<Drone, CachedVolumes> SERVER_VOLUMES = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * The client's own cache. Entity equality is by network id, and in singleplayer the client copy shares the server's
     * id, so one shared map would let each side read the other's volumes.
     */
    private static final Map<Drone, CachedVolumes> CLIENT_VOLUMES = Collections.synchronizedMap(new WeakHashMap<>());

    private static final AnimatedGeoHitboxProfile PROFILE = AnimatedGeoHitboxProfile.load(
        "drone",
        Map.of(
            "gHead",
            head(),
            "gLeftShoulder",
            limb("drone_left_arm", 25.0F),
            "gRightShoulder",
            limb("drone_right_arm", 25.0F),
            "gLeftLeg",
            limb("drone_left_leg", 30.0F),
            "gRightLeg",
            limb("drone_right_leg", 30.0F),
            "gTail1",
            limb("drone_tail", 35.0F)
        )
    );

    static void register(ResourceLocation... entityTypeIds) {
        for (var entityTypeId : entityTypeIds) {
            LimbHitboxRegistry.register(entityTypeId, entity -> entity instanceof Drone drone ? serverVolumes(drone) : List.of());
        }
    }

    public static List<LimbHitboxVolume> volumes(Drone drone, double partialTick) {
        var animation = animationFor(drone, partialTick);
        return PROFILE.volumes(drone, animation.name(), animation.timeSeconds());
    }

    private static List<LimbHitboxVolume> serverVolumes(Drone drone) {
        var gameTime = drone.level().getGameTime();
        var cache = drone.level().isClientSide ? CLIENT_VOLUMES : SERVER_VOLUMES;
        var cached = cache.get(drone);
        if (cached != null && cached.gameTime() == gameTime) {
            return cached.volumes();
        }
        var volumes = List.copyOf(volumes(drone, 0.5D));
        cache.put(drone, new CachedVolumes(gameTime, volumes));
        return volumes;
    }

    private static AnimationTime animationFor(Drone drone, double partialTick) {
        var attackType = drone.attackType.get();
        if (!attackType.isNone()) {
            // The claw must resolve to the same side the dispatcher chose, or the arm boxes land on the wrong side.
            // MirroredAttackSide keys off the synced attack start time so both ends agree.
            // The crawl attacks use the crawl clips the dispatcher plays; they fell through to the standing tail swipe,
            // so a prone drone's limb boxes were not where its limbs were drawn.
            String animation;
            if (attackType == Drone.BITE) {
                animation = DroneAnimationRefs.ATTACK_BITE_ANIMATION_NAME;
            } else if (attackType == Drone.CLAW) {
                animation = MirroredAttackSide.useLeftArm(drone)
                    ? DroneAnimationRefs.ATTACK_CLAW_LEFT_ANIMATION_NAME
                    : DroneAnimationRefs.ATTACK_CLAW_RIGHT_ANIMATION_NAME;
            } else if (attackType == Drone.CRAWL_CLAW) {
                animation = MirroredAttackSide.useLeftArm(drone)
                    ? DroneAnimationRefs.CRAWL_ATTACK_LEFT_ANIMATION_NAME
                    : DroneAnimationRefs.CRAWL_ATTACK_RIGHT_ANIMATION_NAME;
            } else if (attackType == Drone.CRAWL_BITE) {
                animation = DroneAnimationRefs.CRAWL_ATTACK_BITE_ANIMATION_NAME;
            } else {
                animation = DroneAnimationRefs.ATTACK_TAIL_ANIMATION_NAME;
            }
            var elapsed = Math.max(0.0D, drone.level().getGameTime() - drone.attackStartedAtGameTime.get() + partialTick);
            var duration = Math.max(1, drone.attackDurationInTicks.get());
            return new AnimationTime(animation, elapsed * PROFILE.animationLengthSeconds(animation) / duration);
        }
        var animation = drone.isUnderWater()
            ? DroneAnimationRefs.SWIM_ANIMATION_NAME
            // Same crawl-pose match as StandardXenomorphLimbHitboxes: gait and crawl idle are different poses. A
            // climber is
            // drawn in the crawl pose too.
            : drone.isProne()
                ? drone.isProneMoving()
                    ? DroneAnimationRefs.CRAWL_ANIMATION_NAME
                    : DroneAnimationRefs.CRAWL_IDLE_ANIMATION_NAME
                : drone.isMovingHorizontally.get() && drone.onGround()
                    ? drone.isMovingQuickly.get() ? DroneAnimationRefs.RUN_ANIMATION_NAME : DroneAnimationRefs.WALK_ANIMATION_NAME
                    : DroneAnimationRefs.IDLE_ANIMATION_NAME;
        return new AnimationTime(animation, (drone.tickCount + partialTick) / 20.0D);
    }

    private static AnimatedGeoHitboxProfile.LimbRule head() {
        return new AnimatedGeoHitboxProfile.LimbRule(HEAD, 2.0F, 0.0F, 0.0F, 0.08D);
    }

    private static AnimatedGeoHitboxProfile.LimbRule limb(String id, float threshold) {
        return new AnimatedGeoHitboxProfile.LimbRule(
            AlienResources.location(id),
            1.0F,
            1.0F,
            threshold,
            id.contains("tail") ? 0.18D : 0.12D
        );
    }

    private record AnimationTime(
        String name,
        double timeSeconds
    ) {}

    private record CachedVolumes(
        long gameTime,
        List<LimbHitboxVolume> volumes
    ) {}

    private DroneLimbHitboxes() {}
}
