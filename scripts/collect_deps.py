#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""从测试整合包收集目标模组 jar 到 libs。

用途：
  新模组编译/运行时需要 Forgematica、Mafglib、精妙背包（可选）。这些 jar 只存在于
  整合包 mods 目录中，本脚本把它们以“干净文件名”复制到 libs，并把
  Mafglib 内嵌的 fabric-api jar（JarJar）解出来，供 javac classpath 使用。

用法：
  python scripts/collect_deps.py --mods-dir "path/to/mods"

说明：
  - 只复制、不改动整合包里的原始 jar；输出到 libs。
  - 已存在的同名文件会覆盖，保证与整合包当前版本一致。
  - 安装版 Forgematica/Mafglib 已是 official(Mojang) 映射，可直接用 official 名编译。
"""
from __future__ import annotations

import argparse
import hashlib
import re
import shutil
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
# (展示名, 整合包文件名匹配, 输出文件名)
WANTED = [
    ("forgematica", "*forgematica*.jar", "forgematica-{version}.jar"),
    ("mafglib", "mafglib-*.jar", "mafglib-{version}.jar"),
    ("sophisticatedbackpacks", "*sophisticatedbackpacks*.jar", "sophisticatedbackpacks-{version}.jar"),
    ("sophisticatedcore", "*sophisticatedcore*.jar", "sophisticatedcore-{version}.jar"),
]

# 从文件名里抽取版本号（去掉中文前缀/方括号/空格）
VERSION_RE = {
    "forgematica": re.compile(r"forgematica-([^\]\s]+)\.jar$", re.I),
    "mafglib": re.compile(r"mafglib-([^\]\s]+)\.jar$", re.I),
    "sophisticatedbackpacks": re.compile(r"sophisticatedbackpacks-([^\]\s]+)\.jar$", re.I),
    "sophisticatedcore": re.compile(r"sophisticatedcore-([^\]\s]+)\.jar$", re.I),
}


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--mods-dir", required=True)
    ap.add_argument("--libs-dir", default=str(ROOT / "libs"))
    args = ap.parse_args()

    mods_dir = Path(args.mods_dir)
    libs_dir = Path(args.libs_dir)
    if not mods_dir.is_dir():
        print(f"[ERR] mods dir not found: {mods_dir}")
        return 1
    libs_dir.mkdir(parents=True, exist_ok=True)

    lines = [
        "# libs 来源记录",
        "",
        f"来源目录：`{mods_dir}`",
        "",
        "| 文件 | 大小 | SHA-256 | 原始文件名 | 说明 |",
        "|---|---|---|---|---|",
    ]
    copied = 0
    for label, pattern, name_template in WANTED:
        matches = sorted(
            p for p in mods_dir.glob(pattern)
            if p.is_file() and "sorter" not in p.name.lower()
        )
        if not matches:
            print(f"[ERR] {label}: no match for {pattern} in {mods_dir}")
            return 1
        if len(matches) > 1:
            print(f"[WARN] {label}: {len(matches)} matches, using newest: {matches[-1].name}")
        src = matches[-1]
        m = VERSION_RE[label].search(src.name)
        version = m.group(1) if m else "unknown"
        dest = libs_dir / name_template.format(version=version)
        shutil.copy2(src, dest)
        copied += 1
        lines.append(
            f"| {dest.name} | {dest.stat().st_size} | `{sha256(dest)}` | {src.name} | {label} |"
        )
        # 解出 JarJar 内嵌 jar（mafglib 内嵌 fabric-api-base / fabric-networking-api-v1）
        nested = []
        with zipfile.ZipFile(src) as z:
            for n in z.namelist():
                if n.startswith("META-INF/jars/") and n.endswith(".jar"):
                    nested_name = Path(n).name
                    nested_dest = libs_dir / nested_name
                    with z.open(n) as f, nested_dest.open("wb") as out:
                        shutil.copyfileobj(f, out)
                    nested.append(nested_dest.name)
                    lines.append(
                        f"| {nested_dest.name} | {nested_dest.stat().st_size} | `{sha256(nested_dest)}` | {src.name}!{n} | {label} JarJar 内嵌 |"
                    )
        print(f"[OK] {label}: {src.name} -> {dest.name} ({dest.stat().st_size} bytes)"
              + (f" + nested {nested}" if nested else ""))

    (libs_dir / "PROVENANCE.md").write_text("\n".join(lines) + "\n", encoding="utf-8")
    print(f"[OK] copied {copied} mod jars -> {libs_dir}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
