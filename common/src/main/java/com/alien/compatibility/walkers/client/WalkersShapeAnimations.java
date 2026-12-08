package com.alien.compatibility.walkers.client;

import com.alien.Alien;
import com.alien.common.gameplay.entity.living.alien.xenomorph.AttackType;
import com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph;
import com.blib.api.BLibAPI;
import com.blib.api.common.mod.v1.BLibMod;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Animates our mobs when a player is morphed into one with ReMorphed / Walkers. Walkers draws a client-side copy of the
 * mob (the shape), but our animators read server-set flags ({@code isMovingHorizontally}, {@code isMovingQuickly},
 * {@code attackType}/{@code attackId}) that a shape never gets. Walkers' per-type {@code EntityUpdater} hook sets them
 * from the player instead; it only runs on shapes, so real mobs are untouched. Soft dependency by reflection; failures
 * are logged once. Crawling is not mapped: Walkers sizes the player from the shape, which would desync the hitbox.
 */
public final class WalkersShapeAnimations {

    private static final BLibMod MOD = BLibAPI.createMod("walkers");

    private static final String UPDATERS_CLASS = "tocraft.walkers.api.model.EntityUpdaters";

    private static final String UPDATER_INTERFACE = "tocraft.walkers.api.model.EntityUpdater";

    /** Horizontal travel per tick, squared, above which the morph counts as walking (0.01 blocks a tick). */
    private static final double MOVING_EPSILON_SQUARED = 1.0E-4;

    /** Per-shape bookkeeping for swings. Weak: a shape dropped by Walkers is collected with it. Client thread only. */
    private static final Map<LivingEntity, ShapeState> STATES = new WeakHashMap<>();

    /** Each caste's standing attacks, read once per class. */
    private static final Map<Class<?>, List<AttackType>> STANDING_ATTACKS = new HashMap<>();

    private WalkersShapeAnimations() {}

    /** The resolved Walkers hook, kept until our entity types exist to register with it. */
    private static java.lang.reflect.Method registerMethod;

    private static Object updater;

    /** True from {@link #register} until our entity types have actually been handed to Walkers. */
    private static boolean pending;

    /**
     * Call once from client setup; does nothing without Walkers. Only resolves the hook: on NeoForge this runs before
     * our entity types are registered, so {@link #retryIfPending} hands them over on the first client tick that can see
     * them.
     */
    public static void register() {
        if (!MOD.isLoaded()) {
            return;
        }

        try {
            var updatersClass = Class.forName(UPDATERS_CLASS);
            var updaterInterface = Class.forName(UPDATER_INTERFACE);
            registerMethod = updatersClass.getMethod("register", EntityType.class, updaterInterface);
            updater = Proxy.newProxyInstance(
                updaterInterface.getClassLoader(),
                new Class<?>[] { updaterInterface },
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "update" -> {
                            if (
                                args != null && args.length == 2 && args[0] instanceof Player player
                                    && args[1] instanceof LivingEntity shape
                            ) {
                                update(player, shape);
                            }
                            return null;
                        }
                        case "hashCode" -> {
                            return System.identityHashCode(proxy);
                        }
                        case "equals" -> {
                            return args != null && args.length == 1 && proxy == args[0];
                        }
                        case "toString" -> {
                            return "avp_alien Walkers shape animations";
                        }
                        default -> {
                            return null;
                        }
                    }
                }
            );
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            Alien.LOGGER.warn("Walkers detected but its shape hook could not be found; morphs will not animate", exception);
            return;
        }

        pending = true;
        retryIfPending();
    }

    /** Hands our entity types to Walkers once they exist. Called every client tick; just a boolean check once done. */
    public static void retryIfPending() {
        if (!pending) {
            return;
        }

        var registered = 0;

        try {
            for (var entry : BuiltInRegistries.ENTITY_TYPE.entrySet()) {
                if (Alien.MOD_ID.equals(entry.getKey().location().getNamespace())) {
                    registerMethod.invoke(null, entry.getValue(), updater);
                    registered++;
                }
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException exception) {
            pending = false;
            Alien.LOGGER.warn("Walkers detected but its shape hook could not be registered; morphs will not animate", exception);
            return;
        }

        if (registered == 0) {
            return;
        }

        pending = false;
        Alien.LOGGER.info("Walkers detected: morph animations hooked for {} avp_alien entity types", registered);
    }

    /** One frame of a morphed player's shape. Only ever handed a Walkers shape, never a real mob. */
    private static void update(Player player, LivingEntity shape) {
        if (!(shape instanceof com.alien.common.gameplay.entity.living.alien.Alien alien)) {
            return;
        }

        // Measured from position, not delta movement: remote players carry no delta movement on the client, while
        // xo/yo/zo work for local and remote players alike.
        var dx = player.getX() - player.xo;
        var dy = player.getY() - player.yo;
        var dz = player.getZ() - player.zo;
        var moving = dx * dx + dz * dz > MOVING_EPSILON_SQUARED;

        alien.isMovingHorizontally.set(moving);
        alien.isMovingQuickly.set(moving && player.isSprinting());

        // The jump and land clips read vertical motion, also taken from position.
        shape.setDeltaMovement(dx, dy, dz);

        if (alien instanceof Xenomorph xenomorph) {
            updateAttack(player, xenomorph);
        }
    }

    /**
     * A new swing plays one of the caste's standing attacks with a new attack type and id, as the mob's AI would. The
     * type clears when that attack's duration ends, handing the body back to the gait.
     */
    private static void updateAttack(Player player, Xenomorph xenomorph) {
        var state = STATES.computeIfAbsent(xenomorph, ignored -> new ShapeState());
        var now = player.tickCount;

        if (player.swinging && !state.wasSwinging) {
            var attacks = standingAttacks(xenomorph.getClass());

            if (!attacks.isEmpty()) {
                var attack = attacks.get(Math.floorMod(state.nextAttack++, attacks.size()));
                xenomorph.attackType.set(attack);
                xenomorph.attackId.set(xenomorph.attackId.get() + 1);
                state.attackEndsAt = now + Math.max(1, attack.defaultDurationInTicks());
            }
        }

        state.wasSwinging = player.swinging;

        if (!xenomorph.attackType.get().isNone() && now >= state.attackEndsAt) {
            xenomorph.attackType.set(AttackType.NONE);
        }
    }

    /**
     * The caste's standing attacks: every {@code static final AttackType} its class (and parents below Xenomorph)
     * declares, minus prone ones. Cycled in turn so repeated swings show the whole set.
     */
    private static List<AttackType> standingAttacks(Class<?> casteClass) {
        return STANDING_ATTACKS.computeIfAbsent(casteClass, ignored -> {
            var attacks = new ArrayList<AttackType>();

            for (Class<?> type = casteClass; type != null && type != Xenomorph.class; type = type.getSuperclass()) {
                for (var field : type.getDeclaredFields()) {
                    var modifiers = field.getModifiers();

                    if (!Modifier.isStatic(modifiers) || field.getType() != AttackType.class) {
                        continue;
                    }

                    try {
                        field.setAccessible(true);

                        if (
                            field.get(null) instanceof AttackType attack && !attack.isNone() && !attack.crawlAttack()
                                && !attacks.contains(attack)
                        ) {
                            attacks.add(attack);
                        }
                    } catch (ReflectiveOperationException | RuntimeException ignoredField) {
                        // An attack we cannot read is an attack the morph does not play; nothing else depends on it.
                    }
                }
            }

            return List.copyOf(attacks);
        });
    }

    private static final class ShapeState {

        private boolean wasSwinging;

        private int nextAttack;

        private int attackEndsAt;
    }
}
