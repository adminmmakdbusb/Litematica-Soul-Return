import com.soulreturn.material.TssSource;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.inventory.AbstractContainerMenu;
import com.tom.storagemod.menu.StorageTerminalMenu;

public class TerminalSessionTest {
    private static void set(TssSource source, String name, Object value) throws ReflectiveOperationException {
        var field = TssSource.class.getDeclaredField(name);
        field.setAccessible(true);
        if (field.getType().isEnum()) {
            for (Object constant : field.getType().getEnumConstants()) {
                if (constant.toString().equals(value)) {
                    value = constant;
                    break;
                }
            }
        }
        field.set(source, value);
    }

    public static void main(String[] args) throws ReflectiveOperationException {
        var player = new LocalPlayer();
        var source = new TssSource();
        var deliver = TssSource.class.getDeclaredMethod("deliverData", long.class, CompoundTag.class);
        deliver.setAccessible(true);
        var tag = new CompoundTag();
        var first = new StorageTerminalMenu();
        var second = new StorageTerminalMenu();
        set(source, "state", "OPENING");
        set(source, "player", player);
        set(source, "active", true);
        set(source, "closed", false);
        set(source, "sessionId", 2L);

        player.containerMenu = new AbstractContainerMenu();
        deliver.invoke(source, 2L, tag);
        player.containerMenu = first;
        deliver.invoke(source, 1L, tag);
        assert first.received == 0;
        deliver.invoke(source, 2L, tag);
        assert first.received == 1 : "Updates applied to fresh menu: " + first.received;

        player.containerMenu = second;
        deliver.invoke(source, 2L, tag);
        assert second.received == 0;
        set(source, "menu", null);
        set(source, "sessionId", 3L);
        deliver.invoke(source, 2L, tag);
        deliver.invoke(source, 3L, tag);
        assert second.received == 1;
        set(source, "closed", true);
        deliver.invoke(source, 3L, tag);
        assert second.received == 1;
        System.out.println("TerminalSessionTest OK");
    }
}
