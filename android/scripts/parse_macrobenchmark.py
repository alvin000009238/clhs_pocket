#!/usr/bin/env python3
"""Parse AndroidX Macrobenchmark JSON outputs and compute Median/P90/P95/P99/StdDev."""

from __future__ import annotations

import argparse
import json
import math
import statistics
from pathlib import Path


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def percentile(sorted_vals: list[float], q: float) -> float:
    if not sorted_vals:
        return 0.0
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    pos = q * (len(sorted_vals) - 1)
    lo = int(math.floor(pos))
    hi = int(math.ceil(pos))
    frac = pos - lo
    return sorted_vals[lo] * (1.0 - frac) + sorted_vals[hi] * frac


def summarize(runs: list[float]) -> dict[str, object]:
    ordered = sorted(runs)
    return {
        "n": len(ordered),
        "runs": [round(x, 3) for x in runs],
        "median": round(percentile(ordered, 0.50), 3),
        "p90": round(percentile(ordered, 0.90), 3),
        "p95": round(percentile(ordered, 0.95), 3),
        "p99": round(percentile(ordered, 0.99), 3),
        "min": round(ordered[0], 3),
        "max": round(ordered[-1], 3),
        "mean": round(statistics.mean(ordered), 3),
        "stddev": round(statistics.stdev(ordered), 3) if len(ordered) > 1 else 0.0,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument(
        "--dir",
        default="android/benchmark/build/outputs/connected_android_test_additional_output",
    )
    parser.add_argument("--out", default="android/build/macrobench-summary.json")
    args = parser.parse_args()

    search_dir = repo_root() / args.dir
    json_files = sorted(search_dir.rglob("*benchmarkData.json")) if search_dir.exists() else []
    if not json_files:
        raise FileNotFoundError(f"No *benchmarkData.json found under {search_dir}")

    summary: dict[str, object] = {
        "files": [str(p.relative_to(repo_root())) for p in json_files],
        "benchmarks": [],
    }
    for jf in json_files:
        data = json.loads(jf.read_text(encoding="utf-8"))
        ctx = data.get("context", {})
        build = ctx.get("build", {})
        for bench in data.get("benchmarks", []):
            metrics_out = {}
            for m_name, m_val in bench.get("metrics", {}).items():
                runs = [float(x) for x in m_val.get("runs", [])]
                if runs:
                    metrics_out[m_name] = summarize(runs)
            sampled_out = {}
            for m_name, m_val in bench.get("sampledMetrics", {}).items():
                raw_runs = m_val.get("runs", [])
                if not raw_runs:
                    continue
                if isinstance(raw_runs[0], list):
                    pooled = [float(x) for sub in raw_runs for x in sub]
                    iter_medians = [statistics.median([float(x) for x in sub]) for sub in raw_runs if sub]
                    iter_p95s = [percentile(sorted([float(x) for x in sub]), 0.95) for sub in raw_runs if sub]
                    summary_stats = summarize(pooled)
                    summary_stats.pop("runs", None)
                    sampled_out[m_name] = {
                        "iterations": len(raw_runs),
                        "total_frames": len(pooled),
                        "benchmark_p50": m_val.get("P50"),
                        "benchmark_p90": m_val.get("P90"),
                        "benchmark_p95": m_val.get("P95"),
                        "benchmark_p99": m_val.get("P99"),
                        "iter_p50_stddev": round(statistics.stdev(iter_medians), 3) if len(iter_medians) > 1 else 0.0,
                        "iter_p95_stddev": round(statistics.stdev(iter_p95s), 3) if len(iter_p95s) > 1 else 0.0,
                        **summary_stats,
                    }
                else:
                    runs = [float(x) for x in raw_runs]
                    sampled_out[m_name] = summarize(runs)
            summary["benchmarks"].append({
                "className": bench.get("className"),
                "name": bench.get("name"),
                "compilationMode": bench.get("compilationMode"),
                "repeatIterations": bench.get("repeatIterations"),
                "device_model": build.get("model"),
                "device_sdk": build.get("version", {}).get("sdk"),
                "metrics": metrics_out,
                "sampledMetrics": sampled_out,
            })

    out_path = repo_root() / args.out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")
    print(json.dumps(summary, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
