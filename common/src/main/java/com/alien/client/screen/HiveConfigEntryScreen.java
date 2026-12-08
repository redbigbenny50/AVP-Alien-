package com.alien.client.screen;

import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * What the mod list's "Config" button opens. The hive config lives on the server, so this screen cannot show values: in
 * a world it runs the config command and opens the real editor; from the main menu it shows the command to use.
 * Mirroring the settings into NeoForge's {@code ModConfigSpec} would create a second source of truth, so it does not.
 */
public class HiveConfigEntryScreen extends Screen {

    private static final String COMMAND = "/avp hive config gui";

    private final @Nullable Screen parent;

    public HiveConfigEntryScreen(@Nullable Screen parent) {
        super(Component.translatable("screen.avp_alien.hive_config"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        // In a world: skip this screen and open the editor straight away.
        if (this.minecraft != null && this.minecraft.player != null) {
            this.minecraft.player.connection.sendCommand(COMMAND.substring(1));
            return;
        }

        addRenderableWidget(
            Button.builder(Component.literal("Back"), b -> onClose())
                .bounds(this.width / 2 - 50, this.height / 2 + 30, 100, 20)
                .build()
        );
    }

    @Override
    public void render(@NotNull GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        super.render(graphics, mouseX, mouseY, partialTick);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 40, 0xFFFFFF);
        graphics.drawCenteredString(
            this.font,
            Component.literal("The hive config lives on the server.").withStyle(ChatFormatting.GRAY),
            this.width / 2,
            this.height / 2 - 16,
            0xFFFFFF
        );
        graphics.drawCenteredString(
            this.font,
            Component.literal("Join a world and run:").withStyle(ChatFormatting.GRAY),
            this.width / 2,
            this.height / 2 - 4,
            0xFFFFFF
        );
        graphics.drawCenteredString(
            this.font,
            Component.literal(COMMAND).withStyle(ChatFormatting.YELLOW),
            this.width / 2,
            this.height / 2 + 10,
            0xFFFFFF
        );
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(parent);
            return;
        }
        super.onClose();
    }
}
