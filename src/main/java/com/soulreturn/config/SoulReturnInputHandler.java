package com.soulreturn.config;

import com.soulreturn.SoulReturn;
import fi.dy.masa.malilib.hotkeys.IKeybindManager;
import fi.dy.masa.malilib.hotkeys.IKeybindProvider;

import java.util.List;

public final class SoulReturnInputHandler implements IKeybindProvider {
    @Override
    public void addKeysToMap(IKeybindManager manager) {
        manager.addKeybindToMap(SoulReturnConfig.START.getKeybind());
    }

    @Override
    public void addHotkeys(IKeybindManager manager) {
        manager.addHotkeysForCategory("魂归来兮",
                SoulReturn.MOD_ID + ".hotkeys.category.generic_hotkeys", List.of(SoulReturnConfig.START));
    }
}
