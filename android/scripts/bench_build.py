#!/usr/bin/env python3
"""Reproducible Gradle build-time and --profile benchmark runner for CLHS Pocket."""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import shutil
import statistics
import subprocess
import sys
import time
from pathlib import Path

DEFAULT_JAVA_HOME = r"C:\Program Files\Android\Android Studio1\jbr"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def android_dir() -> Path:
    return repo_root() / "android"


def gradlew_cmd() -> list[str]:
    if os.name == "nt":
        return [str(android_dir() / "gradlew.bat")]
    return [str(android_dir() / "gradlew")]


def build_env() -> dict[str, str]:
    env = os.environ.copy()
    if not env.get("JAVA_HOME") or not Path(env["JAVA_HOME"], "lib", "jvm.cfg").exists():
        # Check default Windows Studio JBR path
        if Path(DEFAULT_JAVA_HOME).exists():
            env["JAVA_HOME"] = DEFAULT_JAVA_HOME
    return env


def run_gradle(args: list[str], env: dict[str, str], check: bool = True) -> tuple[float, subprocess.CompletedProcess[str]]:
    cmd = gradlew_cmd() + args
    t0 = time.perf_counter()
    proc = subprocess.run(
        cmd,
        cwd=str(android_dir()),
        env=env,
        text=True,
        encoding="utf-8",
        errors="replace",
        capture_output=True,
    )
    dt = time.perf_counter() - t0
    if check and proc.returncode != 0:
        sys.stderr.write(f"Command failed ({proc.returncode}): {' '.join(cmd)}\n")
        sys.stderr.write(proc.stdout[-4000:] + "\n")
        sys.stderr.write(proc.stderr[-4000:] + "\n")
        raise RuntimeError(f"Gradle failed: {' '.join(args)}")
    return dt, proc


def stats(samples: list[float]) -> dict[str, float]:
    ordered = sorted(samples)
    med = statistics.median(ordered)
    mn = ordered[0]
    mx = ordered[-1]
    sd = statistics.stdev(ordered) if len(ordered) > 1 else 0.0
    return {
        "n": len(ordered),
        "samples_s": [round(x, 3) for x in samples],
        "median_s": round(med, 3),
        "min_s": round(mn, 3),
        "max_s": round(mx, 3),
        "spread_s": round(mx - mn, 3),
        "stddev_s": round(sd, 3),
    }


def bench_config_cc(iterations: int, env: dict[str, str]) -> dict[str, object]:
    cc_dir = android_dir() / ".gradle" / "configuration-cache"
    miss_samples: list[float] = []
    hit_samples: list[float] = []
    sample_orders: list[list[str]] = []
    args = [":app:help", "--console=plain"]
    # Warmup
    run_gradle(args, env)
    for i in range(iterations):
        order = ["miss", "hit"] if i % 2 == 0 else ["hit", "miss"]
        sample_orders.append(order)
        if order[0] == "hit":
            run_gradle(args, env)
        for sample in order:
            if sample == "miss" and cc_dir.exists():
                expected_root = (android_dir() / ".gradle").resolve()
                if cc_dir.resolve() != expected_root / "configuration-cache":
                    raise RuntimeError(f"Unexpected configuration cache location: {cc_dir}")
                shutil.rmtree(cc_dir)
            elapsed, result = run_gradle(args, env)
            expected = "Reusing configuration cache." if sample == "hit" else "Configuration cache entry stored."
            if expected not in result.stdout:
                raise RuntimeError(f"Gradle did not report a configuration-cache {sample}")
            (miss_samples if sample == "miss" else hit_samples).append(elapsed)
        print(f"[config] iter {i+1}/{iterations}: miss={miss_samples[-1]:.2f}s, hit={hit_samples[-1]:.2f}s", flush=True)
    return {
        "cc_miss": stats(miss_samples),
        "cc_hit": stats(hit_samples),
        "sample_orders": sample_orders,
    }


def release_task_args(task: str, env: dict[str, str]) -> list[str]:
    args = [task, "--console=plain"]
    if "ProductionRelease" in task and not env.get("ANDROID_RELEASE_KEYSTORE"):
        args.extend(["-x", "validateSigningProductionRelease"])
    return args


def bench_clean_task(task: str, iterations: int, env: dict[str, str]) -> dict[str, object]:
    samples: list[float] = []
    task_args = release_task_args(task, env)
    for i in range(iterations):
        run_gradle(["clean", "--console=plain"], env)
        dt, _ = run_gradle(task_args, env)
        samples.append(dt)
        print(f"[clean {task}] iter {i+1}/{iterations}: {dt:.2f}s", flush=True)
    return stats(samples)


def bench_incremental(target_rel: str, task: str, iterations: int, env: dict[str, str]) -> dict[str, object]:
    target = repo_root() / target_rel
    original = target.read_bytes()
    samples: list[float] = []
    args = [task, "--console=plain", "--no-build-cache"]
    try:
        # Ensure up-to-date baseline before measuring incremental edits
        run_gradle(args, env)
        for i in range(iterations):
            marker = f"\n// incremental-benchmark-marker-{i}\n".encode("utf-8")
            target.write_bytes(original + marker)
            dt, _ = run_gradle(args, env)
            samples.append(dt)
            print(f"[incremental {task}] iter {i+1}/{iterations}: {dt:.2f}s", flush=True)
            # Revert and re-sync between iterations so every edit starts from clean state
            target.write_bytes(original)
            run_gradle(args, env)
    finally:
        target.write_bytes(original)
    return stats(samples)


def parse_profile_html(profile_path: Path) -> list[dict[str, object]]:
    html = profile_path.read_text(encoding="utf-8", errors="replace")
    # Extract task rows from Gradle --profile HTML:
    # <tr><td class="indentPath">:app:compileDemoDebugKotlin</td><td class="numeric">12.34s</td>...
    rows = re.findall(
        r"<tr>\s*<td[^>]*>(:[^<]+)</td>\s*<td class=\"numeric\">([^<]+)</td>",
        html,
    )
    parsed: list[dict[str, object]] = []
    for task_name, dur_text in rows:
        dur_text = dur_text.strip()
        secs = 0.0
        m_min = re.match(r"^(?:(\d+)m)?\s*([\d.]+)s$", dur_text)
        if m_min:
            mins = int(m_min.group(1) or 0)
            secs = mins * 60.0 + float(m_min.group(2))
        else:
            continue
        parsed.append({"task": task_name, "duration_s": round(secs, 3), "raw": dur_text})
    parsed.sort(key=lambda r: float(r["duration_s"]), reverse=True)
    return parsed


def run_profile(task: str, env: dict[str, str]) -> dict[str, object]:
    profile_dir = android_dir() / "build" / "reports" / "profile"
    before = set(profile_dir.glob("profile-*.html")) if profile_dir.exists() else set()
    run_gradle(["clean", "--console=plain"], env)
    dt, _ = run_gradle(release_task_args(task, env) + ["--profile"], env)
    after = set(profile_dir.glob("profile-*.html")) if profile_dir.exists() else set()
    new_files = sorted(after - before, key=lambda p: p.stat().st_mtime)
    newest = new_files[-1] if new_files else max(after, key=lambda p: p.stat().st_mtime)
    top_tasks = parse_profile_html(newest)[:20]
    print(f"[profile {task}] total={dt:.2f}s, report={newest.name}", flush=True)
    return {
        "total_s": round(dt, 3),
        "report_path": str(newest.relative_to(repo_root())),
        "top_tasks": top_tasks,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--iterations", type=int, default=3)
    parser.add_argument("--mode", choices=["all", "config", "clean-demo", "clean-release", "incremental", "profile"], default="all")
    parser.add_argument("--inc-file", default="android/app/src/main/java/com/clhs/score/ui/DeveloperSettingsScreen.kt")
    parser.add_argument("--out", default="android/build/bench-build-results.json")
    args = parser.parse_args()

    env = build_env()
    # Warm up daemon first
    run_gradle(["--version"], env)

    results: dict[str, object] = {}
    if args.mode in ("all", "config"):
        results["configuration"] = bench_config_cc(args.iterations, env)
    if args.mode in ("all", "clean-demo"):
        results["clean_demo_debug"] = bench_clean_task(":app:assembleDemoDebug", args.iterations, env)
    if args.mode in ("all", "clean-release"):
        results["clean_production_release"] = bench_clean_task(":app:assembleProductionRelease", args.iterations, env)
    if args.mode in ("all", "incremental"):
        results["incremental_demo_debug"] = bench_incremental(args.inc_file, ":app:assembleDemoDebug", args.iterations, env)
    if args.mode in ("all", "profile"):
        results["profile_demo_debug"] = run_profile(":app:assembleDemoDebug", env)
        results["profile_production_release"] = run_profile(":app:assembleProductionRelease", env)

    out_path = repo_root() / args.out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(json.dumps(results, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
