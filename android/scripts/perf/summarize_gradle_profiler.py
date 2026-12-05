#!/usr/bin/env python3
"""Summarize measured builds from a gradle-profiler log (profile.log), times in ms.

benchmark.csv is not used: titles with commas are unquoted and scenarios with
different warm-up counts are misaligned there.

Usage: summarize_gradle_profiler.py <output-dir>/profile.log
"""
import re
import statistics
import sys

SCENARIO = re.compile(r"^\* Running scenario (.+) using Gradle .* \(scenario \d+/\d+\)")
MEASURED = re.compile(r"^\* Running measured build #\d+")
EXECUTION = re.compile(r"^Execution time (\d+) ms")


def percentile(values, pct):
    ordered = sorted(values)
    rank = (len(ordered) - 1) * pct / 100.0
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (rank - low)


def parse(path):
    results, scenario, measuring = {}, None, False
    with open(path, encoding="utf-8") as handle:
        for line in handle:
            line = line.rstrip()
            if match := SCENARIO.match(line):
                scenario, measuring = match.group(1), False
                results[scenario] = []
            elif line.startswith("* Running "):
                measuring = bool(MEASURED.match(line))
            elif measuring and (match := EXECUTION.match(line)):
                results[scenario].append(float(match.group(1)))
                measuring = False
    return results


def main(path):
    print("| scenario | n | median ms | p90 ms | min ms | max ms | CV % |")
    print("|---|---:|---:|---:|---:|---:|---:|")
    for scenario, values in parse(path).items():
        if not values:
            continue
        mean = statistics.fmean(values)
        cv = 100.0 * statistics.stdev(values) / mean if len(values) > 1 else 0.0
        print(f"| {scenario} | {len(values)} | {statistics.median(values):.0f} | "
              f"{percentile(values, 90):.0f} | {min(values):.0f} | {max(values):.0f} | {cv:.1f} |")


if __name__ == "__main__":
    main(sys.argv[1])
