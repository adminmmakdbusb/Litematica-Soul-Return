"""Exercise a built Soul_Return jar against menu changes without starting the game."""
import os
import sys
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

from build_mod import JDK21_HOME, ROOT


def test(jar):
    with TemporaryDirectory() as directory:
        tmp = Path(directory)

        def stub(name, body):
            package, cls = name.rsplit(".", 1)
            code = f"package {package}; public class {cls} {body}"
            (tmp / (cls + ".java")).write_text(code, encoding="utf-8")

        stub("net.minecraft.world.inventory.AbstractContainerMenu", "{}")
        stub("net.minecraft.world.entity.player.Player",
             "{public net.minecraft.world.inventory.AbstractContainerMenu containerMenu;}")
        stub("net.minecraft.client.player.LocalPlayer", "extends net.minecraft.world.entity.player.Player {}")
        stub("net.minecraft.nbt.CompoundTag", "{}")
        stub("net.minecraft.resources.ResourceLocation",
             "{public static ResourceLocation fromNamespaceAndPath(String a,String b){return new ResourceLocation();}}")
        stub("com.tom.storagemod.menu.StorageTerminalMenu", """extends net.minecraft.world.inventory.AbstractContainerMenu {
            public Runnable onPacket;
            public int received;
            public void receiveClientNBTPacket(net.minecraft.nbt.CompoundTag tag){received++;}
        }""")
        cp = os.pathsep.join(map(str, (tmp, jar.resolve(strict=True), ROOT / "cpjars/*", ROOT / "libs/*")))
        run([JDK21_HOME / "bin/javac.exe", "-encoding", "UTF-8", "--release", "21", "-proc:none",
             "-cp", cp, "-d", tmp, *tmp.glob("*.java"), ROOT / "src/test/fixtures/TerminalSessionTest.java"],
            check=True)
        run([JDK21_HOME / "bin/java.exe", "-ea", "-cp", cp, "TerminalSessionTest"], check=True)


if __name__ == "__main__":
    test(Path(sys.argv[1]) if len(sys.argv) > 1 else ROOT / "build/libs/[魂归来兮]Litematica - Soul_Return-0.4.11.jar")
