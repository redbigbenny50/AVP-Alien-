package com.alien.common.gameplay.hive.config;

import com.alien.Alien;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The hive config file, {@code config/avp_alien-hive.json} (per instance, beside other mods' configs). Without it the
 * config lived only in memory and inspector changes were lost on restart. Uses {@link HiveConfigSchema} to list, format
 * and parse every field.
 */
public final class HiveConfigFile {

    /** Settings removed in 0.2.9 because nothing read them. An old file holding them loads without warnings. */
    private static final java.util.Set<String> REMOVED_FIELDS = java.util.Set.of(
        "angryGraceTicks",
        "reinforcementSpeedMultiplier",
        "migrationSpeedMultiplier",
        "raidSpeedMultiplier",
        "resettleGraceTicks",
        "migrationBiomassDecayTicks",
        "baseRaidSize",
        "raidSizePerClaimedChunk",
        "raidEngageRadiusBlocks",
        "localLeaderPickCadenceTicks",
        "firewallStabilityScanIntervalTicks",
        "foragerJoinTicks",
        "claimActivityWindowTicks",
        "perLocationClaimCooldownTicks",
        "resinFullDensityTicks",
        "loadedBiomassPerResinBlockPlaced",
        "biomassDirtyThreshold",
        "lastGrowthTickDirtyThreshold"
    );

    private static final String FILE_NAME = "avp_alien-hive.json";

    private static final String CONFIG_DIR = "config";

    /** Human-readable companion to the JSON. Never read back; see writeReference. */
    private static final String REFERENCE_FILE_NAME = "avp_alien-hive-README.txt";

    private HiveConfigFile() {}

    /**
     * Reads the file into the live config, writing a full default file first if none exists. Any failure keeps the
     * defaults and logs; a bad config must never stop a server booting.
     */
    public static void load(MinecraftServer server) {
        var path = path(server);

        if (!Files.exists(path)) {
            HiveLocationRegistry.INSTANCE.setConfig(clamp(HiveConfig.defaults()));
            save(server);
            Alien.LOGGER.info("Hive config: wrote a fresh {} with every value at its default", FILE_NAME);
            return;
        }

        try {
            var root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
            var flat = flatten(root);
            var config = HiveConfig.defaults();
            var applied = 0;
            var unknown = 0;

            for (var entry : flat.entrySet()) {
                if (HiveConfigSchema.field(entry.getKey()) == null) {
                    // Settings that were taken out: dropped quietly, the rewrite below removes them from the file.
                    if (REMOVED_FIELDS.contains(entry.getKey())) {
                        continue;
                    }
                    // Log unknown fields, so a typo doesn't just look like the setting being ignored.
                    Alien.LOGGER.warn("Hive config: unknown field '{}' ignored", entry.getKey());
                    unknown++;
                    continue;
                }
                try {
                    config = HiveConfigSchema.withParsedValue(config, entry.getKey(), entry.getValue());
                    applied++;
                } catch (RuntimeException exception) {
                    Alien.LOGGER.warn(
                        "Hive config: '{}' = '{}' could not be parsed; keeping the default",
                        entry.getKey(),
                        entry.getValue()
                    );
                }
            }

            HiveLocationRegistry.INSTANCE.setConfig(clamp(config));

            // Rewrite the file so an old one gains every option added since, keeping the player's values (save
            // writes the live config: file values, defaults where the file had none).
            save(server);
            Alien.LOGGER.info(
                "Hive config: loaded {} ({} values applied, {} unknown). Fields absent from the file keep their defaults.",
                FILE_NAME,
                applied,
                unknown
            );
        } catch (Exception exception) {
            Alien.LOGGER.error("Hive config: {} could not be read; running on defaults", FILE_NAME, exception);
            HiveLocationRegistry.INSTANCE.setConfig(clamp(HiveConfig.defaults()));

            // Kept aside, or the next save would write the defaults over the player's settings.
            try {
                Files.move(path, path.resolveSibling(path.getFileName() + ".broken"), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                Alien.LOGGER.error("Hive config: the unreadable file was kept as {}.broken", FILE_NAME);
            } catch (IOException moveFailed) {
                Alien.LOGGER.error("Hive config: could not keep the unreadable file aside", moveFailed);
            }
        }
    }

    /**
     * Writes the live config back out, grouped and ordered by {@link HiveConfigSchema}. Written grouped, read flat (see
     * {@link #flatten}): the groups are only for readability.
     */
    public static void save(MinecraftServer server) {
        var root = new JsonObject();
        var config = HiveLocationRegistry.INSTANCE.config();

        for (var group : HiveConfigSchema.groups()) {
            var groupObject = new JsonObject();
            for (var field : group.fields()) {
                groupObject.add(field.name(), primitive(config, field));
            }
            root.add(group.name(), groupObject);
        }

        var path = path(server);
        try {
            Files.createDirectories(path.getParent());
            // Written beside the real file and moved over it, so a crash mid-write never leaves a cut-off file.
            var temp = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temp, new GsonBuilder().setPrettyPrinting().create().toJson(root));

            try {
                Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }

            writeReference(path.getParent(), config);
        } catch (IOException exception) {
            Alien.LOGGER.error("Hive config: could not write {}", FILE_NAME, exception);
        }
    }

    /**
     * Writes a plain-text reference beside the config, explaining each field with its current and default value. JSON
     * has no comments, so the explanations live here; it is never read back and is rewritten every save.
     */
    private static void writeReference(Path directory, HiveConfig config) {
        var text = new StringBuilder();
        text.append("AVP: ALIEN - HIVE CONFIG REFERENCE\n");
        text.append("==================================\n\n");
        text.append("Edit ").append(FILE_NAME).append(" beside this file, or use\n");
        text.append("  /avp hive config set <field> <value>\n");
        text.append("in game, which applies immediately and saves.\n\n");
        text.append("This file is regenerated whenever the config is saved. Editing it does nothing.\n");

        for (var group : HiveConfigSchema.groups()) {
            text.append("\n\n").append(group.name().toUpperCase(java.util.Locale.ROOT)).append("\n");
            text.append("-".repeat(Math.max(3, group.name().length()))).append("\n\n");

            for (var field : group.fields()) {
                var value = HiveConfigSchema.valueAsString(config, field.name());
                text.append("  ").append(field.name()).append(" = ").append(value);
                if (!value.equals(field.defaultValue())) {
                    text.append("   (default ").append(field.defaultValue()).append(")");
                }
                text.append("\n");

                var description = HiveConfigDescriptions.of(field.name());
                if (description != null) {
                    for (var line : wrap(description, 86)) {
                        text.append("      ").append(line).append("\n");
                    }
                }
                text.append("\n");
            }
        }

        try {
            Files.writeString(directory.resolve(REFERENCE_FILE_NAME), text.toString());
        } catch (IOException exception) {
            // A missing reference is only a documentation problem; never let it stop a save.
            Alien.LOGGER.warn("Hive config: could not write {}", REFERENCE_FILE_NAME, exception);
        }
    }

    /** Wraps a description so the reference reads like prose rather than one long line. */
    private static java.util.List<String> wrap(String text, int width) {
        var lines = new java.util.ArrayList<String>();
        var line = new StringBuilder();
        for (var word : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) {
                line.append(' ');
            }
            line.append(word);
        }
        if (line.length() > 0) {
            lines.add(line.toString());
        }
        return lines;
    }

    /**
     * Collapses the grouped file into name to value, ignoring groups, so regrouping or renaming groups in a later
     * version still reads old files. Absent fields keep their defaults.
     */
    private static Map<String, String> flatten(JsonObject root) {
        var flat = new LinkedHashMap<String, String>();
        for (var entry : root.entrySet()) {
            if (entry.getValue().isJsonObject()) {
                for (var inner : entry.getValue().getAsJsonObject().entrySet()) {
                    putPrimitive(flat, inner.getKey(), inner.getValue());
                }
            } else {
                putPrimitive(flat, entry.getKey(), entry.getValue());
            }
        }
        return flat;
    }

    /**
     * One value that is not a plain value (a list, an object, null) is skipped with a warning. Read with getAsString it
     * threw, and the whole file fell back to defaults: the next save then wrote the defaults over every setting.
     */
    private static void putPrimitive(Map<String, String> flat, String key, com.google.gson.JsonElement value) {
        if (value.isJsonPrimitive()) {
            flat.put(key, value.getAsString());
        } else {
            Alien.LOGGER.warn("Hive config: '{}' is not a plain value; keeping the default", key);
        }
    }

    /** Numbers and booleans stay typed in JSON rather than becoming quoted strings, so the file reads naturally. */
    private static JsonPrimitive primitive(HiveConfig config, HiveConfigSchema.Field field) {
        var raw = HiveConfigSchema.valueAsString(config, field.name());
        return switch (field.type()) {
            case BOOLEAN -> new JsonPrimitive(Boolean.parseBoolean(raw));
            case INT -> new JsonPrimitive(Integer.parseInt(raw));
            case LONG -> new JsonPrimitive(Long.parseLong(raw));
            case DOUBLE -> new JsonPrimitive(Double.parseDouble(raw));
        };
    }

    /**
     * Applies the same floors and ceilings as loading, for a value set on the settings screen, so unusable values (a
     * population per chunk of 0, 9 daughter slots, a jelly time of 0) are corrected before use.
     */
    public static HiveConfig clampSetting(HiveConfig config) {
        return clamp(config);
    }

    private static HiveConfig clamp(HiveConfig config) {
        config = clampFloor(
            config,
            "populationPerChunk",
            config.populationPerChunk(),
            1,
            "every population ratio in the mod divides by it, so 0 makes growth, decay and claiming meaningless"
        );
        config = clampFloor(
            config,
            "minimumHiveLocationDistanceChunks",
            config.minimumHiveLocationDistanceChunks(),
            1,
            "0 lets two hives found on the same chunk, which puts their claims in permanent contest"
        );
        config = clampFloor(
            config,
            "buildFreeSlabHalfHeight",
            config.buildFreeSlabHalfHeight(),
            1,
            "a zero-height slab is a hive with no interior - nothing spawns, nothing spreads"
        );
        config = clampCeiling(
            config,
            "buildFreeDaughterSlots",
            config.buildFreeDaughterSlots(),
            4,
            "the lifetime daughter cap"
        );
        config = clampCeiling(
            config,
            "buildFreeQueenEggClusterSize",
            config.buildFreeQueenEggClusterSize(),
            30,
            "eggs ringing the queen"
        );
        config = clampCeiling(
            config,
            "buildFreeEggClusterSize",
            config.buildFreeEggClusterSize(),
            6,
            "eggs per outlying cluster"
        );
        config = clampCeiling(
            config,
            "buildFreeEggClusterAmount",
            config.buildFreeEggClusterAmount(),
            8,
            "outlying egg clusters"
        );
        config = clampCeiling(
            config,
            "buildFreeJellyClusterAmount",
            config.buildFreeJellyClusterAmount(),
            9,
            "jelly vat clusters"
        );
        config = clampFloor(
            config,
            "buildFreeVentVerticalGap",
            config.buildFreeVentVerticalGap(),
            1,
            "a zero-height vent storey divides the band by zero"
        );
        config = clampCeiling(
            config,
            "buildFreeScourgeClusterAmount",
            config.buildFreeScourgeClusterAmount(),
            1,
            "scourge vat clusters"
        );

        config = clampFloor(
            config,
            "buildFreeTerritoryRadiusChunks",
            config.buildFreeTerritoryRadiusChunks(),
            1,
            "a hive needs at least the ring around its centre"
        );
        config = clampFloor(
            config,
            "buildFreeEmpressTerritoryRadiusChunks",
            config.buildFreeEmpressTerritoryRadiusChunks(),
            1,
            "a hive needs at least the ring around its centre"
        );
        config = clampFloor(
            config,
            "buildFreeActiveXenomorphs",
            config.buildFreeActiveXenomorphs(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeDaughterSlots",
            config.buildFreeDaughterSlots(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeQueenEggClusterSize",
            config.buildFreeQueenEggClusterSize(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeEggClusterSize",
            config.buildFreeEggClusterSize(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeEggClusterAmount",
            config.buildFreeEggClusterAmount(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeJellyClusterAmount",
            config.buildFreeJellyClusterAmount(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeScourgeClusterAmount",
            config.buildFreeScourgeClusterAmount(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeInvasionClaimBiomassCost",
            config.buildFreeInvasionClaimBiomassCost(),
            0,
            "a cost can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeInvasionReachChunks",
            config.buildFreeInvasionReachChunks(),
            0,
            "a distance can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeInvasionBeachheadChunks",
            config.buildFreeInvasionBeachheadChunks(),
            0,
            "a count can't be negative; 0 turns invasion off"
        );
        config = clampFloor(
            config,
            "buildFreeHarbingerRevealRadius",
            config.buildFreeHarbingerRevealRadius(),
            1,
            "a zero radius could never reveal one"
        );
        config = clampFloor(
            config,
            "buildFreeVentsPerChunkPerTier",
            config.buildFreeVentsPerChunkPerTier(),
            0,
            "a count can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeVentChunkGap",
            config.buildFreeVentChunkGap(),
            0,
            "a gap can't be negative"
        );
        config = clampFloor(
            config,
            "buildFreeVentMaxPerHive",
            config.buildFreeVentMaxPerHive(),
            0,
            "a count can't be negative"
        );
        config = clampCeiling(
            config,
            "buildFreeActiveXenomorphs",
            config.buildFreeActiveXenomorphs(),
            60,
            "the ambient spawner never draws more than 60 loaded xenomorphs per hive"
        );
        config = clampCeiling(
            config,
            "buildFreeInvasionBeachheadChunks",
            config.buildFreeInvasionBeachheadChunks(),
            6,
            "beachhead chunks an invader may hold"
        );
        config = clampFloor(
            config,
            "royalJellyTicksPerProduction",
            config.royalJellyTicksPerProduction(),
            1L,
            "jelly production divides by it, so 0 crashes the server tick"
        );
        config = clampFloor(
            config,
            "scourgeJellyTicksPerQueenProduction",
            config.scourgeJellyTicksPerQueenProduction(),
            1L,
            "jelly production divides by it, so 0 crashes the server tick"
        );
        config = clampFloor(
            config,
            "scourgeJellyTicksPerHarbingerProduction",
            config.scourgeJellyTicksPerHarbingerProduction(),
            1L,
            "jelly production divides by it, so 0 crashes the server tick"
        );
        config = clampFloor(
            config,
            "contestTickWindow",
            config.contestTickWindow(),
            1L,
            "the hive code divides by it"
        );
        config = clampFloor(
            config,
            "lineageScanIntervalTicks",
            config.lineageScanIntervalTicks(),
            1L,
            "the hive code divides by it"
        );
        config = clampFloor(
            config,
            "queenPromotionMoltTicks",
            config.queenPromotionMoltTicks(),
            1L,
            "the hive code divides by it"
        );
        config = clampFloor(
            config,
            "empressMoltDurationTicks",
            config.empressMoltDurationTicks(),
            1L,
            "the hive code divides by it"
        );
        // No daughter clamp here for buildFreeQueenFoundsWherePlaced: it used to save 0 over the player's own value,
        // which then stayed 0 after they turned the option off. BuildFreeMode.daughterSlots already returns 0 at
        // runtime while it is on.
        return config;
    }

    /**
     * Raises a value to its floor and logs why. Bad values are corrected rather than refusing to boot, and the log says
     * which line caused it.
     */
    private static HiveConfig clampFloor(HiveConfig config, String field, int actual, int floor, String why) {
        if (actual >= floor) {
            return config;
        }
        Alien.LOGGER.warn("Hive config: {} was {}, raised to {} - {}.", field, actual, floor, why);
        return HiveConfigSchema.withParsedValue(config, field, String.valueOf(floor));
    }

    /** As {@link #clampFloor}, for long values. */
    private static HiveConfig clampFloor(HiveConfig config, String field, long actual, long floor, String why) {
        if (actual >= floor) {
            return config;
        }
        Alien.LOGGER.warn("Hive config: {} was {}, raised to {} - {}.", field, actual, floor, why);
        return HiveConfigSchema.withParsedValue(config, field, String.valueOf(floor));
    }

    /** As {@link #clampFloor}, for values with a stated maximum. */
    private static HiveConfig clampCeiling(HiveConfig config, String field, int actual, int ceiling, String why) {
        if (actual <= ceiling) {
            return config;
        }
        Alien.LOGGER.warn("Hive config: {} was {}, lowered to {} - the maximum for {}.", field, actual, ceiling, why);
        return HiveConfigSchema.withParsedValue(config, field, String.valueOf(ceiling));
    }

    private static Path path(MinecraftServer server) {
        return server.getServerDirectory().resolve(CONFIG_DIR).resolve(FILE_NAME);
    }
}
