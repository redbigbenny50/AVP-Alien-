package com.alien.common.registry.tag;

import com.alien.AlienResources;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;

public class AlienMobEffectTags {

    public static final TagKey<MobEffect> DOES_NOT_AFFECT_ALIENS = create("does_not_affect_aliens");

    /**
     * Radiation-class effects. Refused by every alien except the aberrant strain, which is why this can't live in
     * DOES_NOT_AFFECT_ALIENS. Cross-mod ids (avp_human's) are optional entries in the json.
     */
    public static final TagKey<MobEffect> RADIATION = create("radiation");

    /**
     * Effects a chestburster does not inherit from its host. Birth copies the host's active effects onto the newborn
     * permanently, on purpose; this is the exception list for the host's lifecycle state, which describes the
     * pregnancy. Separate from {@link #DOES_NOT_AFFECT_ALIENS}: these must still affect aliens (metamorphosis drives
     * the caste ladder).
     */
    public static final TagKey<MobEffect> NOT_INHERITED_BY_EMBRYO = create("not_inherited_by_embryo");

    private static TagKey<MobEffect> create(String name) {
        return TagKey.create(Registries.MOB_EFFECT, AlienResources.location(name));
    }
}
