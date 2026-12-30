#!/usr/bin/env python3
"""Independent loopback Host for P4 public Web Live regression tests.

The existing mock_host.py remains unchanged. This module extends its strict-CSP
static asset server with the isolated /live surface from
out/parity/live-broadcast-contract.md:

- GET /live and /live?code=...
- GET /api/v1/live/state
- GET /api/v1/live/frame.jpg?source=main|stack

It never touches hardware and keeps the indigo_live session registry separate
from the existing indigo_remote viewer/control sessions.
"""

from __future__ import annotations

import dataclasses
import hmac
import math
import threading
import time
import urllib.parse
from typing import Any, Dict, List, Optional, Sequence, Tuple

from mock_host import MockRemoteHost

LIVE_COOKIE = "indigo_live"
LIVE_GENERATION_HEADER = "X-Indigo-Live-Generation"
LIVE_MAX_VIEWERS = 20
LIVE_VIEWER_TIMEOUT_S = 15.0
LIVE_SESSION_RETENTION_S = 30.0 * 60.0
LIVE_MAX_RETAINED_SESSIONS = 256

LIVE_TITLE_MAX = 120
LIVE_OBJECT_TYPE_MAX = 60
LIVE_DISTANCE_MAX = 60
LIVE_DESCRIPTION_MAX = 2_000

LIVE_CODE_REVOKED = "LIVE_REVOKED"
LIVE_CODE_PAUSED = "LIVE_PAUSED"
LIVE_CODE_INVALID_SOURCE = "LIVE_INVALID_SOURCE"
LIVE_CODE_FORBIDDEN_SOURCE = "LIVE_SOURCE_FORBIDDEN"
LIVE_CODE_LIMIT_REACHED = "LIVE_LIMIT_REACHED"

LIVE_SOURCE_MODES: Dict[str, Tuple[List[str], str]] = {
    "main": (["main"], "main"),
    "stack": (["stack"], "stack"),
    "compare": (["main", "stack"], "main"),
}


@dataclasses.dataclass(frozen=True)
class LiveConfig:
    source_mode: str = "compare"
    title: str = "M42 猎户座大星云"
    object_type: str = "发射星云"
    distance: str = "约 1,350 光年"
    description: str = "Plain text."
    show_viewer_count: bool = False
    show_stack_stats: bool = False
    allow_save_preview: bool = False
    stack_count: int = 0
    total_exposure_seconds: float = 0.0


@dataclasses.dataclass(frozen=True)
class LiveFrame:
    seq: int
    jpeg: bytes
    captured_at_ms: int


@dataclasses.dataclass
class LiveSession:
    session_id: str
    generation: int
    last_seen_s: float


@dataclasses.dataclass(frozen=True)
class LiveOpenOutcome:
    kind: str  # "opened" | "invalid" | "capacity"
    session_id: Optional[str] = None
    generation: Optional[int] = None


@dataclasses.dataclass(frozen=True)
class LiveFrameOutcome:
    status: int
    code: Optional[str] = None
    jpeg: Optional[bytes] = None
    headers: Dict[str, str] = dataclasses.field(default_factory=dict)


def _normalize_text(raw: Any, max_chars: int) -> str:
    text = str(raw or "").replace("\r\n", "\n").replace("\r", "\n").replace("\t", " ")
    cleaned = "".join(ch for ch in text if ch == "\n" or ord(ch) >= 32).strip()
    return cleaned[:max_chars].rstrip()


def _normalize_config(config: LiveConfig) -> LiveConfig:
    mode = str(config.source_mode or "").strip().lower()
    if mode not in LIVE_SOURCE_MODES:
        raise ValueError(f"unsupported Live source mode: {config.source_mode!r}")
    seconds = float(config.total_exposure_seconds)
    if not math.isfinite(seconds) or seconds < 0.0:
        seconds = 0.0
    return LiveConfig(
        source_mode=mode,
        title=_normalize_text(config.title, LIVE_TITLE_MAX),
        object_type=_normalize_text(config.object_type, LIVE_OBJECT_TYPE_MAX),
        distance=_normalize_text(config.distance, LIVE_DISTANCE_MAX),
        description=_normalize_text(config.description, LIVE_DESCRIPTION_MAX),
        show_viewer_count=bool(config.show_viewer_count),
        show_stack_stats=bool(config.show_stack_stats),
        allow_save_preview=bool(config.allow_save_preview),
        stack_count=max(0, int(config.stack_count)),
        total_exposure_seconds=seconds,
    )


class LiveBroadcastState:
    """Thread-safe Host-side public Live state and indigo_live session registry."""

    def __init__(
        self,
        *,
        max_viewers: int = LIVE_MAX_VIEWERS,
        viewer_timeout_s: float = LIVE_VIEWER_TIMEOUT_S,
        session_retention_s: float = LIVE_SESSION_RETENTION_S,
        max_retained_sessions: int = LIVE_MAX_RETAINED_SESSIONS,
        clock=time.monotonic,
    ) -> None:
        self.lock = threading.RLock()
        self.clock = clock
        self.max_viewers = max(0, int(max_viewers))
        self.viewer_timeout_s = max(0.0, float(viewer_timeout_s))
        self.session_retention_s = max(
            self.viewer_timeout_s,
            max(0.0, float(session_retention_s)),
        )
        self.max_retained_sessions = max(
            1,
            self.max_viewers,
            int(max_retained_sessions),
        )
        self.status = "STOPPED"
        self.generation = 0
        self.watch_code: Optional[str] = None
        self.config = _normalize_config(LiveConfig())
        self.frames: Dict[str, LiveFrame] = {}
        self.sessions: Dict[str, LiveSession] = {}
        self._session_counter = 0

        self.open_log: List[Dict[str, Any]] = []
        self.state_log: List[Dict[str, Any]] = []
        self.frame_log: List[Dict[str, Any]] = []
        self.private_visits: List[Dict[str, str]] = []

    def configure(self, **changes: Any) -> LiveConfig:
        with self.lock:
            allowed = {f.name for f in dataclasses.fields(LiveConfig)}
            unknown = set(changes) - allowed
            if unknown:
                raise ValueError(f"unknown Live config fields: {sorted(unknown)}")
            self.config = _normalize_config(dataclasses.replace(self.config, **changes))
            return self.config

    def start(self, *, config: Optional[LiveConfig] = None, watch_code: Optional[str] = None) -> bool:
        with self.lock:
            self._cleanup_locked(self.clock())
            changed = False
            if self.status == "STOPPED":
                self.generation += 1
                code = watch_code or f"watch-code-{self.generation}"
                if not code or any(ch.isspace() or ord(ch) < 32 for ch in code):
                    raise ValueError("watch code must be non-empty printable text")
                self.watch_code = code
                self.sessions.clear()
                self.status = "LIVE"
                changed = True
            elif self.status == "PAUSED":
                self.status = "LIVE"
                changed = True
            if config is not None:
                self.config = _normalize_config(config)
            return changed

    def pause(self) -> bool:
        with self.lock:
            self._prune_locked()
            if self.status != "LIVE":
                return False
            self.status = "PAUSED"
            return True

    def resume(self) -> bool:
        with self.lock:
            self._prune_locked()
            if self.status != "PAUSED":
                return False
            self.status = "LIVE"
            return True

    def stop(self) -> bool:
        with self.lock:
            if self.status == "STOPPED":
                return False
            self.status = "STOPPED"
            self.generation += 1
            self.watch_code = None
            self.sessions.clear()
            return True

    def rotate_watch_code(self, watch_code: Optional[str] = None) -> str:
        with self.lock:
            self.generation += 1
            code = watch_code or f"watch-code-{self.generation}"
            if not code or any(ch.isspace() or ord(ch) < 32 for ch in code):
                raise ValueError("watch code must be non-empty printable text")
            self.watch_code = code
            self.sessions.clear()
            return code

    def set_frame(
        self,
        source: str,
        seq: int,
        jpeg: bytes,
        *,
        captured_at_ms: Optional[int] = None,
    ) -> LiveFrame:
        if source not in ("main", "stack"):
            raise ValueError(f"unsupported frame source: {source!r}")
        if seq <= 0:
            raise ValueError("frame sequence must be positive")
        if not jpeg:
            raise ValueError("JPEG bytes are required")
        frame = LiveFrame(
            seq=int(seq),
            jpeg=bytes(jpeg),
            captured_at_ms=int(captured_at_ms if captured_at_ms is not None else time.time() * 1000),
        )
        with self.lock:
            self.frames[source] = frame
        return frame

    def clear_frame(self, source: str) -> None:
        with self.lock:
            self.frames.pop(source, None)

    def open_session(self, code: Optional[str], existing_session_id: Optional[str]) -> LiveOpenOutcome:
        with self.lock:
            now = self.clock()
            self._cleanup_locked(now)
            expected = self.watch_code
            valid_code = (
                self.status != "STOPPED"
                and expected is not None
                and code is not None
                and len(code) <= 256
                and hmac.compare_digest(expected.encode("utf-8"), code.encode("utf-8"))
            )
            if not valid_code:
                self.open_log.append({"status": 401, "outcome": "invalid"})
                return LiveOpenOutcome("invalid")

            if existing_session_id:
                existing = self.sessions.get(existing_session_id)
                if (
                    existing is not None
                    and existing.generation == self.generation
                    and self._touch_locked(existing_session_id, now) is not None
                ):
                    self.open_log.append(
                        {
                            "status": 303,
                            "outcome": "opened",
                            "reused": True,
                            "generation": self.generation,
                            "location": "/live",
                            "set_cookie": (
                                f"{LIVE_COOKIE}={existing.session_id}; "
                                "Path=/; HttpOnly; SameSite=Strict"
                            ),
                        }
                    )
                    return LiveOpenOutcome("opened", existing.session_id, self.generation)

            if self._active_count_locked(now) >= self.max_viewers:
                self.open_log.append({"status": 503, "outcome": "capacity"})
                return LiveOpenOutcome("capacity")

            required_retained = len(self.sessions) - self.max_retained_sessions + 1
            if required_retained > 0:
                evicted = self._evict_oldest_dormant_locked(now, required_retained)
                if evicted < required_retained:
                    self.open_log.append({"status": 503, "outcome": "capacity"})
                    return LiveOpenOutcome("capacity")

            self._session_counter += 1
            session_id = f"live-session-{self._session_counter}"
            self.sessions[session_id] = LiveSession(
                session_id=session_id,
                generation=self.generation,
                last_seen_s=now,
            )
            self.open_log.append(
                {
                    "status": 303,
                    "outcome": "opened",
                    "reused": False,
                    "generation": self.generation,
                    "location": "/live",
                    "set_cookie": (
                        f"{LIVE_COOKIE}={session_id}; "
                        "Path=/; HttpOnly; SameSite=Strict"
                    ),
                }
            )
            return LiveOpenOutcome("opened", session_id, self.generation)

    def handle_state(self, session_id: Optional[str]) -> Tuple[int, Dict[str, Any]]:
        with self.lock:
            now = self.clock()
            self._cleanup_locked(now)
            session = self._touch_locked(session_id, now)
            if session is None:
                self.state_log.append({"status": 401, "generation": self.generation, "broadcast_status": self.status})
                return 401, {"ok": False, "code": LIVE_CODE_REVOKED}
            active_viewers = self._active_count_locked(now)
            payload = self._state_payload_locked(now)
            self.state_log.append(
                {
                    "status": 200,
                    "generation": self.generation,
                    "broadcast_status": self.status,
                    "viewer_count": active_viewers,
                    "source_mode": self.config.source_mode,
                }
            )
            return 200, payload

    def handle_frame(
        self,
        session_id: Optional[str],
        source_values: Optional[Sequence[str]],
    ) -> LiveFrameOutcome:
        with self.lock:
            now = self.clock()
            self._cleanup_locked(now)
            session = self._touch_locked(session_id, now)
            if session is None:
                return self._frame_result(401, None, LIVE_CODE_REVOKED)

            if source_values is None or len(source_values) != 1 or not str(source_values[0]).strip():
                return self._frame_result(400, None, LIVE_CODE_INVALID_SOURCE)
            source = str(source_values[0]).strip().lower()
            public_sources = LIVE_SOURCE_MODES[self.config.source_mode][0]
            if source not in ("main", "stack"):
                return self._frame_result(400, None, LIVE_CODE_INVALID_SOURCE)
            if source not in public_sources:
                return self._frame_result(403, source, LIVE_CODE_FORBIDDEN_SOURCE)
            if self.status == "PAUSED":
                return self._frame_result(409, source, LIVE_CODE_PAUSED)

            frame = self.frames.get(source)
            generation = self.generation
            if frame is None:
                self.frame_log.append(
                    {
                        "status": 204,
                        "source": source,
                        "generation": generation,
                        "frame_seq": 0,
                    }
                )
                return LiveFrameOutcome(
                    status=204,
                    headers={LIVE_GENERATION_HEADER: str(generation)},
                )

            self.frame_log.append(
                {
                    "status": 200,
                    "source": source,
                    "generation": generation,
                    "frame_seq": frame.seq,
                }
            )
            return LiveFrameOutcome(
                status=200,
                jpeg=frame.jpeg,
                headers={
                    "ETag": f'"{frame.seq}"',
                    LIVE_GENERATION_HEADER: str(generation),
                },
            )

    def record_private_visit(self, method: str, uri: str) -> None:
        with self.lock:
            self.private_visits.append({"method": method, "uri": uri})

    def snapshot_open_log(self) -> List[Dict[str, Any]]:
        with self.lock:
            return [dict(item) for item in self.open_log]

    def snapshot_state_log(self) -> List[Dict[str, Any]]:
        with self.lock:
            return [dict(item) for item in self.state_log]

    def snapshot_frame_log(self) -> List[Dict[str, Any]]:
        with self.lock:
            return [dict(item) for item in self.frame_log]

    def snapshot_private_visits(self) -> List[Dict[str, str]]:
        with self.lock:
            return [dict(item) for item in self.private_visits]

    def viewer_count(self) -> int:
        with self.lock:
            return self._cleanup_locked(self.clock())

    def retained_session_count(self) -> int:
        with self.lock:
            self._cleanup_locked(self.clock())
            return len(self.sessions)

    def _frame_result(self, status: int, source: Optional[str], code: str) -> LiveFrameOutcome:
        self.frame_log.append(
            {
                "status": status,
                "source": source,
                "generation": self.generation,
                "frame_seq": 0,
            }
        )
        return LiveFrameOutcome(status=status, code=code)

    def _touch_locked(self, session_id: Optional[str], now: float) -> Optional[LiveSession]:
        if self.status == "STOPPED" or not session_id:
            return None
        session = self.sessions.get(session_id)
        if session is None or session.generation != self.generation:
            return None
        if (
            not self._is_active_locked(session, now)
            and self._active_count_locked(now) >= self.max_viewers
        ):
            return None
        session.last_seen_s = now
        return session

    def _prune_locked(self, now: Optional[float] = None) -> int:
        return self._cleanup_locked(self.clock() if now is None else now)

    def _cleanup_locked(self, now: float) -> int:
        expired = [
            sid
            for sid, session in self.sessions.items()
            if not self._is_retained_locked(session, now)
        ]
        for sid in expired:
            self.sessions.pop(sid, None)
        overflow = len(self.sessions) - self.max_retained_sessions
        if overflow > 0:
            self._evict_oldest_dormant_locked(now, overflow)
        return self._active_count_locked(now)

    def _active_count_locked(self, now: float) -> int:
        return sum(
            1
            for session in self.sessions.values()
            if self._is_active_locked(session, now)
        )

    def _is_active_locked(self, session: LiveSession, now: float) -> bool:
        if self.viewer_timeout_s <= 0.0:
            return False
        elapsed = now - session.last_seen_s
        return 0.0 <= elapsed < self.viewer_timeout_s

    def _is_retained_locked(self, session: LiveSession, now: float) -> bool:
        if self.session_retention_s <= 0.0:
            return False
        elapsed = now - session.last_seen_s
        return 0.0 <= elapsed < self.session_retention_s

    def _evict_oldest_dormant_locked(self, now: float, count: int) -> int:
        if count <= 0:
            return 0
        dormant = sorted(
            (
                session
                for session in self.sessions.values()
                if not self._is_active_locked(session, now)
            ),
            key=lambda session: session.last_seen_s,
        )
        removed = 0
        for session in dormant:
            if removed >= count:
                break
            self.sessions.pop(session.session_id, None)
            removed += 1
        return removed

    def _state_payload_locked(self, now: Optional[float] = None) -> Dict[str, Any]:
        public_sources, default_source = LIVE_SOURCE_MODES[self.config.source_mode]
        current = self.clock() if now is None else now

        def frame_json(source: str) -> Dict[str, int]:
            frame = self.frames.get(source)
            return {
                "frameSeq": frame.seq if frame is not None else 0,
                "capturedAtMs": frame.captured_at_ms if frame is not None else 0,
            }

        payload: Dict[str, Any] = {
            "ok": True,
            "serverTimeMs": int(time.time() * 1000),
            "broadcast": {
                "generation": self.generation,
                "status": self.status,
                "defaultSource": default_source,
                "publicSources": list(public_sources),
                "title": self.config.title,
                "objectType": self.config.object_type,
                "distance": self.config.distance,
                "description": self.config.description,
                "frames": {source: frame_json(source) for source in public_sources},
            },
            "showViewerCount": self.config.show_viewer_count,
            "showStackStats": self.config.show_stack_stats,
            "allowSavePreview": self.config.allow_save_preview,
        }
        if self.config.show_viewer_count:
            payload["viewerCount"] = self._active_count_locked(current)
        if self.config.show_stack_stats:
            payload["stackCount"] = self.config.stack_count
            payload["totalExposureSeconds"] = self.config.total_exposure_seconds
        return payload


class MockLiveHost(MockRemoteHost):
    """Loopback HTTP server combining strict-CSP Wasm assets and public Live routes."""

    def __init__(
        self,
        dist_dir,
        *,
        stellarium_dir=None,
        host: str = "127.0.0.1",
        port: int = 0,
        live: Optional[LiveBroadcastState] = None,
    ) -> None:
        self.live = live or LiveBroadcastState()
        super().__init__(
            dist_dir,
            stellarium_dir=stellarium_dir,
            host=host,
            port=port,
        )

    def live_entry_url(self, code: Optional[str] = None) -> str:
        selected = self.live.watch_code if code is None else code
        if selected is None:
            return f"{self.base_url}/live"
        encoded = urllib.parse.quote(selected, safe="")
        return f"{self.base_url}/live?code={encoded}"

    def _make_handler(self):
        base_handler = super()._make_handler()
        host_ref = self

        class Handler(base_handler):
            def _live_session_id(self) -> Optional[str]:
                cookie = self.headers.get("Cookie", "")
                for part in cookie.split(";"):
                    item = part.strip()
                    if item.startswith(f"{LIVE_COOKIE}="):
                        value = item.split("=", 1)[1].strip()
                        if value:
                            return value
                return None

            def _send_live_error(self, status: int, code: str) -> None:
                self._send_json(status, {"ok": False, "code": code})

            def do_GET(self) -> None:
                parsed = urllib.parse.urlsplit(self.path)
                uri = parsed.path
                query = urllib.parse.parse_qs(parsed.query, keep_blank_values=True)

                if uri == "/live":
                    if "code" not in query:
                        self._serve_asset("index.html")
                        return
                    raw_codes = query.get("code") or []
                    code = raw_codes[0] if len(raw_codes) == 1 else None
                    outcome = host_ref.live.open_session(code, self._live_session_id())
                    if outcome.kind == "opened":
                        session_id = outcome.session_id or ""
                        self._send_bytes(
                            303,
                            "text/plain; charset=utf-8",
                            b"",
                            extra_headers={
                                "Location": "/live",
                                "Set-Cookie": (
                                    f"{LIVE_COOKIE}={session_id}; "
                                    "Path=/; HttpOnly; SameSite=Strict"
                                ),
                            },
                            no_store=True,
                        )
                    elif outcome.kind == "capacity":
                        self._send_live_error(503, LIVE_CODE_LIMIT_REACHED)
                    else:
                        self._send_live_error(401, LIVE_CODE_REVOKED)
                    return

                if uri == "/api/v1/live/state":
                    status, payload = host_ref.live.handle_state(self._live_session_id())
                    self._send_json(status, payload)
                    return

                if uri == "/api/v1/live/frame.jpg":
                    result = host_ref.live.handle_frame(
                        self._live_session_id(),
                        query.get("source"),
                    )
                    if result.status == 200 and result.jpeg is not None:
                        self._send_bytes(
                            200,
                            "image/jpeg",
                            result.jpeg,
                            extra_headers=result.headers,
                            no_store=True,
                        )
                    elif result.status == 204:
                        self._send_bytes(
                            204,
                            "text/plain; charset=utf-8",
                            b"",
                            extra_headers=result.headers,
                            no_store=True,
                        )
                    else:
                        self._send_live_error(result.status, result.code or LIVE_CODE_REVOKED)
                    return

                if uri.startswith("/api/v1/") or uri == "/session":
                    host_ref.live.record_private_visit("GET", uri)
                super().do_GET()

            def do_POST(self) -> None:
                parsed = urllib.parse.urlsplit(self.path)
                if parsed.path.startswith("/api/v1/") or parsed.path == "/session":
                    host_ref.live.record_private_visit("POST", parsed.path)
                super().do_POST()

        return Handler
