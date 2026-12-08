package com.alien.common.gameplay.entity.living.alien.ovomorph;

import com.alien.common.gameplay.entity.living.alien.parasite.HuggerImmunity;
import com.alien.common.model.alien.HatchState;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.util.AlienPredicates;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Carrying eggs by hand. Crouch and right-click a loose, closed egg with an empty hand to pick it up; it rides you at
 * chest height, slows you and blocks items and attacks. Put it down with the Drop key, by crouch-clicking a block or
 * the egg itself; it is let go if you die or log out. Each block walked, an egg that is not tied or frozen has an
 * {@link #OPEN_CHANCE} chance to open onto you (irradiated eggs never do). Eggs are in Carry On's blacklist, so this
 * always handles them.
 */
public final class EggCarrying {

    /** Chance per block walked that a carried egg opens. */
    public static final float OPEN_CHANCE = 0.10F;

    private static final ResourceLocation SLOW_ID = ResourceLocation.fromNamespaceAndPath("avp_alien", "carrying_egg");

    /** Carrying an egg slows you by a quarter. */
    private static final AttributeModifier SLOW = new AttributeModifier(
        SLOW_ID,
        -0.25,
        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL
    );

    /** How far in front of the carrier's middle the egg is held, and how high. */
    private static final double HOLD_FORWARD = 0.55;

    private static final double HOLD_HEIGHT = 0.5;

    /** How far away a put-down may reach - a block-placing reach. */
    private static final double PLACE_REACH = 4.5;

    private EggCarrying() {}

    /** The egg this player is carrying, or null. */
    public static @Nullable Ovomorph carriedBy(Player player) {
        for (var passenger : player.getPassengers()) {
            if (passenger instanceof Ovomorph egg) {
                return egg;
            }
        }

        return null;
    }

    public static boolean isCarrying(Player player) {
        return carriedBy(player) != null;
    }

    /** Crouching, empty main hand, nothing already in their arms, and an egg that may be picked up. */
    public static boolean canPickUp(Player player, Ovomorph egg) {
        return player.isShiftKeyDown()
            && player.getMainHandItem().isEmpty()
            && !player.isSpectator()
            && !isCarrying(player)
            && egg.canBePickedUp();
    }

    /**
     * Why a crouching, empty-handed player can't pick this egg up, for the action bar; null when nothing explains it.
     * Most often the egg is rooted (spawned, laid or hive-placed eggs start rooted) and shears cut it loose.
     */
    public static net.minecraft.network.chat.@Nullable Component whyNot(Player player, Ovomorph egg) {
        if (isCarrying(player)) {
            return net.minecraft.network.chat.Component.literal("You are already carrying an egg.");
        }
        if (egg.isRooted.get()) {
            return net.minecraft.network.chat.Component.literal("This egg is rooted - carry shears to cut it loose.");
        }
        if (!egg.getHatchState().contains(HatchState.SLEEPING)) {
            return net.minecraft.network.chat.Component.literal("This egg is opening - it can't be picked up.");
        }
        if (egg.isPassenger()) {
            return net.minecraft.network.chat.Component.literal("Someone is already carrying this egg.");
        }
        if (!egg.onGround()) {
            return net.minecraft.network.chat.Component.literal("Wait for the egg to settle on the ground.");
        }
        return null;
    }

    /** The first shears anywhere in the player's inventory (hotbar first), or EMPTY. */
    public static net.minecraft.world.item.ItemStack shearsInInventory(Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            var stack = inventory.getItem(slot);
            if (stack.is(net.minecraft.world.item.Items.SHEARS)) {
                return stack;
            }
        }
        return net.minecraft.world.item.ItemStack.EMPTY;
    }

    public static void pickUp(Player player, Ovomorph egg) {
        // See Ovomorph.clearBoardingCooldown: without this an egg lifted within 3 s of being set down drops again.
        egg.clearBoardingCooldown();
        var mounted = egg.startRiding(player, true);

        if (mounted) {
            egg.markCarryToggled();
            syncCarrier(player);
            applySlow(player);
            // Tell the carrier how to let go; the keybind component shows whatever key they have bound to Drop.
            player.displayClientMessage(
                net.minecraft.network.chat.Component.literal("Press ")
                    .append(net.minecraft.network.chat.Component.keybind("key.drop"))
                    .append(net.minecraft.network.chat.Component.literal(" to put the egg down.")),
                true
            );
            egg.level().playSound(null, egg, SoundEvents.ARMOR_EQUIP_LEATHER.value(), SoundSource.PLAYERS, 0.8F, 0.8F);
        }
    }

    /**
     * Uses the block the carrier is looking at, past the egg in their arms. The carried egg can be aimed at and sits in
     * front of their eyes, so clicks on a door, button or pedestal behind it would hit the egg; this passes them to the
     * block within normal reach, as an empty-handed click.
     *
     * @param player the carrier
     * @return the block's result, or PASS when no block is in reach
     */
    public static InteractionResult useBlockBehind(Player player) {
        var eye = player.getEyePosition();
        var reach = eye.add(player.getViewVector(1.0F).scale(player.blockInteractionRange()));
        var hit = player.level().clip(new ClipContext(eye, reach, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));

        if (hit.getType() != HitResult.Type.BLOCK) {
            return InteractionResult.PASS;
        }

        return player.level().getBlockState(hit.getBlockPos()).useWithoutItem(player.level(), player, hit);
    }

    /** Puts it on the block the player looks at if there is room for it, otherwise a step in front of them. */
    public static void putDown(Player player, Ovomorph egg) {
        release(player, egg, placeTarget(player, egg));
    }

    /**
     * Puts the egg on the face of the block the carrier crouch-clicked. Clicking the egg itself can fail (the client
     * may not aim at its own passenger, and protection mods cancel entity clicks), but a block click always reaches the
     * server and is hooked ahead of protection events (MixinServerPlayerGameMode_EggCarryingPlace).
     */
    public static void putDownOn(Player player, Ovomorph egg, net.minecraft.world.phys.BlockHitResult hit) {
        var spot = hit.getBlockPos().relative(hit.getDirection()).getBottomCenter();
        var box = egg.getType().getDimensions().makeBoundingBox(spot);

        release(player, egg, player.level().noCollision(egg, box) ? spot : placeTarget(player, egg));
    }

    private static void release(Player player, Ovomorph egg, Vec3 at) {
        egg.stopRiding();
        egg.markCarryToggled();
        syncCarrier(player);
        egg.moveTo(at.x, at.y, at.z, player.getYRot() + 180.0F, 0.0F);
        egg.setDeltaMovement(Vec3.ZERO);
        egg.level().playSound(null, egg, SoundEvents.ARMOR_EQUIP_LEATHER.value(), SoundSource.PLAYERS, 0.8F, 1.1F);
    }

    private static Vec3 placeTarget(Player player, Ovomorph egg) {
        var eye = player.getEyePosition();
        var reach = eye.add(player.getViewVector(1.0F).scale(PLACE_REACH));
        var hit = player.level().clip(new ClipContext(eye, reach, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));

        if (hit.getType() == HitResult.Type.BLOCK) {
            BlockPos cell = hit.getBlockPos().relative(hit.getDirection());
            var spot = cell.getBottomCenter();
            var box = egg.getType().getDimensions().makeBoundingBox(spot);

            if (player.level().noCollision(egg, box)) {
                return spot;
            }
        }

        // Nothing in reach to set it on: a step in front of the carrier when that is free, not inside them.
        var yaw = Math.toRadians(player.getYRot());
        var ahead = new Vec3(player.getX() - Math.sin(yaw), player.getY(), player.getZ() + Math.cos(yaw));

        if (player.level().noCollision(egg, egg.getType().getDimensions().makeBoundingBox(ahead))) {
            return ahead;
        }

        return player.position();
    }

    /**
     * Tells the carrying player's own client who is riding them. Vanilla only sends passenger changes to other players
     * (nothing vanilla rides a player), so without this the carrier never sees the egg in their arms.
     */
    public static void syncCarrier(Player player) {
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
            serverPlayer.connection.send(new net.minecraft.network.protocol.game.ClientboundSetPassengersPacket(serverPlayer));
        }
    }

    public static void hold(Player player, Ovomorph egg) {
        var yaw = Math.toRadians(player.getYRot());
        var x = player.getX() - Math.sin(yaw) * HOLD_FORWARD;
        var z = player.getZ() + Math.cos(yaw) * HOLD_FORWARD;

        egg.setPos(x, player.getY() + HOLD_HEIGHT, z);
        egg.setYRot(player.getYRot() + 180.0F);
        egg.setYBodyRot(player.getYRot() + 180.0F);
        egg.setYHeadRot(player.getYRot() + 180.0F);
    }

    public static void applySlow(Player player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);

        if (speed != null && !speed.hasModifier(SLOW_ID)) {
            speed.addTransientModifier(SLOW);
        }
    }

    public static void removeSlow(Player player) {
        var speed = player.getAttribute(Attributes.MOVEMENT_SPEED);

        if (speed != null) {
            speed.removeModifier(SLOW_ID);
        }
    }

    /** Whether this carried egg may open on its carrier. */
    public static boolean canOpenOn(Player player, Ovomorph egg) {
        return !player.isCreative()
            && !player.isSpectator()
            && !egg.isHeldShut()
            && egg.getVariant() != AlienVariant.IRRADIATED
            && !AlienPredicates.hasEmbryo(player)
            && !AlienPredicates.hasFacehuggerResistantHelmet(player)
            && !HuggerImmunity.isImmune(player);
    }

    /** The roll for one block walked. Server side. */
    public static void step(ServerLevel level, Player player, Ovomorph egg) {
        if (!canOpenOn(player, egg) || level.random.nextFloat() >= OPEN_CHANCE) {
            return;
        }

        egg.stopRiding();
        syncCarrier(player);
        egg.moveTo(player.getX(), player.getY(), player.getZ(), egg.getYRot(), 0.0F);
        egg.setDeltaMovement(Vec3.ZERO);
        egg.getHatchManager().hatchOnto(player);
    }
}
