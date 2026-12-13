package com.alien.common.gameplay.hive.war;

import com.alien.Alien;
import com.alien.common.gameplay.hive.economy.CasteResolver;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

import java.util.List;

/**
 * Feeds a war from the reserves, raid castes included. The bank drips rather than dumps: each cycle tops the home
 * garrison up toward {@code FIELD_TARGET} by at most one wave, so losses pull replacements without a lag spike. A floor
 * of reserves is kept for the queen until the last stand, when nobody else is left to send.
 */
public final class WarMobilization {

    /** Cadence: three seconds. */
    private static final long INTERVAL_TICKS = 60L;

    /** How many members a hive at war tries to keep standing. */
    private static final int FIELD_TARGET = 12;

    /** The most that may materialise in one cycle. */
    private static final int WAVE_SIZE = 4;

    /**
     * Banked fighters (the draw castes, not eggs, royals or harbingers) kept for the queen's own guard while anyone
     * else is still fighting.
     */
    private static final int QUEEN_BANK_FLOOR = 8;

    /** Last-stand stat bonus when the queen falls. */
    private static final double LAST_STAND_BONUS = 0.25D;

    private static final ResourceLocation LAST_STAND_MODIFIER =
        ResourceLocation.fromNamespaceAndPath(Alien.MOD_ID, "last_stand");

    /**
     * Heaviest first; also the order war losses are taken in (WarSimulation). The raid castes are in the draw.
     * Harbingers are absent on purpose: too large for hallway combat, they only defend the raid and queen chambers.
     */
    static final List<TagKey<EntityType<?>>> DRAW_ORDER = List.of(
        AlienEntityTypeTags.PRAETORIANS,
        AlienEntityTypeTags.CRUSHERS,
        AlienEntityTypeTags.PREDALIENS,
        AlienEntityTypeTags.WARRIORS,
        AlienEntityTypeTags.SPITTERS,
        AlienEntityTypeTags.PROWLERS,
        AlienEntityTypeTags.RUNNERS,
        AlienEntityTypeTags.DRONES
    );

    private WarMobilization() {}

    /**
     * Whether this type is one the war draws from the bank; eggs, royals and harbingers don't count toward the floor.
     */
    private static boolean isDrawCaste(EntityType<?> type) {
        for (var caste : DRAW_ORDER) {
            if (type.is(caste)) {
                return true;
            }
        }
        return false;
    }

    public static boolean shouldFire(long currentTick) {
        return currentTick % INTERVAL_TICKS == 0L;
    }

    public static void run(ServerLevel level, HiveLocation location) {
        if (!location.isAtWar() || !location.isAlive()) {
            return;
        }

        int standing = countHomeGarrison(level, location);
        boolean lastStand = location.isInLastStand();

        // Everyone already out gets the last-stand bonus, not just the newly spawned.
        if (lastStand) {
            applyLastStandToField(level, location);
        }

        if (standing >= FIELD_TARGET) {
            return;
        }

        // The floor stands until the hive has nothing else. In the last stand with an empty field, it opens.
        int floor = lastStand && standing == 0 ? 0 : QUEEN_BANK_FLOOR;
        int wanted = Math.min(WAVE_SIZE, FIELD_TARGET - standing);
        int sent = 0;

        for (var caste : DRAW_ORDER) {
            if (sent >= wanted) {
                break;
            }
            var variant = location.lineageVariantOrNull();
            var type = variant == null ? null : CasteResolver.entityTypeForCaste(variant, caste);
            if (type == null) {
                continue;
            }
            while (sent < wanted && location.localReserves().getReliableCountMatching(WarMobilization::isDrawCaste) > floor) {
                if (location.localReserves().getReliableCount(type) <= 0) {
                    break;
                }
                var spawned = HiveLoadedSpawner.trySpawnFromReserves(level, location, type, musterPos(level, location));
                if (!(spawned instanceof Mob fighter)) {
                    break;
                }
                if (lastStand) {
                    applyLastStand(fighter);
                }
                sent++;
            }
        }

        if (sent > 0) {
            markLineageDirty(location);
            Alien.LOGGER.debug(
                "War: hive {} sent a wave of {} ({} standing, floor {}{}).",
                location.id(),
                sent,
                standing,
                floor,
                lastStand ? ", LAST STAND" : ""
            );
        }
    }

    /**
     * The last stand when the queen falls: health, damage and speed up by {@code LAST_STAND_BONUS}. Transient
     * modifiers, so a reload drops them; when the war ends, {@link #endLastStand} takes them off loaded members.
     */
    public static void applyLastStand(LivingEntity fighter) {
        bump(fighter.getAttribute(Attributes.ATTACK_DAMAGE));
        bump(fighter.getAttribute(Attributes.MOVEMENT_SPEED));
        var health = fighter.getAttribute(Attributes.MAX_HEALTH);
        if (bump(health)) {
            fighter.setHealth(fighter.getHealth() * (float) (1.0D + LAST_STAND_BONUS));
        }
    }

    private static boolean bump(AttributeInstance attribute) {
        if (attribute == null || attribute.getModifier(LAST_STAND_MODIFIER) != null) {
            return false;
        }
        attribute.addTransientModifier(
            new AttributeModifier(LAST_STAND_MODIFIER, LAST_STAND_BONUS, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
        );
        return true;
    }

    /** The war is over: loaded survivors lose the last-stand bonus (it was never removed, so they kept it). */
    public static void endLastStand(ServerLevel level, HiveLocation location) {
        for (var members : location.loadedMembersByType().values()) {
            for (var uuid : members) {
                if (level.getEntity(uuid) instanceof LivingEntity member) {
                    for (
                        var attribute : new net.minecraft.world.entity.ai.attributes.AttributeInstance[] {
                            member.getAttribute(Attributes.ATTACK_DAMAGE),
                            member.getAttribute(Attributes.MOVEMENT_SPEED),
                            member.getAttribute(Attributes.MAX_HEALTH)
                        }
                    ) {
                        if (attribute != null) {
                            attribute.removeModifier(LAST_STAND_MODIFIER);
                        }
                    }

                    // Health above the restored maximum comes down to it.
                    if (member.getHealth() > member.getMaxHealth()) {
                        member.setHealth(member.getMaxHealth());
                    }
                }
            }
        }
    }

    private static void applyLastStandToField(ServerLevel level, HiveLocation location) {
        for (var members : location.loadedMembersByType().values()) {
            for (var uuid : members) {
                if (level.getEntity(uuid) instanceof LivingEntity member && member.isAlive()) {
                    applyLastStand(member);
                }
            }
        }
    }

    /**
     * The home garrison: members standing on our own claimed ground. A wave sent into the enemy hive is still a loaded
     * member, so counting all members would never refill home behind an offensive.
     */
    private static int countHomeGarrison(ServerLevel level, HiveLocation location) {
        int standing = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (!entry.getKey().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            for (var uuid : entry.getValue()) {
                if (
                    level.getEntity(uuid) instanceof LivingEntity member
                        && member.isAlive()
                        && location.claimedChunks().contains(member.chunkPosition())
                ) {
                    standing++;
                }
            }
        }
        return standing;
    }

    /** Where a wave forms up: the hive floor at its centre, the same anchor the rest of the hive spawns against. */
    private static BlockPos musterPos(net.minecraft.world.level.Level level, HiveLocation location) {
        var centre = location.centerPos();
        // throneFloorY, not hiveFloorY: in build-free the latter is 24 blocks under the queen, inside rock.
        return new BlockPos(centre.getX(), location.throneFloorY(level) + 1, centre.getZ());
    }

    /** Registry-reachable mutation: mark it or an unloaded hive's spend is never written. */
    private static void markLineageDirty(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (
            faction != null
                && faction.data() instanceof com.alien.common.gameplay.hive.faction.LineageFactionData lineage
        ) {
            lineage.markDirty();
        }
    }
}
