"""Compile the production material runtime against a small offline inventory simulator."""
import sys
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

from build_mod import JDK21_HOME, ROOT


def stub(name, code):
    package, cls = name.rsplit(".", 1)
    source = (f"package {package};\n"
              "import java.util.*;\n"
              "import net.minecraft.world.item.*;\n"
              "import net.minecraft.client.player.LocalPlayer;\n"
              "import net.minecraft.network.chat.Component;\n"
              f"public {code}\n")
    (tmp / (cls + ".java")).write_text(source, encoding="utf-8")


main = ROOT / "src/main/java/com/soulreturn/material"
with TemporaryDirectory() as out:
    tmp = Path(out)
    stub('com.soulreturn.SoulReturn', 'class SoulReturn {public static final boolean TRACE=false;public static final SoulReturn LOGGER=new SoulReturn();public void info(Object...args){}public void warn(Object...args){}}')
    stub('com.soulreturn.litematica.SoulTarget', 'class SoulTarget {public SoulTarget(Item i){item=i;}public Item item;public int itemCount=1,status=0;public static final int STATUS_MISSING=0,STATUS_PENDING=1;public boolean supported=true,auto,protectedBe,noMaterial,unplanned,optimisticDone;public boolean isDoneStatus(){return false;}}')
    stub('com.soulreturn.net.SoulNet', 'class SoulNet {public static List<Object> packets=new ArrayList<>(); public static boolean send(Object p){return packets.add(p);} public static int ack=999999; public static long time=-1; public static int lastAck(){return ack;} public static long serverTime(){return time;}}')
    stub('fi.dy.masa.litematica.data.DataManager', 'class DataManager {public static ItemStack getToolItem(){return new ItemStack(Items.TOOL);}}')
    stub('net.minecraft.client.Minecraft', 'class Minecraft { public Object screen;public static Minecraft getInstance(){return new Minecraft();}}')
    stub('net.minecraft.network.chat.Component','record Component(String getString){public static Component literal(String s){return new Component(s);}}')
    stub('net.minecraft.client.player.LocalPlayer', '''class LocalPlayer {
     public LocalPlayer inventoryMenu,containerMenu; public int selected;
     public ItemStack[] slots=new ItemStack[36];
     public LocalPlayer getInventory(){return this;} public ItemStack getItem(int n){return slots[n];}
     public void displayClientMessage(Component msg,boolean overlay){}
    }''')
    stub('net.minecraft.core.component.DataComponents', 'class DataComponents {public static Object CUSTOM_NAME;}')
    stub('net.minecraft.core.registries.BuiltInRegistries', '''class BuiltInRegistries {
     public static BuiltInRegistries ITEM=new BuiltInRegistries();
     public BuiltInRegistries getKey(Object key){return this;}
     public String getNamespace(){return "minecraft";}public String getPath(){return "stone";}
    }''')
    for x in ['ServerboundPickItemPacket','ServerboundSetCarriedItemPacket']:
        stub('net.minecraft.network.protocol.game.'+x,'record '+x+'(int slot){}')
    stub('net.minecraft.world.item.Items', 'class Items {public static Item STICK=new Item(),AIR=new Item(),BUCKET=new Item(),TOOL=new Item();}')
    stub('net.minecraft.world.item.Item', 'class Item {}')
    stub('net.minecraft.world.level.block.EntityBlock','interface EntityBlock {}')
    stub('net.minecraft.world.item.BlockItem', 'class BlockItem extends Item {public Object getBlock(){return new Object();}}')
    stub('net.minecraft.world.item.ItemStack', '''class ItemStack {
     public static final ItemStack EMPTY=new ItemStack(Items.AIR,0);
     public Item i;public int n;
     public ItemStack(Item i){this(i,1);} public ItemStack(Item i,int n){this.i=i;this.n=n;}
     public boolean isEmpty(){return n==0;} public Item getItem(){return i;} public int getCount(){return n;}
     public int getMaxStackSize(){return 64;} public Set<String> getComponentsPatch(){return Set.of();}
     public void shrink(int k){n-=k;}public boolean is(Item item){return i==item;}
     public boolean isDamageableItem(){return false;}public boolean isEnchanted(){return false;}
     public boolean has(Object obj){return false;}public boolean isNotReplaceableByPickAction(LocalPlayer p,int slot){return false;}
     public ItemStack copy(){return new ItemStack(i,n);}
     public Component getHoverName(){return Component.literal("test");}
     public static boolean matches(ItemStack a,ItemStack b){return a.i==b.i && a.n==b.n;}
     public static boolean isSameItemSameComponents(ItemStack a,ItemStack b){return a.i==b.i;}
    }''')
    stub('com.soulreturn.material.SbBridge', 'class SbBridge {public static List<StorageSource> sources(LocalPlayer p){return RuntimeTest.sb == null ? List.of() : List.of(RuntimeTest.sb);}}')
    stub('com.soulreturn.material.TssBridge', 'class TssBridge {public static StorageSource source(){return RuntimeTest.tss;}}')

    stub('net.minecraft.world.inventory.AbstractContainerMenu', 'class AbstractContainerMenu {}')
    stub('net.minecraft.client.gui.screens.Screen', 'class Screen {}')
    stub('net.minecraft.client.gui.screens.inventory.AbstractContainerScreen', '''class AbstractContainerScreen<T extends net.minecraft.world.inventory.AbstractContainerMenu> extends net.minecraft.client.gui.screens.Screen {
     public T menu; public T getMenu(){return menu;}
    }''')
    stub('net.p3pp3rf1y.sophisticatedbackpacks.client.gui.BackpackScreen', '''class BackpackScreen extends net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<net.minecraft.world.inventory.AbstractContainerMenu> {}''')

    src = [main / (name + ".java") for name in (
        "MaterialRuntime", "MaterialBalance", "StorageSource", "SurvivalHand", "SlotPressure", "SlotBudget", "StorageQueue",
        "CachePolicy", "SupplyLedger", "DemandWindow", "MaterialOrder",
    )]
    src.append(main.parent / "net/SbScreenGuard.java")
    src.append(ROOT / "src/test/fixtures/RuntimeTest.java")
    run([JDK21_HOME / "bin/javac.exe", "-encoding", "UTF-8", "--release", "21",
                    "-d", tmp, *src, *tmp.glob("*.java")], check=True)
    run([JDK21_HOME / "bin/java.exe", "-ea", "-cp", tmp, "com.soulreturn.material.RuntimeTest", *sys.argv[1:]], check=True)
