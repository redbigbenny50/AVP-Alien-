package com.alien.neoforge;

import com.alien.Alien;
import com.alien.common.gameplay.capture.CaptureChainInteraction;
import com.alien.common.gameplay.capture.CaptureHoldManager;
import com.alien.common.gameplay.capture.MobChainManager;
import com.alien.common.server.FieldManualGrant;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod(Alien.MOD_ID)
public class AlienNeoForge {

    public AlienNeoForge(net.neoforged.bus.api.IEventBus modBus) {
        // Item access for this mod's containers on NeoForge (hoppers, storage mods, pipes).
        modBus.addListener(com.alien.neoforge.storage.NeoForgeContainerItemHandlers::register);
        Alien.initialize();
        // The pottery sherds in suspicious gravel/sand, as Fabric already has them (NeoForgeArchaeologyLoot).
        com.alien.neoforge.loot.NeoForgeArchaeologyLoot.register();

        // Capture-chain hold tether (server-side reel-in for player-held mobs).
        NeoForge.EVENT_BUS.addListener(
            (ServerTickEvent.Post event) -> CaptureHoldManager.tick(event.getServer())
        );
        NeoForge.EVENT_BUS.addListener(
            (ServerTickEvent.Post event) -> MobChainManager.tick(event.getServer())
        );
        // A downed royal's bar must leave players' screens when she unloads or stops ticking.
        NeoForge.EVENT_BUS.addListener(
            (ServerTickEvent.Post event) -> com.alien.common.gameplay.entity.living.alien.xenomorph.queen.QueenIncapacitationManager
                .sweepStaleBars(event.getServer())
        );

        // Field manual on first join (the grant is shared and idempotent). After it, the capture chain listener grabs a
        // mob before its own right-click (e.g. a villager trade) can use the interaction.
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> {
            if (event.getEntity() instanceof net.minecraft.server.level.ServerPlayer serverPlayer) {
                FieldManualGrant.grantIfNeeded(serverPlayer);
                com.alien.common.gameplay.advancement.AlienAdvancementEvents.onPlayerJoin(serverPlayer);
            }
        });

        NeoForge.EVENT_BUS.addListener((PlayerInteractEvent.EntityInteract event) -> {
            var result = CaptureChainInteraction.tryHold(event.getEntity(), event.getTarget(), event.getHand());
            if (result.consumesAction()) {
                event.setCanceled(true);
                event.setCancellationResult(result);
            }
        });
    }
}
