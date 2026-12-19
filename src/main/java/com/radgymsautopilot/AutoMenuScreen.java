package com.radgymsautopilot;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class AutoMenuScreen extends Screen {
    private final AutoConfig config = RadGymsAutoClient.CONFIG;

    protected AutoMenuScreen() {
        super(Component.literal("Rad Gyms Autopilot"));
    }

    @Override
    protected void init() {
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        int cx = this.width / 2;
        int y = this.height / 2 - 45;

        addRenderableWidget(Button.builder(enabledLabel(), b -> toggleEnabled())
                .bounds(cx - 100, y, 200, 20).build());
        y += 24;

        addRenderableWidget(Button.builder(healLabel(), b -> toggleHeal())
                .bounds(cx - 100, y, 200, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(Component.literal("-10"), b -> changeLevel(-10))
                .bounds(cx - 100, y, 40, 20).build());
        addRenderableWidget(Button.builder(Component.literal("-1"), b -> changeLevel(-1))
                .bounds(cx - 56, y, 40, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+1"), b -> changeLevel(1))
                .bounds(cx + 8, y, 40, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+10"), b -> changeLevel(10))
                .bounds(cx + 52, y, 40, 20).build());
        y += 26;

        addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
                .bounds(cx - 50, y + 40, 100, 20).build());
    }

    private Component enabledLabel() {
        return Component.literal("Auto-run: " + (config.enabled ? "ON" : "OFF"));
    }

    private Component healLabel() {
        return Component.literal("Heal after every battle: " + (config.healAfterBattle ? "ON" : "OFF"));
    }

    private void toggleEnabled() {
        config.enabled = !config.enabled;
        config.save();
        rebuild();
    }

    private void toggleHeal() {
        config.healAfterBattle = !config.healAfterBattle;
        config.save();
        rebuild();
    }

    private void changeLevel(int delta) {
        config.gymLevel = Math.max(config.minLevel, Math.min(config.maxLevel, config.gymLevel + delta));
        config.save();
        rebuild();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float delta) {
        super.render(graphics, mouseX, mouseY, delta);

        graphics.drawCenteredString(this.font, this.title, this.width / 2, 14, 0xFFFFFF);
        graphics.drawCenteredString(
                this.font,
                Component.literal("Gym level: " + config.gymLevel + "  (" + config.minLevel + "–" + config.maxLevel + ")"),
                this.width / 2,
                this.height / 2 + 2,
                0xAAAAAA
        );
        graphics.drawString(
                this.font,
                Component.literal("Status: " + RadGymsAutoClient.CONTROLLER.getStatus()),
                12,
                this.height - 14,
                0xAAAAAA
        );
        graphics.drawCenteredString(
                this.font,
                Component.literal("Requires a rad_gyms gym key in your hotbar"),
                this.width / 2,
                this.height / 2 + 74,
                0x777777
        );
    }

    @Override
    public void onClose() {
        if (this.minecraft != null) {
            this.minecraft.setScreen(null);
        }
    }
}
