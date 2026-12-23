package com.soulreturn.config;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.soulreturn.SoulReturn;
import fi.dy.masa.malilib.config.ConfigUtils;
import fi.dy.masa.malilib.config.IConfigHandler;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
import fi.dy.masa.malilib.hotkeys.KeybindSettings;
import fi.dy.masa.malilib.util.FileUtils;
import fi.dy.masa.malilib.util.JsonUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

public final class SoulReturnConfig implements IConfigHandler {
    public static final ConfigHotkey START = new ConfigHotkey(
            "000_soulReturnStart", "", KeybindSettings.DEFAULT,
            "开始魂归来兮", "开始魂归来兮", "§a开始魂归来兮§r");
    public static final SoulReturnConfig INSTANCE = new SoulReturnConfig();

    private static Path configFile() {
        return FileUtils.getConfigDirectoryAsPath().resolve("soul_return.json");
    }

    public static void loadConfig() {
        Path file = configFile();
        if (!Files.exists(file) || !Files.isReadable(file)) {
            return;
        }
        JsonElement element = JsonUtils.parseJsonFileAsPath(file);
        if (element != null && element.isJsonObject()) {
            JsonObject root = element.getAsJsonObject();
            ConfigUtils.readConfigBase(root, "Hotkeys", List.of(START));
        } else {
            SoulReturn.LOGGER.warn("Failed to load config {}", file);
        }
    }

    public static void saveConfig() {
        try {
            Path dir = FileUtils.getConfigDirectoryAsPath();
            Files.createDirectories(dir);
            JsonObject root = new JsonObject();
            ConfigUtils.writeConfigBase(root, "Hotkeys", List.of(START));
            JsonUtils.writeJsonToFileAsPath(root, configFile());
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("Failed to save config", t);
        }
    }

    @Override
    public void load() {
        loadConfig();
    }

    @Override
    public void save() {
        saveConfig();
    }
}
