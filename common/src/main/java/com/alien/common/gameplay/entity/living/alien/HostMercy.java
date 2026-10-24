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
 * When a host - anything carrying an embryo - stops being spared by the hive.
 * <p>
 * The hive leaves its incubators alone: a host carries the next generation. But that mercy was unconditional, so a host
 * could fight with impunity. Oct 17 - [stated] "right now once a predator is infected with an embryo the aliens
 * completely ignore it even when it whoops their ass. so any host that hits an alien gets attacked. any host that
 * attacks an alien queen their ignore is lifted and the whole hive attacks."
 * <h2>The two rules</h2>
 * <ol>
 * <li><b>Hit an alien, that alien fights back.</b> For the same 10 s grudge every alien already keeps against whatever
 * last hurt it (AlienPredicates' retaliation override), using vanilla's own last-attacker record. Nothing is
 * stored.</li>
 * <li><b>Attack a royal (queen, empress or harbinger), lose the mercy for good</b> - for as long as the embryo stays
 * in. Every alien of HER lineage (her hive and its daughters) may then target the host, so her whole hive turns on it
 * through its ordinary threat rules: inside a hive a player or a yautja in reach is a target the moment validity
 * allows. ⚠ A royal with no recorded lineage (a legacy queen) marks the host for every alien instead, so the rule never
 * silently does nothing.</li>
 * </ol>
 * <h2>⚠ Stored as an entity TAG, not mixin data</h2> Vanilla saves an entity's tags with it, so the mark survives a
 * reload with no new save field and no mixin. Cleared by Host.removeEmbryo - every way an embryo leaves the body goes
 * through it - so a host who is cured and later re-infected starts spared again.
 * <h2>What still protects a host</h2> Everything else in the target rules: a captured host on a drone's back is cargo,
 * a host with a parasite still attached is left alone, a host carrying a RIVAL strain's embryo was never spared at all.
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
     * Called at the top of a royal's {@code hurt}, before anything can absorb the blow - a downed empress's finisher
     * bar returns early, and the mark must not depend on whether the hit "counted". Server side.
     */
    public static void onRoyalStruck(Alien royal, DamageSource source) {
        if (royal.level().isClientSide || !isRoyal(royal)) {
            return;
        }

        if (!(source.getEntity() instanceof LivingEntity attacker) || !AlienPredicates.hasEmbryo(attacker)) {
            return;
        }

        // ⚠ Creative and spectator players never count - same as for aggro and claiming everywhere else.
        if (attacker instanceof Player player && (player.isCreative() || player.isSpectator())) {
            return;
        }

        var lineage = AlienTerritoryWarSystem.lineageOf(royal.getUUID());
        attacker.addTag(lineage == null ? TAG : TAG + ":" + lineage);
    }

    /**
     * {@return whether this counts as a royal for the mercy rule} Oct 17 - [stated] "when i say queen i mean empress
     * too and harbinger". The QUEENS tag already holds #empresses; the harbinger has its own tag (every strain).
     */
    private static boolean isRoyal(Alien alien) {
        return alien.getType().is(AlienEntityTypeTags.QUEENS) || alien.getType().is(AlienEntityTypeTags.HARBINGERS);
    }

    /**
     * {@return whether this alien may target this host despite the embryo} Only asked about a host carrying a
     * same-strain embryo - the rival-strain case was never spared.
     */
    public static boolean isLifted(Alien alien, LivingEntity host) {
        // Rule 1: it hit THIS alien, recently.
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
