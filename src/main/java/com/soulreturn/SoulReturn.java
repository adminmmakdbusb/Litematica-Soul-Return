package com.soulreturn;

import com.mojang.logging.LogUtils;
import com.soulreturn.init.SoulReturnInitHandler;
import com.soulreturn.print.SoulReturnController;
import fi.dy.masa.malilib.event.InitializationHandler;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(value = SoulReturn.MOD_ID, dist = Dist.CLIENT)
public final class SoulReturn {
    public static final String MOD_ID = "soul_return";
    public static final String MOD_NAME = "投影：魂归来兮";

    public static final boolean TRACE = Boolean.getBoolean("soul_return.trace");
    public static final Logger LOGGER = LogUtils.getLogger();

    public SoulReturn(IEventBus modEventBus, ModContainer modContainer) {
        InitializationHandler.getInstance().registerInitializationHandler(new SoulReturnInitHandler());
        NeoForge.EVENT_BUS.addListener(SoulReturn::onClientTick);
        LOGGER.info("[{}] ({}) loaded", MOD_NAME, MOD_ID);
    }

    private static void onClientTick(ClientTickEvent.Post event) {
        SoulReturnController.get().tick();
    }
}
