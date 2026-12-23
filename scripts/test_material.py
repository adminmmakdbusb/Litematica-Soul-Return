"""Run offline tests and optionally compare order policies on single-region schematics."""
import os
import sys
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory

from build_mod import JDK21_HOME, ROOT

package = Path("com/soulreturn/material")
main = ROOT / "src/main/java" / package
tests = ROOT / "src/test/java" / package
sources = [main / name for name in (
    "SurvivalHand.java", "SupplyLedger.java", "CachePolicy.java", "SlotPressure.java",
    "SlotBudget.java", "TerminalPull.java", "StorageQueue.java", "MaterialOrder.java", "DemandWindow.java",
)]
sources.extend(main.parent / "print" / file for file in ("LayerSettle.java", "SignPass.java"))
cases = sorted(tests.parent.glob("*/*Test.java"))
assert cases
with TemporaryDirectory() as out:
    run([JDK21_HOME / "bin/javac.exe", "-encoding", "UTF-8", "--release", "21",
         "-d", out, *sources, *cases], check=True)
    for case in cases:
        run([JDK21_HOME / "bin/java.exe", "-cp", out,
             f"com.soulreturn.{case.parent.name}.{case.stem}"], check=True)
    if sys.argv[1:]:
        cp = os.pathsep.join([out, str(ROOT / "cpjars/*"), str(ROOT / "libs/*")])
        run([JDK21_HOME / "bin/javac.exe", "-encoding", "UTF-8", "--release", "21",
             "-proc:none", "-cp", cp, "-d", out, tests / "OrderBenchmark.java"], check=True)
        run([JDK21_HOME / "bin/java.exe", "-Dstdout.encoding=UTF-8", "-Dsoul_return.replay=true", "-cp", cp, "com.soulreturn.material.OrderBenchmark",
             *(Path(f).resolve() for f in sys.argv[1:])], cwd=out, check=True)

    run([sys.executable, "-B", ROOT / "scripts/test_inventory.py",
         *(Path(out) / f"replay-{i}.tsv" for i in range(len(sys.argv) - 1))], check=True)
