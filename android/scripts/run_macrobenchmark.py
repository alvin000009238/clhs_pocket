#!/usr/bin/env python3
"""Reproducible AndroidX Macrobenchmark runner with explicit ANDROID_SERIAL pinning."""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

DEFAULT_JAVA_HOME = r"C:\Program Files\Android\Android Studio1\jbr"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def android_dir() -> Path:
    return repo_root() / "android"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", required=True, help="Explicit adb device serial for ANDROID_SERIAL")
    parser.add_argument(
        "--test",
        default="com.clhs.score.benchmark.StartupBenchmark",
        help="Instrumentation class or Class#method filter",
    )
    parser.add_argument("--emulator-check", action="store_true", help="Pass suppressErrors=EMULATOR (functional check only)")
    parser.add_argument("--out", default="android/build/macrobench-summary.json")
    args = parser.parse_args()

    env = os.environ.copy()
    if not env.get("JAVA_HOME") or not Path(env["JAVA_HOME"], "lib", "jvm.cfg").exists():
        env["JAVA_HOME"] = DEFAULT_JAVA_HOME
    env["ANDROID_SERIAL"] = args.serial

    gradlew = str(android_dir() / ("gradlew.bat" if os.name == "nt" else "gradlew"))
    cmd = [
        gradlew,
        ":benchmark:connectedBenchmarkReleaseAndroidTest",
        f"-Pandroid.testInstrumentationRunnerArguments.class={args.test}",
        "-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.enabledRules=Macrobenchmark",
        "--console=plain",
    ]
    if args.emulator_check:
        cmd.append("-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR")

    print("Running:", " ".join(cmd), "with ANDROID_SERIAL=", args.serial, flush=True)
    proc = subprocess.run(cmd, cwd=str(android_dir()), env=env)
    if proc.returncode != 0:
        return proc.returncode

    parse_script = Path(__file__).with_name("parse_macrobenchmark.py")
    subprocess.run([sys.executable, str(parse_script), "--out", args.out], cwd=str(repo_root()), check=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
