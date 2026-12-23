#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""编译期兼容性冒烟：验证 Forgematica/Mafglib/SB 的 official 名 API 能从 cpjars+libs 编译。

只编译 smoke/CompatSmoke.java 到 build/smoke-classes，不进入模组 jar。
该文件引用：
  - fi.dy.masa.litematica.Reference / SchematicPlacement（Forgematica）
  - fi.dy.masa.malilib.config.options.ConfigHotkey（Mafglib）
  - net.p3pp3rf1y.sophisticatedbackpacks.backpack.wrapper.IBackpackWrapper（SB，可选）
  - net.minecraft.core.BlockPos / Rotation（Minecraft official 名）
"""
from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
import os
JDK21_HOME = Path(os.environ["JAVA_HOME"])
JAVAC = JDK21_HOME / "bin" / "javac.exe"
JAVAP = JDK21_HOME / "bin" / "javap.exe"


def main() -> int:
    out = ROOT / "build" / "smoke-classes"
    out.mkdir(parents=True, exist_ok=True)
    src = ROOT / "smoke" / "CompatSmoke.java"
    cmd = [
        str(JAVAC), "-encoding", "UTF-8", "--release", "21", "-proc:none",
        "-cp", "cpjars/*;libs/*", "-d", str(out), str(src),
    ]
    print("[RUN] javac smoke/CompatSmoke.java")
    proc = subprocess.run(cmd, cwd=str(ROOT), capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.stdout.strip():
        print(proc.stdout.rstrip())
    if proc.stderr.strip():
        print(proc.stderr.rstrip(), file=sys.stderr)
    if proc.returncode != 0:
        print("[FAIL] compat smoke compile failed")
        return 1
    classes = sorted(out.rglob("*.class"))
    print(f"[OK] compiled {len(classes)} smoke classes -> {out}")
    p = subprocess.run(
        [str(JAVAP), "-p", "-c", "-cp", f"{out};cpjars/*;libs/*", "smoke.CompatSmoke"],
        cwd=str(ROOT), capture_output=True, text=True, encoding="utf-8", errors="replace",
    )
    tail = [ln for ln in p.stdout.splitlines() if "net/minecraft" in ln or "fi/dy/masa" in ln or "sophisticatedbackpacks" in ln]
    print("--- javap 引用确认（official 名 / 目标 API）---")
    for ln in tail[:20]:
        print("   ", ln.strip())
    return 0


if __name__ == "__main__":
    sys.exit(main())
