package com.alien.common.gameplay.hive.command;

import com.alien.Alien;
import com.alien.common.gameplay.hive.convoy.Convoy;
import com.alien.common.gameplay.hive.convoy.MigrationDispatch;
import com.alien.common.gameplay.hive.convoy.RaidDispatch;
import com.alien.common.gameplay.hive.convoy.ReinforcementDispatcher;
import com.alien.common.gameplay.hive.empress.EmpressEmergenceRitual;
import com.alien.common.gameplay.hive.empress.EmpressEmergenceTask;
import com.alien.common.gameplay.hive.faction.FactionAesthetics;
import com.alien.common.gameplay.hive.faction.FactionNaming;
import com.alien.common.gameplay.hive.faction.LineageFactionData;
import com.alien.common.gameplay.hive.faction.LineageInvariantTask;
import com.alien.common.gameplay.hive.faction.VariantFactionData;
import com.alien.common.gameplay.hive.faction.VariantFactionRegistry;
import com.alien.common.gameplay.hive.growth.BiomassIncome;
import com.alien.common.gameplay.hive.growth.CatchUpEngine;
import com.alien.common.gameplay.hive.id.HiveLocationId;
import com.alien.common.gameplay.hive.id.HiveLocationIds;
import com.alien.common.gameplay.hive.id.LineageIds;
import com.alien.common.gameplay.hive.id.VariantIds;
import com.alien.common.gameplay.hive.lifecycle.LocationDeathHandler;
import com.alien.common.gameplay.hive.lifecycle.QueenSettlementDetector;
import com.alien.common.gameplay.hive.location.HiveLocation;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.TrackedQueenRegistry;
import com.alien.common.model.alien.variant.AlienVariant;
import com.alien.common.registry.RaidWaveProfileRegistry;
import com.alien.common.registry.init.AlienFactionDataTypes;
import com.blib.api.common.faction.v1.FactionMember;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Op-only debug commands for inspecting and seeding hives, under {@code /avp hive ...}. The {@code create} mutators
 * bypass the empress and spread-zone gates that normal founding enforces.
 */
public final class HiveDebugCommands {

    private static final String LINEAGE_ID_ARG = "lineage_id";

    private static final String LOCATION_ID_ARG = "location_id";

    private static final String VARIANT_ARG = "variant";

    private static final int FORCE_JOIN_RADIUS_BLOCKS = 64;

    private static final String ENTITY_TYPE_ARG = "entity_type";

    private static final String COUNT_ARG = "count";

    private HiveDebugCommands() {}

    /**
     * The command tree, grouped by purpose (here, inspect, list, trigger, supply, remove, create, legacy, maintenance,
     * config, diag, debug). Positional inspects live under {@code here}; legacy-queen commands are
     * {@code legacy <list|wake|kill> [all|area|nearest]}.
     */
    public static LiteralArgumentBuilder<CommandSourceStack> create() {
        return Commands.literal("hive")
            .then(here())
            .then(inspect())
            .then(list())
            .then(trigger())
            .then(supply())
            .then(remove())
            .then(create_())
            .then(legacy())
            .then(maintenance())
            .then(config())
            .then(diag())
            .then(debugToggles());
    }

    /**
     * Everything about where you stand. Bare {@code here} runs the full report (including the location and lineage ids,
     * click-copyable); each section can also be run on its own.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> here() {
        return Commands.literal("here")
            .requires(CommandSourceStack::isPlayer)
            .executes(HiveDebugCommands::inspectHere)
            .then(Commands.literal("settlement").executes(HiveDebugCommands::inspectSettlement))
            .then(Commands.literal("queen").executes(HiveDebugCommands::inspectQueen))
            .then(Commands.literal("empress").executes(HiveDebugCommands::inspectEmpress))
            .then(Commands.literal("targeting").executes(HiveDebugCommands::inspectTargeting))
            .then(Commands.literal("hunters").executes(HiveDebugCommands::inspectHunters))
            .then(Commands.literal("ovipositor").executes(HiveDebugCommands::inspectOvipositor))
            .then(Commands.literal("slab").executes(HiveDebugCommands::inspectSlab))
            .then(Commands.literal("maturation").executes(HiveDebugCommands::inspectQueenlessMaturation));
    }

    /** Reads that need an ID. Everything positional lives under {@link #here()} instead. */
    private static LiteralArgumentBuilder<CommandSourceStack> inspect() {
        return Commands.literal("inspect")
            .then(
                Commands.literal("location")
                    .executes(HiveDebugCommands::inspectLocation)
                    .then(
                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestHiveNames)
                            .executes(HiveDebugCommands::inspectLocation)
                    )
            )
            .then(
                Commands.literal("lineage")
                    .executes(HiveDebugCommands::inspectLineageNearest)
                    .then(
                        Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestLineageNames)
                            .executes(HiveDebugCommands::inspectLineageById)
                    )
            )
            .then(
                Commands.literal("variant")
                    .then(
                        Commands.argument(VARIANT_ARG, StringArgumentType.string())
                            .executes(HiveDebugCommands::inspectVariant)
                    )
            )
            .then(
                Commands.literal("kills")
                    .then(
                        Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestLineageNames)
                            .executes(HiveDebugCommands::inspectKillAttribution)
                    )
            );
    }

    private static LiteralArgumentBuilder<CommandSourceStack> list() {
        return Commands.literal("list")
            .then(Commands.literal("lineages").executes(HiveDebugCommands::listLineages))
            .then(Commands.literal("tracked").executes(HiveDebugCommands::listTracked))
            .then(Commands.literal("convoys").executes(HiveDebugCommands::listConvoys))
            .then(Commands.literal("emerging").executes(HiveDebugCommands::listEmerging))
            .then(
                Commands.literal("vents")
                    .executes(HiveDebugCommands::listVents)
                    .then(
                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestHiveNames)
                            .executes(HiveDebugCommands::listVents)
                    )
            );
    }

    /** Commands that make the hive do something now. */
    private static LiteralArgumentBuilder<CommandSourceStack> trigger() {
        return Commands.literal("trigger")
            .then(Commands.literal("emergence_scan").executes(HiveDebugCommands::forceEmergenceScan))
            .then(Commands.literal("reinforcements").executes(HiveDebugCommands::forceDispatchReinforcements))
            .then(
                Commands.literal("party")
                    .requires(CommandSourceStack::isPlayer)
                    .then(Commands.literal("host_hunt").executes(ctx -> forceParty(ctx, "host_hunt")))
                    .then(Commands.literal("biomass_hunting").executes(ctx -> forceParty(ctx, "biomass_hunting")))
                    .then(Commands.literal("surface_spawn").executes(ctx -> forceParty(ctx, "surface_spawn")))
            )
            .then(
                Commands.literal("raid")
                    .requires(CommandSourceStack::isPlayer)
                    .then(
                        Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestLineageNames)
                            .executes(HiveDebugCommands::forceRaidOnSelf)
                    )
            )
            .then(
                Commands.literal("migration")
                    .executes(HiveDebugCommands::forceMigration)
                    .then(
                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestHiveNames)
                            .executes(HiveDebugCommands::forceMigration)
                    )
            )
            .then(
                Commands.literal("grow")
                    .executes(HiveDebugCommands::forceGrowLocation)
                    .then(
                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestHiveNames)
                            .executes(HiveDebugCommands::forceGrowLocation)
                    )
            )
            .then(
                Commands.literal("queenless_advance")
                    .then(
                        Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestLineageNames)
                            .executes(HiveDebugCommands::forceQueenlessAdvance)
                    )
            )
            .then(
                Commands.literal("join_nearby")
                    .requires(CommandSourceStack::isPlayer)
                    .then(Commands.literal("variant").executes(HiveDebugCommands::forceVariantJoinNearby))
                    .then(Commands.literal("shed_check").executes(HiveDebugCommands::forceShedCheckNearby))
                    .then(
                        Commands.literal("lineage")
                            .then(
                                Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                                    .suggests(HiveDebugCommands::suggestLineageNames)
                                    .executes(HiveDebugCommands::forceLineageJoinNearby)
                            )
                    )
            )
            .then(
                Commands.literal("skip")
                    .requires(CommandSourceStack::isPlayer)
                    .then(Commands.literal("hibernation").executes(HiveDebugCommands::hibernationSkip))
                    .then(Commands.literal("settlement").executes(HiveDebugCommands::skipSettlement))
            );
    }

    /** Grants into a hive. Royal and scourge jelly are separate pools with separate caps. */
    private static LiteralArgumentBuilder<CommandSourceStack> supply() {
        return Commands.literal("supply")
            .then(
                Commands.literal("biomass")
                    .then(
                        Commands.argument(COUNT_ARG, IntegerArgumentType.integer())
                            .executes(HiveDebugCommands::addBiomass)
                            .then(
                                Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                                    .suggests(HiveDebugCommands::suggestHiveNames)
                                    .executes(HiveDebugCommands::addBiomass)
                            )
                    )
            )
            .then(
                Commands.literal("jelly")
                    .then(
                        Commands.literal("royal")
                            .then(
                                Commands.argument(COUNT_ARG, IntegerArgumentType.integer())
                                    .executes(ctx -> addJelly(ctx, true))
                                    .then(
                                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                                            .suggests(HiveDebugCommands::suggestHiveNames)
                                            .executes(ctx -> addJelly(ctx, true))
                                    )
                            )
                    )
                    .then(
                        Commands.literal("scourge")
                            .then(
                                Commands.argument(COUNT_ARG, IntegerArgumentType.integer())
                                    .executes(ctx -> addJelly(ctx, false))
                                    .then(
                                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                                            .suggests(HiveDebugCommands::suggestHiveNames)
                                            .executes(ctx -> addJelly(ctx, false))
                                    )
                            )
                    )
            )
            .then(
                Commands.literal("reserve")
                    .then(
                        Commands.argument(ENTITY_TYPE_ARG, ResourceLocationArgument.id())
                            .then(
                                Commands.argument(COUNT_ARG, IntegerArgumentType.integer(1))
                                    .executes(HiveDebugCommands::addReserve)
                                    .then(
                                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                                            .suggests(HiveDebugCommands::suggestHiveNames)
                                            .executes(HiveDebugCommands::addReserve)
                                    )
                            )
                    )
            );
    }

    private static LiteralArgumentBuilder<CommandSourceStack> remove() {
        return Commands.literal("remove")
            .then(
                Commands.literal("location")
                    .then(
                        Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestHiveNames)
                            .executes(HiveDebugCommands::killLocation)
                    )
            )
            .then(
                Commands.literal("parties")
                    .requires(CommandSourceStack::isPlayer)
                    .executes(HiveDebugCommands::clearParties)
            )
            .then(
                // "all" needs the random confirm token below, since it is one word away from removing one location.
                Commands.literal("all")
                    .executes(HiveDebugCommands::wipeAllPrompt)
                    .then(
                        Commands.argument(WIPE_CONFIRM_ARG, StringArgumentType.word())
                            .executes(HiveDebugCommands::wipeAllConfirmed)
                    )
            );
    }

    private static final String WIPE_CONFIRM_ARG = "confirm";

    /** One-shot confirm tokens per player, cleared on use so a repeated chat click can't fire twice. */
    private static final Map<UUID, String> PENDING_WIPE = new HashMap<>();

    /** Stands in for the server console (and command blocks) in {@link #PENDING_WIPE}. */
    private static final UUID CONSOLE_WIPE_ID = new UUID(0L, 0L);

    /** Drops unconfirmed wipe requests when the server stops, so a token never carries into another world. */
    public static void clearPendingWipes() {
        PENDING_WIPE.clear();
    }

    /**
     * Step one of the wipe: never destroys anything. Shows counts of hives, lineages and members, then a clickable
     * confirm with a random token, so the player sees what they will lose first.
     */
    private static int wipeAllPrompt(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var locations = new ArrayList<>(HiveLocationRegistry.INSTANCE.all());
        var lineages = new java.util.HashSet<net.minecraft.resources.ResourceLocation>();
        for (var location : locations) {
            lineages.add(location.lineageFactionId());
        }

        // Count the way the wipe destroys: every loaded alien, not just hive members. Aliens in unloaded chunks are
        // not reached (getAllEntities only covers loaded ones).
        var members = 0;
        for (var level : source.getServer().getAllLevels()) {
            for (var entity : level.getAllEntities()) {
                if (
                    entity instanceof com.alien.common.gameplay.entity.living.alien.Alien
                        || entity instanceof com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor
                        || entity instanceof com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon
                ) {
                    members++;
                }
            }
        }

        // Unpurged legacy data is a reason to run even on an otherwise empty world: it is what blocks new queens
        // from founding ("old echoes").
        var legacyPending = com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData
            .getOrCreate(source.getServer())
            .isSomeAnd(data -> !data.legacyPurged());

        if (locations.isEmpty() && members == 0 && !legacyPending) {
            source.sendSuccess(() -> Component.literal("There are no hives to remove."), false);
            return 0;
        }

        var token = Long.toHexString(java.util.concurrent.ThreadLocalRandom.current().nextLong() & 0xFFFFFFL);
        // The console and command blocks have no entity: they share one fixed id, so they can confirm too.
        var playerId = source.getEntity() == null ? CONSOLE_WIPE_ID : source.getEntity().getUUID();
        if (playerId != null) {
            PENDING_WIPE.put(playerId, token);
        }

        var locationCount = locations.size();
        var lineageCount = lineages.size();
        var memberCount = members;

        source.sendSuccess(
            () -> Component.literal("⚠ THIS REMOVES EVERY HIVE IN THE WORLD ⚠")
                .withStyle(net.minecraft.ChatFormatting.RED, net.minecraft.ChatFormatting.BOLD),
            false
        );
        source.sendSuccess(
            () -> Component.literal(
                "  " + locationCount + " hive(s), " + lineageCount + " lineage(s), "
                    + memberCount + " loaded alien(s) will be destroyed."
            ).withStyle(net.minecraft.ChatFormatting.GRAY),
            false
        );
        source.sendSuccess(
            () -> Component.literal("  Aliens in unloaded chunks are not removed.")
                .withStyle(net.minecraft.ChatFormatting.GRAY),
            false
        );
        source.sendSuccess(
            () -> Component.literal("  This cannot be undone. Back up your save first.")
                .withStyle(net.minecraft.ChatFormatting.GRAY),
            false
        );
        source.sendSuccess(
            () -> Component.literal("[ CONFIRM - DESTROY EVERYTHING ]")
                .withStyle(
                    style -> style.withColor(net.minecraft.ChatFormatting.DARK_RED)
                        .withBold(true)
                        .withClickEvent(
                            new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND,
                                "/avp hive remove all " + token
                            )
                        )
                        .withHoverEvent(
                            new net.minecraft.network.chat.HoverEvent(
                                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                                Component.literal("No further prompt. Everything above is destroyed immediately.")
                            )
                        )
                ),
            false
        );
        source.sendSuccess(
            () -> Component.literal("[ Cancel ]")
                .withStyle(
                    style -> style.withColor(net.minecraft.ChatFormatting.GREEN)
                        .withClickEvent(
                            new net.minecraft.network.chat.ClickEvent(
                                net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND,
                                "/avp hive remove all cancel"
                            )
                        )
                ),
            false
        );
        return 1;
    }

    /**
     * Step two: removes every location, its lineage, every loaded alien and the legacy data. Unlike {@code killAdmin}
     * (one hive dying), members are discarded too, since a reset must leave no homeless xenos.
     */
    private static int wipeAllConfirmed(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var given = StringArgumentType.getString(ctx, WIPE_CONFIRM_ARG);
        // The console and command blocks have no entity: they share one fixed id, so they can confirm too.
        var playerId = source.getEntity() == null ? CONSOLE_WIPE_ID : source.getEntity().getUUID();

        if ("cancel".equalsIgnoreCase(given)) {
            if (playerId != null) {
                PENDING_WIPE.remove(playerId);
            }
            source.sendSuccess(() -> Component.literal("Cancelled. Nothing was removed."), false);
            return 1;
        }

        var expected = playerId == null ? null : PENDING_WIPE.remove(playerId);
        if (expected == null || !expected.equals(given)) {
            // A stale click from an earlier prompt or a guessed token: the count they saw no longer applies.
            source.sendFailure(
                Component.literal("That confirmation has expired. Run /avp hive remove all again to see the count.")
            );
            return 0;
        }

        // Clear the legacy data too, or sleeping legacy queens keep reserving ground and block new founding.
        // Clearing legacyDetected retires every dormant queen at once (isAwaitingLegacyWake checks it first).
        com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData.getOrCreate(source.getServer())
            .ifSome(data -> {
                data.setLegacyDetected(false);
                data.setRecoveryApplied(true);
                // One-way flag so the wipe survives a restart; see LegacyHiveRecoveryData#legacyPurged.
                data.setLegacyPurged(true);
            });

        // Legacy queens already in the world belong to no hive; the world sweep below removes them. This clears the
        // save data so recovery can't mint new ones on the next load.

        var removedLocations = 0;
        for (var location : new ArrayList<>(HiveLocationRegistry.INSTANCE.all())) {
            var serverLevel = source.getServer().getLevel(location.dimension());
            if (serverLevel == null) {
                continue; // an unloaded dimension's hives are untouched; the summary says so
            }
            var faction = Alien.MOD.factions().get(location.lineageFactionId());
            if (faction != null && faction.data() instanceof LineageFactionData lineage) {
                LocationDeathHandler.killAdmin(serverLevel, location, lineage, "remove all debug command");
                removedLocations++;
            }
        }

        // Then sweep every loaded alien, whatever it belongs to, since strays, haulers and parasites on hosts
        // aren't in any member list. Alien covers Xenomorph, Parasite and Ovomorph; Ovipositor and RoyalCocoon are
        // plain Mobs, so they are named explicitly.
        var removedMembers = 0;
        for (var level : source.getServer().getAllLevels()) {
            // Copy first: getAllEntities is an Iterable, and discarding mutates it.
            var present = new ArrayList<net.minecraft.world.entity.Entity>();
            level.getAllEntities().forEach(present::add);
            for (var entity : present) {
                if (
                    entity instanceof com.alien.common.gameplay.entity.living.alien.Alien
                        || entity instanceof com.alien.common.gameplay.entity.living.alien.ovipositor.Ovipositor
                        || entity instanceof com.alien.common.gameplay.entity.living.alien.royal_cocoon.RoyalCocoon
                ) {
                    entity.discard();
                    removedMembers++;
                }
            }
        }

        var locationTotal = removedLocations;
        var memberTotal = removedMembers;
        var remaining = HiveLocationRegistry.INSTANCE.all().size();
        source.sendSuccess(
            () -> Component.literal(
                "Removed " + locationTotal + " hive(s), " + memberTotal + " xenomorph(s)"
                    + "."
                    + (remaining == 0 ? "" : " " + remaining + " remain in unloaded dimensions.")
            ),
            true
        );
        return 1;
    }

    /** Named {@code create_} because {@link #create()} is the tree root; the command word is still "create". */
    private static LiteralArgumentBuilder<CommandSourceStack> create_() {
        return Commands.literal("create")
            .then(
                Commands.literal("lineage")
                    .requires(CommandSourceStack::isPlayer)
                    .executes(ctx -> mintLineageAtPlayer(ctx, AlienVariant.NORMAL))
                    .then(
                        Commands.argument(VARIANT_ARG, StringArgumentType.string())
                            .executes(ctx -> {
                                var variantName = StringArgumentType.getString(ctx, VARIANT_ARG)
                                    .toUpperCase(Locale.ROOT);
                                AlienVariant variant;

                                try {
                                    variant = AlienVariant.valueOf(variantName);
                                } catch (IllegalArgumentException ignored) {
                                    ctx.getSource()
                                        .sendFailure(
                                            Component.literal("Unknown variant: " + variantName)
                                        );
                                    return 0;
                                }

                                return mintLineageAtPlayer(ctx, variant);
                            })
                    )
            )
            .then(
                Commands.literal("location")
                    .requires(CommandSourceStack::isPlayer)
                    .then(
                        Commands.argument(LINEAGE_ID_ARG, ResourceLocationArgument.id())
                            .suggests(HiveDebugCommands::suggestLineageNames)
                            .executes(HiveDebugCommands::mintLocationInLineage)
                    )
            )
            .then(Commands.literal("inhibit_here").executes(HiveDebugCommands::inhibitHere))
            .then(Commands.literal("web_host").executes(HiveDebugCommands::webHost))
            .then(
                Commands.literal("claim_radius")
                    .then(
                        Commands.argument("radius", IntegerArgumentType.integer(0, 32))
                            .executes(HiveDebugCommands::claimRadius)
                            .then(
                                Commands.argument(LOCATION_ID_ARG, ResourceLocationArgument.id())
                                    .suggests(HiveDebugCommands::suggestHiveNames)
                                    .executes(HiveDebugCommands::claimRadius)
                            )
                    )
            );
    }

    /** Legacy queens: list, wake or kill, each over all, area or nearest. */
    private static LiteralArgumentBuilder<CommandSourceStack> legacy() {
        return Commands.literal("legacy")
            .then(Commands.literal("list").executes(HiveDebugCommands::listLegacyQueens))
            .then(Commands.literal("purge").executes(HiveDebugCommands::purgeLegacy))
            .then(
                Commands.literal("wake")
                    .then(Commands.literal("nearest").executes(HiveDebugCommands::wakeNearestLegacyQueen))
                    .then(Commands.literal("all").executes(HiveDebugCommands::wakeAllLegacyQueens))
                    .then(
                        Commands.literal("area")
                            .then(
                                Commands.argument("radius", IntegerArgumentType.integer(1, MAX_LEGACY_AREA_RADIUS))
                                    .executes(HiveDebugCommands::wakeLegacyQueensInArea)
                            )
                    )
            )
            .then(
                Commands.literal("kill")
                    .then(Commands.literal("nearest").executes(HiveDebugCommands::killNearestLegacyQueen))
                    .then(Commands.literal("all").executes(HiveDebugCommands::killAllLegacyQueens))
                    .then(
                        Commands.literal("area")
                            .then(
                                Commands.argument("radius", IntegerArgumentType.integer(1, MAX_LEGACY_AREA_RADIUS))
                                    .executes(HiveDebugCommands::killLegacyQueensInArea)
                            )
                    )
            );
    }

    /** A top-level group, so the command is {@code /avp hive diag ...}, not under {@code config}. */
    private static LiteralArgumentBuilder<CommandSourceStack> diag() {
        return Commands.literal("diag")
            .then(Commands.literal("start").executes(HiveDebugCommands::diagStart))
            .then(Commands.literal("stop").executes(HiveDebugCommands::diagStop))
            // "all" measures the whole server, not just this mod, to show where lag comes from.
            .then(
                Commands.literal("all")
                    .then(Commands.literal("start").executes(HiveDebugCommands::wideDiagStart))
                    .then(Commands.literal("stop").executes(HiveDebugCommands::wideDiagStop))
            )
            // Logs the nearest xenomorph's animation branch every tick.
            .then(Commands.literal("anim").executes(HiveDebugCommands::animDiag));
    }

    /** The hive config in game. {@code set} applies live and saves to the file; fields that need a reload say so. */
    private static LiteralArgumentBuilder<CommandSourceStack> config() {
        return Commands.literal("config")
            .then(
                Commands.literal("list")
                    .executes(ctx -> listConfig(ctx, null))
                    .then(
                        Commands.argument("group", StringArgumentType.greedyString())
                            .executes(ctx -> listConfig(ctx, StringArgumentType.getString(ctx, "group")))
                    )
            )
            .then(
                Commands.literal("get")
                    .then(
                        Commands.argument("field", StringArgumentType.word())
                            .executes(HiveDebugCommands::getConfig)
                    )
            )
            .then(
                Commands.literal("set")
                    .then(
                        Commands.argument("field", StringArgumentType.word())
                            .then(
                                Commands.argument("value", StringArgumentType.greedyString())
                                    .executes(HiveDebugCommands::setConfig)
                            )
                    )
            )
            .then(
                Commands.literal("gui")
                    .requires(CommandSourceStack::isPlayer)
                    .executes(HiveDebugCommands::openConfigGui)
            )
            .then(Commands.literal("reload").executes(HiveDebugCommands::reloadConfig))
            .then(Commands.literal("save").executes(HiveDebugCommands::saveConfig));
    }

    /** Every field, or one group's worth. Values that differ from the default are marked so tuning is visible. */
    private static int listConfig(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        @org.jetbrains.annotations.Nullable String groupFilter
    ) {
        var source = ctx.getSource();
        var config = HiveLocationRegistry.INSTANCE.config();
        var shown = 0;

        for (var group : com.alien.common.gameplay.hive.config.HiveConfigSchema.groups()) {
            if (groupFilter != null && !group.name().equalsIgnoreCase(groupFilter)) {
                continue;
            }
            source.sendSuccess(() -> Component.literal("-- " + group.name()).withStyle(ChatFormatting.GRAY), false);
            for (var field : group.fields()) {
                var value = com.alien.common.gameplay.hive.config.HiveConfigSchema.valueAsString(config, field.name());
                var changed = !value.equals(field.defaultValue());
                source.sendSuccess(
                    () -> Component.literal("  " + field.name() + " = ")
                        .append(
                            Component.literal(value)
                                .withStyle(changed ? ChatFormatting.YELLOW : ChatFormatting.WHITE)
                        )
                        .append(
                            Component.literal(changed ? "  (default " + field.defaultValue() + ")" : "")
                                .withStyle(ChatFormatting.DARK_GRAY)
                        ),
                    false
                );
                shown++;
            }
        }

        if (shown == 0) {
            source.sendFailure(Component.literal("No config group matched '" + groupFilter + "'."));
            return 0;
        }
        return shown;
    }

    private static int getConfig(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var name = StringArgumentType.getString(ctx, "field");
        var field = com.alien.common.gameplay.hive.config.HiveConfigSchema.field(name);
        if (field == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown config field: " + name));
            return 0;
        }
        var value = com.alien.common.gameplay.hive.config.HiveConfigSchema
            .valueAsString(HiveLocationRegistry.INSTANCE.config(), name);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    name + " = " + value + "  (" + field.type().displayName()
                        + ", default " + field.defaultValue() + ", group " + field.group() + ")"
                ),
                false
            );

        // The plain-language description, the same text as the reference file on disk.
        var description = com.alien.common.gameplay.hive.config.HiveConfigDescriptions.of(name);
        if (description != null) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  " + description).withStyle(ChatFormatting.GRAY),
                    false
                );
        }
        return 1;
    }

    /**
     * Applies live and saves. Most fields are read on use; values captured once at creation (a hive's slab band, a
     * convoy's speed, an existing location's claim radius) keep their old value, and the reply says so.
     */
    private static int setConfig(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var name = StringArgumentType.getString(ctx, "field");
        var value = StringArgumentType.getString(ctx, "value");
        var field = com.alien.common.gameplay.hive.config.HiveConfigSchema.field(name);
        if (field == null) {
            ctx.getSource().sendFailure(Component.literal("Unknown config field: " + name));
            return 0;
        }

        try {
            var updated = com.alien.common.gameplay.hive.config.HiveConfigSchema
                .withParsedValue(HiveLocationRegistry.INSTANCE.config(), name, value);
            // Clamped like the settings screen and the file load, so an out-of-range value can't break the hive.
            HiveLocationRegistry.INSTANCE.setConfig(com.alien.common.gameplay.hive.config.HiveConfigFile.clampSetting(updated));
        } catch (RuntimeException exception) {
            ctx.getSource()
                .sendFailure(
                    Component.literal("'" + value + "' is not a valid " + field.type().displayName() + " for " + name)
                );
            return 0;
        }

        var server = ctx.getSource().getServer();
        com.alien.common.gameplay.hive.config.HiveConfigFile.save(server);

        // Echo what was stored, after clamping, not what was typed.
        var stored = com.alien.common.gameplay.hive.config.HiveConfigSchema
            .valueAsString(HiveLocationRegistry.INSTANCE.config(), name);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(name + " = " + stored + (stored.equals(value) ? "" : " (clamped)") + " (saved)")
                    .append(
                        Component.literal(
                            "buildFreeModeEnabled".equals(name)
                                ? "  only hives founded from now on use the new mode; existing hives keep theirs"
                                : name.startsWith("buildFree")
                                    ? "  applies now to every build-free hive"
                                    : "  applies now, except values a hive took when it was founded (its slab band, claim "
                                        + "radius, a convoy's speed)"
                        )
                            .withStyle(ChatFormatting.DARK_GRAY)
                    ),
                true
            );
        return 1;
    }

    /**
     * Watches the nearest xenomorph for 10 seconds and logs its animation decision every tick, to tell a wrong or
     * flip-flopping branch from a correct one that isn't playing.
     */
    private static int animDiag(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var subject = nearestXenomorph(ctx);

        if (subject == null) {
            ctx.getSource().sendFailure(Component.literal("No xenomorph within 32 blocks."));
            return 0;
        }

        com.alien.common.gameplay.hive.diag.AnimationDiag.watch(subject.getUUID(), 200);
        Alien.LOGGER.info(
            "[animdiag] === watching {} ({}) for 200 ticks ===",
            subject.getType().getDescriptionId(),
            subject.getUUID()
        );

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Watching " + subject.getType().getDescriptionId()
                        + " for 10s - see [animdiag] in latest.log."
                ),
                false
            );
        return 1;
    }

    /** Starts the server-wide capture. It costs TPS itself, so the reply says to keep it to 30-60 seconds. */
    private static int wideDiagStart(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        com.alien.common.gameplay.hive.diag.WideDiagProfiler.start(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> net.minecraft.network.chat.Component.literal(
                    "Server-wide diagnostic started - this itself costs some TPS. Let it run through the lag for "
                        + "30-60 seconds, then: /avp hive diag all stop (it stops by itself after "
                        + com.alien.common.gameplay.hive.diag.WideDiagProfiler.MAX_CAPTURE_SECONDS
                        + " seconds and writes the report to the log)"
                ),
                false
            );
        return 1;
    }

    private static int wideDiagStop(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var report = com.alien.common.gameplay.hive.diag.WideDiagProfiler.stop(ctx.getSource().getServer());

        if (report == null) {
            ctx.getSource().sendFailure(Component.literal("No server-wide diagnostic was running."));
            return 0;
        }

        com.alien.common.gameplay.hive.diag.WideDiagProfiler.logReport(report);

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Server-wide diagnostic written to the log - see [widediag] in latest.log."),
                false
            );
        return 1;
    }

    /** Starts the hive diagnostic: start, play until it lags, stop, send the report. */
    private static int diagStart(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        com.alien.common.gameplay.hive.diag.DiagProfiler.start(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> net.minecraft.network.chat.Component.literal(
                    "Hive diagnostic started. Play until it lags, then run: /avp hive diag stop (it stops by itself "
                        + "after " + com.alien.common.gameplay.hive.diag.DiagProfiler.MAX_RUN_MINUTES
                        + " minutes and writes the report file)"
                ),
                false
            );
        return 1;
    }

    /**
     * Stops the diagnostic and offers both a file and a click-to-copy, since many reporters can't find their game
     * directory.
     */
    private static int diagStop(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var report = com.alien.common.gameplay.hive.diag.DiagProfiler.stop(ctx.getSource().getServer());
        if (report == null) {
            ctx.getSource()
                .sendFailure(
                    net.minecraft.network.chat.Component.literal("No diagnostic is running.")
                );
            return 0;
        }

        // Chat packets are size-limited and a long one fails silently, so trim the clipboard copy; the file has it all.
        var clipboard = report.text().length() > CLIPBOARD_LIMIT
            ? report.text().substring(0, CLIPBOARD_LIMIT)
                + "\n\n[trimmed - the full report is in the file named above]"
            : report.text();

        var copy = net.minecraft.network.chat.Component.literal("[Click here to copy the report]")
            .withStyle(
                style -> style
                    .withColor(net.minecraft.ChatFormatting.GREEN)
                    .withClickEvent(
                        new net.minecraft.network.chat.ClickEvent(
                            net.minecraft.network.chat.ClickEvent.Action.COPY_TO_CLIPBOARD,
                            clipboard
                        )
                    )
                    .withHoverEvent(
                        new net.minecraft.network.chat.HoverEvent(
                            net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT,
                            net.minecraft.network.chat.Component.literal("Copies the whole report - paste it to the devs")
                        )
                    )
            );

        ctx.getSource()
            .sendSuccess(
                () -> net.minecraft.network.chat.Component.literal(
                    report.file() == null
                        ? "Hive diagnostic finished (the file could not be written)."
                        : "Hive diagnostic written to: " + report.file()
                ),
                false
            );
        ctx.getSource().sendSuccess(() -> copy, false);
        return 1;
    }

    /** Chat packets are size-limited; the file always has the untrimmed report. */
    private static final int CLIPBOARD_LIMIT = 30000;

    /** Sends the live config to the player; the client opens the screen when it arrives (screens are client-side). */
    private static int openConfigGui(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = ctx.getSource().getPlayer();
        if (player == null) {
            return 0;
        }
        com.alien.Alien.MOD
            .networking()
            .sendToClient(
                player,
                new com.alien.common.network.payload.S2CHiveConfigSnapshotPayload(
                    com.alien.common.gameplay.hive.config.HiveConfigSchema
                        .toTag(HiveLocationRegistry.INSTANCE.config())
                )
            );
        return 1;
    }

    private static int reloadConfig(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        com.alien.common.gameplay.hive.config.HiveConfigFile.load(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Hive config reloaded from disk."), true);
        return 1;
    }

    private static int saveConfig(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        com.alien.common.gameplay.hive.config.HiveConfigFile.save(ctx.getSource().getServer());
        ctx.getSource().sendSuccess(() -> Component.literal("Hive config written to disk."), true);
        return 1;
    }

    private static LiteralArgumentBuilder<CommandSourceStack> maintenance() {
        return Commands.literal("maintenance")
            .then(
                Commands.literal("indexes")
                    .then(Commands.literal("dump").executes(HiveDebugCommands::dumpIndexes))
                    .then(Commands.literal("rebuild").executes(HiveDebugCommands::rebuildIndexes))
            )
            .then(
                Commands.literal("check")
                    .executes(ctx -> {
                        validate(ctx);
                        return forceInvariantCheck(ctx);
                    })
                    .then(Commands.literal("registry").executes(HiveDebugCommands::validate))
                    .then(Commands.literal("invariants").executes(HiveDebugCommands::forceInvariantCheck))
            );
    }

    /** Client-side overlays and log verbosity. Toggles, not actions — kept apart from {@link #trigger()}. */
    private static LiteralArgumentBuilder<CommandSourceStack> debugToggles() {
        return Commands.literal("debug")
            .then(
                Commands.literal("render")
                    .requires(CommandSourceStack::isPlayer)
                    .executes(HiveDebugCommands::toggleRender)
            )
            .then(
                Commands.literal("router")
                    .requires(CommandSourceStack::isPlayer)
                    .executes(HiveDebugCommands::toggleRouter)
            )
            .then(Commands.literal("log_spawns").executes(HiveDebugCommands::toggleDebugSpawns));
    }

    // ------------------------------------------------------------------------------------------------------------
    // Short names: a hive location also answers to its name (no_1_2 for "Hive NO_1_2"), and a lineage to no_1 or any
    // of its hives' names. Lowercase (resource ids allow no capitals). A lineage with no living hive needs its full id.
    // ------------------------------------------------------------------------------------------------------------

    /** A hive location's short name, lowercase ("no_1_2"), or null if it has none yet. */
    private static @org.jetbrains.annotations.Nullable String shortName(HiveLocation location) {
        var faction = Alien.MOD.factions().get(location.id().value());
        var name = faction == null ? null : faction.name();

        if (name == null || name.isBlank()) {
            return null;
        }

        return (name.startsWith("Hive ") ? name.substring("Hive ".length()) : name).toLowerCase(Locale.ROOT);
    }

    /** "no_1_2" -> "no_1": a hive name without its location number is its lineage's short name. */
    private static String lineageShortName(String hiveShortName) {
        var cut = hiveShortName.lastIndexOf('_');
        return cut > 0 ? hiveShortName.substring(0, cut) : hiveShortName;
    }

    /** The hive location named {@code raw}'s path (a bare name parses as minecraft:no_1_2), or null. */
    private static @org.jetbrains.annotations.Nullable HiveLocation locationByShortName(net.minecraft.resources.ResourceLocation raw) {
        var wanted = raw.getPath().toLowerCase(Locale.ROOT);

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (wanted.equals(shortName(location))) {
                return location;
            }
        }

        return null;
    }

    /**
     * The lineage argument as a lineage id: a real id as given, or a lineage short name (no_1) or hive name (no_1_2)
     * resolved to its lineage. Anything unrecognised passes through unchanged.
     */
    private static net.minecraft.resources.ResourceLocation resolveLineageArg(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx
    ) {
        var raw = ResourceLocationArgument.getId(ctx, LINEAGE_ID_ARG);

        if (Alien.MOD.factions().get(raw) != null) {
            return raw;
        }

        var wanted = raw.getPath().toLowerCase(Locale.ROOT);

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            var name = shortName(location);

            if (name != null && (wanted.equals(name) || wanted.equals(lineageShortName(name)))) {
                return location.lineageFactionId();
            }
        }

        return raw;
    }

    /** Tab completion for hive arguments: every hive's short name. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestHiveNames(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        return net.minecraft.commands.SharedSuggestionProvider.suggest(
            HiveLocationRegistry.INSTANCE.all().stream().map(HiveDebugCommands::shortName).filter(java.util.Objects::nonNull).sorted(),
            builder
        );
    }

    /** Tab completion for lineage arguments: every living lineage's short name. */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions> suggestLineageNames(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        com.mojang.brigadier.suggestion.SuggestionsBuilder builder
    ) {
        return net.minecraft.commands.SharedSuggestionProvider.suggest(
            HiveLocationRegistry.INSTANCE.all()
                .stream()
                .map(HiveDebugCommands::shortName)
                .filter(java.util.Objects::nonNull)
                .map(HiveDebugCommands::lineageShortName)
                .distinct()
                .sorted(),
            builder
        );
    }

    /**
     * The optional location argument (always last, since ids are long), or the location under the player's feet when it
     * is omitted. Short hive names work too.
     */
    private static @org.jetbrains.annotations.Nullable HiveLocation resolveLocationArgOrHere(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx
    ) {
        net.minecraft.resources.ResourceLocation locationId = null;
        try {
            locationId = ResourceLocationArgument.getId(ctx, LOCATION_ID_ARG);
        } catch (IllegalArgumentException ignored) {
            // Not matched: Brigadier's signal that the optional argument was omitted.
        }

        if (locationId != null) {
            var byId = HiveLocationRegistry.INSTANCE.get(HiveLocationId.of(locationId));

            // A short hive name works too (no_1_2).
            if (byId == null) {
                byId = locationByShortName(locationId);
            }

            if (byId == null) {
                ctx.getSource().sendFailure(Component.literal("No hive location with id " + locationId));
            }
            return byId;
        }

        var player = ctx.getSource().getPlayer();
        if (player == null) {
            ctx.getSource().sendFailure(Component.literal("No location id given, and the console is not standing anywhere."));
            return null;
        }

        var here = HiveLocationRegistry.INSTANCE.getByChunk(player.level().dimension(), player.chunkPosition());
        if (here == null || !here.isAlive()) {
            ctx.getSource()
                .sendFailure(Component.literal("You are not standing in a hive claim - give a location id instead."));
            return null;
        }
        return here;
    }

    /**
     * Runs every {@code here} section in order: where you are, who is here, what they are doing. A section that finds
     * nothing says so.
     */
    private static int inspectHere(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            return 0;
        }

        var pos = player.blockPosition();
        source.sendSuccess(
            () -> Component.literal("=== HIVE REPORT @ ")
                .append(copyableId(pos.getX() + " " + pos.getY() + " " + pos.getZ()))
                .append(Component.literal(" in " + player.level().dimension().location() + " ===")),
            false
        );

        section(ctx, "SETTLEMENT", HiveDebugCommands::inspectSettlement);
        section(ctx, "QUEEN", HiveDebugCommands::inspectQueen);
        section(ctx, "EMPRESS", HiveDebugCommands::inspectEmpress);
        section(ctx, "OVIPOSITOR", HiveDebugCommands::inspectOvipositor);
        section(ctx, "QUEENLESS MATURATION", HiveDebugCommands::inspectQueenlessMaturation);
        section(ctx, "TARGETING", HiveDebugCommands::inspectTargeting);
        section(ctx, "HUNTERS", HiveDebugCommands::inspectHunters);
        section(ctx, "SLAB", HiveDebugCommands::inspectSlab);

        return 1;
    }

    /**
     * Runs one report section under its own heading. Exceptions are caught because the handlers were written as
     * standalone commands that assume a subject exists; one missing subject must not abort the rest.
     */
    private static void section(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        String heading,
        java.util.function.ToIntFunction<com.mojang.brigadier.context.CommandContext<CommandSourceStack>> body
    ) {
        ctx.getSource()
            .sendSuccess(() -> Component.literal("-- " + heading).withStyle(ChatFormatting.GRAY), false);
        try {
            body.applyAsInt(ctx);
        } catch (Exception exception) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("   (unavailable here)").withStyle(ChatFormatting.DARK_GRAY),
                    false
                );
        }
    }

    /** Mirrors {@link #addBiomass}, including clamping at zero so a negative amount drains rather than underflows. */
    private static int addJelly(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        boolean royal
    ) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();
        var amount = IntegerArgumentType.getInteger(ctx, COUNT_ARG);

        var pool = royal ? "Royal" : "Scourge";
        if (royal) {
            location.setRoyalJelly(Math.max(0, location.royalJelly() + amount));
        } else {
            location.setScourgeJelly(Math.max(0, location.scourgeJelly() + amount));
        }

        var now = royal ? location.royalJelly() : location.scourgeJelly();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(pool + " jelly for " + locationId + " is now " + now + "."),
                true
            );
        return now;
    }

    /** Where this worker has been sent to collect an egg, or none. */
    private static String haulTargetOf(com.alien.common.gameplay.entity.living.alien.Alien alien) {
        if (!(alien instanceof com.alien.common.gameplay.entity.living.alien.EggCarrier carrier)) {
            return "n/a";
        }
        var egg = carrier.getEggPickupManager().getTargetOvomorphOrNull();
        return egg == null ? "none" : egg.blockPosition().toShortString();
    }

    /**
     * Dumps what each nearby xenomorph is doing about host hunting: party membership, whether the party exists, whether
     * it sees a quarry, and whether an attack target is blocking the capture goal.
     */
    private static int inspectHunters(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }
        var box = player.getBoundingBox().inflate(48.0);
        var aliens = player.level()
            .getEntitiesOfClass(
                com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph.class,
                box
            );
        if (aliens.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No xenomorphs within 48 blocks."), false);
            return 1;
        }
        for (var alien : aliens) {
            var membership = alien.partyMembership();
            var onHunt = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostHuntDuty
                .isOnHostHunt(alien);
            var quarry = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.host.HostSensors
                .findCaptureTarget(alien);
            var target = alien.getTarget();
            var carrying = com.alien.common.gameplay.hive.party.HostCaptureTask.isCarryingHost(alien);
            var line = alien.getType().getDescription().getString()
                + " @" + alien.blockPosition().toShortString()
                + " | party=" + (membership == null ? "NONE" : "yes")
                + " onHunt=" + onHunt
                + " quarry=" + (quarry == null ? "none" : quarry.getType().getDescription().getString())
                + " attackTarget=" + (target == null ? "none" : target.getType().getDescription().getString())
                + " carrying=" + carrying
                // The errand too, so a worker sent to fetch a distant egg doesn't look idle.
                + " haulingEggAt=" + haulTargetOf(alien);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return 1;
    }

    /** Drops every active party for the hive you stand in, so a new one can be dispatched straight away. */
    private static int clearParties(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }
        var chunk = new ChunkPos(player.blockPosition());
        var dimension = player.level().dimension();
        HiveLocation target = null;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (
                location.isAlive()
                    && location.dimension().equals(dimension)
                    && location.claimedChunks().contains(chunk)
            ) {
                target = location;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("Stand inside a hive claim."));
            return 0;
        }
        var cleared = target.parties().size();
        // Strip membership from this hive's loaded party members first, or they linger as orphans whose party no
        // longer exists. Only this hive's: a neighbouring hive's parties are left alone.
        var memberBox = player.getBoundingBox().inflate(256.0);
        for (
            var alien : player.level()
                .getEntitiesOfClass(
                    com.alien.common.gameplay.entity.living.alien.Alien.class,
                    memberBox
                )
        ) {
            var membership = alien.partyMembership();
            if (membership != null && target.id().equals(membership.sourceLocationId())) {
                alien.clearPartyMembership();
            }
        }
        target.parties().clear();
        source.sendSuccess(
            () -> Component.literal("Cleared " + cleared + " active part(y/ies). You can dispatch again now."),
            true
        );
        return 1;
    }

    /**
     * Force-dispatches a party from the hive you stand in, reporting which gate blocked it when nothing spawns (the
     * dispatchers are otherwise silent about refusals).
     */
    private static int forceParty(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        String partyType
    ) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }
        if (!(player.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            source.sendFailure(Component.literal("Server level only."));
            return 0;
        }
        var chunk = new ChunkPos(player.blockPosition());
        var dimension = player.level().dimension();
        HiveLocation target = null;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (
                location.isAlive()
                    && location.dimension().equals(dimension)
                    && location.claimedChunks().contains(chunk)
            ) {
                target = location;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("Stand inside a hive claim to dispatch one of its parties."));
            return 0;
        }

        var config = HiveLocationRegistry.INSTANCE.config();
        var server = source.getServer();

        // Report the common gates first. Host hunts need a surface vent; biomass and attack also take a frontier one.
        var vents = "host_hunt".equals(partyType)
            ? com.alien.common.gameplay.hive.party.PartyVentUtil.findSurfaceVents(level, target)
            : com.alien.common.gameplay.hive.party.PartyVentUtil.findPartyVents(level, target);
        if (!"surface_spawn".equals(partyType) && vents.isEmpty()) {
            source.sendFailure(
                Component.literal(
                    "This hive has no near-surface vent, so it cannot dispatch that party. Surface-spawn parties "
                        + "seed those vents - run /avp hive trigger party surface_spawn first."
                )
            );
            return 0;
        }
        if (
            "host_hunt".equals(partyType)
                && com.alien.common.gameplay.hive.structure.HostChamberSlots.firstFreeSpot(level, target) == null
        ) {
            source.sendFailure(
                Component.literal(
                    "No free host-chamber spot: the hive will not hunt hosts it has nowhere to put."
                )
            );
            return 0;
        }

        // Name the exact gate that blocked it.
        for (var party : target.parties()) {
            boolean sameType = switch (partyType) {
                case "host_hunt" -> party instanceof com.alien.common.gameplay.hive.party.HiveParty.HostHunt;
                case "biomass_hunting" ->
                    party instanceof com.alien.common.gameplay.hive.party.HiveParty.BiomassHunting;
                case "surface_spawn" ->
                    party instanceof com.alien.common.gameplay.hive.party.HiveParty.SurfaceSpawn;
                default -> false;
            };
            if (sameType) {
                source.sendFailure(
                    Component.literal(
                        "A " + partyType + " party is ALREADY active (one at a time). Run "
                            + "/avp hive remove parties to drop it, then dispatch again."
                    )
                );
                return 0;
            }
        }

        // Host hunts are drones only: no drones in reserve means nothing to send.
        if ("host_hunt".equals(partyType)) {
            var hasDrones = false;
            for (var type : target.localReserves().getAvailableEntityTypes()) {
                if (type.is(com.alien.common.registry.tag.AlienEntityTypeTags.DRONES)) {
                    hasDrones = true;
                    break;
                }
            }
            if (!hasDrones) {
                source.sendFailure(
                    Component.literal(
                        "No DRONES in the reserve pool - host hunts are drones only. Let the hive grow some, or use "
                            + "/avp hive supply reserve."
                    )
                );
                return 0;
            }
        }

        var before = target.parties().size();
        switch (partyType) {
            // Each forced dispatch clears its party's 3-day cooldown first, or the timer silently eats it.
            case "host_hunt" -> {
                target.setLastHostHuntPartyTick(0L);
                com.alien.common.gameplay.hive.party.HostHuntPartyDispatch.tryRun(server, target, config);
            }
            case "biomass_hunting" -> {
                target.setLastBiomassPartyTick(0L);
                com.alien.common.gameplay.hive.party.BiomassHuntingPartyDispatch.tryRun(server, target, config);
            }
            case "surface_spawn" -> {
                target.setLastSurfacePartyTick(0L);
                com.alien.common.gameplay.hive.party.SurfacePartyDispatch.tryRun(server, target, config);
            }
            default -> {
                source.sendFailure(Component.literal("Unknown party type: " + partyType));
                return 0;
            }
        }

        if (target.parties().size() > before) {
            var dispatched = target; // effectively-final copy for the lambda
            source.sendSuccess(
                () -> Component.literal("Dispatched a " + partyType + " party for " + dispatched.id() + "."),
                true
            );
            return 1;
        }
        source.sendFailure(
            Component.literal(
                "Dispatch refused. Most likely: a party of that type is already active, or the reserves are empty "
                    + "(check /avp hive inspect location)."
            )
        );
        return 0;
    }

    private static int webHost(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }
        if (!(player.level() instanceof net.minecraft.server.level.ServerLevel level)) {
            source.sendFailure(Component.literal("Server level only."));
            return 0;
        }
        var chunk = new ChunkPos(player.blockPosition());
        var dimension = player.level().dimension();
        HiveLocation target = null;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (
                location.isAlive()
                    && location.dimension().equals(dimension)
                    && location.claimedChunks().contains(chunk)
            ) {
                target = location;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("No hive location claims this chunk."));
            return 0;
        }
        var spot = com.alien.common.gameplay.hive.structure.HostChamberSlots.firstFreeSpot(level, target);
        if (spot == null) {
            source.sendFailure(Component.literal("No free host-chamber web spot (is a host chamber built and loaded near you?)."));
            return 0;
        }
        var villager = net.minecraft.world.entity.EntityType.VILLAGER.create(level);
        if (villager == null) {
            source.sendFailure(Component.literal("Failed to create test villager."));
            return 0;
        }
        com.alien.common.gameplay.hive.structure.HostParking.embed(level, villager, spot.pos(), spot.facing());
        com.alien.common.gameplay.hive.party.HostCaptureTask.webInPlace(level, target, spot.pos());
        level.addFreshEntity(villager);
        final var placed = spot;
        source.sendSuccess(() -> Component.literal("Webbed a test villager at " + placed.pos() + " facing " + placed.facing() + "."), true);
        return 1;
    }

    /** Upper bound on the area commands' radius. */
    private static final int MAX_LEGACY_AREA_RADIUS = 512;

    /**
     * The nearest loaded legacy queen to the player, or null. {@code dormantOnly} is for waking; killing also reaches a
     * legacy queen who is already awake.
     */
    private static com.alien.common.gameplay.entity.living.alien.xenomorph.queen.@org.jetbrains.annotations.Nullable Queen nearestLegacyQueen(
        net.minecraft.server.level.ServerLevel level,
        net.minecraft.world.entity.player.Player player,
        boolean dormantOnly
    ) {
        var candidates = dormantOnly
            ? com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
                .dormantLegacyQueensIn(level, level.getWorldBorder().getCollisionShape().bounds())
            : com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
                .legacyQueensIn(level, level.getWorldBorder().getCollisionShape().bounds());

        com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen nearest = null;
        var nearestDistanceSqr = Double.MAX_VALUE;

        for (var queen : candidates) {
            var distanceSqr = queen.distanceToSqr(player);
            if (distanceSqr < nearestDistanceSqr) {
                nearestDistanceSqr = distanceSqr;
                nearest = queen;
            }
        }
        return nearest;
    }

    /** The player-centred cube the area commands act on. */
    private static net.minecraft.world.phys.AABB legacyAreaBox(
        net.minecraft.world.entity.player.Player player,
        int radius
    ) {
        return new net.minecraft.world.phys.AABB(player.blockPosition()).inflate(radius);
    }

    /**
     * Wakes the nearest hibernating legacy queen. Only loaded queens can be found, so nearest and area report when they
     * find nobody; only the server-wide commands set the persisted flag that catches sleepers as they load.
     */
    private static int wakeNearestLegacyQueen(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }

        var nearest = nearestLegacyQueen(source.getLevel(), player, true);
        if (nearest == null) {
            source.sendFailure(
                Component.literal("No hibernating legacy queen is loaded in this dimension. Travel to her chunks first.")
            );
            return 0;
        }

        if (!com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.awakenLegacyQueen(nearest)) {
            source.sendFailure(Component.literal("Found a dormant queen but recovery refused to wake her."));
            return 0;
        }

        final var woken = nearest;
        final var blocks = (int) Math.sqrt(woken.distanceToSqr(player));
        source.sendSuccess(
            () -> Component
                .literal("Woke legacy queen " + woken.getUUID() + " (" + blocks + " blocks away) at " + woken.blockPosition() + ".")
                .withStyle(ChatFormatting.GREEN),
            true
        );
        return 1;
    }

    /** Kill the single nearest legacy queen, asleep or already woken. */
    private static int killNearestLegacyQueen(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }

        var nearest = nearestLegacyQueen(source.getLevel(), player, false);
        if (nearest == null) {
            source.sendFailure(Component.literal("No legacy queen is loaded in this dimension."));
            return 0;
        }

        final var target = nearest;
        final var at = target.blockPosition();
        final var blocks = (int) Math.sqrt(target.distanceToSqr(player));
        if (!com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.killLegacyQueen(target)) {
            source.sendFailure(Component.literal("Found a queen but recovery does not consider her legacy."));
            return 0;
        }

        source.sendSuccess(
            () -> Component
                .literal("Killed legacy queen (" + blocks + " blocks away) at " + at + ".")
                .withStyle(ChatFormatting.YELLOW),
            true
        );
        return 1;
    }

    private static int wakeLegacyQueensInArea(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }

        var radius = IntegerArgumentType.getInteger(ctx, "radius");
        var woken = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
            .awakenLegacyQueensIn(source.getLevel(), legacyAreaBox(player, radius));

        source.sendSuccess(
            () -> Component
                .literal("Woke " + woken + " legacy queen(s) within " + radius + " blocks.")
                .withStyle(woken > 0 ? ChatFormatting.GREEN : ChatFormatting.GRAY),
            true
        );
        return woken;
    }

    private static int killLegacyQueensInArea(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }

        var radius = IntegerArgumentType.getInteger(ctx, "radius");
        var killed = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
            .killLegacyQueensIn(source.getLevel(), legacyAreaBox(player, radius));

        source.sendSuccess(
            () -> Component
                .literal("Killed " + killed + " legacy queen(s) within " + radius + " blocks.")
                .withStyle(killed > 0 ? ChatFormatting.YELLOW : ChatFormatting.GRAY),
            true
        );
        return killed;
    }

    /**
     * Wakes every legacy queen and sets the persisted flag so sleepers in unloaded chunks wake as they load
     * ({@code wakeAllLegacyQueens} in the recovery data).
     */
    private static int wakeAllLegacyQueens(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var woken = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.awakenLegacyQueens(source.getServer());
        source.sendSuccess(
            () -> Component
                .literal(
                    "Woke " + woken + " loaded legacy queen(s). Any still in unloaded chunks will wake as they load."
                )
                .withStyle(ChatFormatting.GREEN),
            true
        );
        return 1;
    }

    /**
     * Culls every legacy queen and sets the persisted kill flag so sleepers in unloaded chunks are discarded as they
     * load. Irreversible.
     */
    private static int killAllLegacyQueens(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var killed = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.killLegacyQueens(source.getServer());
        source.sendSuccess(
            () -> Component
                .literal(
                    "Killed " + killed + " loaded legacy queen(s). Any still in unloaded chunks will be culled as they load."
                )
                .withStyle(ChatFormatting.YELLOW),
            true
        );
        return 1;
    }

    /**
     * Retires this world's legacy data without touching anything else: removes the sleepers and sets the purge flag,
     * leaving hives founded since. Both halves are needed, since recovery re-detects on every load while
     * {@code hive_data.dat} exists.
     */
    private static int purgeLegacy(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var sleepers = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
            .loadedDormantLegacyQueens(source.getServer());
        for (var sleeper : sleepers) {
            sleeper.discard();
        }
        var removed = sleepers.size();

        com.alien.common.gameplay.hive.migration.LegacyHiveRecoveryData.getOrCreate(source.getServer())
            .ifSome(data -> {
                data.setLegacyDetected(false);
                data.setRecoveryApplied(true);
                data.setLegacyPurged(true);
            });

        source.sendSuccess(
            () -> Component.literal(
                "Legacy data purged. " + removed + " sleeping legacy queen(s) removed."
                    + " Old hive data on disk will no longer be recovered, and this survives a restart."
            ),
            true
        );
        return 1;
    }

    /** Who is still asleep and where, so the nearest-queen command can be aimed. */
    private static int listLegacyQueens(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var dormant = com.alien.common.gameplay.hive.migration.LegacyHiveRecovery
            .loadedDormantLegacyQueens(source.getServer());

        if (dormant.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No hibernating legacy queens are currently loaded."), false);
            return 0;
        }

        source.sendSuccess(
            () -> Component.literal("Hibernating legacy queens loaded: " + dormant.size()).withStyle(ChatFormatting.GOLD),
            false
        );
        for (var queen : dormant) {
            source.sendSuccess(
                () -> Component.literal(
                    "  " + queen.getUUID() + " in " + queen.level().dimension().location() + " at " + queen.blockPosition()
                ),
                false
            );
        }
        return dormant.size();
    }

    /**
     * Toggles the {@code inhibited} flag on the hive location claiming the player's chunk. An inhibited location runs
     * no autonomy (claims, biomass, spawning, contests).
     */
    private static int inhibitHere(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.literal("Must be run by a player."));
            return 0;
        }
        var chunk = new ChunkPos(player.blockPosition());
        var dimension = player.level().dimension();
        HiveLocation target = null;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (
                location.isAlive()
                    && location.dimension().equals(dimension)
                    && location.claimedChunks().contains(chunk)
            ) {
                target = location;
                break;
            }
        }
        if (target == null) {
            source.sendFailure(Component.literal("No hive location claims this chunk."));
            return 0;
        }
        var now = !target.isInhibited();
        target.setInhibited(now);
        final var resolved = target;
        source.sendSuccess(() -> Component.literal("Location " + resolved.id() + " inhibited = " + now), true);
        return 1;
    }

    private static int listLineages(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var ids = Alien.MOD.factions()
            .getAllIds()
            .stream()
            .filter(LineageIds::isLineageId)
            .toList();

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Lineages (" + ids.size() + "):"),
                false
            );

        for (var id : ids) {
            var faction = Alien.MOD.factions().get(id);
            if (!(faction != null && faction.data() instanceof LineageFactionData lineage)) {
                ctx.getSource()
                    .sendSuccess(
                        () -> Component.literal("  ").append(copyableId(id.toString())).append(Component.literal(" [missing data]")),
                        false
                    );
                continue;
            }

            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  ")
                        .append(copyableId(id.toString()))
                        .append(
                            Component.literal(
                                " variant=" + lineage.variant()
                                    + " dim=" + lineage.dimension().location()
                                    + " locations=" + lineage.locationsById().size()
                                    + " empress=" + (lineage.empressId() == null ? "none" : lineage.empressId().toString())
                                    + (lineage.pendingEmpressSeatId() == null
                                        ? ""
                                        : " (ELECTED, awaiting molt at " + lineage.pendingEmpressSeatId() + ")")
                                    + (lineage.empressCooldownUntilTick() <= ctx.getSource().getServer().overworld().getGameTime()
                                        ? ""
                                        : " (crowning locked for "
                                            + ((lineage.empressCooldownUntilTick()
                                                - ctx.getSource().getServer().overworld().getGameTime()) / 24000L)
                                            + " more MC days)")
                            )
                        ),
                    false
                );

            // List each location id (click to copy) for use with the inspect and remove commands.
            for (var locId : lineage.locationsById().keySet()) {
                ctx.getSource()
                    .sendSuccess(
                        () -> Component.literal("      location: ").append(copyableId(locId.value().toString())),
                        false
                    );
            }
        }

        return ids.size();
    }

    private static int listTracked(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var source = ctx.getSource();
        var now = source.getLevel().getGameTime();

        TrackedQueenRegistry.getOrCreate(source.getServer()).ifSome(registry -> {
            var entries = registry.entries();

            source.sendSuccess(() -> Component.literal("Tracked queens (" + entries.size() + "):"), false);

            for (var e : entries.entrySet()) {
                var id = e.getKey();
                var entry = e.getValue();
                var ageSeconds = Math.max(0, (now - entry.lastSeenGameTime()) / 20);

                source.sendSuccess(
                    () -> Component.literal("  ")
                        .append(copyableId(id.toString()))
                        .append(
                            Component.literal(
                                " " + entry.name()
                                    + " dim=" + entry.dimension().location()
                                    + " pos=" + entry.pos().getX() + "," + entry.pos().getY() + "," + entry.pos().getZ()
                                    + " seen " + ageSeconds + "s ago"
                            )
                        ),
                    false
                );
            }
        });

        return 1;
    }

    private static int dumpIndexes(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "HiveLocationRegistry: locations=" + HiveLocationRegistry.INSTANCE.locationCount()
                        + " lineages=" + HiveLocationRegistry.INSTANCE.lineageCount()
                ),
                false
            );

        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "  " + location.id() + " @ " + location.centerPos()
                            + " in " + location.dimension().location()
                            + " chunks=" + location.claimedChunks().size()
                            + " biomass=" + location.biomass()
                    ),
                    false
                );
        }

        return HiveLocationRegistry.INSTANCE.locationCount();
    }

    private static int inspectLocation(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Location " + location.id()),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  lineage=" + location.lineageFactionId()),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  dimension=" + location.dimension().location()),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  centerPos=" + location.centerPos()),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  slab=Y " + location.hiveFloorY() + ".." + location.hiveCeilingY()
                        + ", vents=" + location.ventManager().ventCount()
                        + ", reproductive=" + location.reproductiveEstablished()
                        + ", loadedMembers=" + location.loadedMembersByType().values().stream().mapToInt(java.util.Set::size).sum()
                ),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  founderId=" + location.founderId()),
                false
            );
        var config = HiveLocationRegistry.INSTANCE.config();
        var nextCost = BiomassIncome.claimCost(location, config);
        var biomassCap = BiomassIncome.biomassCap(location, config);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  age=" + location.ageInTicks() + " ticks, biomass=" + location.biomass()
                        + "/" + biomassCap + " (next claim costs " + nextCost + ")"
                        + ", peakXeno=" + location.peakXenomorphCount()
                        + ", lastGrowthTick=" + location.lastGrowthTick()
                        + ", buildFree=" + location.isBuildFree()
                ),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  claimedChunks=" + location.claimedChunks().size()
                        + ", decoratedChunks=" + location.decoratedChunks().size()
                        + ", reserves total=" + location.localReserves().getReliableCount()
                ),
                false
            );

        var leaderId = location.leadership().getLeaderIdOrNull();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  leader=" + (leaderId == null ? "none" : leaderId.toString())),
                false
            );

        var loadedHere = location.loadedMembersByType()
            .values()
            .stream()
            .mapToInt(java.util.Set::size)
            .sum();
        var bossBar = location.bossBar();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  loadedHere=" + loadedHere
                        + ", bossBar=" + (bossBar == null
                            ? "(uninitialized)"
                            : "angry=" + bossBar.isAngry() + " evacuating=" + bossBar.isEvacuating())
                        + ", evacuatingTicksLeft=" + location.evacuatingRemainingTicks()
                        + ", combatRespiteTicksLeft=" + location.combatRespiteRemainingTicks()
                        + ", combatKillsSinceLastRespite=" + location.combatKillsSinceLastRespite()
                ),
                false
            );

        if (!location.loadedMembersByType().isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("  loaded members by type:"), false);
            for (var entry : location.loadedMembersByType().entrySet()) {
                var typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entry.getKey());
                ctx.getSource()
                    .sendSuccess(() -> Component.literal("    " + typeId + " = " + entry.getValue().size()), false);
                for (var uuid : entry.getValue()) {
                    ctx.getSource().sendSuccess(() -> Component.literal("      " + uuid), false);
                }
            }
        }

        // Location faction (per-tick death key) + no-contact safety net status.
        var locationFaction = Alien.MOD.factions().get(location.id().value());
        var locationMemberCount = locationFaction != null ? locationFaction.membership().getMembers().size() : 0;
        var serverLevel = ctx.getSource().getServer().getLevel(location.dimension());
        var chunksLoaded = 0;
        if (serverLevel != null) {
            for (var chunk : location.claimedChunks()) {
                if (serverLevel.getChunkSource().hasChunk(chunk.x, chunk.z)) {
                    chunksLoaded++;
                }
            }
        }
        final var finalChunksLoaded = chunksLoaded;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  location-faction members=" + locationMemberCount
                        + ", noContactTicksAccrued=" + location.noContactTicksAccrued()
                        + "/" + HiveLocationRegistry.INSTANCE.config().locationMaxNoContactTicks()
                        + ", chunksLoaded=" + finalChunksLoaded + "/" + location.claimedChunks().size()
                ),
                false
            );

        // Economy snapshot: resources + population vs cap + per-caste counts.
        var econConfig = HiveLocationRegistry.INSTANCE.config();
        var totalPop = com.alien.common.gameplay.hive.economy.CastePopulation.totalTrackedPopulation(location);
        var popCap = econConfig.populationPerChunk() * location.claimedChunks().size();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  resources: biomass=" + location.biomass()
                        + ", royalJelly=" + location.royalJelly() + "/"
                        + com.alien.common.gameplay.hive.economy.JellyProduction.royalJellyCap(location)
                        + ", scourgeJelly=" + location.scourgeJelly() + "/"
                        + com.alien.common.gameplay.hive.economy.JellyProduction.scourgeJellyCap(location)
                ),
                false
            );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("  population=" + totalPop + "/" + popCap),
                false
            );

        var castePop = com.alien.common.gameplay.hive.economy.CastePopulation.popByCaste(location);

        // The second cap, often why a hive stops growing: HiveBalanceTask's member cap counts working adults only
        // (queens, military, founding retinue and carve crew excluded). Either cap can halt production, so print both.
        var workers = com.alien.common.gameplay.hive.economy.HiveBalanceTask.workingAdults(location, castePop);
        var workerCap = com.alien.common.gameplay.hive.economy.HiveBalanceTask.memberCapFor(location);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "  workers=" + workers + "/" + workerCap
                        + (workers >= workerCap ? "  (AT WORKER CAP - no more will be bought)" : "")
                ),
                false
            );

        ctx.getSource().sendSuccess(() -> Component.literal("  per-caste:"), false);
        for (var entry : castePop.entrySet()) {
            if (entry.getValue() > 0) {
                ctx.getSource()
                    .sendSuccess(
                        () -> Component.literal("    " + entry.getKey().location() + " = " + entry.getValue()),
                        false
                    );
            }
        }

        // The lineage's BLib membership, to compare with what's routed here. A UUID in the lineage but not loaded here
        // means it isn't loaded, or its chunk isn't owned by this location.
        var lineageFaction = Alien.MOD.factions().get(location.lineageFactionId());
        if (lineageFaction != null) {
            var lineageMembers = lineageFaction.membership().getMembers();
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  lineage membership total=" + lineageMembers.size()),
                    false
                );
            for (var member : lineageMembers) {
                if (member instanceof FactionMember.Entity entityMember) {
                    ctx.getSource()
                        .sendSuccess(() -> Component.literal("    " + entityMember.uuid()), false);
                }
            }
        }

        var reservesByType = location.localReserves().underlying().getBackingMap();
        if (!reservesByType.isEmpty()) {
            ctx.getSource()
                .sendSuccess(() -> Component.literal("  reserves breakdown:"), false);
            for (var entry : reservesByType.entrySet()) {
                var typeId = BuiltInRegistries.ENTITY_TYPE.getKey(entry.getKey());
                ctx.getSource()
                    .sendSuccess(() -> Component.literal("    " + typeId + " = " + entry.getValue()), false);
            }
        }
        var identityReserves = location.localReserves().identity();
        if (identityReserves.getCount() > 0) {
            ctx.getSource()
                .sendSuccess(() -> Component.literal("  identity reserves breakdown:"), false);
            for (var type : identityReserves.getAvailableEntityTypes()) {
                var typeId = BuiltInRegistries.ENTITY_TYPE.getKey(type);
                var count = identityReserves.getCount(type);
                ctx.getSource()
                    .sendSuccess(() -> Component.literal("    " + typeId + " = " + count), false);
            }
        }

        return 1;
    }

    private static int addReserve(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();
        var entityTypeId = ResourceLocationArgument.getId(ctx, ENTITY_TYPE_ARG);
        var count = IntegerArgumentType.getInteger(ctx, COUNT_ARG);

        if (!BuiltInRegistries.ENTITY_TYPE.containsKey(entityTypeId)) {
            ctx.getSource().sendFailure(Component.literal("No entity type with id " + entityTypeId));
            return 0;
        }

        var entityType = BuiltInRegistries.ENTITY_TYPE.get(entityTypeId);
        if (!location.localReserves().tryAdd(entityType, count)) {
            ctx.getSource()
                .sendFailure(
                    Component.literal(
                        "Reserve add rejected: " + entityTypeId + " does not match " + locationId + "'s variant"
                    )
                );
            return 0;
        }

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Added " + count + " of " + entityTypeId + " to " + locationId
                ),
                true
            );
        return count;
    }

    private static int mintLineageAtPlayer(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        AlienVariant variant
    ) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        // A new hive's centre chunk must be free: claiming another hive's chunk put it in both hives' sets.
        if (refuseOwnedChunk(ctx, level, new ChunkPos(player.blockPosition()))) {
            return 0;
        }

        var variantFaction = VariantFactionRegistry.getOrCreate(variant);

        var lineageId = LineageIds.create();
        var lineageFaction = Alien.MOD.factions().getOrCreate(lineageId, AlienFactionDataTypes.LINEAGE);
        var lineageData = lineageFaction.data();

        if (lineageData == null) {
            ctx.getSource().sendFailure(Component.literal("Lineage data was null after creation."));
            return 0;
        }

        FactionAesthetics.applyDefaults(lineageFaction, variant, FactionAesthetics.Tier.LINEAGE);
        lineageData.setFactionId(lineageId);

        var variantData = variantFaction.data();
        var lineageNumber = variantData != null ? variantData.allocateLineageNumber() : 0L;
        lineageData.setLineageNumber(lineageNumber);
        lineageFaction.setName(FactionNaming.forLineage(variant, lineageNumber));

        lineageData.setVariant(variant);
        lineageData.setParentVariantFactionId(variantFaction.id());
        lineageData.setDimension(level.dimension());
        lineageData.setFounderId(player.getUUID());

        // Mint the location at the player's chunk centre.
        var locationId = HiveLocationIds.create();
        var centerChunk = new ChunkPos(player.blockPosition());
        // Never above the ground, even from a flying player; see HiveGroundRule.
        var centerPos = com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.neverAboveGround(
            level,
            centerChunk.getMiddleBlockPosition(player.blockPosition().getY()),
            "debug command hive"
        );
        var location = new HiveLocation(locationId, lineageId, level.dimension(), centerPos, player.getUUID());

        lineageData.addLocation(location);
        HiveLocationRegistry.INSTANCE.register(location);

        com.alien.common.gameplay.hive.growth.HiveLocationClaims.claim(
            level,
            location,
            centerChunk,
            level.getGameTime()
        );

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Minted lineage " + lineageId + " (" + variant + ") with location " + locationId
                        + " at " + centerPos
                ),
                true
            );

        return 1;
    }

    private static int mintLocationInLineage(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        // A new hive's centre chunk must be free: claiming another hive's chunk put it in both hives' sets.
        if (refuseOwnedChunk(ctx, level, new ChunkPos(player.blockPosition()))) {
            return 0;
        }

        var lineageFactionId = resolveLineageArg(ctx);
        var faction = Alien.MOD.factions().get(lineageFactionId);
        if (faction == null || !(faction.data() instanceof LineageFactionData lineageData)) {
            ctx.getSource().sendFailure(Component.literal("No lineage with id " + lineageFactionId));
            return 0;
        }

        if (!lineageData.dimension().equals(level.dimension())) {
            ctx.getSource()
                .sendFailure(
                    Component.literal(
                        "Lineage is in " + lineageData.dimension().location()
                            + ", but you are in " + level.dimension().location()
                    )
                );
            return 0;
        }

        var locationId = HiveLocationIds.create();
        var centerChunk = new ChunkPos(player.blockPosition());
        // Never above the ground, even from a flying player; see HiveGroundRule.
        var centerPos = com.alien.common.gameplay.hive.lifecycle.HiveGroundRule.neverAboveGround(
            level,
            centerChunk.getMiddleBlockPosition(player.blockPosition().getY()),
            "debug command hive"
        );
        var location = new HiveLocation(locationId, lineageFactionId, level.dimension(), centerPos, player.getUUID());

        lineageData.addLocation(location);
        HiveLocationRegistry.INSTANCE.register(location);

        com.alien.common.gameplay.hive.growth.HiveLocationClaims.claim(
            level,
            location,
            centerChunk,
            level.getGameTime()
        );

        var locationNumber = lineageData.allocateLocationNumber();
        location.setLocationNumber(locationNumber);

        var locationFaction = Alien.MOD.factions().getOrCreate(locationId.value(), AlienFactionDataTypes.LOCATION);
        FactionAesthetics.applyDefaults(locationFaction, lineageData.variant(), FactionAesthetics.Tier.LOCATION);
        var locationData = locationFaction.data();
        if (locationData != null) {
            locationData.setLocationId(locationId);
        }
        locationFaction.setName(
            FactionNaming.forLocation(lineageData.variant(), lineageData.lineageNumber(), locationNumber)
        );

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Minted location " + locationId + " in lineage " + lineageFactionId
                        + " at " + centerPos
                ),
                true
            );

        return 1;
    }

    private static int inspectVariant(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var variantName = StringArgumentType.getString(ctx, VARIANT_ARG).toUpperCase(Locale.ROOT);
        AlienVariant variant;

        try {
            variant = AlienVariant.valueOf(variantName);
        } catch (IllegalArgumentException ignored) {
            ctx.getSource().sendFailure(Component.literal("Unknown variant: " + variantName));
            return 0;
        }

        var factionId = VariantIds.of(variant);
        var faction = Alien.MOD.factions().get(factionId);

        if (faction == null) {
            ctx.getSource()
                .sendFailure(Component.literal("Variant faction does not exist yet: " + factionId));
            return 0;
        }

        var members = faction.membership().getMembers();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Variant " + variant + " (" + factionId + ") has " + members.size() + " members:"
                ),
                false
            );

        if (members.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("  (none)"), false);
        } else {
            for (var member : members) {
                if (member instanceof FactionMember.Entity entityMember) {
                    ctx.getSource()
                        .sendSuccess(() -> Component.literal("  " + entityMember.uuid()), false);
                }
            }
        }

        if (faction.data() instanceof VariantFactionData variantData) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "  data.variant=" + variantData.variant()
                            + " ageInTicks=" + variantData.ageInTicks()
                            + " queenMothers=" + variantData.queenMotherIdsByDimension().size()
                    ),
                    false
                );
        }

        return members.size();
    }

    private static int forceLineageJoinNearby(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        var lineageFactionId = resolveLineageArg(ctx);
        var faction = Alien.MOD.factions().get(lineageFactionId);

        if (faction == null || !(faction.data() instanceof LineageFactionData lineageData)) {
            ctx.getSource().sendFailure(Component.literal("No lineage with id " + lineageFactionId));
            return 0;
        }

        if (!lineageData.dimension().equals(level.dimension())) {
            ctx.getSource()
                .sendFailure(
                    Component.literal(
                        "Lineage is in " + lineageData.dimension().location()
                            + ", but you are in " + level.dimension().location()
                    )
                );
            return 0;
        }

        var area = player.getBoundingBox().inflate(FORCE_JOIN_RADIUS_BLOCKS);
        var aliens = level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.Alien.class,
            area
        );

        var joined = 0;
        for (var alien : aliens) {
            if (alien.getVariant() == lineageData.variant() && faction.membership().addEntity(alien)) {
                joined++;
            }
        }

        var finalJoined = joined;
        var finalScanned = aliens.size();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Force-joined " + finalJoined + " of " + finalScanned
                        + " nearby aliens to lineage " + lineageFactionId + " (variant filter applied)."
                ),
                true
            );
        return joined;
    }

    private static int forceVariantJoinNearby(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        var area = player.getBoundingBox().inflate(FORCE_JOIN_RADIUS_BLOCKS);
        var aliens = level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.Alien.class,
            area
        );

        var joined = 0;
        for (var alien : aliens) {
            var variant = alien.getVariant();
            if (variant == null) {
                continue;
            }

            var faction = VariantFactionRegistry.getOrCreate(variant);
            if (!faction.membership().hasMember(FactionMember.entity(alien))) {
                if (faction.membership().addEntity(alien)) {
                    joined++;
                }
            }
        }

        var finalJoined = joined;
        var finalScanned = aliens.size();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Force-joined " + finalJoined + " of " + finalScanned + " nearby aliens to their variant factions."
                ),
                true
            );
        return joined;
    }

    private static int forceShedCheckNearby(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        var area = player.getBoundingBox().inflate(FORCE_JOIN_RADIUS_BLOCKS);
        var aliens = level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.Alien.class,
            area
        );

        var shed = 0;
        var checked = 0;
        for (var alien : aliens) {
            checked++;
            alien.getHiveManager().debugForceShedEligible();
            if (alien.getHiveManager().tryShedFromLineages(level.getGameTime())) {
                shed++;
            }
        }

        var finalShed = shed;
        var finalChecked = checked;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Force-shed check on " + finalChecked + " nearby aliens; " + finalShed + " were shed."
                ),
                true
            );
        return shed;
    }

    /** Wraps an id in a chat component that copies it to the clipboard when clicked, like vanilla {@code /locate}. */
    private static Component copyableId(String id) {
        return Component.literal(id)
            .withStyle(
                style -> style
                    .withColor(ChatFormatting.AQUA)
                    .withUnderlined(true)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, id))
                    .withHoverEvent(
                        new HoverEvent(
                            HoverEvent.Action.SHOW_TEXT,
                            Component.literal("Click to copy: " + id)
                        )
                    )
            );
    }

    /**
     * Lists the known vents in a location's territory. Vents are held in memory and re-register on chunk load, so
     * unloaded territory may under-report.
     */
    private static int listVents(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();

        var vents = location.ventManager().allVents();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Location " + location.id() + " has " + vents.size() + " known vent(s):"),
                false
            );
        for (var pos : vents) {
            var kind = location.ventManager().kindOf(pos);
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  " + pos.toShortString() + "  [" + (kind == null ? "?" : kind) + "]"),
                    false
                );
        }
        return vents.size();
    }

    /** Grants biomass to a location, for testing without waiting for passive income. */
    private static int addBiomass(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();
        var amount = IntegerArgumentType.getInteger(ctx, COUNT_ARG);
        location.setBiomass(Math.max(0, location.biomass() + amount));
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Biomass for " + locationId + " is now " + location.biomass() + "."),
                true
            );
        return location.biomass();
    }

    /** Prints which ovipositor-creation gates are blocking the nearest queen from laying. */
    private static int inspectOvipositor(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();

        var queen = level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen.class,
            player.getBoundingBox().inflate(64.0)
        ).stream().min(java.util.Comparator.comparingDouble(q -> q.distanceToSqr(player))).orElse(null);

        if (queen == null) {
            ctx.getSource().sendFailure(Component.literal("No queen within 64 blocks."));
            return 0;
        }

        var report = queen.getOvipositorManager().debugReport();
        ctx.getSource().sendSuccess(() -> Component.literal(report), false);
        return 1;
    }

    /** The nearest xenomorph of any caste within 32 blocks, for the animation watch. */
    private static com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph nearestXenomorph(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx
    ) {
        // The source's position, not the player: these nodes also run from the console or a command block (with
        // /execute positioned), where there is no player.
        var origin = ctx.getSource().getPosition();
        var level = ctx.getSource().getLevel();

        return level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph.class,
            new net.minecraft.world.phys.AABB(origin, origin).inflate(32.0)
        ).stream().min(java.util.Comparator.comparingDouble(x -> x.distanceToSqr(origin))).orElse(null);
    }

    private static com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen nearestQueen(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx
    ) {
        // The source's position, so this also works from the console or a command block.
        var origin = ctx.getSource().getPosition();
        var level = ctx.getSource().getLevel();
        return level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen.class,
            new net.minecraft.world.phys.AABB(origin, origin).inflate(64.0)
        ).stream().min(java.util.Comparator.comparingDouble(q -> q.distanceToSqr(origin))).orElse(null);
    }

    /**
     * Walks the real targeting predicate chain for the nearest xenomorph against everything around it and reports which
     * gate refuses, in both directions. Output goes to chat and the log.
     */
    private static int inspectTargeting(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();
        var subject = level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph.class,
            player.getBoundingBox().inflate(64.0)
        ).stream().min(java.util.Comparator.comparingDouble(x -> x.distanceToSqr(player))).orElse(null);

        if (subject == null) {
            ctx.getSource().sendFailure(Component.literal("No xenomorph within 64 blocks."));
            return 0;
        }

        var lines = com.alien.common.gameplay.entity.living.alien.xenomorph.ai.combat.XenomorphTargetingDiagnostics.report(subject);

        for (var line : lines) {
            ctx.getSource().sendSuccess(() -> Component.literal(line), false);
            Alien.LOGGER.info("[targetdiag] {}", line);
        }

        return 1;
    }

    private static com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress nearestEmpress(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx
    ) {
        // The source's position, so this also works from the console or a command block.
        var origin = ctx.getSource().getPosition();
        var level = ctx.getSource().getLevel();
        return level.getEntitiesOfClass(
            com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress.class,
            new net.minecraft.world.phys.AABB(origin, origin).inflate(64.0)
        ).stream().min(java.util.Comparator.comparingDouble(e -> e.distanceToSqr(origin))).orElse(null);
    }

    /**
     * Status for the nearest empress (within 64 blocks): identity, eggsack, and per lineage she leads the number of
     * locations and queens. The lineage-wide counterpart to {@code here queen}.
     */
    private static int inspectEmpress(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var empress = nearestEmpress(ctx);
        if (empress == null) {
            ctx.getSource().sendFailure(Component.literal("No empress within 64 blocks."));
            return 0;
        }

        var src = ctx.getSource();
        var uuid = empress.getUUID();
        var typeId = net.minecraft.world.entity.EntityType.getKey(empress.getType());

        src.sendSuccess(
            () -> Component.literal("=== Empress ")
                .append(copyableId(uuid.toString()))
                .append(
                    Component.literal(
                        "  " + typeId + "  @ " + empress.getBlockX() + " " + empress.getBlockY() + " "
                            + empress.getBlockZ() + "  hp=" + (int) empress.getHealth() + "/"
                            + (int) empress.getMaxHealth() + " ==="
                    )
                ),
            false
        );
        // The same states line as the queen report (see inspectQueen).
        src.sendSuccess(
            () -> Component.literal(
                "  state: incapacitated=" + empress.isIncapacitated()
                    + " moltingCocoon=" + empress.getCocoonManager().shouldRunCocoonAction()
                    + " arenaMob=" + com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(empress)
                    + " peacefulWorld=" + com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.isPeaceful(empress.level())
                    + " buildFreeSetting=" + com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()
            ),
            false
        );
        src.sendSuccess(
            () -> Component.literal("  eggsack: hasOvipositor=" + empress.getEmpressOvipositorManager().hasOvipositor()),
            false
        );

        var lineageIds = new java.util.ArrayList<net.minecraft.resources.ResourceLocation>();
        for (var factionId : Alien.MOD.factions().getFactionIds(uuid)) {
            if (LineageIds.isLineageId(factionId)) {
                lineageIds.add(factionId);
            }
        }
        if (lineageIds.isEmpty()) {
            src.sendSuccess(() -> Component.literal("  lineage: none"), false);
            return 1;
        }

        for (var lineageId : lineageIds) {
            var faction = Alien.MOD.factions().get(lineageId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            var queenIds = new java.util.HashSet<java.util.UUID>();
            for (var location : lineage.locationsById().values()) {
                for (var member : location.knownMembersByType().entrySet()) {
                    if (member.getKey().is(com.alien.common.registry.tag.AlienEntityTypeTags.QUEENS)) {
                        queenIds.addAll(member.getValue());
                    }
                }
            }
            int locations = lineage.locationsById().size();
            int queens = queenIds.size();
            boolean seated = uuid.equals(lineage.empressId());
            src.sendSuccess(
                () -> Component.literal("  lineage: ")
                    .append(copyableId(lineageId.toString()))
                    .append(
                        Component.literal(
                            "  locations=" + locations + "  queens controlled=" + queens
                                + "  seatedEmpress=" + seated
                        )
                    ),
                false
            );
        }

        return 1;
    }

    /**
     * Status for the nearest queen (within 64 blocks): identity, lifecycle phase and timers, founding gate and
     * settlement countdown, eggsack, and once bound her lineage and locations with biomass (ids click-to-copy).
     */
    private static int inspectQueen(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var queen = nearestQueen(ctx);
        if (queen == null) {
            ctx.getSource().sendFailure(Component.literal("No queen within 64 blocks."));
            return 0;
        }

        var src = ctx.getSource();
        var mgr = queen.getLifecyclePhaseManager();
        var uuid = queen.getUUID();
        var currentTick = src.getLevel().getGameTime();
        var settlementTicks = HiveLocationRegistry.INSTANCE.config().settlementTicks();
        var typeId = net.minecraft.world.entity.EntityType.getKey(queen.getType());

        src.sendSuccess(
            () -> Component.literal("=== Queen ")
                .append(copyableId(uuid.toString()))
                .append(
                    Component.literal(
                        "  " + typeId + "  @ " + queen.getBlockX() + " " + queen.getBlockY() + " " + queen.getBlockZ()
                            + "  hp=" + (int) queen.getHealth() + "/" + (int) queen.getMaxHealth() + " ==="
                    )
                ),
            false
        );

        var frontEnd = new StringBuilder(
            "  front-end: phase=" + mgr.getPhase()
                + "  developing=" + mgr.getDevelopingTicksRemaining() + "t"
                + "  hibernation=" + mgr.getHibernationTicksRemaining() + "t"
        );
        if (mgr.getPhase() == com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase.HIBERNATION) {
            frontEnd.append("  activity=").append(mgr.getHibernationActivity());
            if (
                mgr.getHibernationActivity() == com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager.HibernationActivity.DEFENDING
            ) {
                frontEnd.append(" (calm=").append(mgr.getDisturbanceCalmTicks()).append("t)");
            }
        }
        frontEnd.append("  anchor=")
            .append(mgr.getAnchor())
            .append("  (enabled=")
            .append(com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhaseManager.isEnabled())
            .append(")");
        src.sendSuccess(() -> Component.literal(frontEnd.toString()), false);

        var state = QueenSettlementDetector.snapshot().get(uuid);
        var founding = new StringBuilder(
            "  founding: readyToFound=" + mgr.isReadyToFound()
                + "  inCombat[target=" + (queen.getTarget() != null)
                + " hurt=" + queen.hurtTime
                + " lastHurt=" + (queen.getLastHurtByMob() != null) + "]"
        );
        if (state != null) {
            var elapsed = state.accumulatedTicks();
            var remaining = Math.max(0L, settlementTicks - elapsed);
            founding.append("  SETTLING elapsed=").append(elapsed).append("t remaining=").append(remaining).append("t");
        } else if (mgr.isReadyToFound()) {
            founding.append("  (not settling yet — she just became ready, or has not begun banking)");
        } else {
            founding.append("  (not founding yet — still in the front-end lifecycle)");
        }
        src.sendSuccess(() -> Component.literal(founding.toString()), false);

        // Her special states on one line (captive, asleep, arena mob, molting...): any "true" changes what the rest of
        // the report means.
        src.sendSuccess(
            () -> Component.literal(
                "  state: inhibitor=" + queen.isInhibited()
                    + " chains=" + queen.getBindManager().chainCount() + "/"
                    + com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenBindManager.FULLY_BOUND_CHAINS
                    + " heldOnChain=" + com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isHeld(queen)
                    + " releaseGrace=" + com.alien.common.gameplay.hive.lifecycle.QueenCaptivity.isGraceActive(queen)
                    + " incapacitated=" + queen.isIncapacitated()
                    + " onEggsack=" + queen.isRidingOvipositor()
                    + " moltingCocoon=" + queen.getCocoonManager().shouldRunCocoonAction()
                    + " arenaQueen=" + com.alien.common.gameplay.arena.ArenaMobs.isArenaMob(queen)
                    + " legacySleeping=" + queen.isLegacyDormant()
                    + " peacefulWorld=" + com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.isPeaceful(queen.level())
                    + " buildFreeSetting=" + com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled()
            ),
            false
        );
        src.sendSuccess(() -> Component.literal("  eggsack: " + queen.getOvipositorManager().debugReport()), false);

        var lineageIds = new java.util.ArrayList<net.minecraft.resources.ResourceLocation>();
        for (var factionId : Alien.MOD.factions().getFactionIds(uuid)) {
            if (LineageIds.isLineageId(factionId)) {
                lineageIds.add(factionId);
            }
        }
        if (lineageIds.isEmpty()) {
            src.sendSuccess(() -> Component.literal("  lineage: none (not bound to a lineage yet)"), false);
        } else {
            for (var lineageId : lineageIds) {
                src.sendSuccess(
                    () -> Component.literal("  lineage: ").append(copyableId(lineageId.toString())),
                    false
                );
            }
        }

        HiveLocation home = null;
        for (var location : HiveLocationRegistry.INSTANCE.all()) {
            if (uuid.equals(location.founderId())) {
                home = location;
                break;
            }
        }
        if (home == null) {
            src.sendSuccess(() -> Component.literal("  location: none founded yet"), false);
        } else {
            var idStr = home.id().toString();
            var biomass = home.biomass();
            var loadedMembers = loadedAdultCount(home);
            var totalMembers = com.alien.common.gameplay.hive.economy.CastePopulation
                .totalReliableXenomorphPopulation(home);
            src.sendSuccess(
                () -> Component.literal("  location: ")
                    .append(copyableId(idStr))
                    .append(
                        Component.literal(
                            "  biomass=" + biomass
                                + "  members=" + totalMembers
                                + " (loaded=" + loadedMembers + " banked=" + (totalMembers - loadedMembers) + ")"
                        )
                    ),
                false
            );
        }

        return 1;
    }

    /**
     * Adults of this location loaded right now. {@code knownMembersByType} is not used: it holds no reserves and keeps
     * stale UUIDs. The commands print the reliable total (loaded plus all three reserve banks, as the boss bar) and
     * this loaded count separately.
     */
    private static int loadedAdultCount(HiveLocation location) {
        var count = 0;
        for (var entry : location.loadedMembersByType().entrySet()) {
            if (entry.getKey().is(com.alien.common.registry.tag.AlienEntityTypeTags.XENOMORPHS)) {
                count += entry.getValue().size();
            }
        }
        return count;
    }

    /**
     * Lists every location in a lineage with per-location biomass and members, plus totals. Uses the nearest queen's
     * lineage, or the given lineage id.
     */
    private static int inspectLineageNearest(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var queen = nearestQueen(ctx);
        if (queen == null) {
            ctx.getSource().sendFailure(Component.literal("No queen within 64 blocks — pass a lineage id instead."));
            return 0;
        }
        net.minecraft.resources.ResourceLocation lineageId = null;
        for (var factionId : Alien.MOD.factions().getFactionIds(queen.getUUID())) {
            if (LineageIds.isLineageId(factionId)) {
                lineageId = factionId;
                break;
            }
        }
        if (lineageId == null) {
            ctx.getSource().sendFailure(Component.literal("Nearest queen is not bound to a lineage yet."));
            return 0;
        }
        return printLineage(ctx, lineageId);
    }

    private static int inspectLineageById(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        return printLineage(ctx, resolveLineageArg(ctx));
    }

    private static int printLineage(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        net.minecraft.resources.ResourceLocation lineageId
    ) {
        var src = ctx.getSource();
        var locationIds = HiveLocationRegistry.INSTANCE.byLineage(lineageId);

        src.sendSuccess(
            () -> Component.literal("=== Lineage ")
                .append(copyableId(lineageId.toString()))
                .append(Component.literal(" ===")),
            false
        );

        if (locationIds.isEmpty()) {
            src.sendSuccess(() -> Component.literal("  no locations under this lineage"), false);
            return 0;
        }

        var total = locationIds.size();
        var totalBiomass = 0;
        var totalMembers = 0;
        var loaded = 0;
        for (var locId : locationIds) {
            var location = HiveLocationRegistry.INSTANCE.get(locId);
            if (location == null) {
                src.sendSuccess(
                    () -> Component.literal("  ")
                        .append(copyableId(locId.toString()))
                        .append(Component.literal("  (not loaded)")),
                    false
                );
                continue;
            }
            loaded++;
            var biomass = location.biomass();
            var members = com.alien.common.gameplay.hive.economy.CastePopulation
                .totalReliableXenomorphPopulation(location);
            var loadedMembers = loadedAdultCount(location);
            totalBiomass += biomass;
            totalMembers += members;

            var center = location.centerPos();
            var dimPath = location.dimension().location().getPath();
            var founder = location.founderId();
            var founderStr = founder != null ? founder.toString().substring(0, 8) : "none";
            var idStr = locId.toString();
            src.sendSuccess(
                () -> Component.literal("  ")
                    .append(copyableId(idStr))
                    .append(
                        Component.literal(
                            "  biomass=" + biomass
                                + "  members=" + members
                                + " (loaded=" + loadedMembers + " banked=" + (members - loadedMembers) + ")"
                                + "  @ " + dimPath + " " + center.getX() + " " + center.getY() + " " + center.getZ()
                                + "  founder=" + founderStr
                        )
                    ),
                false
            );
        }

        var fBiomass = totalBiomass;
        var fMembers = totalMembers;
        var fLoaded = loaded;
        src.sendSuccess(
            () -> Component.literal(
                "  totals: locations=" + fLoaded + "/" + total + " loaded  biomass=" + fBiomass
                    + "  members=" + fMembers
            ),
            false
        );
        return fLoaded;
    }

    /**
     * Founds the nearest queen where she stands, from any phase, through the same path as the poison jelly block. Only
     * the surface rule is waived ({@code ForcedQueenSettlement}); another hive's ground still refuses.
     */
    private static int skipSettlement(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var queen = nearestQueen(ctx);
        if (queen == null) {
            ctx.getSource().sendFailure(Component.literal("No queen within 64 blocks."));
            return 0;
        }

        if (!(queen.level() instanceof net.minecraft.server.level.ServerLevel serverLevel)) {
            ctx.getSource().sendFailure(Component.literal("Server level only."));
            return 0;
        }

        var refusal = com.alien.common.gameplay.hive.lifecycle.ForcedQueenSettlement
            .force(serverLevel, queen, ctx.getSource().getPlayer());

        if (refusal != null) {
            ctx.getSource().sendFailure(Component.literal(refusal));
            return 0;
        }

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Queen " + queen.getUUID() + " founded her hive where she was standing."),
                true
            );
        return 1;
    }

    /**
     * Zeroes the nearest hibernating queen's sleep timer. An asleep queen wakes on her next tick; one that is defending
     * or returning wakes once she is back asleep at her anchor. Either way she founds only after the settlement calm.
     */
    private static int hibernationSkip(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var queen = nearestQueen(ctx);
        if (queen == null) {
            ctx.getSource().sendFailure(Component.literal("No queen within 64 blocks."));
            return 0;
        }

        var mgr = queen.getLifecyclePhaseManager();
        if (mgr.getPhase() != com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenLifecyclePhase.HIBERNATION) {
            ctx.getSource()
                .sendFailure(Component.literal("Nearest queen is in phase " + mgr.getPhase() + ", not HIBERNATION."));
            return 0;
        }

        mgr.skipHibernation();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Skipped hibernation for queen " + queen.getUUID() + " — she wakes once asleep and founds once settled."
                ),
                true
            );
        return 1;
    }

    /**
     * Reports the slab band of the hive location the player stands in (or the nearest loaded one) and whether the
     * player's Y is inside it.
     */
    private static int inspectSlab(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var level = ctx.getSource().getLevel();
        var playerY = player.blockPosition().getY();

        var chunk = new ChunkPos(player.blockPosition());
        var location = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk);

        if (location == null) {
            ctx.getSource()
                .sendFailure(
                    Component.literal("You are not standing in any hive's claimed chunk (" + chunk + ").")
                );
            return 0;
        }

        var floor = location.hiveFloorY();
        var ceiling = location.hiveCeilingY();
        var inside = location.withinSlab(playerY);

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Hive " + location.id() + "\n"
                        + "  center=" + location.centerPos() + "\n"
                        + "  slab band: Y " + floor + " .. " + ceiling + " (with tolerance)\n"
                        + "  your Y=" + playerY + " -> " + (inside
                            ? "INSIDE slab (spawns allowed here)"
                            : "OUTSIDE slab (spawns clamped away here)")
                ),
                false
            );
        return inside ? 1 : 0;
    }

    /** Toggles the goal-based blueprint router ({@code HiveRouter.ENABLED}) against the greedy planner. */
    private static int toggleRouter(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        com.alien.common.gameplay.hive.structure.HiveRouter.ENABLED =
            !com.alien.common.gameplay.hive.structure.HiveRouter.ENABLED;
        boolean now = com.alien.common.gameplay.hive.structure.HiveRouter.ENABLED;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Blueprint router is now " + (now ? "ON (goal-based)" : "OFF (greedy planner)") + "."
                ),
                false
            );
        return now ? 1 : 0;
    }

    private static int toggleRender(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var now = !com.alien.common.network.handler.HiveRenderToggleHandler.isEnabled(player.getUUID());
        com.alien.common.network.handler.HiveRenderToggleHandler.setEnabled(player, now);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Hive render overlay is now " + (now ? "ON" : "OFF") + "."),
                false
            );
        return now ? 1 : 0;
    }

    /**
     * Toggles {@link com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner#DEBUG_SPAWN_REJECTS}: logs every spawn
     * rejected for being outside a hive's slab.
     */
    private static int toggleDebugSpawns(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var now = !com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner.DEBUG_SPAWN_REJECTS;
        com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner.DEBUG_SPAWN_REJECTS = now;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Hive spawn-reject logging is now " + (now ? "ON" : "OFF") + "."),
                true
            );
        return now ? 1 : 0;
    }

    /** True (with a message) when another hive already owns this chunk. */
    private static boolean refuseOwnedChunk(
        com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx,
        net.minecraft.server.level.ServerLevel level,
        ChunkPos chunk
    ) {
        var occupant = HiveLocationRegistry.INSTANCE.getByChunk(level.dimension(), chunk);
        if (occupant == null) {
            return false;
        }
        ctx.getSource()
            .sendFailure(Component.literal("This chunk belongs to hive " + occupant.id().value() + " - stand outside it."));
        return true;
    }

    private static int claimRadius(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();
        var radius = IntegerArgumentType.getInteger(ctx, "radius");

        var centerChunk = new ChunkPos(location.centerPos());
        // The hive's own dimension, not the caller's: run from elsewhere, it claimed chunks in the wrong world.
        var serverLevel = ctx.getSource().getServer().getLevel(location.dimension());
        if (serverLevel == null) {
            ctx.getSource().sendFailure(Component.literal("That hive's dimension is not loaded."));
            return 0;
        }
        var added = 0;
        var skipped = 0;

        for (var dx = -radius; dx <= radius; dx++) {
            for (var dz = -radius; dz <= radius; dz++) {
                var chunk = new ChunkPos(centerChunk.x + dx, centerChunk.z + dz);
                // Another hive's chunk is left alone, as the hive's own growth does: claiming it put the chunk in both
                // hives' sets and gave BLib two claimants.
                var occupant = HiveLocationRegistry.INSTANCE.getByChunk(location.dimension(), chunk);
                if (occupant != null && !occupant.id().equals(locationId)) {
                    skipped++;
                    continue;
                }
                if (
                    com.alien.common.gameplay.hive.growth.HiveLocationClaims.claim(
                        serverLevel,
                        location,
                        chunk,
                        serverLevel.getGameTime()
                    )
                ) {
                    added++;
                }
            }
        }

        var finalAdded = added;
        var finalSkipped = skipped;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Claimed " + finalAdded + " new chunks around " + locationId + " (radius=" + radius + ")."
                        + (finalSkipped > 0 ? " Skipped " + finalSkipped + " owned by another hive." : "")
                        + " Total claimed=" + location.claimedChunks().size()
                ),
                true
            );
        return added;
    }

    private static int inspectSettlement(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var snapshot = QueenSettlementDetector.snapshot();
        var currentTick = ctx.getSource().getLevel().getGameTime();
        var settlementTicks = HiveLocationRegistry.INSTANCE.config().settlementTicks();

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Settlement detector: " + snapshot.size() + " queens currently anchored "
                        + "(threshold=" + settlementTicks + " ticks):"
                ),
                false
            );

        if (snapshot.isEmpty()) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  (none — no queens are standing still without combat)"),
                    false
                );
            return 0;
        }

        for (var entry : snapshot.entrySet()) {
            var elapsed = entry.getValue().accumulatedTicks();
            var remaining = Math.max(0L, settlementTicks - elapsed);
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "  " + entry.getKey()
                            + " @ chunk " + entry.getValue().chunk()
                            + " elapsed=" + elapsed + "t remaining=" + remaining + "t"
                    ),
                    false
                );
        }

        return snapshot.size();
    }

    private static int killLocation(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            ctx.getSource().sendFailure(Component.literal("Owning lineage missing for " + locationId));
            return 0;
        }

        var serverLevel = ctx.getSource().getServer().getLevel(location.dimension());
        if (serverLevel == null) {
            ctx.getSource().sendFailure(Component.literal("Dimension not loaded: " + location.dimension().location()));
            return 0;
        }

        LocationDeathHandler.killAdmin(serverLevel, location, lineage, "kill_location debug command");

        ctx.getSource()
            .sendSuccess(() -> Component.literal("Killed location " + locationId), true);
        return 1;
    }

    private static int forceGrowLocation(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            ctx.getSource().sendFailure(Component.literal("Owning lineage missing for " + locationId));
            return 0;
        }

        var serverLevel = ctx.getSource().getServer().getLevel(location.dimension());
        if (serverLevel == null) {
            ctx.getSource().sendFailure(Component.literal("Dimension not loaded: " + location.dimension().location()));
            return 0;
        }

        var beforeChunks = location.claimedChunks().size();
        var beforeBiomass = location.biomass();
        CatchUpEngine.catchUpTo(serverLevel, location, lineage, serverLevel.getGameTime());

        var addedChunks = location.claimedChunks().size() - beforeChunks;
        var biomassDelta = location.biomass() - beforeBiomass;

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Force-grew " + locationId + ": +" + addedChunks + " chunks, biomass " + beforeBiomass
                        + " → " + location.biomass() + " (delta=" + biomassDelta + ")"
                ),
                true
            );
        return addedChunks;
    }

    private static int listConvoys(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var totalConvoys = 0;
        var lineagesWithConvoys = 0;

        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            if (lineage.convoys().isEmpty()) {
                continue;
            }
            lineagesWithConvoys++;
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "Lineage " + factionId + " has " + lineage.convoys().size() + " convoy(s):"
                    ),
                    false
                );
            for (var convoy : lineage.convoys()) {
                totalConvoys++;
                if (convoy instanceof Convoy.Reinforcement reinforcement) {
                    ctx.getSource()
                        .sendSuccess(
                            () -> Component.literal(
                                "  REINFORCEMENT " + reinforcement.id()
                                    + " src=" + reinforcement.sourceLocationId()
                                    + " dst=" + reinforcement.destinationLocationId()
                                    + " pos=" + formatVec(reinforcement.currentPos())
                                    + " composition=" + reinforcement.composition().getCount()
                            ),
                            false
                        );
                } else if (convoy instanceof Convoy.Migration migration) {
                    ctx.getSource()
                        .sendSuccess(
                            () -> Component.literal(
                                "  MIGRATION " + migration.id()
                                    + " src=" + migration.sourceLocationId()
                                    + " dst=" + migration.destinationLocationId()
                                    + " pos=" + formatVec(migration.currentPos())
                                    + " composition=" + migration.composition().getCount()
                                    + " biomass=" + migration.biomassPayload()
                                    + (migration.carriesEmpress() ? " (carries empress)" : "")
                            ),
                            false
                        );
                } else if (convoy instanceof Convoy.Raid raid) {
                    ctx.getSource()
                        .sendSuccess(
                            () -> Component.literal(
                                "  RAID " + raid.id()
                                    + " src=" + raid.sourceLocationId()
                                    + " target=" + raid.targetPlayerId()
                                    + " pos=" + formatVec(raid.currentPos())
                                    + " lastSeen=" + raid.lastKnownTargetPos()
                                    + " composition=" + raid.composition().getCount()
                                    + " expiresAt=" + raid.expiresAtTick()
                            ),
                            false
                        );
                }
            }
        }

        var finalTotalConvoys = totalConvoys;
        var finalLineagesWithConvoys = lineagesWithConvoys;
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Total: " + finalTotalConvoys + " convoy(s) across " + finalLineagesWithConvoys + " lineage(s)"
                ),
                false
            );
        return totalConvoys;
    }

    private static String formatVec(net.minecraft.world.phys.Vec3 v) {
        return String.format("(%.1f, %.1f, %.1f)", v.x, v.y, v.z);
    }

    private static int forceDispatchReinforcements(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        ReinforcementDispatcher.scanAndDispatch(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Triggered ReinforcementDispatcher.scanAndDispatch — see /avp hive list convoys for results"),
                true
            );
        return 1;
    }

    private static int forceMigration(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var location = resolveLocationArgOrHere(ctx);
        if (location == null) {
            return 0;
        }
        var locationId = location.id();

        var faction = Alien.MOD.factions().get(location.lineageFactionId());
        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            ctx.getSource().sendFailure(Component.literal("Lineage missing for " + locationId));
            return 0;
        }

        var ok = MigrationDispatch.forceMigration(ctx.getSource().getServer(), location, lineage);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    ok
                        ? "Migration dispatched from " + locationId + " — see /avp hive list convoys for the convoy"
                        : "Migration declined (no sister destination, or lineage data missing)"
                ),
                true
            );
        return ok ? 1 : 0;
    }

    private static int forceRaidOnSelf(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var player = Objects.requireNonNull(ctx.getSource().getPlayer());
        var lineageFactionId = resolveLineageArg(ctx);
        var faction = Alien.MOD.factions().get(lineageFactionId);

        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            ctx.getSource().sendFailure(Component.literal("No lineage with id " + lineageFactionId));
            return 0;
        }

        var waveProfile = RaidWaveProfileRegistry.forVariant(lineage.variant());
        var ok = RaidDispatch.forceRaid(ctx.getSource().getServer(), lineage, lineageFactionId, player);
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    ok
                        ? "Raid dispatched against " + player.getGameProfile().getName()
                            + " from largest eligible source — see /avp hive list convoys"
                        : "Raid declined (no eligible source — needs a HARBINGER in a location with " +
                            HiveLocationRegistry.INSTANCE.config().raidMinLocationSizeChunks() + "+ chunks, " +
                            "and reserves that satisfy the " + waveProfile.totalSize() + "-member " +
                            lineage.variant().name() + " raid wave profile)"
                ),
                true
            );
        return ok ? 1 : 0;
    }

    private static int inspectKillAttribution(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var lineageFactionId = resolveLineageArg(ctx);
        var faction = Alien.MOD.factions().get(lineageFactionId);

        if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
            ctx.getSource().sendFailure(Component.literal("No lineage with id " + lineageFactionId));
            return 0;
        }

        var attribution = lineage.killAttributionByPlayer();
        var currentTick = ctx.getSource().getLevel().getGameTime();
        var aggroWindow = HiveLocationRegistry.INSTANCE.config().raidAggroWindowTicks();

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Lineage " + lineageFactionId + " kill attribution (" + attribution.size() + " players, "
                        + "aggro window=" + aggroWindow + " ticks):"
                ),
                false
            );

        if (attribution.isEmpty()) {
            ctx.getSource().sendSuccess(() -> Component.literal("  (none)"), false);
            return 0;
        }

        for (var entry : attribution.entrySet()) {
            var recent = lineage.countRecentKills(entry.getKey(), currentTick, aggroWindow);
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "  " + entry.getKey() + " — " + recent + " kill(s) within window"
                    ),
                    false
                );
        }
        return attribution.size();
    }

    private static int listEmerging(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var snapshot = EmpressEmergenceRitual.snapshot();
        var currentTick = ctx.getSource().getLevel().getGameTime();
        var moltDuration = HiveLocationRegistry.INSTANCE.config().empressMoltDurationTicks();

        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Empress emergence: " + snapshot.size() + " queens currently molting (duration=" + moltDuration + "t):"
                ),
                false
            );

        if (snapshot.isEmpty()) {
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal("  (none — run /avp hive trigger emergence_scan to trigger if conditions are met)"),
                    false
                );
            return 0;
        }

        for (var entry : snapshot.entrySet()) {
            var elapsed = currentTick - entry.getValue().startedAtTick();
            var remaining = Math.max(0L, moltDuration - elapsed);
            ctx.getSource()
                .sendSuccess(
                    () -> Component.literal(
                        "  queen=" + entry.getKey()
                            + " lineage=" + entry.getValue().lineageFactionId()
                            + " elapsed=" + elapsed + "t remaining=" + remaining + "t"
                    ),
                    false
                );
        }

        return snapshot.size();
    }

    private static int forceEmergenceScan(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        EmpressEmergenceTask.scanAndStart(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "EmpressEmergenceTask.scanAndStart fired — see /avp hive list emerging for results"
                ),
                true
            );
        return 1;
    }

    private static int forceInvariantCheck(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        LineageInvariantTask.scanAll();
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("LineageInvariantTask.scanAll fired — see server log for any evictions"),
                true
            );
        return 1;
    }

    private static int rebuildIndexes(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        HiveLocationRegistry.INSTANCE.rebuildFromFactions();
        HiveLocationRegistry.INSTANCE.repairTerritoryClaims(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "HiveLocationRegistry rebuilt: locations="
                        + HiveLocationRegistry.INSTANCE.locationCount()
                        + " lineages="
                        + HiveLocationRegistry.INSTANCE.lineageCount()
                        + " (see server log for details)"
                ),
                true
            );
        return HiveLocationRegistry.INSTANCE.locationCount();
    }

    private static int validate(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        HiveLocationRegistry.INSTANCE.validate();
        HiveLocationRegistry.INSTANCE.repairTerritoryClaims(ctx.getSource().getServer());
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal(
                    "Validate complete. Locations=" + HiveLocationRegistry.INSTANCE.locationCount()
                        + " lineages=" + HiveLocationRegistry.INSTANCE.lineageCount()
                        + " (see server log for details)"
                ),
                false
            );
        return 1;
    }

    private static int forceQueenlessAdvance(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var lineageId = resolveLineageArg(ctx);
        var advanced = com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask.forceAdvance(
            ctx.getSource().getServer(),
            lineageId
        );
        ctx.getSource()
            .sendSuccess(
                () -> Component.literal("Queenless maturation force-advanced " + advanced + " location(s) in lineage " + lineageId),
                true
            );
        return advanced;
    }

    private static int inspectQueenlessMaturation(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx) {
        var server = ctx.getSource().getServer();
        var stageInterval = HiveLocationRegistry.INSTANCE.config().protoHiveStageInterval();
        var currentTick = server.overworld().getGameTime();
        var reported = 0;

        for (var factionId : Alien.MOD.factions().getAllIds()) {
            if (!LineageIds.isLineageId(factionId)) {
                continue;
            }
            var faction = Alien.MOD.factions().get(factionId);
            if (faction == null || !(faction.data() instanceof LineageFactionData lineage)) {
                continue;
            }
            if (lineage.empressId() != null || lineage.pendingEmpressEmergence()) {
                continue;
            }

            for (var location : lineage.locationsById().values()) {
                if (!location.isAlive()) {
                    continue;
                }
                var leaderId = location.leadership().getLeaderIdOrNull();
                var leader = com.alien.common.gameplay.hive.lifecycle.QueenlessMaturationTask.peekLeader(server, location);
                var ticksSinceAdvance = location.queenlessMaturationLastAdvanceTick() == Long.MIN_VALUE
                    ? -1
                    : currentTick - location.queenlessMaturationLastAdvanceTick();
                var ticksUntilNext = ticksSinceAdvance < 0 ? -1 : Math.max(0, stageInterval - ticksSinceAdvance);

                final var localFactionId = factionId;
                final var localLeaderId = leaderId;
                final var localLeader = leader;
                final var localUntil = ticksUntilNext;
                ctx.getSource()
                    .sendSuccess(
                        () -> Component.literal(
                            "  lineage=" + localFactionId
                                + " location=" + location.id()
                                + " leader=" + localLeaderId
                                + " type=" + (localLeader == null
                                    ? "(unloaded)"
                                    : localLeader.getType().builtInRegistryHolder().key().location())
                                + " ticksUntilNextAdvance=" + (localUntil < 0 ? "(timer reset on next scan)" : localUntil)
                        ),
                        false
                    );
                reported++;
            }
        }

        var finalReported = reported;
        ctx.getSource()
            .sendSuccess(() -> Component.literal("Queenless maturation: " + finalReported + " location(s) eligible"), false);
        return reported;
    }

}
