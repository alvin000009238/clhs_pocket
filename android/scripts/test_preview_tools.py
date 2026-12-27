#!/usr/bin/env python3
"""Unit tests for android/scripts/preview_tools.py."""

from __future__ import annotations

import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import preview_tools


class PreviewDiscoveryTest(unittest.TestCase):
    def test_discovers_top_level_previews_custom_annotations_and_ignores_comments_and_nested(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            pkg = root / "com" / "example"
            pkg.mkdir(parents=True)

            (pkg / "Annotations.kt").write_text(
                """
                package com.example
                import androidx.compose.ui.tooling.preview.Preview

                @Preview(name = "Light")
                @Preview(name = "Dark")
                annotation class ThemePreviews

                @ThemePreviews
                annotation class TransitiveThemePreviews
                """,
                encoding="utf-8",
            )

            (pkg / "SamplePreviews.kt").write_text(
                """
                package com.example
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.tooling.preview.Preview
                import androidx.compose.ui.tooling.preview.PreviewLightDark

                // @Preview
                // private fun CommentedOutPreview() {}
                /* @Preview private fun BlockCommentedPreview() {} */

                @Preview(name = "Compact")
                @Preview(name = "Expanded")
                @Composable
                private fun MultiVariantPreview() {
                    val text = "@Preview fun InsideStringPreview()"
                    @Preview
                    fun NestedLocalFunction() {}
                }

                @PreviewLightDark
                @Composable
                internal fun LightDarkPreview() {}

                @TransitiveThemePreviews
                @Composable
                fun CustomAnnotatedPreview() {}
                """,
                encoding="utf-8",
            )

            (pkg / "RenamedFile.kt").write_text(
                """
                @file:JvmName("CustomPreviewFacade")
                package com.example
                import androidx.compose.ui.tooling.preview.Preview

                @Preview
                private fun RenamedPreview() {}
                """,
                encoding="utf-8",
            )

            entries = preview_tools.discover_previews([root], base_dir=root)
            by_fqn = {e.method_fqn: e for e in entries}

            self.assertEqual(
                set(by_fqn.keys()),
                {
                    "com.example.SamplePreviewsKt.MultiVariantPreview",
                    "com.example.SamplePreviewsKt.LightDarkPreview",
                    "com.example.SamplePreviewsKt.CustomAnnotatedPreview",
                    "com.example.CustomPreviewFacade.RenamedPreview",
                },
            )
            self.assertEqual(by_fqn["com.example.SamplePreviewsKt.MultiVariantPreview"].preview_count, 2)
            self.assertEqual(
                by_fqn["com.example.SamplePreviewsKt.MultiVariantPreview"].names,
                ("Compact", "Expanded"),
            )

    def test_filter_matches_fqn_or_file_case_insensitively(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "Alpha.kt").write_text(
                "package com.example\n@Preview\nprivate fun CalendarMonthPreview() {}\n",
                encoding="utf-8",
            )
            (root / "Beta.kt").write_text(
                "package com.example\n@Preview\nprivate fun GradesCardPreview() {}\n",
                encoding="utf-8",
            )
            entries = preview_tools.discover_previews([root], filter_pattern="calendar", base_dir=root)
            self.assertEqual([e.method_fqn for e in entries], ["com.example.AlphaKt.CalendarMonthPreview"])

    def test_discovers_real_repository_previews_quickly(self) -> None:
        roots = [preview_tools.android_dir() / "app" / "src" / "main" / "java"]
        entries = preview_tools.discover_previews(roots, base_dir=preview_tools.repo_root())
        fqns = {e.method_fqn for e in entries}
        self.assertGreaterEqual(len(fqns), 100)
        self.assertIn("com.clhs.score.ui.ScorePreviewsKt.YouBikePreview", fqns)
        self.assertIn("com.clhs.score.ui.calendar.SchoolCalendarScreenKt.CalendarContentPreview", fqns)

    def test_build_consistent_env_prepends_jdk25_bin_when_found(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            jdk = Path(tmp) / "jdk-25"
            (jdk / "lib").mkdir(parents=True)
            (jdk / "bin").mkdir(parents=True)
            (jdk / "lib" / "jvm.cfg").write_text("-server KNOWN\n", encoding="utf-8")
            (jdk / "release").write_text('JAVA_VERSION="25.0.4"\n', encoding="utf-8")
            java_name = "java.exe" if preview_tools.os.name == "nt" else "java"
            (jdk / "bin" / java_name).write_text("", encoding="utf-8")

            env = preview_tools.build_consistent_env({"JAVA_HOME": str(jdk), "PATH": "/usr/bin"})
            self.assertEqual(env["JAVA_HOME"], str(jdk))
            self.assertTrue(env["PATH"].startswith(str(jdk / "bin")))


if __name__ == "__main__":
    unittest.main()
