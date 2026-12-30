#!/usr/bin/env python3
"""Browser regression for the shared target/preparation/push-to and mount-site routes.

The test uses the production Compose Wasm bundle served by the loopback mock Host
and drives a real Chromium page through visible accessibility targets:

1. Claim control on the shared remote workspace.
2. Open the target library, select a catalog target, and verify the Host command.
3. Enter preparation and open the shared push-to page for that target.
4. Measure the main-camera frame on the Host and verify the measured result without
   any mount movement command.
5. Return through push-to -> preparation -> star map, then open Mount control,
   expand the device card and read the Host site through the site/time dialog.
6. Revoke control by taking over the Host from a second controller and verify the
   page drops to read-only and hides site coordinates. Take control back, verify
   coordinates return, then return to the star map without losing the target.

No hardware is contacted; no browser is started by static compile/import checks.
"""

from __future__ import annotations

import argparse
import json
import math
import pathlib
import sys
import time
import urllib.parse
from typing import Any, Dict, List, Optional, Sequence, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from cdp_client import ChromeBrowser, CdpError, PageSession, UiTarget
from mock_host import CONTROL_HEADER, MockHostState, MockRemoteHost, validate_production_dist
from test_mount_manual_move import (
    LABELS_CLAIM,
    LABELS_RELEASE,
    _assert_no_browser_errors,
    _assert_strict_csp_on_responses,
    wait_until,
)

LABELS_TARGET_LIBRARY = ("Target library", "目标库")
M42_ENTRY = ("M42 · Orion Nebula",)
ORION = ("Orion Nebula",)
LABELS_PREPARATION = ("Observing preparation", "观测准备")
LABELS_FIND_WITH_SCOPE = ("Find with scope", "望远镜找星")
LABELS_PUSH_TO_CAPTURE = ("Measure with main camera", "用主镜拍一张定位")
LABELS_BACK = ("Back", "返回")
LABELS_MOUNT_PILL = ("Mount status", "赤道仪 status")
LABELS_EQUIPMENT_TAB = ("Equipment", "器材")
LABELS_MOUNT_CARD = ("Mount", "赤道仪")
LABELS_MOUNT_CONTROL = ("Mount control", "赤道仪控制")
LABELS_DEVICE = ("Device", "设备")
LABELS_SITE_TIME = ("Site and time", "地点与时间")
LABELS_MOUNT_TO_APP = ("Mount → App", "赤道仪 → 应用")
LABELS_TAKEOVER = ("Take over control", "接管控制权")
LABELS_STAR_MAP_TAB = ("Star map", "星图")
SITE_COORDS = ("32.0603°, 118.7969°",)
PUSH_TO_HINT = (
    "Compare the solved position with Orion Nebula. No mount command is sent.",
    "请将解算位置与 Orion Nebula 核对。本页不会发送架台命令。",
)


class NavigationState(MockHostState):
    """Mock Host state with the target selection and one solve result observed by the UI."""

    def __init__(self, control_token: str = "test-control-token",
                 view_token: str = "test-view-token") -> None:
        super().__init__(control_token=control_token, view_token=view_token)
        self.target_name = ""
        self.plate_sequence = 0
        self.plate_status = "IDLE"
        self.target_projections = 0
        self.last_solve = ""
        self.auxiliary_center: Optional[Dict[str, Any]] = None

    def _end_control_locked(self) -> None:
        super()._end_control_locked()
        self.auxiliary_center = None
        self.last_solve = ""
        self.plate_sequence = 0
        self.plate_status = "IDLE"

    def build_state_json(self, grant: Any, credential: Optional[str]) -> Dict[str, Any]:
        with self.lock:
            body = super().build_state_json(grant, credential)
            control = body.get("control") or {}
            if control.get("isController"):
                camera = body.setdefault("camera", {})
                camera["state"] = "Disconnected" if self.auxiliary_revision else "Connected"
                if self.auxiliary_revision:
                    body["protocol"]["capabilities"].append("pointing.auxiliary")
                    body["mount"]["auxiliary"] = {
                        "camera": "Mock finder",
                        "revision": self.auxiliary_revision,
                        "primary": {"eyepiece": True, "handoff": False, "fieldDiameterDeg": 1.5},
                        "secondary": {"eyepiece": False, "handoff": False},
                    }
                    if self.auxiliary_center:
                        body["mount"]["precisionGoto"] = {
                            "phase": "SUCCEEDED",
                            "message": "Mock center finished",
                            "auxiliary": {
                                "id": "mock-task", "name": self.auxiliary_center["name"],
                                "raHours": self.auxiliary_center["raHours"],
                                "decDegrees": self.auxiliary_center["decDegrees"],
                                "frame": self.auxiliary_center["frame"],
                                "eyepiece": self.auxiliary_center["goal"] == "FIELD",
                                "secondaryOnly": self.auxiliary_center["axis"] == "secondary",
                                "handoff": self.auxiliary_center["handoff"], "errorArcmin": 1.75,
                            },
                        }
                capture = body.setdefault("capture", {})
                capture["targetName"] = self.target_name or None
                if self.target_name:
                    self.target_projections += 1
                if self.plate_sequence:
                    body.setdefault("host", {})["plateSolve"] = {
                        "status": self.plate_status,
                        "sequence": self.plate_sequence,
                        "raDeg": 83.82,
                        "decDeg": -5.39,
                        "fovWidthDeg": 3.2,
                        "fovHeightDeg": 2.1,
                        "rotationDeg": 12.5,
                        "elapsedMs": 180,
                        "matchedStars": 42,
                        "rmsResidualDeg": 0.02,
                        "message": None,
                        "hints": {
                            "width": 1920,
                            "height": 1080,
                            "pixelSizeUm": 3.76,
                            "focalLengthMm": 420.0,
                            "binning": 1,
                            "fovHeightDeg": 2.1,
                            "instrumentName": "Mock finder" if self.last_solve.startswith("pointing.auxiliary.")
                            else "Mock Camera IMX585",
                        },
                    }
                    if self.last_solve.startswith("pointing.auxiliary."):
                        solve = body["host"]["plateSolve"]
                        solve["auxiliaryHints"] = solve.pop("hints")
                    if self.last_solve == "pointing.auxiliary.solve":
                        body["host"]["plateSolve"].update({
                            "auxiliaryCamera": "Mock finder",
                            "framing": {
                                "frame": "J2000", "raHours": 5.588, "decDegrees": -5.39,
                                "widthDeg": 3.2, "heightDeg": 2.1, "positionAngleDeg": 12.5,
                            },
                            "primaryEstimate": {
                                "utcMs": 1800000000000, "raDeg": 83.98, "decDeg": -5.48,
                                "uncertaintyDeg": 0.05,
                            },
                        })
                    if self.last_solve == "pointing.auxiliary.push":
                        body["host"]["plateSolve"].update({
                            "auxiliaryCamera": "Mock finder",
                            "pushSample": {
                                "utcMs": 1800000000000, "altDeg": -0.75, "azDeg": 2.25,
                                "separationDeg": 2.26, "uncertaintyDeg": 0.125,
                            },
                        })
        return body

    def handle_command(
        self, grant: Any, credential: Optional[str], payload: Dict[str, Any]
    ) -> Tuple[int, Dict[str, Any], bool]:
        with self.lock:
            cmd_type = str(payload.get("type") or "")
            status, resp, replayed = super().handle_command(grant, credential, payload)
            if status == 200 and resp.get("ok") and not replayed:
                if cmd_type == "capture.target.set":
                    self.target_name = str(payload.get("name") or "")
                elif cmd_type == "mount.auxiliaryCenter.start":
                    self.auxiliary_center = dict(payload)
                elif cmd_type in ("camera.solveCurrent", "pointing.auxiliary.push", "pointing.auxiliary.solve"):
                    self.last_solve = cmd_type
                    self.plate_sequence += 1
                    self.plate_status = "READY"
                    resp["result"] = {
                        "status": self.plate_status,
                        "sequence": self.plate_sequence,
                    }
            return status, resp, replayed

    def star_map_geometry(self, request: Dict[str, Any]) -> Dict[str, Any]:
        operation = request.get("operation")
        if operation is not None:
            if operation != "sensorAngle":
                raise ValueError("unsupported star map operation")
            action = str(request.get("action") or "")
            angle = float(request.get("angleDeg") or request.get("skyPositionAngleDeg") or 0.0)
            first = float(request.get("firstDeg") or 0.0)
            second = float(request.get("secondDeg") or 0.0)
            return {
                "operation": "sensorAngle",
                "action": action,
                "normalizedAngleDeg": angle % 360.0,
                "normalizedSkyPositionAngleDeg": angle % 360.0,
                "targetMechanicalAngleDeg": (angle + first) % 360.0,
                "skyPositionAngleDeg": (angle + float(request.get("deltaDeg") or 0.0)) % 360.0,
                "normalizedSolvedSkyPositionAngleDeg": second % 360.0,
                "angularErrorDeg": (first - second) % 360.0,
                "calibratedOffsetDeg": float(request.get("offsetDeg") or 0.0),
            }
        mode = str(request.get("mode") or "").upper()
        focal = float(request.get("focalLengthMm") or 0.0)
        if focal <= 0.0:
            raise ValueError("invalid focal length")
        if mode == "EYEPIECE":
            eyepiece = request.get("eyepiece") or {}
            eyepiece_fl = float(eyepiece.get("focalLengthMm") or 0.0)
            apparent = float(eyepiece.get("apparentFovDeg") or 0.0)
            if eyepiece_fl <= 0.0 or apparent <= 0.0:
                raise ValueError("invalid eyepiece")
            magnification = focal / eyepiece_fl
            return {
                "mode": "EYEPIECE",
                "circleDeg": apparent / magnification,
                "magnification": magnification,
            }
        if mode == "SENSOR":
            sensor = request.get("sensor") or {}
            pixel_um = float(sensor.get("pixelSizeUm") or 0.0)
            width_px = int(sensor.get("widthPx") or 0)
            height_px = int(sensor.get("heightPx") or 0)
            if pixel_um <= 0.0 or width_px <= 0 or height_px <= 0:
                raise ValueError("invalid sensor")
            sensor_mm = pixel_um / 1000.0
            width_deg = math.degrees(
                2.0 * math.atan((width_px * sensor_mm) / (2.0 * focal))
            )
            height_deg = math.degrees(
                2.0 * math.atan((height_px * sensor_mm) / (2.0 * focal))
            )
            return {
                "mode": "SENSOR",
                "rectWidthDeg": width_deg,
                "rectHeightDeg": height_deg,
            }
        raise ValueError("invalid star map geometry mode")


class NavigationHost(MockRemoteHost):
    def __init__(
        self,
        dist_dir: pathlib.Path,
        *,
        control_token: str = "test-control-token",
        view_token: str = "test-view-token",
        **kwargs: Any,
    ) -> None:
        super().__init__(
            dist_dir,
            control_token=control_token,
            view_token=view_token,
            **kwargs,
        )
        # The already-built handler resolves host_ref.state at request time.
        self.state = NavigationState(control_token=control_token, view_token=view_token)

    def _make_handler(self):
        base = super()._make_handler()
        host = self

        class Handler(base):
            def do_POST(self) -> None:
                path = urllib.parse.urlsplit(self.path).path
                if path != "/api/v1/star-map/fov":
                    super().do_POST()
                    return
                raw = self._read_body(8192)
                if raw is None:
                    return
                grant = host.state.touch_session(self._session_id())
                if grant is None:
                    self._send_json(401, {"ok": False, "message": "unauthorized"})
                    return
                if not self._check_json_content_type():
                    self._send_json(
                        400, {"ok": False, "message": "application/json is required"}
                    )
                    return
                if not self._check_same_origin():
                    self._send_json(
                        403, {"ok": False, "message": "cross-origin star map request rejected"}
                    )
                    return
                if grant.role != "control":
                    self._send_json(403, {"ok": False, "message": "control session required"})
                    return
                control = host.state.observe_control(
                    grant, self.headers.get(CONTROL_HEADER)
                )
                if not control["isController"]:
                    self._send_json(409, {"ok": False, "message": "claim control first"})
                    return
                try:
                    request = json.loads(raw.decode("utf-8"))
                    if not isinstance(request, dict):
                        raise ValueError("invalid star map geometry request")
                    value = host.state.star_map_geometry(request)
                except ValueError as error:
                    self._send_json(400, {"ok": False, "message": str(error)})
                    return
                self._send_json(200, {"ok": True, "value": value})

        return Handler


def find(
    page: PageSession,
    labels: Sequence[str],
    *,
    timeout: float = 12.0,
    exact: bool = True,
    scroll: bool = False,
) -> UiTarget:
    return page.wait_for_target(
        labels,
        timeout=timeout,
        exact=exact,
        scroll_into_view=scroll,
    )


def tap(
    page: PageSession,
    labels: Sequence[str],
    *,
    exact: bool = True,
    scroll: bool = False,
    timeout: float = 12.0,
) -> UiTarget:
    target = find(page, labels, timeout=timeout, exact=exact, scroll=scroll)
    if target.disabled:
        target = wait_until(
            lambda: _enabled(page, labels, exact),
            timeout=5.0,
            description=f"enabled {labels}",
        )
    page.click(target.x, target.y)
    time.sleep(0.25)
    return target


def find_ax_button(
    page: PageSession,
    labels: Sequence[str],
    *,
    timeout: float = 12.0,
) -> UiTarget:
    """Resolve a clickable card/button from the AX tree instead of a large text container."""
    wants = [label.lower() for label in labels if label]

    def lookup() -> Optional[UiTarget]:
        page.ensure_accessibility()
        tree = page.send("Accessibility.getFullAXTree")
        for node in tree.get("nodes") or []:
            if node.get("ignored"):
                continue
            role = str((node.get("role") or {}).get("value") or "")
            name = str((node.get("name") or {}).get("value") or "").strip()
            if role != "button" or not name or not any(want in name.lower() for want in wants):
                continue
            disabled = False
            for prop in node.get("properties") or []:
                if prop.get("name") == "disabled":
                    disabled = (prop.get("value") or {}).get("value") is True
            backend_id = node.get("backendDOMNodeId")
            if not backend_id:
                continue
            try:
                box = page.send("DOM.getBoxModel", {"backendNodeId": backend_id})
            except CdpError:
                continue
            quad = (box.get("model") or {}).get("border") or []
            if len(quad) < 8:
                continue
            xs = quad[0::2]
            ys = quad[1::2]
            left, right = min(xs), max(xs)
            top, bottom = min(ys), max(ys)
            if right - left < 2 or bottom - top < 2:
                continue
            return UiTarget(
                label=name,
                x=left + min(96.0, (right - left) * 0.25),
                y=(top + bottom) / 2.0,
                left=left,
                top=top,
                width=right - left,
                height=bottom - top,
                disabled=disabled,
                source="axtree",
            )
        return None

    return wait_until(
        lookup,
        timeout=timeout,
        description=f"accessible button containing {list(labels)}",
    )


def _enabled(page: PageSession, labels: Sequence[str], exact: bool) -> Optional[UiTarget]:
    hit = page.find_target(labels, exact=exact)
    return hit if hit is not None and not hit.disabled else None


def command_since(
    host: MockRemoteHost,
    since_seq: int,
    command_type: str,
    *,
    timeout: float = 6.0,
) -> Any:
    def matched() -> Any:
        matches = [
            item for item in host.state.snapshot_commands(since_seq=since_seq)
            if item.command_type == command_type
        ]
        return matches[-1] if matches else None

    return wait_until(matched, timeout=timeout, description=f"command {command_type}")


def _star_map_hit(page: PageSession) -> Optional[UiTarget]:
    return (
        page.find_target((*LABELS_TARGET_LIBRARY,), exact=True)
        or page.find_target((*LABELS_PREPARATION,), exact=True)
    )


def ensure_star_map_controls(page: PageSession) -> UiTarget:
    """Wake the shared HUD if its four-second idle timer hid the toolbar."""
    hit = _star_map_hit(page)
    if hit is not None:
        return hit
    # The map's blank-tap callback wakes a hidden HUD without sending a command.
    page.click(640, 450)
    time.sleep(0.35)
    return find(page, (*LABELS_TARGET_LIBRARY, *LABELS_PREPARATION), timeout=15.0, exact=True)


def _open_mount_control(page: PageSession) -> None:
    pill: Optional[UiTarget] = page.find_target(LABELS_MOUNT_PILL, exact=False)
    if pill is None:
        try:
            pill = page.wait_for_target(
                LABELS_MOUNT_PILL, timeout=4.0, exact=False
            )
        except TimeoutError:
            pill = None
    if pill is not None:
        page.click(pill.x, pill.y)
    else:
        tap(page, LABELS_EQUIPMENT_TAB, exact=True)
        entry = find(page, LABELS_MOUNT_CARD, timeout=12.0, exact=False, scroll=True)
        page.click(entry.x, entry.y)
    find(page, LABELS_MOUNT_CONTROL, timeout=15.0, exact=True, scroll=True)
    time.sleep(0.3)


def _expand_device_if_needed(page: PageSession, *, expect_visible: bool) -> None:
    if not expect_visible:
        return
    for _ in range(4):
        if page.find_target(SITE_COORDS, exact=False) is not None:
            return
        time.sleep(0.2)
    row = find(page, LABELS_DEVICE, timeout=10.0, exact=True, scroll=True)
    page.click(row.x, row.y)
    time.sleep(0.25)


def _all_command_types(host: MockRemoteHost) -> List[str]:
    return [item.command_type for item in host.state.snapshot_commands(since_seq=0)]


def check_main_confirmation(page: PageSession, host: NavigationHost, artifacts: pathlib.Path) -> None:
    """Real user gestures only. Verify both the cancellation boundary and Host payload."""
    center = ("Point & center", "指向并居中")
    confirm = ("Start point & center", "开始指向并居中")
    field_names = (
        ("Exposure (s)", "单张曝光（秒）"),
        ("Gain (blank: current setting)", "增益（留空使用当前值）"),
        ("Focal length (mm)", "焦距（毫米）"),
        ("Search radius", "搜索半径"),
    )
    seq = host.state.last_command_seq()
    trigger = tap(page, center, scroll=True)
    find(page, confirm, scroll=True)
    find(page, ("5.0",))
    tap(page, ("Cancel", "取消"))
    time.sleep(0.35)
    assert not host.state.snapshot_commands(since_seq=seq), "Cancel must not dispatch a command"
    page.screenshot(artifacts / "main-cancelled.png")
    # Compose's dismissed AX dialog may linger until the next pointer event.
    trigger = page.find_actionable_target(center, exact=True) or trigger
    page.click(trigger.x, trigger.y)
    find(page, confirm)
    time.sleep(0.4)
    # Compose Wasm does not always merge the visible label into the AX textbox.
    from test_star_map_preferences import _replace_field_text
    for index, (labels, value) in enumerate(zip(field_names, ("3.5", "86", "510", "16"))):
        _replace_field_text(page, labels, value, dialog_title=("Confirm point & center", "确认指向并居中"), ordinal=index)
    page.screenshot(artifacts / "main-edited.png")
    assert not host.state.snapshot_commands(since_seq=seq), "Editing must not move or configure devices"
    tap(page, confirm)
    move = command_since(host, seq, "mount.precisionGoto.start")
    assert move.ok, move
    request = move.payload
    assert request["name"] == "Orion Nebula" and request["frame"] == "J2000", request
    assert math.isclose(request["raHours"], 5.588) and math.isclose(request["decDegrees"], -5.391), request
    assert request["settings"] == {
        "exposureUs": 3_500_000, "gain": 86, "focal": 510, "searchRadius": 16, "blindFallback": True,
    }, request
    assert [x.command_type for x in host.state.snapshot_commands(since_seq=seq)] == ["mount.precisionGoto.start"]
    (artifacts / "main-command.json").write_text(json.dumps(request, indent=2), encoding="utf-8")
    print("PASS main center cancellation and explicit camera settings")


def run(dist_dir: pathlib.Path, artifacts: pathlib.Path, chrome: Optional[str],
        stellarium_dir: Optional[pathlib.Path]) -> None:
    validate_production_dist(dist_dir)
    artifacts.mkdir(parents=True, exist_ok=True)
    host_kwargs: Dict[str, Any] = {}
    if stellarium_dir is not None and stellarium_dir.is_dir():
        host_kwargs["stellarium_dir"] = stellarium_dir

    for main_only in (True, False):
        _run_navigation(dist_dir, artifacts, chrome, host_kwargs, main_only=main_only)


def _run_navigation(dist_dir: pathlib.Path, artifacts: pathlib.Path, chrome: Optional[str],
                    host_kwargs: Dict[str, Any], *, main_only: bool) -> None:
    with NavigationHost(dist_dir, **host_kwargs) as host, ChromeBrowser(
        chrome_path=chrome, headless=True, viewport=(1280, 900)
    ) as browser:
        page = browser.new_page(isolated_context=True)
        try:
            page.navigate(host.control_url, wait_load_s=30.0)
            wait_until(
                lambda: host.state.state_poll_count(role="control") >= 1,
                timeout=10.0,
                description="shared workspace opens the control session",
            )
            tap(page, LABELS_CLAIM, exact=True)
            find(page, LABELS_RELEASE, timeout=15.0, exact=True)
            _assert_strict_csp_on_responses(page, host.base_url)
            # The shared workspace opens on Capture. Enter Star map through its real tab entry.
            tap(page, LABELS_STAR_MAP_TAB, exact=True)
            ensure_star_map_controls(page)

            # 1. Target library selection is a real Host command and survives return.
            seq = host.state.last_command_seq()
            polls_before_target = host.state.state_poll_count(role="control")
            target_projections_before = host.state.target_projections
            tap(page, LABELS_TARGET_LIBRARY, exact=True)
            entry = find_ax_button(page, M42_ENTRY, timeout=12.0)
            page.click(entry.x, entry.y)
            target_cmd = command_since(host, seq, "capture.target.set")
            assert target_cmd.ok and target_cmd.payload.get("name") == "Orion Nebula", target_cmd
            wait_until(
                lambda: host.state.state_poll_count(role="control") > polls_before_target,
                timeout=8.0,
                description="selected target is projected back from the Host",
            )
            wait_until(
                lambda: host.state.target_projections > target_projections_before,
                timeout=8.0,
                description="Host projects Orion Nebula back to the controller",
            )
            # The target library is a same-page route. Its close must restore the
            # star-map HUD in the AX tree so the remaining flow stays accessible.
            ensure_star_map_controls(page)
            find(page, LABELS_PREPARATION, timeout=12.0, exact=True)
            find(page, ORION, timeout=12.0, exact=False, scroll=True)

            if main_only:
                check_main_confirmation(page, host, artifacts)
                _assert_no_browser_errors(page, "main_confirmation")
                return

            # 2. Preparation and push-to use the shared route stack.
            tap(page, LABELS_PREPARATION, exact=True)
            find(page, LABELS_FIND_WITH_SCOPE, timeout=12.0, exact=True, scroll=True)
            tap(page, LABELS_FIND_WITH_SCOPE, exact=True, scroll=True)
            find(page, ORION, timeout=12.0, exact=False)
            solve_button = find(page, LABELS_PUSH_TO_CAPTURE, timeout=12.0, exact=True, scroll=True)
            assert not host.state.snapshot_commands(
                command_types=("mount.goto", "mount.sync", "mount.rate.set")
            ), "opening push-to must not move or configure the mount"
            seq = host.state.last_command_seq()
            page.click(solve_button.x, solve_button.y)
            solve_cmd = command_since(host, seq, "camera.solveCurrent")
            assert solve_cmd.ok, solve_cmd
            find(page, PUSH_TO_HINT, timeout=15.0, exact=False, scroll=True)
            wait_until(
                lambda: not any(
                    item.command_type.startswith("mount.")
                    and item.command_type not in ("mount.readSite",)
                    for item in host.state.snapshot_commands(since_seq=seq)
                ),
                timeout=3.0,
                description="push-to remains measurement-only",
            )

            # 3. Return push-to -> preparation -> star map, then view the Host site.
            tap(page, LABELS_BACK, exact=True)
            find(page, LABELS_FIND_WITH_SCOPE, timeout=12.0, exact=True, scroll=True)
            tap(page, LABELS_BACK, exact=True)
            ensure_star_map_controls(page)
            find(page, ORION, timeout=12.0, exact=False, scroll=True)
            _open_mount_control(page)
            _expand_device_if_needed(page, expect_visible=True)
            find(page, ("Site", "位置"), timeout=10.0, exact=True, scroll=True)
            find(page, SITE_COORDS, timeout=10.0, exact=False, scroll=True)
            tap(page, LABELS_SITE_TIME, exact=True, scroll=True)
            find(page, LABELS_MOUNT_TO_APP, timeout=8.0, exact=True, scroll=True)
            seq = host.state.last_command_seq()
            tap(page, LABELS_MOUNT_TO_APP, exact=True, scroll=True)
            read_site = command_since(host, seq, "mount.readSite")
            assert read_site.ok, read_site
            wait_until(
                lambda: page.find_target(LABELS_MOUNT_TO_APP, exact=True) is None,
                timeout=6.0,
                description="site dialog closes after reading Host site",
            )

            # 4. Host permission change: another controller takes over; old page must
            # drop to read-only and stop rendering private site coordinates.
            lease = host.state.control_lease
            assert lease is not None
            grant = host.state.sessions[lease.session_id]
            status, body = host.state.handle_control(
                grant, "takeover", None, "second-controller"
            )
            assert status == 200 and body["ok"] and body["control"]["epoch"] != lease.epoch, body
            find(page, LABELS_TAKEOVER, timeout=15.0, exact=True, scroll=True)
            # Authority changes rebuild the workspace navigation stack at Capture.
            # Re-enter Mount control through the visible status button before
            # inspecting the private Device card.
            _open_mount_control(page)
            if page.find_target(("Site", "位置"), exact=True) is None:
                tap(page, LABELS_DEVICE, exact=True, scroll=True)
            time.sleep(0.25)
            assert page.find_target(SITE_COORDS, exact=False) is None, \
                "site coordinates must be hidden while control is held elsewhere"

            # Take over again through the visible control button and verify site comes back.
            tap(page, LABELS_TAKEOVER, exact=True, timeout=10.0, scroll=True)
            find(page, LABELS_RELEASE, timeout=12.0, exact=True)
            _open_mount_control(page)
            _expand_device_if_needed(page, expect_visible=True)
            find(page, SITE_COORDS, timeout=12.0, exact=False, scroll=True)

            # 5. Back from mount control -> equipment list -> star map, with target intact.
            tap(page, LABELS_BACK, exact=True, scroll=True)
            wait_until(
                lambda: page.find_target(LABELS_MOUNT_CONTROL, exact=True) is None,
                timeout=8.0,
                description="mount detail closes back to equipment",
            )
            tap(page, LABELS_STAR_MAP_TAB, exact=True)
            ensure_star_map_controls(page)
            find(page, ORION, timeout=12.0, exact=False, scroll=True)

            command_types = _all_command_types(host)
            assert command_types.count("capture.target.set") == 1, command_types
            assert command_types.count("camera.solveCurrent") == 1, command_types
            assert command_types.count("mount.readSite") == 1, command_types
            forbidden = [
                kind for kind in command_types
                if kind.startswith("mount.") and kind != "mount.readSite"
            ]
            assert not forbidden, f"navigation flow issued mount commands: {forbidden}"

            # 6. Upgrade the mock Host in place. No primary camera and no browser sensors.
            # Reopen after the Host has projected the guide camera so the source default is tested.
            host.state.auxiliary_revision = "optical-revision-1"
            polls = host.state.state_poll_count(role="control")
            wait_until(lambda: host.state.state_poll_count(role="control") >= polls + 2,
                       timeout=8.0, description="receive guide-only Host projection")
            tap(page, LABELS_PREPARATION, exact=True)
            tap(page, ("Plate solve", "图像解析"), scroll=True)
            find(page, ("Mock finder",), exact=False, scroll=True)
            seq = host.state.last_command_seq()
            tap(page, ("Capture and solve", "拍摄并解析"), scroll=True)
            auxiliary_solve = command_since(host, seq, "pointing.auxiliary.solve")
            assert auxiliary_solve.ok and auxiliary_solve.payload.get("revision") == "optical-revision-1"
            find(page, ("Estimated telescope axis", "推算主镜轴"), exact=False, scroll=True)
            tap(page, ("Open in star map", "在星图中查看"), scroll=True)
            find(page, ("Guide camera · Mock finder", "导星相机 · Mock finder"), exact=False, scroll=True)
            tap(page, LABELS_BACK, scroll=True)
            tap(page, LABELS_BACK, scroll=True)
            tap(page, LABELS_FIND_WITH_SCOPE, exact=True, scroll=True)
            find(page, ("Mock finder",), scroll=True)
            seq = host.state.last_command_seq()
            tap(page, ("Measure with guide camera", "用导星相机定位"), scroll=True)
            push = command_since(host, seq, "pointing.auxiliary.push")
            assert push.ok and push.payload.get("revision") == "optical-revision-1", push
            find(page, ("2.25°",), exact=False, scroll=True)
            center = ("Point & center", "指向并居中")
            confirm = ("Start point & center", "开始指向并居中")
            center_button = tap(page, center, scroll=True)
            find(page, confirm, scroll=True)
            host.state.auxiliary_revision = "optical-revision-2"
            changed = ("Setup changed.", "条件已变化")
            find(page, changed, exact=False, scroll=True)
            # A real click on the stale confirmation must have no effect.
            withdrawn = find(page, confirm)
            page.click(withdrawn.x, withdrawn.y)
            time.sleep(0.4)
            find(page, changed, exact=False)
            tap(page, ("Cancel", "取消"), scroll=True)
            # Chromium can retain the dismissed Compose dialog's AX subtree until the
            # next gesture. Reuse only the measured trigger, never a confirmation.
            time.sleep(0.4)
            page.screenshot(artifacts / "guide-confirmation-dismissed.png")
            assert not host.state.snapshot_commands(since_seq=seq, command_types=("mount.auxiliaryCenter.start",))
            trigger = page.find_actionable_target(center, exact=True) or center_button
            page.click(trigger.x, trigger.y)
            wait_until(lambda: not page.find_target(changed, exact=False) and _enabled(page, confirm, True),
                       timeout=8.0, description="fresh confirmation after reviewing the updated setup")
            tap(page, confirm, scroll=True)
            move = command_since(host, seq, "mount.auxiliaryCenter.start")
            assert move.ok and move.payload.get("revision") == "optical-revision-2", move
            assert move.payload.get("confirmed") is True and move.payload.get("handoff") is False, move
            assert move.payload.get("axis") == "primary" and move.payload.get("goal") == "FIELD", move
            assert move.payload.get("name") == "Orion Nebula", move
            find(page, ("Mock center finished",), scroll=True)
            commands = [item.command_type for item in host.state.snapshot_commands(since_seq=seq)]
            assert commands == ["pointing.auxiliary.push", "mount.auxiliaryCenter.start"], commands
            _assert_no_browser_errors(page, "shared_navigation")
            print(
                "PASS shared target library, preparation, push-to measurement, "
                "site read, control revocation/reclaim, guide-only push-to, stale and valid confirmations"
            )
        except Exception:
            page.screenshot(artifacts / "shared-navigation-failure.png")
            print("Visible accessibility labels:", page.dump_ax_labels(limit=80))
            raise
        finally:
            page.close()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"),
    )
    parser.add_argument("--chrome")
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=pathlib.Path("build/remote-web-navigation"),
    )
    parser.add_argument(
        "--stellarium-dir",
        type=pathlib.Path,
        default=pathlib.Path("app/src/stellarium/assets/stellarium"),
        help="Optional real Stellarium asset directory for the star-map workspace.",
    )
    args = parser.parse_args()
    run(args.dist_dir, args.artifacts_dir.resolve(), args.chrome, args.stellarium_dir)


if __name__ == "__main__":
    main()
