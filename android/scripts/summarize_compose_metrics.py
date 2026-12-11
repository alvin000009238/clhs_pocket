#!/usr/bin/env python3
"""Summarize Jetpack Compose compiler metrics & reports."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def parse_classes_txt(path: Path) -> dict[str, object]:
    text = path.read_text(encoding="utf-8", errors="replace")
    blocks: list[dict[str, object]] = []
    current_header: str | None = None
    current_lines: list[str] = []

    def flush() -> None:
        if current_header is None:
            return
        m = re.match(r"^(stable|unstable|runtime)\s+class\s+([^\s{]+)", current_header)
        if not m:
            return
        stability, name = m.group(1), m.group(2)
        unstable_fields = [
            ln.strip() for ln in current_lines
            if ln.strip().startswith("unstable ")
        ]
        runtime_fields = [
            ln.strip() for ln in current_lines
            if ln.strip().startswith("runtime ")
        ]
        blocks.append({
            "stability": stability,
            "name": name,
            "unstable_fields": unstable_fields,
            "runtime_fields": runtime_fields,
        })

    for line in text.splitlines():
        if re.match(r"^(stable|unstable|runtime)\s+class\s+", line):
            flush()
            current_header = line.strip()
            current_lines = []
        elif current_header is not None:
            if line.strip() == "}":
                flush()
                current_header = None
                current_lines = []
            else:
                current_lines.append(line)
    flush()

    unstable = [b for b in blocks if b["stability"] == "unstable"]
    runtime = [b for b in blocks if b["stability"] == "runtime"]
    stable = [b for b in blocks if b["stability"] == "stable"]
    return {
        "total_classes": len(blocks),
        "stable_count": len(stable),
        "unstable_count": len(unstable),
        "runtime_count": len(runtime),
        "unstable_classes": unstable,
        "runtime_classes": runtime,
    }


def parse_composables_txt(path: Path) -> dict[str, object]:
    text = path.read_text(encoding="utf-8", errors="replace")
    composables: list[dict[str, object]] = []
    cur: dict[str, object] | None = None

    for line in text.splitlines():
        if line and not line[0].isspace() and (line.startswith("fun ") or " fun " in line):
            if cur is not None:
                composables.append(cur)
            prefix, _, after_fun = (" " + line).partition(" fun ")
            prefixes = prefix.split()
            is_restartable = "restartable" in prefixes
            is_skippable = "skippable" in prefixes
            is_readonly = "readonly" in prefixes
            is_inline = "inline" in prefixes
            fun_name = after_fun.split("(", 1)[0].strip()
            cur = {
                "name": fun_name,
                "restartable": is_restartable,
                "skippable": is_skippable,
                "readonly": is_readonly,
                "inline": is_inline,
                "unstable_params": [],
                "unused_params": [],
                "non_stable_params": [],
            }
        elif cur is not None and line.startswith("  "):
            stripped = line.strip()
            if stripped and stripped != ")":
                if stripped.startswith("unstable "):
                    cur["unstable_params"].append(stripped)
                    cur["non_stable_params"].append(stripped)
                elif stripped.startswith("unused "):
                    cur["unused_params"].append(stripped)
                elif not stripped.startswith("stable "):
                    cur["non_stable_params"].append(stripped)
    if cur is not None:
        composables.append(cur)

    restartable_total = sum(1 for c in composables if c["restartable"])
    skippable_total = sum(1 for c in composables if c["skippable"])
    unskippable_restartable = [
        c for c in composables if c["restartable"] and not c["skippable"]
    ]
    non_restartable = [
        c for c in composables if not c["restartable"] and not c["inline"] and not c["readonly"]
    ]
    explicit_unstable_param_composables = [
        c for c in composables if c["unstable_params"]
    ]
    non_stable_param_composables = [
        c for c in composables if c["non_stable_params"]
    ]
    return {
        "total_composables": len(composables),
        "restartable_count": restartable_total,
        "skippable_count": skippable_total,
        "unskippable_restartable_count": len(unskippable_restartable),
        "non_restartable_non_inline_count": len(non_restartable),
        "explicit_unstable_param_composables_count": len(explicit_unstable_param_composables),
        "non_stable_param_composables_count": len(non_stable_param_composables),
        "unskippable_restartable": unskippable_restartable,
        "non_restartable_non_inline": non_restartable,
    }


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", default="android/app/build/compose_compiler")
    parser.add_argument("--out", default="android/build/compose-metrics-summary.json")
    args = parser.parse_args()

    report_dir = repo_root() / args.dir
    if not report_dir.exists():
        raise FileNotFoundError(f"Compose compiler directory not found: {report_dir}")

    module_files = sorted(report_dir.glob("*-module.json"))
    classes_files = sorted(report_dir.glob("*-classes.txt"))
    composables_files = sorted(report_dir.glob("*-composables.txt"))

    summary: dict[str, object] = {
        "report_dir": str(report_dir.relative_to(repo_root())),
        "module_json": {p.name: json.loads(p.read_text(encoding="utf-8")) for p in module_files},
        "classes": {p.name: parse_classes_txt(p) for p in classes_files},
        "composables": {p.name: parse_composables_txt(p) for p in composables_files},
    }

    out_path = repo_root() / args.out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(json.dumps(summary, indent=2, ensure_ascii=False), encoding="utf-8")

    for name, mod in summary["module_json"].items():
        print(f"=== {name} ===")
        print(json.dumps(mod, indent=2, ensure_ascii=False))
    for name, cls in summary["classes"].items():
        print(f"=== {name}: total={cls['total_classes']}, stable={cls['stable_count']}, unstable={cls['unstable_count']}, runtime={cls['runtime_count']} ===")
    for name, comp in summary["composables"].items():
        print(
            f"=== {name}: total={comp['total_composables']}, restartable={comp['restartable_count']}, "
            f"skippable={comp['skippable_count']}, unskippable_restartable={comp['unskippable_restartable_count']}, "
            f"non_restartable={comp['non_restartable_non_inline_count']}, "
            f"explicit_unstable_param_composables={comp['explicit_unstable_param_composables_count']}, "
            f"non_stable_param_composables={comp['non_stable_param_composables_count']} ==="
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
