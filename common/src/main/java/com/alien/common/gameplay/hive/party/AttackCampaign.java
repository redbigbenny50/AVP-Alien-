package com.alien.common.gameplay.hive.party;

import com.alien.common.gameplay.hive.location.HiveLocation;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Per-player retribution campaign for {@link HiveParty.AttackParty}. A player who breaches a location's claim, fights
 * its members and lingers past a dwell threshold earns two waves: wave 1 one MC day after the intrusion, wave 2 one
 * cooldown after that. Created or reset by {@code HiveTerritoryAggroTask}; {@code wavesSent} counts 0, 1, 2 as
 * {@code AttackPartyDispatch} fires; {@code cleared} is set when a wave kills the player or they survive wave 2, after
 * which nothing more is sent until they intrude again. {@code dwellTicks} accrues only before the campaign starts.
 */
public final class AttackCampaign {

    private long dwellTicks;

    private long lastHostileTick;

    private long intrusionTick;

    private int wavesSent;

    private long lastWaveTick;

    private boolean cleared;

    public AttackCampaign() {
        this.dwellTicks = 0L;
        this.lastHostileTick = Long.MIN_VALUE;
        this.intrusionTick = -1L;
        this.wavesSent = 0;
        this.lastWaveTick = Long.MIN_VALUE;
        this.cleared = false;
    }

    private AttackCampaign(long dwellTicks, long lastHostileTick, long intrusionTick, int wavesSent, long lastWaveTick, boolean cleared) {
        this.dwellTicks = dwellTicks;
        this.lastHostileTick = lastHostileTick;
        this.intrusionTick = intrusionTick;
        this.wavesSent = wavesSent;
        this.lastWaveTick = lastWaveTick;
        this.cleared = cleared;
    }

    public boolean campaignActive() {
        return intrusionTick >= 0L && !cleared;
    }

    public long dwellTicks() {
        return dwellTicks;
    }

    public void addDwellTicks(long delta) {
        this.dwellTicks += delta;
    }

    public void resetDwell() {
        this.dwellTicks = 0L;
    }

    /**
     * Stamps a hostile act against a hive. Dwell only accrues for a player both inside the claim and recently hostile
     * ({@code HiveTerritoryAggroTask.HOSTILE_RECENCY_TICKS}). Freeing a captive counts as hostile, not just hitting a
     * member.
     */
    public static void recordHostileAct(ServerLevel level, HiveLocation location, ServerPlayer player) {
        // Creative and spectator players are never recorded as hostile (isIgnoredByHive).
        if (!location.isAlive() || com.alien.common.util.AlienPredicates.isIgnoredByHive(player)) {
            return;
        }
        location.attackCampaigns()
            .computeIfAbsent(player.getUUID(), ignored -> new AttackCampaign())
            .setLastHostileTick(level.getGameTime());
    }

    public long lastHostileTick() {
        return lastHostileTick;
    }

    public void setLastHostileTick(long tick) {
        this.lastHostileTick = tick;
    }

    public long intrusionTick() {
        return intrusionTick;
    }

    public void beginCampaign(long tick) {
        this.intrusionTick = tick;
        this.wavesSent = 0;
        this.lastWaveTick = Long.MIN_VALUE;
        this.cleared = false;
        this.dwellTicks = 0L;
    }

    public int wavesSent() {
        return wavesSent;
    }

    public long lastWaveTick() {
        return lastWaveTick;
    }

    public void recordWaveSent(long tick) {
        this.wavesSent++;
        this.lastWaveTick = tick;
    }

    public boolean cleared() {
        return cleared;
    }

    public void markCleared() {
        this.cleared = true;
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putLong("DwellTicks", dwellTicks);
        tag.putLong("LastHostileTick", lastHostileTick);
        tag.putLong("IntrusionTick", intrusionTick);
        tag.putInt("WavesSent", wavesSent);
        tag.putLong("LastWaveTick", lastWaveTick);
        tag.putBoolean("Cleared", cleared);
        return tag;
    }

    public static AttackCampaign load(CompoundTag tag) {
        return new AttackCampaign(
            tag.getLong("DwellTicks"),
            tag.contains("LastHostileTick") ? tag.getLong("LastHostileTick") : Long.MIN_VALUE,
            tag.contains("IntrusionTick") ? tag.getLong("IntrusionTick") : -1L,
            tag.getInt("WavesSent"),
            tag.contains("LastWaveTick") ? tag.getLong("LastWaveTick") : Long.MIN_VALUE,
            tag.getBoolean("Cleared")
        );
    }
}
