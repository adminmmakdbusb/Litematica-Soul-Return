package com.soulreturn.material;

import com.soulreturn.SoulReturn;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.neoforged.fml.ModList;

public final class TssBridge {
    private static volatile boolean initialized;
    private static volatile TssHook hook;

    private TssBridge() {
    }

    private static TssHook hook() {
        TssHook h = hook;
        if (h != null) {
            return h;
        }
        if (initialized) {
            return hook;
        }
        synchronized (TssBridge.class) {
            if (!initialized) {
                TssHook created = null;
                if (ModList.get().isLoaded("toms_storage")) {
                    try {
                        Class<?> cls = Class.forName("com.soulreturn.material.TssSource");
                        created = (TssHook) cls.getDeclaredConstructor().newInstance();
                    } catch (Throwable t) {
                        SoulReturn.LOGGER.warn("Failed to load Tom's Simple Storage compat", t);
                    }
                }
                hook = created;
                initialized = true;
            }
            return hook;
        }
    }

    public static StorageSource source() {
        TssHook h = hook();
        return h == null ? null : h.source();
    }

    public static boolean shouldSuppressScreen(Screen screen) {
        TssHook h = hook();
        return h != null && h.shouldSuppressScreen(screen);
    }

    public static void onScreenSuppressed(Screen screen) {
        TssHook h = hook();
        if (h != null) {
            h.onScreenSuppressed(screen);
        }
    }

    public static boolean handlePayload(CustomPacketPayload payload) {
        TssHook h = hook();
        return h != null && h.handlePayload(payload);
    }

    public static void onMenuSlot(int menuId, int slot, ItemStack stack) {
        TssHook h = hook;
        if (h != null && h.isSessionActive()) {
            h.onMenuSlot(menuId, slot, stack);
        }
    }

    public static boolean isActive() {
        TssHook h = hook();
        return h != null && h.isSessionActive();
    }
}
