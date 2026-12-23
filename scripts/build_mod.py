#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""手工 javac 编译 + Python 打包（不依赖 Gradle / 网络）。

流程：
  1. 读 gradle.properties（UTF-8，支持 \\uXXXX 转义）作为唯一配置源；
  2. javac (JDK 21, --release 21) 编译 src/main/java，classpath = cpjars/* + libs/*；
  3. 复制 src/main/resources 到 build/resources/main，仅对 META-INF/neoforge.mods.toml
     做 ${...} 占位符替换（与 Gradle ProcessResources 行为一致）；
  4. 写 MANIFEST.MF（纯 ASCII），按确定顺序 zip 成 build/libs/<mod_jar_name>-<mod_version>.jar；
  5. 校验 jar（mods.toml 存在、class 版本 65、文件名合法），输出大小与 SHA-256。

用法（在项目根目录）：
  python scripts/build_mod.py
  python scripts/build_mod.py --skip-compile      # 只重新打包
  python scripts/build_mod.py --extra-src smoke   # 额外源码目录（通常不需要）
"""
from __future__ import annotations

import argparse
import hashlib
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
import os
JDK21_HOME = Path(os.environ["JAVA_HOME"])
JAVAC = JDK21_HOME / "bin" / "javac.exe"

# Windows 文件名禁用字符
ILLEGAL_FILENAME = set('<>:"/\\|?*')


def load_props(path: Path) -> dict[str, str]:
    props: dict[str, str] = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or line.startswith("!") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        v = v.strip()
        v = re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), v)
        v = v.replace("\\:", ":").replace("\\=", "=")
        props[k.strip()] = v
    return props


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def run(cmd: list[str], cwd: Path) -> None:
    print("[RUN]", " ".join(str(c) for c in cmd[:8]), "..." if len(cmd) > 8 else "")
    proc = subprocess.run(cmd, cwd=str(cwd), capture_output=True, text=True, encoding="utf-8", errors="replace")
    if proc.stdout.strip():
        print(proc.stdout.rstrip())
    if proc.stderr.strip():
        print(proc.stderr.rstrip(), file=sys.stderr)
    if proc.returncode != 0:
        raise SystemExit(f"[ERR] command failed ({proc.returncode})")


def expand_resources(props: dict[str, str], props_map: dict[str, str]) -> Path:
    src = ROOT / "src" / "main" / "resources"
    dst = ROOT / "build" / "resources" / "main"
    if dst.exists():
        shutil.rmtree(dst)
    shutil.copytree(src, dst)
    toml = dst / "META-INF" / "neoforge.mods.toml"
    if not toml.is_file():
        raise SystemExit(f"[ERR] missing {toml}")
    text = toml.read_text(encoding="utf-8")
    for k, v in props_map.items():
        text = text.replace("${" + k + "}", v)
    leftovers = sorted(set(re.findall(r"\$\{([^}]+)\}", text)))
    if leftovers:
        raise SystemExit(f"[ERR] unresolved placeholders in neoforge.mods.toml: {leftovers}")
    toml.write_text(text, encoding="utf-8", newline="\n")
    return dst


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--skip-compile", action="store_true")
    ap.add_argument("--extra-src", action="append", default=[])
    ap.add_argument("--no-sha", action="store_true")
    args = ap.parse_args()

    props = load_props(ROOT / "gradle.properties")
    props_map = {
        "mod_id": props["mod_id"],
        "mod_version": props["mod_version"],
        "mod_license": props["mod_license"],
        "minecraft_version_range": props["minecraft_version_range"],
        "neo_version_range": props["neo_version_range"],
        "loader_version_range": props["loader_version_range"],
        "forgematica_version_range": props["forgematica_version_range"],
        "mafglib_version_range": props["mafglib_version_range"],
        "sophisticatedbackpacks_version_range": props["sophisticatedbackpacks_version_range"],
        "sophisticatedcore_version_range": props["sophisticatedcore_version_range"],
        "forgematica_version": props["forgematica_version"],
        "mafglib_version": props["mafglib_version"],
        "sophisticatedbackpacks_version": props["sophisticatedbackpacks_version"],
        "sophisticatedcore_version": props["sophisticatedcore_version"],
    }

    jar_base = props["mod_jar_name"]
    bad = sorted({c for c in jar_base if c in ILLEGAL_FILENAME})
    if bad:
        raise SystemExit(f"[ERR] mod_jar_name contains illegal Windows filename chars: {bad!r} ({jar_base!r})")
    jar_name = f"{jar_base}-{props['mod_version']}.jar"
    if any(c in ILLEGAL_FILENAME for c in jar_name):
        raise SystemExit(f"[ERR] jar name contains illegal chars: {jar_name!r}")

    classes_dir = ROOT / "build" / "classes" / "java" / "main"
    resources_dir = expand_resources(props, props_map)

    if not args.skip_compile:
        if not JAVAC.is_file():
            raise SystemExit(f"[ERR] JDK 21 javac not found: {JAVAC}")
        sources = sorted((ROOT / "src" / "main" / "java").rglob("*.java"))
        for extra in args.extra_src:
            sources += sorted((ROOT / extra).rglob("*.java"))
        if not sources:
            raise SystemExit("[ERR] no .java files under src/main/java")
        if classes_dir.exists():
            shutil.rmtree(classes_dir)
        classes_dir.mkdir(parents=True, exist_ok=True)
        cp = "cpjars/*;libs/*"
        cmd = [
            str(JAVAC),
            "-encoding", "UTF-8",
            "-g",
            "-parameters",
            "--release", "21",
            "-proc:none",
            "-cp", cp,
            "-d", str(classes_dir),
        ] + [str(p) for p in sources]
        run(cmd, ROOT)
        print(f"[OK] compiled {len(sources)} java files -> {classes_dir}")

    manifest = (
        "Manifest-Version: 1.0\r\n"
        f"Implementation-Title: {props['mod_id']}\r\n"
        f"Implementation-Version: {props['mod_version']}\r\n"
        "Created-By: build-env/scripts/build_mod.py\r\n"
        "\r\n"
    )
    stage = ROOT / "build" / "jar-stage"
    if stage.exists():
        shutil.rmtree(stage)
    stage.mkdir(parents=True)
    shutil.copytree(classes_dir, stage, dirs_exist_ok=True)
    shutil.copytree(resources_dir, stage, dirs_exist_ok=True)
    (stage / "META-INF" / "MANIFEST.MF").write_text(manifest, encoding="ascii", newline="")

    out_dir = ROOT / "build" / "libs"
    out_dir.mkdir(parents=True, exist_ok=True)
    out_jar = out_dir / jar_name
    if out_jar.exists():
        out_jar.unlink()
    files = sorted(p for p in stage.rglob("*") if p.is_file())
    with zipfile.ZipFile(out_jar, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr("META-INF/MANIFEST.MF", manifest)
        for p in files:
            rel = p.relative_to(stage).as_posix()
            if rel == "META-INF/MANIFEST.MF":
                continue
            z.write(p, rel)

    # --- 校验 jar ---
    with zipfile.ZipFile(out_jar) as z:
        names = z.namelist()
        assert "META-INF/neoforge.mods.toml" in names, "mods.toml missing in jar"
        assert "META-INF/MANIFEST.MF" in names, "manifest missing in jar"
        class_files = [n for n in names if n.endswith(".class")]
        assert class_files, "no class files in jar"
        for n in class_files:
            head = z.read(n)[:8]
            major = int.from_bytes(head[6:8], "big")
            if major != 65:
                raise SystemExit(f"[ERR] {n} has class major {major}, expected 65 (Java 21)")
        toml_text = z.read("META-INF/neoforge.mods.toml").decode("utf-8")
        assert f'modId="{props["mod_id"]}"' in toml_text, "modId mismatch in jar toml"
        assert "displayName=" in toml_text, "displayName missing"

    print(f"[OK] JAR: {out_jar}")
    print(f"[OK] size={out_jar.stat().st_size} bytes, entries={len(names)}, classes={len(class_files)}")
    if not args.no_sha:
        print(f"[OK] SHA256={sha256(out_jar)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
