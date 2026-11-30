package com.alien.common.config;

import com.alien.Alien;
import com.blib.api.BLibAPI;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Nov 30 - the strain and caste stat bonuses, in {@code config/avp_alien-strains.json}, set on the settings screen's
 * STRAINS page. [stated] "also any strain multipliers if not already in" - they were fixed numbers in Alien.
 * <p>
 * Each is a percent of the mob's base stat, added to its health, damage, armor and toughness. They add up rather than
 * multiply, as before: an irradiated predalien under an empress is +50 +20 +30 = +100%. The defaults are his rulings:
 * predalien +50, irradiated +20, aberrant -20, empress +30. Nether had no bonus, and still has none by default.
 * </p>
 * <p>
 * Read once at start-up and written back with every option in it (so an old file gains new ones and keeps its values);
 * read again when the settings screen changes it.
 * </p>
 */
public final class AlienStrainConfig {

    private static final String FILE_NAME = "avp_alien-strains.json";

    public static final int DEFAULT_PREDALIEN = 50;

    public static final int DEFAULT_IRRADIATED = 20;

    public static final int DEFAULT_ABERRANT = -20;

    public static final int DEFAULT_NETHER = 0;

    public static final int DEFAULT_EMPRESS = 30;

    private static int predalien = DEFAULT_PREDALIEN;

    private static int irradiated = DEFAULT_IRRADIATED;

    private static int aberrant = DEFAULT_ABERRANT;

    private static int nether = DEFAULT_NETHER;

    private static int empress = DEFAULT_EMPRESS;

    /** Goes up on every load, so a mob knows to look at its bonuses again. */
    private static volatile int generation;

    private AlienStrainConfig() {}

    public static double predalien() {
        return predalien / 100.0;
    }

    public static double irradiated() {
        return irradiated / 100.0;
    }

    public static double aberrant() {
        return aberrant / 100.0;
    }

    public static double nether() {
        return nether / 100.0;
    }

    public static double empress() {
        return empress / 100.0;
    }

    public static int generation() {
        return generation;
    }

    public static Path path() {
        return BLibAPI.getGameDirectory().resolve("config").resolve(FILE_NAME);
    }

    public static synchronized void load() {
        var path = path();

        try {
            if (Files.exists(path)) {
                var json = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
                predalien = read(json, "predalien_percent", DEFAULT_PREDALIEN);
                irradiated = read(json, "irradiated_percent", DEFAULT_IRRADIATED);
                aberrant = read(json, "aberrant_percent", DEFAULT_ABERRANT);
                nether = read(json, "nether_percent", DEFAULT_NETHER);
                empress = read(json, "empress_percent", DEFAULT_EMPRESS);
            }

            // Always written back: a new option shows up in an old file, and every value set is kept.
            Files.createDirectories(path.getParent());
            Files.writeString(
                path,
                new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(write()),
                StandardCharsets.UTF_8
            );
        } catch (Exception exception) {
            Alien.LOGGER.warn("Could not read {}; strain bonuses are at their defaults ({})", FILE_NAME, exception.toString());
        }

        generation++;
    }

    private static int read(JsonObject json, String key, int fallback) {
        try {
            return json.has(key) ? Math.max(-90, Math.min(1000, (int) Math.round(json.get(key).getAsDouble()))) : fallback;
        } catch (RuntimeException exception) {
            Alien.LOGGER.warn("{}: {} is not a number; using {}", FILE_NAME, key, fallback);
            return fallback;
        }
    }

    private static JsonObject write() {
        var json = new JsonObject();
        json.addProperty(
            "_comment",
            "Strain and caste bonuses, as a percent of a xenomorph's base health, damage, armor and toughness."
                + " They add together: an irradiated predalien under an empress gets predalien + irradiated + empress."
                + " Also on /avp alien settings, page STRAINS."
        );
        json.addProperty("predalien_percent", predalien);
        json.addProperty("irradiated_percent", irradiated);
        json.addProperty("aberrant_percent", aberrant);
        json.addProperty("nether_percent", nether);
        json.addProperty("empress_percent", empress);
        return json;
    }
}
