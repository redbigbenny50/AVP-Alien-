package com.alien;

import com.alien.common.data.AlienReloadListeners;
import com.alien.common.data.fixer.migration.AlienDataMigrations;
import com.alien.common.gameplay.advancement.AlienAdvancementEvents;
import com.alien.common.gameplay.entity.dismemberment.AlienLimbDefinitions;
import com.alien.common.gameplay.entity.dismemberment.AlienLimbDrops;
import com.alien.common.gameplay.hive.lifecycle.QueenSettlementDetector;
import com.alien.common.gameplay.hive.location.HiveLocationRegistry;
import com.alien.common.gameplay.level.saveddata.QueenSpawnChunkData;
import com.alien.common.network.AlienNetworking;
import com.alien.common.network.HeadAttachmentSync;
import com.alien.common.property.AlienPropertyAccess;
import com.alien.common.registry.GrowthStageRegistry;
import com.alien.common.registry.InfectionRegistry;
import com.alien.common.registry.init.AlienArmorMaterials;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import com.alien.common.registry.init.AlienCommands;
import com.alien.common.registry.init.AlienCompostingChances;
import com.alien.common.registry.init.AlienDataSyncKeys;
import com.alien.common.registry.init.AlienDecoratedPotPatterns;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienFactionDataTypes;
import com.alien.common.registry.init.AlienGameEvents;
import com.alien.common.registry.init.AlienGameRules;
import com.alien.common.registry.init.AlienMobEffects;
import com.alien.common.registry.init.AlienParticleTypes;
import com.alien.common.registry.init.AlienPotions;
import com.alien.common.registry.init.AlienSoundEvents;
import com.alien.common.registry.init.block.AberrantAlienChitinBlocks;
import com.alien.common.registry.init.block.AberrantAlienResinBlocks;
import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.common.registry.init.block.AlienChitinBlocks;
import com.alien.common.registry.init.block.AlienResinBlocks;
import com.alien.common.registry.init.block.IrradiatedAlienChitinBlocks;
import com.alien.common.registry.init.block.IrradiatedAlienResinBlocks;
import com.alien.common.registry.init.block.NetherAlienChitinBlocks;
import com.alien.common.registry.init.block.NetherAlienResinBlocks;
import com.alien.common.registry.init.creative_mode_tab.AlienCreativeModeTabs;
import com.alien.common.registry.init.item.AlienArmorItems;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.init.item.AlienSpawnEggItems;
import com.alien.common.registry.init.item.block.AberrantAlienChitinBlockItems;
import com.alien.common.registry.init.item.block.AberrantAlienResinBlockItems;
import com.alien.common.registry.init.item.block.AlienBlockItems;
import com.alien.common.registry.init.item.block.AlienChitinBlockItems;
import com.alien.common.registry.init.item.block.AlienResinBlockItems;
import com.alien.common.registry.init.item.block.IrradiatedAlienChitinBlockItems;
import com.alien.common.registry.init.item.block.IrradiatedAlienResinBlockItems;
import com.alien.common.registry.init.item.block.NetherAlienChitinBlockItems;
import com.alien.common.registry.init.item.block.NetherAlienResinBlockItems;
import com.blib.api.BLibAPI;
import com.blib.api.common.mod.v1.BLibMod;
import net.minecraft.core.RegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class Alien {

    public static final String MOD_ID = "avp_alien";

    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static final BLibMod MOD = BLibAPI.createMod(MOD_ID);

    public static void initialize() {
        LOGGER.info("Initializing AVP (Alien) for mod loader '{}'", BLibAPI.getModLoaderType());

        AlienPropertyAccess.INSTANCE.save();

        MOD.initialize(Alien::runInitialization);
    }

    private static void runInitialization() {
        // The capture chain as one of BLib's shared holds (a thawing yautja over 15% health breaks out of it).
        com.alien.common.gameplay.capture.CaptureChainBinding.register();

        // No dependencies.
        AlienBlocks.initialize();
        AlienChitinBlocks.initialize();
        AlienResinBlocks.initialize();
        NetherAlienChitinBlocks.initialize();
        NetherAlienResinBlocks.initialize();
        AberrantAlienChitinBlocks.initialize();
        AberrantAlienResinBlocks.initialize();
        IrradiatedAlienChitinBlocks.initialize();
        IrradiatedAlienResinBlocks.initialize();
        // Basalt/netherrack stairs, slabs and walls for burnt and frozen resin.
        com.alien.common.registry.init.block.BurntResinBlocks.initialize();
        // Resin facades (BLib facade shapes): one neutral set plus one per strain.
        com.alien.common.registry.init.block.AlienFacades.initialize();
        AlienItems.initialize();

        AlienEntityTypes.initialize();
        AlienSoundEvents.initialize();

        // Depends on blocks.
        AlienBlockItems.initialize();
        AlienChitinBlockItems.initialize();
        AlienResinBlockItems.initialize();
        NetherAlienChitinBlockItems.initialize();
        NetherAlienResinBlockItems.initialize();
        AberrantAlienChitinBlockItems.initialize();
        AberrantAlienResinBlockItems.initialize();
        IrradiatedAlienChitinBlockItems.initialize();
        IrradiatedAlienResinBlockItems.initialize();
        com.alien.common.registry.init.item.block.BurntResinBlockItems.initialize();
        // Resin (one per strain) and chitin signs and hanging signs. Decorative, not hive resin.
        com.alien.common.registry.init.AlienSigns.initialize();
        // Depends on sound events.
        AlienArmorMaterials.initialize();
        // Depends on armor materials.
        AlienArmorItems.initialize();
        // Depends on entity types.
        AlienSpawnEggItems.initialize();
        // Depends on blocks.
        AlienBlockEntityTypes.initialize();
        // Depends on blocks, items, block items, etc.
        AlienCreativeModeTabs.initialize();

        AlienGameEvents.initialize();
        AlienGameRules.initialize();
        AlienMobEffects.initialize();
        AlienParticleTypes.initialize();

        // Depends on mob effects and items.
        AlienPotions.initialize();

        // Functionality
        AlienDecoratedPotPatterns.initialize();
        AlienCompostingChances.initialize();
        AlienDataSyncKeys.initialize();
        com.alien.common.registry.init.AlienDataStoreTypes.initialize();
        AlienFactionDataTypes.initialize();

        // Depends on entity types.
        AlienLimbDefinitions.initialize();
        AlienLimbDrops.initialize();

        AlienCommands.initialize();

        // The settings screen (/avp alien settings) and the strain bonuses it sets.
        com.alien.common.config.AlienStrainConfig.load();
        com.alien.common.settings.AlienSettings.register();

        // Networking: hive inspection payloads (request/reply) for the engine workspace inspector.
        AlienNetworking.initialize();

        // Facehugger head-attachment data: join/reload sync of the datapack-driven head profiles to clients.
        HeadAttachmentSync.initialize();

        // Data Migration
        AlienDataMigrations.initialize();

        // Listeners/Events
        AlienReloadListeners.initialize();
        AlienAdvancementEvents.initialize();
        com.alien.common.gameplay.hive.war.AlienTerritoryWarSystem.initialize();

        MOD.events().postLevelTick().register(Alien::tickHiveRegistry);
        MOD.events().postLevelTick().register(Alien::tickQueenSpawnCooldown);
        // Facehuggers that went through a portal or a logout with their player go back on the player's face.
        MOD.events()
            .postLevelTick()
            .register(com.alien.common.gameplay.entity.living.alien.parasite.HuggerTravel::tickLevel);
        // Peaceful: every alien goes into stasis as data and comes back where it was afterwards.
        MOD.events().postLevelTick().register(com.alien.common.gameplay.hive.lifecycle.PeacefulStasis::tick);
        // A daughter frozen past the simulation distance is sent on by founder convoy, so she never sits in limbo.
        MOD.events().postLevelTick().register(com.alien.common.gameplay.hive.lifecycle.TravellingDaughters::tick);
        // Hive claims are hidden from the map and claim messages on peaceful. Display only: the claims are untouched.
        com.blib.api.common.territory.v1.BLibClaimVisibility.register(
            (level, factionId) -> !MOD_ID.equals(factionId.getNamespace())
                || !com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.isPeaceful(level)
        );
        MOD.events().onTagsUpdated().register(Alien::onTagsUpdated);

        MOD.events().onFactionsLoaded().register(Alien::rebuildHiveRegistryFromFactions);
        MOD.events().onServerStopping().register(server -> com.alien.common.network.handler.HiveRenderToggleHandler.clearAll());
        // A diagnostic left running must not carry into the next single-player world; it ends with its report.
        MOD.events().onServerStopping().register(server -> {
            com.alien.common.gameplay.hive.diag.WideDiagProfiler.onServerStopping(server);
            com.alien.common.gameplay.hive.diag.DiagProfiler.onServerStopping(server);
        });
        MOD.events().onServerStarting().register(server -> SERVER_IN_THIS_JVM = true);
        MOD.events().onServerStopped().register(server -> SERVER_IN_THIS_JVM = false);
        MOD.events().onServerStopped().register(server -> HiveLocationRegistry.INSTANCE.clear());
        MOD.events()
            .onServerStopped()
            .register(
                server -> com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity.clearAwaitingRegistry()
            );
        MOD.events().onServerStopped().register(server -> com.alien.common.gameplay.hive.structure.HivePieceRegistry.INSTANCE.clear());
        // Read the 48 hive piece templates at server start, not on the first hive tick in play.
        MOD.events().onServerStarted().register(server -> com.alien.common.gameplay.hive.structure.HivePieceRegistry.get(server));

        // Hive: defensive cleanup when any lineage faction is removed.
        MOD.events()
            .onFactionRemove()
            .register(com.alien.common.gameplay.hive.lifecycle.HiveFactionRemoveListener::onFactionRemoved);
        MOD.events().onServerStopped().register(server -> QueenSettlementDetector.clear());
        MOD.events()
            .onServerStopped()
            .register(server -> com.alien.common.gameplay.hive.convoy.ReinforcementDispatcher.clear());
        MOD.events()
            .onServerStopped()
            .register(server -> com.alien.common.gameplay.hive.convoy.ConvoyBossBars.clear());
        MOD.events()
            .onServerStopped()
            .register(server -> com.alien.common.gameplay.hive.empress.EmpressEmergenceRitual.clear());
        // Game-time caches that must not carry into the next single-player world.
        MOD.events().onServerStopped().register(server -> {
            com.alien.common.gameplay.resonance.Resonance.clear();
            com.alien.common.gameplay.radiation.IrradiatedExposureTask.clear();
            com.alien.common.gameplay.hive.structure.HostEggFerryTask.clear();
            com.alien.common.gameplay.entity.living.alien.xenomorph.ai.egg.EggSpotClaims.clear();
            com.alien.common.gameplay.block.entity.capture.anchor.AnchorIndex.clear();
            com.alien.common.gameplay.hive.war.WarSimulation.clear();
            com.alien.common.gameplay.hive.tick.HiveTerritoryAggroTask.clearForServerStop();
            com.alien.common.gameplay.item.JellyConsumption.clear();
            com.alien.common.gameplay.hive.containment.ContainmentDetector.clear();
            com.alien.common.gameplay.hive.command.HiveDebugCommands.clearPendingWipes();
            com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle.clear();
            com.alien.common.gameplay.hive.party.HostStruggle.clear();
            com.alien.common.gameplay.hive.party.AttackPartyDispatch.clearForServerStop();
            com.alien.common.gameplay.hive.economy.HiveBalanceTask.clear();
            com.alien.common.gameplay.hive.lifecycle.SpreadZoneCheck.clear();
            com.alien.common.gameplay.hive.lifecycle.TravellingDaughters.clear();
            com.alien.common.gameplay.hive.structure.carve.CarveSiteWork.clearForServerStop();
            com.alien.common.gameplay.hive.convoy.ConvoyMemberTracker.clearForServerStop();
            com.alien.common.gameplay.hive.lifecycle.IrradiatedConversionSweep.clearForServerStop();
            com.alien.common.gameplay.hive.empress.EmpressCandidatePicker.clearForServerStop();
            com.alien.common.gameplay.entity.living.alien.parasite.facehugger.Facehugger.clearBoundScent();
            com.alien.common.gameplay.entity.living.alien.parasite.HuggerTravel.clear();
            com.alien.common.gameplay.capture.CaptureHoldManager.clear();
            com.alien.common.gameplay.capture.MobChainManager.clear();
            com.alien.common.gameplay.hive.empress.EndEmpressDuel.clear();
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenIncapacitationManager.clearForServerStop();
            // Debug logging is per session: off again for the next single-player world.
            com.alien.common.gameplay.hive.spawning.HiveLoadedSpawner.DEBUG_SPAWN_REJECTS = false;
            // Let go of the stopped server so a quit single-player world isn't kept in memory.
            configLoadedFor = null;
            currentServer = null;
        });

        // A player who logs out mid-struggle is never ticked again; end the struggle so the boss bar and the carrier's
        // slowdown are released.
        MOD.events().onEntityRemove().register((entity, reason) -> {
            // A facehugger stays on the player's face through a dimension change or a logout (HuggerTravel). Runs
            // before vanilla drops the player's passengers.
            if (entity instanceof net.minecraft.server.level.ServerPlayer leavingPlayer) {
                com.alien.common.gameplay.entity.living.alien.parasite.HuggerTravel.onPlayerRemoved(leavingPlayer, reason);
            }

            if (
                entity instanceof net.minecraft.server.level.ServerPlayer player
                    && reason == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_WITH_PLAYER
            ) {
                com.alien.common.gameplay.hive.party.HostStruggle.end(player);
                com.alien.common.gameplay.entity.living.alien.parasite.HuggerStruggle.end(player);
            }

            // An alien unloading has already been saved with its stillness anchor (load() puts it back), so drop the
            // in-memory copy; otherwise the map keeps one entry per alien that ever unloaded. Not on a dimension
            // change: the copy in the new dimension has the same id and has already loaded its anchor.
            if (
                entity instanceof com.alien.common.gameplay.entity.living.alien.Alien unloadedAlien
                    && !unloadedAlien.level().isClientSide
                    && (reason == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_TO_CHUNK
                        || reason == net.minecraft.world.entity.Entity.RemovalReason.UNLOADED_WITH_PLAYER)
            ) {
                com.alien.common.gameplay.hive.containment.ContainmentDetector.forget(unloadedAlien.getUUID());
            }

            // A queen or empress leaving the world any way (discarded, handed to a convoy, captured, unloaded, changing
            // dimension) takes her incapacitation bar off players' screens; only her death did.
            if (
                entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.queen.Queen queen
                    && !queen.level().isClientSide
            ) {
                queen.getIncapacitationManager().onRemoved();
            } else if (
                entity instanceof com.alien.common.gameplay.entity.living.alien.xenomorph.empress.Empress empress
                    && !empress.level().isClientSide
            ) {
                empress.getIncapacitationManager().onRemoved();
            }
        });

        // Variant-faction join for every alien loaded from disk (finalizeSpawn covers fresh spawns). Idempotent.
        MOD.events().onEntityLoad().register(Alien::onAlienEntityLoaded);

        // Chunk-load listeners are safe (BLib queues them to run between ticks), but resin decoration polls from
        // HiveLocationLoadedTickTask (ResinDecorator.sweepLoaded) by choice rather than listening for chunk loads.
    }

    private static void onAlienEntityLoaded(net.minecraft.world.entity.Entity entity) {
        if (entity instanceof com.alien.common.gameplay.entity.living.alien.Alien alien) {
            alien.applyPendingContainmentAnchor();
            alien.getHiveManager().ensureVariantFactionMembership();
            com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.recoverLoadedAlien(entity);
        }
    }

    public static void rebuildHiveRegistryFromFactions(MinecraftServer server) {
        // Convert legacy avp_alien:hive/* factions to the lineage + location structure. Idempotent.
        com.alien.common.gameplay.hive.migration.OldHiveMigrator.run(server);
        com.alien.common.gameplay.claim.LegacyPlayerClaimMigration.migrateToBLib(server);
        HiveLocationRegistry.INSTANCE.rebuildFromFactions();
        // The second rebuild only picks up factions the recovery just created, so skip it when nothing was repaired.
        if (com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.detectAndRecover(server)) {
            HiveLocationRegistry.INSTANCE.rebuildFromFactions();
        }
        HiveLocationRegistry.INSTANCE.repairTerritoryClaims(server);
        // Vats in spawn and force-loaded chunks joined before this; give them their hive strain now.
        com.alien.common.gameplay.block.entity.jelly.JellyVatBlockEntity.onHiveRegistryBuilt(server);
    }

    /** The server whose hive config has been read. Identity-compared, so a new server object re-reads the file. */
    private static @org.jetbrains.annotations.Nullable MinecraftServer configLoadedFor;

    /**
     * The running server, kept so code with no server in scope can ask whether we are shutting down. Set from the hive
     * tick; a stopped server answers {@code isRunning() == false}, which is what callers want. Cleared once the server
     * has stopped, so a quit single-player world is not kept in memory.
     */
    private static @org.jetbrains.annotations.Nullable MinecraftServer currentServer;

    /**
     * Whether the server is tearing down. Read by the entity-unload mixin, which must not virtualize hive members
     * during shutdown. {@code isRunning()} goes false at {@code halt}, before the final save and the shutdown chunk
     * unloads.
     */
    public static boolean isShuttingDown() {
        var server = currentServer;
        return server != null && !server.isRunning();
    }

    /** Per-tick hive driver. Overworld only, so it runs once per server tick; the registry covers all dimensions. */
    private static void tickHiveRegistry(Level level) {
        if (level.isClientSide || !level.dimension().equals(Level.OVERWORLD)) {
            return;
        }

        var server = level.getServer();

        if (server != null) {
            currentServer = server;

            // Stamp each player's surroundings as visited. Once a second is plenty for a signal measured in days.
            if (level.getGameTime() % 20L == 0L) {
                for (var player : server.getPlayerList().getPlayers()) {
                    if (player.level() instanceof net.minecraft.server.level.ServerLevel playerLevel) {
                        com.alien.common.gameplay.hive.containment.ContainmentDetector.stampPlayerVisit(
                            playerLevel,
                            player.chunkPosition(),
                            playerLevel.getGameTime()
                        );
                    }
                }
            }

            // Load the config once per server object, so a single-player world reopened re-reads the file.
            if (configLoadedFor != server) {
                configLoadedFor = server;
                com.alien.common.gameplay.hive.config.HiveConfigFile.load(server);
                // Apply settings-screen changes that waited for this restart. Before anything reads the config, so the
                // server starts on the saved values (old hives below take the build-free setting from them).
                com.blib.api.common.settings.v1.BLibSettings.applyPending(server, "alien");
                // Hives from saves made before each hive kept its own build-free mode take the current setting.
                var buildFreeSetting = com.alien.common.gameplay.hive.config.BuildFreeMode.isEnabled();
                for (var legacy : HiveLocationRegistry.INSTANCE.all()) {
                    legacy.resolveLegacyBuildFree(buildFreeSetting);
                }
            }

            // Hives are dormant on peaceful: their members are in stasis, and a running hive would spawn aliens back.
            if (!com.alien.common.gameplay.hive.lifecycle.PeacefulStasis.isPeaceful(level)) {
                HiveLocationRegistry.INSTANCE.tick(server);
                com.alien.common.gameplay.hive.bootstrap.RoyalBootstrapResolver.tick(server);
            }
            com.alien.common.network.handler.HiveRenderToggleHandler.tick(server);
            com.alien.common.gameplay.hive.migration.LegacyHiveRecovery.tickPlayerMessages(server);
        }
    }

    private static void tickQueenSpawnCooldown(Level level) {
        if (level.isClientSide) {
            return;
        }

        QueenSpawnChunkData.getOrCreate(level)
            .ifSome(QueenSpawnChunkData::tick);

        if (level instanceof net.minecraft.server.level.ServerLevel serverLevel) {
            com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenNaturalSpawnTask.tick(serverLevel);
        }
    }

    private static void onTagsUpdated(RegistryAccess registryAccess, boolean fromClientPacket) {
        com.alien.common.gameplay.entity.living.alien.xenomorph.Xenomorph.forgetRazorWireTag();

        // A data pack reload may change the hive piece templates: read again on next use.
        if (!fromClientPacket) {
            com.alien.common.gameplay.hive.structure.HivePieceRegistry.INSTANCE.markStale();
        }

        // In single player the client's copy of the tags arrives on the render thread while the server thread reads
        // these maps, and rebuilding them there raced it. The server in this JVM has already built them from the same
        // tags, so the client skips it; a client on a remote server still builds its own.
        if (fromClientPacket && SERVER_IN_THIS_JVM) {
            return;
        }

        GrowthStageRegistry.rebuildLookupMappings();
        InfectionRegistry.rebuildLookupMappings();
    }

    /** Whether a server (dedicated or single player) is running in this JVM; see onTagsUpdated. */
    private static volatile boolean SERVER_IN_THIS_JVM;
}
