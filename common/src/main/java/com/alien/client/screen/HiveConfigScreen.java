package com.alien.client.screen;

import com.alien.common.gameplay.hive.config.HiveConfigDescriptions;
import com.alien.common.gameplay.hive.config.HiveConfigSchema;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * The hive config screen, built from the schema. Values come from the server (see
 * {@code S2CHiveConfigSnapshotPayload}). Every edit is sent as {@code /avp hive config set <field> <value>}, the same
 * path as typing it, so clamps, saving and permission checks all apply; the command is also shown under each field.
 */
public class HiveConfigScreen extends Screen {

    private static final int ROW_HEIGHT = 34;

    private static final int FIELD_WIDTH = 90;

    private final CompoundTag snapshot;

    private final List<Row> rows = new ArrayList<>();

    private int scrollOffset;

    /** {@code baseY}: where the row sits with no scrolling. */
    private record Row(
        HiveConfigSchema.Field field,
        EditBox box,
        Button set,
        int baseY
    ) {}

    /** The rows are drawn between these: below the title, above the Done button. */
    private static final int LIST_TOP = 36;

    private static final int LIST_BOTTOM_MARGIN = 36;

    /**
     * Opens the screen; call this from a common-side packet handler, never {@code new HiveConfigScreen(...)} directly.
     * A direct constructor call makes the JVM load Screen when the listener class loads, which crashes datagen's server
     * environment. A static call is resolved lazily, like {@code TrackingPdaScreen.open}.
     */
    public static void open(CompoundTag snapshot) {
        Minecraft.getInstance().setScreen(new HiveConfigScreen(snapshot));
    }

    public HiveConfigScreen(CompoundTag snapshot) {
        super(Component.translatable("screen.avp_alien.hive_config"));
        this.snapshot = snapshot;
    }

    @Override
    protected void init() {
        rows.clear();

        var y = 40;
        for (var group : HiveConfigSchema.groups()) {
            for (var field : group.fields()) {
                var box = new EditBox(
                    this.font,
                    this.width - FIELD_WIDTH - 90,
                    y,
                    FIELD_WIDTH,
                    16,
                    Component.literal(field.name())
                );
                box.setValue(valueOf(field));
                box.setMaxLength(32);
                addRenderableWidget(box);

                // Apply per field, not one save-all button: one refused command among many would be impossible to pin
                // down.
                var set = addRenderableWidget(
                    Button.builder(Component.literal("Set"), b -> apply(field, box))
                        .bounds(this.width - 80, y, 40, 16)
                        .build()
                );

                rows.add(new Row(field, box, set, y));
                y += ROW_HEIGHT;
            }
        }

        // The list scrolls (mouse wheel): rows past the window's height could not be reached before.
        scrollOffset = Math.min(scrollOffset, maxScroll());
        layoutRows();

        addRenderableWidget(
            Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 50, this.height - 26, 100, 20)
                .build()
        );
    }

    private int maxScroll() {
        if (rows.isEmpty()) {
            return 0;
        }

        var listBottom = rows.get(rows.size() - 1).baseY() + ROW_HEIGHT;
        return Math.max(0, listBottom - (this.height - LIST_BOTTOM_MARGIN));
    }

    /** Moves every row by the scroll, and hides the ones outside the list area so they can't be clicked. */
    private void layoutRows() {
        for (var row : rows) {
            var y = row.baseY() - scrollOffset;
            var shown = y >= LIST_TOP && y + ROW_HEIGHT - 4 <= this.height - LIST_BOTTOM_MARGIN;

            row.box().setY(y);
            row.set().setY(y);
            row.box().visible = shown;
            row.set().visible = shown;
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        var max = maxScroll();

        if (max > 0) {
            scrollOffset = (int) Math.max(0, Math.min(max, scrollOffset - scrollY * ROW_HEIGHT));
            layoutRows();
            return true;
        }

        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    /** Sends the existing chat command rather than a custom packet, so it goes through the same validation and save. */
    private void apply(HiveConfigSchema.Field field, EditBox box) {
        if (this.minecraft == null || this.minecraft.player == null) {
            return;
        }
        this.minecraft.player.connection
            .sendCommand("avp hive config set " + field.name() + " " + box.getValue());
    }

    private String valueOf(HiveConfigSchema.Field field) {
        return snapshot.contains(field.name()) ? snapshot.getString(field.name()) : field.defaultValue();
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // super.render draws the background (and the menu blur) itself; drawing it here too did it twice a frame.
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);

        for (var row : rows) {
            var y = row.box().getY();
            if (!row.box().visible) {
                continue;
            }
            graphics.drawString(this.font, row.field().name(), 20, y + 4, 0xFFFFFF, false);

            // The command, always visible, under its field.
            graphics.drawString(
                this.font,
                Component.literal("/avp hive config set " + row.field().name() + " <value>")
                    .withStyle(ChatFormatting.DARK_GRAY),
                20,
                y + 15,
                0xFFFFFF,
                false
            );

            var description = HiveConfigDescriptions.of(row.field().name());
            if (description != null && mouseY >= y && mouseY <= y + 16) {
                // Wrapped: a one-line tooltip of a long description runs off the screen.
                graphics.renderTooltip(
                    this.font,
                    this.font.split(Component.literal(description), Math.max(100, Math.min(240, this.width - 20))),
                    mouseX,
                    mouseY
                );
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
