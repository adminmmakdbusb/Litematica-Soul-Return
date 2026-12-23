package com.soulreturn.material;

import net.minecraft.client.gui.screens.Screen;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public interface TssHook {
    boolean shouldSuppressScreen(Screen screen);

    void onScreenSuppressed(Screen screen);

    boolean handlePayload(CustomPacketPayload payload);

    void onMenuSlot(int menuId, int slot, ItemStack stack);

    boolean isSessionActive();

    StorageSource source();
}
