#!/usr/bin/env python3
"""Unified JDK-25 Android verification runner and single-shot report summarizer."""

from __future__ import annotations

import argparse
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class SuiteSummary:
    name: str
    tests: int
    failures: int
    errors: int
    skipped: int
    total_s: float
    failed_cases: tuple[str, ...]
    slowest_cases: tuple[tuple[float, str], ...]


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def android_dir() -> Path:
    return repo_root() / "android"


def gradlew_cmd(root: Path | None = None) -> list[str]:
    base = root if root is not None else android_dir()
    return [str(base / ("gradlew.bat" if os.name == "nt" else "gradlew"))]


def _is_jdk25_dir(candidate: Path) -> bool:
    if not candidate.is_dir():
        return False
    if not (candidate / "lib" / "jvm.cfg").is_file():
        return False
    java_bin = candidate / "bin" / ("java.exe" if os.name == "nt" else "java")
    if not java_bin.is_file():
        return False
    release_file = candidate / "release"
    if release_file.is_file():
        text = release_file.read_text(encoding="utf-8", errors="replace")
        if re.search(r'JAVA_VERSION="25\b', text):
            return True
    return False


def find_jdk25(env: dict[str, str] | None = None) -> Path | None:
    env_map = env if env is not None else os.environ
    candidates: list[Path] = []
    if env_map.get("JAVA_HOME"):
        candidates.append(Path(env_map["JAVA_HOME"]))

    home = Path.home()
    gradle_jdks = home / ".gradle" / "jdks"
    if gradle_jdks.is_dir():
        for child in sorted(gradle_jdks.iterdir(), reverse=True):
            if "25" in child.name:
                candidates.append(child)

    if os.name == "nt":
        for root_dir in (Path(r"C:\Program Files\Android"), Path(r"C:\Program Files\Eclipse Adoptium")):
            if root_dir.is_dir():
                for child in sorted(root_dir.iterdir(), reverse=True):
                    candidates.append(child / "jbr")
                    candidates.append(child)
    else:
        for root_dir in (Path("/Applications"), Path("/usr/lib/jvm")):
            if root_dir.is_dir():
                for child in sorted(root_dir.iterdir(), reverse=True):
                    candidates.append(child / "Contents" / "jbr" / "Contents" / "Home")
                    candidates.append(child)

    seen: set[str] = set()
    for candidate in candidates:
        key = str(candidate).lower()
        if key in seen:
            continue
        seen.add(key)
        if _is_jdk25_dir(candidate):
            return candidate
    return None


def build_gradle_env(base_env: dict[str, str] | None = None) -> dict[str, str]:
    """Return an env dict pinned to one verified JDK 25 while preserving shared Gradle caches."""
    env = dict(base_env if base_env is not None else os.environ)
    jdk = find_jdk25(env)
    if jdk is not None:
        env["JAVA_HOME"] = str(jdk)
        jdk_bin = str(jdk / "bin")
        current_path = env.get("PATH", "")
        if not current_path.lower().startswith(jdk_bin.lower()):
            env["PATH"] = jdk_bin + os.pathsep + current_path
    return env


def build_gradle_args(
    mode: str,
    tests: list[str] | None = None,
    max_workers: int | None = None,
    extra_args: list[str] | None = None,
) -> list[str]:
    if mode == "check":
        args = [":app:testDemoDebugUnitTest"]
        for pattern in tests or []:
            args.extend(["--tests", pattern])
    elif mode == "gate":
        args = [
            ":app:testDemoDebugUnitTest",
            ":app:testProductionDebugUnitTest",
            "--tests",
            "com.clhs.score.FlavorConfigurationTest",
            ":app:lintDemoDebug",
            ":app:assembleDemoDebug",
            ":app:assembleProductionDebug",
            "--warning-mode",
            "all",
        ]
    else:
        raise ValueError(f"Unsupported mode: {mode}")

    if max_workers is not None:
        args.append(f"--max-workers={max_workers}")
    args.append("--console=plain")
    if extra_args:
        args.extend(extra_args)
    return args


def summarize_junit_dir(name: str, xml_dir: Path, top_slow: int = 5) -> SuiteSummary | None:
    if not xml_dir.is_dir():
        return None
    xml_files = sorted(xml_dir.glob("TEST-*.xml"))
    if not xml_files:
        return None

    tests = failures = errors = skipped = 0
    total_s = 0.0
    failed_cases: list[str] = []
    cases: list[tuple[float, str]] = []

    for f in xml_files:
        root = ET.parse(f).getroot()
        tests += int(root.get("tests", 0))
        failures += int(root.get("failures", 0))
        errors += int(root.get("errors", 0))
        skipped += int(root.get("skipped", 0))
        total_s += float(root.get("time", 0.0))
        suite_name = (root.get("name") or f.stem).split(".")[-1]
        for tc in root.findall("testcase"):
            tc_name = f"{suite_name}.{tc.get('name', '?')}"
            tc_time = float(tc.get("time", 0.0))
            cases.append((tc_time, tc_name))
            fail_node = tc.find("failure")
            err_node = tc.find("error")
            if fail_node is not None or err_node is not None:
                node = fail_node if fail_node is not None else err_node
                msg = (node.get("message") or (node.text or "").splitlines()[0] if node is not None else "").strip()
                failed_cases.append(f"{tc_name}: {msg[:140]}" if msg else tc_name)

    cases.sort(reverse=True)
    return SuiteSummary(
        name=name,
        tests=tests,
        failures=failures,
        errors=errors,
        skipped=skipped,
        total_s=round(total_s, 3),
        failed_cases=tuple(failed_cases),
        slowest_cases=tuple(cases[:top_slow]),
    )


def summarize_lint_report(lint_txt: Path) -> tuple[str, list[str]]:
    if not lint_txt.is_file():
        return "not found", []
    lines = lint_txt.read_text(encoding="utf-8", errors="replace").splitlines()
    summary = next((line.strip() for line in reversed(lines) if line.strip()), "empty")
    findings = [
        line.strip()
        for line in lines
        if re.search(r":\s+(Error|Warning):\s+", line)
    ]
    return summary, findings


def extract_compiler_diagnostics(log_text: str) -> list[str]:
    diags: list[str] = []
    for line in log_text.splitlines():
        s = line.strip()
        if s.startswith(("e: ", "w: ")):
            diags.append(s)
    return diags


def print_summary(
    app_build_dir: Path,
    log_text: str = "",
    include_production: bool = True,
    include_lint: bool = True,
) -> None:
    print("=== Verification Summary ===")
    suites = [("Demo", app_build_dir / "test-results" / "testDemoDebugUnitTest")]
    if include_production:
        suites.append(("Production", app_build_dir / "test-results" / "testProductionDebugUnitTest"))

    for label, xml_dir in suites:
        s = summarize_junit_dir(label, xml_dir)
        if s is None:
            print(f"JUnit [{label}]: no XML results found")
            continue
        print(
            f"JUnit [{label}]: {s.tests} tests, {s.failures} failures, {s.errors} errors, "
            f"{s.skipped} skipped ({s.total_s:.2f}s)"
        )
        for fc in s.failed_cases[:10]:
            print(f"  FAIL: {fc}")
        if s.slowest_cases:
            slow_str = ", ".join(f"{name} ({t:.2f}s)" for t, name in s.slowest_cases[:3])
            print(f"  Slowest: {slow_str}")

    if include_lint:
        lint_summary, findings = summarize_lint_report(app_build_dir / "reports" / "lint-results-demoDebug.txt")
        print(f"Lint [demoDebug]: {lint_summary}")
        for f in findings[:10]:
            print(f"  {f}")

    if log_text:
        diags = extract_compiler_diagnostics(log_text)
        print(f"Kotlin compiler diagnostics: {len(diags)}")
        for d in diags[:15]:
            print(f"  {d}")

    apk_root = app_build_dir / "outputs" / "apk"
    if apk_root.is_dir():
        apks = sorted(apk_root.rglob("*.apk"))
        if apks:
            apk_desc = ", ".join(f"{p.name} ({p.stat().st_size / (1024 * 1024):.1f} MB)" for p in apks)
            print(f"APKs: {apk_desc}")


def run_gradle_mode(
    mode: str,
    tests: list[str] | None,
    max_workers: int | None,
    extra_args: list[str],
) -> int:
    env = build_gradle_env()
    args = build_gradle_args(mode=mode, tests=tests, max_workers=max_workers, extra_args=extra_args)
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
    combined = (proc.stdout or "") + "\n" + (proc.stderr or "")

    task_lines = [line for line in combined.splitlines() if line.startswith(("BUILD ", "FAILURE:", "* What went wrong", "Reusing configuration cache", "Configuration cache entry"))]
    for line in task_lines[-12:]:
        print(line)
    if proc.returncode != 0:
        tail = combined.splitlines()[-40:]
        print("--- Failure Output Tail ---")
        print("\n".join(tail))

    print(f"[verify_android] mode={mode} exit={proc.returncode} elapsed={dt:.2f}s JAVA_HOME={env.get('JAVA_HOME', '<unset>')}")
    print_summary(
        app_build_dir=android_dir() / "app" / "build",
        log_text=combined,
        include_production=(mode == "gate"),
        include_lint=(mode == "gate"),
    )
    return proc.returncode


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Unified JDK-25 Android verification runner and report summarizer.")
    sub = parser.add_subparsers(dest="command", required=True)

    p_check = sub.add_parser("check", help="Fast iteration loop: Demo unit tests only (skip Lint and Production APK).")
    p_check.add_argument("--tests", action="append", default=[], help="Gradle --tests filter pattern (repeatable).")
    p_check.add_argument("--max-workers", type=int, default=None)
    p_check.add_argument("gradle_args", nargs=argparse.REMAINDER)

    p_gate = sub.add_parser("gate", help="Full final Android Combined Warning Gate with structured summary.")
    p_gate.add_argument("--max-workers", type=int, default=None)
    p_gate.add_argument("gradle_args", nargs=argparse.REMAINDER)

    sub.add_parser("summarize", help="Print structured summary of existing JUnit XML, Lint, and APK outputs.")
    sub.add_parser("env", help="Print resolved JDK 25 path and non-sensitive toolchain variables.")

    args = parser.parse_args(argv)
    if args.command == "env":
        env = build_gradle_env()
        print(f"JAVA_HOME={env.get('JAVA_HOME', '<not found>')}")
        print(f"ANDROID_HOME={env.get('ANDROID_HOME', '<unset>')}")
        print(f"ANDROID_SDK_ROOT={env.get('ANDROID_SDK_ROOT', '<unset>')}")
        return 0 if env.get("JAVA_HOME") else 1

    if args.command == "summarize":
        print_summary(app_build_dir=android_dir() / "app" / "build")
        return 0

    extra = [a for a in (args.gradle_args or []) if a != "--"]
    if args.command == "check":
        return run_gradle_mode("check", tests=args.tests, max_workers=args.max_workers, extra_args=extra)
    if args.command == "gate":
        return run_gradle_mode("gate", tests=None, max_workers=args.max_workers, extra_args=extra)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
