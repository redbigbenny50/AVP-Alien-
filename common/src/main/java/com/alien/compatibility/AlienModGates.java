package com.alien.compatibility;

import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.compatibility.avp_human.AVPHuman;
import com.alien.compatibility.avp_predator.AVPPredator;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EntityType;
import org.jetbrains.annotations.Nullable;

/**
 * Entities that need a sibling mod present to exist: irradiated aliens need AVP: Human, predaliens need AVP: Predator
 * ({@code irradiated_predalien} needs both). They stay registered either way so saves, tags and loot tables don't
 * break. Creative tabs already hide them; this covers {@code /summon}, old spawn eggs, spawners and other spawns.
 */
public final class AlienModGates {

    public static final String AVP_HUMAN_NAME = "AVP: Human";

    public static final String AVP_PREDATOR_NAME = "AVP: Predator";

    private AlienModGates() {}

    /**
     * The display name of a missing sibling mod this entity needs, or null if it may spawn. Runs on every entity added
     * to a server level, so the both-installed case returns before any tag lookup.
     */
    public static @Nullable String missingModFor(EntityType<?> type) {
        var humanLoaded = AVPHuman.MOD.isLoaded();
        var predatorLoaded = AVPPredator.MOD.isLoaded();
        if (humanLoaded && predatorLoaded) {
            return null;
        }

        if (!humanLoaded && type.is(AlienEntityTypeTags.IRRADIATED_ALIENS)) {
            return AVP_HUMAN_NAME;
        }
        if (!predatorLoaded && type.is(AlienEntityTypeTags.PREDALIENS)) {
            return AVP_PREDATOR_NAME;
        }
        return null;
    }

    /** Player-facing message naming the missing mod. */
    public static Component refusalMessage(EntityType<?> type, String missingMod) {
        return Component.empty()
            .append(type.getDescription())
            .append(Component.literal(" needs " + missingMod + " installed, so nothing was spawned."));
    }
}
