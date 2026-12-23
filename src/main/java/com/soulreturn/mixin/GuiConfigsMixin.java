package com.soulreturn.mixin;

import com.soulreturn.SoulReturn;
import com.soulreturn.config.SoulReturnConfig;
import fi.dy.masa.litematica.data.DataManager;
import fi.dy.masa.litematica.gui.GuiConfigs;
import fi.dy.masa.malilib.config.ConfigManager;
import fi.dy.masa.malilib.event.InputEventHandler;
import fi.dy.masa.malilib.gui.GuiConfigsBase;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;

@Mixin(value = GuiConfigs.class, remap = false)
public abstract class GuiConfigsMixin {
    @Inject(method = "getConfigs", at = @At("RETURN"), cancellable = true, remap = false)
    private void soulreturn$injectHotkey(CallbackInfoReturnable<List<GuiConfigsBase.ConfigOptionWrapper>> cir) {
        if (DataManager.getConfigGuiTab() == GuiConfigs.ConfigGuiTab.HOTKEYS) {
            List<GuiConfigsBase.ConfigOptionWrapper> list = new ArrayList<>(cir.getReturnValue());
            list.add(0, new GuiConfigsBase.ConfigOptionWrapper(SoulReturnConfig.START));
            cir.setReturnValue(list);
        }
    }

    @Inject(method = "onSettingsChanged", at = @At("TAIL"), remap = false)
    private void soulreturn$onSettingsChanged(CallbackInfo ci) {
        ConfigManager.getInstance().onConfigsChanged(SoulReturn.MOD_ID);
        InputEventHandler.getKeybindManager().updateUsedKeys();
    }
}
