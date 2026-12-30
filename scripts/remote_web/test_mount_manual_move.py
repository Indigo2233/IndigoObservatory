#!/usr/bin/env python3
"""Reusable Chromium regression suite for Web remote mount manual jog.

Targets TODO.md lines 15-23 and docs/remote-client/05-validation.md:
- Strict same-origin CSP + production Wasm bundle served by MockRemoteHost
- Real Compose UI interactions via headless/headed Chromium CDP (zero deps)
- Shared stable manual-move entry: MountManualControlCard (in MountControlScreen)
- Cases:
  1. Production bundle + strict CSP + passive open + explicit control claim
  2. Navigate to shared MountControlScreen / MountManualControlCard
  3. Long press: start -> multiple renew -> prompt stop on release
  4. Hold stability under mid-hold status/telemetry/feedback mutations & overlay
  5. Pointer leave (drag outside bounds while held) stops promptly before mouseup
  6. Pointer cancel (touchCancel) and real tab switch/blur stop promptly
  7. Full network loss expires the lease and reconnect never resumes motion
  8. Another control tab revokes the active hold
  9. View-only session (isolated BrowserContext) cannot move & receives projected status

Also provides --self-test to verify MockRemoteHost + local Chromium CDP harness
before the production Wasm distribution has been built.
"""

from __future__ import annotations

import argparse
import dataclasses
import http.client
import json
import os
import pathlib
import sys
import tempfile
import time
import urllib.parse
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from cdp_client import ChromeBrowser, PageSession, UiTarget, find_chrome_executable
from mock_host import (
    CONTROL_HEADER,
    COOKIE_NAME,
    INSTANCE_HEADER,
    MockRemoteHost,
    STRICT_CSP,
    validate_production_dist,
)

# Bilingual semantic label candidates matching values-zh/strings.xml & values/strings.xml
LABELS_CLAIM = ("申请控制权", "Request control")
LABELS_RELEASE = ("释放控制权", "Release control")
LABELS_MOUNT_PILL = ("赤道仪 status", "Mount status")
LABELS_EQUIPMENT_TAB = ("器材", "Equipment")
LABELS_MOUNT_CARD = ("赤道仪", "Mount")
LABELS_DIR = {
    "NORTH": ("向北移动", "Move north"),
    "SOUTH": ("向南移动", "Move south"),
    "EAST": ("向东移动", "Move east"),
    "WEST": ("向西移动", "Move west"),
}
LABELS_SLEW_RATE_ALT = ("4×",)  # Mock starts at 8×. Choose an unselected chip even on narrow screens.

PRIVATE_FORBIDDEN_FIELDS = (
    "serialNumber",
    "hotspotSsid",
    "addresses",
    "usbDevices",
    "bluetoothDevices",
    "accessMode",
    "connectionMessage",
    "detectedInfo",
    "moveStatus",
    "showsGlobalStop",
    "manualDirection",
    "site",
)


@dataclasses.dataclass
class CaseResult:
    name: str
    passed: bool
    duration_s: float
    detail: str


def wait_until(
    predicate: Callable[[], Any],
    *,
    timeout: float,
    interval: float = 0.08,
    description: str,
) -> Any:
    deadline = time.monotonic() + timeout
    last_val = None
    while time.monotonic() < deadline:
        last_val = predicate()
        if last_val:
            return last_val
        time.sleep(interval)
    raise AssertionError(f"Timed out after {timeout:.2f}s waiting for: {description} (last={last_val!r})")


def _manual_cmds(
    host: MockRemoteHost, *, since_seq: int
) -> Tuple[List[Any], List[Any], List[Any]]:
    cmds = host.state.snapshot_commands(since_seq=since_seq)
    starts = [c for c in cmds if c.command_type == "mount.manual.start"]
    renews = [c for c in cmds if c.command_type == "mount.manual.renew"]
    stops = [c for c in cmds if c.command_type == "mount.manual.stop"]
    return starts, renews, stops


def _assert_no_browser_errors(page: PageSession, context_label: str) -> None:
    if page.csp_violations:
        raise AssertionError(f"[{context_label}] CSP violations detected: {page.csp_violations[:5]}")
    if page.page_exceptions:
        raise AssertionError(f"[{context_label}] Uncaught page exceptions: {page.page_exceptions[:5]}")
    bad_http = [
        r
        for r in page.network_responses
        if r["status"] >= 400
        and "/api/v1/frame/" not in r["url"]
        and "/favicon.ico" not in r["url"]
    ]
    if bad_http:
        raise AssertionError(f"[{context_label}] Unexpected HTTP >=400 responses: {bad_http[:5]}")


def _assert_strict_csp_on_responses(page: PageSession, base_url: str) -> None:
    same_origin = [r for r in page.network_responses if r["url"].startswith(base_url)]
    if not same_origin:
        raise AssertionError("No same-origin network responses recorded from MockRemoteHost")
    missing = [
        (r["url"], r["headers"].get("content-security-policy"))
        for r in same_origin
        if r["status"] == 200 and r["headers"].get("content-security-policy") != STRICT_CSP
    ]
    if missing:
        raise AssertionError(f"Responses missing strict CSP header: {missing[:5]}")


def _assert_public_projection_clean(payload: Optional[Dict[str, Any]]) -> None:
    if not isinstance(payload, dict):
        raise AssertionError("Viewer /api/v1/state payload was not recorded")
    raw = json.dumps(payload, ensure_ascii=False)
    leaked = []
    for key in PRIVATE_FORBIDDEN_FIELDS:
        if f'"{key}"' in raw:
            leaked.append(key)
    if leaked:
        raise AssertionError(f"Viewer projection leaked private fields: {leaked}")
    if payload.get("role") != "view":
        raise AssertionError(f"Expected viewer role='view', got {payload.get('role')!r}")


def _navigate_to_mount_manual_card(page: PageSession) -> Dict[str, UiTarget]:
    """Open shared MountControlScreen -> MountManualControlCard via stable top status pill."""
    pill = page.find_target(LABELS_MOUNT_PILL, exact=False)
    if pill is None:
        try:
            pill = page.wait_for_target(LABELS_MOUNT_PILL, timeout=12.0, exact=False)
        except TimeoutError:
            pill = None

    if pill is not None:
        page.click(pill.x, pill.y)
    else:
        tab = page.wait_for_target(LABELS_EQUIPMENT_TAB, timeout=10.0, exact=True)
        page.click(tab.x, tab.y)
        mount_entry = page.wait_for_target(LABELS_MOUNT_CARD, timeout=10.0, exact=False)
        page.click(mount_entry.x, mount_entry.y)

    # Locate all 4 directional buttons inside shared MountManualControlCard.
    buttons: Dict[str, UiTarget] = {}
    for direction, labels in LABELS_DIR.items():
        btn = page.wait_for_target(labels, timeout=20.0, exact=False, scroll_into_view=True)
        buttons[direction] = btn
    return buttons


def _unavailable(button: UiTarget) -> bool:
    # Compose Wasm can expose a disabled control as a div without aria-disabled.
    return button.disabled or button.label.lower().endswith(("，暂不可用", ", unavailable"))


def _locate_direction_button(page: PageSession, direction: str) -> UiTarget:
    # After the previous release the Host may still report motion for one poll.
    # A partially matched label also finds the inaccessible "…, unavailable" button.
    page.wait_for_target(LABELS_DIR[direction], timeout=6.0, exact=True)
    return page.wait_for_target(
        LABELS_DIR[direction], timeout=6.0, exact=True, scroll_into_view=True
    )


def run_production_suite(
    *,
    dist_dir: pathlib.Path,
    chrome_path: Optional[str],
    headless: bool,
    artifacts_dir: Optional[pathlib.Path],
    viewport: Tuple[int, int] = (1280, 900),
) -> List[CaseResult]:
    dist_info = validate_production_dist(dist_dir)
    results: List[CaseResult] = []

    def run_case(name: str, fn: Callable[[], str], page_for_shot: Optional[Callable[[], Optional[PageSession]]] = None) -> None:
        t0 = time.monotonic()
        try:
            detail = fn()
            results.append(CaseResult(name=name, passed=True, duration_s=time.monotonic() - t0, detail=detail))
            print(f"[PASS] {name} ({time.monotonic() - t0:.2f}s) - {detail}")
        except Exception as exc:
            dur = time.monotonic() - t0
            extra = ""
            if page_for_shot is not None:
                p = page_for_shot()
                if p is not None:
                    if artifacts_dir is not None:
                        shot = artifacts_dir / f"fail_{name}.png"
                        try:
                            p.screenshot(shot)
                            extra += f" [screenshot={shot}]"
                        except Exception:
                            pass
                    ax_sample = p.dump_ax_labels(limit=25)
                    if ax_sample:
                        extra += f" [ax_sample={ax_sample[:12]}]"
            msg = f"{exc}{extra}"
            results.append(CaseResult(name=name, passed=False, duration_s=dur, detail=msg))
            print(f"[FAIL] {name} ({dur:.2f}s) - {msg}")

    with MockRemoteHost(dist_dir) as host, ChromeBrowser(
        chrome_path=chrome_path, headless=headless, viewport=viewport
    ) as browser:
        control_page: Optional[PageSession] = None
        view_page: Optional[PageSession] = None
        dir_buttons: Dict[str, UiTarget] = {}

        try:
            # Case 1: Strict CSP + Wasm bootstrap + passive open + explicit control claim
            def case_01() -> str:
                nonlocal control_page
                control_page = browser.new_page(isolated_context=True)
                control_page.navigate(host.control_url, wait_load_s=30.0)

                wait_until(
                    lambda: host.state.state_poll_count(role="control") >= 1,
                    timeout=35.0,
                    description="control client initial /api/v1/state poll",
                )
                # Passive open must NOT auto-claim control.
                if host.state.control_log:
                    raise AssertionError(
                        f"Control session auto-claimed before user click: {host.state.control_log}"
                    )

                claim_btn = control_page.wait_for_target(LABELS_CLAIM, timeout=30.0, exact=False)
                control_page.click(claim_btn.x, claim_btn.y)

                wait_until(
                    lambda: any(
                        r.action == "claim" and r.ok for r in host.state.control_log
                    ),
                    timeout=10.0,
                    description="MockRemoteHost control claim recorded",
                )
                control_page.wait_for_target(LABELS_RELEASE, timeout=15.0, exact=False)
                _assert_strict_csp_on_responses(control_page, host.base_url)
                _assert_no_browser_errors(control_page, "case_01")
                return (
                    f"Wasm files={len(dist_info['wasms'])}, strict CSP verified, "
                    f"explicit claim ok (epoch={host.state.control_log[-1].epoch})"
                )

            run_case("01_dist_csp_and_control_claim", case_01, lambda: control_page)
            if not results[-1].passed or control_page is None:
                return results

            # Case 2: Navigate to shared MountControlScreen -> MountManualControlCard
            def case_02() -> str:
                nonlocal dir_buttons
                assert control_page is not None
                dir_buttons = _navigate_to_mount_manual_card(control_page)
                for d, btn in dir_buttons.items():
                    if _unavailable(btn):
                        raise AssertionError(f"Direction {d} unexpectedly disabled for active controller")
                    if btn.width < 28 or btn.height < 28:
                        raise AssertionError(f"Direction {d} hit box too small: {btn}")
                if artifacts_dir is not None:
                    control_page.screenshot(artifacts_dir / "mount_manual_card.png")
                _assert_no_browser_errors(control_page, "case_02")
                coords = {d: (round(b.x, 1), round(b.y, 1)) for d, b in dir_buttons.items()}
                return f"MountManualControlCard ready via shared entry; buttons={coords}"

            run_case("02_open_shared_mount_manual_card", case_02, lambda: control_page)
            if not results[-1].passed:
                return results

            # Case 3: Real long press -> start -> multiple renew -> stop on release
            def case_03() -> str:
                assert control_page is not None
                btn = _locate_direction_button(control_page, "NORTH")
                seq0 = host.state.last_command_seq()
                control_page.mouse_down(btn.x, btn.y)
                try:
                    def got_start_and_renews() -> bool:
                        starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                        if stops:
                            raise AssertionError(f"Premature stop while holding NORTH: {stops}")
                        return len(starts) == 1 and len(renews) >= 3

                    wait_until(
                        got_start_and_renews,
                        timeout=5.0,
                        interval=0.08,
                        description="start(NORTH) + >=3 renew while mouse held",
                    )
                    starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                    token = starts[0].payload.get("ownerToken")
                    if starts[0].payload.get("direction") != "NORTH":
                        raise AssertionError(f"Wrong direction in start: {starts[0].payload}")
                    if not token or not all(r.payload.get("ownerToken") == token for r in renews):
                        raise AssertionError("ownerToken mismatch across renew commands")
                    if stops:
                        raise AssertionError(f"Unexpected stop during hold: {stops}")
                finally:
                    t_up = time.monotonic()
                    control_page.mouse_up(btn.x, btn.y)

                wait_until(
                    lambda: len(_manual_cmds(host, since_seq=seq0)[2]) >= 1
                    and host.state.active_manual_lease() is None,
                    timeout=1.5,
                    interval=0.05,
                    description="prompt stop after mouse release",
                )
                stop_latency = time.monotonic() - t_up
                starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                if len(stops) != 1 or stops[0].payload.get("ownerToken") != token:
                    raise AssertionError("Missing or duplicate release for the current press")
                renew_count_at_stop = len(renews)
                time.sleep(0.65)
                _, renews_after, _ = _manual_cmds(host, since_seq=seq0)
                if len(renews_after) != renew_count_at_stop:
                    raise AssertionError(
                        f"Renew continued after release ({renew_count_at_stop} -> {len(renews_after)})"
                    )
                _assert_no_browser_errors(control_page, "case_03")
                return (
                    f"NORTH start=1, renew={renew_count_at_stop}, stop={len(stops)} "
                    f"(stop_latency={stop_latency * 1000:.0f}ms)"
                )

            run_case("03_long_press_start_multi_renew_stop", case_03, lambda: control_page)

            # Case 4: Mid-hold status/telemetry/feedback mutations + error overlay do NOT break hold
            def case_04() -> str:
                assert control_page is not None
                btn_before = _locate_direction_button(control_page, "EAST")

                # Trigger FeedbackStrip error overlay (if a slew rate chip is reachable) to verify no button shift.
                overlay_tested = False
                rate_chip = control_page.find_target(LABELS_SLEW_RATE_ALT, exact=True)
                if rate_chip is None or rate_chip.disabled:
                    raise AssertionError("Slew-rate chip missing or disabled")
                if rate_chip is not None:
                    feedback_seq = host.state.last_command_seq()
                    host.state.fail_next_command(
                        "mount.rate.set",
                        "模拟错误提示：验证顶部覆盖层不改变手动点动按钮位置",
                    )
                    control_page.click(rate_chip.x, rate_chip.y)
                    wait_until(
                        lambda: any(
                            c.command_type == "mount.rate.set" and not c.ok
                            for c in host.state.snapshot_commands(since_seq=feedback_seq)
                        ),
                        timeout=2.0,
                        description="injected slew-rate feedback",
                    )
                    control_page.wait_for_target(
                        ("模拟错误提示：验证顶部覆盖层不改变手动点动按钮位置",), timeout=2.0, exact=True
                    )
                    btn_after_overlay = _locate_direction_button(control_page, "EAST")
                    dy = abs(btn_after_overlay.y - btn_before.y)
                    if dy > 4.0:
                        raise AssertionError(
                            f"Feedback overlay shifted EAST button vertically by {dy:.1f}px"
                        )
                    btn_before = btn_after_overlay
                    overlay_tested = True

                host.state.set_telemetry_churn(True)
                polls_before = host.state.state_poll_count(role="control")
                seq0 = host.state.last_command_seq()
                control_page.mouse_down(btn_before.x, btn_before.y)
                try:
                    def sustained_through_churn() -> bool:
                        starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                        if stops:
                            raise AssertionError(
                                f"Hold broke during telemetry/feedback churn: starts={len(starts)}, "
                                f"renews={len(renews)}, stops={len(stops)}"
                            )
                        polls_now = host.state.state_poll_count(role="control") - polls_before
                        return len(starts) == 1 and len(renews) >= 4 and polls_now >= 3

                    wait_until(
                        sustained_through_churn,
                        timeout=6.0,
                        interval=0.1,
                        description="EAST hold surviving >=4 renews and >=3 churning status polls",
                    )
                    # Check button did not drift during moveStatus text changes.
                    btn_mid = _locate_direction_button(control_page, "EAST")
                    drift = abs(btn_mid.y - btn_before.y) + abs(btn_mid.x - btn_before.x)
                    if drift > 6.0:
                        raise AssertionError(
                            f"EAST button drifted by {drift:.1f}px while moveStatus mutated"
                        )
                finally:
                    control_page.mouse_up(btn_before.x, btn_before.y)
                    host.state.set_telemetry_churn(False)

                wait_until(
                    lambda: len(_manual_cmds(host, since_seq=seq0)[2]) >= 1
                    and host.state.active_manual_lease() is None,
                    timeout=1.5,
                    interval=0.05,
                    description="stop after churn hold release",
                )
                starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                polls_delta = host.state.state_poll_count(role="control") - polls_before
                _assert_no_browser_errors(control_page, "case_04")
                return (
                    f"EAST survived {polls_delta} churning polls (overlay_tested={overlay_tested}): "
                    f"start={len(starts)}, renew={len(renews)}, stop={len(stops)}"
                )

            run_case("04_hold_survives_status_and_feedback_changes", case_04, lambda: control_page)

            # Case 5: Pointer leave while mouse button STILL held stops promptly
            def case_05() -> str:
                assert control_page is not None
                btn = _locate_direction_button(control_page, "SOUTH")
                seq0 = host.state.last_command_seq()
                control_page.mouse_down(btn.x, btn.y)
                outside_x = min(control_page.viewport[0] - 20.0, btn.left + btn.width + 120.0)
                outside_y = btn.y
                try:
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq0)[0]) == 1
                        and len(_manual_cmds(host, since_seq=seq0)[1]) >= 1,
                        timeout=3.5,
                        interval=0.08,
                        description="start(SOUTH) + >=1 renew before pointer leave",
                    )
                    # Drag outside button bounds in small steps while keeping left button pressed.
                    t_leave = time.monotonic()
                    steps = 6
                    for i in range(1, steps + 1):
                        nx = btn.x + (outside_x - btn.x) * (i / steps)
                        control_page.mouse_move(nx, outside_y, buttons=1)
                        time.sleep(0.025)

                    # MUST stop BEFORE mouse_up is sent.
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq0)[2]) >= 1
                        and host.state.active_manual_lease() is None,
                        timeout=1.5,
                        interval=0.05,
                        description="stop immediately upon pointer leaving button bounds (before mouseUp)",
                    )
                    leave_latency = time.monotonic() - t_leave
                    renews_at_stop = len(_manual_cmds(host, since_seq=seq0)[1])
                    time.sleep(0.6)
                    renews_later = len(_manual_cmds(host, since_seq=seq0)[1])
                    if renews_later != renews_at_stop:
                        raise AssertionError(
                            f"Renew continued after pointer leave ({renews_at_stop} -> {renews_later})"
                        )
                finally:
                    control_page.mouse_up(outside_x, outside_y)

                starts, renews, stops = _manual_cmds(host, since_seq=seq0)
                _assert_no_browser_errors(control_page, "case_05")
                return (
                    f"SOUTH stopped on leave before mouseUp (latency={leave_latency * 1000:.0f}ms): "
                    f"start={len(starts)}, renew={len(renews)}, stop={len(stops)}"
                )

            run_case("05_pointer_leave_stops_promptly", case_05, lambda: control_page)

            # Case 6: Pointer cancel (touchCancel) AND real tab blur/background stop promptly
            def case_06() -> str:
                assert control_page is not None
                # 6A: Real touchStart -> renew -> touchCancel
                btn_w = _locate_direction_button(control_page, "WEST")
                seq_a = host.state.last_command_seq()
                control_page.touch_start(btn_w.x, btn_w.y, touch_id=1)
                try:
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq_a)[0]) == 1
                        and len(_manual_cmds(host, since_seq=seq_a)[1]) >= 1,
                        timeout=3.5,
                        interval=0.08,
                        description="touchStart(WEST) + >=1 renew before touchCancel",
                    )
                    t_cancel = time.monotonic()
                    control_page.touch_cancel()
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq_a)[2]) >= 1
                        and host.state.active_manual_lease() is None,
                        timeout=1.5,
                        interval=0.05,
                        description="stop promptly on touchCancel",
                    )
                    cancel_latency = time.monotonic() - t_cancel
                    renews_a = len(_manual_cmds(host, since_seq=seq_a)[1])
                    time.sleep(0.55)
                    if len(_manual_cmds(host, since_seq=seq_a)[1]) != renews_a:
                        raise AssertionError("Renew continued after touchCancel")
                except Exception:
                    try:
                        control_page.touch_cancel()
                    except Exception:
                        pass
                    raise

                # Move keyboard focus to a same-origin frame (like the star map) while
                # retaining a visible tab. This exercises window blur independently.
                btn_e = _locate_direction_button(control_page, "EAST")
                seq_frame = host.state.last_command_seq()
                control_page.mouse_down(btn_e.x, btn_e.y)
                try:
                    wait_until(lambda: len(_manual_cmds(host, since_seq=seq_frame)[1]) >= 1,
                               timeout=4, description="renew before iframe focus")
                    t_frame = time.monotonic()
                    control_page.evaluate("""(() => {
                        const f = document.createElement("iframe");
                        f.id = "test-blur-frame";
                        f.hidden = true;
                        document.body.appendChild(f);
                        f.contentWindow.focus();
                    })()""")
                    if not control_page.evaluate(
                            'document.visibilityState === "visible" && document.activeElement.id === "test-blur-frame"'):
                        raise AssertionError("Failed to move focus inside the still-visible tab")
                    wait_until(lambda: len(_manual_cmds(host, since_seq=seq_frame)[2]) == 1
                               and host.state.active_manual_lease() is None, timeout=1.5,
                               description="explicit stop on window blur without hiding the tab")
                    frame_latency = time.monotonic() - t_frame
                finally:
                    control_page.evaluate('document.getElementById("test-blur-frame")?.remove()')
                    control_page.mouse_up(btn_e.x, btn_e.y)

                # 6C: Real tab switch while mouse held
                btn_n = _locate_direction_button(control_page, "NORTH")
                seq_b = host.state.last_command_seq()
                control_page.mouse_down(btn_n.x, btn_n.y)
                bg_tab: Optional[str] = None
                try:
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq_b)[0]) == 1
                        and len(_manual_cmds(host, since_seq=seq_b)[1]) >= 1,
                        timeout=3.5,
                        interval=0.08,
                        description="mouseDown(NORTH) + >=1 renew before tab blur",
                    )
                    t_blur = time.monotonic()
                    control_page.set_focus(False)
                    bg_tab = browser.create_background_tab(control_page.browser_context_id)
                    wait_until(
                        lambda: len(_manual_cmds(host, since_seq=seq_b)[2]) >= 1
                        and host.state.active_manual_lease() is None,
                        timeout=2.0,
                        interval=0.05,
                        description="stop promptly on window blur / tab switch",
                    )
                    blur_latency = time.monotonic() - t_blur
                finally:
                    if bg_tab is not None:
                        browser.close_target(bg_tab)
                    browser.activate_target(control_page.target_id)
                    control_page.set_focus(True)
                    control_page.mouse_up(btn_n.x, btn_n.y)

                # Confirm returning focus does NOT resume manual motion automatically.
                seq_after = host.state.last_command_seq()
                time.sleep(0.6)
                s_after, r_after, _ = _manual_cmds(host, since_seq=seq_after)
                if s_after or r_after:
                    raise AssertionError("Manual motion resumed after returning focus")
                _assert_no_browser_errors(control_page, "case_06")
                return (
                    f"touchCancel stopped in {cancel_latency * 1000:.0f}ms; "
                    f"frame focus stopped in {frame_latency * 1000:.0f}ms; "
                    f"tab switch stopped in {blur_latency * 1000:.0f}ms; no resume on refocus"
                )

            run_case("06_pointer_cancel_and_window_blur_stops_promptly", case_06, lambda: control_page)

            def case_07() -> str:
                assert control_page is not None
                btn = _locate_direction_button(control_page, "NORTH")
                seq = host.state.last_command_seq()
                control_page.mouse_down(btn.x, btn.y)
                network = {"latency": 0, "downloadThroughput": -1, "uploadThroughput": -1}
                try:
                    wait_until(lambda: len(_manual_cmds(host, since_seq=seq)[1]) >= 1,
                               timeout=4, description="renew before disconnect")
                    control_page.send("Network.emulateNetworkConditions", {**network, "offline": True})
                    t0 = time.monotonic()
                    wait_until(lambda: host.state.active_manual_lease() is None, timeout=2.5,
                               description="Host lease expiring during total network loss")
                    elapsed = time.monotonic() - t0
                    polls = host.state.state_poll_count()
                    seq_reconnect = host.state.last_command_seq()
                    control_page.send("Network.emulateNetworkConditions", {**network, "offline": False})
                    wait_until(lambda: host.state.state_poll_count() >= polls + 2, timeout=10,
                               description="state polling after network recovery")
                    starts, renews, _ = _manual_cmds(host, since_seq=seq_reconnect)
                    if starts or renews or host.state.active_manual_lease():
                        raise AssertionError("Motion resumed on reconnect without a fresh press")
                finally:
                    control_page.send("Network.emulateNetworkConditions", {**network, "offline": False})
                    control_page.mouse_up(btn.x, btn.y)
                _assert_no_browser_errors(control_page, "case_07")
                return f"Offline lease ended after {elapsed:.2f}s, no resume on reconnect"

            run_case("07_offline_host_timeout_and_reconnect", case_07, lambda: control_page)

            def case_08() -> str:
                assert control_page is not None
                btn = _locate_direction_button(control_page, "EAST")
                seq = host.state.last_command_seq()
                control_page.mouse_down(btn.x, btn.y)
                try:
                    wait_until(lambda: len(_manual_cmds(host, since_seq=seq)[1]) >= 1,
                               timeout=4, description="renew before takeover")
                    old = host.state.control_lease
                    assert old is not None
                    grant = host.state.sessions[old.session_id]
                    status, body = host.state.handle_control(grant, "takeover", None, "second-tab")
                    assert status == 200 and body["control"]["epoch"] != old.epoch
                    assert host.state.active_manual_lease() is None
                    polls = host.state.state_poll_count()
                    wait_until(lambda: host.state.state_poll_count() >= polls + 2, timeout=5,
                               description="old client sees new authority")
                    after = host.state.last_command_seq()
                    time.sleep(0.8)
                    starts, renews, _ = _manual_cmds(host, since_seq=after)
                    if starts or renews or host.state.active_manual_lease():
                        raise AssertionError("Old page continued renewing after takeover")
                finally:
                    control_page.mouse_up(btn.x, btn.y)
                return "same Cookie, second tab acquired control, old hold stopped"

            run_case("08_takeover_interrupts_hold", case_08, lambda: control_page)

            # View-only session (isolated context) cannot move & receives clean projection.
            def case_09() -> str:
                nonlocal view_page
                view_page = browser.new_page(isolated_context=True)
                view_page.navigate(host.view_url, wait_load_s=30.0)
                wait_until(
                    lambda: host.state.state_poll_count(role="view") >= 1,
                    timeout=35.0,
                    description="viewer initial /api/v1/state poll",
                )
                _assert_public_projection_clean(host.state.last_public_state_json)
                _assert_strict_csp_on_responses(view_page, host.base_url)

                # Viewer must NOT see Claim control action.
                if view_page.find_target(LABELS_CLAIM, exact=True) is not None:
                    raise AssertionError("Viewer page unexpectedly exposed 'Claim control' button")

                view_buttons = _navigate_to_mount_manual_card(view_page)
                north_view = view_buttons["NORTH"]

                seq_v = host.state.last_command_seq()
                view_page.mouse_down(north_view.x, north_view.y)
                time.sleep(0.9)
                view_page.mouse_up(north_view.x, north_view.y)
                time.sleep(0.3)

                starts, renews, stops = _manual_cmds(host, since_seq=seq_v)
                if starts or renews or stops:
                    raise AssertionError(
                        f"Viewer triggered manual move commands: start={starts}, renew={renews}, stop={stops}"
                    )

                # Also verify direct HTTP command attempt with viewer cookie is rejected with 403.
                status_403 = view_page.evaluate(
                    """(async () => {
                        const r = await fetch('/api/v1/command', {
                            method: 'POST',
                            headers: {'Content-Type': 'application/json'},
                            body: JSON.stringify({
                                commandId: 'view-forged-1',
                                type: 'mount.manual.start',
                                ownerToken: 'forged',
                                direction: 'NORTH',
                                durationMs: 1200
                            })
                        });
                        return r.status;
                    })()""",
                    await_promise=True,
                )
                if status_403 != 403:
                    raise AssertionError(f"Expected HTTP 403 for forged viewer command, got {status_403}")

                for direction, btn in view_buttons.items():
                    if not _unavailable(btn):
                        raise AssertionError(f"Viewer {direction} missing disabled semantics: {btn}")
                if artifacts_dir is not None:
                    view_page.screenshot(artifacts_dir / "view_only_mount_card.png")
                return (
                    "viewer projection clean, all directions disabled, 0 manual commands on 0.9s press, "
                    "forged /api/v1/command rejected with HTTP 403"
                )

            run_case("09_view_only_cannot_move_and_projection_clean", case_09, lambda: view_page)

        finally:
            if view_page is not None:
                view_page.close()
            if control_page is not None:
                control_page.close()

    return results


def _http_request(
    base_url: str,
    method: str,
    path: str,
    *,
    headers: Optional[Dict[str, str]] = None,
    body: Optional[bytes] = None,
) -> Tuple[int, Dict[str, str], bytes]:
    parsed = urllib.parse.urlsplit(base_url)
    conn = http.client.HTTPConnection(parsed.hostname, parsed.port, timeout=10)
    try:
        conn.request(method, path, body=body, headers=headers or {})
        resp = conn.getresponse()
        data = resp.read()
        hdrs = {k.lower(): v for k, v in resp.getheaders()}
        return resp.status, hdrs, data
    finally:
        conn.close()


def run_self_test(*, chrome_path: Optional[str], headless: bool) -> List[CaseResult]:
    """Verify MockRemoteHost protocol/CSP/projection + local Chromium CDP harness without Wasm dist."""
    results: List[CaseResult] = []
    with tempfile.TemporaryDirectory(prefix="indigo-selftest-") as tmp:
        fixture_dir = pathlib.Path(tmp)
        # Minimal Shadow-DOM + PointerEvent + TouchCancel + Blur fixture page
        (fixture_dir / "index.html").write_text(
            """<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8"><title>SelfTest</title></head>
<body style="margin:0;background:#111;color:#eee;">
<div id="host"></div>
<script>
const host = document.getElementById('host');
const sr = host.attachShadow({mode: 'open'});
const btn = document.createElement('div');
btn.setAttribute('role', 'button');
btn.setAttribute('aria-label', '向北移动');
btn.textContent = 'N';
btn.style.cssText = 'position:fixed;left:120px;top:120px;width:64px;height:64px;background:#2a6;color:#fff;display:flex;align-items:center;justify-content:center;';
sr.appendChild(btn);
window.__events = [];
let holding = false;
function stop(reason) {
  if (!holding) return;
  holding = false;
  window.__events.push('stop:' + reason);
}
btn.addEventListener('pointerdown', (e) => {
  holding = true;
  window.__events.push('down:' + e.pointerType);
});
window.addEventListener('pointermove', (e) => {
  if (!holding) return;
  const r = btn.getBoundingClientRect();
  if (e.clientX < r.left || e.clientX >= r.right || e.clientY < r.top || e.clientY >= r.bottom) {
    stop('leave');
  }
});
window.addEventListener('pointerup', () => stop('up'));
btn.addEventListener('touchcancel', () => stop('touchcancel'));
window.addEventListener('blur', () => stop('blur'));
</script>
</body></html>
""",
            encoding="utf-8",
        )
        (fixture_dir / "indigo-remote.js").write_text("// selftest stub\n", encoding="utf-8")
        (fixture_dir / "stub.wasm").write_bytes(b"\x00asm\x01\x00\x00\x00")

        def run_case(name: str, fn: Callable[[], str]) -> None:
            t0 = time.monotonic()
            try:
                detail = fn()
                results.append(CaseResult(name, True, time.monotonic() - t0, detail))
                print(f"[PASS] {name} ({time.monotonic() - t0:.2f}s) - {detail}")
            except Exception as exc:
                results.append(CaseResult(name, False, time.monotonic() - t0, str(exc)))
                print(f"[FAIL] {name} ({time.monotonic() - t0:.2f}s) - {exc}")

        with MockRemoteHost(fixture_dir) as host:
            # Self-test 1: MockRemoteHost CSP, auth, claim, manual lease, viewer projection
            def st_host() -> str:
                # 1) Control session cookie
                st, hdrs, _ = _http_request(host.base_url, "GET", f"/session?token={host.state.control_token}")
                assert st == 302 and hdrs.get("content-security-policy") == STRICT_CSP
                cookie = hdrs["set-cookie"].split(";", 1)[0]
                assert cookie.startswith(f"{COOKIE_NAME}=")

                # 2) Claim control
                st, _, body = _http_request(
                    host.base_url,
                    "POST",
                    "/api/v1/control",
                    headers={
                        "Cookie": cookie,
                        "Content-Type": "application/json",
                        "Origin": host.base_url,
                        INSTANCE_HEADER: "inst-1",
                    },
                    body=json.dumps({"action": "claim"}).encode("utf-8"),
                )
                assert st == 200
                claim_resp = json.loads(body)
                assert claim_resp["ok"] and claim_resp["control"]["isController"]
                cred = claim_resp["credential"]

                # 3) start -> 2x renew -> stop
                for idx, payload in enumerate(
                    [
                        {"commandId": "manual-c1", "type": "mount.manual.start", "ownerToken": "mock-hold-1", "direction": "NORTH", "durationMs": 1200},
                        {"commandId": "manual-c2", "type": "mount.manual.renew", "ownerToken": "mock-hold-1", "durationMs": 1200},
                        {"commandId": "manual-c3", "type": "mount.manual.renew", "ownerToken": "mock-hold-1", "durationMs": 1200},
                        {"commandId": "manual-c4", "type": "mount.manual.stop", "ownerToken": "mock-hold-1"},
                    ]
                ):
                    st, _, body = _http_request(
                        host.base_url,
                        "POST",
                        "/api/v1/command",
                        headers={
                            "Cookie": cookie,
                            "Content-Type": "application/json",
                            "Origin": host.base_url,
                            CONTROL_HEADER: cred,
                        },
                        body=json.dumps(payload).encode("utf-8"),
                    )
                    assert st == 200 and json.loads(body)["ok"], f"step {idx}: {st} {body}"
                assert host.state.active_manual_lease() is None

                # 4) Viewer session: clean projection + 403 on command
                st, hdrs, _ = _http_request(host.base_url, "GET", f"/session?token={host.state.view_token}")
                assert st == 302
                vcookie = hdrs["set-cookie"].split(";", 1)[0]
                st, _, vbody = _http_request(host.base_url, "GET", "/api/v1/state", headers={"Cookie": vcookie})
                assert st == 200
                _assert_public_projection_clean(json.loads(vbody))
                st, _, _ = _http_request(
                    host.base_url,
                    "POST",
                    "/api/v1/command",
                    headers={"Cookie": vcookie, "Content-Type": "application/json", "Origin": host.base_url},
                    body=json.dumps({"commandId": "v1", "type": "mount.manual.start", "ownerToken": "x", "direction": "NORTH"}).encode("utf-8"),
                )
                assert st == 403
                return "MockRemoteHost CSP/claim/start-renew-stop/viewer-projection/403 verified"

            run_case("selftest_mock_host_protocol", st_host)

            # Self-test 2: Local Chromium CDP driver (Shadow DOM locate, leave, touchCancel, blur)
            def st_cdp() -> str:
                chrome = find_chrome_executable(chrome_path)
                with ChromeBrowser(chrome_path=str(chrome), headless=headless) as browser:
                    p = browser.new_page(isolated_context=True)
                    try:
                        p.navigate(host.control_url, wait_load_s=15.0)
                        _assert_strict_csp_on_responses(p, host.base_url)
                        target = p.wait_for_target(("向北移动",), timeout=10.0)
                        # Leave while held
                        p.mouse_down(target.x, target.y)
                        p.mouse_move(target.x + 150, target.y, buttons=1)
                        p.mouse_up(target.x + 150, target.y)
                        # Touch cancel
                        p.touch_start(target.x, target.y, touch_id=1)
                        p.touch_cancel()
                        # Blur via tab switch
                        p.mouse_down(target.x, target.y)
                        p.set_focus(False)
                        bg = browser.create_background_tab(p.browser_context_id)
                        time.sleep(0.15)
                        browser.close_target(bg)
                        browser.activate_target(p.target_id)
                        p.set_focus(True)
                        p.mouse_up(target.x, target.y)

                        events = p.evaluate("window.__events")
                        for expected in ("stop:leave", "stop:touchcancel", "stop:blur"):
                            if expected not in events:
                                raise AssertionError(f"Missing {expected} in CDP events: {events}")
                        _assert_no_browser_errors(p, "selftest_cdp")
                        return f"Chrome={chrome.name}, ShadowDOM locate + {events}"
                    finally:
                        p.close()

            run_case("selftest_chromium_cdp_harness", st_cdp)

    return results


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Indigo Observatory Web Remote Mount Manual-Jog Browser Regression Suite"
    )
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"),
        help="Path to Gradle wasmJsBrowserDistribution output directory.",
    )
    parser.add_argument(
        "--chrome",
        default=None,
        help="Optional explicit path to Chrome/Chromium/Edge binary.",
    )
    parser.add_argument(
        "--headed",
        action="store_true",
        help="Run Chromium with visible window instead of headless mode.",
    )
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=None,
        help="Optional directory to save screenshots and JSON report.",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Verify MockRemoteHost + local Chromium CDP harness without needing Wasm dist.",
    )
    parser.add_argument("--portrait", action="store_true", help="Use a narrow 412x880 CSS pixel viewport.")
    args = parser.parse_args()

    if args.artifacts_dir is not None:
        args.artifacts_dir.mkdir(parents=True, exist_ok=True)

    if args.self_test:
        results = run_self_test(chrome_path=args.chrome, headless=not args.headed)
    else:
        if not args.dist_dir.is_dir():
            print(
                f"[ERROR] Production Wasm dist directory not found: {args.dist_dir}\n"
                "Build it first via: .\\gradlew.bat :remote-shared:wasmJsBrowserDistribution\n"
                "Or pass --dist-dir <path> (or --self-test to verify the harness without Wasm).",
                file=sys.stderr,
            )
            return 2
        results = run_production_suite(
            dist_dir=args.dist_dir,
            chrome_path=args.chrome,
            headless=not args.headed,
            artifacts_dir=args.artifacts_dir,
            viewport=(412, 880) if args.portrait else (1280, 900),
        )

    if args.artifacts_dir is not None:
        report_path = args.artifacts_dir / "report.json"
        report_path.write_text(
            json.dumps([dataclasses.asdict(r) for r in results], ensure_ascii=False, indent=2),
            encoding="utf-8",
        )

    passed = sum(1 for r in results if r.passed)
    failed = len(results) - passed
    print(f"\nSummary: {passed}/{len(results)} passed, {failed} failed.")
    return 0 if failed == 0 and passed > 0 else 1


if __name__ == "__main__":
    raise SystemExit(main())
