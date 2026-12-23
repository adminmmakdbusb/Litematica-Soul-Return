package com.soulreturn.material;

import com.soulreturn.SoulReturn;
import net.minecraft.client.player.LocalPlayer;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

public final class SbBridge {
    private static boolean initialized;
    private static Method enumerate;

    private SbBridge() {
    }

    @SuppressWarnings("unchecked")
    public static List<StorageSource> sources(LocalPlayer player) {
        if (!initialized) {
            initialized = true;
            if (ModList.get().isLoaded("sophisticatedbackpacks")) {
                try {
                    Class<?> cls = Class.forName("com.soulreturn.material.SbSource");
                    enumerate = cls.getMethod("enumerate", LocalPlayer.class);
                } catch (Throwable t) {
                    SoulReturn.LOGGER.warn("Failed to load Sophisticated Backpacks compat", t);
                    enumerate = null;
                }
            }
        }
        if (enumerate == null || player == null) {
            return List.of();
        }
        try {
            Object value = enumerate.invoke(null, player);
            if (value instanceof List<?> list) {
                return new ArrayList<>((List<StorageSource>) list);
            }
        } catch (Throwable t) {
            SoulReturn.LOGGER.warn("Failed to enumerate Sophisticated Backpacks", t);
        }
        return List.of();
    }
}
