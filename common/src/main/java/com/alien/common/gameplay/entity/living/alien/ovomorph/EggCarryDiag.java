package com.alien.common.gameplay.entity.living.alien.ovomorph;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * 🚨 TEMPORARY - Nov 22 egg-carrying diagnostic. Remove once the "can't put the egg down" field report is explained.
 * <p>
 * Every line starts with {@code EGG-DIAG} so one search of the log finds the whole story. It writes one line for each
 * step a pick-up or put-down goes through, on BOTH sides:
 * <ul>
 * <li>{@code CLIENT right-click} (the player's own latest.log) - what their game was aiming at when they clicked.</li>
 * <li>{@code SERVER entity-click arrived} - the click reached the server, and at which entity.</li>
 * <li>{@code SERVER egg saw the click} - it got past every other mod and into the egg's own code.</li>
 * <li>{@code SERVER entity-click BLOCKED} - it arrived but never reached the egg: something cancelled it.</li>
 * <li>{@code SERVER block-click / air-click / drop-key} - the other things a carrier can do.</li>
 * <li>{@code PICKED UP / PUT DOWN / refused} - what the egg code decided.</li>
 * </ul>
 * ⚡ Only ever writes when a player is carrying an egg or clicking one; nothing runs per tick.
 */
public final class EggCarryDiag {

    /** Counts every server-side call into Ovomorph.mobInteract, so a click that never got there can be spotted. */
    private static int mobInteractCalls;

    private EggCarryDiag() {}

    public static void log(String message, Object... args) {
        com.alien.Alien.LOGGER.info("EGG-DIAG " + message, args);
    }

    public static int mobInteractCalls() {
        return mobInteractCalls;
    }

    public static String name(@Nullable Entity entity) {
        if (entity == null) {
            return "none";
        }
        if (entity instanceof Player player) {
            return player.getGameProfile().getName();
        }
        return BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()) + "#" + entity.getId();
    }

    public static String hand(Player player) {
        var stack = player.getMainHandItem();
        return stack.isEmpty() ? "empty" : String.valueOf(BuiltInRegistries.ITEM.getKey(stack.getItem()));
    }

    /** One word for what an entity-click packet asks for. */
    public static String action(ServerboundInteractPacket packet) {
        var reader = new ActionReader();
        packet.dispatch(reader);
        return reader.action;
    }

    /** The first line of Ovomorph.mobInteract on the server. */
    public static void onMobInteract(Ovomorph egg, Player player, InteractionHand hand) {
        mobInteractCalls++;

        if (hand != InteractionHand.MAIN_HAND) {
            return;
        }

        log(
            "SERVER egg saw the click: player={} egg={} crouch={} hand={} eggIsInTheirArms={} pause={} rooted={} tied={} canBePickedUp={} onGround={} eggRiding={}",
            name(player),
            name(egg),
            player.isShiftKeyDown(),
            hand(player),
            egg.getVehicle() == player,
            egg.isInCarryTogglePause(),
            egg.isRooted.get(),
            egg.isTied(),
            egg.canBePickedUp(),
            egg.onGround(),
            name(egg.getVehicle())
        );
    }

    /** Server, as an entity-click packet arrives. Returns true when the click is a main-hand use of an egg. */
    public static boolean onEntityClick(ServerPlayer player, ServerboundInteractPacket packet) {
        var target = packet.getTarget(player.serverLevel());
        var carried = EggCarrying.carriedBy(player);

        if (carried == null && !(target instanceof Ovomorph)) {
            return false;
        }

        var action = action(packet);

        log(
            "SERVER entity-click arrived: player={} action={} crouch={} target={} targetIsTheirEgg={} carrying={} hand={} inReach={}",
            name(player),
            action,
            packet.isUsingSecondaryAction(),
            name(target),
            target != null && target == carried,
            name(carried),
            hand(player),
            target != null && player.canInteractWithEntity(target.getBoundingBox(), 3.0)
        );

        return target instanceof Ovomorph && "use-main-hand".equals(action);
    }

    /** Server, after that packet was handled: it was a main-hand use of an egg and the egg never heard of it. */
    public static void onEntityClickBlocked(ServerPlayer player, ServerboundInteractPacket packet) {
        var target = packet.getTarget(player.serverLevel());

        log(
            "SERVER entity-click BLOCKED: player={} target={} - the click arrived but never reached the egg. inReach={} insideWorldBorder={} targetAlive={} spectator={} - if those are true/true/true/false another mod cancelled it",
            name(player),
            name(target),
            target != null && player.canInteractWithEntity(target.getBoundingBox(), 3.0),
            target != null && player.serverLevel().getWorldBorder().isWithinBounds(target.blockPosition()),
            target != null && target.isAlive(),
            player.isSpectator()
        );
    }

    private static final class ActionReader implements ServerboundInteractPacket.Handler {

        private String action = "unknown";

        @Override
        public void onInteraction(InteractionHand hand) {
            action = hand == InteractionHand.MAIN_HAND ? "use-main-hand" : "use-off-hand";
        }

        @Override
        public void onInteraction(InteractionHand hand, Vec3 at) {
            action = hand == InteractionHand.MAIN_HAND ? "use-at-main-hand" : "use-at-off-hand";
        }

        @Override
        public void onAttack() {
            action = "attack";
        }
    }
}
