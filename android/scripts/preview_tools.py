#!/usr/bin/env python3
"""Fast static Compose @Preview discovery, warm-daemon rendering, and montage helper."""

from __future__ import annotations

import argparse
import json
import math
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

BUILTIN_PREVIEW_ANNOTATIONS = frozenset({
    "Preview",
    "PreviewLightDark",
    "PreviewFontScale",
    "PreviewScreenSizes",
    "PreviewDynamicColors",
})

PACKAGE_RE = re.compile(r"^\s*package\s+([A-Za-z0-9_.]+)", re.MULTILINE)
FILE_JVM_NAME_RE = re.compile(r'@file\s*:\s*(?:kotlin\.jvm\.)?JvmName\s*\(\s*"([^"]+)"\s*\)')
ANNOTATION_CLASS_RE = re.compile(r"\bannotation\s+class\s+([A-Za-z_][A-Za-z0-9_]*)")
FUN_DECL_RE = re.compile(r"\bfun\s+(?:<[^>]+>\s+)?(?:[A-Za-z0-9_?.]+\s*\.\s*)?([A-Za-z_][A-Za-z0-9_]*)\s*\(")
PREVIEW_NAME_RE = re.compile(r'\bname\s*=\s*"((?:\\.|[^"\\])*)"')


@dataclass(frozen=True)
class PreviewEntry:
    method_fqn: str
    file: str
    line: int
    preview_count: int
    names: tuple[str, ...] = ()

    def to_dict(self) -> dict[str, object]:
        return {
            "methodFqn": self.method_fqn,
            "file": self.file,
            "line": self.line,
            "previewCount": self.preview_count,
            "names": list(self.names),
        }


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def android_dir() -> Path:
    return repo_root() / "android"


def _strip_comments_preserve_lines(source: str) -> str:
    """Replace // and /* */ comments with spaces while keeping newlines and strings intact."""
    out: list[str] = []
    i = 0
    n = len(source)
    in_str = False
    in_triple = False
    in_char = False
    while i < n:
        ch = source[i]
        nxt = source[i + 1] if i + 1 < n else ""
        if in_triple:
            if source[i : i + 3] == '"""':
                out.append('"""')
                in_triple = False
                i += 3
            else:
                out.append(ch)
                i += 1
        elif in_str:
            if ch == "\\" and i + 1 < n:
                out.append(source[i : i + 2])
                i += 2
            elif ch == '"':
                out.append(ch)
                in_str = False
                i += 1
            else:
                out.append(ch)
                i += 1
        elif in_char:
            if ch == "\\" and i + 1 < n:
                out.append(source[i : i + 2])
                i += 2
            elif ch == "'":
                out.append(ch)
                in_char = False
                i += 1
            else:
                out.append(ch)
                i += 1
        else:
            if source[i : i + 3] == '"""':
                out.append('"""')
                in_triple = True
                i += 3
            elif ch == '"':
                out.append(ch)
                in_str = True
                i += 1
            elif ch == "'":
                out.append(ch)
                in_char = True
                i += 1
            elif ch == "/" and nxt == "/":
                while i < n and source[i] != "\n":
                    out.append(" ")
                    i += 1
            elif ch == "/" and nxt == "*":
                depth = 1
                out.append("  ")
                i += 2
                while i < n and depth > 0:
                    if source[i : i + 2] == "/*":
                        depth += 1
                        out.append("  ")
                        i += 2
                    elif source[i : i + 2] == "*/":
                        depth -= 1
                        out.append("  ")
                        i += 2
                    else:
                        out.append("\n" if source[i] == "\n" else " ")
                        i += 1
            else:
                out.append(ch)
                i += 1
    return "".join(out)


def _iter_top_level_tokens(clean: str) -> Iterable[tuple[int, str, str]]:
    """Yield top-level (line_no, kind, text) tokens where brace depth is 0."""
    i = 0
    n = len(clean)
    depth = 0
    line_no = 1
    in_str = False
    in_triple = False
    in_char = False

    def skip_balanced(start: int, open_ch: str, close_ch: str) -> tuple[int, int]:
        pos = start + 1
        lvl = 1
        nl = 0
        s_in_str = False
        s_in_triple = False
        s_in_char = False
        while pos < n and lvl > 0:
            c = clean[pos]
            if c == "\n":
                nl += 1
            if s_in_triple:
                if clean[pos : pos + 3] == '"""':
                    s_in_triple = False
                    pos += 3
                    continue
                pos += 1
                continue
            if s_in_str:
                if c == "\\" and pos + 1 < n:
                    if clean[pos + 1] == "\n":
                        nl += 1
                    pos += 2
                    continue
                if c == '"':
                    s_in_str = False
                pos += 1
                continue
            if s_in_char:
                if c == "\\" and pos + 1 < n:
                    pos += 2
                    continue
                if c == "'":
                    s_in_char = False
                pos += 1
                continue
            if clean[pos : pos + 3] == '"""':
                s_in_triple = True
                pos += 3
                continue
            if c == '"':
                s_in_str = True
                pos += 1
                continue
            if c == "'":
                s_in_char = True
                pos += 1
                continue
            if c == open_ch:
                lvl += 1
            elif c == close_ch:
                lvl -= 1
            pos += 1
        return pos, nl

    while i < n:
        ch = clean[i]
        if in_triple:
            if ch == "\n":
                line_no += 1
            if clean[i : i + 3] == '"""':
                in_triple = False
                i += 3
            else:
                i += 1
            continue
        if in_str:
            if ch == "\\" and i + 1 < n:
                if clean[i + 1] == "\n":
                    line_no += 1
                i += 2
                continue
            if ch == "\n":
                line_no += 1
            if ch == '"':
                in_str = False
            i += 1
            continue
        if in_char:
            if ch == "\\" and i + 1 < n:
                i += 2
                continue
            if ch == "'":
                in_char = False
            i += 1
            continue

        if clean[i : i + 3] == '"""':
            in_triple = True
            i += 3
            continue
        if ch == '"':
            in_str = True
            i += 1
            continue
        if ch == "'":
            in_char = True
            i += 1
            continue
        if ch == "\n":
            line_no += 1
            i += 1
            continue
        if ch == "{":
            if depth == 0:
                yield (line_no, "block_open", "{")
            depth += 1
            i += 1
            continue
        if ch == "}":
            depth = max(0, depth - 1)
            i += 1
            continue

        if depth == 0 and ch == "@":
            start = i
            start_line = line_no
            m = re.match(r"@(?:[a-z]+\s*:\s*)?([A-Za-z_][A-Za-z0-9_.]*)", clean[i:])
            if m:
                i += m.end()
                # Skip optional whitespace before argument list
                j = i
                nl_ws = 0
                while j < n and clean[j] in " \t\r\n":
                    if clean[j] == "\n":
                        nl_ws += 1
                    j += 1
                if j < n and clean[j] == "(":
                    end_pos, nl_args = skip_balanced(j, "(", ")")
                    yield (start_line, "annotation", clean[start:end_pos])
                    line_no += nl_ws + nl_args
                    i = end_pos
                else:
                    yield (start_line, "annotation", clean[start:i])
                continue

        if depth == 0 and (ch.isalpha() or ch == "_"):
            start = i
            start_line = line_no
            while i < n and (clean[i].isalnum() or clean[i] == "_"):
                i += 1
            word = clean[start:i]
            if word in ("fun", "class", "object", "interface", "val", "var", "typealias"):
                # Grab the rest of the header up to '{', '=', or newline-safe decl boundary
                end = i
                while end < n and clean[end] not in "{=\n":
                    if clean[end] == "(":
                        end, _ = skip_balanced(end, "(", ")")
                        continue
                    end += 1
                header = clean[start:end]
                yield (start_line, "decl", header)
                # Let main loop continue from i so newlines and braces are tracked accurately.
            continue
        i += 1


def _annotation_simple_name(annotation_text: str) -> str:
    body = annotation_text.lstrip("@")
    if ":" in body.split("(", 1)[0]:
        body = body.split(":", 1)[1].lstrip()
    head = body.split("(", 1)[0].strip()
    return head.rsplit(".", 1)[-1]


def _kotlin_file_facade_name(path: Path, clean: str) -> str:
    m = FILE_JVM_NAME_RE.search(clean)
    if m:
        return m.group(1)
    stem = path.stem
    if not stem:
        return "Kt"
    cleaned = re.sub(r"[^A-Za-z0-9_]", "_", stem)
    return cleaned[0].upper() + cleaned[1:] + "Kt"


def _collect_custom_preview_annotations(cleaned_files: list[tuple[Path, str]]) -> set[str]:
    """Resolve multi-preview annotation classes (including transitive annotations)."""
    annotation_deps: dict[str, set[str]] = {}
    for _, clean in cleaned_files:
        pending_annos: list[str] = []
        for _, kind, text in _iter_top_level_tokens(clean):
            if kind == "annotation":
                if not text.startswith("@file:"):
                    pending_annos.append(_annotation_simple_name(text))
            elif kind == "decl":
                if text.startswith("class ") and pending_annos:
                    # Handle `annotation class Name` where `annotation` preceded `class`
                    pass
                m = ANNOTATION_CLASS_RE.search(text)
                if m:
                    annotation_deps[m.group(1)] = set(pending_annos)
                pending_annos.clear()
            elif kind == "block_open":
                pending_annos.clear()

        # Also catch `annotation class` directly via regex on cleaned source
        for m in re.finditer(
            r"((?:@[A-Za-z_][A-Za-z0-9_.]*(?:\([^)]*\))?\s+)+)(?:(?:public|internal|private)\s+)?annotation\s+class\s+([A-Za-z_][A-Za-z0-9_]*)",
            clean,
        ):
            annos = {_annotation_simple_name(a) for a in re.findall(r"@[A-Za-z_][A-Za-z0-9_.]*", m.group(1))}
            annotation_deps.setdefault(m.group(2), set()).update(annos)

    preview_names = set(BUILTIN_PREVIEW_ANNOTATIONS)
    changed = True
    while changed:
        changed = False
        for cls_name, deps in annotation_deps.items():
            if cls_name not in preview_names and (deps & preview_names):
                preview_names.add(cls_name)
                changed = True
    return preview_names


def discover_previews(
    source_roots: Iterable[Path],
    filter_pattern: str | None = None,
    base_dir: Path | None = None,
) -> list[PreviewEntry]:
    kt_files: list[Path] = []
    for root in source_roots:
        if root.exists():
            kt_files.extend(sorted(root.rglob("*.kt")))

    raw_files: list[tuple[Path, str]] = []
    for path in kt_files:
        raw = path.read_text(encoding="utf-8", errors="replace")
        if "@" in raw:
            raw_files.append((path, raw))

    annotation_candidates = [
        (path, _strip_comments_preserve_lines(raw))
        for path, raw in raw_files
        if "annotation" in raw and "class" in raw
    ]
    preview_annotations = _collect_custom_preview_annotations(annotation_candidates)
    cleaned_files = [
        (path, _strip_comments_preserve_lines(raw))
        for path, raw in raw_files
        if any(ann in raw for ann in preview_annotations)
    ]
    filter_re = re.compile(filter_pattern, re.IGNORECASE) if filter_pattern else None

    entries: list[PreviewEntry] = []
    for path, clean in cleaned_files:
        pkg_match = PACKAGE_RE.search(clean)
        pkg = pkg_match.group(1) if pkg_match else ""
        facade = _kotlin_file_facade_name(path, clean)
        rel_file = str(path.relative_to(base_dir)).replace("\\", "/") if base_dir else str(path).replace("\\", "/")

        pending_previews: list[str] = []
        for line_no, kind, text in _iter_top_level_tokens(clean):
            if kind == "annotation":
                if text.startswith("@file:"):
                    continue
                if _annotation_simple_name(text) in preview_annotations:
                    pending_previews.append(text)
            elif kind == "decl":
                if pending_previews and text.startswith("fun"):
                    m_fun = FUN_DECL_RE.search(text)
                    if m_fun:
                        fun_name = m_fun.group(1)
                        fqn = f"{pkg}.{facade}.{fun_name}" if pkg else f"{facade}.{fun_name}"
                        names = tuple(
                            m.group(1)
                            for ann in pending_previews
                            for m in [PREVIEW_NAME_RE.search(ann)]
                            if m
                        )
                        if not filter_re or filter_re.search(fqn) or filter_re.search(rel_file):
                            entries.append(
                                PreviewEntry(
                                    method_fqn=fqn,
                                    file=rel_file,
                                    line=line_no,
                                    preview_count=len(pending_previews),
                                    names=names,
                                )
                            )
                pending_previews.clear()
            elif kind == "block_open":
                pending_previews.clear()

    entries.sort(key=lambda e: e.method_fqn)
    return entries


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


def build_consistent_env(base_env: dict[str, str] | None = None) -> dict[str, str]:
    env = dict(base_env if base_env is not None else os.environ)
    jdk = find_jdk25(env)
    if jdk is not None:
        env["JAVA_HOME"] = str(jdk)
        jdk_bin = str(jdk / "bin")
        current_path = env.get("PATH", "")
        if not current_path.lower().startswith(jdk_bin.lower()):
            env["PATH"] = jdk_bin + os.pathsep + current_path
    return env


def create_montage(png_paths: list[Path], out_path: Path, columns: int = 3, thumb_width: int = 380) -> Path:
    if not png_paths:
        raise ValueError("No PNG files available to build montage.")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    try:
        from PIL import Image, ImageDraw  # type: ignore
    except ImportError:
        magick = shutil.which("magick")
        if not magick:
            raise RuntimeError("Neither Pillow nor ImageMagick ('magick') is available for montage generation.")
        cmd = [magick, "montage", *[str(p) for p in png_paths], "-tile", f"{columns}x", "-geometry", f"{thumb_width}x+8+8", str(out_path)]
        subprocess.run(cmd, check=True)
        return out_path

    tiles: list[tuple[str, Image.Image]] = []
    label_h = 26
    pad = 12
    for p in png_paths:
        with Image.open(p) as im:
            im = im.convert("RGB")
            scale = thumb_width / float(im.width)
            new_h = max(1, int(round(im.height * scale)))
            resized = im.resize((thumb_width, new_h), Image.Resampling.LANCZOS)
            tiles.append((p.stem, resized))

    cols = max(1, min(columns, len(tiles)))
    rows = math.ceil(len(tiles) / cols)
    row_heights: list[int] = []
    for r in range(rows):
        row_items = tiles[r * cols : (r + 1) * cols]
        row_heights.append(max(img.height for _, img in row_items) + label_h)

    total_w = cols * thumb_width + (cols + 1) * pad
    total_h = sum(row_heights) + (rows + 1) * pad
    sheet = Image.new("RGB", (total_w, total_h), (245, 245, 248))
    draw = ImageDraw.Draw(sheet)

    y = pad
    for r in range(rows):
        row_items = tiles[r * cols : (r + 1) * cols]
        x = pad
        for label, img in row_items:
            draw.text((x + 2, y + 4), label[:46], fill=(24, 24, 28))
            sheet.paste(img, (x, y + label_h))
            x += thumb_width + pad
        y += row_heights[r] + pad

    sheet.save(out_path)
    return out_path


def run_preview_render(
    fqns: list[str],
    target: str,
    output_dir: Path,
    use_daemon: bool = True,
    component_tree: bool = False,
    timeout_s: int = 180,
    montage_path: Path | None = None,
    montage_cols: int = 3,
) -> int:
    env = build_consistent_env()
    cmd = ["android", "preview", "render", target]
    for fqn in fqns:
        cmd.append(f"--fqn={fqn}")
    cmd.append(f"--output={output_dir}")
    if use_daemon:
        cmd.append("--daemon")
    if component_tree:
        cmd.append("--component-tree")

    output_dir.mkdir(parents=True, exist_ok=True)
    t0 = time.perf_counter()
    # Redirect stdout/stderr to a file rather than a pipe so Windows does not block
    # waiting for the detached preview --daemon process to close inherited pipe handles.
    with tempfile.NamedTemporaryFile(prefix="android-preview-", suffix=".log", delete=False) as tf:
        log_path = Path(tf.name)
    try:
        with open(log_path, "wb") as lf:
            proc = subprocess.run(
                cmd,
                cwd=str(android_dir()),
                env=env,
                stdout=lf,
                stderr=subprocess.STDOUT,
                timeout=timeout_s,
            )
        dt = time.perf_counter() - t0
        log_text = log_path.read_text(encoding="utf-8", errors="replace")
    finally:
        try:
            log_path.unlink(missing_ok=True)
        except OSError:
            pass

    if log_text.strip():
        print(log_text.strip())
    print(f"[preview_tools] exit={proc.returncode} elapsed={dt:.2f}s daemon={use_daemon} fqns={len(fqns)}")

    if proc.returncode == 0 and montage_path is not None:
        rendered = [
            Path(line.strip())
            for line in log_text.splitlines()
            if line.strip().lower().endswith(".png") and Path(line.strip()).is_file()
        ]
        if not rendered:
            rendered = sorted(output_dir.rglob("*.png"))
        if rendered:
            out = create_montage(rendered, montage_path, columns=montage_cols)
            print(f"[preview_tools] montage={out} images={len(rendered)}")
    return proc.returncode


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fast Compose Preview FQN discovery and warm-daemon renderer.")
    sub = parser.add_subparsers(dest="command", required=True)

    p_list = sub.add_parser("list", help="Statically list Compose @Preview FQNs without invoking Gradle.")
    p_list.add_argument("--filter", default=None, help="Case-insensitive regex matched against FQN or relative file path.")
    p_list.add_argument("--format", choices=["text", "json"], default="text")
    p_list.add_argument("--source-dir", action="append", default=None, help="Override Kotlin source root(s).")

    p_render = sub.add_parser("render", help="Render Compose previews using consistent JDK 25 and Windows-safe --daemon.")
    p_render.add_argument("--fqn", action="append", default=[], help="Exact preview methodFqn (repeatable).")
    p_render.add_argument("--filter", default=None, help="Discover matching FQNs statically and render them all.")
    p_render.add_argument("--target", default=":app@demoDebug")
    p_render.add_argument("--output", default="build/reports/android-cli-preview")
    p_render.add_argument("--no-daemon", action="store_true", help="Disable --daemon mode.")
    p_render.add_argument("--component-tree", action="store_true")
    p_render.add_argument("--montage", default=None, help="Optional output PNG path for a labeled contact sheet.")
    p_render.add_argument("--montage-cols", type=int, default=3)
    p_render.add_argument("--timeout", type=int, default=180)

    args = parser.parse_args(argv)
    default_roots = [
        android_dir() / "app" / "src" / "main" / "java",
        android_dir() / "app" / "src" / "demo" / "java",
        android_dir() / "app" / "src" / "debug" / "java",
    ]

    if args.command == "list":
        roots = [Path(p) for p in args.source_dir] if args.source_dir else default_roots
        entries = discover_previews(roots, filter_pattern=args.filter, base_dir=repo_root())
        if args.format == "json":
            print(json.dumps({"success": True, "previews": [e.to_dict() for e in entries]}, ensure_ascii=False, indent=2))
        else:
            for e in entries:
                suffix = f" ({e.preview_count} variants)" if e.preview_count > 1 else ""
                print(f"{e.method_fqn}{suffix}  [{e.file}:{e.line}]")
        return 0

    if args.command == "render":
        fqns = list(args.fqn)
        if args.filter:
            discovered = discover_previews(default_roots, filter_pattern=args.filter, base_dir=repo_root())
            fqns.extend(e.method_fqn for e in discovered)
        fqns = list(dict.fromkeys(fqns))
        if not fqns:
            sys.stderr.write("No preview FQNs specified or matched.\n")
            return 2
        out_dir = Path(args.output)
        if not out_dir.is_absolute():
            out_dir = android_dir() / out_dir
        montage = Path(args.montage) if args.montage else None
        if montage is not None and not montage.is_absolute():
            montage = android_dir() / montage
        return run_preview_render(
            fqns=fqns,
            target=args.target,
            output_dir=out_dir,
            use_daemon=not args.no_daemon,
            component_tree=args.component_tree,
            timeout_s=args.timeout,
            montage_path=montage,
            montage_cols=args.montage_cols,
        )

    return 1


if __name__ == "__main__":
    raise SystemExit(main())
