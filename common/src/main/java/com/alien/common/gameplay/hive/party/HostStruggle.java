package com.alien.common.gameplay.hive.party;

import com.alien.AlienResources;
import com.alien.common.gameplay.entity.living.alien.Alien;
import com.alien.common.registry.init.AlienSoundEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The struggle bar: a carried player mashes jump or attack to break free; a server-side boss bar for that player only.
 * Inputs are rate-limited ({@link #MASH_COOLDOWN_TICKS}) and the bar decays after a pause, so it takes about ten
 * seconds of steady mashing. The carrier slows as it fills (-10%, -20%, -40%). A full bar calls
 * {@link HostGrabImmunity#breakCapture}: the player drops, gets 60s grab-immunity, and the carrier is stunned. Ticked
 * from the player ({@code MixinPlayer_HostCapture}), so it tears down even if the carrier stops ticking.
 */
public final class HostStruggle {

    private HostStruggle() {}

    /** Minimum ticks between accepted mashes, so an autoclicker gains nothing. */
    public static final int MASH_COOLDOWN_TICKS = 3;

    /** Bar fill per accepted mash: 60 mashes to fill, about 10 seconds of steady hammering. */
    private static final float MASH_GAIN = 1.0F / 60.0F;

    /** Ticks of silence before the bar starts bleeding back down. */
    private static final int DECAY_GRACE_TICKS = 10;

    /** Decay per tick once the grace lapses: a full bar empties in 20 seconds. */
    private static final float DECAY_PER_TICK = 1.0F / 400.0F;

    private static final ResourceLocation STRUGGLE_SPEED_MODIFIER = AlienResources.location("host_struggle_speed");

    private static final Map<ServerPlayer, State> STRUGGLES = new WeakHashMap<>();

    /** True if this player is currently being carried off by a xenomorph. */
    public static boolean isBeingCarried(Player player) {
        return player.getVehicle() instanceof Alien alien && HostCaptureTask.carriedHost(alien) == player;
    }

    /**
     * Driven from the player's own tick (server side): starts, advances and ends the struggle as the player is carried.
     */
    public static void tickPlayer(Player player) {
        if (player.level().isClientSide || !(player instanceof ServerPlayer serverPlayer)) {
            return;
        }

        if (!(player.getVehicle() instanceof Alien carrier) || HostCaptureTask.carriedHost(carrier) != player) {
            end(serverPlayer);
            return;
        }

        var state = STRUGGLES.get(serverPlayer);
        if (state == null) {
            state = begin(serverPlayer, carrier);
        }
        state.carrier = carrier;

        var now = serverPlayer.level().getGameTime();
        if (now - state.lastInputTick > DECAY_GRACE_TICKS) {
            state.fill = Math.max(0.0F, state.fill - DECAY_PER_TICK);
        }

        state.bar.setProgress(Math.clamp(state.fill, 0.0F, 1.0F));
        applySlowdown(carrier, state.fill);

        if (state.fill >= 1.0F) {
            win(serverPlayer, carrier);
        }
    }

    /** A mash arrived from the client. Rate-limited; ignored if the player is not actually struggling. */
    public static void onMash(ServerPlayer player) {
        var state = STRUGGLES.get(player);
        if (state == null) {
            return;
        }
        if (!isBeingCarried(player)) {
            return;
        }

        var now = player.level().getGameTime();
        if (now - state.lastInputTick < MASH_COOLDOWN_TICKS) {
            return; // Too soon: an autoclicker earns nothing.
        }

        state.lastInputTick = now;
        state.fill = Math.min(1.0F, state.fill + MASH_GAIN);
    }

    private static State begin(ServerPlayer player, Alien carrier) {
        var bar = new ServerBossEvent(
            Component.literal("Struggle! [ SPACE / LEFT-CLICK ]").withStyle(ChatFormatting.RED),
            BossEvent.BossBarColor.RED,
            BossEvent.BossBarOverlay.PROGRESS
        );
        bar.setProgress(0.0F);
        bar.addPlayer(player);

        var state = new State(bar, carrier);
        state.lastInputTick = player.level().getGameTime();
        STRUGGLES.put(player, state);

        // Logged so "no bar appeared" can be answered from the log.
        com.alien.Alien.LOGGER.info("Opened the struggle bar for {} - grabbed by a carrier.", player.getName().getString());

        return state;
    }

    /** The player filled the bar: they tear free and the drone is stunned. */
    private static void win(ServerPlayer player, Alien carrier) {
        HostGrabImmunity.breakCapture(carrier, player);
        end(player);

        carrier.level()
            .playSound(
                null,
                carrier.getX(),
                carrier.getY(),
                carrier.getZ(),
                AlienSoundEvents.ENTITY_XENOMORPH_ESCAPE_HOST.get(),
                SoundSource.HOSTILE,
                1.0F,
                1.0F
            );

        com.alien.Alien.LOGGER.info(
            "Player {} broke free of a capture and stunned the carrier.",
            player.getName().getString()
        );
    }

    /** Ends every struggle when the server stops. */
    public static void clear() {
        for (var player : java.util.List.copyOf(STRUGGLES.keySet())) {
            end(player);
        }

        STRUGGLES.clear();
    }

    /** Ends a struggle for any reason: won, rescued, killed, dismounted, logged out. */
    public static void end(ServerPlayer player) {
        var state = STRUGGLES.remove(player);
        if (state == null) {
            return;
        }
        state.bar.removeAllPlayers();
        clearSlowdown(state.carrier);
    }

    /** Carrier speed scales down as the bar fills: 90% at a quarter, 80% at half, 60% at three quarters. */
    private static void applySlowdown(Alien carrier, float fill) {
        var attribute = carrier.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute == null) {
            return;
        }

        double reduction;
        if (fill >= 0.75F) {
            reduction = 0.40;
        } else if (fill >= 0.50F) {
            reduction = 0.20;
        } else if (fill >= 0.25F) {
            reduction = 0.10;
        } else {
            reduction = 0.0;
        }

        // Runs every tick: touch the attribute only when the step changes, since each change re-sends the speed to
        // every tracker.
        var current = attribute.getModifier(STRUGGLE_SPEED_MODIFIER);
        var currentReduction = current == null ? 0.0 : -current.amount();
        if (Math.abs(currentReduction - reduction) < 1.0E-6) {
            return;
        }

        attribute.removeModifier(STRUGGLE_SPEED_MODIFIER);

        if (reduction <= 0.0) {
            return;
        }

        attribute.addTransientModifier(
            new AttributeModifier(
                STRUGGLE_SPEED_MODIFIER,
                -reduction,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
            )
        );
    }

    private static void clearSlowdown(Alien carrier) {
        if (carrier == null) {
            return;
        }
        var attribute = carrier.getAttribute(Attributes.MOVEMENT_SPEED);
        if (attribute != null) {
            attribute.removeModifier(STRUGGLE_SPEED_MODIFIER);
        }
    }

    private static final class State {

        private final ServerBossEvent bar;

        private Alien carrier;

        private float fill;

        private long lastInputTick;

        private State(ServerBossEvent bar, Alien carrier) {
            this.bar = bar;
            this.carrier = carrier;
        }
    }
}
