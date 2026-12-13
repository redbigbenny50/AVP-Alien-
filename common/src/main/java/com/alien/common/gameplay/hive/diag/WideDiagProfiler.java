package com.alien.common.gameplay.hive.diag;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.entity.BlockEntity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Times every entity and block-entity tick on the server, from every mod, grouped by namespace - unlike DiagProfiler,
 * which only times avp_alien's own sections. Costs two nanoTime calls per tick while capturing ({@link #isCapturing()}
 * is a single volatile read otherwise), so it finds big offenders, not fine detail. Work done outside tick calls
 * (scheduled tasks, network handlers, chunk loads) is under-reported.
 */
public final class WideDiagProfiler {

    /** Volatile: read from the server thread every tick, written by a command. */
    private static volatile boolean capturing;

    private static volatile long startedAtNanos;

    /**
     * A capture stops by itself after this long, so one left running (or a single-player world quit with it on) does
     * not keep costing every later tick. The start message asks for 30-60 seconds.
     */
    public static final int MAX_CAPTURE_SECONDS = 120;

    private static final long MAX_CAPTURE_NANOS = MAX_CAPTURE_SECONDS * 1_000_000_000L;

    /** The server the capture runs on, for the automatic stop; null while not capturing. */
    private static volatile MinecraftServer owner;

    /** Set once the automatic stop has been queued, so the many ticking threads queue it only once. */
    private static final java.util.concurrent.atomic.AtomicBoolean AUTO_STOP_QUEUED = new java.util.concurrent.atomic.AtomicBoolean();

    /** Counts captures, so a queued automatic stop never ends a newer capture started before it ran. */
    private static volatile int session;

    /** Concurrent - entity work can run off-thread under C2ME and similar mods. */
    private static final Map<String, Bucket> ENTITIES = new ConcurrentHashMap<>();

    private static final Map<String, Bucket> BLOCK_ENTITIES = new ConcurrentHashMap<>();

    /** One measured group - a namespace, or a single type within one. Atomics, to avoid contention on the hot path. */
    private static final class Bucket {

        private final AtomicLong totalNanos = new AtomicLong();

        private final AtomicLong calls = new AtomicLong();

        private final AtomicLong worstNanos = new AtomicLong();

        private void record(long nanos) {
            totalNanos.addAndGet(nanos);
            calls.incrementAndGet();
            worstNanos.accumulateAndGet(nanos, Math::max);
        }
    }

    private WideDiagProfiler() {}

    /**
     * Where a tick's start time is parked between the HEAD and TAIL handlers. Thread-local, since chunk-system mods
     * like C2ME can tick entities off the main thread; nesting just gives the outer tick a short reading.
     */
    private static final ThreadLocal<long[]> TICK_START = ThreadLocal.withInitial(() -> new long[1]);

    public static boolean isCapturing() {
        return capturing;
    }

    /** Marks the start of a measured tick on this thread. */
    public static void markStart() {
        if (!capturing) {
            return;
        }

        var now = System.nanoTime();

        if (now - startedAtNanos > MAX_CAPTURE_NANOS) {
            queueAutoStop();
        }

        TICK_START.get()[0] = now;
    }

    /**
     * Queues the stop as a server task rather than running it here: this runs inside an entity tick (perhaps off the
     * server thread), and the report walks every loaded entity.
     */
    private static void queueAutoStop() {
        var server = owner;
        var queuedFor = session;

        if (server != null && AUTO_STOP_QUEUED.compareAndSet(false, true)) {
            server.tell(
                new net.minecraft.server.TickTask(
                    server.getTickCount(),
                    () -> {
                        if (session != queuedFor) {
                            return;
                        }

                        var report = stop(server);

                        if (report != null) {
                            logReport(report);
                            com.alien.Alien.LOGGER.info(
                                "[widediag] The server-wide diagnostic stopped by itself after {} seconds.",
                                MAX_CAPTURE_SECONDS
                            );
                        }
                    }
                )
            );
        }
    }

    /** The server is stopping: a running capture ends now and its report goes to the log. */
    public static void onServerStopping(MinecraftServer server) {
        var report = stop(server);

        if (report != null) {
            logReport(report);
        }
    }

    /**
     * Writes a report to the log, the real output: chat truncates, and latest.log is what gets sent with lag reports.
     */
    public static void logReport(String report) {
        for (var line : report.split("\n")) {
            com.alien.Alien.LOGGER.info("[widediag] {}", line);
        }
    }

    private static long elapsedSinceStart() {
        var start = TICK_START.get()[0];

        return start == 0L ? 0L : System.nanoTime() - start;
    }

    public static void start(MinecraftServer server) {
        ENTITIES.clear();
        BLOCK_ENTITIES.clear();
        startedAtNanos = System.nanoTime();
        owner = server;
        session++;
        AUTO_STOP_QUEUED.set(false);
        capturing = true;
    }

    /** Records one entity tick. Called from the mixin on the vanilla guard; a no-op unless capturing. */
    public static void recordEntity(Entity entity) {
        if (!capturing) {
            return;
        }

        record(ENTITIES, BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()), elapsedSinceStart());
    }

    /** Records one block-entity tick. */
    public static void recordBlockEntity(BlockEntity blockEntity) {
        if (!capturing) {
            return;
        }

        record(BLOCK_ENTITIES, BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(blockEntity.getType()), elapsedSinceStart());
    }

    private static void record(Map<String, Bucket> into, ResourceLocation id, long nanos) {
        if (id == null) {
            return;
        }

        // Two keys per sample: the namespace (the headline) and the full id (the detail), so one capture answers both.
        into.computeIfAbsent(id.getNamespace(), key -> new Bucket()).record(nanos);
        into.computeIfAbsent(id.getNamespace() + ":" + id.getPath(), key -> new Bucket()).record(nanos);
    }

    /**
     * Stops the capture and renders the report.
     *
     * @return the report text, or null if no capture was running.
     */
    public static String stop(MinecraftServer server) {
        if (!capturing) {
            return null;
        }

        capturing = false;
        owner = null;

        var elapsedNanos = System.nanoTime() - startedAtNanos;
        var elapsedMs = elapsedNanos / 1_000_000.0D;

        var out = new StringBuilder();
        out.append("AVP: SERVER-WIDE DIAGNOSTIC\n");
        out.append("===========================\n");
        out.append(String.format("Recorded over %.1f seconds.%n", elapsedMs / 1000.0D));
        out.append("Every ticking entity and block entity on the server, grouped by the mod that owns it.\n");
        out.append("\n");

        appendSection(out, "ENTITY TICKS BY MOD", ENTITIES, elapsedMs, true);
        appendSection(out, "ENTITY TICKS - WORST INDIVIDUAL TYPES", ENTITIES, elapsedMs, false);
        appendSection(out, "BLOCK ENTITY TICKS BY MOD", BLOCK_ENTITIES, elapsedMs, true);
        appendSection(out, "BLOCK ENTITY TICKS - WORST INDIVIDUAL TYPES", BLOCK_ENTITIES, elapsedMs, false);

        appendCounts(out, server);

        out.append("\n");
        out.append("A mod high in these tables is where the tick is going. Note this measures TICK time only -\n");
        out.append("work done on scheduled tasks, packets or chunk loads will not appear here.\n");

        return out.toString();
    }

    /**
     * @param namespacesOnly true for the by-mod table (keys without a colon), false for the per-type table.
     */
    private static void appendSection(
        StringBuilder out,
        String title,
        Map<String, Bucket> source,
        double elapsedMs,
        boolean namespacesOnly
    ) {
        var rows = new ArrayList<Map.Entry<String, Bucket>>();
        for (var entry : source.entrySet()) {
            if (entry.getKey().contains(":") == namespacesOnly) {
                continue;
            }
            rows.add(entry);
        }

        if (rows.isEmpty()) {
            return;
        }

        rows.sort(
            Comparator.comparingLong((Map.Entry<String, Bucket> entry) -> entry.getValue().totalNanos.get())
                .reversed()
        );

        out.append(title).append('\n');
        out.append("-".repeat(title.length())).append('\n');
        out.append(String.format("%-44s %10s %10s %10s %8s%n", "NAME", "TOTAL ms", "CALLS", "AVG ms", "SHARE"));

        var limit = namespacesOnly ? rows.size() : Math.min(rows.size(), 15);
        for (var i = 0; i < limit; i++) {
            var row = rows.get(i);
            var totalMs = row.getValue().totalNanos.get() / 1_000_000.0D;
            var calls = row.getValue().calls.get();
            out.append(
                String.format(
                    "%-44s %10.2f %10d %10.3f %7.2f%%%n",
                    row.getKey(),
                    totalMs,
                    calls,
                    calls == 0 ? 0.0D : totalMs / calls,
                    elapsedMs == 0.0D ? 0.0D : (totalMs / elapsedMs) * 100.0D
                )
            );
        }

        out.append('\n');
    }

    /**
     * Raw counts, because sheer quantity is as common a cause as expensive logic (a thousand dropped items can outweigh
     * a handful of expensive mobs).
     */
    private static void appendCounts(StringBuilder out, MinecraftServer server) {
        var counts = new java.util.HashMap<String, Integer>();
        var loadedChunks = 0;
        var totalEntities = 0;

        for (var level : server.getAllLevels()) {
            loadedChunks += level.getChunkSource().getLoadedChunksCount();
            for (var entity : level.getAllEntities()) {
                totalEntities++;
                var id = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
                counts.merge(id == null ? "unknown" : id.toString(), 1, Integer::sum);
            }
        }

        out.append("ENTITY COUNTS\n");
        out.append("-------------\n");
        out.append(String.format("%d entities across %d loaded chunks.%n", totalEntities, loadedChunks));

        var rows = new ArrayList<>(counts.entrySet());
        rows.sort(Map.Entry.<String, Integer>comparingByValue().reversed());

        for (var i = 0; i < Math.min(rows.size(), 15); i++) {
            out.append(String.format("  %-44s %6d%n", rows.get(i).getKey(), rows.get(i).getValue()));
        }
    }

    /** The report split into chat-sized chunks, so it can be shown in game as well as written to the log. */
    public static List<String> chatLines(String report) {
        return List.of(report.split("\n"));
    }
}
