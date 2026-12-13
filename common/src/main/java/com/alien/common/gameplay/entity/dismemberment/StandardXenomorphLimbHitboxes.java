package com.alien.common.gameplay.entity.dismemberment;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.alien.common.gameplay.entity.living.alien.xenomorph.spitter.Spitter;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxRegistry;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxVolume;
import net.minecraft.resources.ResourceLocation;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Server-side limb hitboxes for the adult xenomorph rig, built from the authored geometry. Profiles load once; each
 * entity's volumes are cached per tick so pellets and multiple players don't rebuild the animated model.
 */
public final class StandardXenomorphLimbHitboxes {

    private static final Map<String, AnimatedGeoHitboxProfile> PROFILES = new HashMap<>();

    private static final Map<Xenomorph, CachedVolumes> SERVER_VOLUMES = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Separate client cache: in singleplayer the client and server copies share a network id (and so equality), and a
     * shared map would let each side read the other's volumes.
     */
    private static final Map<Xenomorph, CachedVolumes> CLIENT_VOLUMES = Collections.synchronizedMap(new WeakHashMap<>());

    static void register(ResourceLocation entityTypeId, String modelName) {
        var profile = PROFILES.computeIfAbsent(modelName, StandardXenomorphLimbHitboxes::profile);
        LimbHitboxRegistry.register(
            entityTypeId,
            entity -> entity instanceof Xenomorph xenomorph ? serverVolumes(xenomorph, profile) : List.of()
        );
    }

    private static List<LimbHitboxVolume> serverVolumes(Xenomorph xenomorph, AnimatedGeoHitboxProfile profile) {
        var gameTime = xenomorph.level().getGameTime();
        var cache = xenomorph.level().isClientSide ? CLIENT_VOLUMES : SERVER_VOLUMES;
        var cached = cache.get(xenomorph);
        if (cached != null && cached.gameTime() == gameTime && cached.profile() == profile) {
            return cached.volumes();
        }
        var volumes = List.copyOf(volumes(xenomorph, profile, 0.5D));
        cache.put(xenomorph, new CachedVolumes(gameTime, profile, volumes));
        return volumes;
    }

    private static List<LimbHitboxVolume> volumes(Xenomorph xenomorph, AnimatedGeoHitboxProfile profile, double partialTick) {
        var animation = animationFor(xenomorph, profile, partialTick);
        return profile.volumes(xenomorph, animation.name(), animation.timeSeconds());
    }

    /**
     * Picks the clip the server poses limbs from; it must match the clip the client plays. Candidates are tried in
     * order and the first the model has wins. If none match, {@code firstAnimation} returns {@code ""} and the limbs
     * silently stay in the bind pose. Dotted names are the converted castes; legacy names are for unconverted ones.
     */
    private static AnimationTime animationFor(Xenomorph xenomorph, AnimatedGeoHitboxProfile profile, double partialTick) {
        var quad = isQuadPosture(xenomorph);

        if (!xenomorph.attackType.get().isNone()) {
            var attackName = xenomorph.attackType.get().id();
            // Every spitter attack id starts with "spitter", so match the spit by its suffix, not "contains spit".
            var isSpit = attackName.endsWith("_spit");
            // Attacks the animator draws with a crawl clip when prone (Xenomorph.isAttackDrawnProne) replay that clip.
            var drawnProne = xenomorph.isProne()
                && !attackName.contains("crawl")
                && !isSpit
                && xenomorph.isAttackDrawnProne(xenomorph.attackType.get());
            var animation = drawnProne
                ? profile.firstAnimation(crawlAttackCandidates(xenomorph, attackName))
                : attackName.contains("tail")
                    ? profile.firstAnimation(
                        quad ? "quad.attack.tail" : "attack.tail",
                        "attack.tail",
                        "fullattacktail",
                        "fullquadattacktail",
                        "attacktail",
                        "attacktail.tail",
                        "tailattackquad.tail"
                    )
                    : attackName.contains("crawl")
                        // Before bite/claw: crawl bite/claw ids contain "bite"/"claw" and would get the standing clip.
                        ? profile.firstAnimation(crawlAttackCandidates(xenomorph, attackName))
                        : attackName.contains("backhand")
                            // Mirrored like the claw. Checked before bite/claw, else it falls through to the claw
                            // clips.
                            ? profile.firstAnimation(backhandCandidates(xenomorph))
                            : attackName.contains("bite")
                                ? profile.firstAnimation(
                                    quad ? "quad.attack.bite" : "attack.bite",
                                    "attack.bite",
                                    "fullattackbite",
                                    "fullquadattackbite",
                                    "attackbite",
                                    "attack.crawlbite",
                                    "attackbite.head",
                                    "biteattack.head"
                                )
                                : profile.firstAnimation(clawCandidates(xenomorph, quad));
            // A prone spit (wall or ceiling) uses crawl.attack.spit where the model has it; a ground spit is unchanged.
            if (isSpit && xenomorph.isProne()) {
                var surfaceSpit = profile.firstAnimation("crawl.attack.spit");

                if (!surfaceSpit.isEmpty()) {
                    animation = surfaceSpit;
                }
            }

            var elapsedTicks = Math.max(0.0D, xenomorph.level().getGameTime() - xenomorph.attackStartedAtGameTime.get() + partialTick);
            var duration = Math.max(1, xenomorph.attackDurationInTicks.get());
            return new AnimationTime(animation, elapsedTicks * profile.animationLengthSeconds(animation) / duration);
        }

        var animation = xenomorph.isUnderWater()
            ? profile.firstAnimation("swim")
            // Prone (crawling or climbing): match the animator, crawl while moving and crawl.idle when still, or the
            // limbs are posed from the wrong clip and head shots miss the crest.
            : xenomorph.isProne()
                ? xenomorph.isProneMoving()
                    ? profile.firstAnimation("crawl", "crawlidle", "crawl.idle")
                    : profile.firstAnimation("crawl.idle", "crawlidle", "crawl")
                : xenomorph.isMovingHorizontally.get() && xenomorph.onGround()
                    ? xenomorph.isMovingQuickly.get() ? profile.firstAnimation("run") : profile.firstAnimation("walk")
                    : profile.firstAnimation(quad ? "quad.idle" : "idle", "idle");
        return new AnimationTime(animation, (xenomorph.tickCount + partialTick) / 20.0D);
    }

    /**
     * Crawl attacks: the bite is unmirrored; the claw side comes from {@link MirroredAttackSide}, seeded from the
     * synced attack start so it matches the arm the client animates.
     */
    private static String[] crawlAttackCandidates(Xenomorph xenomorph, String attackName) {
        if (attackName.contains("bite")) {
            return new String[] { "crawl.attack.bite", "attack.crawlbite", "crawlbite" };
        }

        var side = MirroredAttackSide.useLeftArm(xenomorph) ? "left" : "right";

        return new String[] {
            "crawl.attack." + side,
            "crawl.attack.right"
        };
    }

    /** The backhand shove - mirrored, and only the converted castes have it, so there are no legacy fallbacks. */
    private static String[] backhandCandidates(Xenomorph xenomorph) {
        var side = MirroredAttackSide.useLeftArm(xenomorph) ? "left" : "right";

        return new String[] {
            "attack.backhand." + side,
            "attack.backhand.right"
        };
    }

    private static String[] clawCandidates(Xenomorph xenomorph, boolean quad) {
        var side = MirroredAttackSide.useLeftArm(xenomorph) ? "left" : "right";

        return new String[] {
            (quad ? "quad.attack.claw." : "attack.claw.") + side,
            "attack.claw." + side,
            "fullattackclaw",
            "fullattackarm",
            "attackclaw",
            "attack.claw",
            "attackclaw.rightarm",
            "clawattackquad.rightarm"
        };
    }

    /** Only the spitter has two standing postures; other castes are always upright here. */
    private static boolean isQuadPosture(Xenomorph xenomorph) {
        return xenomorph instanceof Spitter spitter && spitter.isQuadPosture.get();
    }

    /**
     * Per-caste multiplier on the limb damage threshold (how much a limb absorbs before it comes off): crusher and
     * queen 4x, harbinger and empress 5x. Separate from the caliber rule in {@code BulletResistance}. Keyed on the
     * model prefix, so every strain of a caste gets it.
     */
    private static float limbThresholdMultiplierFor(String prefix) {
        return switch (prefix) {
            case "crusher", "queen" -> 4.0F;
            case "harbinger", "empress" -> 5.0F;
            default -> 1.0F;
        };
    }

    private static AnimatedGeoHitboxProfile profile(String prefix) {
        var roots = new HashMap<String, AnimatedGeoHitboxProfile.LimbRule>();
        var limbScale = limbThresholdMultiplierFor(prefix);

        // Every caste keeps the normal 2.0 headshot multiplier; plating lives in BulletResistance's caliber rule.
        roots.put("gHead", rule(prefix + "_head", 2.0F, 0.0F, 0.08D));
        if (AdultXenomorphHitboxCatalog.isHeadOnlyModel(prefix)) {
            return AnimatedGeoHitboxProfile.load(prefix, roots);
        }
        roots.put("gLeftShoulder", rule(prefix + "_left_arm", 1.0F, 25.0F * limbScale, 0.12D));
        roots.put("gRightShoulder", rule(prefix + "_right_arm", 1.0F, 25.0F * limbScale, 0.12D));
        roots.put("gLeftLeg", rule(prefix + "_left_leg", 1.0F, 30.0F * limbScale, 0.12D));
        roots.put("gRightLeg", rule(prefix + "_right_leg", 1.0F, 30.0F * limbScale, 0.12D));
        roots.put("gTail1", rule(prefix + "_tail", 1.0F, 35.0F * limbScale, 0.18D));

        // Non-detachable extensions of the body hitbox. Direct-only, so head and arm cubes aren't counted twice.
        if (prefix.equals("queen") || prefix.equals("empress") || prefix.equals("harbinger")) {
            roots.put("gUpperBody", directRule(prefix + "_torso", 1.0F, 0.08D));
        }
        if (prefix.equals("harbinger")) {
            roots.put("gLeftWhip", rule(prefix + "_left_back_whip", 1.0F, 0.0F, 0.12D));
            roots.put("gRightWhip", rule(prefix + "_right_back_whip", 1.0F, 0.0F, 0.12D));
        }
        return AnimatedGeoHitboxProfile.load(prefix, roots);
    }

    private static AnimatedGeoHitboxProfile.LimbRule rule(String id, float healthDamageMultiplier, float threshold, double padding) {
        return new AnimatedGeoHitboxProfile.LimbRule(
            AlienResources.location(id),
            healthDamageMultiplier,
            threshold == 0.0F ? 0.0F : 1.0F,
            threshold,
            padding
        );
    }

    private static AnimatedGeoHitboxProfile.LimbRule directRule(String id, float healthDamageMultiplier, double padding) {
        return new AnimatedGeoHitboxProfile.LimbRule(AlienResources.location(id), healthDamageMultiplier, 0.0F, 0.0F, padding, false);
    }

    private record AnimationTime(
        String name,
        double timeSeconds
    ) {}

    private record CachedVolumes(
        long gameTime,
        AnimatedGeoHitboxProfile profile,
        List<LimbHitboxVolume> volumes
    ) {}

    private StandardXenomorphLimbHitboxes() {}
}
