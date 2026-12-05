#!/usr/bin/env python3
"""Compare two Macrobenchmark benchmarkData.json files per (benchmark, metric).

Usage: compare_macrobenchmark.py <before.json> <after.json> [--seed N]

Reports medians, relative change, a 95% bootstrap confidence interval for the
relative median change and a two-sided Mann-Whitney U p-value (normal
approximation, tie-corrected). A change counts as significant only when the
confidence interval excludes zero and p < 0.05.
"""
import gzip
import json
import math
import random
import statistics
import sys


def load(path):
    opener = gzip.open if str(path).endswith(".gz") else open
    with opener(path, "rt", encoding="utf-8") as handle:
        data = json.load(handle)
    out = {}
    for bench in data["benchmarks"]:
        name = f'{bench["className"].rsplit(".", 1)[-1]}.{bench["name"]}'
        for key in ("metrics", "sampledMetrics"):
            for metric, values in bench.get(key, {}).items():
                runs = values.get("runs") or []
                if runs and isinstance(runs[0], list):
                    # Frames within one iteration are correlated: compare per-iteration percentiles.
                    for pct in (50, 90):
                        out[(name, f"{metric} p{pct}/iteration")] = [percentile(run, pct) for run in runs if run]
                elif runs:
                    out[(name, metric)] = runs
    return out


def percentile(values, pct):
    ordered = sorted(values)
    rank = (len(ordered) - 1) * pct / 100.0
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    return ordered[low] + (ordered[high] - ordered[low]) * (rank - low)


def mann_whitney_p(a, b):
    combined = sorted([(v, 0) for v in a] + [(v, 1) for v in b])
    ranks = [0.0] * len(combined)
    i = 0
    tie_term = 0.0
    while i < len(combined):
        j = i
        while j + 1 < len(combined) and combined[j + 1][0] == combined[i][0]:
            j += 1
        for k in range(i, j + 1):
            ranks[k] = (i + j) / 2.0 + 1
        t = j - i + 1
        tie_term += t ** 3 - t
        i = j + 1
    n1, n2 = len(a), len(b)
    r1 = sum(r for r, (_, group) in zip(ranks, combined) if group == 0)
    u = r1 - n1 * (n1 + 1) / 2.0
    mean = n1 * n2 / 2.0
    n = n1 + n2
    var = n1 * n2 / 12.0 * ((n + 1) - tie_term / (n * (n - 1)))
    if var <= 0:
        return 1.0
    z = (abs(u - mean) - 0.5) / math.sqrt(var)
    return math.erfc(max(z, 0.0) / math.sqrt(2))


def relative_change(before, after):
    # abs(): frameOverrunMs medians can be negative; a larger value must stay a positive change.
    return 100.0 * (after - before) / abs(before) if before else 0.0


def bootstrap_ci(a, b, rng, rounds=2000):
    deltas = []
    for _ in range(rounds):
        ma = statistics.median(rng.choices(a, k=len(a)))
        mb = statistics.median(rng.choices(b, k=len(b)))
        deltas.append(relative_change(ma, mb))
    deltas.sort()
    return deltas[int(0.025 * rounds)], deltas[int(0.975 * rounds) - 1]


def main(argv):
    seed = 1
    if "--seed" in argv:
        i = argv.index("--seed"); seed = int(argv[i + 1]); argv = argv[:i] + argv[i + 2:]
    before, after = load(argv[0]), load(argv[1])
    rng = random.Random(seed)
    for side, missing in (("after", before.keys() - after.keys()), ("before", after.keys() - before.keys())):
        for name, metric in sorted(missing):
            print(f"warning: {name} {metric} missing from {side}; not compared", file=sys.stderr)
    print("| benchmark | metric | before median | after median | change % | 95% CI % | p | significant |")
    print("|---|---|---:|---:|---:|---:|---:|---|")
    for key in sorted(before.keys() & after.keys()):
        a, b = before[key], after[key]
        ma, mb = statistics.median(a), statistics.median(b)
        low, high = bootstrap_ci(a, b, rng)
        p = mann_whitney_p(a, b)
        significant = "yes" if p < 0.05 and (low > 0 or high < 0) else "no"
        print(f"| {key[0]} | {key[1]} | {ma:.1f} | {mb:.1f} | {relative_change(ma, mb):+.1f} | "
              f"[{low:+.1f}, {high:+.1f}] | {p:.3f} | {significant} |")


if __name__ == "__main__":
    main(sys.argv[1:])
