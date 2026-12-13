package com.alien.common.gameplay.hive.diag;

import com.alien.Alien;
import net.minecraft.server.MinecraftServer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A profiler for avp_alien's own tasks that a player can run without knowing Spark: it writes one plain-text report to
 * attach. Off by default and free when off ({@code isRunning()} is a static read). Leads with the worst single call,
 * since a rare spike is what lags a server. Times wall time on the server thread, including BLib time our tasks call
 * into.
 */
public final class DiagProfiler {

    /** Volatile: read on every measured call and written by a command, so a stale cached value must not happen. */
    private static volatile boolean running;

    private static volatile long startedAtNanos;

    private static volatile long startedAtTick;

    /**
     * A run stops by itself after this long, so one left running (or a single-player world quit with it on) does not
     * keep costing every later tick.
     */
    public static final int MAX_RUN_MINUTES = 10;

    private static final long MAX_RUN_NANOS = MAX_RUN_MINUTES * 60L * 1_000_000_000L;

    /** The server the run is on, for the automatic stop; null while not running. */
    private static volatile MinecraftServer owner;

    /** Set once the automatic stop has been queued, so it is queued only once. */
    private static final java.util.concurrent.atomic.AtomicBoolean AUTO_STOP_QUEUED = new java.util.concurrent.atomic.AtomicBoolean();

    /** Counts runs, so a queued automatic stop never ends a newer run started before it ran. */
    private static volatile int session;

    /** Concurrent because chunk and entity work can run off-thread under C2ME. */
    private static final Map<String, Sample> SAMPLES = new ConcurrentHashMap<>();

    private static final class Sample {

        private long totalNanos;

        private long calls;

        private long worstNanos;

        private synchronized void record(long nanos) {
            totalNanos += nanos;
            calls++;
            if (nanos > worstNanos) {
                worstNanos = nanos;
            }
        }
    }

    private DiagProfiler() {}

    public static boolean isRunning() {
        return running;
    }

    public static void start(MinecraftServer server) {
        SAMPLES.clear();
        SHOUTED.clear();
        OUTCOMES.clear();
        startedAtNanos = System.nanoTime();
        startedAtTick = server.overworld().getGameTime();
        owner = server;
        session++;
        AUTO_STOP_QUEUED.set(false);
        running = true;
    }

    /** Queued as a server task, never run inside the measured call: the report reads the hive registry. */
    private static void queueAutoStop() {
        var server = owner;
        var queuedFor = session;

        if (server != null && AUTO_STOP_QUEUED.compareAndSet(false, true)) {
            server.tell(
                new net.minecraft.server.TickTask(
                    server.getTickCount(),
                    () -> {
                        if (session == queuedFor) {
                            logStopped(stop(server), "stopped by itself after " + MAX_RUN_MINUTES + " minutes");
                        }
                    }
                )
            );
        }
    }

    /** The server is stopping: a running diagnostic ends now and writes its report file. */
    public static void onServerStopping(MinecraftServer server) {
        logStopped(stop(server), "stopped with the server");
    }

    private static void logStopped(@org.jetbrains.annotations.Nullable Report report, String why) {
        if (report != null) {
            Alien.LOGGER.info(
                "Hive diagnostic {}; report: {}",
                why,
                report.file() == null ? "(the file could not be written)" : report.file()
            );
        }
    }

    /**
     * Records one call of a named section. Call from a finally block so a throwing task still reports.
     */
    public static void record(String section, long startNanos) {
        if (!running) {
            return;
        }
        var now = System.nanoTime();
        var elapsed = now - startNanos;
        SAMPLES.computeIfAbsent(section, $ -> new Sample()).record(elapsed);

        if (now - startedAtNanos > MAX_RUN_NANOS) {
            queueAutoStop();
        }

        // Log a call this slow at once: a freeze may end in a force-close, and then stop never writes the report. Once
        // per section per session, so it can't flood the log.
        if (elapsed > STALL_LOG_THRESHOLD_NANOS && SHOUTED.add(section)) {
            Alien.LOGGER.warn(
                "Hive diagnostic: {} took {} ms in a single call - this is the kind of stall we are looking for",
                section,
                elapsed / 1_000_000L
            );
        }
    }

    /** One second in a single call. Far past anything healthy, so it cannot fire on ordinary work. */
    private static final long STALL_LOG_THRESHOLD_NANOS = 1_000_000_000L;

    private static final java.util.Set<String> SHOUTED = ConcurrentHashMap.newKeySet();

    /**
     * Times a call that returns something, for wrapping BLib entry points we can't instrument from inside, such as the
     * pathfinder.
     */
    public static <T> T timed(String section, java.util.function.Supplier<T> call) {
        if (!running) {
            return call.get();
        }
        var start = System.nanoTime();
        T result = null;
        try {
            result = call.get();
            return result;
        } finally {
            record(section, start);
            // Count the outcome as well as the time: constant NO_PATH is a different problem from constant slowness.
            if (result != null) {
                OUTCOMES
                    .computeIfAbsent(section, $ -> new ConcurrentHashMap<>())
                    .computeIfAbsent(String.valueOf(result), $ -> new java.util.concurrent.atomic.AtomicLong())
                    .incrementAndGet();
            }
        }
    }

    /** Per call site, how many times each result was returned. */
    private static final Map<String, Map<String, java.util.concurrent.atomic.AtomicLong>> OUTCOMES =
        new ConcurrentHashMap<>();

    /**
     * The finished report: where it was written, and the text itself, so the command can offer click-to-copy. If the
     * write fails, {@code file} is null and copying still works.
     */
    public record Report(
        @org.jetbrains.annotations.Nullable Path file,
        String text
    ) {}

    /**
     * Stops profiling and builds the report.
     *
     * @return the report, or null if none was running
     */
    public static @org.jetbrains.annotations.Nullable Report stop(MinecraftServer server) {
        if (!running) {
            return null;
        }
        running = false;
        owner = null;

        var elapsedNanos = Math.max(1L, System.nanoTime() - startedAtNanos);
        var elapsedTicks = Math.max(1L, server.overworld().getGameTime() - startedAtTick);

        var text = new StringBuilder();
        text.append("AVP: ALIEN - HIVE DIAGNOSTIC\n");
        text.append("============================\n\n");
        text.append("Recorded over ")
            .append(elapsedTicks)
            .append(" ticks (")
            .append(String.format("%.1f", elapsedNanos / 1_000_000_000.0))
            .append(" seconds).\n");
        text.append("A healthy server runs 20 ticks per second. This session averaged ")
            .append(String.format("%.1f", elapsedTicks / (elapsedNanos / 1_000_000_000.0)))
            .append(".\n\n");

        // Sorted by worst single call, not total: the report exists to find spikes.
        var rows = new java.util.ArrayList<>(SAMPLES.entrySet());
        rows.sort((a, b) -> Long.compare(b.getValue().worstNanos, a.getValue().worstNanos));

        text.append(String.format("%-46s %10s %8s %10s %10s%n", "SECTION", "WORST ms", "CALLS", "TOTAL ms", "AVG ms"));
        text.append("-".repeat(88)).append('\n');

        var measuredNanos = 0L;
        for (var row : rows) {
            var s = row.getValue();
            measuredNanos += s.totalNanos;
            text.append(
                String.format(
                    "%-46s %10.2f %8d %10.2f %10.3f%n",
                    row.getKey(),
                    s.worstNanos / 1_000_000.0,
                    s.calls,
                    s.totalNanos / 1_000_000.0,
                    s.calls == 0 ? 0.0 : (s.totalNanos / (double) s.calls) / 1_000_000.0
                )
            );
        }

        text.append('\n');
        text.append("avp_alien accounted for ")
            .append(String.format("%.2f", measuredNanos / 1_000_000.0))
            .append(" ms of ")
            .append(String.format("%.2f", elapsedNanos / 1_000_000.0))
            .append(" ms elapsed (")
            .append(String.format("%.2f", 100.0 * measuredNanos / elapsedNanos))
            .append("%).\n");
        // Say what a low number means, so a low percentage isn't mistaken for the tool failing.
        text.append("If that percentage is low and the server is still lagging, the cause is outside avp_alien.\n");

        // The pathing section: which behaviour is failing to find paths.
        if (!OUTCOMES.isEmpty()) {
            text.append('\n');
            text.append("PATHING OUTCOMES\n");
            text.append("----------------\n");
            text.append("A high NO_PATH share means that behaviour is asking for journeys it cannot make.\n");
            text.append("MOVING is normal - it means the actor is still on its way.\n\n");

            var pathRows = new java.util.ArrayList<>(OUTCOMES.entrySet());
            pathRows.sort((a, b) -> Double.compare(failureRate(b.getValue()), failureRate(a.getValue())));

            for (var row : pathRows) {
                var counts = row.getValue();
                var total = counts.values().stream().mapToLong(java.util.concurrent.atomic.AtomicLong::get).sum();
                text.append(String.format("%-46s %8d calls%n", row.getKey(), total));
                var kinds = new java.util.ArrayList<>(counts.entrySet());
                kinds.sort((a, b) -> Long.compare(b.getValue().get(), a.getValue().get()));
                for (var kind : kinds) {
                    var n = kind.getValue().get();
                    text.append(
                        String.format(
                            "    %-20s %8d  (%.1f%%)%n",
                            kind.getKey(),
                            n,
                            total == 0 ? 0.0 : 100.0 * n / total
                        )
                    );
                }
                var failed = failureRate(counts);
                if (failed >= FAILURE_CONCERN_RATE) {
                    // Say it outright rather than leaving it in the table.
                    text.append(
                        String.format(
                            "    >> %.0f%% of these journeys FAILED. This behaviour is losing its xenomorphs.%n",
                            failed * 100.0
                        )
                    );
                }
                text.append('\n');
            }
        }

        text.append("\nBLib: ").append(blibVersion()).append('\n');
        text.append("Hives loaded: ")
            .append(com.alien.common.gameplay.hive.location.HiveLocationRegistry.INSTANCE.all().size())
            .append('\n');

        try {
            var directory = server.getServerDirectory().resolve("config");
            Files.createDirectories(directory);
            var file = directory.resolve(
                "avp_alien-diag-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".txt"
            );
            Files.writeString(file, text.toString());
            return new Report(file, text.toString());
        } catch (Exception e) {
            // A failed write is not a failed diagnostic: the text can still be copied.
            Alien.LOGGER.warn("Hive diagnostic: could not write the report file", e);
            return new Report(null, text.toString());
        }
    }

    /** Share of calls that ended with no usable path. */
    private static double failureRate(Map<String, java.util.concurrent.atomic.AtomicLong> counts) {
        var total = counts.values().stream().mapToLong(java.util.concurrent.atomic.AtomicLong::get).sum();
        if (total == 0) {
            return 0.0;
        }
        var failed = counts.getOrDefault("NO_PATH", new java.util.concurrent.atomic.AtomicLong()).get();
        return failed / (double) total;
    }

    /** Above this share of NO_PATH, the report says so in words rather than leaving it in a table. */
    private static final double FAILURE_CONCERN_RATE = 0.25;

    /** The BLib version is on the report because a missing pathfinder clamp there looks exactly like our bug. */
    private static String blibVersion() {
        try {
            var pkg = Class.forName("com.blib.api.common.pathfinding.v1.search.PathfindingTuning").getPackage();
            var version = pkg == null ? null : pkg.getImplementationVersion();
            return version == null ? "present (version unknown)" : version;
        } catch (Throwable t) {
            return "unknown";
        }
    }
}
