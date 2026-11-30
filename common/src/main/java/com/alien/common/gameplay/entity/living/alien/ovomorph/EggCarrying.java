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
 * [stated] Oct 19 - carrying eggs by hand, "a carryon like ability to pick up ovomorphs ... the method the player can
 * move eggs outside of boats and minecarts".
 * <ul>
 * <li><b>Pick up</b>: crouch and right-click an egg with an empty hand. Only a loose, closed egg (not rooted, not
 * opening) - the same eggs a hauler xenomorph may pick up.</li>
 * <li><b>Carried</b>: the egg rides you, held in front of you at chest height, facing the way you face. You move a
 * little slower and cannot use items or attack (the two {@code MixinItemStack/Player_EggCarrying} mixins).</li>
 * <li><b>Put down</b> (Nov 22 - three ways, because the first proved unreliable on a live server): press your DROP key
 * (it lets go of the egg instead of the item in your hand); or crouch and right-click any block, and it goes on that
 * block; or crouch and right-click the egg itself. It is left behind if you die or log out (a passenger is let
 * go).</li>
 * <li><b>The risk</b>: every block you walk, an egg that is not tied shut or frozen has a {@value #OPEN_CHANCE} chance
 * to open in your arms - the egg drops at your feet and its hugger goes straight onto you. Not if you already carry an
 * embryo, wear a helmet in {@code avp_alien:facehugger_resistant_helmets}, are in your post-escape grace, or are in
 * creative or spectator. Irradiated eggs never open (they are ordnance; damage sets them off instead).</li>
 * <li><b>Carry On</b>: [stated] "have ours take over for the eggs" - every egg is in Carry On's own blacklist
 * ({@code carryon:entity_blacklist}), so with Carry On installed it is always this that carries eggs.</li>
 * </ul>
 * ⚡ Server cost: one distance check a tick per carried egg; the roll only on a whole block walked.
 */
public final class EggCarrying {

    /** [stated] "the egg has a 10% chance of opening each step". */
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
     * The commonest case by far: the egg is ROOTED (every egg spawned, laid on resin or placed by a hive starts
     * rooted), and shears cut it loose.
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
        // See Ovomorph.clearBoardingCooldown - without this an egg lifted within 3 s of being set down drops again.
        egg.clearBoardingCooldown();
        var mounted = egg.startRiding(player, true);
        EggCarryDiag.log("SERVER PICKED UP={} player={} egg={}", mounted, EggCarryDiag.name(player), EggCarryDiag.name(egg));

        if (mounted) {
            egg.markCarryToggled();
            syncCarrier(player);
            applySlow(player);
            // Nov 22 - nothing told a carrier how to let go, and it is not Carry On's gesture. The keybind component
            // shows whatever key the player has bound to Drop.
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
     * Nov 10 - uses the block the carrier is looking at, past the egg in their arms. A carried egg can be aimed at
     * (MixinProjectileUtil_AllowHittingVehicle - that is how a crouch-click puts it down), and it sits in front of the
     * carrier's eyes, so a plain right-click aimed at a door, a button or the ovomorph pedestal behind it lands on the
     * egg instead. This passes it on to the block, within the player's normal reach, exactly as an empty-handed click.
     * [stated] "you carry a egg bound with a lead or capture cord and right click on an empty pedestal".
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
     * 🚨 Nov 22 BUG FIX - a field report from the live server: a carrier "couldn't place it down, they have to relog to
     * drop it", with or without an item in hand. The only way to put an egg down was to crouch and right-click THE EGG
     * ITSELF, which needs two things outside this mod's control: the carrier's own client has to be able to aim at an
     * entity riding them, and no other mod may cancel the entity right-click first (claim protection does exactly that,
     * and an admin tool on the same gesture was found doing it too). When either fails the server never hears about it
     * and the egg is stuck in their arms.
     * <p>
     * This puts the egg on the face of the block the carrier crouch-clicked - a block click always reaches the server,
     * empty hand or not, and is hooked ahead of every protection event (MixinServerPlayerGameMode_EggCarryingPlace).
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
        EggCarryDiag.log(
            "SERVER PUT DOWN player={} egg={} at {} stillRiding={}",
            EggCarryDiag.name(player),
            EggCarryDiag.name(egg),
            egg.blockPosition().toShortString(),
            egg.isPassenger()
        );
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

        // Nov 22 - nothing in reach to set it on. It used to land on the carrier's own position, inside them, where
        // it looked as if nothing had happened. A step in front of them instead, when that is free.
        var yaw = Math.toRadians(player.getYRot());
        var ahead = new Vec3(player.getX() - Math.sin(yaw), player.getY(), player.getZ() + Math.cos(yaw));

        if (player.level().noCollision(egg, egg.getType().getDimensions().makeBoundingBox(ahead))) {
            return ahead;
        }

        return player.position();
    }

    /** Called every tick the egg rides a player, on both sides: holds it in front of them. */
    /**
     * Nov 2 - tells the CARRYING player's own client who is riding them. Field report: on a server the egg "picks up
     * ... but doesnt show them holding it and it places back down so it looks like it hops". Vanilla only ever sends
     * passenger changes to OTHER players (ServerEntity.sendChanges hands ClientboundSetPassengersPacket to
     * ChunkMap.TrackedEntity::broadcast, which skips the entity itself - checked in the 1.21.1 bytecode), because
     * nothing in vanilla rides a player. So everyone else saw the egg carried while the carrier's own client never
     * knew: no egg in their arms, and on put-down it jumped to where the server had it.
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

        EggCarryDiag.log("SERVER egg OPENED in the arms of {}: egg={}", EggCarryDiag.name(player), EggCarryDiag.name(egg));
        egg.stopRiding();
        syncCarrier(player);
        egg.moveTo(player.getX(), player.getY(), player.getZ(), egg.getYRot(), 0.0F);
        egg.setDeltaMovement(Vec3.ZERO);
        egg.getHatchManager().hatchOnto(player);
    }
}
