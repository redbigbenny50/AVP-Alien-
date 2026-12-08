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

    private record Row(
        HiveConfigSchema.Field field,
        EditBox box
    ) {}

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
                addRenderableWidget(
                    Button.builder(Component.literal("Set"), b -> apply(field, box))
                        .bounds(this.width - 80, y, 40, 16)
                        .build()
                );

                rows.add(new Row(field, box));
                y += ROW_HEIGHT;
            }
        }

        addRenderableWidget(
            Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(this.width / 2 - 50, this.height - 26, 100, 20)
                .build()
        );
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
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 12, 0xFFFFFF);

        for (var row : rows) {
            var y = row.box().getY();
            if (y < 30 || y > this.height - 40) {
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
                graphics.renderTooltip(this.font, Component.literal(description), mouseX, mouseY);
            }
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
