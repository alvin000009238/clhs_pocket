#!/usr/bin/env bash
# Run StartupBenchmark on one pinned device and summarize the results.
# Usage: ANDROID_SERIAL=emulator-5554 scripts/perf/run_macrobenchmark.sh <label> [iterations] [test-filter]
set -euo pipefail
cd "$(dirname "$0")/../.."
label="${1:?label}"
iterations="${2:-15}"
filter="${3:-com.clhs.score.benchmark.StartupBenchmark}"
: "${ANDROID_SERIAL:?pin the device with ANDROID_SERIAL}"
out="build/perf/macro/$label"
case "$label" in ""|.*|*/*) echo "label must be a plain directory name" >&2; exit 2;; esac
# Never mix traces from two runs or overwrite earlier results: each run needs a new label.
[ ! -e "$out" ] || { echo "$out already exists; choose a new label" >&2; exit 2; }
mkdir -p "$out"
status=0
results=benchmark/build/outputs/connected_android_test_additional_output
rm -rf "$results"
suppress=""
if adb -s "$ANDROID_SERIAL" shell getprop ro.kernel.qemu | grep -q 1 || \
   adb -s "$ANDROID_SERIAL" shell getprop ro.boot.qemu | grep -q 1; then
  suppress="-Pandroid.testInstrumentationRunnerArguments.androidx.benchmark.suppressErrors=EMULATOR"
fi
./gradlew :benchmark:connectedBenchmarkReleaseAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class="$filter" \
  -Pandroid.testInstrumentationRunnerArguments.benchmarkIterations="$iterations" \
  $suppress --console=plain | tee "$out/gradle.log" || status=$?
# Keep results of passing tests even when another test in the class fails.
json="$(find "$results" -name '*benchmarkData.json' | head -1)"
[ -n "$json" ] || { echo "no benchmarkData.json produced" >&2; exit "$(( status ? status : 1 ))"; }
cp "$json" "$out/benchmarkData.json"
find "$results" -name '*.perfetto-trace' -exec cp {} "$out/" \; 2>/dev/null || true
python3 scripts/perf/summarize_macrobenchmark.py "$out/benchmarkData.json" --csv "$out/summary.csv" | tee "$out/summary.md"
exit "$status"
