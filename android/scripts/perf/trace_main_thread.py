#!/usr/bin/env python3
"""Aggregate main-thread slices of the target app across Perfetto traces.

Usage: trace_main_thread.py <package> <trace>... [--top N] [--min-depth D] [--max-depth D]
Prints median per-trace total wall time per slice name (ms) and occurrence count.
"""
import statistics
import sys
from collections import defaultdict

from perfetto.trace_processor import TraceProcessor


def main(argv):
    top = 40
    max_depth = 3
    if "--top" in argv:
        i = argv.index("--top"); top = int(argv[i + 1]); argv = argv[:i] + argv[i + 2:]
    if "--max-depth" in argv:
        i = argv.index("--max-depth"); max_depth = int(argv[i + 1]); argv = argv[:i] + argv[i + 2:]
    package, traces = argv[0], argv[1:]
    totals = defaultdict(list)
    counts = defaultdict(list)
    states = defaultdict(list)
    for path in traces:
        tp = TraceProcessor(trace=path)
        query = f"""
            select s.name as name, sum(s.dur) as dur, count(*) as cnt
            from slice s join thread_track tt on s.track_id = tt.id
            join thread t using(utid) join process p using(upid)
            where p.name like '{package}%' and t.is_main_thread = 1 and s.depth <= {max_depth}
            group by s.name
        """
        seen = set()
        for row in tp.query(query):
            name = row.name if len(row.name) < 90 else row.name[:87] + "..."
            totals[name].append(row.dur / 1e6)
            counts[name].append(row.cnt)
            seen.add(name)
        state_query = f"""
            select ts.state as state, sum(ts.dur) as dur
            from thread_state ts join thread t using(utid) join process p using(upid)
            where p.name like '{package}%' and t.is_main_thread = 1
            group by ts.state
        """
        for row in tp.query(state_query):
            states[row.state].append(row.dur / 1e6)
        tp.close()
    n = len(traces)
    print(f"traces={n}")
    print("main-thread state (median ms):", {k: round(statistics.median(v + [0] * (n - len(v))), 1) for k, v in states.items()})
    ranked = sorted(totals.items(), key=lambda kv: -statistics.median(kv[1] + [0] * (n - len(kv[1]))))
    for name, values in ranked[:top]:
        values = values + [0] * (n - len(values))
        print(f"{statistics.median(values):9.1f} ms  x{statistics.median(counts[name]):5.0f}  {name}")


if __name__ == "__main__":
    main(sys.argv[1:])
