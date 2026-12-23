package smoke;

import fi.dy.masa.litematica.Reference;
import fi.dy.masa.litematica.schematic.placement.SchematicPlacement;
import fi.dy.masa.malilib.config.options.ConfigHotkey;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Rotation;
import net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper;

/**
 * 仅用于编译期兼容性冒烟（不进入模组 jar，不是功能代码）。
 *
 * <p>验证三件事：
 * <ol>
 *   <li>安装版 Forgematica/Mafglib jar 的类可以从 official(Mojang) 名 classpath 直接引用；</li>
 *   <li>Minecraft 类型使用 official 名（{@code BlockPos}/{@code Rotation}），而不是 Yarn 的
 *       {@code BlockPos}/{@code BlockRotation}；</li>
 *   <li>精妙背包 API（{@code IBackpackWrapper}）可编译引用（运行期是否加载由调用方守卫）。</li>
 * </ol>
 */
public final class CompatSmoke {
    private CompatSmoke() {
    }

    public static String probe() {
        ConfigHotkey hotkey = new ConfigHotkey("soul_return_smoke", "G");
        BlockPos origin = BlockPos.ZERO;
        Rotation rotation = Rotation.NONE;
        return Reference.MOD_ID + "@" + Reference.MOD_VERSION
                + " hotkey=" + hotkey.getName() + ":" + hotkey.getStringValue()
                + " origin=" + origin + " rotation=" + rotation
                + " sbApi=" + IBackpackWrapper.class.getName()
                + " placement=" + SchematicPlacement.class.getName();
    }
}
