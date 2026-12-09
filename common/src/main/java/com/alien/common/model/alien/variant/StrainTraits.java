package com.alien.common.model.alien.variant;

import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * How a strain differs in play, kept with the rest of its definition (AlienVariantType) so a new strain declares its
 * rules in one place instead of in if-chains through Alien.
 *
 * @param radiationVulnerable       radiation hurts it and its effects take hold (only aberrants); every other strain is
 *                                  immune
 * @param coldDamageMultiplier      damage taken from cold (freezing, cryo fuel, extreme cold)
 * @param fireDamageMultiplier      damage taken from fire
 * @param radiationDamageMultiplier damage taken from radiation, for a strain that can take any
 * @param arrivalSound              the sound when the strain first breaks out into a world
 * @param leakMessage               the chat line when it does, or null for a strain that never leaks (irradiated is
 *                                  made from an existing hive and announces itself on conversion)
 */
public record StrainTraits(
    boolean radiationVulnerable,
    float coldDamageMultiplier,
    float fireDamageMultiplier,
    float radiationDamageMultiplier,
    Supplier<SoundEvent> arrivalSound,
    @Nullable String leakMessage
) {}
