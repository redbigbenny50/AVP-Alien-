package com.alien.common.gameplay.entity.living.alien.xenomorph.queen;

import com.alien.common.data.AlienVariantTypes;
import com.alien.common.registry.tag.AlienEntityTypeTags;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.BossEvent;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;

/**
 * A royal's downed state: at 0 HP she falls instead of dying. A second pool, the incapacitation bar, starts at
 * {@link #BAR_START} and fills to {@link #BAR_MAX} at her own regen rate, with her health riding it. Exits: damage
 * drains the bar to 0 (death), a same-strain xeno channels a rescue (wakes at half health), or the bar fills (wakes at
 * full health); capture only changes who she is when she wakes. After {@link #MAX_DOWNS} downs without
 * {@link #DOWN_WINDOW_TICKS} awake in between, the next defeat is a real death, whatever the other exits.
 */
public final class QueenIncapacitationManager<T extends com.alien.common.gameplay.entity.living.alien.Alien & com.alien.common.gameplay.entity.living.alien.xenomorph.IncapacitatableRoyal> {

    /** Full incapacitation bar. Abstract points, not hearts. */
    public static final int BAR_MAX = 100;

    /** Where the bar starts the moment she drops - she is one point from death. */
    public static final int BAR_START = 1;

    /**
     * Fallback self-recovery time when her regen is zero or negative. Normally recovery takes max health / regen. Long
     * enough to chain and haul her while she is down.
     */
    public static final int SELF_RECOVERY_TICKS = 10 * 60 * 20;

    /** How long one rescuer must stand over her, unbroken, to wake her: 10 seconds. Hitting her breaks it. */
    public static final int RESCUE_CHANNEL_TICKS = 200;

    /** A rescue restores this fraction of her max health, and she wakes immediately. */
    public static final float XENO_HEAL_FRACTION = 0.5F;

    /** How close a rescuer must be, in blocks. */
    public static final double HEAL_RADIUS = 4.0;

    /** How often to look for a rescuer, in ticks. */
    private static final int HEAL_SCAN_INTERVAL_TICKS = 20;

    /** Downs allowed inside the window; the next one kills her outright. */
    public static final int MAX_DOWNS = 3;

    /** How long she must stay awake for the down count to reset. */
    public static final int DOWN_WINDOW_TICKS = 10 * 60 * 20;

    private static final String NBT_BAR = "QueenIncapBar";

    private static final String NBT_DOWN_COUNT = "QueenIncapDownCount";

    /** Key keeps its original spelling so old saves load; it stores the last down. */
    private static final String NBT_FIRST_DOWN_TICK = "QueenIncapFirstDownTick";

    private static final String NBT_LAST_BAR_TICK = "QueenIncapLastBarTick";

    private final T queen;

    private float bar;

    private int downCount;

    private long lastDownGameTime = Long.MIN_VALUE;

    /**
     * Game time she last woke; the down window is measured from here. Not saved: after a reload the window falls back
     * to the last down.
     */
    private long lastWakeGameTime = Long.MIN_VALUE;

    /** The rescuer standing over her and how long it has held. Not saved: a reload restarts the channel. */
    private java.util.UUID rescuerId = null;

    private int rescueChannelTicks = 0;

    /** Game time the bar was last advanced, so it catches up in one step after an unload. */
    private long lastBarGameTime = Long.MIN_VALUE;

    /** How near a player must be to see the bar, in blocks. */
    private static final double BAR_VISIBLE_RADIUS = 48.0;

    /** Shown only while she is down. A server boss bar syncs itself. */
    private @org.jetbrains.annotations.Nullable ServerBossEvent bossEvent;

    /**
     * Every manager currently showing a bar. Her own tick only runs while her chunk ticks, and an unload removes her
     * without die() or remove(), so a server-tick sweep ({@link #sweepStaleBars}) clears bars she can no longer update.
     * Server thread only.
     */
    private static final java.util.Set<QueenIncapacitationManager<?>> SHOWN_BARS = new java.util.HashSet<>();

    /** Ticks without a bar update before the sweep takes it off players' screens (she comes back when she ticks). */
    private static final long STALE_BAR_TICKS = 20L;

    /**
     * Forgets every shown bar when the server stops. Royals in loaded chunks are saved without being removed, so
     * nothing else empties the set, and each manager holds its royal and through her the whole stopped world. The
     * players are gone already, so there is no bar to take off anyone's screen.
     */
    public static void clearForServerStop() {
        SHOWN_BARS.clear();
    }

    public QueenIncapacitationManager(T queen) {
        this.queen = queen;
    }

    /** Whether this strain can be put down at all. Every strain can, for now. */
    public boolean canBeIncapacitated() {
        return true;
    }

    /**
     * Lethal damage arrived. Returns true if she went down instead of dying (the caller cancels the death), false for a
     * real death: can't be incapacitated, no head, or out of downs.
     */
    public boolean onLethalDamage() {
        if (!canBeIncapacitated() || queen.isIncapacitated()) {
            return false;
        }

        // No head means instant death, never downed: a royal with no head is dead, so there is nothing to finish or
        // rescue.
        if (queen.isHeadDetached()) {
            return false;
        }
        if (!(queen.level() instanceof ServerLevel serverLevel)) {
            return false;
        }

        var now = serverLevel.getGameTime();

        // Measure the window from when she last woke, not when she fell: an empress's recovery outlasts the window,
        // so measuring from the fall reset her count every time and she could never be worn down.
        var sinceClearSlate = lastWakeGameTime == Long.MIN_VALUE ? lastDownGameTime : lastWakeGameTime;

        if (sinceClearSlate == Long.MIN_VALUE || now - sinceClearSlate > DOWN_WINDOW_TICKS) {
            downCount = 0;
        }

        // Tuning note: her recovery outlasts the window, so the window is only met by staying awake. Debug only.
        if (downCount == 0 && selfRecoveryTicks() > DOWN_WINDOW_TICKS) {
            com.alien.Alien.LOGGER.debug(
                "Royal {} recovers in {}t but the down window is {}t - she can only ever be finished outright, never"
                    + " worn down. Check her maxHealth/healthRegenPerSecond against DOWN_WINDOW_TICKS.",
                queen.getUUID(),
                (long) selfRecoveryTicks(),
                DOWN_WINDOW_TICKS
            );
        }

        // The down cap overrides every other exit.
        if (downCount >= MAX_DOWNS) {
            return false;
        }

        downCount++;
        lastDownGameTime = now;
        goDown();
        return true;
    }

    private void goDown() {
        // Drop the ovipositor while down. Nothing remounts an abandoned sack: a queen's lingers until its timer runs
        // out, an empress's is removed at once, and a rescued royal grows (and pays for) a new one.
        queen.abandonOvipositorForIncapacitation();

        bar = BAR_START;
        clearRescueChannel();
        lastBarGameTime = queen.level().getGameTime();
        showBar();
        queen.setIncapacitated(true);
        // Her health is left alone here and drops to the bar on her next tick (applyBarHealth). This runs inside the
        // downing blow's hurt(), and everything that measures a hit as health lost (limb damage pools, blast and fall
        // limb rolls, gun hit results, blood) would otherwise count her whole remaining health as that blow's damage.
        // Put out any fire: sourceless damage is ignored while down, but a burning royal would wake still alight.
        queen.clearFire();
        queen.setNoAi(true);
        queen.getNavigation().stop();
        queen.setTarget(null);

        // Stop an empress's dig too: noAi doesn't clear the dig state, which owns noPhysics, no-gravity and the
        // animation, so a royal downed mid-tunnel would keep digging at 0 HP.
        if (queen instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress) {
            empress.clearDescent();
            empress.setDigging(false);
        }
    }

    /** Damage while down drains the bar, not her health. Returns true if that killed her. */
    public boolean onDamageWhileDown(float amount) {
        if (!queen.isIncapacitated()) {
            return false;
        }
        bar -= Math.max(1.0F, amount);
        if (bar <= 0.0F) {
            bar = 0.0F;
            return true; // finished off
        }
        // Hitting her breaks any rescue in progress.
        clearRescueChannel();

        // Health follows the bar, so both bars show the same fight.
        applyBarHealth();
        return false;
    }

    /** A rescuer got to her: she wakes at half health. */
    public void healRescue() {
        if (!queen.isIncapacitated()) {
            return;
        }
        wake(queen.getMaxHealth() * XENO_HEAL_FRACTION);
    }

    /**
     * Wakes her at {@code health}. After self-recovery her health has already climbed with the bar; a rescue snaps to
     * half health.
     */
    private void wake(float health) {
        // The down window is measured from here; see onLethalDamage.
        if (queen.level() instanceof ServerLevel wakeLevel) {
            lastWakeGameTime = wakeLevel.getGameTime();
        }

        bar = 0.0F;
        clearRescueChannel();
        lastBarGameTime = Long.MIN_VALUE;
        hideBar();
        queen.setIncapacitated(false);
        queen.setHealth(Math.max(1.0F, health));
        queen.setNoAi(false);
    }

    /**
     * Ticks for a full self-recovery, from her own max health and regen, so buffs change it naturally. Falls back to
     * {@link #SELF_RECOVERY_TICKS} when regen is zero or negative.
     */
    private float selfRecoveryTicks() {
        var regenPerSecond = queen.healthRegenPerSecondForRecovery();
        if (regenPerSecond <= 0.0F) {
            return SELF_RECOVERY_TICKS;
        }
        return Math.max(20.0F, queen.getMaxHealth() / regenPerSecond * 20.0F);
    }

    /**
     * Sets her health to match the bar, never below 1: only {@link #onDamageWhileDown(float)} decides she dies.
     */
    private void applyBarHealth() {
        var target = Math.max(1.0F, queen.getMaxHealth() * (bar / BAR_MAX));
        if (Math.abs(queen.getHealth() - target) > 0.01F) {
            queen.setHealth(Math.min(target, queen.getMaxHealth()));
        }
    }

    public void tick() {
        if (!queen.isIncapacitated() || !(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }

        // The bar fills by elapsed game time, so a queen downed in an unloaded chunk catches up in one step on reload.
        var now = serverLevel.getGameTime();
        var elapsed = lastBarGameTime == Long.MIN_VALUE ? 1L : Math.max(0L, now - lastBarGameTime);
        lastBarGameTime = now;
        // The fill rate comes from her max health and regen, not a fixed clock, so more health means a longer climb.
        bar += (float) BAR_MAX / selfRecoveryTicks() * elapsed;

        // Health rides the bar: gains heal her, blows take it back. At full bar she is at full health.
        applyBarHealth();

        if (bar >= BAR_MAX) {
            wake(queen.getMaxHealth());
            return;
        }

        updateBar(serverLevel);

        if (queen.tickCount % HEAL_SCAN_INTERVAL_TICKS != 0) {
            return;
        }

        // Rescue: an adult xeno of her own strain. Facehuggers can't help (so a lone breeder can't free herself), and
        // other strains are hostile.
        var box = queen.getBoundingBox().inflate(HEAL_RADIUS);
        for (var candidate : serverLevel.getEntitiesOfClass(LivingEntity.class, box)) {
            if (candidate == queen || !candidate.isAlive()) {
                continue;
            }
            if (!candidate.getType().is(AlienEntityTypeTags.XENOMORPHS)) {
                continue;
            }
            if (candidate.getType().is(AlienEntityTypeTags.PARASITES)) {
                continue;
            }
            if (
                !(candidate instanceof com.alien.common.gameplay.entity.living.alien.Alien rescuer)
                    || !java.util.Objects.equals(rescuer.getVariant(), queen.getVariant())
            ) {
                continue;
            }
            tickRescueChannel(candidate);
            return;
        }

        // Nobody over her: any rescue progress is lost.
        clearRescueChannel();
    }

    /**
     * Advances the rescue channel and wakes her when it completes. The channel belongs to one rescuer; if it dies,
     * leaves {@link #HEAL_RADIUS} or another takes over, it restarts.
     */
    private void tickRescueChannel(LivingEntity rescuer) {
        if (!java.util.Objects.equals(rescuerId, rescuer.getUUID())) {
            rescuerId = rescuer.getUUID();
            rescueChannelTicks = 0;
        }

        rescueChannelTicks += HEAL_SCAN_INTERVAL_TICKS;
        publishRescueProgress(Math.min(1.0F, (float) rescueChannelTicks / RESCUE_CHANNEL_TICKS));

        if (rescueChannelTicks >= RESCUE_CHANNEL_TICKS) {
            clearRescueChannel();
            healRescue();
        }
    }

    private void clearRescueChannel() {
        // Clear the rescuer's visible progress too, or an interrupted attempt leaves a frozen bar.
        publishRescueProgress(0.0F);
        rescuerId = null;
        rescueChannelTicks = 0;
    }

    /** Shows the attempt over the rescuer's head, so players can see it and stop it. */
    private void publishRescueProgress(float progress) {
        if (rescuerId == null || !(queen.level() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (serverLevel.getEntity(rescuerId) instanceof com.alien.common.gameplay.entity.living.alien.Alien rescuer) {
            rescuer.setRescueChannelProgress(progress);
        }
    }

    /**
     * The incapacitation bar: a resistance meter that starts nearly empty and fills as she recovers, showing how long
     * players have to finish her, chain her or run.
     */
    private void showBar() {
        if (bossEvent != null) {
            return;
        }
        bossEvent = new ServerBossEvent(
            title(),
            AlienVariantTypes.getFor(queen.getVariant()).bossBarColor(),
            BossEvent.BossBarOverlay.PROGRESS
        );
        bossEvent.setProgress(barFraction());
        SHOWN_BARS.add(this);
    }

    private void hideBar() {
        SHOWN_BARS.remove(this);
        if (bossEvent == null) {
            return;
        }
        bossEvent.removeAllPlayers();
        bossEvent.setVisible(false);
        bossEvent = null;
    }

    /**
     * Run every server tick. A royal that unloaded, or one in a loaded chunk that stopped ticking (every player went
     * far away, through a portal or respawned elsewhere), can't update her bar, so it would stay on those players'
     * screens. Unloaded or removed: the bar goes. Not ticking: its players are dropped, and her next tick adds back
     * whoever is near. Usually an empty set, so this costs nothing.
     */
    public static void sweepStaleBars(net.minecraft.server.MinecraftServer server) {
        if (SHOWN_BARS.isEmpty()) {
            return;
        }
        for (var manager : java.util.List.copyOf(SHOWN_BARS)) {
            var royal = manager.queen;
            if (royal.isRemoved() || royal.level().getServer() != server || manager.bossEvent == null) {
                manager.hideBar();
                continue;
            }
            var stale = royal.level().getGameTime() - manager.lastBarGameTime > STALE_BAR_TICKS;
            if (stale && !manager.bossEvent.getPlayers().isEmpty()) {
                manager.bossEvent.removeAllPlayers();
            }
        }
    }

    private void updateBar(ServerLevel level) {
        if (bossEvent == null) {
            showBar();
        }
        if (bossEvent == null) {
            return;
        }
        bossEvent.setProgress(barFraction());
        bossEvent.setName(title());

        // Shown to players within range; removed when they leave. A player who left the dimension (a portal, a
        // respawn elsewhere) or the server isn't in level.players() below, so they are dropped here first.
        for (var shown : java.util.List.copyOf(bossEvent.getPlayers())) {
            if (shown.isRemoved() || shown.level() != level) {
                bossEvent.removePlayer(shown);
            }
        }

        var radiusSqr = BAR_VISIBLE_RADIUS * BAR_VISIBLE_RADIUS;
        for (var player : level.players()) {
            boolean near = player.distanceToSqr(queen) <= radiusSqr;
            if (near && !bossEvent.getPlayers().contains(player)) {
                bossEvent.addPlayer(player);
            } else if (!near && bossEvent.getPlayers().contains(player)) {
                bossEvent.removePlayer(player);
            }
        }
    }

    private Component title() {
        var downsLeft = Math.max(0, MAX_DOWNS - downCount);
        // Named from the entity's own type, since empresses use this manager too.
        return Component.translatable("boss.avp_alien.royal_incapacitated", queen.getType().getDescription())
            .append(Component.literal(" (" + downsLeft + ")").withStyle(ChatFormatting.DARK_RED));
    }

    /** She left the world while down (killed or removed; an unload is caught by {@link #sweepStaleBars}). */
    public void onRemoved() {
        clearRescueChannel();
        hideBar();
    }

    /** Current bar value, for the UI and for debug. */
    public float bar() {
        return bar;
    }

    /** Bar as a 0..1 fraction. */
    public float barFraction() {
        return Math.clamp(bar / BAR_MAX, 0.0F, 1.0F);
    }

    public int downCount() {
        return downCount;
    }

    public void save(CompoundTag tag) {
        tag.putFloat(NBT_BAR, bar);
        tag.putInt(NBT_DOWN_COUNT, downCount);
        tag.putLong(NBT_FIRST_DOWN_TICK, lastDownGameTime);
        tag.putLong(NBT_LAST_BAR_TICK, lastBarGameTime);
    }

    public void load(CompoundTag tag) {
        bar = tag.getFloat(NBT_BAR);
        downCount = tag.getInt(NBT_DOWN_COUNT);
        if (tag.contains(NBT_FIRST_DOWN_TICK)) {
            lastDownGameTime = tag.getLong(NBT_FIRST_DOWN_TICK);
        }
        if (tag.contains(NBT_LAST_BAR_TICK)) {
            lastBarGameTime = tag.getLong(NBT_LAST_BAR_TICK);
        }
    }

    /** A downed royal must never have AI enabled after a reload. */
    public void onLoaded() {
        if (queen.isIncapacitated()) {
            queen.setNoAi(true);
        }
    }

    /** The damage source doesn't affect the down/kill decision; kept for future per-source rules. */
    @SuppressWarnings("unused")
    public static boolean isFinisher(DamageSource source) {
        return true;
    }
}
