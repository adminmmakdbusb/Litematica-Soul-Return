package com.soulreturn.mixin;

import com.soulreturn.material.TssBridge;
import com.soulreturn.net.SbScreenGuard;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Minecraft.class, remap = false)
public abstract class MinecraftSetScreenMixin {
    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true, remap = false)
    private void soulreturn$suppressBackpackScreen(Screen screen, CallbackInfo ci) {
        if (SbScreenGuard.shouldSuppress(screen)) {
            ci.cancel();
            return;
        }
        if (TssBridge.shouldSuppressScreen(screen)) {
            TssBridge.onScreenSuppressed(screen);
            ci.cancel();
        }
    }
}
