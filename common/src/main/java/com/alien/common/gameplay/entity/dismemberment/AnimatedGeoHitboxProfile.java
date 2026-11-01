package com.alien.common.gameplay.entity.dismemberment;

import com.alien.AlienResources;
import com.blib.api.common.dismemberment.v1.hitbox.GeoHitboxProfile;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxVolume;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * avp_alien's handle on BLib's {@link GeoHitboxProfile}.
 * <p>
 * ⭐ The evaluator itself MOVED INTO BLIB (so yautja and marines can use it too), and gained Blockbench
 * {@code hitbox_<limb>} groups and the {@code data/avp_alien/blib_hitboxes/<model>.json} tuning files. This class only
 * keeps the old package-private API so the drone, praetorian and standard adapters did not have to change. The math is
 * the same code, moved, so with no hitbox groups and no data file the volumes are identical to before.
 * </p>
 * <p>
 * The profile id is {@code avp_alien:<model>}, which is also the name of that model's data file.
 * </p>
 */
final class AnimatedGeoHitboxProfile {

    private final GeoHitboxProfile profile;

    private AnimatedGeoHitboxProfile(GeoHitboxProfile profile) {
        this.profile = profile;
    }

    static AnimatedGeoHitboxProfile load(String modelName, Map<String, LimbRule> limbRoots) {
        Objects.requireNonNull(modelName, "modelName");
        var converted = new HashMap<String, GeoHitboxProfile.LimbRule>();
        for (var entry : limbRoots.entrySet()) {
            converted.put(entry.getKey(), entry.getValue().toBLib());
        }
        // ⚠ Loaded through THIS class so the resources are read from avp_alien's own jar. Under NeoForge's module
        // layer a BLib class cannot be relied on to see another mod's resources.
        return new AnimatedGeoHitboxProfile(
            GeoHitboxProfile.load(
                AlienResources.location(modelName),
                AnimatedGeoHitboxProfile.class,
                "/assets/avp_alien/geo/entity/" + modelName + ".geo.json",
                "/assets/avp_alien/animations/entity/" + modelName + ".animation.json",
                converted
            )
        );
    }

    /** The BLib profile, for client code that needs to know about hitbox groups. */
    GeoHitboxProfile blib() {
        return profile;
    }

    List<LimbHitboxVolume> volumes(LivingEntity entity, String animationName, double animationTimeSeconds) {
        return profile.volumes(entity, animationName, animationTimeSeconds);
    }

    double animationLengthSeconds(String animationName) {
        return profile.animationLengthSeconds(animationName);
    }

    /** Returns the first authored animation available in this model, falling back to its neutral pose. */
    String firstAnimation(String... candidates) {
        return profile.firstAnimation(candidates);
    }

    record LimbRule(
        ResourceLocation limbId,
        float healthDamageMultiplier,
        float limbDamageMultiplier,
        float limbDamageThreshold,
        double padding,
        boolean includeDescendants
    ) {

        LimbRule(
            ResourceLocation limbId,
            float healthDamageMultiplier,
            float limbDamageMultiplier,
            float limbDamageThreshold,
            double padding
        ) {
            this(limbId, healthDamageMultiplier, limbDamageMultiplier, limbDamageThreshold, padding, true);
        }

        GeoHitboxProfile.LimbRule toBLib() {
            return new GeoHitboxProfile.LimbRule(
                limbId,
                healthDamageMultiplier,
                limbDamageMultiplier,
                limbDamageThreshold,
                padding,
                includeDescendants
            );
        }
    }
}
