package com.radgymsautopilot;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

public final class AutoConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("radgyms_autopilot.json");

    public boolean enabled = false;
    public int gymLevel = 50;
    public int minLevel = 10;
    public int maxLevel = 100;
    public int actionDelayMinMs = 220;
    public int actionDelayMaxMs = 450;
    public int battleTimeoutSeconds = 900;
    public boolean healAfterBattle = false;

    public static AutoConfig load() {
        AutoConfig cfg;
        try {
            if (Files.exists(FILE)) {
                String text = Files.readString(FILE, StandardCharsets.UTF_8);
                cfg = GSON.fromJson(text, AutoConfig.class);
                if (cfg == null) cfg = new AutoConfig();
            } else {
                cfg = new AutoConfig();
            }
        } catch (Exception e) {
            cfg = new AutoConfig();
        }
        cfg.clamp();
        return cfg;
    }

    public void save() {
        clamp();
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException e) {
            RadGymsAutoClient.LOGGER.error("[RadGymsAuto] failed to save config", e);
        }
    }

    public void clamp() {
        if (minLevel < 1) minLevel = 1;
        if (maxLevel < minLevel) maxLevel = minLevel;
        if (gymLevel < minLevel) gymLevel = minLevel;
        if (gymLevel > maxLevel) gymLevel = maxLevel;
        if (actionDelayMinMs < 0) actionDelayMinMs = 0;
        if (actionDelayMaxMs < actionDelayMinMs) actionDelayMaxMs = actionDelayMinMs;
        if (battleTimeoutSeconds < 60) battleTimeoutSeconds = 60;
    }
}
