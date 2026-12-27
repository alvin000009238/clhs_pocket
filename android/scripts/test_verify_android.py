#!/usr/bin/env python3
"""Unit tests for android/scripts/verify_android.py."""

from __future__ import annotations

import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import verify_android


class VerifyAndroidTest(unittest.TestCase):
    def test_build_gradle_args_for_fast_check_and_full_gate(self) -> None:
        check_args = verify_android.build_gradle_args(
            mode="check",
            tests=["com.clhs.score.ArchitectureBoundaryTest"],
            max_workers=4,
        )
        self.assertEqual(
            check_args,
            [
                ":app:testDemoDebugUnitTest",
                "--tests",
                "com.clhs.score.ArchitectureBoundaryTest",
                "--max-workers=4",
                "--console=plain",
            ],
        )

        gate_args = verify_android.build_gradle_args(mode="gate")
        self.assertIn(":app:testDemoDebugUnitTest", gate_args)
        self.assertIn(":app:testProductionDebugUnitTest", gate_args)
        self.assertIn("com.clhs.score.FlavorConfigurationTest", gate_args)
        self.assertIn(":app:lintDemoDebug", gate_args)
        self.assertIn(":app:assembleDemoDebug", gate_args)
        self.assertIn(":app:assembleProductionDebug", gate_args)
        self.assertIn("--warning-mode", gate_args)

    def test_summarize_junit_dir_counts_failures_and_slowest(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            xml_dir = Path(tmp)
            (xml_dir / "TEST-com.clhs.score.SampleTest.xml").write_text(
                """<?xml version="1.0" encoding="UTF-8"?>
                <testsuite name="com.clhs.score.SampleTest" tests="3" skipped="1" failures="1" errors="0" time="1.500">
                  <testcase name="fastPass" classname="com.clhs.score.SampleTest" time="0.050"/>
                  <testcase name="slowFail" classname="com.clhs.score.SampleTest" time="1.450">
                    <failure message="expected 1 but was 2">trace</failure>
                  </testcase>
                  <testcase name="ignoredCase" classname="com.clhs.score.SampleTest" time="0.000"/>
                </testsuite>
                """,
                encoding="utf-8",
            )
            summary = verify_android.summarize_junit_dir("Demo", xml_dir)
            self.assertIsNotNone(summary)
            assert summary is not None
            self.assertEqual((summary.tests, summary.failures, summary.errors, summary.skipped), (3, 1, 0, 1))
            self.assertEqual(summary.slowest_cases[0], (1.45, "SampleTest.slowFail"))
            self.assertEqual(summary.failed_cases, ("SampleTest.slowFail: expected 1 but was 2",))

    def test_summarize_lint_report_and_compiler_diagnostics(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            lint_file = Path(tmp) / "lint-results-demoDebug.txt"
            lint_file.write_text(
                "libs.versions.toml:3: Warning: Newer version available [GradleDependency]\n\n0 errors, 1 warnings\n",
                encoding="utf-8",
            )
            summary, findings = verify_android.summarize_lint_report(lint_file)
            self.assertEqual(summary, "0 errors, 1 warnings")
            self.assertEqual(len(findings), 1)

        diags = verify_android.extract_compiler_diagnostics(
            "info line\nw: file:///A.kt:1:1 unused\ne: file:///B.kt:2:3 unresolved\n"
        )
        self.assertEqual(diags, ["w: file:///A.kt:1:1 unused", "e: file:///B.kt:2:3 unresolved"])

    def test_build_gradle_env_preserves_shared_cache_and_pins_jdk25(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            jdk = Path(tmp) / "eclipse_adoptium-25"
            (jdk / "lib").mkdir(parents=True)
            (jdk / "bin").mkdir(parents=True)
            (jdk / "lib" / "jvm.cfg").write_text("-server KNOWN\n", encoding="utf-8")
            (jdk / "release").write_text('JAVA_VERSION="25.0.4"\n', encoding="utf-8")
            java_name = "java.exe" if verify_android.os.name == "nt" else "java"
            (jdk / "bin" / java_name).write_text("", encoding="utf-8")

            env = verify_android.build_gradle_env({"JAVA_HOME": str(jdk), "PATH": "/usr/bin"})
            self.assertEqual(env["JAVA_HOME"], str(jdk))
            self.assertNotIn("GRADLE_USER_HOME", env)
            self.assertTrue(env["PATH"].startswith(str(jdk / "bin")))


if __name__ == "__main__":
    unittest.main()
