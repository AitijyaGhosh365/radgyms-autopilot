package com.radgymsautopilot;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.logging.LogUtils;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

public final class RadGymsAutoClient implements ClientModInitializer {
    public static final String MOD_ID = "radgyms_autopilot";
    public static final Logger LOGGER = LogUtils.getLogger();

    public static AutoConfig CONFIG;
    public static AutoController CONTROLLER;

    private static KeyMapping MENU_KEY;
    private static KeyMapping TOGGLE_KEY;

    @Override
    public void onInitializeClient() {
        CONFIG = AutoConfig.load();
        CONTROLLER = new AutoController(CONFIG);

        MENU_KEY = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.radgyms_autopilot.menu",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_F10,
                "category.radgyms_autopilot"
        ));
        TOGGLE_KEY = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.radgyms_autopilot.toggle",
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_K,
                "category.radgyms_autopilot"
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            CONTROLLER.tick(client);

            while (MENU_KEY.consumeClick()) {
                client.setScreen(new AutoMenuScreen());
            }
            while (TOGGLE_KEY.consumeClick()) {
                CONFIG.enabled = !CONFIG.enabled;
                CONFIG.save();
                if (client.player != null) {
                    client.player.displayClientMessage(
                            Component.literal("Rad Gyms Autopilot: " + (CONFIG.enabled ? "ON" : "OFF")),
                            false
                    );
                }
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("rgauto")
                    .then(ClientCommandManager.literal("menu")
                            .executes(ctx -> {
                                Minecraft.getInstance().setScreen(new AutoMenuScreen());
                                return 1;
                            }))
                    .then(ClientCommandManager.literal("start")
                            .executes(ctx -> {
                                CONFIG.enabled = true;
                                CONFIG.save();
                                return 1;
                            }))
                    .then(ClientCommandManager.literal("stop")
                            .executes(ctx -> {
                                CONFIG.enabled = false;
                                CONFIG.save();
                                return 1;
                            }))
                    .then(ClientCommandManager.literal("status")
                            .executes(ctx -> {
                                if (Minecraft.getInstance().player != null) {
                                    Minecraft.getInstance().player.displayClientMessage(
                                            Component.literal("[RadGymsAuto] " + CONTROLLER.getStatus()),
                                            false
                                    );
                                }
                                return 1;
                            }))
                    .then(ClientCommandManager.literal("level")
                            .then(ClientCommandManager.argument("level", IntegerArgumentType.integer(1, 100))
                                    .executes(ctx -> {
                                        int level = IntegerArgumentType.getInteger(ctx, "level");
                                        CONFIG.gymLevel = Math.max(CONFIG.minLevel, Math.min(CONFIG.maxLevel, level));
                                        CONFIG.save();
                                        if (Minecraft.getInstance().player != null) {
                                            Minecraft.getInstance().player.displayClientMessage(
                                                    Component.literal("[RadGymsAuto] gym level set to " + CONFIG.gymLevel),
                                                    false
                                            );
                                        }
                                        return 1;
                                    }))));
        });
    }
}
