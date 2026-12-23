#!/usr/bin/env python3
"""Zero-dependency Chrome DevTools Protocol (CDP) driver for Web remote tests.

Uses only Python 3.9+ stdlib (socket, hashlib, struct, subprocess, threading, json)
to launch local Chrome/Chromium in headless or headed mode, attach via flattened
CDP sessions, isolate cookies via BrowserContexts, inspect Compose Web (Skiko)
accessibility/DOM semantics, and dispatch real mouse/touch/focus events.
"""

from __future__ import annotations

import base64
import dataclasses
import hashlib
import http.client
import json
import os
import pathlib
import queue
import re
import shutil
import socket
import struct
import subprocess
import tempfile
import threading
import time
import urllib.parse
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Tuple

_WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"


class CdpError(RuntimeError):
    """Raised when a CDP command fails or times out."""


def find_chrome_executable(explicit: Optional[str] = None) -> pathlib.Path:
    """Locate a local Chromium/Chrome/Edge executable without installing anything."""
    candidates: List[str] = []
    if explicit:
        candidates.append(explicit)
    for env_key in ("INDIGO_CHROME_PATH", "CHROME_PATH", "CHROMIUM_PATH"):
        val = os.environ.get(env_key)
        if val:
            candidates.append(val)

    if os.name == "nt":
        local_app = os.environ.get("LOCALAPPDATA", "")
        prog_files = os.environ.get("PROGRAMFILES", r"C:\Program Files")
        prog_x86 = os.environ.get("PROGRAMFILES(X86)", r"C:\Program Files (x86)")
        candidates.extend(
            [
                os.path.join(prog_files, "Google", "Chrome", "Application", "chrome.exe"),
                os.path.join(prog_x86, "Google", "Chrome", "Application", "chrome.exe"),
                os.path.join(local_app, "Google", "Chrome", "Application", "chrome.exe"),
                os.path.join(prog_files, "Chromium", "Application", "chrome.exe"),
                os.path.join(prog_files, "Microsoft", "Edge", "Application", "msedge.exe"),
                os.path.join(prog_x86, "Microsoft", "Edge", "Application", "msedge.exe"),
            ]
        )
    else:
        candidates.extend(
            [
                "/usr/bin/google-chrome",
                "/usr/bin/chromium",
                "/usr/bin/chromium-browser",
                "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            ]
        )

    for name in ("chrome", "google-chrome", "chromium", "chromium-browser", "msedge"):
        found = shutil.which(name)
        if found:
            candidates.append(found)

    for raw in candidates:
        if not raw:
            continue
        p = pathlib.Path(raw)
        if p.is_file():
            return p

    raise FileNotFoundError(
        "No local Chrome/Chromium/Edge binary found. Pass --chrome <path> or set CHROME_PATH."
    )


class _RawWebSocket:
    """Minimal RFC 6455 text WebSocket client over TCP (localhost CDP)."""

    def __init__(self, ws_url: str, timeout: float = 15.0) -> None:
        parsed = urllib.parse.urlsplit(ws_url)
        if parsed.scheme != "ws":
            raise CdpError(f"Unsupported WebSocket scheme: {ws_url}")
        host = parsed.hostname or "127.0.0.1"
        port = parsed.port or 80
        path = parsed.path or "/"
        if parsed.query:
            path = f"{path}?{parsed.query}"

        sock = socket.create_connection((host, port), timeout=timeout)
        sock.settimeout(timeout)

        key = base64.b64encode(os.urandom(16)).decode("ascii")
        expected_accept = base64.b64encode(
            hashlib.sha1((key + _WS_GUID).encode("ascii")).digest()
        ).decode("ascii")

        handshake = (
            f"GET {path} HTTP/1.1\r\n"
            f"Host: {host}:{port}\r\n"
            f"Upgrade: websocket\r\n"
            f"Connection: Upgrade\r\n"
            f"Sec-WebSocket-Key: {key}\r\n"
            f"Sec-WebSocket-Version: 13\r\n\r\n"
        ).encode("ascii")
        sock.sendall(handshake)

        buf = bytearray()
        while b"\r\n\r\n" not in buf:
            chunk = sock.recv(4096)
            if not chunk:
                sock.close()
                raise CdpError("Connection closed during WebSocket handshake")
            buf.extend(chunk)

        sep = buf.index(b"\r\n\r\n")
        header_bytes = bytes(buf[:sep])
        self._leftover = bytearray(buf[sep + 4 :])

        lines = header_bytes.decode("iso-8859-1").split("\r\n")
        if not lines or "101" not in lines[0]:
            sock.close()
            raise CdpError(f"WebSocket upgrade rejected: {lines[0] if lines else '<empty>'}")
        headers: Dict[str, str] = {}
        for line in lines[1:]:
            if ":" in line:
                k, v = line.split(":", 1)
                headers[k.strip().lower()] = v.strip()
        if headers.get("sec-websocket-accept") != expected_accept:
            sock.close()
            raise CdpError("WebSocket Sec-WebSocket-Accept mismatch")

        sock.settimeout(None)
        self._sock = sock
        self._send_lock = threading.Lock()
        self._closed = False

    def _recv_exact(self, n: int) -> bytes:
        out = bytearray()
        if self._leftover:
            take = min(n, len(self._leftover))
            out.extend(self._leftover[:take])
            del self._leftover[:take]
        while len(out) < n:
            chunk = self._sock.recv(max(4096, n - len(out)))
            if not chunk:
                raise EOFError("WebSocket closed")
            need = n - len(out)
            if len(chunk) <= need:
                out.extend(chunk)
            else:
                out.extend(chunk[:need])
                self._leftover.extend(chunk[need:])
        return bytes(out)

    def _send_frame(self, opcode: int, payload: bytes) -> None:
        mask = os.urandom(4)
        length = len(payload)
        header = bytearray()
        header.append(0x80 | (opcode & 0x0F))
        if length < 126:
            header.append(0x80 | length)
        elif length < 65536:
            header.append(0x80 | 126)
            header.extend(struct.pack("!H", length))
        else:
            header.append(0x80 | 127)
            header.extend(struct.pack("!Q", length))
        header.extend(mask)
        masked = bytes(b ^ mask[i & 3] for i, b in enumerate(payload))
        with self._send_lock:
            if self._closed:
                raise CdpError("WebSocket is closed")
            self._sock.sendall(bytes(header) + masked)

    def send_text(self, text: str) -> None:
        self._send_frame(0x1, text.encode("utf-8"))

    def recv_text(self) -> Optional[str]:
        fragments: List[bytes] = []
        active_opcode: Optional[int] = None
        while True:
            b1, b2 = self._recv_exact(2)
            fin = (b1 & 0x80) != 0
            opcode = b1 & 0x0F
            masked = (b2 & 0x80) != 0
            length = b2 & 0x7F
            if length == 126:
                length = struct.unpack("!H", self._recv_exact(2))[0]
            elif length == 127:
                length = struct.unpack("!Q", self._recv_exact(8))[0]
            mask_key = self._recv_exact(4) if masked else b""
            payload = self._recv_exact(length) if length else b""
            if masked:
                payload = bytes(b ^ mask_key[i & 3] for i, b in enumerate(payload))

            if opcode == 0x8:  # Close
                return None
            if opcode == 0x9:  # Ping -> Pong
                try:
                    self._send_frame(0xA, payload)
                except Exception:
                    pass
                continue
            if opcode == 0xA:  # Pong
                continue

            if opcode != 0x0:
                active_opcode = opcode
                fragments = [payload]
            else:
                fragments.append(payload)

            if fin:
                data = b"".join(fragments)
                if active_opcode == 0x1:
                    return data.decode("utf-8", errors="replace")
                return data.decode("utf-8", errors="replace")

    def close(self) -> None:
        with self._send_lock:
            if self._closed:
                return
            self._closed = True
            try:
                self._sock.shutdown(socket.SHUT_RDWR)
            except Exception:
                pass
            try:
                self._sock.close()
            except Exception:
                pass


class CdpConnection:
    """Thread-safe multiplexed CDP connection supporting flattened Target sessions."""

    def __init__(self, ws_url: str) -> None:
        self._ws = _RawWebSocket(ws_url)
        self._lock = threading.Lock()
        self._next_id = 1
        self._pending: Dict[int, Tuple[threading.Event, Dict[str, Any]]] = {}
        self._listeners: List[Callable[[Dict[str, Any]], None]] = []
        self._closed = False
        self._reader = threading.Thread(target=self._read_loop, daemon=True)
        self._reader.start()

    def add_listener(self, fn: Callable[[Dict[str, Any]], None]) -> None:
        with self._lock:
            self._listeners.append(fn)

    def remove_listener(self, fn: Callable[[Dict[str, Any]], None]) -> None:
        with self._lock:
            if fn in self._listeners:
                self._listeners.remove(fn)

    def _read_loop(self) -> None:
        try:
            while True:
                raw = self._ws.recv_text()
                if raw is None:
                    break
                msg = json.loads(raw)
                msg_id = msg.get("id")
                if msg_id is not None:
                    with self._lock:
                        entry = self._pending.pop(msg_id, None)
                    if entry is not None:
                        ev, box = entry
                        box["msg"] = msg
                        ev.set()
                else:
                    with self._lock:
                        listeners = list(self._listeners)
                    for fn in listeners:
                        try:
                            fn(msg)
                        except Exception:
                            pass
        except Exception:
            pass
        finally:
            with self._lock:
                self._closed = True
                for ev, box in self._pending.values():
                    box["error"] = "CDP connection closed"
                    ev.set()
                self._pending.clear()

    def send(
        self,
        method: str,
        params: Optional[Dict[str, Any]] = None,
        *,
        session_id: Optional[str] = None,
        timeout: float = 20.0,
    ) -> Dict[str, Any]:
        ev = threading.Event()
        box: Dict[str, Any] = {}
        with self._lock:
            if self._closed:
                raise CdpError(f"CDP connection already closed while calling {method}")
            cmd_id = self._next_id
            self._next_id += 1
            self._pending[cmd_id] = (ev, box)

        payload: Dict[str, Any] = {"id": cmd_id, "method": method}
        if params:
            payload["params"] = params
        if session_id:
            payload["sessionId"] = session_id

        self._ws.send_text(json.dumps(payload, separators=(",", ":")))
        if not ev.wait(timeout):
            with self._lock:
                self._pending.pop(cmd_id, None)
            raise CdpError(f"CDP command timed out after {timeout:.1f}s: {method}")

        if "error" in box:
            raise CdpError(f"{method}: {box['error']}")
        msg = box["msg"]
        if "error" in msg:
            err = msg["error"]
            raise CdpError(f"CDP {method} failed ({err.get('code')}): {err.get('message')}")
        return msg.get("result") or {}

    def close(self) -> None:
        self._ws.close()
        self._reader.join(timeout=2.0)


@dataclasses.dataclass
class UiTarget:
    label: str
    x: float
    y: float
    left: float
    top: float
    width: float
    height: float
    disabled: bool
    source: str


_SHADOW_SCAN_JS = r"""
((candidates, opts) => {
  const exact = !!opts.exact;
  const visibleOnly = opts.visibleOnly !== false;
  const wantNorm = candidates.map(s => String(s).trim().toLowerCase()).filter(Boolean);
  const results = [];
  const seen = new Set();

  function visit(root) {
    if (!root || seen.has(root)) return;
    seen.add(root);
    const nodes = root.querySelectorAll ? root.querySelectorAll('*') : [];
    for (const el of nodes) {
      if (el.shadowRoot) visit(el.shadowRoot);
      const ariaLabel = (el.getAttribute && el.getAttribute('aria-label')) || '';
      const title = (el.getAttribute && el.getAttribute('title')) || '';
      const role = (el.getAttribute && el.getAttribute('role')) || '';
      const ariaDisabled = (el.getAttribute && el.getAttribute('aria-disabled')) || '';
      const tag = (el.tagName || '').toLowerCase();
      let directText = '';
      if (el.childNodes && el.childNodes.length <= 4) {
        directText = (el.innerText || el.textContent || '').trim();
      }
      const haystack = [ariaLabel, title, directText].filter(Boolean);
      if (haystack.length === 0) continue;

      let matchedText = null;
      let matchRank = 99;
      for (const h of haystack) {
        const hn = h.trim().toLowerCase();
        for (const w of wantNorm) {
          if (hn === w) {
            matchedText = h.trim();
            matchRank = Math.min(matchRank, ariaLabel.trim().toLowerCase() === w ? 0 : 1);
            break;
          } else if (!exact && hn.includes(w)) {
            matchedText = h.trim();
            matchRank = Math.min(matchRank, ariaLabel.trim().toLowerCase().includes(w) ? 2 : 3);
          }
        }
      }
      if (matchedText === null) continue;

      const rect = el.getBoundingClientRect();
      if (visibleOnly && (rect.width < 2 || rect.height < 2)) continue;
      const disabled = ariaDisabled === 'true' || !!el.disabled;
      results.push({
        label: matchedText,
        role,
        tag,
        left: rect.left,
        top: rect.top,
        width: rect.width,
        height: rect.height,
        x: rect.left + rect.width / 2,
        y: rect.top + rect.height / 2,
        disabled,
        rank: matchRank,
        area: rect.width * rect.height
      });
    }
  }
  visit(document);
  results.sort((a, b) => (a.rank - b.rank) || (a.area - b.area));
  return results;
})
"""

_ENABLE_A11Y_JS = r"""
(() => {
  const seen = new Set();
  const clicked = [];
  function visit(root) {
    if (!root || seen.has(root)) return;
    seen.add(root);
    const nodes = root.querySelectorAll ? root.querySelectorAll('*') : [];
    for (const el of nodes) {
      if (el.shadowRoot) visit(el.shadowRoot);
      const label = ((el.getAttribute && el.getAttribute('aria-label')) || el.textContent || '').trim().toLowerCase();
      if (
        (el.tagName === 'BUTTON' || (el.getAttribute && el.getAttribute('role') === 'button')) &&
        (label.includes('enable accessibility') || label.includes('accessibility'))
      ) {
        try { el.click(); clicked.push(label); } catch (e) {}
      }
    }
  }
  visit(document);
  return clicked;
})()
"""

_ACTIONABLE_ROLES = frozenset(
    {
        "button",
        "tab",
        "checkbox",
        "switch",
        "radio",
        "menuitem",
        "menuitemcheckbox",
        "menuitemradio",
        "link",
        "option",
        "slider",
        "textbox",
        "combobox",
        "searchbox",
        "spinbutton",
    }
)
_ACTIONABLE_TAGS = frozenset({"button", "a", "input", "select", "option", "textarea", "summary"})


def _is_actionable(role: Any, tag: Any = "") -> bool:
    role_text = str(role or "").strip().lower()
    tag_text = str(tag or "").strip().lower()
    return role_text in _ACTIONABLE_ROLES or tag_text in _ACTIONABLE_TAGS


class PageSession:
    """High-level controller for one Chromium tab attached via CDP."""

    def __init__(
        self,
        conn: CdpConnection,
        target_id: str,
        session_id: str,
        browser_context_id: Optional[str],
        viewport: Tuple[int, int] = (1280, 900),
    ) -> None:
        self.conn = conn
        self.target_id = target_id
        self.session_id = session_id
        self.browser_context_id = browser_context_id
        self.viewport = viewport

        self.console_errors: List[str] = []
        self.page_exceptions: List[str] = []
        self.csp_violations: List[str] = []
        self.network_responses: List[Dict[str, Any]] = []
        self.failed_requests: List[Dict[str, Any]] = []
        self._events_lock = threading.Lock()
        self._load_event = threading.Event()

        self._conn_listener = self._on_event
        self.conn.add_listener(self._conn_listener)

        self.send("Page.enable")
        self.send("Runtime.enable")
        self.send("DOM.enable")
        self.send("Accessibility.enable")
        self.send("Network.enable")
        self.send("Log.enable")
        self.send(
            "Emulation.setDeviceMetricsOverride",
            {
                "width": viewport[0],
                "height": viewport[1],
                "deviceScaleFactor": 1,
                "mobile": False,
            },
        )
        # Ensure window focus starts true for this tab.
        self.send("Emulation.setFocusEmulationEnabled", {"enabled": True})

    def send(
        self, method: str, params: Optional[Dict[str, Any]] = None, *, timeout: float = 20.0
    ) -> Dict[str, Any]:
        return self.conn.send(method, params, session_id=self.session_id, timeout=timeout)

    def _on_event(self, msg: Dict[str, Any]) -> None:
        if msg.get("sessionId") != self.session_id:
            return
        method = msg.get("method", "")
        params = msg.get("params") or {}

        with self._events_lock:
            if method == "Page.loadEventFired":
                self._load_event.set()
            elif method == "Runtime.exceptionThrown":
                details = params.get("exceptionDetails") or {}
                text = details.get("text") or ""
                exc = details.get("exception") or {}
                desc = exc.get("description") or exc.get("value") or ""
                full = f"{text}: {desc}".strip(": ")
                self.page_exceptions.append(full)
                if "content security policy" in full.lower():
                    self.csp_violations.append(full)
            elif method == "Runtime.consoleAPICalled":
                ctype = params.get("type", "")
                args = params.get("args") or []
                rendered = " ".join(
                    str(a.get("value") if "value" in a else a.get("description", ""))
                    for a in args
                )
                if "content security policy" in rendered.lower():
                    self.csp_violations.append(rendered)
                if ctype == "error":
                    self.console_errors.append(rendered)
            elif method == "Log.entryAdded":
                entry = params.get("entry") or {}
                text = str(entry.get("text") or "")
                source = str(entry.get("source") or "")
                level = str(entry.get("level") or "")
                if source == "security" or "content security policy" in text.lower():
                    self.csp_violations.append(text)
                elif level == "error":
                    self.console_errors.append(f"[{source}] {text}")
            elif method == "Network.responseReceived":
                resp = params.get("response") or {}
                rec = {
                    "url": resp.get("url", ""),
                    "status": resp.get("status", 0),
                    "mimeType": resp.get("mimeType", ""),
                    "headers": {
                        k.lower(): v for k, v in (resp.get("headers") or {}).items()
                    },
                }
                self.network_responses.append(rec)
            elif method == "Network.loadingFailed":
                self.failed_requests.append(
                    {
                        "requestId": params.get("requestId", ""),
                        "errorText": params.get("errorText", ""),
                        "canceled": bool(params.get("canceled", False)),
                        "type": params.get("type", ""),
                    }
                )

    def navigate(self, url: str, *, wait_load_s: float = 20.0) -> None:
        self._load_event.clear()
        res = self.send("Page.navigate", {"url": url})
        if res.get("errorText"):
            raise CdpError(f"Page.navigate failed for {url}: {res['errorText']}")
        self._load_event.wait(wait_load_s)

    def set_viewport(self, width: int, height: int, *, timeout: float = 5.0) -> None:
        """Apply desktop device metrics and wait until the page observes them."""
        self.send(
            "Emulation.setDeviceMetricsOverride",
            {
                "width": width,
                "height": height,
                "deviceScaleFactor": 1,
                "mobile": False,
            },
        )
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            size = self.evaluate("[window.innerWidth, window.innerHeight]")
            if isinstance(size, list) and len(size) == 2:
                try:
                    if int(size[0]) == width and int(size[1]) == height:
                        self.viewport = (width, height)
                        return
                except (TypeError, ValueError):
                    pass
            time.sleep(0.05)
        raise TimeoutError(f"Timed out waiting for viewport {width}x{height}")

    def evaluate(self, expression: str, *, await_promise: bool = False) -> Any:
        res = self.send(
            "Runtime.evaluate",
            {
                "expression": expression,
                "returnByValue": True,
                "awaitPromise": await_promise,
            },
        )
        if "exceptionDetails" in res:
            details = res["exceptionDetails"]
            raise CdpError(f"JS evaluation error: {details}")
        return (res.get("result") or {}).get("value")

    def ensure_accessibility(self) -> None:
        """Poke Compose Web / Skiko accessibility tree so semantic nodes materialize."""
        try:
            self.evaluate(_ENABLE_A11Y_JS)
        except Exception:
            pass
        try:
            self.send("Accessibility.getFullAXTree", {"depth": 4})
        except Exception:
            pass

    def _find_via_dom(
        self,
        candidates: Sequence[str],
        *,
        exact: bool = False,
        visible_only: bool = True,
        actionable_only: bool = False,
    ) -> Optional[UiTarget]:
        expr = f"({_SHADOW_SCAN_JS})({json.dumps(list(candidates))}, {json.dumps({'exact': exact, 'visibleOnly': visible_only})})"
        matches = self.evaluate(expr) or []
        if actionable_only:
            matches = [
                match for match in matches if _is_actionable(match.get("role"), match.get("tag"))
            ]
        if not matches:
            return None
        top = matches[0]
        return UiTarget(
            label=str(top["label"]),
            x=float(top["x"]),
            y=float(top["y"]),
            left=float(top["left"]),
            top=float(top["top"]),
            width=float(top["width"]),
            height=float(top["height"]),
            disabled=bool(top.get("disabled", False)),
            source="dom",
        )

    def _find_via_axtree(
        self,
        candidates: Sequence[str],
        *,
        exact: bool = False,
        actionable_only: bool = False,
    ) -> Optional[UiTarget]:
        tree = self.send("Accessibility.getFullAXTree")
        nodes = tree.get("nodes") or []
        wants = [c.strip().lower() for c in candidates if c.strip()]
        best: Optional[Tuple[int, Dict[str, Any], str]] = None
        for node in nodes:
            if node.get("ignored"):
                continue
            role = str((node.get("role") or {}).get("value") or "")
            if actionable_only and not _is_actionable(role):
                continue
            name_obj = node.get("name") or {}
            name = str(name_obj.get("value") or "").strip()
            if not name:
                continue
            nl = name.lower()
            rank: Optional[int] = None
            for w in wants:
                if nl == w:
                    rank = 0
                    break
                if not exact and w in nl:
                    rank = 1
            if rank is None:
                continue
            backend_id = node.get("backendDOMNodeId")
            if not backend_id:
                continue
            if best is None or rank < best[0]:
                best = (rank, node, name)
                if rank == 0:
                    break
        if best is None:
            return None
        _, node, name = best
        disabled = False
        for prop in node.get("properties") or []:
            if prop.get("name") == "disabled":
                val = prop.get("value") or {}
                if val.get("value") is True:
                    disabled = True
        try:
            box = self.send("DOM.getBoxModel", {"backendNodeId": node["backendDOMNodeId"]})
            quad = (box.get("model") or {}).get("border") or []
            if len(quad) < 8:
                return None
            xs = quad[0::2]
            ys = quad[1::2]
            left, right = min(xs), max(xs)
            top, bottom = min(ys), max(ys)
            width = right - left
            height = bottom - top
            if width < 2 or height < 2:
                return None
            return UiTarget(
                label=name,
                x=(left + right) / 2.0,
                y=(top + bottom) / 2.0,
                left=left,
                top=top,
                width=width,
                height=height,
                disabled=disabled,
                source="axtree",
            )
        except CdpError:
            return None

    def find_target(
        self, candidates: Sequence[str], *, exact: bool = False
    ) -> Optional[UiTarget]:
        hit = self._find_via_dom(candidates, exact=exact, visible_only=True)
        if hit is not None:
            return hit
        return self._find_via_axtree(candidates, exact=exact)

    def find_actionable_target(
        self, candidates: Sequence[str], *, exact: bool = False
    ) -> Optional[UiTarget]:
        """Resolve a fresh DOM control first, then fall back to the AX tree."""
        hit = self._find_via_dom(
            candidates, exact=exact, visible_only=True, actionable_only=True
        )
        if hit is not None:
            return hit
        return self._find_via_axtree(candidates, exact=exact, actionable_only=True)

    def wait_for_actionable_target(
        self,
        candidates: Sequence[str],
        *,
        timeout: float = 25.0,
        exact: bool = False,
        poll_interval: float = 0.1,
    ) -> UiTarget:
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline:
            self.ensure_accessibility()
            hit = self.find_actionable_target(candidates, exact=exact)
            if hit is not None:
                return hit
            time.sleep(poll_interval)
        raise TimeoutError(
            f"Timed out after {timeout:.1f}s waiting for actionable target matching "
            f"{list(candidates)}"
        )

    def wait_for_target(
        self,
        candidates: Sequence[str],
        *,
        timeout: float = 25.0,
        exact: bool = False,
        poll_interval: float = 0.25,
        scroll_into_view: bool = False,
    ) -> UiTarget:
        deadline = time.monotonic() + timeout
        scrolled_attempts = 0
        previous_box: Optional[Tuple[float, float, float, float]] = None
        stalled_hit_scrolls = 0
        while time.monotonic() < deadline:
            self.ensure_accessibility()
            hit = self.find_target(candidates, exact=exact)
            if hit is not None:
                if not scroll_into_view:
                    return hit
                width, height = self.viewport
                centre_visible = 0 <= hit.x <= width and 0 <= hit.y <= height
                comfortable = (
                    centre_visible
                    and hit.left >= 0
                    and hit.top >= 0
                    and hit.left + hit.width <= width
                    and hit.top + hit.height <= height
                    and hit.y >= 60
                    and hit.y <= height - 40
                )
                if comfortable:
                    return hit
                box = (
                    round(hit.left, 1),
                    round(hit.top, 1),
                    round(hit.width, 1),
                    round(hit.height, 1),
                )
                if box == previous_box:
                    stalled_hit_scrolls += 1
                else:
                    previous_box = box
                    stalled_hit_scrolls = 0
                # A fixed control parked in the bottom safe area is still clickable.
                if stalled_hit_scrolls >= 1 and centre_visible:
                    return hit
                if stalled_hit_scrolls >= 2:
                    time.sleep(poll_interval)
                    continue
                delta = 320.0 if hit.y > height - 40 else -320.0
                self.scroll(width / 2.0, height / 2.0, delta)
                time.sleep(0.2)
                continue
            previous_box = None
            stalled_hit_scrolls = 0
            if scroll_into_view and scrolled_attempts < 8:
                self.scroll(self.viewport[0] / 2.0, self.viewport[1] / 2.0, 260.0)
                scrolled_attempts += 1
            time.sleep(poll_interval)
        raise TimeoutError(
            f"Timed out after {timeout:.1f}s waiting for UI target matching {list(candidates)}"
        )

    def dump_ax_labels(self, limit: int = 80) -> List[str]:
        """Return visible accessibility labels for concise failure diagnostics."""
        try:
            tree = self.send("Accessibility.getFullAXTree")
            labels: List[str] = []
            for node in tree.get("nodes") or []:
                if node.get("ignored"):
                    continue
                val = str((node.get("name") or {}).get("value") or "").strip()
                role = str((node.get("role") or {}).get("value") or "")
                if val:
                    labels.append(f"{role}:{val}")
                if len(labels) >= limit:
                    break
            return labels
        except Exception:
            return []

    def scroll(self, x: float, y: float, delta_y: float) -> None:
        self.send(
            "Input.dispatchMouseEvent",
            {
                "type": "mouseWheel",
                "x": x,
                "y": y,
                "deltaX": 0,
                "deltaY": delta_y,
            },
        )

    def mouse_move(self, x: float, y: float, *, buttons: int = 0) -> None:
        self.send(
            "Input.dispatchMouseEvent",
            {
                "type": "mouseMoved",
                "x": x,
                "y": y,
                "button": "left" if (buttons & 1) else "none",
                "buttons": buttons,
            },
        )

    def mouse_down(self, x: float, y: float) -> None:
        self.mouse_move(x, y, buttons=0)
        self.send(
            "Input.dispatchMouseEvent",
            {
                "type": "mousePressed",
                "x": x,
                "y": y,
                "button": "left",
                "buttons": 1,
                "clickCount": 1,
            },
        )

    def mouse_up(self, x: float, y: float) -> None:
        self.send(
            "Input.dispatchMouseEvent",
            {
                "type": "mouseReleased",
                "x": x,
                "y": y,
                "button": "left",
                "buttons": 0,
                "clickCount": 1,
            },
        )

    def click(self, x: float, y: float) -> None:
        self.mouse_down(x, y)
        time.sleep(0.04)
        self.mouse_up(x, y)

    def touch_start(self, x: float, y: float, *, touch_id: int = 1) -> None:
        self.send(
            "Input.dispatchTouchEvent",
            {
                "type": "touchStart",
                "touchPoints": [
                    {
                        "x": x,
                        "y": y,
                        "radiusX": 8,
                        "radiusY": 8,
                        "force": 1.0,
                        "id": touch_id,
                    }
                ],
            },
        )

    def touch_move(self, x: float, y: float, *, touch_id: int = 1) -> None:
        self.send(
            "Input.dispatchTouchEvent",
            {
                "type": "touchMove",
                "touchPoints": [
                    {
                        "x": x,
                        "y": y,
                        "radiusX": 8,
                        "radiusY": 8,
                        "force": 1.0,
                        "id": touch_id,
                    }
                ],
            },
        )

    def touch_end(self) -> None:
        self.send("Input.dispatchTouchEvent", {"type": "touchEnd", "touchPoints": []})

    def touch_cancel(self) -> None:
        self.send("Input.dispatchTouchEvent", {"type": "touchCancel", "touchPoints": []})

    def set_focus(self, focused: bool) -> None:
        self.send("Emulation.setFocusEmulationEnabled", {"enabled": focused})

    def screenshot(self, out_path: pathlib.Path) -> pathlib.Path:
        res = self.send("Page.captureScreenshot", {"format": "png"})
        data = base64.b64decode(res["data"])
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_bytes(data)
        return out_path

    def close(self) -> None:
        self.conn.remove_listener(self._conn_listener)
        try:
            self.conn.send("Target.closeTarget", {"targetId": self.target_id}, timeout=5.0)
        except Exception:
            pass
        if self.browser_context_id:
            try:
                self.conn.send(
                    "Target.disposeBrowserContext",
                    {"browserContextId": self.browser_context_id},
                    timeout=5.0,
                )
            except Exception:
                pass


class ChromeBrowser:
    """Manages a local Chrome/Chromium process and CDP browser connection."""

    def __init__(
        self,
        *,
        chrome_path: Optional[str] = None,
        headless: bool = True,
        viewport: Tuple[int, int] = (1280, 900),
    ) -> None:
        self.chrome_exe = find_chrome_executable(chrome_path)
        self.headless = headless
        self.viewport = viewport
        self._temp_dir: Optional[pathlib.Path] = None
        self._proc: Optional[subprocess.Popen[bytes]] = None
        self._conn: Optional[CdpConnection] = None
        self._ws_url: Optional[str] = None
        self._stderr_lines: List[str] = []

    def start(self, *, startup_timeout: float = 20.0) -> "ChromeBrowser":
        self._temp_dir = pathlib.Path(tempfile.mkdtemp(prefix="indigo-cdp-"))
        cmd = [
            str(self.chrome_exe),
            "--remote-debugging-port=0",
            f"--user-data-dir={self._temp_dir}",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-extensions",
            "--disable-popup-blocking",
            "--disable-background-timer-throttling",
            "--disable-renderer-backgrounding",
            "--disable-backgrounding-occluded-windows",
            "--force-renderer-accessibility",
            "--lang=zh-CN",
            f"--window-size={self.viewport[0]},{self.viewport[1]}",
        ]
        if self.headless:
            cmd.extend(["--headless=new", "--enable-unsafe-swiftshader"])
        cmd.append("about:blank")

        creationflags = 0
        if os.name == "nt":
            creationflags = subprocess.CREATE_NO_WINDOW

        self._proc = subprocess.Popen(
            cmd,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.PIPE,
            creationflags=creationflags,
        )

        ws_ready = threading.Event()
        ws_holder: Dict[str, str] = {}

        def _drain_stderr() -> None:
            assert self._proc and self._proc.stderr
            pattern = re.compile(r"DevTools listening on (ws://\S+)")
            for raw in iter(self._proc.stderr.readline, b""):
                line = raw.decode("utf-8", errors="replace").strip()
                if line:
                    self._stderr_lines.append(line)
                    m = pattern.search(line)
                    if m and "url" not in ws_holder:
                        ws_holder["url"] = m.group(1)
                        ws_ready.set()

        t = threading.Thread(target=_drain_stderr, daemon=True)
        t.start()

        deadline = time.monotonic() + startup_timeout
        active_port_file = self._temp_dir / "DevToolsActivePort"
        while time.monotonic() < deadline:
            if ws_ready.is_set():
                self._ws_url = ws_holder["url"]
                break
            if active_port_file.is_file():
                lines = [
                    ln.strip()
                    for ln in active_port_file.read_text(encoding="utf-8", errors="ignore").splitlines()
                    if ln.strip()
                ]
                if len(lines) >= 2 and lines[0].isdigit():
                    self._ws_url = f"ws://127.0.0.1:{lines[0]}{lines[1]}"
                    break
            if self._proc.poll() is not None:
                tail = "\n".join(self._stderr_lines[-10:])
                raise CdpError(
                    f"Chrome exited prematurely (code {self._proc.returncode}):\n{tail}"
                )
            time.sleep(0.1)

        if not self._ws_url:
            tail = "\n".join(self._stderr_lines[-10:])
            self.stop()
            raise CdpError(
                f"Timed out waiting for Chrome DevTools endpoint ({startup_timeout}s):\n{tail}"
            )

        self._conn = CdpConnection(self._ws_url)
        return self

    def new_page(
        self,
        url: str = "about:blank",
        *,
        isolated_context: bool = True,
        viewport: Optional[Tuple[int, int]] = None,
    ) -> PageSession:
        assert self._conn is not None
        ctx_id: Optional[str] = None
        if isolated_context:
            ctx = self._conn.send("Target.createBrowserContext")
            ctx_id = ctx["browserContextId"]
        params: Dict[str, Any] = {"url": url}
        if ctx_id:
            params["browserContextId"] = ctx_id
        created = self._conn.send("Target.createTarget", params)
        target_id = created["targetId"]
        attached = self._conn.send(
            "Target.attachToTarget", {"targetId": target_id, "flatten": True}
        )
        session_id = attached["sessionId"]
        self._conn.send("Target.activateTarget", {"targetId": target_id})
        return PageSession(
            self._conn,
            target_id=target_id,
            session_id=session_id,
            browser_context_id=ctx_id,
            viewport=viewport or self.viewport,
        )

    def activate_target(self, target_id: str) -> None:
        assert self._conn is not None
        self._conn.send("Target.activateTarget", {"targetId": target_id})

    def create_background_tab(self, browser_context_id: Optional[str] = None) -> str:
        """Create and activate a separate tab so the previous tab truly loses focus/visibility."""
        assert self._conn is not None
        params: Dict[str, Any] = {"url": "about:blank"}
        if browser_context_id:
            params["browserContextId"] = browser_context_id
        created = self._conn.send("Target.createTarget", params)
        tid = created["targetId"]
        self._conn.send("Target.activateTarget", {"targetId": tid})
        return tid

    def close_target(self, target_id: str) -> None:
        assert self._conn is not None
        try:
            self._conn.send("Target.closeTarget", {"targetId": target_id}, timeout=5.0)
        except Exception:
            pass

    def stop(self) -> None:
        if self._conn is not None:
            try:
                self._conn.send("Browser.close", timeout=3.0)
            except Exception:
                pass
            self._conn.close()
            self._conn = None
        if self._proc is not None:
            try:
                self._proc.wait(timeout=15.0)
            except subprocess.TimeoutExpired:
                self._proc.kill()
                self._proc.wait(timeout=15.0)
            self._proc = None
        if self._temp_dir is not None:
            shutil.rmtree(self._temp_dir, ignore_errors=True)
            self._temp_dir = None

    def __enter__(self) -> "ChromeBrowser":
        return self.start()

    def __exit__(self, *args: Any) -> None:
        self.stop()
