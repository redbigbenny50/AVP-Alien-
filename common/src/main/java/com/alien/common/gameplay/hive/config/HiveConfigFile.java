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
            Files.writeString(path, new GsonBuilder().setPrettyPrinting().create().toJson(root));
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
                    flat.put(inner.getKey(), inner.getValue().getAsString());
                }
            } else {
                flat.put(entry.getKey(), entry.getValue().getAsString());
            }
        }
        return flat;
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
     * population ratio of 0, 9 daughter queens) are corrected before use.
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
            6,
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

        // A queen who founds where placed can't have daughters: they can't found inside her claim and can't dig
        // elsewhere in build-free mode. Clamped with a log rather than refusing to boot.
        if (
            config.buildFreeModeEnabled()
                && config.buildFreeQueenFoundsWherePlaced()
                && config.buildFreeDaughterSlots() > 0
        ) {
            Alien.LOGGER.info(
                "Hive config: buildFreeQueenFoundsWherePlaced is on, so buildFreeDaughterSlots ({}) is forced to 0 -"
                    + " a daughter could neither found inside her mother's claim nor dig elsewhere.",
                config.buildFreeDaughterSlots()
            );
            return HiveConfigSchema.withParsedValue(config, "buildFreeDaughterSlots", "0");
        }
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
