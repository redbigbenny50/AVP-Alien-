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
 * Makes our mobs animate when a player is morphed into one with ReMorphed / Walkers.
 * <p>
 * [stated] Oct 23 - "this last mod is supposed to let people morph into our models but the animations dont work for
 * them ... see what can be done if anything to make it compatible for the animations to work if this is installed
 * without it affecting the mob entities themselves."
 * </p>
 * <p>
 * ⚠ WHY THEY NEVER MOVED. ReMorphed is a front end for Walkers, and Walkers draws a morph by keeping a client-side copy
 * of the mob (the "shape") and copying the player's position, rotation, walk cycle, swing and ground contact onto it
 * every frame before rendering it. Our animators do not read any of that for the gait: they read flags the SERVER sets
 * while it runs the mob's AI - {@code isMovingHorizontally}, {@code isMovingQuickly},
 * {@code attackType}/{@code attackId}. A shape has no server-side AI, so those flags sat at their defaults forever and
 * every morph stood in its idle clip, sliding along the ground.
 * </p>
 * <p>
 * ⭐ THE FIX USES WALKERS' OWN HOOK. Walkers calls an {@code EntityUpdater} registered for an entity type on that type's
 * shape, every frame, right after its own copying and right before the render. We register one for every avp_alien type
 * and set those same flags from the PLAYER: moving, sprinting, swinging. Nothing else calls it, so a real mob is never
 * touched - and these flags only ever sync server-to-client, so setting them on a client-side copy goes nowhere.
 * </p>
 * <p>
 * ⚠ SOFT DEPENDENCY BY REFLECTION. avp_alien does not compile against Walkers, and nothing here touches a Walkers class
 * unless Walkers is installed. Any failure is logged once and the morph simply looks the way it did before.
 * </p>
 * <p>
 * ⚠ DELIBERATELY NOT MAPPED: crawling. A crawling xenomorph has a smaller hitbox, and Walkers sizes the PLAYER from the
 * shape - flipping the flag on the client alone would shrink the player's box on one side of the connection only.
 * </p>
 */
public final class WalkersShapeAnimations {

    private static final BLibMod MOD = BLibAPI.createMod("walkers");

    private static final String UPDATERS_CLASS = "tocraft.walkers.api.model.EntityUpdaters";

    private static final String UPDATER_INTERFACE = "tocraft.walkers.api.model.EntityUpdater";

    /** Horizontal travel per tick, squared, above which the morph counts as walking - 0.01 blocks a tick. */
    private static final double MOVING_EPSILON_SQUARED = 1.0E-4;

    /** Per-shape bookkeeping for swings. Weak: a shape dropped by Walkers is collected with it. Client thread only. */
    private static final Map<LivingEntity, ShapeState> STATES = new WeakHashMap<>();

    /** Each caste's standing attacks, read once per class. */
    private static final Map<Class<?>, List<AttackType>> STANDING_ATTACKS = new HashMap<>();

    private WalkersShapeAnimations() {}

    /** The resolved Walkers hook, kept until our entity types exist to be registered with it. */
    private static java.lang.reflect.Method registerMethod;

    private static Object updater;

    /** True from {@link #register} until our entity types have actually been handed to Walkers. */
    private static boolean pending;

    /**
     * Call once from client setup. Does nothing when Walkers is not installed.
     * <p>
     * 🚨 Oct 23 - [stated] "still animations not working per tester." His log said it outright: "Walkers detected:
     * morph animations hooked for 0 avp_alien entity types". On NeoForge this runs while mods are being CONSTRUCTED,
     * before any entity type is registered, so the registry walk found nothing of ours and nothing was hooked (Fabric
     * runs client setup after registration, which is why it compiled and looked right). Now this only resolves the
     * hook; the types are handed over by {@link #retryIfPending} on the first client tick that can see them.
     * </p>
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

    /**
     * Hands our entity types to Walkers once they exist. Called every client tick; a single boolean check once done.
     * Until our types are registered it simply finds none and waits for the next tick.
     */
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

    /**
     * One frame of a morphed player's shape. Only ever handed a Walkers shape - never a real mob.
     */
    private static void update(Player player, LivingEntity shape) {
        if (!(shape instanceof com.alien.common.gameplay.entity.living.alien.Alien alien)) {
            return;
        }

        // ⚠ MEASURED FROM POSITION, NOT DELTA MOVEMENT. On the client a REMOTE player carries no delta movement at all
        // (their position is interpolated from the server's updates), so reading it would leave every other player's
        // morph standing still. xo/yo/zo are where the player was a tick ago, for local and remote players alike.
        var dx = player.getX() - player.xo;
        var dy = player.getY() - player.yo;
        var dz = player.getZ() - player.zo;
        var moving = dx * dx + dz * dz > MOVING_EPSILON_SQUARED;

        alien.isMovingHorizontally.set(moving);
        alien.isMovingQuickly.set(moving && player.isSprinting());

        // The jump and land clips read the vertical motion; same reason as above for taking it from position.
        shape.setDeltaMovement(dx, dy, dz);

        if (alien instanceof Xenomorph xenomorph) {
            updateAttack(player, xenomorph);
        }
    }

    /**
     * A new swing plays one of the caste's own standing attacks, the way the mob's AI would start one: a new attack
     * type and a new attack id. The type is cleared when that attack's own duration is up, which hands the body back to
     * the gait - the animators play no walk or idle while an attack type is set.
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
     * The caste's standing attacks: every {@code static final AttackType} its class (and any parent below Xenomorph)
     * declares, minus the prone ones - a morph is always upright. Cycled in turn, so repeated swings show the caste's
     * whole set rather than one clip.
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
