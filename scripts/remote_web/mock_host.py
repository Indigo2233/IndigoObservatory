#!/usr/bin/env python3
"""Simulated Indigo Observatory Remote Host with strict same-origin CSP.

Mirrors app/src/main/java/com/indigo/mobileobservatory/remote/:
- RemoteHttpServer.kt (routes, Cookie, same-origin check, CSP, idempotency)
- RemoteWebAssets.kt (whitelisted static asset serving, MIME, Cache-Control)
- RemotePublicStatusProjection.kt (viewer/non-controller field projection)
- RemoteObservatoryController.kt (mount state & manual move lease handling)

Zero external dependencies (Python 3.9+ stdlib only). Never touches hardware.
"""

from __future__ import annotations

import argparse
import dataclasses
import datetime
import http.server
import json
import mimetypes
import os
import re
import pathlib
import secrets
import socketserver
import threading
import time
import urllib.parse
from typing import Any, Dict, List, Optional, Tuple

PROTOCOL_VERSION = 2
MIN_CLIENT_PROTOCOL_VERSION = 2
COOKIE_NAME = "indigo_remote"
CONTROL_HEADER = "x-indigo-control"
INSTANCE_HEADER = "x-indigo-instance"

# Chromium net/base/port_util.cc restricted ports (ERR_UNSAFE_PORT).
CHROMIUM_RESTRICTED_PORTS = frozenset({
    1, 7, 9, 11, 13, 15, 17, 19, 20, 21, 22, 23, 25, 37, 42, 43, 53,
    69, 77, 79, 87, 95, 101, 102, 103, 104, 109, 110, 111, 113, 115,
    117, 119, 123, 135, 137, 139, 143, 161, 179, 389, 427, 465, 512,
    513, 514, 515, 526, 530, 531, 532, 540, 548, 554, 556, 563, 587,
    601, 636, 989, 990, 993, 995, 1719, 1720, 1723, 2049, 3659, 4045,
    4190, 5060, 5061, 6000, 6566, 6665, 6666, 6667, 6668, 6669, 6697,
    10080,
})
MOCK_SAFE_PORT_MIN = 20000
MOCK_SAFE_PORT_MAX = 60000

STRICT_CSP = (
    "default-src 'self'; img-src 'self' data: blob:; "
    "style-src 'self' 'unsafe-inline'; "
    "script-src 'self' 'unsafe-inline' 'wasm-unsafe-eval'; "
    "connect-src 'self'; worker-src 'self' blob:; font-src 'self' data:; "
    "frame-ancestors 'self'; base-uri 'self'; form-action 'self'"
)

# Commands exercised by the fixtures that need an acknowledgement but no simulated hardware.
# Keep this list explicit so typos and removed protocol names fail the browser tests.
_ACK_COMMANDS = frozenset("""
camera.roi.set camera.solveCurrent capture.target.set exposure.set gain.set
guide.exposure.setRunning guide.filter.set guide.focalLength.set guide.running.set
guide.star.autoSelect guide.star.select guide.start mount.goto mount.readSite mount.sync
planetTracking.configure plateSolve.file polar.axis polar.cancel polar.captureSolve polar.workflow
sequence.altitude.get sequence.pointing.get solar.history solar.manual.finish solar.manual.hold
solar.manual.prepare solar.manual.record solar.manual.release solar.mountTest
solar.reciprocating.start solar.reconstruct stack.edit
""".split())

_AUXILIARY = ("pointing.auxiliary.solve", "pointing.auxiliary.push", "mount.auxiliaryCenter.start")
_LEGACY_CENTER = "v1/PRIMARY/1/KEEP"


def _valid_center_policy(value: Any) -> bool:
    match = isinstance(value, str) and re.fullmatch(
        r"v1/(PRIMARY|AUX_TO_PRIMARY|AUX_VERIFY_PRIMARY|AUX_ONLY)/(FIELD|[1-9]|[12][0-9]|30)/(KEEP|HANDOFF)",
        value,
    )
    if not match:
        return False
    path, goal, action = match.groups()
    return (path == "AUX_TO_PRIMARY" or goal != "FIELD") and (path != "PRIMARY" or action == "KEEP")


def _in_range(value: Any, low: float, high: float) -> bool:
    return type(value) in (int, float) and low <= value <= high


def _valid_main_center(payload: Dict[str, Any]) -> bool:
    allowed = {"type", "commandId", "name", "raHours", "decDegrees", "frame", "toleranceArcmin", "settings"}
    if not (payload.keys() <= allowed and isinstance(payload.get("name"), str) and 1 <= len(payload["name"]) <= 80
            and payload.get("frame", "JNOW") in ("J2000", "JNOW")
            and _in_range(payload.get("raHours"), 0, 24) and _in_range(payload.get("decDegrees"), -90, 90)
            and _in_range(payload.get("toleranceArcmin"), 1, 30)):
        return False
    if "settings" not in payload:
        return True
    settings = payload["settings"]
    return (isinstance(settings, dict)
            and settings.keys() <= {"exposureUs", "gain", "focal", "searchRadius", "blindFallback"}
            and _in_range(settings.get("exposureUs"), 1, 86_400_000_000)
            and _in_range(settings.get("searchRadius"), 0.1, 180)
            and _in_range(settings.get("gain", 0), -10_000, 10_000)
            and _in_range(settings.get("focal"), 1.4e-45, 1_000_000)
            and isinstance(settings.get("blindFallback"), bool))


def _valid_auxiliary(payload: Dict[str, Any]) -> bool:
    revision = payload.get("revision")
    if not isinstance(revision, str) or not revision.strip() or len(revision) > 96:
        return False
    allowed = {"commandId", "type", "revision"}
    if payload["type"] == "pointing.auxiliary.solve":
        return payload.keys() <= allowed

    allowed.update(("raHours", "decDegrees", "frame", "solarBody"))
    if not (_in_range(payload.get("raHours"), 0, 24) and _in_range(payload.get("decDegrees"), -90, 90)
            and payload.get("frame") in ("J2000", "JNOW")):
        return False
    if "solarBody" in payload and payload["solarBody"] not in (
        "Moon", "Mercury", "Venus", "Mars", "Jupiter", "Saturn", "Uranus", "Neptune", "Pluto"
    ):
        return False
    if payload["type"] == "pointing.auxiliary.push":
        return payload.keys() <= allowed | {"tracking"} and isinstance(payload.get("tracking"), bool)
    allowed.update(("axis", "confirmed", "name", "goal", "toleranceArcmin", "handoff"))
    name, axis = payload.get("name"), payload.get("axis")
    if not (payload.keys() <= allowed and isinstance(name, str) and 1 <= len(name) <= 80
            and axis in ("primary", "secondary") and payload.get("confirmed") is True
            and isinstance(payload.get("handoff"), bool)):
        return False
    if payload.get("goal") == "FIELD":
        return axis == "primary" and "toleranceArcmin" not in payload
    return payload.get("goal") == "PRECISION" and _in_range(payload.get("toleranceArcmin"), 1, 30)


ALL_CAPABILITIES = [
    "session.identity",
    "control.lease",
    "command.idempotent",
    "frame.main",
    "frame.stack",
    "frame.guide",
    "camera.exposure",
    "camera.gain",
    "camera.preview",
    "camera.snapshot",
    "camera.longExposure",
    "camera.binning",
    "camera.roi",
    "camera.pixelFormat",
    "camera.readoutMode",
    "camera.usbBandwidth",
    "camera.environment",
    "camera.cooler",
    "camera.coolingTarget",
    "camera.coolingRamp",
    "camera.autoExposure",
    "camera.awb",
    "camera.recording",
    "preview.stretch",
    "preview.lp750",
    "guide.control",
    "guide.cameraSettings",
    "filterWheel.control",
    "cover.control",
    "rotator.control",
    "powerBox.control",
    "focuser.move",
    "focuser.config",
    "focuser.autofocus",
    "mount.goto",
    "mount.precisionGoto.settings",
    "mount.stop",
    "mount.home",
    "mount.manualLease",
    "mount.tracking",
    "mount.rate",
    "mount.connect",
    "device.discovery",
    "camera.connect",
    "guide.cameraConnect",
    "accessory.connect",
    "sequence.simple",
    "stack.control",
    "solar.scan",
    "solar.reconstruct",
    "polar.solve",
    "plate.solve",
    "files.browse",
    "files.import",
    "files.trash",
]

MIME_TYPES = {
    ".html": "text/html; charset=utf-8",
    ".htm": "text/html; charset=utf-8",
    ".js": "text/javascript; charset=utf-8",
    ".mjs": "text/javascript; charset=utf-8",
    ".css": "text/css; charset=utf-8",
    ".wasm": "application/wasm",
    ".json": "application/json; charset=utf-8",
    ".txt": "text/plain; charset=utf-8",
    ".otf": "font/otf",
    ".ttf": "font/ttf",
    ".woff": "font/woff",
    ".woff2": "font/woff2",
    ".png": "image/png",
    ".webp": "image/webp",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".svg": "image/svg+xml",
    ".ico": "image/x-icon",
    ".gz": "application/gzip",
    ".po": "text/plain; charset=utf-8",
    ".md": "text/plain; charset=utf-8",
    ".utf8": "text/plain; charset=utf-8",
}


def utc_iso(ts: Optional[float] = None) -> str:
    dt = datetime.datetime.fromtimestamp(
        time.time() if ts is None else ts, tz=datetime.timezone.utc
    )
    return dt.isoformat().replace("+00:00", "Z")


def mime_type_for_asset(rel_path: str) -> str:
    ext = pathlib.Path(rel_path).suffix.lower()
    if ext in MIME_TYPES:
        return MIME_TYPES[ext]
    guessed, _ = mimetypes.guess_type(rel_path)
    return guessed or "application/octet-stream"


def cache_control_for_asset(rel_path: str) -> str:
    if rel_path in ("index.html", "indigo-remote.js"):
        return "no-cache"
    if rel_path.startswith("stellarium/") and rel_path.endswith(".html"):
        return "no-cache"
    if rel_path.startswith("stellarium/"):
        return "public, max-age=86400"
    if "/" not in rel_path and rel_path.endswith(".wasm"):
        stem = rel_path[: -len(".wasm")]
        if len(stem) >= 12 and all(c in "0123456789abcdef" for c in stem):
            return "public, max-age=31536000, immutable"
    if rel_path.startswith("composeResources/"):
        return "public, max-age=86400"
    return "no-cache"


@dataclasses.dataclass
class SessionGrant:
    session_id: str
    role: str  # "control" | "view"
    client_kind: str
    created_at: float
    last_seen: float
    client_id: str = dataclasses.field(default_factory=lambda: secrets.token_hex(12))


@dataclasses.dataclass
class ControlLease:
    session_id: str
    instance_id: str
    credential: str
    epoch: int
    expires_at: float


@dataclasses.dataclass
class ManualLease:
    owner_token: str
    direction: str
    started_at_mono: float
    expires_at_mono: float
    renew_count: int = 0


@dataclasses.dataclass
class CommandRecord:
    seq: int
    t_mono: float
    t_rel_ms: float
    session_id: str
    role: str
    epoch: int
    command_id: str
    command_type: str
    payload: Dict[str, Any]
    http_status: int
    ok: bool
    message: str


@dataclasses.dataclass
class ControlRecord:
    seq: int
    t_mono: float
    session_id: str
    role: str
    action: str
    http_status: int
    ok: bool
    epoch: int
    message: str


def build_asset_index(
    dist_dir: pathlib.Path, stellarium_dir: Optional[pathlib.Path] = None
) -> Dict[str, pathlib.Path]:
    dist_root = dist_dir.resolve()
    if not dist_root.is_dir():
        raise FileNotFoundError(f"Wasm distribution directory not found: {dist_root}")
    index: Dict[str, pathlib.Path] = {}
    for file_path in sorted(dist_root.rglob("*")):
        if not file_path.is_file():
            continue
        rel = file_path.relative_to(dist_root).as_posix()
        index[rel] = file_path
    if stellarium_dir and stellarium_dir.is_dir():
        st_root = stellarium_dir.resolve()
        for file_path in sorted(st_root.rglob("*")):
            if not file_path.is_file():
                continue
            rel = "stellarium/" + file_path.relative_to(st_root).as_posix()
            index.setdefault(rel, file_path)
    return index


def validate_production_dist(dist_dir: pathlib.Path) -> Dict[str, Any]:
    """Ensure dist_dir contains a real Compose Wasm production distribution."""
    index = build_asset_index(dist_dir)
    has_index = "index.html" in index
    has_js = "indigo-remote.js" in index
    wasms = sorted(k for k in index if k.endswith(".wasm"))
    if not (has_index and has_js and wasms):
        raise FileNotFoundError(
            f"Incomplete Wasm distribution in {dist_dir}: "
            f"index.html={has_index}, indigo-remote.js={has_js}, wasm_count={len(wasms)}. "
            "Build it with: .\\gradlew :remote-shared:wasmJsBrowserDistribution"
        )
    return {"files": len(index), "wasms": wasms}


def is_chromium_restricted_port(port: int) -> bool:
    return int(port) in CHROMIUM_RESTRICTED_PORTS


def _random_safe_loopback_port() -> int:
    for _ in range(256):
        candidate = MOCK_SAFE_PORT_MIN + secrets.randbelow(
            MOCK_SAFE_PORT_MAX - MOCK_SAFE_PORT_MIN + 1
        )
        if not is_chromium_restricted_port(candidate):
            return candidate
    raise RuntimeError("Unable to choose a Chromium-safe loopback port")


def _bind_loopback_server(
    host: str,
    port: int,
    handler: type,
) -> _ThreadingServer:
    if port != 0:
        if port < 0 or port > 65535:
            raise ValueError(f"Invalid loopback port: {port}")
        if is_chromium_restricted_port(port):
            raise ValueError(
                f"Port {port} is blocked by Chromium (ERR_UNSAFE_PORT); choose another"
            )
        return _ThreadingServer((host, port), handler)

    last_error: Optional[OSError] = None
    for _ in range(64):
        candidate = _random_safe_loopback_port()
        try:
            return _ThreadingServer((host, candidate), handler)
        except OSError as exc:
            last_error = exc
    for _ in range(64):
        try:
            server = _ThreadingServer((host, 0), handler)
        except OSError as exc:
            last_error = exc
            continue
        assigned = int(server.server_address[1])
        if not is_chromium_restricted_port(assigned):
            return server
        server.server_close()
    raise OSError("Unable to bind a Chromium-safe loopback port") from last_error


class MockHostState:
    """Thread-safe simulated Host state, control authority, and command ledger."""

    def __init__(
        self,
        control_token: str = "test-control-token",
        view_token: str = "test-view-token",
        control_lease_seconds: float = 30.0,
    ) -> None:
        self.lock = threading.RLock()
        self.t0 = time.monotonic()
        self.control_token = control_token
        self.view_token = view_token
        self.control_lease_seconds = control_lease_seconds

        self.sessions: Dict[str, SessionGrant] = {}
        self.control_lease: Optional[ControlLease] = None
        self.control_epoch: int = 0
        self.manual_lease: Optional[ManualLease] = None
        self._retired_manual: Dict[Tuple[int, str], None] = {}
        self._watchdog: Optional[threading.Timer] = None
        self.auxiliary_revision = ""
        self.command_ledger: Dict[Tuple[str, str], Tuple[str, Dict[str, Any]]] = {}

        self.command_log: List[CommandRecord] = []
        self.control_log: List[ControlRecord] = []
        self.state_polls: List[Dict[str, Any]] = []
        self._cmd_seq = 0
        self._ctrl_seq = 0

        # Mount & telemetry state (connected, writable, ready for manual jog)
        self.mount_state = "Connected"
        self.mount_access_mode = "READ_WRITE"
        self.mount_slew_rate = "RATE_8X"
        self.mount_tracking_enabled: Optional[bool] = True
        self.mount_tracking_rate: Optional[str] = "SIDEREAL"
        self.mount_ra_hours = 5.5881
        self.mount_dec_degrees = -5.3911
        self.mount_busy = False
        self.mount_motion = "idle"
        self.mount_motion_label = ""
        self.mount_manual_direction: Optional[str] = None
        self.sequence_draft = {
            "phase": "idle", "mode": "simple", "locked": False, "framesDone": 0,
            "revision": 1, "planTitle": "M42", "overviewComplete": True,
            "title": "M42", "raHours": 5.59, "decDegrees": -5.4, "slewBefore": False,
            "guideBefore": True, "ditherEvery": 3,
            "rows": [{"filterName": "L", "exposureSeconds": 4.5, "gain": 20,
                      "offset": 7, "count": 15, "binX": 2, "binY": 2}],
            "targets": [{"name": "M42", "raHours": 5.59, "decDegrees": -5.4}],
        }
        self.stack_state = {
            "phase": "paused", "received": 7, "accepted": 5, "rejected": 1, "dropped": 1,
            "target": "DEEP_SKY", "generation": 3, "targetLocked": False, "hasResult": True,
        }
        self.mount_move_status = ""
        self.status_message = "模拟主机就绪"

        # Test hooks for fault & telemetry-churn injection
        self.telemetry_churn_enabled = False
        self._churn_tick = 0
        self.fail_next_commands: Dict[str, str] = {}
        self.last_public_state_json: Optional[Dict[str, Any]] = None

    def set_telemetry_churn(self, enabled: bool) -> None:
        with self.lock:
            self.telemetry_churn_enabled = enabled
            if not enabled:
                self._churn_tick = 0

    def fail_next_command(self, command_type: str, message: str) -> None:
        with self.lock:
            self.fail_next_commands[command_type] = message

    def active_manual_lease(self) -> Optional[ManualLease]:
        with self.lock:
            self._prune_expired_leases_locked()
            if self.manual_lease is None:
                return None
            return dataclasses.replace(self.manual_lease)

    def clear_logs(self) -> None:
        with self.lock:
            self.command_log.clear()
            self.control_log.clear()
            self.state_polls.clear()

    def snapshot_commands(
        self,
        *,
        since_seq: int = 0,
        command_types: Optional[Tuple[str, ...]] = None,
        role: Optional[str] = None,
    ) -> List[CommandRecord]:
        with self.lock:
            out = []
            for rec in self.command_log:
                if rec.seq <= since_seq:
                    continue
                if command_types is not None and rec.command_type not in command_types:
                    continue
                if role is not None and rec.role != role:
                    continue
                out.append(rec)
            return out

    def last_command_seq(self) -> int:
        with self.lock:
            return self._cmd_seq

    def state_poll_count(self, role: Optional[str] = None) -> int:
        with self.lock:
            if role is None:
                return len(self.state_polls)
            return sum(1 for p in self.state_polls if p["role"] == role)

    def open_session(self, token: Optional[str], client_kind: str) -> Optional[SessionGrant]:
        with self.lock:
            if token == self.control_token:
                role = "control"
            elif token == self.view_token:
                role = "view"
            else:
                return None
            sid = secrets.token_hex(16)
            now = time.time()
            grant = SessionGrant(
                session_id=sid,
                role=role,
                client_kind=client_kind or "web",
                created_at=now,
                last_seen=now,
            )
            self.sessions[sid] = grant
            return grant

    def touch_session(self, sid: Optional[str]) -> Optional[SessionGrant]:
        if not sid:
            return None
        with self.lock:
            grant = self.sessions.get(sid)
            if grant is None:
                return None
            grant.last_seen = time.time()
            return grant

    def _prune_expired_leases_locked(self) -> None:
        now = time.time()
        if self.control_lease is not None and now >= self.control_lease.expires_at:
            self._end_control_locked()
        mono = time.monotonic()
        if self.manual_lease is not None and mono >= self.manual_lease.expires_at_mono:
            self._clear_manual_motion_locked()

    def _end_control_locked(self) -> None:
        self._clear_manual_motion_locked()
        self.control_lease = None
        self.control_epoch += 1
        if self.auxiliary_revision:
            self.auxiliary_revision = secrets.token_hex(16)

    def _retire_owner_locked(self, owner: str) -> None:
        self._retired_manual[(self.control_epoch, owner)] = None
        if len(self._retired_manual) > 128:
            self._retired_manual.pop(next(iter(self._retired_manual)))

    def _arm_watchdog_locked(self) -> None:
        # A stalled browser can stop polling altogether. Expire even without another HTTP request.
        if self._watchdog is not None:
            self._watchdog.cancel()
        if self.manual_lease is None or self.control_lease is None:
            return
        remaining = min(self.manual_lease.expires_at_mono - time.monotonic(),
                        self.control_lease.expires_at - time.time())

        def expire() -> None:
            with self.lock:
                if self._watchdog is not timer:
                    return
                self._prune_expired_leases_locked()
                if self.manual_lease is not None:
                    self._arm_watchdog_locked()

        timer = threading.Timer(max(0, remaining), expire)
        timer.daemon = True
        self._watchdog = timer
        timer.start()

    def _clear_manual_motion_locked(self) -> None:
        if self._watchdog is not None:
            self._watchdog.cancel()
            self._watchdog = None
        if self.manual_lease is not None:
            self._retire_owner_locked(self.manual_lease.owner_token)
        self.manual_lease = None
        self.mount_motion = "idle"
        self.mount_motion_label = ""
        self.mount_manual_direction = None
        self.mount_busy = False
        self.mount_move_status = ""

    def observe_control(
        self, grant: SessionGrant, credential: Optional[str]
    ) -> Dict[str, Any]:
        with self.lock:
            self._prune_expired_leases_locked()
            lease = self.control_lease
            if lease is None:
                return {
                    "held": False,
                    "isController": False,
                    "expiresAt": None,
                    "epoch": self.control_epoch,
                }
            is_ctrl = (
                grant.role == "control"
                and lease.session_id == grant.session_id
                and bool(credential)
                and credential == lease.credential
            )
            return {
                "held": True,
                "isController": is_ctrl,
                "expiresAt": utc_iso(lease.expires_at),
                "epoch": lease.epoch,
            }

    def handle_control(
        self,
        grant: SessionGrant,
        action: str,
        credential: Optional[str],
        instance_id: str,
    ) -> Tuple[int, Dict[str, Any]]:
        with self.lock:
            self._prune_expired_leases_locked()
            now = time.time()
            self._ctrl_seq += 1
            seq = self._ctrl_seq

            def record(status: int, ok: bool, msg: str, ctrl: Dict[str, Any], cred: Optional[str] = None):
                self.control_log.append(
                    ControlRecord(
                        seq=seq,
                        t_mono=time.monotonic(),
                        session_id=grant.session_id,
                        role=grant.role,
                        action=action,
                        http_status=status,
                        ok=ok,
                        epoch=int(ctrl["epoch"]),
                        message=msg,
                    )
                )
                body: Dict[str, Any] = {"ok": ok, "message": msg, "control": ctrl}
                if cred is not None:
                    body["credential"] = cred
                return status, body

            if grant.role != "control":
                ctrl = self.observe_control(grant, credential)
                return record(403, False, "control session required", ctrl)

            if action in ("claim", "takeover"):
                lease = self.control_lease
                if (
                    lease is not None
                    and action != "takeover"
                    and not (
                        lease.session_id == grant.session_id
                        and lease.instance_id == instance_id
                    )
                ):
                    ctrl = self.observe_control(grant, credential)
                    return record(
                        409, False, "another control client currently owns the host", ctrl
                    )
                if lease is not None:
                    self._end_control_locked()
                else:
                    self.control_epoch += 1
                new_cred = secrets.token_hex(16)
                self.control_lease = ControlLease(
                    session_id=grant.session_id,
                    instance_id=instance_id,
                    credential=new_cred,
                    epoch=self.control_epoch,
                    expires_at=now + self.control_lease_seconds,
                )
                ctrl = self.observe_control(grant, new_cred)
                return record(200, True, "control granted", ctrl, new_cred)

            if action == "heartbeat":
                if not credential:
                    ctrl = self.observe_control(grant, credential)
                    return record(409, False, "control credential required", ctrl)
                lease = self.control_lease
                if (
                    lease is None
                    or lease.session_id != grant.session_id
                    or lease.credential != credential
                ):
                    ctrl = self.observe_control(grant, credential)
                    return record(409, False, "control lease is not active", ctrl)
                lease.expires_at = now + self.control_lease_seconds
                ctrl = self.observe_control(grant, credential)
                return record(200, True, "control heartbeat", ctrl)

            if action == "release":
                if not credential:
                    ctrl = self.observe_control(grant, credential)
                    return record(409, False, "control credential required", ctrl)
                lease = self.control_lease
                if (
                    lease is None
                    or lease.session_id != grant.session_id
                    or lease.credential != credential
                ):
                    ctrl = self.observe_control(grant, credential)
                    return record(409, False, "control credential is not active", ctrl)
                self._end_control_locked()
                ctrl = self.observe_control(grant, None)
                return record(200, True, "control released", ctrl)

            ctrl = self.observe_control(grant, credential)
            return record(400, False, "unsupported control action", ctrl)

    def build_state_json(self, grant: SessionGrant, credential: Optional[str]) -> Dict[str, Any]:
        with self.lock:
            self._prune_expired_leases_locked()
            ctrl = self.observe_control(grant, credential)
            active = bool(ctrl["isController"])

            # Mutate live telemetry on poll when churn is active (simulating real mount/camera polls)
            if self.telemetry_churn_enabled:
                self._churn_tick += 1
                self.mount_ra_hours = round(5.5881 + (self._churn_tick % 50) * 0.0007, 5)
                self.mount_dec_degrees = round(-5.3911 + (self._churn_tick % 30) * 0.0005, 5)
                if self.manual_lease is not None:
                    self.mount_busy = (self._churn_tick % 2) == 1
                    direction = self.manual_lease.direction
                    phase = self._churn_tick % 3
                    if phase == 0:
                        self.mount_move_status = ""
                    elif phase == 1:
                        self.mount_move_status = (
                            f"向{direction}点动中 · 续租 {self.manual_lease.renew_count} 次"
                        )
                    else:
                        self.mount_move_status = (
                            f"正在持续向 {direction} 方向点动 · 帧 #{self._churn_tick} "
                            f"RA {self.mount_ra_hours:.4f}h Dec {self.mount_dec_degrees:.4f}°"
                        )
                    self.mount_motion_label = f"手动 {direction} #{self._churn_tick}"
                    self.status_message = f"状态刷新 #{self._churn_tick}"

            self.state_polls.append(
                {
                    "t_mono": time.monotonic(),
                    "session_id": grant.session_id,
                    "role": grant.role,
                    "is_controller": active,
                    "epoch": ctrl["epoch"],
                    "motion": self.mount_motion,
                    "busy": self.mount_busy,
                }
            )

            full_mount = {
                "state": self.mount_state,
                "motion": self.mount_motion,
                "motionLabel": self.mount_motion_label,
                "manualDirection": self.mount_manual_direction,
                "moveStatus": self.mount_move_status,
                "showsGlobalStop": self.telemetry_churn_enabled and self.mount_busy,
                "connectionMessage": "已连接模拟赤道仪（Mock OnStep）",
                "detectedInfo": "Mock OnStep v4.24 (No Hardware)",
                "focusPosition": 12000,
                "focusMoving": False,
                "trackingEnabled": self.mount_tracking_enabled,
                "trackingRate": self.mount_tracking_rate,
                "slewRate": self.mount_slew_rate,
                "busy": self.mount_busy,
                "host": "127.0.0.1",
                "port": "9999",
                "transport": "TCP",
                "protocol": "ONSTEP",
                "accessMode": self.mount_access_mode,
                "synScanHost": "",
                "synScanPort": "",
                "skyWatcherMode": "AUTO",
                "usbDeviceId": None,
                "baudRate": "9600",
                "bluetoothAddress": "",
                "timeEpochMillis": int(time.time() * 1000),
                "usbDevices": [],
                "bluetoothDevices": [],
                "canSolarSweep": False,
                "raHours": self.mount_ra_hours,
                "decDegrees": self.mount_dec_degrees,
                "site": {"latitudeDeg": 32.0603, "longitudeDeg": 118.7969},
                "precisionGoto": {
                    "phase": "IDLE",
                    "targetName": "",
                    "iteration": 0,
                    "maxIterations": 3,
                    "errorArcmin": None,
                    "solvedRaHours": None,
                    "solvedDecDeg": None,
                    "message": "",
                },
                "capabilities": {
                    "readCoordinates": True,
                    "goto": True,
                    "sync": True,
                    "tracking": True,
                    "manualMove": True,
                    "axisReading": "NONE",
                    "observesReleasedClutch": False,
                    "home": True,
                    "setHome": True,
                    "readSite": True,
                    "writeSite": True,
                    "readTime": True,
                    "writeTime": True,
                    "siteUsesLocalConfiguration": False,
                },
            }

            full_camera = {
                "state": "Streaming",
                "name": "Mock Camera IMX585",
                "serialNumber": "MOCK-0001",
                "sensorName": "IMX585",
                "exposureUs": 100000.0,
                "exposureMinUs": 32.0,
                "exposureMaxUs": 60000000.0,
                "gain": 120.0,
                "gainLabel": "Gain",
                "gainUnit": "",
                "offset": 10.0,
                "offsetMin": 0.0,
                "offsetMax": 100.0,
                "offsetLabel": "Offset",
                "binning": 1,
                "pixelFormat": "RAW8",
                "supportedPixelFormats": ["RAW8", "RGB24"],
                "readoutMode": "NORMAL",
                "supportedReadoutModes": ["NORMAL"],
                "imagingWidth": 1920,
                "imagingHeight": 1080,
                "roi": {"x": 0, "y": 0, "width": 1920, "height": 1080},
                "supportsHostRoi": False,
                "previewPaused": False,
                "fps": 12.0 + (self._churn_tick % 5) * 0.3,
                "autoStretch": True,
                "lp750Enabled": False,
                "longExposureEnabled": False,
                "coolerOn": False,
                "targetTempTenths": -100,
                "sensorTemperatureC": 18.5,
                "coolingPowerPct": 0.0,
                "rampStatus": "",
                "coolingInfo": {"hasTec": False},
                "simulated": True,
            }

            protocol = {
                "version": PROTOCOL_VERSION,
                "minimumClientVersion": MIN_CLIENT_PROTOCOL_VERSION,
                "capabilities": list(ALL_CAPABILITIES),
            }
            client = {
                "id": grant.client_id,
                "kind": grant.client_kind,
            }

            if active:
                return {
                    "ok": True,
                    "serverTime": utc_iso(),
                    "role": grant.role,
                    "protocol": protocol,
                    "client": client,
                    "control": ctrl,
                    "statusMessage": self.status_message,
                    "host": {
                        "phase": "running",
                        "clients": len(self.sessions),
                        "useHotspot": False,
                        "hotspotSsid": None,
                        "addresses": ["127.0.0.1"],
                        "message": None,
                        "virtualObservation": False,
                        "solarScan": {"phase": "IDLE"},
                        "polarSolve": {"status": "IDLE"},
                        "plateSolve": {"status": "IDLE"},
                    },
                    "power": {
                        "batteryPercent": 92 - (self._churn_tick % 3),
                        "externalPower": True,
                        "batteryOptimized": False,
                        "thermalStatus": 0,
                        "imageFps": 12.0,
                    },
                    "camera": full_camera,
                    "mount": full_mount,
                    "focuser": {
                        "connected": False,
                        "position": 0,
                        "moving": False,
                        "temperatureC": None,
                    },
                    "guide": {
                        "connected": False,
                        "running": False,
                        "calibrating": False,
                        "locked": False,
                        "exposing": False,
                        "status": "",
                    },
                    "sequence": dict(self.sequence_draft),
                    "stack": dict(self.stack_state),
                    "accessories": {
                        "filterWheel": {"connected": False},
                        "cover": {"connected": False},
                        "rotator": {"connected": False},
                        "powerBox": {"connected": False},
                    },
                    "capture": {"captureFormat": "JPG", "recordFormat": "MP4"},
                    "recording": {"active": False, "finalizing": False, "format": "MP4", "durationMs": 0},
                    "frames": {"main": 0, "stack": 0, "guide": 0, "preferred": "main"},
                    "solveCapture": {"sequence": 0, "status": "IDLE", "message": None},
                    "devices": {},
                }

            # Exact public projection matching RemotePublicStatusProjection.kt
            public_mount = {
                k: full_mount[k]
                for k in (
                    "state",
                    "motion",
                    "motionLabel",
                    "trackingEnabled",
                    "trackingRate",
                    "slewRate",
                    "busy",
                    "raHours",
                    "decDegrees",
                    "focusPosition",
                    "focusMoving",
                )
            }
            public_camera = {
                k: full_camera[k]
                for k in (
                    "state",
                    "name",
                    "exposureUs",
                    "gain",
                    "gainLabel",
                    "gainUnit",
                    "offset",
                    "offsetLabel",
                    "binning",
                    "imagingWidth",
                    "imagingHeight",
                    "previewPaused",
                    "fps",
                    "autoStretch",
                    "lp750Enabled",
                    "longExposureEnabled",
                    "coolerOn",
                    "targetTempTenths",
                    "sensorTemperatureC",
                    "coolingPowerPct",
                    "coolingInfo",
                    "simulated",
                )
            }
            public_body = {
                "ok": True,
                "serverTime": utc_iso(),
                "role": grant.role,
                "protocol": protocol,
                "client": client,
                "control": ctrl,
                "host": {
                    "phase": "running",
                    "clients": len(self.sessions),
                    "useHotspot": False,
                    "virtualObservation": False,
                },
                "power": {
                    "batteryPercent": 92,
                    "externalPower": True,
                    "thermalStatus": 0,
                    "imageFps": 12.0,
                },
                "camera": public_camera,
                "mount": public_mount,
                "focuser": {"connected": False, "position": 0, "moving": False},
                "guide": {
                    "connected": False,
                    "running": False,
                    "calibrating": False,
                    "locked": False,
                    "exposing": False,
                    "status": "",
                },
                "sequence": {"phase": "idle", "framesDone": 0},
                "stack": {"phase": "idle", "received": 0, "accepted": 0, "rejected": 0, "dropped": 0},
                "capture": {"captureFormat": "JPG", "recordFormat": "MP4"},
                "recording": {"active": False, "finalizing": False, "format": "MP4", "durationMs": 0},
                "frames": {"main": 0, "stack": 0, "guide": 0, "preferred": "main"},
                "accessories": {
                    "filterWheel": {"connected": False},
                    "cover": {"connected": False},
                    "rotator": {"connected": False},
                    "powerBox": {"connected": False},
                },
                "devices": {},
            }
            # A pre-claim or revoked controller also sees a public projection and keeps polling.
            if grant.role == "view":
                self.last_public_state_json = public_body
            return public_body

    def handle_command(
        self,
        grant: SessionGrant,
        credential: Optional[str],
        payload: Dict[str, Any],
    ) -> Tuple[int, Dict[str, Any], bool]:
        with self.lock:
            self._prune_expired_leases_locked()
            ctrl = self.observe_control(grant, credential)
            cmd_id = str(payload.get("commandId") or "")
            cmd_type = str(payload.get("type") or "")
            now_mono = time.monotonic()

            def log_and_return(
                status: int, ok: bool, message: str, replayed: bool = False
            ) -> Tuple[int, Dict[str, Any], bool]:
                self._cmd_seq += 1
                self.command_log.append(
                    CommandRecord(
                        seq=self._cmd_seq,
                        t_mono=now_mono,
                        t_rel_ms=round((now_mono - self.t0) * 1000.0, 1),
                        session_id=grant.session_id,
                        role=grant.role,
                        epoch=int(ctrl["epoch"]),
                        command_id=cmd_id,
                        command_type=cmd_type,
                        payload=dict(payload),
                        http_status=status,
                        ok=ok,
                        message=message,
                    )
                )
                resp = {"ok": ok, "message": message}
                if cmd_id:
                    resp["commandId"] = cmd_id
                return status, resp, replayed

            if grant.role != "control":
                return log_and_return(403, False, "control session required")
            if not ctrl["isController"]:
                msg = (
                    "another control client currently owns the host"
                    if ctrl["held"]
                    else "claim control after opening a control link"
                )
                return log_and_return(409, False, msg)
            if not isinstance(payload.get("commandId"), str) or not re.fullmatch(r"[A-Za-z0-9._:-]{8,96}", cmd_id):
                return log_and_return(400, False, "invalid commandId")

            if cmd_type in _AUXILIARY and not _valid_auxiliary(payload):
                return log_and_return(400, False, "invalid auxiliary command")

            # Idempotency scoped by (sessionId:epoch, commandId)
            scope = f"{grant.session_id}:{ctrl['epoch']}"
            canonical = json.dumps(
                {k: v for k, v in payload.items() if k != "commandId"},
                sort_keys=True,
                separators=(",", ":"),
            )
            ledger_key = (scope, cmd_id)
            if ledger_key in self.command_ledger:
                prev_fp, prev_resp = self.command_ledger[ledger_key]
                if prev_fp != canonical:
                    return log_and_return(
                        409, False, "commandId was already used for a different request"
                    )
                return 200, prev_resp, True

            def reject(reason: str) -> Tuple[int, Dict[str, Any], bool]:
                # A valid command rejected by the device is still an idempotent HTTP 200.
                status, resp, replayed = log_and_return(200, False, reason)
                self.command_ledger[ledger_key] = (canonical, resp)
                return status, resp, replayed

            if cmd_type in self.fail_next_commands:
                return reject(self.fail_next_commands.pop(cmd_type))

            ok = True
            message = "ok"

            if cmd_type in ("sequence.configure", "sequence.configure.center", "sequence.document.set",
                            "sequence.document.get", "sequence.start"):
                draft = self.sequence_draft
                expected = payload.get("expectedRevision")
                if type(expected) is not int or expected < 1:
                    return reject("sequence_revision_required")
                if expected != draft["revision"]:
                    return reject("sequence_changed")
                if cmd_type != "sequence.document.get":
                    if draft["locked"] or draft["phase"] != "idle":
                        return reject("sequence is running or locked")
                    if cmd_type in ("sequence.document.set", "sequence.start"):
                        if draft.get("requiresCenterReview") and payload.get("centerPolicyReviewed") is not True:
                            return reject("sequence_review_required")

            if cmd_type in ("mount.manual.start", "mount.manual.renew", "mount.manual.stop"):
                owner_token = payload.get("ownerToken")
                if not isinstance(owner_token, str) or not 8 <= len(owner_token) <= 80:
                    return log_and_return(400, False, "invalid manual owner")
                duration_ms = payload.get("durationMs")
                if cmd_type != "mount.manual.stop" and (type(duration_ms) is not int or not 100 <= duration_ms <= 1500):
                    return log_and_return(400, False, "invalid manual duration")

            if cmd_type == "mount.manual.start":
                direction = str(payload.get("direction") or "").upper()
                if direction not in ("NORTH", "SOUTH", "EAST", "WEST"):
                    return log_and_return(400, False, "invalid manual start parameters")
                if (self.control_epoch, owner_token) in self._retired_manual:
                    return reject("mount hold already ended")
                if self.manual_lease is not None or self.mount_access_mode == "READ_ONLY":
                    return reject("mount is busy or read-only")
                self.manual_lease = ManualLease(
                    owner_token=owner_token,
                    direction=direction,
                    started_at_mono=now_mono,
                    expires_at_mono=now_mono + duration_ms / 1000.0,
                    renew_count=0,
                )
                self._arm_watchdog_locked()
                self.mount_motion = "manual"
                self.mount_manual_direction = direction
                self.mount_motion_label = f"手动移动 {direction}"
                self.mount_move_status = f"向 {direction} 移动中"
                self.mount_busy = True
                message = f"manual start {direction}"

            elif cmd_type == "mount.manual.renew":
                lease = self.manual_lease
                if lease is None or lease.owner_token != owner_token:
                    ok = False
                    message = "manual move lease is not active"
                else:
                    lease.renew_count += 1
                    lease.expires_at_mono = now_mono + duration_ms / 1000.0
                    self._arm_watchdog_locked()
                    self.mount_ra_hours = round(self.mount_ra_hours + 0.0004, 5)
                    self.mount_dec_degrees = round(self.mount_dec_degrees + 0.0003, 5)
                    self.mount_motion = "manual"
                    self.mount_manual_direction = lease.direction
                    self.mount_move_status = (
                        f"向 {lease.direction} 移动中 · 续租 #{lease.renew_count}"
                    )
                    message = f"manual renew #{lease.renew_count}"

            elif cmd_type == "mount.manual.stop":
                self._retire_owner_locked(owner_token)
                lease = self.manual_lease
                if lease is not None and lease.owner_token == owner_token:
                    self._clear_manual_motion_locked()
                message = "manual stop"

            elif cmd_type == "mount.precisionGoto.start":
                if not _valid_main_center(payload):
                    return log_and_return(400, False, "invalid main center command")
                if self.manual_lease is not None or self.mount_access_mode == "READ_ONLY":
                    return reject("mount is busy or read-only")

            elif cmd_type in _AUXILIARY:
                if payload["revision"] != self.auxiliary_revision:
                    return reject("pointing configuration changed")
                if cmd_type == "mount.auxiliaryCenter.start":
                    # Both mock offers are idle. A stale request may not authorize a different handoff.
                    if payload["handoff"] or self.manual_lease is not None or self.mount_access_mode == "READ_ONLY":
                        return reject("centering offer changed")
                    self.auxiliary_revision = secrets.token_hex(16)

            elif cmd_type in {"sequence.document.get", "sequence.document.set", "sequence.template.load"}:
                revision = self.sequence_draft["revision"]
                if cmd_type == "sequence.template.load":
                    if payload.get("kind") != "set" or payload.get("name") not in self.sequence_draft.get("setTemplates", []):
                        return log_and_return(400, False, "unknown sequence set")
                    result = {"json": self.sequence_set}
                elif cmd_type == "sequence.document.get":
                    result = {"revision": revision, "json": self.sequence_tree}
                else:
                    if not isinstance(payload.get("json"), str):
                        return log_and_return(400, False, "invalid sequence document")
                    self.sequence_tree = payload["json"]
                    self.sequence_draft["revision"] = revision + 1
                    result = {"revision": revision + 1}
                status, resp, replayed = log_and_return(200, True, "ok")
                resp["result"] = result
                self.command_ledger[ledger_key] = (canonical, resp)
                return status, resp, replayed

            elif cmd_type in ("sequence.configure", "sequence.configure.center"):
                policy = payload.get("centerPolicy", _LEGACY_CENTER)
                explicit = policy != _LEGACY_CENTER
                if not _valid_center_policy(policy) or explicit != (cmd_type == "sequence.configure.center"):
                    return log_and_return(400, False, "invalid sequence center policy")
                if draft["mode"] != "simple":
                    return reject("not a simple sequence")
                if draft.get("requiresCenterReview") and "centerPolicy" not in payload:
                    return reject("sequence_review_required")
                rows = payload.get("rows")
                center = payload.get("centerBefore") is True
                if not isinstance(rows, list) or payload.get("fullDraft") is not True or not (rows or center):
                    return reject("sequence_rows_required")
                if not rows and {"exposureSeconds", "count", "gain"} & payload.keys():
                    return log_and_return(400, False, "unexpected center-only exposure")
                if center and payload.get("rotateBefore") and not policy.startswith("v1/PRIMARY/"):
                    return reject("sequence_center_invalid")
                draft.update({key: payload[key] for key in (
                    "title", "raHours", "decDegrees", "rows", "targets", "positionAngleDeg", "coolToC",
                    "slewBefore", "centerBefore", "guideBefore", "autofocusBefore", "rotateBefore",
                    "ditherEvery", "ditherPixels", "altitudeEndDeg", "endStopGuide", "endWarm",
                    "endStopTracking", "endGoHome", "endCloseCover", "respectSiteHorizon",
                ) if key in payload})
                draft.update(revision=draft["revision"] + 1, requiresCenterReview=explicit, centerPolicy=policy)
                message = "sequence saved"

            elif cmd_type == "sequence.start":
                if not draft.get("overviewComplete"):
                    return reject("sequence_review_required")
                draft["phase"] = "running"

            elif cmd_type == "stack.target.set":
                if self.stack_state["hasResult"] and payload.get("resetConfirmed") is not True:
                    return log_and_return(409, False, "discard confirmation required")
                self.stack_state.update(
                    phase="empty", hasResult=False, target=payload["target"],
                    generation=self.stack_state["generation"] + 1,
                    received=0, accepted=0, rejected=0, dropped=0,
                )
                message = "stack target changed"

            elif cmd_type == "mount.stop":
                self._clear_manual_motion_locked()
                message = "mount stopped"

            elif cmd_type == "mount.rate.set":
                rate = str(payload.get("rate") or "").upper()
                if rate:
                    self.mount_slew_rate = rate
                message = f"rate set {self.mount_slew_rate}"

            elif cmd_type == "mount.trackingRate.set":
                rate = str(payload.get("rate") or "").upper()
                if rate == "OFF":
                    self.mount_tracking_enabled = False
                    self.mount_tracking_rate = "OFF"
                else:
                    self.mount_tracking_enabled = True
                    self.mount_tracking_rate = rate or "SIDEREAL"
                message = f"tracking rate {rate}"

            elif cmd_type == "mount.accessMode.set":
                mode = str(payload.get("mode") or "").upper()
                if mode in ("READ_ONLY", "READ_WRITE"):
                    self.mount_access_mode = mode
                    if mode == "READ_ONLY":
                        self._clear_manual_motion_locked()
                message = f"access mode {self.mount_access_mode}"

            elif cmd_type in _ACK_COMMANDS:
                message = f"accepted {cmd_type}"
            else:
                return log_and_return(400, False, "unsupported command")

            status, resp, replayed = log_and_return(200, ok, message)
            self.command_ledger[ledger_key] = (canonical, resp)
            return status, resp, replayed


class _ThreadingServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


class MockRemoteHost:
    """HTTP server wrapping MockHostState + strict CSP + whitelisted static Wasm assets."""

    def __init__(
        self,
        dist_dir: pathlib.Path,
        *,
        stellarium_dir: Optional[pathlib.Path] = None,
        host: str = "127.0.0.1",
        port: int = 0,
        control_token: str = "test-control-token",
        view_token: str = "test-view-token",
    ) -> None:
        self.dist_dir = pathlib.Path(dist_dir).resolve()
        self.assets = build_asset_index(self.dist_dir, stellarium_dir)
        self.state = MockHostState(
            control_token=control_token,
            view_token=view_token,
        )
        self.host = host
        self._server = _bind_loopback_server(host, port, self._make_handler())
        self.port = int(self._server.server_address[1])
        self._thread: Optional[threading.Thread] = None

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"

    @property
    def control_url(self) -> str:
        return f"{self.base_url}/session?token={self.state.control_token}"

    @property
    def view_url(self) -> str:
        return f"{self.base_url}/session?token={self.state.view_token}"

    def start(self) -> "MockRemoteHost":
        if self._thread is not None:
            return self
        self._thread = threading.Thread(
            target=self._server.serve_forever,
            kwargs={"poll_interval": 0.1},
            name="MockRemoteHost",
            daemon=True,
        )
        self._thread.start()
        return self

    def stop(self) -> None:
        self._server.shutdown()
        self._server.server_close()
        with self.state.lock:
            self.state._clear_manual_motion_locked()
        if self._thread is not None:
            self._thread.join(timeout=3.0)
            self._thread = None

    def __enter__(self) -> "MockRemoteHost":
        return self.start()

    def __exit__(self, *args: Any) -> None:
        self.stop()

    def _make_handler(self):
        host_ref = self

        class Handler(http.server.BaseHTTPRequestHandler):
            protocol_version = "HTTP/1.1"

            def log_message(self, fmt: str, *args: Any) -> None:
                # Silence default stderr spam; tests inspect structured logs directly.
                pass

            def _send_security_headers(self) -> None:
                self.send_header("X-Content-Type-Options", "nosniff")
                self.send_header("X-Frame-Options", "SAMEORIGIN")
                self.send_header("Referrer-Policy", "no-referrer")
                self.send_header("Content-Security-Policy", STRICT_CSP)

            def _send_bytes(
                self,
                status: int,
                content_type: str,
                body: bytes,
                *,
                extra_headers: Optional[Dict[str, str]] = None,
                no_store: bool = False,
                cache_control: Optional[str] = None,
            ) -> None:
                self.send_response(status)
                self.send_header("Content-Type", content_type)
                self.send_header("Content-Length", str(len(body)))
                if no_store:
                    self.send_header("Cache-Control", "no-store")
                elif cache_control:
                    self.send_header("Cache-Control", cache_control)
                if extra_headers:
                    for k, v in extra_headers.items():
                        self.send_header(k, v)
                self._send_security_headers()
                self.end_headers()
                if body:
                    self.wfile.write(body)

            def _send_json(
                self,
                status: int,
                obj: Dict[str, Any],
                *,
                extra_headers: Optional[Dict[str, str]] = None,
            ) -> None:
                raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
                self._send_bytes(
                    status,
                    "application/json; charset=utf-8",
                    raw,
                    extra_headers=extra_headers,
                    no_store=True,
                )

            def _session_id(self) -> Optional[str]:
                cookie = self.headers.get("Cookie", "")
                for part in cookie.split(";"):
                    item = part.strip()
                    if item.startswith(f"{COOKIE_NAME}="):
                        val = item.split("=", 1)[1].strip()
                        if val:
                            return val
                return None

            def _check_same_origin(self) -> bool:
                origin = self.headers.get("Origin")
                if not origin:
                    return True
                req_host = self.headers.get("Host")
                if not req_host:
                    return False
                return origin.lower() == f"http://{req_host}".lower()

            def _check_json_content_type(self) -> bool:
                ctype = self.headers.get("Content-Type", "")
                return ctype.split(";", 1)[0].strip().lower() == "application/json"

            def parse_request(self) -> bool:
                if not super().parse_request():
                    return False
                lengths = self.headers.get_all("Content-Length", [])
                value = lengths[0] if lengths else "0"
                if ("Transfer-Encoding" in self.headers or len(lengths) > 1
                        or not re.fullmatch(r"[0-9]{1,18}", value)
                        or (self.command == "GET" and int(value) != 0)):
                    self.close_connection = True
                    self._send_json(400, {"ok": False, "message": "invalid request body"})
                    return False
                return True

            def _read_body(self, max_chars: int = 512 * 1024) -> Optional[bytes]:
                length = int(self.headers.get("Content-Length", "0"))
                if length <= max_chars * 3:
                    raw = self.rfile.read(length)
                    try:
                        if len(raw) == length and len(raw.decode("utf-8")) <= max_chars:
                            return raw
                    except UnicodeDecodeError:
                        pass
                self.close_connection = True
                self._send_json(400, {"ok": False, "message": "invalid or oversized JSON"})
                return None

            def _serve_asset(self, rel_path: str) -> None:
                cleaned = rel_path.lstrip("/")
                if not cleaned or "\\" in cleaned or ".." in cleaned or "\x00" in cleaned:
                    self._send_bytes(404, "text/plain; charset=utf-8", b"not found")
                    return
                asset_path = host_ref.assets.get(cleaned)
                if asset_path is None or not asset_path.is_file():
                    self._send_bytes(404, "text/plain; charset=utf-8", b"not found")
                    return
                data = asset_path.read_bytes()
                self._send_bytes(
                    200,
                    mime_type_for_asset(cleaned),
                    data,
                    cache_control=cache_control_for_asset(cleaned),
                )

            def do_GET(self) -> None:
                parsed = urllib.parse.urlsplit(self.path)
                uri = parsed.path
                query = urllib.parse.parse_qs(parsed.query)

                if uri == "/healthz":
                    self._send_bytes(200, "text/plain; charset=utf-8", b"ok")
                    return

                if uri == "/session":
                    token = (query.get("token") or [None])[0]
                    client_kind = (query.get("client") or ["web"])[0]
                    grant = host_ref.state.open_session(token, client_kind)
                    if grant is None:
                        self._send_json(
                            401,
                            {
                                "ok": False,
                                "message": "open the control or viewer link from the host QR code",
                            },
                        )
                        return
                    self._send_bytes(
                        302,
                        "text/plain; charset=utf-8",
                        b"",
                        extra_headers={
                            "Location": "/",
                            "Set-Cookie": (
                                f"{COOKIE_NAME}={grant.session_id}; "
                                "Path=/; HttpOnly; SameSite=Strict"
                            ),
                            "X-Indigo-Protocol": str(PROTOCOL_VERSION),
                        },
                    )
                    return

                if uri == "/":
                    self._serve_asset("index.html")
                    return

                if uri == "/api/v1/state":
                    grant = host_ref.state.touch_session(self._session_id())
                    if grant is None:
                        self._send_json(
                            401,
                            {
                                "ok": False,
                                "message": "open the control or viewer link from the host QR code",
                            },
                        )
                        return
                    cred = self.headers.get(CONTROL_HEADER)
                    body = host_ref.state.build_state_json(grant, cred)
                    self._send_json(200, body)
                    return

                if uri.startswith("/api/v1/frame/"):
                    grant = host_ref.state.touch_session(self._session_id())
                    if grant is None:
                        self._send_json(401, {"ok": False, "message": "unauthorized"})
                        return
                    kind = uri[len("/api/v1/frame/") :]
                    if kind.endswith(".jpg"):
                        kind = kind[: -len(".jpg")]
                    if kind not in ("main", "stack", "guide"):
                        self._send_bytes(404, "text/plain; charset=utf-8", b"frame unavailable")
                        return
                    if kind == "guide":
                        ctrl = host_ref.state.observe_control(
                            grant, self.headers.get(CONTROL_HEADER)
                        )
                        if not ctrl["isController"]:
                            self._send_json(
                                403,
                                {"ok": False, "message": "guide frame requires active host control"},
                            )
                            return
                    self._send_bytes(204, "text/plain; charset=utf-8", b"")
                    return

                if uri == "/api/v1/files":
                    grant = host_ref.state.touch_session(self._session_id())
                    if grant is None:
                        self._send_json(401, {"ok": False, "message": "unauthorized"})
                        return
                    if grant.role != "control":
                        self._send_json(403, {"ok": False, "message": "control session required"})
                        return
                    ctrl = host_ref.state.observe_control(grant, self.headers.get(CONTROL_HEADER))
                    if not ctrl["isController"]:
                        self._send_json(409, {"ok": False, "message": "claim control first"})
                        return
                    self._send_json(
                        200, {"ok": True, "total": 0, "offset": 0, "limit": 100, "files": []}
                    )
                    return

                self._serve_asset(uri.lstrip("/"))

            def do_POST(self) -> None:
                parsed = urllib.parse.urlsplit(self.path)
                uri = parsed.path

                if uri == "/api/v1/control":
                    raw = self._read_body(4096)
                    if raw is None:
                        return
                    grant = host_ref.state.touch_session(self._session_id())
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
                            403, {"ok": False, "message": "cross-origin control request rejected"}
                        )
                        return
                    try:
                        req = json.loads(raw.decode("utf-8"))
                        if not isinstance(req, dict):
                            raise ValueError("not an object")
                    except Exception:
                        self._send_json(400, {"ok": False, "message": "invalid control request"})
                        return
                    action = str(req.get("action") or "").strip().lower()
                    cred = self.headers.get(CONTROL_HEADER)
                    instance_id = (self.headers.get(INSTANCE_HEADER) or "default").strip()
                    status, resp = host_ref.state.handle_control(grant, action, cred, instance_id)
                    self._send_json(status, resp)
                    return

                if uri == "/api/v1/command":
                    raw = self._read_body()
                    if raw is None:
                        return
                    grant = host_ref.state.touch_session(self._session_id())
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
                            403, {"ok": False, "message": "cross-origin command rejected"}
                        )
                        return
                    try:
                        payload = json.loads(raw.decode("utf-8"))
                        if not isinstance(payload, dict):
                            raise ValueError("not an object")
                    except Exception:
                        self._send_json(400, {"ok": False, "message": "invalid command"})
                        return
                    cred = self.headers.get(CONTROL_HEADER)
                    status, resp, replayed = host_ref.state.handle_command(grant, cred, payload)
                    extra = {"X-Indigo-Command-Replayed": "true"} if replayed else None
                    self._send_json(status, resp, extra_headers=extra)
                    return

                if self._read_body() is None:
                    return
                self._send_json(404, {"ok": False, "message": "not found"})

        return Handler


def main() -> None:
    parser = argparse.ArgumentParser(description="Run simulated Indigo Observatory Remote Host.")
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"),
        help="Path to wasmJs productionExecutable directory.",
    )
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=18080)
    args = parser.parse_args()

    info = validate_production_dist(args.dist_dir)
    with MockRemoteHost(args.dist_dir, host=args.host, port=args.port) as server:
        print(f"MockRemoteHost serving {info['files']} files ({len(info['wasms'])} wasm)")
        print(f"Control URL: {server.control_url}")
        print(f"View URL:    {server.view_url}")
        try:
            while True:
                time.sleep(1.0)
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
