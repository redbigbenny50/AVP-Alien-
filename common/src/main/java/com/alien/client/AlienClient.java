package com.alien.client;

import com.alien.Alien;
import com.alien.AlienResources;
import com.alien.client.particle.AcidParticleProvider;
import com.alien.client.particle.BlueAcidParticleProvider;
import com.alien.client.particle.IrradiatedAcidParticleProvider;
import com.alien.client.render.armor.AberrantChitinArmorRenderer;
import com.alien.client.render.armor.ChitinArmorRenderer;
import com.alien.client.render.armor.IrradiatedChitinArmorRenderer;
import com.alien.client.render.armor.NetherChitinArmorRenderer;
import com.alien.client.render.armor.PlatedAberrantChitinArmorRenderer;
import com.alien.client.render.armor.PlatedChitinArmorRenderer;
import com.alien.client.render.armor.PlatedIrradiatedChitinArmorRenderer;
import com.alien.client.render.armor.PlatedNetherChitinArmorRenderer;
import com.alien.client.render.block.AnchorBlockEntityRenderer;
import com.alien.client.render.block.CrusherHeadBlockEntityRenderer;
import com.alien.client.render.block.JellyVatBlockEntityRenderer;
import com.alien.client.render.block.QueenHeadBlockEntityRenderer;
import com.alien.client.render.block.ResinContainerBlockEntityRenderer;
import com.alien.client.render.block.XenomorphHeadBlockEntityRenderer;
import com.alien.client.render.dismemberment.PraetorianRenderedLimbPicker;
import com.alien.client.render.entity.AcidRenderer;
import com.alien.client.render.entity.AcidSpitRenderer;
import com.alien.client.render.entity.AdolescentRenderer;
import com.alien.client.render.entity.BoilerRenderer;
import com.alien.client.render.entity.BursterRenderer;
import com.alien.client.render.entity.CarrierRenderer;
import com.alien.client.render.entity.ChestbursterRenderer;
import com.alien.client.render.entity.ChrysalisRenderer;
import com.alien.client.render.entity.CrusherRenderer;
import com.alien.client.render.entity.DroneRenderer;
import com.alien.client.render.entity.EmpressOvipositorRenderer;
import com.alien.client.render.entity.EmpressRenderer;
import com.alien.client.render.entity.HarbingerRenderer;
import com.alien.client.render.entity.OvipositorRenderer;
import com.alien.client.render.entity.OvomorphRenderer;
import com.alien.client.render.entity.PraetorianRenderer;
import com.alien.client.render.entity.PredalienAdolescentRenderer;
import com.alien.client.render.entity.PredalienChestbursterRenderer;
import com.alien.client.render.entity.PredalienRenderer;
import com.alien.client.render.entity.ProwlerRenderer;
import com.alien.client.render.entity.QueenRenderer;
import com.alien.client.render.entity.RavagerRenderer;
import com.alien.client.render.entity.RazorClawRenderer;
import com.alien.client.render.entity.RoyalCocoonRenderer;
import com.alien.client.render.entity.RunnerRenderer;
import com.alien.client.render.entity.SpitterRenderer;
import com.alien.client.render.entity.WarriorRenderer;
import com.alien.client.render.entity.parasite.facehugger.FacehuggerRenderer;
import com.alien.client.render.item.AberrantResinContainerItemRenderer;
import com.alien.client.render.item.AnchorItemRenderer;
import com.alien.client.render.item.InhibitorItemRenderer;
import com.alien.client.render.item.IrradiatedResinContainerItemRenderer;
import com.alien.client.render.item.NetherResinContainerItemRenderer;
import com.alien.client.render.item.ResinContainerItemRenderer;
import com.alien.client.render.item.TrackerItemRenderer;
import com.alien.common.registry.init.AlienBlockEntityTypes;
import com.alien.common.registry.init.AlienEntityTypes;
import com.alien.common.registry.init.AlienParticleTypes;
import com.alien.common.registry.init.block.AberrantAlienResinBlocks;
import com.alien.common.registry.init.block.AlienBlocks;
import com.alien.common.registry.init.block.AlienResinBlocks;
import com.alien.common.registry.init.block.IrradiatedAlienResinBlocks;
import com.alien.common.registry.init.block.NetherAlienResinBlocks;
import com.alien.common.registry.init.item.AlienArmorItems;
import com.alien.common.registry.init.item.AlienItems;
import com.alien.common.registry.init.item.AlienXenomorphHeadItems;
import com.alien.common.registry.init.item.block.AlienBlockItems;
import com.alien.compatibility.blib_engine.BLibEngine;
import com.blib.api.client.mod.v1.BLibClientMod;
import com.blib.api.common.dismemberment.v1.hitbox.LimbHitPredictionRegistry;
import com.blib.api.common.registry.v1.BLibHolder;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.Item;

import java.util.List;

public class AlienClient {

    private static final BLibClientMod MOD = BLibClientMod.createFor(Alien.MOD);

    public static void initialize() {
        // Oct 24 - JEI, REI and EMI pages (drops, infections) through BLib's viewers.
        com.alien.client.compat.AlienViewers.register();
        com.alien.client.compat.AlienFacadeInfo.register();

        // Lets /avp hive diag anim start the client-side track log as well as the server-side branch log.
        com.alien.common.gameplay.hive.diag.AnimationDiag.clientWatchHook =
            (uuid, ticks) -> com.alien.client.animation.ClientTrackDiag.watch(uuid, ticks);

        MOD.initialize(AlienClient::runInitialization);
    }

    private static void runInitialization() {
        registerArmorRenderers();
        registerBlockRenderLayers();
        registerEntityRenderers();
        registerItemRenderers();
        registerBlockEntityRenderers();
        registerParticleProviderFactories();
        LimbHitPredictionRegistry.registerClientProvider(new PraetorianRenderedLimbPicker());

        // Engine workspace: add hive-specific inspector sections under the generic faction inspector so picking an AVP
        // faction in the FactionBrowser reveals biomass/jelly/caste/territory/leadership/vigilance data.
        BLibEngine.registerInspectorSections();

        // ReMorphed / Walkers: animate our mobs when a player is morphed into one. Does nothing without Walkers.
        com.alien.compatibility.walkers.client.WalkersShapeAnimations.register();

        // Nov 29 - the alien (cults) page of BLib's faction hub.
        AlienFactionHub.register(MOD);
    }

    private static void registerArmorRenderers() {
        MOD.registries()
            .registerArmorRenderer(
                AberrantChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.ABERRANT_CHITIN_HELMET,
                    AlienArmorItems.ABERRANT_CHITIN_CHESTPLATE,
                    AlienArmorItems.ABERRANT_CHITIN_LEGGINGS,
                    AlienArmorItems.ABERRANT_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                ChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.CHITIN_HELMET,
                    AlienArmorItems.CHITIN_CHESTPLATE,
                    AlienArmorItems.CHITIN_LEGGINGS,
                    AlienArmorItems.CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                IrradiatedChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.IRRADIATED_CHITIN_HELMET,
                    AlienArmorItems.IRRADIATED_CHITIN_CHESTPLATE,
                    AlienArmorItems.IRRADIATED_CHITIN_LEGGINGS,
                    AlienArmorItems.IRRADIATED_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                NetherChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.NETHER_CHITIN_HELMET,
                    AlienArmorItems.NETHER_CHITIN_CHESTPLATE,
                    AlienArmorItems.NETHER_CHITIN_LEGGINGS,
                    AlienArmorItems.NETHER_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                PlatedAberrantChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.PLATED_ABERRANT_CHITIN_HELMET,
                    AlienArmorItems.PLATED_ABERRANT_CHITIN_CHESTPLATE,
                    AlienArmorItems.PLATED_ABERRANT_CHITIN_LEGGINGS,
                    AlienArmorItems.PLATED_ABERRANT_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                PlatedChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.PLATED_CHITIN_HELMET,
                    AlienArmorItems.PLATED_CHITIN_CHESTPLATE,
                    AlienArmorItems.PLATED_CHITIN_LEGGINGS,
                    AlienArmorItems.PLATED_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                PlatedIrradiatedChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.PLATED_IRRADIATED_CHITIN_HELMET,
                    AlienArmorItems.PLATED_IRRADIATED_CHITIN_CHESTPLATE,
                    AlienArmorItems.PLATED_IRRADIATED_CHITIN_LEGGINGS,
                    AlienArmorItems.PLATED_IRRADIATED_CHITIN_BOOTS
                )
            );
        MOD.registries()
            .registerArmorRenderer(
                PlatedNetherChitinArmorRenderer::new,
                List.of(
                    AlienArmorItems.PLATED_NETHER_CHITIN_HELMET,
                    AlienArmorItems.PLATED_NETHER_CHITIN_CHESTPLATE,
                    AlienArmorItems.PLATED_NETHER_CHITIN_LEGGINGS,
                    AlienArmorItems.PLATED_NETHER_CHITIN_BOOTS
                )
            );
    }

    private static void registerBlockRenderLayers() {
        // Nov 4 - resin facades: the frame has see-through gaps (BLib's facade model draws in this layer).
        for (var facade : com.alien.common.registry.init.block.AlienFacades.all()) {
            MOD.registries().registerBlockRenderLayer(facade, RenderType.cutout());
        }

        MOD.registries().registerBlockRenderLayer(AlienResinBlocks.RESIN_VEIN, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(AlienResinBlocks.RESIN_WEB, RenderType.translucent());

        MOD.registries().registerBlockRenderLayer(NetherAlienResinBlocks.NETHER_RESIN_VEIN, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(NetherAlienResinBlocks.NETHER_RESIN_WEB, RenderType.translucent());

        MOD.registries().registerBlockRenderLayer(AberrantAlienResinBlocks.ABERRANT_RESIN_VEIN, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(AberrantAlienResinBlocks.ABERRANT_RESIN_WEB, RenderType.translucent());

        MOD.registries().registerBlockRenderLayer(IrradiatedAlienResinBlocks.IRRADIATED_RESIN_VEIN, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(IrradiatedAlienResinBlocks.IRRADIATED_RESIN_WEB, RenderType.translucent());

        MOD.registries().registerBlockRenderLayer(AlienBlocks.ROYAL_JELLY_BLOCK, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(AlienBlocks.SCOURGE_JELLY_BLOCK, RenderType.translucent());
        MOD.registries().registerBlockRenderLayer(AlienBlocks.IRRADIATED_JELLY_BLOCK, RenderType.translucent());
    }

    private static void registerEntityRenderers() {
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_BOILER, BoilerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_CARRIER, CarrierRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_CHRYSALIS, ChrysalisRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_CRUSHER, CrusherRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_DRONE, DroneRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_HARBINGER, HarbingerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_PRAETORIAN, PraetorianRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_PREDALIEN, PredalienRenderer::new);
        MOD.registries()
            .registerEntityRenderer(
                AlienEntityTypes.ABERRANT_PREDALIEN_ADOLESCENT,
                PredalienAdolescentRenderer::new
            );
        MOD.registries()
            .registerEntityRenderer(
                AlienEntityTypes.ABERRANT_PREDALIEN_CHESTBURSTER,
                PredalienChestbursterRenderer::new
            );
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_PROWLER, ProwlerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_RAZOR_CLAW, RazorClawRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_RAVAGER, RavagerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_QUEEN, QueenRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_EMPRESS, EmpressRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_BURSTER, BursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_RUNNER, RunnerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_SPITTER, SpitterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_WARRIOR, WarriorRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ACID, AcidRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ACID_SPIT, AcidSpitRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.BOILER, BoilerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.CARRIER, CarrierRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.CHRYSALIS, ChrysalisRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.CRUSHER, CrusherRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.DRONE, DroneRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.EMPRESS, EmpressRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.HARBINGER, HarbingerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_CARRIER, CarrierRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_CHRYSALIS, ChrysalisRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_CRUSHER, CrusherRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_DRONE, DroneRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_PRAETORIAN, PraetorianRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_PREDALIEN, PredalienRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_PROWLER, ProwlerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_HARBINGER, HarbingerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_RAZOR_CLAW, RazorClawRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_RAVAGER, RavagerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_QUEEN, QueenRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_EMPRESS, EmpressRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_BURSTER, BursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_RUNNER, RunnerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_WARRIOR, WarriorRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_BOILER, BoilerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_CARRIER, CarrierRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_CHRYSALIS, ChrysalisRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_CRUSHER, CrusherRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_DRONE, DroneRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_HARBINGER, HarbingerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_PRAETORIAN, PraetorianRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_PREDALIEN, PredalienRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_PREDALIEN_ADOLESCENT, PredalienAdolescentRenderer::new);
        MOD.registries()
            .registerEntityRenderer(
                AlienEntityTypes.NETHER_PREDALIEN_CHESTBURSTER,
                PredalienChestbursterRenderer::new
            );
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_PROWLER, ProwlerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_RAZOR_CLAW, RazorClawRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_RAVAGER, RavagerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_QUEEN, QueenRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_EMPRESS, EmpressRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_BURSTER, BursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_RUNNER, RunnerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_SPITTER, SpitterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_SPITTER, SpitterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_WARRIOR, WarriorRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.OVIPOSITOR, OvipositorRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.EMPRESS_OVIPOSITOR, EmpressOvipositorRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_COCOON, RoyalCocoonRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ABERRANT_ROYAL_COCOON, RoyalCocoonRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.NETHER_ROYAL_COCOON, RoyalCocoonRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.IRRADIATED_ROYAL_COCOON, RoyalCocoonRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.PRAETORIAN, PraetorianRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.PREDALIEN, PredalienRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.PREDALIEN_ADOLESCENT, PredalienAdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.PREDALIEN_CHESTBURSTER, PredalienChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.PROWLER, ProwlerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.RAZOR_CLAW, RazorClawRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.RAVAGER, RavagerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.QUEEN, QueenRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_ABERRANT_ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_ABERRANT_CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_ABERRANT_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_ABERRANT_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_NETHER_ADOLESCENT, AdolescentRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_NETHER_CHESTBURSTER, ChestbursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_NETHER_FACEHUGGER, FacehuggerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_NETHER_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.ROYAL_OVOMORPH, OvomorphRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.BURSTER, BursterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.RUNNER, RunnerRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.SPITTER, SpitterRenderer::new);
        MOD.registries().registerEntityRenderer(AlienEntityTypes.WARRIOR, WarriorRenderer::new);
    }

    private static void registerItemRenderers() {
        AlienXenomorphHeadItems.ALL.forEach(entry -> {
            registerAsset(entry.head(), entry.itemPath());

            // Nov 4 - trophy-only castes (burster, boiler) have no shield.
            if (!entry.hasShield()) {
                return;
            }

            // Nov 1 - castes whose shield has its own Blockbench model use AzItemRenderer, so the held and blocking
            // positions authored in Blockbench are what the game shows. The rest stay on the geo-bone templates until
            // their models are made.
            if (OWN_MODEL_SHIELDS.contains(entry.modelPath())) {
                var model = entry.modelPath();
                var texture = entry.texturePath();
                MOD.registries()
                    .registerItemRenderer(
                        entry.headShield(),
                        name -> () -> new com.alien.client.render.item.XenomorphHeadShieldItemRenderer(model, texture)
                    );
                // ⚠ Nov 1: NOT entry.headShield().get() here - on NeoForge this runs while mods are being CONSTRUCTED,
                // before any item is registered, and resolving the holder crashed the game ("Trying to access unbound
                // value: avp_alien:drone_head_shield"). Queued instead; see registerShieldBlockingProperties.
                PENDING_BLOCKING_SHIELDS.add(entry.headShield());
            } else {
                registerAsset(entry.headShield(), entry.shieldItemPath());
            }
        });
        registerAsset(AlienItems.JELLY_VAT, "jelly_vat");

        // ANCHOR, INHIBITOR AND TRACKER USE AzItemRenderer INSTEAD, not the geo-bone/template path above.
        // The template renderer replaces vanilla display handling with BLib's own transform system - block
        // units instead of sixteenths, no implicit centring - so every Blockbench value has to be re-derived by
        // hand, per item, per context. AzItemRenderer leaves vanilla's display block alone, so models/item/*.json
        // is the raw Blockbench export and behaves as previewed. Animation still works through it.
        // ⚠ THE CONTAINERS NEED AN ITEM RENDERER TOO. Their model is builtin/entity, so registering only the
        // BlockEntityRenderer left the ITEM form with nothing to draw it - invisible in the GUI and in hand.
        MOD.registries()
            .registerItemRenderer(AlienBlockItems.RESIN_CONTAINER, name -> ResinContainerItemRenderer::new);
        MOD.registries()
            .registerItemRenderer(AlienBlockItems.NETHER_RESIN_CONTAINER, name -> NetherResinContainerItemRenderer::new);
        MOD.registries()
            .registerItemRenderer(
                AlienBlockItems.ABERRANT_RESIN_CONTAINER,
                name -> AberrantResinContainerItemRenderer::new
            );
        MOD.registries()
            .registerItemRenderer(
                AlienBlockItems.IRRADIATED_RESIN_CONTAINER,
                name -> IrradiatedResinContainerItemRenderer::new
            );

        MOD.registries().registerItemRenderer(AlienItems.ANCHOR, name -> AnchorItemRenderer::new);
        MOD.registries().registerItemRenderer(AlienItems.INHIBITOR, name -> InhibitorItemRenderer::new);
        MOD.registries().registerItemRenderer(AlienItems.TRACKER, name -> TrackerItemRenderer::new);
        // Fabric: the items exist already, so the shields get their property now. NeoForge: not yet - a world join does
        // it.
        registerShieldBlockingProperties();
    }

    /** Head shields still waiting for their {@code blocking} property (their item was not registered yet). */
    private static final java.util.List<BLibHolder<Item>> PENDING_BLOCKING_SHIELDS = new java.util.ArrayList<>();

    /**
     * Gives each queued head shield its {@code blocking} property once its item is registered; does nothing for the
     * rest and nothing once all are done. Tried at the end of client init (on Fabric the items already exist) and again
     * when a world is joined ({@code MixinClientLevel_ShieldBlockingProperty} - on NeoForge, long after registration).
     * Both on the render thread: vanilla's property table is a plain map.
     */
    public static void registerShieldBlockingProperties() {
        if (PENDING_BLOCKING_SHIELDS.isEmpty()) {
            return;
        }
        var iterator = PENDING_BLOCKING_SHIELDS.iterator();
        while (iterator.hasNext()) {
            var holder = iterator.next();
            if (holder.isBound()) {
                registerBlockingProperty(holder.get());
                iterator.remove();
            }
        }
    }

    /** Castes whose head shield has its own model ({@code geo/item/<caste>_head_shield.geo.json}). */
    // Nov 4 - [stated] the runner, warrior and prowler heads are like the drone's, so they take its model setup and
    // poses.
    private static final java.util.Set<String> OWN_MODEL_SHIELDS = java.util.Set.of("drone", "runner", "warrior", "prowler");

    /**
     * The same {@code blocking} item property vanilla gives its shield: 1 while this exact stack is being used, which
     * switches the item model to its {@code _blocking} model through the model's {@code overrides}.
     */
    private static void registerBlockingProperty(Item item) {
        com.alien.mixin.client.ItemPropertiesInvoker.avp_alien$register(
            item,
            net.minecraft.resources.ResourceLocation.withDefaultNamespace("blocking"),
            (stack, level, entity, seed) -> entity != null && entity.isUsingItem() && entity.getUseItem() == stack ? 1.0F : 0.0F
        );
    }

    private static void registerAsset(BLibHolder<Item> holder, String configPath) {
        MOD.registries().registerGeoBoneItemRendererFromAsset(holder, AlienResources.location(configPath));
    }

    /**
     * Nov 30 - fills in the sign texture lookups for our sign types, if vanilla's sign sheet didn't already pick them
     * up.
     * <p>
     * Called when the sign renderers are first made, during the resource load, never while mods are still starting.
     * Touching the sign sheet during startup made it load too early ("Sheets loaded too early" in the log), which can
     * leave other mods' banner, pot and sign patterns without their textures. A no-op once done, and a no-op for any
     * type vanilla already has.
     */
    private static void fillSignMaterials() {
        if (signMaterialsFilled) {
            return;
        }

        signMaterialsFilled = true;

        for (var set : com.alien.common.registry.init.AlienSigns.all()) {
            var woodType = set.woodType();
            net.minecraft.client.renderer.Sheets.SIGN_MATERIALS.putIfAbsent(
                woodType,
                new net.minecraft.client.resources.model.Material(
                    net.minecraft.client.renderer.Sheets.SIGN_SHEET,
                    net.minecraft.resources.ResourceLocation.withDefaultNamespace("entity/signs/" + woodType.name())
                )
            );
            net.minecraft.client.renderer.Sheets.HANGING_SIGN_MATERIALS.putIfAbsent(
                woodType,
                new net.minecraft.client.resources.model.Material(
                    net.minecraft.client.renderer.Sheets.SIGN_SHEET,
                    net.minecraft.resources.ResourceLocation.withDefaultNamespace("entity/signs/hanging/" + woodType.name())
                )
            );
        }
    }

    private static boolean signMaterialsFilled;

    private static void registerBlockEntityRenderers() {
        // [stated] Oct 23 - the resin and chitin signs, drawn by vanilla's own sign renderers under our two types.
        MOD.registries()
            .registerBlockEntityRenderer(
                com.alien.common.registry.init.AlienSigns.SIGN_BLOCK_ENTITY,
                context -> {
                    fillSignMaterials();
                    return new net.minecraft.client.renderer.blockentity.SignRenderer(context);
                }
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                com.alien.common.registry.init.AlienSigns.HANGING_SIGN_BLOCK_ENTITY,
                context -> {
                    fillSignMaterials();
                    return new net.minecraft.client.renderer.blockentity.HangingSignRenderer(context);
                }
            );

        // ⚠ ONE registration for all four strains - they share a block entity type, and the renderer picks the
        // texture off whichever block it finds itself in.
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.RESIN_CONTAINER,
                ctx -> new ResinContainerBlockEntityRenderer()
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.QUEEN_HEAD,
                ctx -> new QueenHeadBlockEntityRenderer()
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.CRUSHER_HEAD,
                ctx -> new CrusherHeadBlockEntityRenderer()
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.XENOMORPH_HEAD,
                ctx -> new XenomorphHeadBlockEntityRenderer()
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.ANCHOR,
                ctx -> new AnchorBlockEntityRenderer()
            );
        MOD.registries()
            .registerBlockEntityRenderer(
                AlienBlockEntityTypes.JELLY_VAT,
                ctx -> new JellyVatBlockEntityRenderer()
            );
    }

    private static void registerParticleProviderFactories() {
        MOD.registries().registerParticleProviderFactory(AlienParticleTypes.ACID, AcidParticleProvider::new);
        MOD.registries().registerParticleProviderFactory(AlienParticleTypes.BLUE_ACID, BlueAcidParticleProvider::new);
        MOD.registries()
            .registerParticleProviderFactory(
                AlienParticleTypes.IRRADIATED_ACID,
                IrradiatedAcidParticleProvider::new
            );
    }
}
