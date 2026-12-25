#!/usr/bin/env python3
"""Subset Huninn Regular TTF for CLHS Pocket without altering horizontal metrics or layout.

Collects all characters used in app sources/resources alongside printable ASCII,
Latin-1 Supplement, Traditional Chinese Big5 Level 1 (cp950), Bopomofo,
CJK/Fullwidth/General punctuation & symbols, and common Taiwanese name chars.
Preserves horizontal OpenType features (including tnum, pnum, kern, mark, mkmk)
and OFL metadata while dropping unused CJK Ext-A/rare glyphs and vertical tables.

Usage:
    python android/scripts/subset_huninn.py
    python android/scripts/subset_huninn.py --source-font /path/to/Huninn-Regular.ttf
    python android/scripts/subset_huninn.py --download
"""

from __future__ import annotations

import argparse
from pathlib import Path
import tempfile
from urllib.request import Request, urlopen

import fontTools.subset
from fontTools.ttLib import TTFont

UPSTREAM_FONT_URL = (
    "https://raw.githubusercontent.com/google/fonts/main/ofl/huninn/Huninn-Regular.ttf"
)
VERTICAL_ONLY_FEATURES = frozenset({"vert", "vrt2", "vkna"})
SCAN_EXTENSIONS = frozenset({".kt", ".xml", ".json", ".txt", ".proto"})
EXTRA_COMMON_TAIWANESE_CHARS = (
    "喆婕晟椿涂澔瀞瑄瑋翊茜菡鎧"
    "°℃℉％‰＋－×÷＝≠＜＞≤≥±∞√∠′″•·…—–～‧※"
    "→←↑↓✓✕"
)


def repo_root() -> Path:
    return Path(__file__).resolve().parents[2]


def default_font_path() -> Path:
    return repo_root() / "android" / "app" / "src" / "main" / "res" / "font" / "huninn_regular.ttf"


def collect_app_codepoints(android_app_dir: Path) -> set[int]:
    codepoints: set[int] = set()
    for variant_dir in ("main", "demo", "production"):
        root = android_app_dir / "src" / variant_dir
        if not root.exists():
            continue
        for path in root.rglob("*"):
            if path.is_file() and path.suffix in SCAN_EXTENSIONS:
                text = path.read_text(encoding="utf-8", errors="ignore")
                codepoints.update(ord(ch) for ch in text if ord(ch) >= 0x20)
    return codepoints


def collect_cp950_level1_codepoints() -> set[int]:
    """Decode Big5 Level 1 (0xA440..0xC67E, 5,401 common Traditional Chinese chars)."""
    codepoints: set[int] = set()
    for b1 in range(0xA4, 0xC7):
        for b2 in list(range(0x40, 0x7F)) + list(range(0xA1, 0xFF)):
            if b1 == 0xC6 and b2 > 0x7E:
                continue
            try:
                decoded = bytes([b1, b2]).decode("cp950")
                if len(decoded) == 1:
                    codepoints.add(ord(decoded))
            except UnicodeDecodeError:
                continue
    return codepoints


def build_target_codepoints(android_app_dir: Path, source_cmap: set[int]) -> tuple[set[int], set[int]]:
    app_codepoints = collect_app_codepoints(android_app_dir)
    app_supported = app_codepoints & source_cmap

    target: set[int] = set(app_supported)
    target.update(range(0x0020, 0x007F))  # Printable ASCII
    target.update(range(0x00A0, 0x0100))  # Latin-1 Supplement
    target.update(range(0x2000, 0x2070))  # General Punctuation
    target.update(range(0x20A0, 0x20D0))  # Currency Symbols
    target.update(range(0x2100, 0x27C0))  # Letterlike, Arrows, Math, Box, Geometric, Symbols
    target.update(range(0x3000, 0x3040))  # CJK Symbols and Punctuation
    target.update(range(0x3100, 0x3130))  # Bopomofo
    target.update(range(0xFE30, 0xFE70))  # CJK Compatibility / Small Form Variants
    target.update(range(0xFF00, 0xFFF0))  # Halfwidth and Fullwidth Forms
    target.update(collect_cp950_level1_codepoints())
    target.update(ord(ch) for ch in EXTRA_COMMON_TAIWANESE_CHARS)

    return target & source_cmap, app_supported


def collect_horizontal_features(font: TTFont) -> list[str]:
    features: set[str] = set()
    for tag in ("GSUB", "GPOS"):
        if tag in font and font[tag].table.FeatureList is not None:
            for record in font[tag].table.FeatureList.FeatureRecord:
                if record.FeatureTag not in VERTICAL_ONLY_FEATURES:
                    features.add(record.FeatureTag)
    return sorted(features)


def verify_subset(
    source_path: Path,
    output_path: Path,
    app_supported: set[int],
) -> None:
    with TTFont(source_path, recalcTimestamp=False) as orig, TTFont(
        output_path, recalcTimestamp=False
    ) as sub:
        orig_cmap = orig.getBestCmap()
        sub_cmap = sub.getBestCmap()

        missing_app = app_supported - set(sub_cmap.keys())
        if missing_app:
            sample = "".join(chr(cp) for cp in sorted(missing_app)[:20])
            raise RuntimeError(
                f"Subset is missing {len(missing_app)} source-supported app chars: {sample}"
            )

        assert sub["hhea"].ascent == orig["hhea"].ascent, "hhea.ascent changed"
        assert sub["hhea"].descent == orig["hhea"].descent, "hhea.descent changed"
        assert sub["hhea"].lineGap == orig["hhea"].lineGap, "hhea.lineGap changed"
        assert (
            sub["OS/2"].sTypoAscender == orig["OS/2"].sTypoAscender
        ), "OS/2.sTypoAscender changed"
        assert (
            sub["OS/2"].sTypoDescender == orig["OS/2"].sTypoDescender
        ), "OS/2.sTypoDescender changed"
        assert (
            sub["OS/2"].sTypoLineGap == orig["OS/2"].sTypoLineGap
        ), "OS/2.sTypoLineGap changed"
        assert sub["post"].formatType == 3.0, "post.formatType must stay 3.0"

        for cp in sub_cmap:
            assert orig["hmtx"][orig_cmap[cp]] == sub["hmtx"][sub_cmap[cp]], (
                f"hmtx changed for U+{cp:04X}"
            )

        gsub_features = {
            r.FeatureTag for r in sub["GSUB"].table.FeatureList.FeatureRecord
        }
        gpos_features = {
            r.FeatureTag for r in sub["GPOS"].table.FeatureList.FeatureRecord
        }
        assert "tnum" in gsub_features, "GSUB tnum feature missing"
        assert "kern" in gpos_features, "GPOS kern feature missing"


def download_upstream_font(destination: Path) -> Path:
    request = Request(
        UPSTREAM_FONT_URL,
        headers={"User-Agent": "CLHS-Pocket-font-subsetter"},
    )
    with urlopen(request, timeout=30) as response:
        destination.write_bytes(response.read())
    return destination


def subset_font(
    source_path: Path, output_path: Path, dry_run: bool = False, ios: bool = False
) -> None:
    android_app_dir = repo_root() / "android" / "app"
    with TTFont(source_path, recalcTimestamp=False) as source_font:
        source_cmap = set(source_font.getBestCmap().keys())
        orig_glyphs = source_font["maxp"].numGlyphs
        horizontal_features = collect_horizontal_features(source_font)

    target_codepoints, app_supported = build_target_codepoints(android_app_dir, source_cmap)
    if ios:
        for root in ("iosApp/Sources", "iosApp/Widgets", "android/shared"):
            for path in (repo_root() / root).rglob("*"):
                if path.is_file() and path.suffix in (SCAN_EXTENSIONS | {".swift", ".strings", ".plist"}) and "build" not in path.relative_to(repo_root()).parts:
                    app_supported.update(map(ord, path.read_text(encoding="utf-8", errors="ignore")))
        app_supported &= source_cmap
        target_codepoints |= app_supported
    print(
        f"Source: {source_path} ({source_path.stat().st_size:,} B, "
        f"{orig_glyphs:,} glyphs, {len(source_cmap):,} codepoints)"
    )
    print(
        f"Target: {len(target_codepoints):,} codepoints "
        f"(covers {len(app_supported):,}/{len(app_supported):,} source-supported app chars)"
    )
    print(f"Horizontal features ({len(horizontal_features)}): {','.join(horizontal_features)}")

    if dry_run:
        return

    with tempfile.TemporaryDirectory(prefix="huninn-subset-") as temp_name:
        temp_output = Path(temp_name) / output_path.name
        unicodes_arg = ",".join(f"U+{cp:04X}" for cp in sorted(target_codepoints))
        fontTools.subset.main(
            [
                str(source_path),
                f"--unicodes={unicodes_arg}",
                f"--layout-features={','.join(horizontal_features)}",
                "--drop-tables+=vhea,vmtx",
                "--name-IDs=*",
                "--no-glyph-names",
                "--symbol-cmap",
                "--legacy-cmap",
                f"--output-file={temp_output}",
            ]
        )
        verify_subset(source_path, temp_output, app_supported)
        with TTFont(temp_output, recalcTimestamp=False) as sub:
            sub_glyphs = sub["maxp"].numGlyphs
            sub_codepoints = len(sub.getBestCmap())

        output_path.parent.mkdir(parents=True, exist_ok=True)
        output_path.write_bytes(temp_output.read_bytes())

    print(
        f"Wrote {output_path}: {output_path.stat().st_size:,} B "
        f"({sub_glyphs:,} glyphs, {sub_codepoints:,} codepoints)"
    )


def main() -> None:
    parser = argparse.ArgumentParser(description="Subset Huninn Regular font for CLHS Pocket.")
    parser.add_argument(
        "--source-font",
        type=Path,
        default=default_font_path(),
        help="Path to source Huninn-Regular.ttf (defaults to the in-repo font).",
    )
    parser.add_argument(
        "--output-font",
        type=Path,
        default=default_font_path(),
        help="Output TTF path (defaults to android/app/src/main/res/font/huninn_regular.ttf).",
    )
    parser.add_argument(
        "--download",
        action="store_true",
        help="Download upstream Huninn-Regular.ttf before subsetting.",
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="Print subset statistics without modifying files.",
    )
    parser.add_argument("--ios", action="store_true", help="Also include iOS and shared source characters.")
    args = parser.parse_args()

    if args.download:
        with tempfile.TemporaryDirectory(prefix="huninn-upstream-") as temp_name:
            downloaded = download_upstream_font(Path(temp_name) / "Huninn-Regular.ttf")
            subset_font(downloaded, args.output_font.resolve(), dry_run=args.dry_run, ios=args.ios)
    else:
        source_path = args.source_font.resolve()
        if not source_path.exists():
            raise SystemExit(f"Source font does not exist: {source_path}")
        subset_font(source_path, args.output_font.resolve(), dry_run=args.dry_run, ios=args.ios)


if __name__ == "__main__":
    main()
