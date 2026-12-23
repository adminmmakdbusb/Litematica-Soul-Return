package com.soulreturn.net;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.AbstractContainerMenu;

public final class SbScreenGuard {
    private static volatile boolean suppressing;
    private static AbstractContainerMenu suppressed;

    private SbScreenGuard() {
    }

    public static void setSuppressing(boolean value) {
        suppressed = null;
        suppressing = value;
    }

    public static boolean owns(AbstractContainerMenu menu) {
        return suppressing && menu != null && menu == suppressed;
    }

    public static boolean isSuppressing() {
        return suppressing;
    }

    public static boolean shouldSuppress(Screen screen) {
        if (!suppressing || screen == null) {
            return false;
        }
        String name = screen.getClass().getName();
        if (!name.startsWith("net.p3pp3rf1y.sophisticatedbackpacks.client.gui.BackpackScreen")) {
            return false;
        }
        if (screen instanceof AbstractContainerScreen<?> inventory) {
            suppressed = inventory.getMenu();
        }
        return true;
    }
}
