package com.soulreturn.hud;

import com.soulreturn.print.SoulReturnController;
import fi.dy.masa.litematica.render.infohud.IInfoHudRenderer;
import fi.dy.masa.litematica.render.infohud.RenderPhase;
import fi.dy.masa.litematica.render.infohud.ToolHud;
import fi.dy.masa.malilib.gui.GuiBase;

import java.util.List;

public final class SoulReturnHud implements IInfoHudRenderer {
    private static final SoulReturnHud INSTANCE = new SoulReturnHud();
    private static boolean registered;

    private SoulReturnHud() {
    }

    public static void register() {
        if (registered) {
            return;
        }
        registered = true;
        ToolHud.getInstance().addInfoHudRenderer(INSTANCE, true);
    }

    @Override
    public boolean getShouldRenderText(RenderPhase phase) {
        if (phase != RenderPhase.POST) {
            return false;
        }
        SoulReturnController controller = SoulReturnController.get();
        if (!controller.isHudWorking()) {
            return false;
        }
        return true;
    }

    @Override
    public List<String> getText(RenderPhase phase) {
        if (!getShouldRenderText(phase)) {
            return List.of();
        }
        SoulReturnController controller = SoulReturnController.get();
        long total = controller.getTotalTargets();
        if (total <= 0) {
            return List.of();
        }
        long remaining = Math.max(0L, controller.getRemainingTargets());
        long done = Math.max(0L, total - remaining);
        long percent = done * 100L / total;
        return List.of(GuiBase.TXT_GREEN + "打印中 总" + total + " 剩余" + remaining + " " + percent + "%"
                + GuiBase.TXT_RST);
    }
}
