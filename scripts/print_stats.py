"""Summarize Soul_Return print reports from latest.log or archived .log.gz files."""
import argparse
import gzip
import re
from pathlib import Path


def reports(path):
    preflight = diag = placement = None
    inventory = []
    opener = gzip.open if path.suffix.lower() == ".gz" else open
    with opener(path, "rb") as log:
        for raw in log:
            if b"com.soulreturn.SoulReturn/" not in raw:
                continue
            try:
                line = raw.decode("utf-8")
            except UnicodeDecodeError:
                line = raw.decode("gb18030", errors="replace")
            start = re.search(r"Preflight: done=(\d+)/(\d+)", line)
            if start:
                preflight = tuple(map(int, start.groups()))
                diag = placement = None
                inventory = []
            if re.search(r"\[DIAG\] (?:MATERIAL_(?:BALANCE|SOURCE|ITEM)|RECEIPT_\w+|TSS_RECEIPT|CLEANUP) ", line):
                inventory.append(line.split("[DIAG] ", 1)[1].strip())
            if "[DIAG] PLACEMENT " in line:
                placement = line.split("[DIAG] ", 1)[1].strip()
            if "[DIAG] TYPE_SUMMARY " in line:
                diag = dict(re.findall(r"(\w+)=(\d+)", line))
            if "[Soul_Return] " in line:
                if "本次发送 " in line:
                    details = diag or {}
                    if inventory:
                        details["inventory"] = inventory
                    yield line, preflight, details, placement
                preflight = diag = placement = None
                inventory = []


def describe(line, preflight, diag, placement=None):
    fields = dict(re.findall(
        r"(?<!≠)(目标|正确|本次发送|缺料|类型错|属性错|工作点|源失败|本地命中|创造槽写入|暂缓) (\d+)", line.split("[DIAG]", 1)[0]))
    timing = re.search(r"打印/验证 (\d+)ms", line)
    local = re.search(r"本地命中 \d+/等待 (\d+)", line)
    if local:
        fields["取料等待"] = local[1]
    stamp = re.search(r"\d\d:\d\d:\d\d", line)
    title = line.split("[Soul_Return] ", 1)[-1].split("：目标 ", 1)[0]
    mode = "生存" if "本地命中" in fields else "创造" if int(fields.get("创造槽写入", 0)) > 0 else ""
    print(stamp[0] if stamp else "", title, mode, "补漏" if "模式：补漏" in line else "批量")
    print("  " + "  ".join(f"{k} {v}" for k, v in fields.items()))
    wall = int(timing[1]) if timing else 0
    if wall and preflight and preflight[1] == int(fields.get("目标", -1)) and "正确" in fields:
        delta = int(fields["正确"]) - preflight[0]
        print(f"  打印及验证 {wall / 1000:.3f}s  净增正确 {delta} 格  {delta * 1000 / wall:.2f} 格/秒")
    if placement:
        print("  " + placement)
    io = re.search(r"\[DIAG\] (IO (?:\w+=\d+ *)+)", line)
    if io:
        print("  " + io[1].strip())
    for entry in diag.get("inventory", ()):
        print("  " + entry)
    if "sends" in diag:
        print("  " + "  ".join(f"{k}={diag[k]}" for k in
              ("sends", "persistMismatchTotal", "localActualSelMismatch", "sendBadTotal") if k in diag))
    hand = re.search(r"HAND_SYNC (.*?)(?= \[DIAG\]| 样例| 警告| 不支持明细|$)", line)
    if hand:
        print("  " + hand[0].strip())
    space = re.search(r"SPACE episodes=\d+(?: \w+=(?:\d+|true|false))*", line)
    if space:
        print("  " + space[0])
    costs = re.search(r"PRINT_TICKS total=(\d+) costs=\{([^}]*)\}", line)
    if costs:
        ticks = int(costs[1])
        parts = [(key, int(n)) for key, n in re.findall(r"(\w+)=(\d+)", costs[2])]
        if ticks != sum(n for _, n in parts):
            raise ValueError("PRINT_TICKS 分项与合计不符")
        print(f"  活跃 {ticks} tick  " + "  ".join(
            f"{key} {n} ({n / max(1, ticks):.1%})" for key, n in sorted(parts, key=lambda pair: -pair[1])))
        print("  " + "  ".join(re.findall(r"(?:linkedPoints|linkedLayers|carryPlans)=\d+", line)))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("logs", nargs="+", type=Path)
    for path in parser.parse_args().logs:
        print(path.name)
        found = False
        for report in reports(path):
            found = True
            describe(*report)
        if not found:
            print("  未找到完整打印报告")


if __name__ == "__main__":
    main()
