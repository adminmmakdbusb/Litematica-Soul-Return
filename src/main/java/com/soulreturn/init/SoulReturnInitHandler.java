package com.soulreturn.init;

import com.soulreturn.SoulReturn;
import com.soulreturn.config.SoulReturnConfig;
import com.soulreturn.config.SoulReturnInputHandler;
import com.soulreturn.hud.SoulReturnHud;
import com.soulreturn.print.SoulReturnController;
import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.interfaces.IInitializationHandler;

public final class SoulReturnInitHandler implements IInitializationHandler {
    @Override
    public void registerModHandlers() {
        ConfigManager.getInstance().registerConfigHandler(SoulReturn.MOD_ID, SoulReturnConfig.INSTANCE);
        InputEventHandler.getKeybindManager().registerKeybindProvider(new SoulReturnInputHandler());
        SoulReturnConfig.START.getKeybind().setCallback(SoulReturnController::onHotkey);
        SoulReturnHud.register();
    }
}
