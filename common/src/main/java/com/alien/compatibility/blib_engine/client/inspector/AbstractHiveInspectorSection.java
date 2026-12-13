package com.alien.compatibility.blib_engine.client.inspector;

import com.alien.Alien;
import com.alien.common.network.payload.C2SRequestHiveInspectionPayload;
import com.blib.engine.api.client.v1.inspector.CollapsibleInspectorSections;
import com.blib.engine.api.client.v1.inspector.InspectorSection;
import com.blib.engine.api.client.v1.selection.FactionInspectionView;
import com.blib.engine.api.client.v1.selection.FactionSelection;
import com.blib.engine.api.client.v1.ui.EngineFont;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * Shared scaffolding for the AVP hive inspector sections. Requests a fresh snapshot twice a second while the inspector
 * is open (and at once when the selection changes), then renders it via {@link #renderSnapshot} or a loading
 * placeholder. Subclasses name their faction type id and render its fields.
 */
public abstract class AbstractHiveInspectorSection implements InspectorSection<FactionSelection> {

    private final CollapsibleInspectorSections collapsibleSections = new CollapsibleInspectorSections(getClass().getName());

    /**
     * One request timer for every hive section, the hive config section included: they all read the same snapshot, so
     * separate timers sent the same request twice. Client render thread only.
     */
    private static @Nullable ResourceLocation lastRequestedFactionId;

    // Half of Long.MIN_VALUE: "never" must stay far in the past when subtracted from a game time.
    private static long lastRequestGameTick = Long.MIN_VALUE / 2;

    private static final long REQUEST_INTERVAL_TICKS = 10L;

    /**
     * Asks the server for this faction's snapshot at most twice a second, gated on game time so the rate doesn't follow
     * FPS; a selection change (or a new world, whose clock starts lower) refreshes at once. Every tick made the server
     * build a full hive snapshot 20 times a second while the screen was open.
     */
    static void requestSnapshotIfDue(ResourceLocation factionId) {
        var level = Minecraft.getInstance().level;
        var currentTick = level != null ? level.getGameTime() : 0L;
        var selectionChanged = !factionId.equals(lastRequestedFactionId);
        if (selectionChanged || currentTick - lastRequestGameTick >= REQUEST_INTERVAL_TICKS || currentTick < lastRequestGameTick) {
            Alien.MOD.networking().sendToServer(new C2SRequestHiveInspectionPayload(factionId));
            lastRequestedFactionId = factionId;
            lastRequestGameTick = currentTick;
        }
    }

    /** Typed faction-type id this section renders for (e.g. {@code avp_alien:location}). */
    protected abstract ResourceLocation supportedFactionTypeId();

    /** Snapshot-kind discriminator the server sends back for this section's faction kind. */
    protected abstract String snapshotKind();

    /** Renders the section body from the cached snapshot. {@code y} is the top of the section's row band. */
    protected abstract int renderSnapshot(
        GuiGraphics graphics,
        net.minecraft.client.gui.Font font,
        int x,
        int y,
        int width,
        CompoundTag snapshot,
        int mouseX,
        int mouseY
    );

    @Override
    public Class<FactionSelection> selectableType() {
        return FactionSelection.class;
    }

    @Override
    public int render(GuiGraphics graphics, int x, int y, int width, FactionSelection target, int mouseX, int mouseY) {
        collapsibleSections.beginFrame();

        var font = EngineFont.get();
        var factionId = target.factionId();

        // Only render when the generic inspector's snapshot confirms this is our type, so we never paint over another
        // faction's details.
        var generic = FactionInspectionView.current();
        if (generic == null || !generic.factionId().equals(factionId) || !generic.typeId().equals(supportedFactionTypeId())) {
            // Re-arm so reselecting this faction later sends a fresh request.
            if (lastRequestedFactionId != null && !lastRequestedFactionId.equals(factionId)) {
                lastRequestedFactionId = null;
            }
            return y;
        }

        requestSnapshotIfDue(factionId);

        var cached = ClientHiveInspectionCache.current();
        if (cached == null || !cached.factionId().equals(factionId) || !cached.kind().equals(snapshotKind())) {
            var rowY = HiveInspectorRender.drawSectionHeader(graphics, font, x, y, width, snapshotKind() + " (loading…)");
            return HiveInspectorRender.drawNote(graphics, font, x, rowY, width, "Requesting snapshot from server…");
        }

        return renderSnapshot(graphics, font, x, y, width, cached.data(), mouseX, mouseY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button, FactionSelection target) {
        return collapsibleSections.mouseClicked(mouseX, mouseY, button);
    }

    protected CollapsibleInspectorSections.Header drawCollapsibleSectionHeader(
        GuiGraphics graphics,
        net.minecraft.client.gui.Font font,
        int x,
        int y,
        int width,
        String key,
        String label,
        int mouseX,
        int mouseY
    ) {
        return collapsibleSections.drawHeader(graphics, font, x, y, width, key, label, mouseX, mouseY);
    }

    /** A non-null ListTag of compound rows by key, in insertion order. */
    protected static net.minecraft.nbt.ListTag listOrEmpty(CompoundTag tag, String key) {
        return tag.contains(key) ? tag.getList(key, net.minecraft.nbt.Tag.TAG_COMPOUND) : new net.minecraft.nbt.ListTag();
    }
}
