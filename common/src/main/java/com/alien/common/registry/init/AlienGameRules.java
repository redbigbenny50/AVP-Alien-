package com.alien.common.registry.init;

import com.alien.mixin.MixinGameRulesAccessor;
import com.alien.mixin.MixinGameRulesBooleanValueAccessor;
import net.minecraft.world.level.GameRules;

public final class AlienGameRules {

    /**
     * {@return the boolean rule {@code id}}, reusing one a sibling mod already registered, otherwise registering it.
     * Locked on {@code GameRules.class}, the same monitor avp_predator locks, so look-up and registration are one step.
     */
    private static GameRules.Key<GameRules.BooleanValue> sharedBoolean(String id, GameRules.Category category, boolean defaultValue) {
        synchronized (GameRules.class) {
            @SuppressWarnings("unchecked")
            GameRules.Key<GameRules.BooleanValue>[] found = new GameRules.Key[1];

            GameRules.visitGameRuleTypes(new GameRules.GameRuleTypeVisitor() {

                @Override
                public void visitBoolean(GameRules.Key<GameRules.BooleanValue> key, GameRules.Type<GameRules.BooleanValue> type) {
                    if (key.getId().equals(id)) {
                        found[0] = key;
                    }
                }
            });

            if (found[0] != null) {
                return found[0];
            }

            return MixinGameRulesAccessor.avp_alien$register(
                id,
                category,
                MixinGameRulesBooleanValueAccessor.avp_alien$create(defaultValue, (server, value) -> {})
            );
        }
    }

    public static final GameRules.Key<GameRules.BooleanValue> AVP_ALIEN_TOTEMS_PREVENT_CHESTBURSTER_DEATH =
        MixinGameRulesAccessor.avp_alien$register(
            "avpAlienTotemsPreventChestbursterDeath",
            GameRules.Category.PLAYER,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(false, (server, value) -> {})
        );

    /**
     * Whether a hive may substitute a predalien into its reserve production. Off by default, and does nothing without
     * AVP: Predator installed.
     */
    public static final GameRules.Key<GameRules.BooleanValue> AVP_ALIEN_HIVES_BREED_PREDALIENS =
        MixinGameRulesAccessor.avp_alien$register(
            "avpAlienHivesBreedPredaliens",
            GameRules.Category.SPAWNING,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(false, (server, value) -> {})
        );

    /**
     * Whether gunfire from other gun mods (TACZ, Point Blank) is balanced against this suite's guns. On by default. On:
     * parity multipliers, the shared dps budget and the hit floor apply (see GunDamageParity); off: those mods deal
     * their own damage. Read per hit. Shared with avp_predator via {@link #sharedBoolean}, since registering the same
     * rule id twice crashes at startup.
     */
    public static final GameRules.Key<GameRules.BooleanValue> GUN_BALANCING = sharedBoolean("gunBalancing", GameRules.Category.MOBS, true);

    /**
     * When on, a hive down to its last 10 members outlines them for players in its territory
     * ({@code LastMembersBeacon}). The bank still empties through the vents at 10 or fewer either way. On by default.
     */
    public static final GameRules.Key<GameRules.BooleanValue> HIVE_MEMBER_LOCATOR =
        MixinGameRulesAccessor.avp_alien$register(
            "hiveMemberLocator",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(true, (server, value) -> {})
        );

    /**
     * When on, hives block natural vanilla and other-mod mob spawning inside their slab band, built chunks and ruined
     * bands. Xenomorph spawns are never affected. On by default; read on every spawn attempt.
     */
    public static final GameRules.Key<GameRules.BooleanValue> HIVE_BLOCKS_MOB_SPAWNS =
        MixinGameRulesAccessor.avp_alien$register(
            "hiveBlocksMobSpawns",
            GameRules.Category.SPAWNING,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(true, (server, value) -> {})
        );

    /**
     * When on, wild queens stop spawning naturally (both the fresh-chunk roll and the first-queen guarantee in
     * {@code QueenNaturalSpawnTask}). Placed queens, spawn eggs, daughters and commands are unaffected, and no chunk
     * rolls are spent while it is on. Off by default.
     */
    public static final GameRules.Key<GameRules.BooleanValue> BLOCK_NATURAL_QUEEN_SPAWNS =
        MixinGameRulesAccessor.avp_alien$register(
            "blockNaturalQueenSpawns",
            GameRules.Category.SPAWNING,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(false, (server, value) -> {})
        );

    /**
     * Whether xenomorphs climb walls and ceilings. On by default. Off: nobody plans a climb, any xenomorph on a wall
     * lets go next tick, and drones and warriors fall back on the short-wall jump. Read every tick.
     */
    public static final GameRules.Key<GameRules.BooleanValue> XENO_WALL_CLIMBING =
        MixinGameRulesAccessor.avp_alien$register(
            "xenoWallClimbing",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(true, (server, value) -> {})
        );

    /**
     * Whether hives repair themselves. On by default. Off: broken hive blocks aren't replaced, placed blocks aren't
     * cleared, and repair crews stand down; damage done while off is forgotten. Carving new rooms continues.
     */
    public static final GameRules.Key<GameRules.BooleanValue> HIVE_REPAIR =
        MixinGameRulesAccessor.avp_alien$register(
            "hiveRepair",
            GameRules.Category.MOBS,
            MixinGameRulesBooleanValueAccessor.avp_alien$create(true, (server, value) -> {})
        );

    private AlienGameRules() {}

    public static void initialize() {}
}
