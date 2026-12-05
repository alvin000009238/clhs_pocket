#!/usr/bin/env python3
"""Inspect APK sizes, compressed download size, DEX stats, and entry breakdowns."""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import zipfile
from pathlib import Path

DEFAULT_APKANALYZER = r"C:\Users\USER\AppData\Local\Android\Sdk\cmdline-tools\latest\bin\apkanalyzer.bat"
DEFAULT_JAVA_HOME = r"C:\Program Files\Android\Android Studio1\jbr"


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def run_apkanalyzer(args: list[str]) -> str:
    env = os.environ.copy()
    if not env.get("JAVA_HOME") and Path(DEFAULT_JAVA_HOME, "lib", "jvm.cfg").is_file():
        env["JAVA_HOME"] = DEFAULT_JAVA_HOME
    exe = DEFAULT_APKANALYZER if Path(DEFAULT_APKANALYZER).exists() else "apkanalyzer"
    proc = subprocess.run([exe] + args, env=env, text=True, encoding="utf-8", errors="replace", capture_output=True)
    if proc.returncode != 0:
        raise RuntimeError(f"apkanalyzer {' '.join(args)} failed: {proc.stderr}")
    return proc.stdout.strip()


def classify_entry(name: str) -> str:
    if name.endswith(".dex") and "/" not in name:
        return "dex"
    if name == "resources.arsc":
        return "resources_arsc"
    if name.startswith("res/"):
        return "res"
    if name.startswith("assets/"):
        return "assets"
    if name.startswith("lib/"):
        return "lib"
    if name.startswith("META-INF/"):
        return "meta_inf"
    if name == "AndroidManifest.xml":
        return "manifest"
    return "other"


def inspect_apk(apk_path: Path) -> dict[str, object]:
    categories: dict[str, dict[str, int]] = {}
    dex_entries: list[dict[str, object]] = []
    asset_entries: list[dict[str, object]] = []
    lib_entries: list[dict[str, object]] = []
    large_entries: list[dict[str, object]] = []

    with zipfile.ZipFile(apk_path, "r") as zf:
        for info in zf.infolist():
            cat = classify_entry(info.filename)
            bucket = categories.setdefault(cat, {"count": 0, "uncompressed_bytes": 0, "compressed_bytes": 0})
            bucket["count"] += 1
            bucket["uncompressed_bytes"] += info.file_size
            bucket["compressed_bytes"] += info.compress_size

            entry_data = {
                "name": info.filename,
                "uncompressed_bytes": info.file_size,
                "compressed_bytes": info.compress_size,
            }
            if cat == "dex":
                dex_entries.append(entry_data)
            elif cat == "assets":
                asset_entries.append(entry_data)
            elif cat == "lib":
                lib_entries.append(entry_data)
            if info.file_size >= 100_000:
                large_entries.append(entry_data)

    large_entries.sort(key=lambda x: int(x["uncompressed_bytes"]), reverse=True)
    asset_entries.sort(key=lambda x: int(x["uncompressed_bytes"]), reverse=True)
    lib_entries.sort(key=lambda x: int(x["uncompressed_bytes"]), reverse=True)
    dex_entries.sort(key=lambda x: x["name"])

    download_size = int(run_apkanalyzer(["apk", "download-size", str(apk_path)]))
    file_size = apk_path.stat().st_size

    dex_summary_lines: list[dict[str, object]] = []
    # Run apkanalyzer dex references once for all dex files
    ref_lines = run_apkanalyzer(["dex", "references", str(apk_path)]).splitlines()
    refs_by_dex: dict[str, int] = {}
    for line in ref_lines:
        parts = line.split("\t")
        if len(parts) == 2:
            refs_by_dex[parts[0].strip()] = int(parts[1].strip())

    # Run apkanalyzer dex packages once across whole APK + per dex file if needed
    for dex_entry in dex_entries:
        dex_name = str(dex_entry["name"])
        out = run_apkanalyzer(["dex", "packages", "--defined-only", "--files", dex_name, str(apk_path)]).splitlines()
        classes_defined = 0
        methods_defined = None
        for line in out:
            if methods_defined is None and line.startswith("P d "):
                header_nums = line.split("\t")[0].split()
                if len(header_nums) >= 3:
                    methods_defined = int(header_nums[2])
            elif line.startswith("C d "):
                classes_defined += 1
        if methods_defined is None:
            raise RuntimeError(f"Missing method count for {dex_name} in {apk_path}")
        dex_summary_lines.append({
            **dex_entry,
            "classes_defined": classes_defined,
            "methods_defined": methods_defined,
            "methods_referenced": refs_by_dex.get(dex_name, 0),
        })

    return {
        "path": str(apk_path.relative_to(repo_root())),
        "apk_bytes": file_size,
        "download_bytes": download_size,
        "categories": categories,
        "dex_files": dex_summary_lines,
        "total_dex_classes_defined": sum(int(d["classes_defined"]) for d in dex_summary_lines),
        "total_dex_methods_defined": sum(int(d["methods_defined"]) for d in dex_summary_lines),
        "total_dex_methods_referenced": sum(int(d["methods_referenced"]) for d in dex_summary_lines),
        "assets": asset_entries,
        "libs": lib_entries,
        "large_entries_gt_100kb": large_entries[:25],
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "apks",
        nargs="*",
        default=[
            "android/app/build/outputs/apk/demo/debug/app-demo-debug.apk",
            "android/app/build/outputs/apk/production/debug/app-production-debug.apk",
            "android/app/build/outputs/apk/production/release/app-production-release.apk",
        ],
    )
    parser.add_argument("--out", default="android/build/apk-size-baseline.json")
    args = parser.parse_args()

    results = []
    for rel in args.apks:
        p = repo_root() / rel
        if not p.exists():
            # Fallback for signed release apk
            if "release-unsigned.apk" in rel:
                alt = p.with_name("app-production-release.apk")
                if alt.exists():
                    p = alt
        if not p.exists():
            raise FileNotFoundError(f"APK not found: {p}")
        results.append(inspect_apk(p))

    out_path = repo_root() / args.out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(results, indent=2), encoding="utf-8")
    print(json.dumps(results, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
