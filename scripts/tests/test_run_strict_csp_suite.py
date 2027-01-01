#!/usr/bin/env python3
"""Regression tests for scripts/remote_web/run_strict_csp_suite.py."""

from __future__ import annotations

import contextlib
import io
import pathlib
import sys
import tempfile
import unittest
from unittest.mock import Mock


REPO_ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO_ROOT / "scripts" / "remote_web"))

import run_strict_csp_suite as suite  # noqa: E402
import test_webkit_smoke as webkit  # noqa: E402


class StrictCspSuiteTest(unittest.TestCase):
    def test_suite_contains_exact_sixteen_groups(self):
        names = [group.name for group in suite.GROUPS]
        self.assertEqual(
            names,
            [
                "mount",
                "portrait",
                "media_frames",
                "star_quality",
                "capture_panel",
                "media_upload",
                "observing_tools",
                "sequence_stack",
                "polar_samples",
                "guide_stack_details",
                "advanced_sequence",
                "solar_reconstruction",
                "idle_redraw",
                "shared_navigation",
                "live_public",
                "star_map_preferences",
            ],
        )
        self.assertEqual(len(names), 16)
        self.assertEqual(len(set(names)), 16)
        for group in suite.GROUPS:
            script = REPO_ROOT / "scripts" / "remote_web" / group.script
            self.assertTrue(script.is_file(), f"missing {script}")

    def test_required_safety_and_portrait_variants_are_preserved(self):
        groups = {group.name: group for group in suite.GROUPS}
        self.assertEqual(groups["mount"].script, "test_mount_manual_move.py")
        self.assertEqual(groups["portrait"].script, "test_mount_manual_move.py")
        self.assertIn("--portrait", groups["portrait"].args)
        self.assertIn("--safety", groups["sequence_stack"].args)
        self.assertIsNone(groups["polar_samples"].dist_option)
        self.assertEqual(groups["capture_panel"].dist_option, "--dist")
        self.assertEqual(groups["capture_panel"].artifacts_option, "--artifacts")
        self.assertEqual(groups["live_public"].script, "test_live_public.py")
        self.assertEqual(groups["live_public"].dist_option, "--dist-dir")
        self.assertEqual(
            groups["star_map_preferences"].script,
            "test_star_map_preferences.py",
        )
        self.assertEqual(groups["star_map_preferences"].dist_option, "--dist-dir")

    def test_build_command_uses_expected_options(self):
        repo_root = pathlib.Path(tempfile.gettempdir()) / "repo"
        dist_dir = repo_root / "remote-shared/build/dist/wasmJs/productionExecutable"
        artifacts = pathlib.Path(tempfile.gettempdir()) / "artifacts"
        capture = suite.build_command(
            next(group for group in suite.GROUPS if group.name == "capture_panel"),
            repo_root=repo_root,
            dist_dir=dist_dir,
            chrome="/chrome",
            artifacts_dir=artifacts,
        )
        self.assertIn("--dist", capture)
        self.assertIn(str(dist_dir), capture)
        self.assertIn("--artifacts", capture)
        self.assertIn("--chrome", capture)
        polar = suite.build_command(
            next(group for group in suite.GROUPS if group.name == "polar_samples"),
            repo_root=repo_root,
            dist_dir=dist_dir,
            chrome="/chrome",
            artifacts_dir=artifacts,
        )
        self.assertNotIn("--dist-dir", polar)
        self.assertNotIn("--chrome", polar)
        self.assertNotIn("--artifacts-dir", polar)
        for name, script in (
            ("live_public", "test_live_public.py"),
            ("star_quality", "test_star_quality.py"),
            ("star_map_preferences", "test_star_map_preferences.py"),
        ):
            command = suite.build_command(
                next(group for group in suite.GROUPS if group.name == name),
                repo_root=repo_root,
                dist_dir=dist_dir,
                chrome="/chrome",
                artifacts_dir=artifacts / name,
            )
            self.assertIn(script, command[4])
            self.assertEqual(command[command.index("--dist-dir") + 1], str(dist_dir))
            self.assertEqual(command[command.index("--chrome") + 1], "/chrome")
            self.assertEqual(
                command[command.index("--artifacts-dir") + 1],
                str(artifacts / name),
            )

    def test_list_prints_sixteen_groups(self):
        output = io.StringIO()
        with contextlib.redirect_stdout(output):
            code = suite.main(["--list"])
        self.assertEqual(code, 0)
        lines = [line for line in output.getvalue().splitlines() if line.strip()]
        self.assertEqual(len(lines), 16)
        self.assertTrue(any(line.startswith("portrait:") for line in lines))
        self.assertTrue(any("--safety" in line for line in lines))
        self.assertTrue(any(line.startswith("live_public:") for line in lines))
        self.assertTrue(
            any(line.startswith("star_map_preferences:") for line in lines)
        )

    def test_run_group_records_failure_timeout_and_artifacts(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            repo_root = pathlib.Path(temp_dir)
            scripts_dir = repo_root / "scripts" / "remote_web"
            scripts_dir.mkdir(parents=True)
            (scripts_dir / "ok.py").write_text("print('ok')\n", encoding="utf-8")
            (scripts_dir / "slow.py").write_text(
                "import time\ntime.sleep(5)\n", encoding="utf-8"
            )
            logs_dir = repo_root / "logs"
            artifacts_dir = repo_root / "artifacts"
            logs_dir.mkdir()
            ok = suite.run_group(
                suite.BrowserGroup(
                    "ok",
                    "ok.py",
                    artifacts_option=None,
                    dist_option=None,
                    accepts_chrome=False,
                ),
                repo_root=repo_root,
                dist_dir=repo_root / "dist",
                chrome=None,
                logs_dir=logs_dir,
                artifacts_root=artifacts_dir,
                timeout_seconds=10,
            )
            self.assertTrue(ok["passed"])
            slow = suite.run_group(
                suite.BrowserGroup(
                    "slow",
                    "slow.py",
                    artifacts_option=None,
                    dist_option=None,
                    accepts_chrome=False,
                ),
                repo_root=repo_root,
                dist_dir=repo_root / "dist",
                chrome=None,
                logs_dir=logs_dir,
                artifacts_root=artifacts_dir,
                timeout_seconds=0.3,
            )
            self.assertFalse(slow["passed"])
            self.assertTrue(slow["timedOut"])
            self.assertEqual(slow["exitCode"], 124)

    def test_summary_markdown_reports_each_group(self):
        summary = {
            "total": 2,
            "passed": 1,
            "failed": 1,
            "groups": [
                {
                    "name": "mount",
                    "passed": True,
                    "durationSeconds": 1.25,
                    "exitCode": 0,
                    "log": "mount.log",
                },
                {
                    "name": "portrait",
                    "passed": False,
                    "durationSeconds": 2.5,
                    "exitCode": 1,
                    "log": "portrait.log",
                },
            ],
        }
        text = suite._summary_markdown(summary)
        self.assertIn("1/2 passed", text)
        self.assertIn("| mount | PASS |", text)
        self.assertIn("| portrait | FAIL |", text)

    def test_webkit_reports_wasm_stack_even_when_aria_has_not_loaded(self):
        page = Mock()
        capture = webkit._attach_capture(page)
        listeners = dict(call.args for call in page.on.call_args_list)
        error = RuntimeError("access to a null reference")
        error.stack = "at 12047 (wasm-function[12047]:0:0)"
        listeners["pageerror"](error)

        with self.assertRaisesRegex(AssertionError, r"wasm-function\[12047\]"):
            webkit._wait_for_aria_groups(
                capture, [("LIVE",)], timeout=1, description="public Live"
            )
        page.locator.assert_not_called()
        self.assertIn("access to a null reference", capture["pageErrors"][0])

    def test_webkit_page_error_during_snapshot_takes_priority_over_ready_text(self):
        page = Mock()
        capture = webkit._attach_capture(page)
        listeners = dict(call.args for call in page.on.call_args_list)

        def snapshot(**kwargs):
            listeners["pageerror"](RuntimeError("script failed"))
            return "LIVE"

        page.locator.return_value.aria_snapshot.side_effect = snapshot
        with self.assertRaisesRegex(AssertionError, "script failed"):
            webkit._wait_for_aria_groups(
                capture, [("LIVE",)], timeout=1, description="public Live"
            )

    def test_wasm_web_workflow_keeps_explicit_gates_and_pins(self):
        workflow = (REPO_ROOT / ".github" / "workflows" / "wasm-web.yml").read_text(
            encoding="utf-8"
        )
        required_tokens = [
            ":remote-shared:compileKotlinWasmJs",
            ":remote-shared:wasmJsBrowserDistribution",
            ":remote-shared:testDebugUnitTest",
            ":app:testDebugUnitTest",
            ":app:prepareRemoteWebAssets",
            "scripts/tests/test_verify_remote_web_bundle.py",
            "scripts/tests/test_run_strict_csp_suite.py",
            "scripts/tests/test_star_quality_fixture.py",
            "scripts/verify_remote_web_bundle.py",
            "scripts/remote_web/run_strict_csp_suite.py",
            "scripts/remote_web/test_webkit_smoke.py",
            'python-version: "3.12.10"',
            'chrome-version: "159.0.8154.112"',
            "playwright==1.63.0",
            "pillow==12.3.0",
            "python -m playwright install --with-deps webkit",
            "Run all 16 strict-CSP browser groups",
            "Run Playwright WebKit strict-CSP smoke",
        ]
        for token in required_tokens:
            self.assertIn(token, workflow)
        self.assertNotIn(" --group ", workflow)
        chromium = workflow.index("Run all 16 strict-CSP browser groups")
        webkit_install = workflow.index(
            "Install Playwright WebKit with Linux dependencies"
        )
        webkit_smoke = workflow.index("Run Playwright WebKit strict-CSP smoke")
        self.assertLess(chromium, webkit_install)
        self.assertLess(webkit_install, webkit_smoke)
        self.assertIn(
            '--dist-dir "$GITHUB_WORKSPACE/remote-shared/build/dist/wasmJs/productionExecutable"',
            workflow,
        )


if __name__ == "__main__":
    unittest.main()
