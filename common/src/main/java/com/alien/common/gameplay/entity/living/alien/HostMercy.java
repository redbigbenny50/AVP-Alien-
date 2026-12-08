package com.alien.common.gameplay.entity.living.alien;

import com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import com.alien.common.util.AlienPredicates;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;

/**
 * When the hive stops sparing a host (anything carrying an embryo). Hit an alien and that alien fights back for the
 * usual retaliation grudge. Attack a royal (queen, empress or harbinger) and every alien of her lineage may target the
 * host until the embryo leaves; a royal with no lineage marks it for every alien. Stored as an entity tag so it saves
 * with the entity; cleared by Host.removeEmbryo.
 */
public final class HostMercy {

    /** The mark itself. Global form (every alien) is the bare prefix; the lineage form appends ":" and the lineage. */
    private static final String TAG = "avp_alien.host_mercy_lost";

    /** Ticks. Matches AlienPredicates.RETALIATION_GRUDGE_TICKS - the grudge every alien already keeps. */
    private static final int STRUCK_GRUDGE_TICKS = 200;

    private HostMercy() {
        throw new UnsupportedOperationException();
    }

    /**
     * Called at the top of a royal's {@code hurt}, before anything can absorb the blow, so the mark doesn't depend on
     * whether the hit counted. Server side.
     */
    public static void onRoyalStruck(Alien royal, DamageSource source) {
        if (royal.level().isClientSide || !isRoyal(royal)) {
            return;
        }

        if (!(source.getEntity() instanceof LivingEntity attacker) || !AlienPredicates.hasEmbryo(attacker)) {
            return;
        }

        // Creative and spectator players never count.
        if (attacker instanceof Player player && (player.isCreative() || player.isSpectator())) {
            return;
        }

        var lineage = AlienTerritoryWarSystem.lineageOf(royal.getUUID());
        attacker.addTag(lineage == null ? TAG : TAG + ":" + lineage);
    }

    /**
     * {@return whether this counts as a royal for the mercy rule} The QUEENS tag includes empresses; harbingers have
     * their own tag.
     */
    private static boolean isRoyal(Alien alien) {
        return alien.getType().is(AlienEntityTypeTags.QUEENS) || alien.getType().is(AlienEntityTypeTags.HARBINGERS);
    }

    /**
     * {@return whether this alien may target this host despite the embryo} Only asked about a host carrying a
     * same-strain embryo - the rival-strain case was never spared.
     */
    public static boolean isLifted(Alien alien, LivingEntity host) {
        // Rule 1: it hit this alien recently.
        if (host == alien.getLastHurtByMob() && alien.tickCount - alien.getLastHurtByMobTimestamp() < STRUCK_GRUDGE_TICKS) {
            return true;
        }

        var tags = host.getTags();

        if (tags.isEmpty()) {
            return false;
        }

        // Rule 2: it attacked a royal - hers (by lineage), or any royal with no lineage on record.
        if (tags.contains(TAG)) {
            return true;
        }

        var lineage = AlienTerritoryWarSystem.lineageOf(alien.getUUID());

        return lineage != null && tags.contains(TAG + ":" + lineage);
    }

    /** The embryo has left the body: the host is spared again if it is ever re-infected. */
    public static void clear(Entity host) {
        var marks = new ArrayList<String>();

        for (var tag : host.getTags()) {
            if (tag.equals(TAG) || tag.startsWith(TAG + ":")) {
                marks.add(tag);
            }
        }

        for (var mark : marks) {
            host.removeTag(mark);
        }
    }
}
