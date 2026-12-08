package com.alien.common.gameplay.entity.living.alien.adolescent.ai;

import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.player.Player;

/**
 * What a juvenile may eat: small passive mobs (the {@code juvenile_prey} tag, so it retunes from data) and any baby
 * animal, since calves are prey but cows are not. The fox is the size ceiling. This is about size, not hostility;
 * self-defence is {@link CorneredTracker}'s question.
 */
public final class JuvenilePrey {

    private JuvenilePrey() {}

    public static boolean isPrey(LivingEntity candidate) {
        if (!candidate.isAlive() || candidate instanceof Player) {
            return false;
        }

        // Never its own kind, whatever the tag says, so a juvenile can't eat eggs, facehuggers or its hive.
        if (candidate instanceof Alien) {
            return false;
        }

        if (candidate.getType().is(AlienEntityTypeTags.JUVENILE_PREY)) {
            return true;
        }

        // Baby animals only, not anything with isBaby: that would admit baby zombies and hoglins.
        return candidate instanceof Animal animal && animal.isBaby();
    }
}
