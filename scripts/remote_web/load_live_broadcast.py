#!/usr/bin/env python3
"""Concurrent read-only load test for the P4 public Web Live Host contract.

The script opens exactly 20 independent read-only Live sessions, polls
/api/v1/live/state at about one second and fetches /api/v1/live/frame.jpg when
the selected source's frameSeq changes. It validates the public JSON contract,
JPEG bytes, generation headers, viewer count, stack stats, capacity 503 and
optional rotate/stop invalidation of every old indigo_live cookie.

Runtime modes:
  * External Host: supply --base-url and --code.
  * Self-contained mock: omit both, or pass --start-mock to use MockLiveHost.

For an external Host, --rotate and --stop cannot be executed through any
public Live API. After the steady-load period the script prints an ACTION
REQUIRED message and waits for all 20 old cookies to receive 401. In
self-contained mock mode it performs the action in-process after the load
period. No browser or real hardware is used.
"""

from __future__ import annotations

import argparse
import base64
import ctypes
import dataclasses
import http.client
import json
import math
import os
import pathlib
import sys
import tempfile
import threading
import time
import urllib.parse
from typing import Any, Dict, List, Optional, Sequence, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from mock_live_host import LiveConfig, MockLiveHost

CLIENT_COUNT = 20
POLL_INTERVAL = 1.0
PRIVATE_KEY_NAMES = {
    "site",
    "latitudeDeg",
    "longitudeDeg",
    "raHours",
    "decDegrees",
    "serialNumber",
    "addresses",
    "controlToken",
    "viewToken",
    "files",
    "devices",
    "logs",
}
ALLOWED_PATHS = {
    "/live",
    "/api/v1/live/state",
    "/api/v1/live/frame.jpg",
}
TEXT_LIMITS = {
    "title": 120,
    "objectType": 60,
    "distance": 60,
    "description": 2_000,
}
VALID_SOURCES = {"main", "stack"}

# Small valid 1x1 JPEG used only by the self-contained loopback mock.
MOCK_JPEG = base64.b64decode(
    "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP//////////////////////////////////////////"
    "////////////////////////////////////////////2wBDAf//////////////////////////"
    "////////////////////////////////////////////////////////////wAARCAABAAEDASIA"
    "AhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAX/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/9oA"
    "DAMBAAIQAxAAAAF//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABBQJ//8QAFBEBAAAA"
    "AAAAAAAAAAAAAAAAAP/aAAgBAwEBPwF//8QAFBEBAAAAAAAAAAAAAAAAAAAAAP/aAAgBAgEB"
    "PwF//8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQAGPwJ//8QAFBABAAAAAAAAAAAAAAAA"
    "AAAAAP/aAAgBAQABPyF//9oADAMBAAIAAwAAABD/xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oA"
    "CAEDAQE/EH//xAAUEQEAAAAAAAAAAAAAAAAAAAAA/9oACAECAQE/EH//xAAUEAEAAAAAAAAA"
    "AAAAAAAAAAAA/9oACAEBAAE/EH//2Q=="
)


@dataclasses.dataclass(frozen=True)
class Origin:
    scheme: str
    host: str
    port: int
    base_url: str


@dataclasses.dataclass
class HttpResult:
    status: int
    headers: Dict[str, str]
    set_cookies: List[str]
    body: bytes
    elapsed_ms: float


@dataclasses.dataclass(frozen=True)
class LoadOptions:
    interval: float
    timeout: float
    duration: float
    action_mode: str  # none | rotate | stop
    action_timeout: float
    quiet_seconds: float
    stats_count_tolerance: int
    stats_exposure_tolerance: float


def parse_origin(base_url: str) -> Origin:
    parts = urllib.parse.urlsplit(base_url.strip())
    if parts.scheme not in ("http", "https") or not parts.hostname:
        raise ValueError("--base-url must be an http:// or https:// origin")
    if parts.path not in ("", "/") or parts.query or parts.fragment:
        raise ValueError("--base-url must not contain a path, query or fragment")
    port = parts.port or (443 if parts.scheme == "https" else 80)
    host = parts.hostname
    rendered_host = f"[{host}]" if ":" in host else host
    default_port = 443 if parts.scheme == "https" else 80
    rendered = f"{parts.scheme}://{rendered_host}"
    if port != default_port:
        rendered += f":{port}"
    return Origin(parts.scheme, host, port, rendered)


def is_int(value: Any) -> bool:
    return type(value) is int


def is_number(value: Any) -> bool:
    return type(value) in (int, float) and math.isfinite(float(value))


def validate_public_state(
    payload: Any,
    *,
    expected_viewers: int = CLIENT_COUNT,
) -> Tuple[List[str], Dict[str, Any]]:
    """Validate the public Live state schema and return normalized summary fields."""
    errors: List[str] = []
    info: Dict[str, Any] = {}
    if not isinstance(payload, dict):
        return ["state JSON root must be an object"], info

    if payload.get("ok") is not True:
        errors.append("state ok must be true")
    if not is_int(payload.get("serverTimeMs")) or payload["serverTimeMs"] < 0:
        errors.append("serverTimeMs must be a non-negative integer")

    show_viewer_count = payload.get("showViewerCount")
    show_stack_stats = payload.get("showStackStats")
    allow_save_preview = payload.get("allowSavePreview")
    if type(show_viewer_count) is not bool:
        errors.append("showViewerCount must be boolean")
    if type(show_stack_stats) is not bool:
        errors.append("showStackStats must be boolean")
    if type(allow_save_preview) is not bool:
        errors.append("allowSavePreview must be boolean")

    viewer_count: Optional[int] = None
    if show_viewer_count is True:
        raw_viewer_count = payload.get("viewerCount")
        if not is_int(raw_viewer_count) or raw_viewer_count < 0:
            errors.append("viewerCount must be a non-negative integer when shown")
        else:
            viewer_count = raw_viewer_count
            if viewer_count != expected_viewers:
                errors.append(
                    f"viewerCount={viewer_count}, expected {expected_viewers} active viewers"
                )
    elif show_viewer_count is False and "viewerCount" in payload:
        errors.append("viewerCount must be omitted when showViewerCount=false")

    stack_count: Optional[int] = None
    total_exposure: Optional[float] = None
    if show_stack_stats is True:
        raw_stack_count = payload.get("stackCount")
        raw_exposure = payload.get("totalExposureSeconds")
        if not is_int(raw_stack_count) or raw_stack_count < 0:
            errors.append("stackCount must be a non-negative integer")
        else:
            stack_count = raw_stack_count
        if not is_number(raw_exposure) or float(raw_exposure) < 0.0:
            errors.append("totalExposureSeconds must be a finite non-negative number")
        else:
            total_exposure = float(raw_exposure)
    elif show_stack_stats is False:
        if "stackCount" in payload:
            errors.append("stackCount must be omitted when showStackStats=false")
        if "totalExposureSeconds" in payload:
            errors.append("totalExposureSeconds must be omitted when showStackStats=false")

    broadcast = payload.get("broadcast")
    if not isinstance(broadcast, dict):
        errors.append("broadcast must be an object")
        return errors, info

    generation = broadcast.get("generation")
    if not is_int(generation) or generation < 0:
        errors.append("broadcast.generation must be a non-negative integer")
    status = broadcast.get("status")
    if status not in ("LIVE", "PAUSED"):
        errors.append("broadcast.status must be LIVE or PAUSED")
    default_source = broadcast.get("defaultSource")
    if not isinstance(default_source, str) or default_source not in VALID_SOURCES:
        errors.append("broadcast.defaultSource must be main or stack")

    raw_sources = broadcast.get("publicSources")
    public_sources: List[str] = []
    if not isinstance(raw_sources, list) or not raw_sources:
        errors.append("broadcast.publicSources must be a non-empty list")
    else:
        for source in raw_sources:
            if not isinstance(source, str) or source not in VALID_SOURCES:
                errors.append("broadcast.publicSources contains an invalid source")
                continue
            if source in public_sources:
                errors.append("broadcast.publicSources contains duplicates")
            public_sources.append(source)
        if not public_sources:
            errors.append("broadcast.publicSources is empty")
        elif default_source not in public_sources:
            errors.append("broadcast.defaultSource must be listed in publicSources")

    for key, limit in TEXT_LIMITS.items():
        value = broadcast.get(key)
        if not isinstance(value, str):
            errors.append(f"broadcast.{key} must be a string")
        elif len(value) > limit:
            errors.append(f"broadcast.{key} exceeds its {limit}-character limit")

    frames = broadcast.get("frames")
    parsed_frames: Dict[str, Dict[str, int]] = {}
    if not isinstance(frames, dict):
        errors.append("broadcast.frames must be an object")
    else:
        extra_frame_keys = set(frames) - VALID_SOURCES
        if extra_frame_keys:
            errors.append(f"broadcast.frames has unexpected keys: {sorted(extra_frame_keys)}")
        for source in ("main", "stack"):
            if source not in frames:
                continue
            descriptor = frames.get(source)
            if not isinstance(descriptor, dict):
                errors.append(f"broadcast.frames.{source} must be an object")
                continue
            frame_seq = descriptor.get("frameSeq")
            captured_at = descriptor.get("capturedAtMs")
            if not is_int(frame_seq) or frame_seq < 0:
                errors.append(f"broadcast.frames.{source}.frameSeq must be non-negative int")
            if not is_int(captured_at) or captured_at < 0:
                errors.append(f"broadcast.frames.{source}.capturedAtMs must be non-negative int")
            if is_int(frame_seq) and is_int(captured_at):
                parsed_frames[source] = {
                    "frameSeq": frame_seq,
                    "capturedAtMs": captured_at,
                }
        for source in public_sources:
            if source not in parsed_frames:
                errors.append(f"broadcast.frames is missing public source {source}")

    leaked_keys: List[str] = []

    def scan_keys(value: Any, path: str) -> None:
        if isinstance(value, dict):
            for key, child in value.items():
                if key in PRIVATE_KEY_NAMES:
                    leaked_keys.append(f"{path}.{key}")
                scan_keys(child, f"{path}.{key}")
        elif isinstance(value, list):
            for index, child in enumerate(value):
                scan_keys(child, f"{path}[{index}]")

    scan_keys(payload, "$")
    if leaked_keys:
        errors.append(f"public state contains private keys: {sorted(set(leaked_keys))}")

    info.update(
        generation=generation,
        status=status,
        default_source=default_source,
        public_sources=public_sources,
        frames=parsed_frames,
        show_viewer_count=show_viewer_count,
        show_stack_stats=show_stack_stats,
        allow_save_preview=allow_save_preview,
        viewer_count=viewer_count,
        stack_count=stack_count,
        total_exposure=total_exposure,
    )
    return errors, info


def validate_frame_response(
    result: HttpResult,
    *,
    expected_generation: int,
) -> List[str]:
    errors: List[str] = []
    if result.status != 200:
        return [f"frame status {result.status}, expected 200"]
    generation = (result.headers.get("x-indigo-live-generation") or "").strip()
    if generation != str(expected_generation):
        errors.append(
            f"frame generation {generation!r}, expected {expected_generation}"
        )
    if not (result.headers.get("etag") or "").strip():
        errors.append("frame response is missing ETag")
    content_type = (result.headers.get("content-type") or "").lower()
    if not content_type.startswith("image/jpeg"):
        errors.append(f"frame Content-Type is not image/jpeg: {content_type!r}")
    cache_control = (result.headers.get("cache-control") or "").lower()
    if "no-store" not in cache_control:
        errors.append(f"frame Cache-Control is not no-store: {cache_control!r}")
    body = result.body
    if len(body) < 4 or body[:2] != b"\xff\xd8" or body[-2:] != b"\xff\xd9":
        errors.append("frame body is not a bounded JPEG payload")
    return errors


def validate_cookie_header(set_cookie: str) -> Tuple[Optional[str], List[str]]:
    errors: List[str] = []
    parts = [part.strip() for part in set_cookie.split(";")]
    if not parts:
        return None, ["empty Set-Cookie"]
    name, sep, value = parts[0].partition("=")
    if name != "indigo_live" or not sep or not value:
        return None, ["Set-Cookie must define a non-empty indigo_live value"]
    attrs = {part.lower() for part in parts[1:] if part}
    if "path=/" not in attrs:
        errors.append("indigo_live cookie is missing Path=/")
    if "httponly" not in attrs:
        errors.append("indigo_live cookie is not HttpOnly")
    if "samesite=strict" not in attrs:
        errors.append("indigo_live cookie is not SameSite=Strict")
    return value, errors


def latency_summary(values: Sequence[float]) -> Dict[str, Any]:
    if not values:
        return {"count": 0, "avg_ms": 0.0, "p50_ms": 0.0, "p95_ms": 0.0, "max_ms": 0.0}
    ordered = sorted(values)
    def percentile(fraction: float) -> float:
        index = min(len(ordered) - 1, max(0, math.ceil(len(ordered) * fraction) - 1))
        return ordered[index]
    return {
        "count": len(ordered),
        "avg_ms": round(sum(ordered) / len(ordered), 3),
        "p50_ms": round(percentile(0.50), 3),
        "p95_ms": round(percentile(0.95), 3),
        "max_ms": round(ordered[-1], 3),
    }


def process_rss_bytes() -> Optional[int]:
    """Best-effort RSS via stdlib: Windows PSAPI, Linux /proc, Unix getrusage."""
    if os.name == "nt":
        try:
            from ctypes import wintypes

            class ProcessMemoryCounters(ctypes.Structure):
                _fields_ = [
                    ("cb", wintypes.DWORD),
                    ("PageFaultCount", wintypes.DWORD),
                    ("PeakWorkingSetSize", ctypes.c_size_t),
                    ("WorkingSetSize", ctypes.c_size_t),
                    ("QuotaPeakPagedPoolUsage", ctypes.c_size_t),
                    ("QuotaPagedPoolUsage", ctypes.c_size_t),
                    ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t),
                    ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
                    ("PagefileUsage", ctypes.c_size_t),
                    ("PeakPagefileUsage", ctypes.c_size_t),
                ]

            counters = ProcessMemoryCounters()
            counters.cb = ctypes.sizeof(counters)
            kernel32 = ctypes.windll.kernel32
            kernel32.GetCurrentProcess.restype = wintypes.HANDLE
            psapi = ctypes.windll.psapi
            psapi.GetProcessMemoryInfo.argtypes = [
                wintypes.HANDLE,
                ctypes.POINTER(ProcessMemoryCounters),
                wintypes.DWORD,
            ]
            psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
            if psapi.GetProcessMemoryInfo(
                kernel32.GetCurrentProcess(), ctypes.byref(counters), counters.cb
            ):
                return int(counters.WorkingSetSize)
            return None
        except Exception:
            return None
    try:
        statm = pathlib.Path("/proc/self/statm")
        if statm.is_file():
            resident_pages = int(statm.read_text(encoding="ascii").split()[1])
            return resident_pages * os.sysconf("SC_PAGE_SIZE")
    except Exception:
        pass
    try:
        import resource

        value = int(resource.getrusage(resource.RUSAGE_SELF).ru_maxrss)
        return value if sys.platform == "darwin" else value * 1024
    except Exception:
        return None


def bytes_to_mb(value: Optional[int]) -> Optional[float]:
    return None if value is None else round(value / (1024 * 1024), 3)


class SharedChecks:
    def __init__(self) -> None:
        self.lock = threading.Lock()
        self.errors: List[Dict[str, Any]] = []
        self._error_keys = set()
        self.requested_paths = set()
        self.first_generation: Optional[int] = None
        self.first_contract_view: Optional[Tuple[Any, ...]] = None

    def record_path(self, path: str) -> None:
        with self.lock:
            self.requested_paths.add(path)

    def record_error(self, client: int, message: str) -> None:
        key = (client, message)
        with self.lock:
            if key in self._error_keys:
                return
            self._error_keys.add(key)
            if len(self.errors) < 2_000:
                self.errors.append({"client": client, "error": message})

    def observe_contract(
        self,
        client: int,
        info: Dict[str, Any],
    ) -> None:
        view = (
            info["show_viewer_count"],
            info["show_stack_stats"],
            info["allow_save_preview"],
            tuple(sorted(info["public_sources"])),
            info["default_source"],
        )
        generation = info["generation"]
        with self.lock:
            if self.first_generation is None:
                self.first_generation = generation
            elif self.first_generation != generation:
                self.record_error_locked(
                    client,
                    f"generation changed from {self.first_generation} to {generation} "
                    "before Host action",
                )
            if self.first_contract_view is None:
                self.first_contract_view = view
            elif self.first_contract_view != view:
                self.record_error_locked(
                    client,
                    "public Live flags/sources differ between viewers",
                )

    def record_error_locked(self, client: int, message: str) -> None:
        key = (client, message)
        if key in self._error_keys:
            return
        self._error_keys.add(key)
        if len(self.errors) < 2_000:
            self.errors.append({"client": client, "error": message})


class LoadClient:
    def __init__(
        self,
        index: int,
        origin: Origin,
        code: str,
        options: LoadOptions,
        shared: SharedChecks,
        expected_viewers: int = CLIENT_COUNT,
    ) -> None:
        self.index = index
        self.origin = origin
        self.code = code
        self.options = options
        self.shared = shared
        self.expected_viewers = expected_viewers
        self._conn: Optional[http.client.HTTPConnection] = None
        self.cookie: Optional[str] = None
        self.thread: Optional[threading.Thread] = None
        self.done_event = threading.Event()
        self.invalidated_event = threading.Event()
        self.invalidated = False
        self.action_mode = options.action_mode in ("rotate", "stop")

        self.open_latency_ms = 0.0
        self.open_bytes = 0
        self.state_ok = 0
        self.state_fail = 0
        self.state_401 = 0
        self.frame_ok = 0
        self.frame_fail = 0
        self.frame_not_ready = 0
        self.frame_401 = 0
        self.state_bytes = 0
        self.frame_bytes = 0
        self.state_latencies_ms: List[float] = []
        self.frame_latencies_ms: List[float] = []
        self.source: Optional[str] = None
        self.last_frame_seq: Optional[int] = None
        self.has_frame = False
        self.last_generation: Optional[int] = None
        self.last_viewer_count: Optional[int] = None
        self.last_stack_count: Optional[int] = None
        self.last_total_exposure: Optional[float] = None
        self.last_show_viewer_count: Optional[bool] = None
        self.last_show_stack_stats: Optional[bool] = None
        self.last_stack_stats_seen_at: Optional[float] = None
        self.invalidated_at: Optional[float] = None
        self.probe_state_status: Optional[int] = None
        self.probe_frame_status: Optional[int] = None

    def _new_connection(self) -> http.client.HTTPConnection:
        cls = (
            http.client.HTTPSConnection
            if self.origin.scheme == "https"
            else http.client.HTTPConnection
        )
        return cls(self.origin.host, self.origin.port, timeout=self.options.timeout)

    def close(self) -> None:
        if self._conn is not None:
            try:
                self._conn.close()
            except Exception:
                pass
            self._conn = None

    def _request(self, path: str, *, cookie: Optional[str] = None) -> HttpResult:
        base_path = urllib.parse.urlsplit(path).path
        if base_path not in ALLOWED_PATHS:
            raise RuntimeError(f"internal error: requested disallowed path {base_path}")
        self.shared.record_path(base_path)
        headers = {
            "User-Agent": "IndigoLiveBroadcastLoad/1.0",
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
        }
        if base_path == "/api/v1/live/state":
            headers["Accept"] = "application/json"
        elif base_path == "/api/v1/live/frame.jpg":
            headers["Accept"] = "image/jpeg"
        else:
            headers["Accept"] = "text/html,application/json"
        if cookie:
            headers["Cookie"] = cookie

        for attempt in range(2):
            fresh = self._conn is None
            if self._conn is None:
                self._conn = self._new_connection()
            started = time.perf_counter()
            try:
                self._conn.request("GET", path, headers=headers)
                response = self._conn.getresponse()
                body = response.read()
                elapsed_ms = (time.perf_counter() - started) * 1000.0
                response_headers: Dict[str, str] = {}
                set_cookies: List[str] = []
                for key, value in response.getheaders():
                    lowered = key.lower()
                    if lowered == "set-cookie":
                        set_cookies.append(value)
                    else:
                        response_headers[lowered] = value
                result = HttpResult(
                    status=response.status,
                    headers=response_headers,
                    set_cookies=set_cookies,
                    body=body,
                    elapsed_ms=elapsed_ms,
                )
                if response.will_close:
                    self.close()
                return result
            except (
                http.client.RemoteDisconnected,
                http.client.BadStatusLine,
                http.client.CannotSendRequest,
                http.client.ResponseNotReady,
                ConnectionResetError,
                ConnectionAbortedError,
                BrokenPipeError,
            ):
                self.close()
                if fresh or attempt == 1:
                    raise
                # Retry once after a stale keep-alive connection is closed by the peer.
            except Exception:
                self.close()
                raise
        raise RuntimeError("request retry loop ended unexpectedly")

    def acquire(self) -> bool:
        query = urllib.parse.urlencode({"code": self.code})
        try:
            result = self._request(f"/live?{query}")
        except Exception as exc:
            self.shared.record_error(
                self.index,
                f"session open failed: {type(exc).__name__}: {exc}",
            )
            return False
        self.open_latency_ms = round(result.elapsed_ms, 3)
        self.open_bytes = len(result.body)
        if result.status != 303:
            self.shared.record_error(
                self.index,
                f"session open HTTP {result.status}, expected 303",
            )
            return False
        location = (result.headers.get("location") or "").strip()
        if location != "/live":
            self.shared.record_error(
                self.index,
                f"session open Location {location!r}, expected '/live'",
            )
            return False
        cookie_value: Optional[str] = None
        for header in result.set_cookies:
            if header.lstrip().startswith("indigo_live="):
                value, errors = validate_cookie_header(header)
                for error in errors:
                    self.shared.record_error(self.index, error)
                if errors:
                    return False
                cookie_value = value
                break
        if not cookie_value:
            self.shared.record_error(
                self.index,
                "session open did not set indigo_live cookie",
            )
            return False
        self.cookie = f"indigo_live={cookie_value}"
        return True

    def _probe_status(self, path: str) -> int:
        try:
            return self._request(path, cookie=self.cookie).status
        except Exception as exc:
            self.shared.record_error(
                self.index,
                f"post-invalidation probe failed: {type(exc).__name__}: {exc}",
            )
            return -1

    def _invalidate_from_state(self, source: str) -> None:
        self.state_401 += 1
        self.probe_frame_status = self._probe_status(
            f"/api/v1/live/frame.jpg?source={urllib.parse.quote(source, safe='')}"
        )
        if self.probe_frame_status == 401:
            self.frame_401 += 1
            self.invalidated = True
            self.invalidated_at = time.monotonic()
            self.invalidated_event.set()
        else:
            self.shared.record_error(
                self.index,
                f"old session frame probe returned {self.probe_frame_status}, expected 401",
            )
            self.frame_fail += 1
            self.invalidated = True
            self.invalidated_event.set()

    def _invalidate_from_frame(self) -> None:
        self.frame_401 += 1
        self.probe_state_status = self._probe_status("/api/v1/live/state")
        if self.probe_state_status == 401:
            self.state_401 += 1
            self.invalidated = True
            self.invalidated_at = time.monotonic()
            self.invalidated_event.set()
        else:
            self.shared.record_error(
                self.index,
                f"old session state probe returned {self.probe_state_status}, expected 401",
            )
            self.state_fail += 1
            self.invalidated = True
            self.invalidated_event.set()

    def _handle_expected_or_unexpected_401(self, *, from_state: bool) -> None:
        if self.action_mode:
            if from_state:
                self._invalidate_from_state(self.source or "main")
            else:
                self._invalidate_from_frame()
            return
        self.shared.record_error(
            self.index,
            f"unexpected 401 from {'state' if from_state else 'frame'} before action",
        )
        if from_state:
            self.state_fail += 1
        else:
            self.frame_fail += 1
        self.invalidated = True
        self.invalidated_event.set()

    def poll_once(self) -> None:
        try:
            state_result = self._request("/api/v1/live/state", cookie=self.cookie)
        except Exception as exc:
            self.state_fail += 1
            self.shared.record_error(
                self.index,
                f"state request failed: {type(exc).__name__}: {exc}",
            )
            return
        self.state_bytes += len(state_result.body)
        if state_result.status == 401:
            self._handle_expected_or_unexpected_401(from_state=True)
            return
        self.state_latencies_ms.append(state_result.elapsed_ms)
        if state_result.status != 200:
            self.state_fail += 1
            self.shared.record_error(
                self.index,
                f"state HTTP {state_result.status}, expected 200",
            )
            return
        try:
            payload = json.loads(state_result.body.decode("utf-8"))
        except Exception as exc:
            self.state_fail += 1
            self.shared.record_error(
                self.index,
                f"state JSON decode failed: {type(exc).__name__}",
            )
            return
        errors, info = validate_public_state(
            payload,
            expected_viewers=self.expected_viewers,
        )
        if errors:
            self.state_fail += 1
            for error in errors:
                self.shared.record_error(self.index, error)
            return
        if info["status"] != "LIVE":
            self.state_fail += 1
            self.shared.record_error(
                self.index,
                f"broadcast status is {info['status']} during steady-load phase",
            )
            return
        if state_result.elapsed_ms < 0:
            self.shared.record_error(self.index, "negative state latency")
        self.state_ok += 1
        self.last_generation = info["generation"]
        self.last_viewer_count = info["viewer_count"]
        self.last_show_viewer_count = info["show_viewer_count"]
        self.last_show_stack_stats = info["show_stack_stats"]
        if info["show_stack_stats"]:
            self.last_stack_count = info["stack_count"]
            self.last_total_exposure = info["total_exposure"]
            self.last_stack_stats_seen_at = time.monotonic()
        else:
            self.last_stack_count = None
            self.last_total_exposure = None
        self.shared.observe_contract(self.index, info)

        public_sources = info["public_sources"]
        if self.source is None or self.source not in public_sources:
            self.source = info["default_source"]
        source = self.source
        descriptor = info["frames"].get(source)
        if descriptor is None:
            self.shared.record_error(
                self.index,
                f"state has no frame descriptor for selected source {source}",
            )
            self.state_fail += 1
            return
        frame_seq = descriptor["frameSeq"]
        if frame_seq > 0 and (not self.has_frame or frame_seq != self.last_frame_seq):
            self._fetch_frame(source, frame_seq, info["generation"])

    def _fetch_frame(self, source: str, frame_seq: int, generation: int) -> None:
        try:
            result = self._request(
                f"/api/v1/live/frame.jpg?source={urllib.parse.quote(source, safe='')}",
                cookie=self.cookie,
            )
        except Exception as exc:
            self.frame_fail += 1
            self.shared.record_error(
                self.index,
                f"frame request failed: {type(exc).__name__}: {exc}",
            )
            return
        self.frame_bytes += len(result.body)
        if result.status == 401:
            self._handle_expected_or_unexpected_401(from_state=False)
            return
        self.frame_latencies_ms.append(result.elapsed_ms)
        if result.status == 204:
            self.frame_not_ready += 1
            return
        if result.status != 200:
            self.frame_fail += 1
            self.shared.record_error(
                self.index,
                f"frame HTTP {result.status}, expected 200/204",
            )
            return
        errors = validate_frame_response(result, expected_generation=generation)
        if errors:
            self.frame_fail += 1
            for error in errors:
                self.shared.record_error(self.index, error)
            return
        self.frame_ok += 1
        self.has_frame = True
        self.last_frame_seq = frame_seq

    def run(
        self,
        *,
        start_event: threading.Event,
        stop_event: threading.Event,
        load_deadline: float,
    ) -> None:
        try:
            if not start_event.wait(timeout=max(5.0, self.options.timeout * 3)):
                self.shared.record_error(self.index, "load start event timed out")
                return
            next_cycle = time.monotonic()
            while not stop_event.is_set():
                if not self.action_mode and time.monotonic() >= load_deadline:
                    break
                cycle_started = time.monotonic()
                self.poll_once()
                if self.invalidated_event.is_set():
                    break
                next_cycle = cycle_started + self.options.interval
                wait_seconds = max(0.0, next_cycle - time.monotonic())
                if not self.action_mode:
                    remaining = load_deadline - time.monotonic()
                    if remaining <= 0.0:
                        break
                    wait_seconds = min(wait_seconds, remaining)
                if stop_event.wait(wait_seconds):
                    break
        finally:
            self.close()
            self.done_event.set()

    def start(
        self,
        *,
        start_event: threading.Event,
        stop_event: threading.Event,
        load_deadline: float,
    ) -> None:
        self.thread = threading.Thread(
            target=self.run,
            kwargs={
                "start_event": start_event,
                "stop_event": stop_event,
                "load_deadline": load_deadline,
            },
            name=f"LiveLoadClient-{self.index:02d}",
            daemon=True,
        )
        self.thread.start()

    def summary(self) -> Dict[str, Any]:
        return {
            "client": self.index,
            "open_latency_ms": self.open_latency_ms,
            "open_bytes": self.open_bytes,
            "state_ok": self.state_ok,
            "state_fail": self.state_fail,
            "state_401": self.state_401,
            "frame_ok": self.frame_ok,
            "frame_fail": self.frame_fail,
            "frame_not_ready": self.frame_not_ready,
            "frame_401": self.frame_401,
            "state_latency": latency_summary(self.state_latencies_ms),
            "frame_latency": latency_summary(self.frame_latencies_ms),
            "state_bytes": self.state_bytes,
            "frame_bytes": self.frame_bytes,
            "total_bytes": self.state_bytes + self.frame_bytes,
            "source": self.source,
            "last_generation": self.last_generation,
            "last_viewer_count": self.last_viewer_count,
            "last_stack_count": self.last_stack_count,
            "last_total_exposure_seconds": self.last_total_exposure,
            "show_viewer_count": self.last_show_viewer_count,
            "show_stack_stats": self.last_show_stack_stats,
            "invalidated": self.invalidated,
            "probe_state_status": self.probe_state_status,
            "probe_frame_status": self.probe_frame_status,
        }


def capacity_probe(origin: Origin, code: str, timeout: float) -> Tuple[Optional[int], List[str], List[str]]:
    """Ask /live?code= without a cookie while 20 sessions are active."""
    query = urllib.parse.urlencode({"code": code})
    path = f"/live?{query}"
    cls = (
        http.client.HTTPSConnection
        if origin.scheme == "https"
        else http.client.HTTPConnection
    )
    conn = cls(origin.host, origin.port, timeout=timeout)
    errors: List[str] = []
    set_cookies: List[str] = []
    try:
        conn.request(
            "GET",
            path,
            headers={
                "Accept": "application/json,text/html",
                "Cache-Control": "no-cache",
                "Connection": "close",
                "User-Agent": "IndigoLiveBroadcastLoad/1.0",
            },
        )
        response = conn.getresponse()
        response.read()
        status = response.status
        for key, value in response.getheaders():
            if key.lower() == "set-cookie":
                set_cookies.append(value)
        if status != 503:
            errors.append(f"capacity probe returned HTTP {status}, expected 503")
        if set_cookies:
            errors.append("capacity probe unexpectedly returned Set-Cookie")
    except Exception as exc:
        status = None
        errors.append(f"capacity probe failed: {type(exc).__name__}: {exc}")
    finally:
        try:
            conn.close()
        except Exception:
            pass
    return status, errors, set_cookies


def _stop_mock_updater(
    stop_event: threading.Event,
    thread: Optional[threading.Thread],
) -> None:
    stop_event.set()
    if thread is not None:
        thread.join(timeout=5.0)


def run_load(
    *,
    origin: Origin,
    code: str,
    options: LoadOptions,
    mock_host: Optional[MockLiveHost] = None,
    mock_updater_stop: Optional[threading.Event] = None,
    mock_updater_thread: Optional[threading.Thread] = None,
    rss_start: Optional[int] = None,
) -> Dict[str, Any]:
    shared = SharedChecks()
    clients = [
        LoadClient(i, origin, code, options, shared)
        for i in range(1, CLIENT_COUNT + 1)
    ]

    acquired = 0
    for client in clients:
        if client.acquire():
            acquired += 1
        else:
            break

    start_event = threading.Event()
    stop_event = threading.Event()
    capacity_status: Optional[int] = None
    capacity_errors: List[str] = []
    probe_set_cookies: List[str] = []
    action_frame_log_after_trigger: Optional[int] = None
    quiet_new_frame_log_entries = 0

    try:
        if acquired == CLIENT_COUNT:
            load_deadline = time.monotonic() + options.duration
            for client in clients:
                client.start(
                    start_event=start_event,
                    stop_event=stop_event,
                    load_deadline=load_deadline,
                )
            start_event.set()

            capacity_status, capacity_errors, probe_set_cookies = capacity_probe(
                origin, code, options.timeout
            )
            shared.record_path("/live")
            if capacity_errors:
                for error in capacity_errors:
                    shared.record_error(0, error)
                stop_event.set()
            else:
                # Wait for the steady load duration or early client termination.
                while time.monotonic() < load_deadline:
                    if all(c.invalidated_event.is_set() for c in clients):
                        break
                    if all(c.done_event.is_set() for c in clients):
                        break
                    time.sleep(min(0.1, max(0.0, load_deadline - time.monotonic())))

                all_invalidated = all(c.invalidated_event.is_set() for c in clients)
                all_done = all(c.done_event.is_set() for c in clients)
                if options.action_mode == "none":
                    stop_event.set()
                elif all_invalidated:
                    stop_event.set()
                elif all_done:
                    shared.record_error(
                        0,
                        f"all clients stopped before Host {options.action_mode} action",
                    )
                    stop_event.set()
                else:
                    if mock_host is not None:
                        if options.action_mode == "rotate":
                            mock_host.live.rotate_watch_code("load-rotated-watch-code")
                        else:
                            mock_host.live.stop()
                        action_frame_log_after_trigger = len(
                            mock_host.live.snapshot_frame_log()
                        )
                        print(
                            f"[ACTION] mock Host {options.action_mode} completed",
                            flush=True,
                        )
                    else:
                        print(
                            f"[ACTION REQUIRED] {options.action_mode} the Live broadcast now; "
                            f"waiting up to {options.action_timeout:.1f}s for all old cookies to receive 401",
                            flush=True,
                        )
                    action_deadline = time.monotonic() + options.action_timeout
                    while time.monotonic() < action_deadline:
                        if all(c.invalidated_event.is_set() for c in clients):
                            break
                        if all(c.done_event.is_set() for c in clients):
                            break
                        time.sleep(0.05)
                    if not all(c.invalidated_event.is_set() for c in clients):
                        shared.record_error(
                            0,
                            f"{options.action_mode}: not all {CLIENT_COUNT} old sessions "
                            f"received 401 within {options.action_timeout:.1f}s",
                        )
                    stop_event.set()
        else:
            stop_event.set()
    finally:
        start_event.set()
        stop_event.set()
        join_deadline = time.monotonic() + max(5.0, options.timeout + 2.0)
        for client in clients:
            if client.thread is not None:
                client.thread.join(timeout=max(0.1, join_deadline - time.monotonic()))
                if client.thread.is_alive():
                    shared.record_error(client.index, "client thread did not stop")
        for client in clients:
            if client.thread is None:
                client.close()

    if mock_updater_stop is not None:
        _stop_mock_updater(mock_updater_stop, mock_updater_thread)

    mock_frame_audit: Optional[Dict[str, Any]] = None
    if mock_host is not None:
        if action_frame_log_after_trigger is not None:
            post_action = mock_host.live.snapshot_frame_log()[action_frame_log_after_trigger:]
            post_action_200 = [record for record in post_action if record.get("status") == 200]
            if post_action_200:
                shared.record_error(
                    0,
                    f"mock Host served {len(post_action_200)} Live frames after rotate/stop",
                )
            quiet_start = len(mock_host.live.snapshot_frame_log())
            if options.quiet_seconds > 0.0:
                time.sleep(options.quiet_seconds)
            quiet_new_frame_log_entries = (
                len(mock_host.live.snapshot_frame_log()) - quiet_start
            )
            if quiet_new_frame_log_entries != 0:
                shared.record_error(
                    0,
                    f"mock Host logged {quiet_new_frame_log_entries} frames during quiet period",
                )
            mock_frame_audit = {
                "frame_log_index_after_action": action_frame_log_after_trigger,
                "post_action_200_frames": len(post_action_200),
                "quiet_observation_seconds": options.quiet_seconds,
                "quiet_new_frame_entries": quiet_new_frame_log_entries,
            }

    if mock_host is not None:
        private_visits = mock_host.live.snapshot_private_visits()
        if private_visits:
            shared.record_error(0, f"private Host routes were requested: {private_visits[:5]}")
    else:
        private_visits = []

    # Flag/source/viewer-count consistency and final stack-stat spread.
    observed_flags = {
        (
            c.last_show_viewer_count,
            c.last_show_stack_stats,
        )
        for c in clients
        if c.last_show_viewer_count is not None
    }
    if len(observed_flags) > 1:
        shared.record_error(0, f"viewer/stat visibility flags differ across clients: {observed_flags}")
    show_stack_stats = bool(observed_flags) and all(
        flag[1] is True for flag in observed_flags
    )
    show_viewer_count = bool(observed_flags) and all(
        flag[0] is True for flag in observed_flags
    )
    stack_spread_count: Optional[int] = None
    stack_spread_exposure: Optional[float] = None
    if show_stack_stats:
        counts = [c.last_stack_count for c in clients if c.last_stack_count is not None]
        exposures = [
            c.last_total_exposure for c in clients if c.last_total_exposure is not None
        ]
        if len(counts) == CLIENT_COUNT:
            stack_spread_count = max(counts) - min(counts)
            if stack_spread_count > options.stats_count_tolerance:
                shared.record_error(
                    0,
                    f"stackCount spread {stack_spread_count} exceeds tolerance "
                    f"{options.stats_count_tolerance}",
                )
        if len(exposures) == CLIENT_COUNT:
            stack_spread_exposure = round(max(exposures) - min(exposures), 3)
            if stack_spread_exposure > options.stats_exposure_tolerance:
                shared.record_error(
                    0,
                    f"totalExposureSeconds spread {stack_spread_exposure} exceeds tolerance "
                    f"{options.stats_exposure_tolerance}",
                )
        if len(counts) != CLIENT_COUNT or len(exposures) != CLIENT_COUNT:
            shared.record_error(0, "not all clients observed required stack stats")

    if acquired != CLIENT_COUNT:
        shared.record_error(0, f"only {acquired}/{CLIENT_COUNT} clients acquired Live sessions")
    if set(shared.requested_paths) - ALLOWED_PATHS:
        shared.record_error(
            0,
            f"disallowed request paths: {sorted(set(shared.requested_paths) - ALLOWED_PATHS)}",
        )

    for client in clients:
        if client.state_ok == 0:
            shared.record_error(client.index, "no successful Live state poll")
        if client.frame_ok == 0:
            shared.record_error(client.index, "no successful Live JPEG received")
        if options.action_mode == "none":
            if client.invalidated:
                shared.record_error(client.index, "client was invalidated during steady load")
        else:
            if not client.invalidated:
                shared.record_error(
                    client.index,
                    f"old session was not invalidated after {options.action_mode}",
                )
            if client.state_401 < 1 or client.frame_401 < 1:
                shared.record_error(
                    client.index,
                    "old session did not receive 401 on both state and frame endpoints",
                )
            if client.probe_state_status not in (None, 401) or client.probe_frame_status not in (
                None,
                401,
            ):
                shared.record_error(client.index, "post-invalidation probe did not return 401")

    rss_end = process_rss_bytes()
    client_summaries = [client.summary() for client in clients]
    total_state_bytes = sum(c.state_bytes for c in clients)
    total_frame_bytes = sum(c.frame_bytes for c in clients)
    all_state_latencies = [
        value for c in clients for value in c.state_latencies_ms
    ]
    all_frame_latencies = [
        value for c in clients for value in c.frame_latencies_ms
    ]
    report: Dict[str, Any] = {
        "ok": len(shared.errors) == 0,
        "mode": "mock" if mock_host is not None else "external",
        "clients": CLIENT_COUNT,
        "duration_seconds": options.duration,
        "interval_seconds": options.interval,
        "action_mode": options.action_mode,
        "capacity_probe": {
            "status": capacity_status,
            "set_cookie_count": len(probe_set_cookies),
            "ok": capacity_status == 503 and not capacity_errors and not probe_set_cookies,
        },
        "viewer_count_consistency": (
            f"all {CLIENT_COUNT} viewers"
            if show_viewer_count
            else (
                "hidden by Host"
                if observed_flags
                and all(flag[0] is False for flag in observed_flags)
                else "unavailable"
            )
        ),
        "stats_consistency": {
            "show_stack_stats": show_stack_stats,
            "stack_count_spread": stack_spread_count,
            "exposure_seconds_spread": stack_spread_exposure,
            "count_tolerance": options.stats_count_tolerance,
            "exposure_tolerance": options.stats_exposure_tolerance,
        },
        "requested_paths": sorted(shared.requested_paths),
        "private_route_visits": private_visits,
        "mock_frame_audit": mock_frame_audit,
        "rss_start_mb": bytes_to_mb(rss_start),
        "rss_end_mb": bytes_to_mb(rss_end),
        "aggregate": {
            "state_ok": sum(c.state_ok for c in clients),
            "state_fail": sum(c.state_fail for c in clients),
            "frame_ok": sum(c.frame_ok for c in clients),
            "frame_fail": sum(c.frame_fail for c in clients),
            "frame_not_ready": sum(c.frame_not_ready for c in clients),
            "state_bytes": total_state_bytes,
            "frame_bytes": total_frame_bytes,
            "total_bytes": total_state_bytes + total_frame_bytes,
            "state_latency": latency_summary(all_state_latencies),
            "frame_latency": latency_summary(all_frame_latencies),
        },
        "errors": shared.errors,
        "per_client": client_summaries,
    }
    return report


def start_mock_target(
    options: LoadOptions,
    temp_dir: tempfile.TemporaryDirectory[str],
) -> Tuple[Origin, str, MockLiveHost, threading.Event, threading.Thread]:
    index = pathlib.Path(temp_dir.name) / "index.html"
    index.write_text("<!doctype html><title>Live load mock</title>", encoding="utf-8")
    host = MockLiveHost(pathlib.Path(temp_dir.name))
    host.live.set_frame("main", 12, MOCK_JPEG)
    host.live.set_frame("stack", 4, MOCK_JPEG)
    config = LiveConfig(
        source_mode="compare",
        title="Load test target",
        object_type="Nebula",
        distance="About 1,350 ly",
        description="Concurrent load test public description.",
        show_viewer_count=True,
        show_stack_stats=True,
        allow_save_preview=False,
        stack_count=12,
        total_exposure_seconds=360.0,
    )
    code = "load-live-watch-code"
    host.live.start(config=config, watch_code=code)
    host.start()
    updater_stop = threading.Event()
    sequences = {"main": 12, "stack": 4}

    def updater() -> None:
        while not updater_stop.wait(options.interval):
            with host.live.lock:
                if host.live.status == "STOPPED":
                    return
                if host.live.status != "LIVE":
                    continue
                for source in ("main", "stack"):
                    sequences[source] += 1
                    host.live.set_frame(source, sequences[source], MOCK_JPEG)

    thread = threading.Thread(target=updater, name="LiveMockFrameUpdater", daemon=True)
    thread.start()
    return parse_origin(host.base_url), code, host, updater_stop, thread


def print_report(report: Dict[str, Any]) -> None:
    status = "PASS" if report["ok"] else "FAIL"
    print(
        f"{status} live_load mode={report['mode']} clients={report['clients']} "
        f"duration={report['duration_seconds']:.1f}s interval={report['interval_seconds']:.2f}s "
        f"action={report['action_mode']}",
        flush=True,
    )
    for client in report["per_client"]:
        state_lat = client["state_latency"]
        frame_lat = client["frame_latency"]
        print(
            f"client={client['client']:02d} "
            f"open_ms={client['open_latency_ms']} "
            f"state_ok={client['state_ok']} state_fail={client['state_fail']} "
            f"state_401={client['state_401']} "
            f"frame_ok={client['frame_ok']} frame_fail={client['frame_fail']} "
            f"frame_204={client['frame_not_ready']} frame_401={client['frame_401']} "
            f"lat_avg_ms={state_lat['avg_ms']}/{frame_lat['avg_ms']} "
            f"lat_p95_ms={state_lat['p95_ms']}/{frame_lat['p95_ms']} "
            f"state_bytes={client['state_bytes']} frame_bytes={client['frame_bytes']} "
            f"total_bytes={client['total_bytes']} "
            f"invalidated={client['invalidated']}",
            flush=True,
        )
    agg = report["aggregate"]
    capacity = report["capacity_probe"]
    rss_start = (
        "unavailable"
        if report["rss_start_mb"] is None
        else f"{report['rss_start_mb']:.3f}MB"
    )
    rss_end = (
        "unavailable"
        if report["rss_end_mb"] is None
        else f"{report['rss_end_mb']:.3f}MB"
    )
    print(
        f"summary: state_ok={agg['state_ok']} state_fail={agg['state_fail']} "
        f"frame_ok={agg['frame_ok']} frame_fail={agg['frame_fail']} "
        f"frame_204={agg['frame_not_ready']} "
        f"state_p95_ms={agg['state_latency']['p95_ms']} "
        f"frame_p95_ms={agg['frame_latency']['p95_ms']} "
        f"bytes={agg['total_bytes']} "
        f"capacity_503={capacity['ok']} ({capacity['status']}) "
        f"rss_start={rss_start} rss_end={rss_end}",
        flush=True,
    )
    if report["errors"]:
        print(f"errors ({len(report['errors'])}):", file=sys.stderr)
        for entry in report["errors"][:40]:
            print(f"  client {entry['client']}: {entry['error']}", file=sys.stderr)


def parse_args(argv: Optional[Sequence[str]] = None) -> Tuple[argparse.Namespace, argparse.ArgumentParser]:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", help="External Host origin, e.g. http://192.168.1.20:4030")
    parser.add_argument("--code", help="Current Host Live watch code (external mode only)")
    parser.add_argument(
        "--start-mock",
        "--mock",
        dest="start_mock",
        action="store_true",
        help="Start the local MockLiveHost instead of connecting to an external Host",
    )
    parser.add_argument(
        "--duration",
        type=float,
        default=15.0,
        help="Steady load duration in seconds (default 15)",
    )
    parser.add_argument(
        "--interval",
        type=float,
        default=POLL_INTERVAL,
        help="State/JPEG polling interval in seconds (default 1)",
    )
    parser.add_argument(
        "--timeout",
        type=float,
        default=5.0,
        help="Per-HTTP request timeout in seconds (default 5)",
    )
    action_group = parser.add_mutually_exclusive_group()
    action_group.add_argument(
        "--rotate",
        action="store_true",
        help="After the load period, rotate the watch code / wait for external rotation",
    )
    action_group.add_argument(
        "--stop",
        action="store_true",
        help="After the load period, stop broadcast / wait for external stop",
    )
    parser.add_argument(
        "--action-timeout",
        type=float,
        default=30.0,
        help="Seconds to wait for all old sessions to receive 401 after action (default 30)",
    )
    parser.add_argument(
        "--quiet-seconds",
        type=float,
        default=1.0,
        help="Post-invalidation quiet observation window (default 1)",
    )
    parser.add_argument(
        "--stats-count-tolerance",
        type=int,
        default=2,
        help="Allowed final stackCount spread across clients (default 2)",
    )
    parser.add_argument(
        "--stats-exposure-tolerance",
        type=float,
        default=3.0,
        help="Allowed final totalExposureSeconds spread across clients (default 3)",
    )
    parser.add_argument(
        "--json-out",
        type=pathlib.Path,
        help="Optional path for the complete JSON report",
    )
    args = parser.parse_args(argv)
    if args.start_mock and (args.base_url or args.code):
        parser.error("--start-mock cannot be combined with --base-url or --code")
    if not args.start_mock:
        if bool(args.base_url) != bool(args.code):
            parser.error("--base-url and --code must be supplied together")
    if args.duration <= 0.0:
        parser.error("--duration must be positive")
    if args.interval <= 0.0:
        parser.error("--interval must be positive")
    if args.timeout <= 0.0:
        parser.error("--timeout must be positive")
    if args.action_timeout <= 0.0:
        parser.error("--action-timeout must be positive")
    if args.quiet_seconds < 0.0:
        parser.error("--quiet-seconds must be non-negative")
    if args.stats_count_tolerance < 0:
        parser.error("--stats-count-tolerance must be non-negative")
    if args.stats_exposure_tolerance < 0.0:
        parser.error("--stats-exposure-tolerance must be non-negative")
    return args, parser


def main(argv: Optional[Sequence[str]] = None) -> int:
    args, _parser = parse_args(argv)
    action_mode = "rotate" if args.rotate else "stop" if args.stop else "none"
    options = LoadOptions(
        interval=args.interval,
        timeout=args.timeout,
        duration=args.duration,
        action_mode=action_mode,
        action_timeout=args.action_timeout,
        quiet_seconds=args.quiet_seconds,
        stats_count_tolerance=args.stats_count_tolerance,
        stats_exposure_tolerance=args.stats_exposure_tolerance,
    )
    mock_mode = args.start_mock or (not args.base_url and not args.code)
    rss_start = process_rss_bytes()
    temp_dir: Optional[tempfile.TemporaryDirectory[str]] = None
    mock_host: Optional[MockLiveHost] = None
    updater_stop: Optional[threading.Event] = None
    updater_thread: Optional[threading.Thread] = None
    try:
        if mock_mode:
            temp_dir = tempfile.TemporaryDirectory(prefix="indigo-live-load-")
            origin, code, mock_host, updater_stop, updater_thread = start_mock_target(
                options, temp_dir
            )
        else:
            origin = parse_origin(args.base_url)
            code = str(args.code)

        report = run_load(
            origin=origin,
            code=code,
            options=options,
            mock_host=mock_host,
            mock_updater_stop=updater_stop,
            mock_updater_thread=updater_thread,
            rss_start=rss_start,
        )
        print_report(report)
        if args.json_out:
            args.json_out.parent.mkdir(parents=True, exist_ok=True)
            args.json_out.write_text(
                json.dumps(report, ensure_ascii=False, indent=2),
                encoding="utf-8",
            )
        return 0 if report["ok"] else 1
    except Exception as exc:
        print(f"FAIL live_load: {type(exc).__name__}: {exc}", file=sys.stderr)
        return 1
    finally:
        if updater_stop is not None:
            _stop_mock_updater(updater_stop, updater_thread)
        if mock_host is not None:
            try:
                mock_host.stop()
            except Exception:
                pass
        if temp_dir is not None:
            temp_dir.cleanup()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    raise SystemExit(main())
