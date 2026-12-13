package com.alien.common.gameplay.hive.war;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * One build-free hive's invasion bookkeeping, saved with the hive ({@link InvasionDispatch} does the work):
 * <ul>
 * <li>the invasion it has on the way, if any;</li>
 * <li>when it last invaded, or was invaded by, each other hive (the 3-day cooldown is per pair, either way);</li>
 * <li>the beachhead chunks it holds and whose territory each was taken from;</li>
 * <li>the hives it may counter-invade, having won back a beachhead they took from it.</li>
 * </ul>
 */
public final class InvasionState {

    /** An invasion on its way: it lands on {@code chunk} of {@code targetId} at {@code arrivalTick}. */
    public record Pending(
        ResourceLocation targetId,
        long chunk,
        long arrivalTick,
        long expiresTick,
        Map<ResourceLocation, Integer> plan,
        boolean counter
    ) {}

    private @Nullable Pending pending;

    private final Map<ResourceLocation, Long> lastInvasionTick = new HashMap<>();

    private final Map<Long, ResourceLocation> beachheads = new HashMap<>();

    private final Set<ResourceLocation> counterRights = new HashSet<>();

    public @Nullable Pending pending() {
        return pending;
    }

    public void setPending(@Nullable Pending pending) {
        this.pending = pending;
    }

    /**
     * Game tick of the last invasion between this hive and {@code other}, either way, or {@link #NEVER}. Half of
     * {@code Long.MIN_VALUE}, so {@code now - lastInvasionWith(...)} can't overflow into a negative number (which read
     * as "still on cooldown" and stopped every first invasion).
     */
    public long lastInvasionWith(ResourceLocation other) {
        return lastInvasionTick.getOrDefault(other, NEVER);
    }

    public static final long NEVER = Long.MIN_VALUE / 2;

    public void recordInvasionWith(ResourceLocation other, long tick) {
        lastInvasionTick.put(other, tick);
    }

    /** Beachhead chunk (packed) to the hive whose territory it was taken from. */
    public Map<Long, ResourceLocation> beachheads() {
        return beachheads;
    }

    public int beachheadsIn(ResourceLocation target) {
        var count = 0;
        for (var owner : beachheads.values()) {
            if (owner.equals(target)) {
                count++;
            }
        }
        return count;
    }

    public Set<ResourceLocation> counterRights() {
        return counterRights;
    }

    public boolean isEmpty() {
        return pending == null && lastInvasionTick.isEmpty() && beachheads.isEmpty() && counterRights.isEmpty();
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        if (pending != null) {
            var p = new CompoundTag();
            p.putString("Target", pending.targetId().toString());
            p.putLong("Chunk", pending.chunk());
            p.putLong("Arrival", pending.arrivalTick());
            p.putLong("Expires", pending.expiresTick());
            p.putBoolean("Counter", pending.counter());
            var plan = new CompoundTag();
            pending.plan().forEach((type, count) -> plan.putInt(type.toString(), count));
            p.put("Plan", plan);
            tag.put("Pending", p);
        }
        var last = new ListTag();
        lastInvasionTick.forEach((other, tick) -> {
            var entry = new CompoundTag();
            entry.putString("Hive", other.toString());
            entry.putLong("Tick", tick);
            last.add(entry);
        });
        tag.put("Last", last);
        var heads = new ListTag();
        beachheads.forEach((chunk, owner) -> {
            var entry = new CompoundTag();
            entry.putLong("Chunk", chunk);
            entry.putString("From", owner.toString());
            heads.add(entry);
        });
        tag.put("Beachheads", heads);
        var rights = new ListTag();
        for (var right : counterRights) {
            var entry = new CompoundTag();
            entry.putString("Hive", right.toString());
            rights.add(entry);
        }
        tag.put("CounterRights", rights);
        return tag;
    }

    public void load(CompoundTag tag) {
        pending = null;
        lastInvasionTick.clear();
        beachheads.clear();
        counterRights.clear();
        if (tag.contains("Pending", Tag.TAG_COMPOUND)) {
            var p = tag.getCompound("Pending");
            var target = ResourceLocation.tryParse(p.getString("Target"));
            if (target != null) {
                var plan = new LinkedHashMap<ResourceLocation, Integer>();
                var planTag = p.getCompound("Plan");
                for (var key : planTag.getAllKeys()) {
                    var type = ResourceLocation.tryParse(key);
                    if (type != null) {
                        plan.put(type, planTag.getInt(key));
                    }
                }
                pending = new Pending(
                    target,
                    p.getLong("Chunk"),
                    p.getLong("Arrival"),
                    p.getLong("Expires"),
                    plan,
                    p.getBoolean("Counter")
                );
            }
        }
        for (var element : tag.getList("Last", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) element;
            var other = ResourceLocation.tryParse(entry.getString("Hive"));
            if (other != null) {
                lastInvasionTick.put(other, entry.getLong("Tick"));
            }
        }
        for (var element : tag.getList("Beachheads", Tag.TAG_COMPOUND)) {
            var entry = (CompoundTag) element;
            var owner = ResourceLocation.tryParse(entry.getString("From"));
            if (owner != null) {
                beachheads.put(entry.getLong("Chunk"), owner);
            }
        }
        for (var element : tag.getList("CounterRights", Tag.TAG_COMPOUND)) {
            var other = ResourceLocation.tryParse(((CompoundTag) element).getString("Hive"));
            if (other != null) {
                counterRights.add(other);
            }
        }
    }
}
