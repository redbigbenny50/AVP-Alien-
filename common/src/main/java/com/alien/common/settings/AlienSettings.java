package com.alien.common.settings;

import com.alien.Alien;
import com.alien.common.config.AlienStrainConfig;
import com.alien.common.gameplay.hive.config.HiveConfigDescriptions;
import com.alien.common.gameplay.hive.config.HiveConfigFile;
import com.alien.common.gameplay.hive.config.HiveConfigSchema;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.registry.init.AlienGameRules;
import com.blib.api.common.settings.v1.BLibSettings;
import com.blib.api.common.settings.v1.GameRuleSettings;
import com.blib.api.common.settings.v1.JsonFileSettings;
import com.blib.api.common.settings.v1.MobStats;
import com.blib.api.common.settings.v1.Setting;
import com.blib.api.common.settings.v1.SettingsModule;
import com.blib.api.common.settings.v1.SettingsSection;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.DefaultAttributes;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Nov 30 - avp_alien's pages on the shared settings screen ({@code /avp alien settings}): game rules, mob stats, strain
 * bonuses, and every hive config option, grouped as the config file groups them.
 * <p>
 * The hive options are read and written through HiveConfigSchema, exactly as {@code /avp hive config set} does, and
 * saved to {@code avp_alien-hive.json} at once. The two master switches of Structureless Mode wait for a restart:
 * switching a running world's hives between modes would leave them half in each.
 * </p>
 */
public final class AlienSettings {

    /** [stated] short names that fit their rows - "reword, never shrink". The long name is in the description. */
    private static final Map<String, String> NAMES = new HashMap<>();

    /** The file's groups, as section buttons, in the order shown. */
    private static final Map<String, String> SECTIONS = new LinkedHashMap<>();

    private static final Set<String> RESTART = Set.of("buildFreeModeEnabled", "buildFreeQueenFoundsWherePlaced");

    /** Castes in the order a player meets them; any caste added later is listed after these. */
    private static final List<String> CASTE_ORDER = List.of(
        "drone",
        "runner",
        "warrior",
        "prowler",
        "spitter",
        "boiler",
        "burster",
        "carrier",
        "chrysalis",
        "crusher",
        "razor_claw",
        "ravager",
        "praetorian",
        "predalien",
        "harbinger",
        "queen",
        "empress",
        "ovomorph",
        "facehugger",
        "chestburster",
        "adolescent",
        "predalien_chestburster",
        "predalien_adolescent",
        "royal_ovomorph",
        "royal_facehugger",
        "royal_chestburster",
        "royal_adolescent",
        "royal_cocoon",
        "ovipositor",
        "empress_ovipositor"
    );

    private static final JsonFileSettings STRAINS = new JsonFileSettings(AlienStrainConfig::path, AlienStrainConfig::load);

    static {
        NAMES.put("noMaintenance", "No Upkeep");
        NAMES.put("buildFreeModeEnabled", "Structureless Mode");
        NAMES.put("buildFreeQueenFoundsWherePlaced", "Queen Founds Where Placed");
        NAMES.put("buildFreeTerritoryRadiusChunks", "Territory Radius");
        NAMES.put("buildFreeEmpressTerritoryRadiusChunks", "Empress Radius");
        NAMES.put("buildFreeSlabHalfHeight", "Height Above/Below");
        NAMES.put("buildFreeActiveXenomorphs", "Active Xenomorphs");
        NAMES.put("buildFreeDaughterSlots", "Daughter Queens");
        NAMES.put("buildFreeRaidsEnabled", "Raids");
        NAMES.put("buildFreeSurfacePartiesEnabled", "Surface Parties");
        NAMES.put("buildFreeHostSurfacePartiesEnabled", "Host Parties");
        NAMES.put("buildFreeBiomassSurfacePartiesEnabled", "Biomass Parties");
        NAMES.put("buildFreeQueenEggClusterSize", "Queen Egg Cluster");
        NAMES.put("buildFreeAdditionalEggClusters", "Extra Egg Clusters");
        NAMES.put("buildFreeEggClusterSize", "Egg Cluster Size");
        NAMES.put("buildFreeEggClusterAmount", "Egg Cluster Count");
        NAMES.put("buildFreeJellyClusterAmount", "Jelly Cluster Count");
        NAMES.put("buildFreeScourgeClusterAmount", "Scourge Clusters");
        NAMES.put("buildFreeInvasionClaimBiomassCost", "Invasion Cost");
        NAMES.put("buildFreeInvasionReachChunks", "Invasion Reach");
        NAMES.put("buildFreeInvasionBeachheadChunks", "Beachhead Chunks");
        NAMES.put("buildFreeHarbingerRevealRadius", "Harbinger Reveal");
        NAMES.put("buildFreeVentVerticalGap", "Vent Height Gap");
        NAMES.put("buildFreeVentsPerChunkPerTier", "Vents Per Chunk");
        NAMES.put("buildFreeVentChunkGap", "Vent Chunk Gap");
        NAMES.put("buildFreeVentMaxPerHive", "Vents Per Hive");
        NAMES.put("protoHiveStageInterval", "Seed Stage Time");
        NAMES.put("settlementTicks", "Settle Time");
        NAMES.put("locationMaxNoContactTicks", "No Contact Limit");
        NAMES.put("locationBootstrapGraceTicks", "New Hive Grace");
        NAMES.put("bossBarDisplayRadiusBlocks", "Boss Bar Range");
        NAMES.put("angryGraceTicks", "Anger Grace");
        NAMES.put("contestTickWindow", "Contest Window");
        NAMES.put("minimumHiveLocationDistanceChunks", "Hive Spacing");
        NAMES.put("initialHiveLocationClaimRadiusChunks", "First Claim Radius");
        NAMES.put("shedGraceTicks", "Shed Grace");
        NAMES.put("minLineageAgeForShedding", "Shed Min Age");
        NAMES.put("convoySpeedBlocksPerSecond", "Convoy Speed");
        NAMES.put("arrivalRadiusBlocks", "Arrival Radius");
        NAMES.put("manifestDistanceBlocks", "Appear Distance");
        NAMES.put("convoyInterceptRadiusBlocks", "Intercept Radius");
        NAMES.put("reinforcementSpeedMultiplier", "Backup Speed");
        NAMES.put("migrationSpeedMultiplier", "Migration Speed");
        NAMES.put("raidSpeedMultiplier", "Raid Speed");
        NAMES.put("reinforcementSourceCooldownTicks", "Backup Cooldown");
        NAMES.put("reinforcementMinSize", "Backup Min Size");
        NAMES.put("reinforcementMaxSize", "Backup Max Size");
        NAMES.put("resettleGraceTicks", "Resettle Grace");
        NAMES.put("migrationBiomassDecayTicks", "Biomass Decay");
        NAMES.put("migrationTerritoryFloorChunks", "Territory Floor");
        NAMES.put("migrationRallyTicks", "Rally Time");
        NAMES.put("migrationBiomassPayloadCap", "Biomass Carried");
        NAMES.put("raidThresholdKills", "Kills To Raid");
        NAMES.put("raidAggroWindowTicks", "Anger Window");
        NAMES.put("raidMinLocationSizeChunks", "Min Hive Size");
        NAMES.put("perSourceRaidCooldownTicks", "Raid Cooldown");
        NAMES.put("raidExpiryTicks", "Raid Time Limit");
        NAMES.put("baseRaidSize", "Base Raid Size");
        NAMES.put("raidSizePerClaimedChunk", "Size Per Chunk");
        NAMES.put("raidEngageRadiusBlocks", "Engage Radius");
        NAMES.put("raidFrenzyExtraMemberCap", "Frenzy Extras");
        NAMES.put("raidLossDeathWindowTicks", "Loss Window");
        NAMES.put("raidLossDeathThreshold", "Deaths To Lose");
        NAMES.put("raidLossDownGraceTicks", "Down Grace");
        NAMES.put("raidLossAftermathTicks", "Aftermath Time");
        NAMES.put("combatRespiteKillThreshold", "Kills For Respite");
        NAMES.put("combatRespiteMinTicks", "Respite Min");
        NAMES.put("combatRespiteMaxTicks", "Respite Max");
        NAMES.put("empressMoltDurationTicks", "Empress Molt Time");
        NAMES.put("localLeaderPickCadenceTicks", "Leader Pick Time");
        NAMES.put("empressCandidateMinMembers", "Empress Min Hive");
        NAMES.put("empressCrowningCooldownTicks", "Crowning Cooldown");
        NAMES.put("empressCapPercent", "Empress Cap %");
        NAMES.put("empressRescuesPerHive", "Rescues Per Hive");
        NAMES.put("empressRescueBudget", "Rescue Budget");
        NAMES.put("maxDaughterHivesPerLocation", "Daughter Hives");
        NAMES.put("queenPromotionJellyCost", "Queen Jelly Cost");
        NAMES.put("queenPromotionMoltTicks", "Queen Molt Time");
        NAMES.put("firewallCooldownTicks", "Firewall Cooldown");
        NAMES.put("firewallStabilityScanIntervalTicks", "Firewall Scan Time");
        NAMES.put("firewallJellyFloor", "Firewall Jelly Floor");
        NAMES.put("firewallCrowningJellyCost", "Firewall Jelly Cost");
        NAMES.put("maxLineageSpreadChunks", "Spread Range");
        NAMES.put("minLineageSpacingChunks", "Spread Spacing");
        NAMES.put("lineageSpreadCooldownTicks", "Spread Cooldown");
        NAMES.put("maxLocationsPerLineage", "Hives Per Line");
        NAMES.put("maxLocationsUnderEmpress", "Hives Per Empress");
        NAMES.put("minimumPopulationForHiveSpread", "Spread Min Members");
        NAMES.put("abstractSpreadMinFounderGroupSize", "Founders Min");
        NAMES.put("abstractSpreadMaxFounderGroupSize", "Founders Max");
        NAMES.put("foragerJoinTicks", "Forager Join Time");
        NAMES.put("claimActivityWindowTicks", "Claim Window");
        NAMES.put("perLocationClaimCooldownTicks", "Claim Cooldown");
        NAMES.put("lineageScanIntervalTicks", "Scan Time");
        NAMES.put("maxChunksPerLocation", "Chunks Per Hive");
        NAMES.put("maxTerritoryRadiusChunks", "Max Radius");
        NAMES.put("maxChunksPerLineage", "Chunks Per Line");
        NAMES.put("maxClaimsPerScan", "Claims Per Scan");
        NAMES.put("resinFullDensityTicks", "Resin Fill Time");
        NAMES.put("maxPassiveClaimsPerUnloadedScan", "Unloaded Claims");
        NAMES.put("baseChunkCost", "Chunk Cost");
        NAMES.put("ovipositorCreationBiomassCost", "Ovipositor Cost");
        NAMES.put("resinSpreadBiomassCost", "Resin Cost");
        NAMES.put("growthFactor", "Growth Factor");
        NAMES.put("baseUnloadedBiomassPerChunkPerSec", "Unloaded Per Chunk");
        NAMES.put("unloadedBiomassFlatPerSec", "Unloaded Flat");
        NAMES.put("unloadedEmpressBonusPerSec", "Unloaded Empress");
        NAMES.put("loadedBiomassPerLoadedXenomorphPerSec", "Per Xenomorph");
        NAMES.put("loadedBiomassPerNonAlienKill", "Per Kill");
        NAMES.put("loadedBiomassPerResinBlockPlaced", "Per Resin Placed");
        NAMES.put("loadedBiomassPerOvomorphPerSec", "Per Egg");
        NAMES.put("loadedBiomassEmpressPresentBonusPerSec", "Empress Bonus");
        NAMES.put("loadedBiomassIdleBonusPerSec", "Idle Bonus");
        NAMES.put("biomassAccumulationCapMultiplier", "Biomass Cap");
        NAMES.put("biomassDirtyThreshold", "Biomass Save Step");
        NAMES.put("lastGrowthTickDirtyThreshold", "Growth Save Step");
        NAMES.put("slowPathLocationUpdatesPerTick", "Updates Per Tick");
        NAMES.put("passiveClaimCatchUpWindowCap", "Catch Up Limit");
        NAMES.put("populationPerChunk", "Members Per Chunk");
        NAMES.put("minimumPopulationRatioForClaiming", "Claim Min Ratio");
        NAMES.put("hiveSpawnerMinimumLoadedXenomorphs", "Min Loaded");
        NAMES.put("reserveSpawnsCanIgnoreResin", "Spawn Off Resin");
        NAMES.put("hiveSpawnerIntervalTicks", "Spawn Time");
        NAMES.put("hiveSpawnerMaxSpawnAttemptsPerLocation", "Spawn Tries");
        NAMES.put("hiveSpawnerMaxSpawnsPerLocation", "Spawns Per Hive");
        NAMES.put("royalJellyTicksPerProduction", "Royal Jelly Time");
        NAMES.put("scourgeJellyTicksPerQueenProduction", "Scourge (Queen)");
        NAMES.put("scourgeJellyTicksPerHarbingerProduction", "Scourge (Harbinger)");
        NAMES.put("minRoyalJellyCap", "Jelly Cap Min");
        NAMES.put("queenFrontEndPhasesEnabled", "Founding Phases");
        NAMES.put("queenFoundsWhereStanding", "Founds Where Standing");
        NAMES.put("surfacePartyBaseSize", "Surface Base");
        NAMES.put("surfacePartySizePerClaimedChunk", "Surface Per Chunk");
        NAMES.put("surfacePartyMaxSize", "Surface Max");
        NAMES.put("surfacePartyMaxSizeEmpress", "Surface Max Empress");
        NAMES.put("surfacePartyVentDropChance", "Vent Drop Chance");
        NAMES.put("surfacePartyMaxVentsPerClaim", "Vents Per Claim");
        NAMES.put("surfacePartyVentChunkGap", "Vent Gap");
        NAMES.put("surfacePartySurfaceBandBlocks", "Surface Band");
        NAMES.put("biomassHuntingPartyBaseSize", "Biomass Base");
        NAMES.put("biomassHuntingPartySizePerClaimedChunk", "Biomass Per Chunk");
        NAMES.put("biomassHuntingPartyMaxSize", "Biomass Max");
        NAMES.put("biomassHuntingPartyMaxSizeEmpress", "Biomass Max Empress");
        NAMES.put("hostHuntPartyBaseSize", "Host Base");
        NAMES.put("hostHuntPartySizePerClaimedChunk", "Host Per Chunk");
        NAMES.put("hostHuntPartyMaxSize", "Host Max");
        NAMES.put("hostHuntPartyMaxSizeEmpress", "Host Max Empress");
        NAMES.put("hostHuntPartyDurationTicks", "Host Time");
        NAMES.put("biomassHuntingPartyBonusSpitterCount", "Bonus Spitters");
        NAMES.put("biomassHuntingPartyDurationTicks", "Biomass Time");
        NAMES.put("attackPartyBaseSize", "Attack Base");
        NAMES.put("attackPartySizePerClaimedChunk", "Attack Per Chunk");
        NAMES.put("attackPartyMaxSize", "Attack Max");
        NAMES.put("attackPartyMaxSizeEmpress", "Attack Max Empress");
        NAMES.put("attackPartyCooldownTicks", "Attack Cooldown");
        NAMES.put("attackPartyWave1DelayTicks", "First Wave Delay");
        NAMES.put("attackIntrusionDwellTicks", "Intrusion Time");
        NAMES.put("attackPartyDurationTicks", "Attack Time");

        SECTIONS.put("Structureless Mode (No Building)", "STRUCTURELESS");
        SECTIONS.put("Leadership", "QUEENS");
        SECTIONS.put("Raids", "RAIDS");
        SECTIONS.put("Biomass", "BIOMASS");
        SECTIONS.put("Population And Spawning", "POPULATION");
        SECTIONS.put("Parties", "PARTIES");
        SECTIONS.put("Queen Lifecycle", "QUEEN FOUNDING");
        SECTIONS.put("Location Lifecycle", "HIVE LIFECYCLE");
        SECTIONS.put("Claiming And Resin", "CLAIMS & RESIN");
        SECTIONS.put("Abstract Spread", "SPREAD");
        SECTIONS.put("Combat Pressure", "COMBAT");
        SECTIONS.put("Reinforcements", "REINFORCEMENTS");
        SECTIONS.put("Convoys", "CONVOYS");
        SECTIONS.put("Migration", "MIGRATION");
        SECTIONS.put("Shedding", "SHEDDING");
        SECTIONS.put("Lineage Seeds", "LINEAGE SEEDS");
        SECTIONS.put("Structure Upkeep", "UPKEEP");
        SECTIONS.put("Persistence", "SAVING");
    }

    private AlienSettings() {}

    public static void register() {
        BLibSettings.register(new SettingsModule("alien", "ALIEN", 10, AlienSettings::server, List::of));
        MobStats.register("alien", "avp_alien-mobstats.json", AlienSettings::mobGroups);
    }

    private static List<SettingsSection> server() {
        var sections = new ArrayList<SettingsSection>();
        sections.add(new SettingsSection("GAME RULES", gameRules()));
        sections.add(
            MobStats.section(
                "alien",
                "Applies to every strain of this caste (normal, nether, aberrant and irradiated); the STRAINS bonuses are added on top. Xenomorphs already in the world change at once."
            )
        );
        sections.add(new SettingsSection("STRAINS", "STRAIN BONUSES", strains()));

        // The hive config's groups, in this order; one the file adds later still shows, under its own name.
        var groups = new LinkedHashMap<String, HiveConfigSchema.Group>();

        for (var group : HiveConfigSchema.groups()) {
            groups.put(group.name(), group);
        }

        for (var entry : SECTIONS.entrySet()) {
            var group = groups.remove(entry.getKey());

            if (group != null) {
                sections.add(hiveSection(entry.getValue(), group));
            }
        }

        for (var group : groups.values()) {
            sections.add(hiveSection(group.name().toUpperCase(Locale.ROOT), group));
        }

        return sections;
    }

    private static List<Setting> gameRules() {
        return List.of(
            GameRuleSettings.bool(
                AlienGameRules.XENO_WALL_CLIMBING,
                "Wall Climbing",
                "Xenomorphs climb walls and ceilings when climbing is the way to what they are chasing, or to get back into their hive after falling out. Off: no xenomorph climbs."
            ),
            GameRuleSettings.bool(
                AlienGameRules.HIVE_REPAIR,
                "Hive Repair",
                "Hives rebuild their walls when they are broken. Off: a hive leaves its structure exactly as it finds it, so players can build inside a hive without the hive removing their blocks."
            ),
            GameRuleSettings.bool(
                AlienGameRules.AVP_ALIEN_HIVES_BREED_PREDALIENS,
                "Predaliens From Hives",
                "Hives may grow predaliens from their reserves like any other caste. Needs AVP Predator installed. Off: predaliens only come from a facehugger taking a predator."
            ),
            GameRuleSettings.bool(
                AlienGameRules.AVP_ALIEN_TOTEMS_PREVENT_CHESTBURSTER_DEATH,
                "Totems Save Hosts",
                "A totem of undying saves a player when a chestburster bursts out of them. Off: the burst kills them, totem or not."
            ),
            GameRuleSettings.bool(
                AlienGameRules.HIVE_BLOCKS_MOB_SPAWNS,
                "Hives Block Spawns",
                "Other mobs (vanilla and other mods) do not spawn on their own inside a hive's ground. Off: they spawn there as normal."
            ),
            GameRuleSettings.bool(
                AlienGameRules.HIVE_MEMBER_LOCATOR,
                "Member Locator",
                "When a hive is down to its last few xenomorphs, they glow through walls for anyone near the hive, so the last ones hiding in a wall can be found and finished."
            ),
            GameRuleSettings.bool(
                AlienGameRules.BLOCK_NATURAL_QUEEN_SPAWNS,
                "Block Wild Queens",
                "Wild queens stop spawning in the world on their own. Queens from eggs, hives and spawn eggs still appear. Off: wild queens spawn as normal."
            ),
            GameRuleSettings.bool(
                AlienGameRules.GUN_BALANCING,
                "Gun Balancing",
                "Gunfire from other gun mods (TACZ, Point Blank) is balanced against this suite's own guns, so they do not shred xenomorphs. Off: those guns do their full damage. The same rule as on the Predator page."
            )
        );
    }

    private static List<Setting> strains() {
        var text =
            " It is a percent of the xenomorph's base health, damage, armor and toughness, added on top. Bonuses add together: an irradiated predalien under an empress gets all three. Xenomorphs already in the world change at once.";
        return List.of(
            STRAINS.integer("predalien", "Predalien", "predalien_percent", AlienStrainConfig.DEFAULT_PREDALIEN)
                .range(-90, 1000)
                .step(5)
                .info("UNIT:", "Percent")
                .describe("The predalien's own bonus, for being a predalien whatever its strain." + text),
            STRAINS.integer("irradiated", "Irradiated", "irradiated_percent", AlienStrainConfig.DEFAULT_IRRADIATED)
                .range(-90, 1000)
                .step(5)
                .info("UNIT:", "Percent")
                .describe("The bonus for the irradiated strain." + text),
            STRAINS.integer("aberrant", "Aberrant", "aberrant_percent", AlienStrainConfig.DEFAULT_ABERRANT)
                .range(-90, 1000)
                .step(5)
                .info("UNIT:", "Percent")
                .describe("The aberrant strain is weaker, so its default is below zero." + text),
            STRAINS.integer("nether", "Nether", "nether_percent", AlienStrainConfig.DEFAULT_NETHER)
                .range(-90, 1000)
                .step(5)
                .info("UNIT:", "Percent")
                .describe("The nether strain has no bonus by default." + text),
            STRAINS.integer("empress", "Empress Influence", "empress_percent", AlienStrainConfig.DEFAULT_EMPRESS)
                .range(-90, 1000)
                .step(5)
                .info("UNIT:", "Percent")
                .describe(
                    "Every member of a hive under an empress gets this while she lives, raids included. It goes when she dies or is exiled."
                        + text
                )
        );
    }

    // ------------------------------------------------------------------------------------------------ hive config

    private static SettingsSection hiveSection(String label, HiveConfigSchema.Group group) {
        var rows = new ArrayList<Setting>();

        for (var field : group.fields()) {
            rows.add(hiveSetting(field));
        }

        var title = label.equals("STRUCTURELESS") ? "STRUCTURELESS MODE" : label;
        return new SettingsSection(label, title, rows);
    }

    private static Setting hiveSetting(HiveConfigSchema.Field field) {
        var name = NAMES.getOrDefault(field.name(), field.label());
        var kind = switch (field.type()) {
            case BOOLEAN -> Setting.Kind.BOOL;
            case DOUBLE -> Setting.Kind.DECIMAL;
            default -> Setting.Kind.INT;
        };
        var setting = Setting.raw(
            field.name(),
            kind,
            name,
            server -> HiveConfigSchema.valueAsString(HiveLocationRegistry.INSTANCE.config(), field.name()),
            (server, value) -> {
                var text = switch (field.type()) {
                    case BOOLEAN -> Boolean.toString(Setting.parseBool(value));
                    case DOUBLE -> Double.toString(Math.max(0.0, Setting.parseNumber(value)));
                    default -> Long.toString(Math.max(0L, Math.round(Setting.parseNumber(value))));
                };
                var updated = HiveConfigSchema.withParsedValue(HiveLocationRegistry.INSTANCE.config(), field.name(), text);
                // The file's own limits apply here too; the screen then shows the value that was actually kept.
                HiveLocationRegistry.INSTANCE.setConfig(HiveConfigFile.clampSetting(updated));

                if (server != null) {
                    HiveConfigFile.save(server);
                }
            },
            field::defaultValue
        );

        var description = HiveConfigDescriptions.of(field.name());

        if (description == null || description.isBlank()) {
            description = field.label() + ".";
        }

        // The file's wording is for someone editing JSON; on the screen the switch says ON and OFF.
        description = description.replace(
            "STRUCTURELESS MODE ONLY - ignored unless Structureless Mode is on. ",
            "Only used while Structureless Mode is on. "
        )
            .replace("true:", "On:")
            .replace("false:", "Off:");
        setting.describe(description).info("CONFIG NAME:", field.name());

        if (kind != Setting.Kind.BOOL) {
            setting.range(0, kind == Setting.Kind.DECIMAL ? 1.0E9 : Integer.MAX_VALUE);
        }

        if (kind == Setting.Kind.DECIMAL) {
            setting.step(0.1);
        }

        if (field.name().contains("Ticks") || field.name().endsWith("TickWindow")) {
            setting.step(20).info("UNIT:", "Ticks (20 ticks = 1 second)");
        }

        if (RESTART.contains(field.name())) {
            setting.restart();
        }

        return setting;
    }

    // ------------------------------------------------------------------------------------------------ mob stats

    /** One group per caste, holding all its strain forms (drone, nether_drone, aberrant_drone, irradiated_drone). */
    private static List<MobStats.Group> mobGroups() {
        var byCaste = new LinkedHashMap<String, List<EntityType<?>>>();

        for (var type : BuiltInRegistries.ENTITY_TYPE) {
            var id = BuiltInRegistries.ENTITY_TYPE.getKey(type);

            if (!Alien.MOD_ID.equals(id.getNamespace()) || !hasAttributes(type)) {
                continue;
            }

            byCaste.computeIfAbsent(caste(id.getPath()), key -> new ArrayList<>()).add(type);
        }

        var groups = new ArrayList<MobStats.Group>();

        for (var caste : CASTE_ORDER) {
            var types = byCaste.remove(caste);

            if (types != null) {
                groups.add(group(caste, types));
            }
        }

        for (var entry : byCaste.entrySet()) {
            groups.add(group(entry.getKey(), entry.getValue()));
        }

        return groups;
    }

    private static MobStats.Group group(String caste, List<EntityType<?>> types) {
        // The plain form first: its numbers are the ones shown as the defaults.
        types.sort((a, b) -> Boolean.compare(!isPlain(a, caste), !isPlain(b, caste)));
        var list = List.copyOf(types);
        return new MobStats.Group(caste, title(caste), () -> list);
    }

    private static boolean isPlain(EntityType<?> type, String caste) {
        return BuiltInRegistries.ENTITY_TYPE.getKey(type).getPath().equals(caste);
    }

    @SuppressWarnings("unchecked")
    private static boolean hasAttributes(EntityType<?> type) {
        try {
            return DefaultAttributes.hasSupplier(type) && DefaultAttributes.getSupplier((EntityType<? extends LivingEntity>) type) != null;
        } catch (RuntimeException exception) {
            return false;
        }
    }

    /** "aberrant_drone" becomes "drone", "royal_nether_facehugger" becomes "royal_facehugger". */
    static String caste(String path) {
        var royal = path.startsWith("royal_");
        var rest = royal ? path.substring(6) : path;

        for (var strain : List.of("aberrant_", "irradiated_", "nether_")) {
            if (rest.startsWith(strain)) {
                rest = rest.substring(strain.length());
                break;
            }
        }

        return royal ? "royal_" + rest : rest;
    }

    private static String title(String key) {
        var out = new StringBuilder();

        for (var word : key.split("_")) {
            if (!word.isEmpty()) {
                out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            }
        }

        return out.toString();
    }
}
