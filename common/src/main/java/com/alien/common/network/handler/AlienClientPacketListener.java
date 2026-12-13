package com.alien.common.network.handler;

import com.alien.client.gui.ClientTrackerAlerts;
import com.alien.client.gui.TrackingPdaScreen;
import com.alien.client.render.CaptureHoldClientState;
import com.alien.client.render.entity.head.HeadAttachmentClientCache;
import com.alien.client.render.hive.ClientHiveRenderCache;
import com.alien.common.gameplay.level.saveddata.TrackedQueenRow;
import com.alien.common.network.payload.S2CCaptureHoldPayload;
import com.alien.common.network.payload.S2CHeadAttachmentDataPayload;
import com.alien.common.network.payload.S2CHiveInspectionPayload;
import com.alien.common.network.payload.S2CHiveRenderDataPayload;
import com.alien.common.network.payload.S2CTrackedQueensPayload;
import com.alien.common.registry.HeadAttachmentRegistry;
import com.alien.compatibility.blib_engine.client.inspector.ClientHiveInspectionCache;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.player.Player;

/**
 * Client-side packet handlers for avp_alien, following {@code BLibClientListener}: BLib schedules them onto the client
 * thread, so they can touch client-only state directly.
 */
public final class AlienClientPacketListener {

    private AlienClientPacketListener() {}

    /** Server-pushed hive inspection snapshot for the currently-selected AVP faction. */
    public static void handleHiveInspection(S2CHiveInspectionPayload payload, Player player) {
        ClientHiveInspectionCache.apply(payload);
    }

    /**
     * The server sent the live config: open the screen on it. The command runs server-side and can't open a client
     * screen, and opening on the reply means the screen never shows defaults first.
     */
    public static void handleHiveConfigSnapshot(
        com.alien.common.network.payload.S2CHiveConfigSnapshotPayload payload,
        Player player
    ) {
        // Must stay a plain static call: constructing the screen here would load Screen while verifying this class,
        // which breaks mod init in any server environment (including runDatagen).
        com.alien.client.screen.HiveConfigScreen.open(payload.data());
    }

    /** Server-pushed capture-chain grab/release: mirror it into the client hold map for rendering. */
    public static void handleCaptureHold(S2CCaptureHoldPayload payload, Player player) {
        if (payload.holderId() < 0) {
            CaptureHoldClientState.remove(payload.mobId());
        } else {
            CaptureHoldClientState.put(payload.mobId(), payload.holderId());
            CaptureHoldClientState.putMetal(payload.mobId(), payload.metal());
        }
    }

    /** Server-pushed head-attachment profiles (join or datapack reload): rebake the client render cache. */
    public static void handleHeadAttachmentData(S2CHeadAttachmentDataPayload payload, Player player) {
        HeadAttachmentClientCache.replaceAll(HeadAttachmentRegistry.decodeAll(payload.data()));
    }

    /** Server-pushed hive render data for the debug wireframe overlay. */
    public static void handleHiveRenderData(S2CHiveRenderDataPayload payload, Player player) {
        ClientHiveRenderCache.apply(payload);
    }

    /** {@code /avp tailphysics on|off}: switch the xenomorph spring tails (and their diagnostics) on this client. */
    public static void handleTailPhysics(com.alien.common.network.payload.S2CTailPhysicsPayload payload, Player player) {
        com.alien.client.animation.AzAlienTailPhysics.setEnabled(payload.enabled());
    }

    /** {@code /avp plantedfeet on|off}: switch planted feet (facehuggers and xenomorph limbs) on this client. */
    public static void handlePlantedFeet(com.alien.common.network.payload.S2CPlantedFeetPayload payload, Player player) {
        com.alien.client.animation.FacehuggerPlantedFeet.setEnabled(payload.enabled());
    }

    /** Server-pushed tracked-queen list for the PDA: open the readout screen. */
    public static void handleTrackedQueens(S2CTrackedQueensPayload payload, Player player) {
        var rows = TrackedQueenRow.unpackList(payload.data());
        ClientTrackerAlerts.set(TrackedQueenRow.unpackLost(payload.data()));
        // Keep pinned beams on the queens as they move, and drop pins whose tracker went dark.
        com.alien.client.waypoint.ClientWaypointStore.refresh(rows);
        if (Minecraft.getInstance().screen instanceof TrackingPdaScreen pda) {
            pda.update(rows);
        } else if (ClientTrackerAlerts.consumeOpen()) {
            TrackingPdaScreen.open(rows);
        }
        // Otherwise this is a background refresh (pinned-beam poll, or a reply landing just after ESC): pins already
        // moved.
    }
}
