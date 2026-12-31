#!/usr/bin/env python3
"""Run all 16 production Wasm strict-CSP Chromium regression groups."""

from __future__ import annotations

import argparse
import dataclasses
import datetime
import json
import os
import pathlib
import signal
import subprocess
import sys
import time
from typing import Dict, List, Optional, Sequence


DEFAULT_DIST_RELATIVE = pathlib.Path(
    "remote-shared/build/dist/wasmJs/productionExecutable"
)
UNSAFE_PORT_ERROR = "ERR_UNSAFE_PORT"
MAX_INFRA_ATTEMPTS = 3


@dataclasses.dataclass(frozen=True)
class BrowserGroup:
    name: str
    script: str
    args: Sequence[str] = ()
    accepts_chrome: bool = True
    artifacts_option: Optional[str] = "--artifacts-dir"
    dist_option: Optional[str] = "--dist-dir"


GROUPS: Sequence[BrowserGroup] = (
    BrowserGroup("mount", "test_mount_manual_move.py"),
    BrowserGroup(
        "portrait",
        "test_mount_manual_move.py",
        args=("--portrait",),
        artifacts_option="--artifacts-dir",
    ),
    BrowserGroup("media_frames", "test_media_frames.py"),
    BrowserGroup("star_quality", "test_star_quality.py"),
    BrowserGroup(
        "capture_panel",
        "test_capture_panel.py",
        artifacts_option="--artifacts",
        dist_option="--dist",
    ),
    BrowserGroup("media_upload", "test_media_upload.py"),
    BrowserGroup("observing_tools", "test_observing_tools.py"),
    BrowserGroup(
        "sequence_stack",
        "test_sequence_stack.py",
        args=("--safety",),
    ),
    BrowserGroup(
        "polar_samples",
        "test_polar_samples.py",
        accepts_chrome=False,
        artifacts_option=None,
        dist_option=None,
    ),
    BrowserGroup("guide_stack_details", "test_guide_stack_details.py"),
    BrowserGroup("advanced_sequence", "test_advanced_sequence.py"),
    BrowserGroup("solar_reconstruction", "test_solar_reconstruction.py"),
    BrowserGroup(
        "idle_redraw",
        "test_idle_redraw.py",
        accepts_chrome=False,
        artifacts_option=None,
        dist_option=None,
    ),
    BrowserGroup("shared_navigation", "test_shared_navigation.py"),
    BrowserGroup(
        "live_public",
        "test_live_public.py",
        dist_option="--dist-dir",
    ),
    BrowserGroup(
        "star_map_preferences",
        "test_star_map_preferences.py",
        dist_option="--dist-dir",
    ),
)


def _utc_now() -> str:
    return (
        datetime.datetime.now(datetime.timezone.utc)
        .isoformat()
        .replace("+00:00", "Z")
    )


def _terminate_process(process: subprocess.Popen[bytes]) -> None:
    if process.poll() is not None:
        return
    try:
        if os.name == "nt":
            process.kill()
        else:
            os.killpg(process.pid, signal.SIGKILL)
    except (OSError, ProcessLookupError):
        try:
            process.kill()
        except OSError:
            pass
    try:
        process.wait(timeout=5)
    except subprocess.TimeoutExpired:
        pass


def _tail_lines(path: pathlib.Path, count: int = 20) -> str:
    try:
        lines = path.read_text(encoding="utf-8", errors="replace").splitlines()
    except OSError:
        return ""
    return "\n".join(lines[-count:])


def _log_contains_unsafe_port(path: pathlib.Path) -> bool:
    try:
        return UNSAFE_PORT_ERROR in path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return False


def build_command(
    group: BrowserGroup,
    *,
    repo_root: pathlib.Path,
    dist_dir: pathlib.Path,
    chrome: Optional[str],
    artifacts_dir: pathlib.Path,
) -> List[str]:
    script_path = repo_root / "scripts" / "remote_web" / group.script
    command = [sys.executable, "-B", "-X", "utf8", str(script_path)]
    command.extend(group.args)
    if group.dist_option is not None:
        command.extend([group.dist_option, str(dist_dir)])
    if group.accepts_chrome and chrome:
        command.extend(["--chrome", chrome])
    if group.artifacts_option is not None:
        command.extend([group.artifacts_option, str(artifacts_dir)])
    return command


def run_group(
    group: BrowserGroup,
    *,
    repo_root: pathlib.Path,
    dist_dir: pathlib.Path,
    chrome: Optional[str],
    logs_dir: pathlib.Path,
    artifacts_root: pathlib.Path,
    timeout_seconds: float,
) -> Dict[str, object]:
    log_path = logs_dir / f"{group.name}.log"
    artifacts_dir = artifacts_root / group.name
    artifacts_dir.mkdir(parents=True, exist_ok=True)
    command = build_command(
        group,
        repo_root=repo_root,
        dist_dir=dist_dir,
        chrome=chrome,
        artifacts_dir=artifacts_dir,
    )
    env = os.environ.copy()
    env["PYTHONIOENCODING"] = "utf-8"
    env["PYTHONUNBUFFERED"] = "1"
    if chrome:
        env["CHROME_PATH"] = chrome
    total_duration = 0.0
    attempts: List[Dict[str, object]] = []
    archived_attempt_logs: List[str] = []
    exit_code = 1
    timed_out = False
    passed = False
    logs_dir.mkdir(parents=True, exist_ok=True)
    for attempt in range(1, MAX_INFRA_ATTEMPTS + 1):
        started = time.monotonic()
        timed_out = False
        with log_path.open("wb") as log_stream:
            creationflags = 0
            if os.name == "nt":
                creationflags = subprocess.CREATE_NEW_PROCESS_GROUP
            process = subprocess.Popen(
                command,
                cwd=str(repo_root),
                env=env,
                stdout=log_stream,
                stderr=subprocess.STDOUT,
                start_new_session=(os.name != "nt"),
                creationflags=creationflags,
            )
            try:
                exit_code = process.wait(timeout=timeout_seconds)
            except subprocess.TimeoutExpired:
                timed_out = True
                _terminate_process(process)
                exit_code = 124
        duration = time.monotonic() - started
        total_duration += duration
        passed = exit_code == 0 and not timed_out
        unsafe_port = not passed and _log_contains_unsafe_port(log_path)
        attempts.append(
            {
                "attempt": attempt,
                "exitCode": exit_code,
                "timedOut": timed_out,
                "passed": passed,
                "durationSeconds": round(duration, 3),
                "unsafePort": unsafe_port,
                "log": str(log_path),
            }
        )
        if passed or timed_out or not unsafe_port or attempt >= MAX_INFRA_ATTEMPTS:
            break
        archived = logs_dir / f"{group.name}.unsafe-port-attempt{attempt}.log"
        archived.write_bytes(log_path.read_bytes())
        archived_attempt_logs.append(str(archived))
        print(
            f"[retry] {group.name}: Chromium ERR_UNSAFE_PORT on infrastructure "
            f"attempt {attempt}; relaunching with a new loopback port",
            flush=True,
        )
        time.sleep(0.3)
    duration = total_duration
    record: Dict[str, object] = {
        "name": group.name,
        "script": f"scripts/remote_web/{group.script}",
        "args": list(group.args),
        "command": command,
        "exitCode": exit_code,
        "timedOut": timed_out,
        "passed": passed,
        "durationSeconds": round(duration, 3),
        "log": str(log_path),
        "artifacts": str(artifacts_dir),
        "attempts": attempts,
        "archivedAttemptLogs": archived_attempt_logs,
    }
    return record


def _summary_markdown(summary: Dict[str, object]) -> str:
    rows = [
        "## Strict-CSP Wasm browser regression",
        "",
        f"Groups: {summary['passed']}/{summary['total']} passed, "
        f"{summary['failed']} failed.",
        "",
        "| Group | Result | Duration (s) | Exit | Log |",
        "| --- | --- | ---: | ---: | --- |",
    ]
    for record in summary["groups"]:
        assert isinstance(record, dict)
        result = "PASS" if record["passed"] else "FAIL"
        rows.append(
            f"| {record['name']} | {result} | "
            f"{record['durationSeconds']:.3f} | {record['exitCode']} | "
            f"{record['log']} |"
        )
    return "\n".join(rows) + "\n"


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--repo-root",
        type=pathlib.Path,
        default=pathlib.Path(__file__).resolve().parents[2],
        help="Repository root that contains the standard production Wasm directory.",
    )
    parser.add_argument(
        "--chrome",
        help="Explicit Chrome/Chromium executable path. Also exported as CHROME_PATH.",
    )
    parser.add_argument(
        "--logs-dir",
        type=pathlib.Path,
        help="Directory for per-group logs, summary.json and summary.md.",
    )
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        help="Root directory for browser screenshots and other test artifacts.",
    )
    parser.add_argument(
        "--timeout-seconds",
        type=float,
        default=600.0,
        help="Timeout for each browser group in seconds (default: 600).",
    )
    parser.add_argument(
        "--group",
        action="append",
        choices=[group.name for group in GROUPS],
        help="Run only the named group. Repeat to select multiple groups.",
    )
    parser.add_argument(
        "--list",
        action="store_true",
        help="List the strict-CSP groups and exit.",
    )
    args = parser.parse_args(argv)

    if args.list:
        for group in GROUPS:
            suffix = " " + " ".join(group.args) if group.args else ""
            print(f"{group.name}: scripts/remote_web/{group.script}{suffix}")
        return 0

    repo_root = args.repo_root.resolve()
    dist_dir = repo_root / DEFAULT_DIST_RELATIVE
    if not dist_dir.is_dir():
        print(
            f"ERROR: production Wasm distribution not found: {dist_dir}",
            file=sys.stderr,
        )
        return 2
    chrome = str(pathlib.Path(args.chrome).resolve()) if args.chrome else None
    if chrome and not pathlib.Path(chrome).is_file():
        print(f"ERROR: Chrome executable not found: {chrome}", file=sys.stderr)
        return 2
    logs_dir = (
        args.logs_dir.resolve()
        if args.logs_dir
        else repo_root / "build" / "remote-web-ci" / "logs"
    )
    artifacts_root = (
        args.artifacts_dir.resolve()
        if args.artifacts_dir
        else repo_root / "build" / "remote-web-ci" / "artifacts"
    )
    logs_dir.mkdir(parents=True, exist_ok=True)
    artifacts_root.mkdir(parents=True, exist_ok=True)
    selected = (
        [group for group in GROUPS if group.name in args.group]
        if args.group
        else list(GROUPS)
    )
    results: List[Dict[str, object]] = []
    started_at = _utc_now()
    for group in selected:
        print(f"[group] {group.name}", flush=True)
        result = run_group(
            group,
            repo_root=repo_root,
            dist_dir=dist_dir,
            chrome=chrome,
            logs_dir=logs_dir,
            artifacts_root=artifacts_root,
            timeout_seconds=args.timeout_seconds,
        )
        results.append(result)
        status = "PASS" if result["passed"] else "FAIL"
        print(
            f"[{status}] {group.name} "
            f"exit={result['exitCode']} duration={result['durationSeconds']}s",
            flush=True,
        )
        if not result["passed"]:
            tail = _tail_lines(pathlib.Path(str(result["log"])))
            if tail:
                print(tail, file=sys.stderr, flush=True)
    passed = sum(1 for result in results if result["passed"])
    failed = len(results) - passed
    summary: Dict[str, object] = {
        "schemaVersion": 1,
        "startedAt": started_at,
        "finishedAt": _utc_now(),
        "repoRoot": str(repo_root),
        "distDir": str(dist_dir),
        "chrome": chrome,
        "total": len(results),
        "passed": passed,
        "failed": failed,
        "groups": results,
    }
    (logs_dir / "summary.json").write_text(
        json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    markdown = _summary_markdown(summary)
    (logs_dir / "summary.md").write_text(markdown, encoding="utf-8")
    print(
        f"SUMMARY groups={len(results)} passed={passed} failed={failed}",
        flush=True,
    )
    return 0 if failed == 0 and passed == len(results) else 1


if __name__ == "__main__":
    raise SystemExit(main())
