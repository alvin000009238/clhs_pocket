#!/usr/bin/env python3
"""Summarize Macrobenchmark JSON output (median / P90 / P95 / P99 / CV).

Usage: summarize_macrobenchmark.py <benchmarkData.json> [...] [--csv out.csv]
"""
import gzip
import json
import statistics
import sys


def percentile(values, pct):
    ordered = sorted(values)
    if not ordered:
        return float("nan")
    rank = (len(ordered) - 1) * pct / 100.0
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (rank - low)


def rows(path):
    opener = gzip.open if str(path).endswith(".gz") else open
    with opener(path, "rt", encoding="utf-8") as handle:
        data = json.load(handle)
    for bench in data.get("benchmarks", []):
        name = f"{bench.get('className', '').split('.')[-1]}.{bench['name']}"
        for kind in ("metrics", "sampledMetrics"):
            for metric, payload in bench.get(kind, {}).items():
                runs = payload.get("runs") or []
                if kind == "sampledMetrics":
                    runs = [value for run in runs for value in run]
                if not runs:
                    continue
                mean = statistics.fmean(runs)
                stdev = statistics.stdev(runs) if len(runs) > 1 else 0.0
                yield {
                    "benchmark": name,
                    "metric": metric,
                    "n": len(runs),
                    "median": statistics.median(runs),
                    "p90": percentile(runs, 90),
                    "p95": percentile(runs, 95),
                    "p99": percentile(runs, 99),
                    "min": min(runs),
                    "max": max(runs),
                    "cv_pct": 100.0 * stdev / mean if mean else 0.0,
                }


def main(argv):
    csv_path = None
    if "--csv" in argv:
        index = argv.index("--csv")
        csv_path = argv[index + 1]
        argv = argv[:index] + argv[index + 2:]
    all_rows = [row for path in argv for row in rows(path)]
    header = ["benchmark", "metric", "n", "median", "p90", "p95", "p99", "min", "max", "cv_pct"]
    print("| " + " | ".join(header) + " |")
    print("|" + "---|" * len(header))
    for row in all_rows:
        print("| " + " | ".join(
            f"{row[key]:.1f}" if isinstance(row[key], float) else str(row[key]) for key in header
        ) + " |")
    if csv_path:
        with open(csv_path, "w", encoding="utf-8") as handle:
            handle.write(",".join(header) + "\n")
            for row in all_rows:
                handle.write(",".join(str(row[key]) for key in header) + "\n")


if __name__ == "__main__":
    main(sys.argv[1:])
