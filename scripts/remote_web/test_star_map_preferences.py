#!/usr/bin/env python3
"""Browser regression for Web star-map localStorage persistence.

Build the current production Wasm distribution first, then run from the
repository root:

    python -B scripts/remote_web/test_star_map_preferences.py

The test serves the real production Compose Wasm bundle through the loopback
MockRemoteHost and drives Chromium through visible accessibility controls:

1. Claim control and open the shared star map.
2. Save a manual observer location and a manual star-map time through the
   shared dialogs. Verify the namespace JSON in localStorage, record real
   Storage.prototype writes, and prove no control credential or sensitive key
   is stored.
3. Release control, fully reload in the same browser context, verify the
   JavaScript context was replaced, then reopen the star-map dialogs to
   confirm the observer coordinates and time came back from localStorage. Also
   abandon a second grant on reload and expire it with the time dialog open.
4. Corrupt the namespace JSON, reload, verify the page opens safely with the
   location unset, then save a new manual site through the UI and verify the
   namespace is rewritten as valid JSON.
5. Seed the namespace with sensitive keys alongside safe preferences, reload,
   toggle the real FOV overlay switch, and verify the store drops the sensitive
   keys while retaining valid preferences.

No hardware is contacted; no browser is launched for --help or static checks.
"""

from __future__ import annotations

import argparse
import json
import pathlib
import re
import sys
import time
from typing import Any, Dict, List, Optional, Sequence, Set, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from cdp_client import ChromeBrowser, PageSession, UiTarget
from mock_host import validate_production_dist
from test_mount_manual_move import (
    LABELS_CLAIM,
    LABELS_RELEASE,
    _assert_no_browser_errors,
    _assert_strict_csp_on_responses,
    wait_until,
)
from test_shared_navigation import LABELS_TAKEOVER, NavigationHost, ensure_star_map_controls

for _stream in (sys.stdout, sys.stderr):
    if hasattr(_stream, "reconfigure"):
        try:
            _stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass

STORAGE_KEY = "indigo-observatory.star-map.preferences.v1"
SENSITIVE_KEY_PARTS = (
    "token",
    "secret",
    "credential",
    "password",
    "cookie",
    "auth",
    "session",
    "ticket",
    "instance",
    "control",
)
ALLOWED_KEY_RE = re.compile(r"^[a-z][a-z0-9_]*$")
MAX_KEY_CHARS = 96
MAX_VALUE_CHARS = 16 * 1024
MAX_ENTRIES = 256
MAX_PAYLOAD_CHARS = 256 * 1024

TEXTBOX_ROLES = {"textbox", "text field", "textfield"}
BUTTON_ROLES = {"button"}
SWITCH_ROLES = {"switch", "checkbox"}
STAR_MAP_TAB_ROLES = {"tab", "button"}
OBSERVING_TOOL_ROLES = {"button"}

LABELS_STAR_MAP_TAB = ("Star map", "星图")
LABELS_OBSERVING_TOOLS = ("Observing tools", "观测工具")
LABELS_CLOSE = ("Close", "关闭")
LABELS_CANCEL = ("Cancel", "取消")
LABELS_SET = ("Set", "设置")
LABELS_OBSERVING_LOCATION = ("Observing location", "观测地点")
LABELS_MOUNT_LOCATION = ("Mount location", "架台位置")
LABELS_SET_LOCATION = ("Set location", "设置地点")
LABELS_MANUAL_LOCATION = ("Enter coordinates", "手填经纬度")
LABELS_USE_LOCATION = ("Use this location", "使用此地点")
LABELS_LATITUDE = ("Latitude", "纬度")
LABELS_LONGITUDE = ("Longitude", "经度")
LABELS_TIME_ROW = ("Time:", "时间：")
LABELS_TIME_TITLE = ("Star map time", "星图时间")
LABELS_TIME_FIELD = ("Local date and time", "本地日期和时间")
LABELS_FOV_OVERLAY = ("Show FOV on sky map", "在星图上显示视场")

MANUAL_LATITUDE = "35.1234"
MANUAL_LONGITUDE = "-105.5678"
RECOVERED_LATITUDE = "40.25"
RECOVERED_LONGITUDE = "-73.75"
MANUAL_TIME_TEXT = "2031-02-03 04:05"


def _norm(text: str) -> str:
    return " ".join(str(text).strip().split()).lower()


def _node_field(node: Dict[str, Any], key: str) -> str:
    value = node.get(key)
    if isinstance(value, dict):
        raw = value.get("value")
        return "" if raw is None else str(raw)
    return "" if value is None else str(value)


def _node_disabled(node: Dict[str, Any]) -> bool:
    for prop in node.get("properties") or []:
        if prop.get("name") != "disabled":
            continue
        value = prop.get("value")
        if isinstance(value, dict):
            value = value.get("value")
        return value is True or str(value).strip().lower() == "true"
    return False


def _ax_nodes(page: PageSession) -> List[Dict[str, Any]]:
    page.ensure_accessibility()
    tree = page.send("Accessibility.getFullAXTree")
    nodes = tree.get("nodes")
    return nodes if isinstance(nodes, list) else []


def _node_target(page: PageSession, node: Dict[str, Any]) -> Optional[UiTarget]:
    backend_id = node.get("backendDOMNodeId")
    if not backend_id:
        return None
    try:
        box = page.send("DOM.getBoxModel", {"backendNodeId": backend_id})
    except Exception:
        return None
    quad = (box.get("model") or {}).get("border") or []
    if len(quad) < 8:
        return None
    xs = [float(v) for v in quad[0::2]]
    ys = [float(v) for v in quad[1::2]]
    left, right = min(xs), max(xs)
    top, bottom = min(ys), max(ys)
    if right - left < 2.0 or bottom - top < 2.0:
        return None
    name = _node_field(node, "name").strip()
    return UiTarget(
        label=name,
        x=(left + right) / 2.0,
        y=(top + bottom) / 2.0,
        left=left,
        top=top,
        width=right - left,
        height=bottom - top,
        disabled=_node_disabled(node),
        source="axtree-star-map-preferences",
    )


def _match_rank(node: Dict[str, Any], wants: Sequence[str], exact: bool) -> Optional[int]:
    for field in ("name", "description"):
        haystack = _norm(_node_field(node, field))
        if not haystack:
            continue
        for want in wants:
            if exact:
                if haystack == want:
                    return 0
            elif want in haystack:
                return 1
    return None


def _ax_candidates(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]] = None,
    exact: bool = False,
    nodes: Optional[List[Dict[str, Any]]] = None,
) -> List[Tuple[int, UiTarget]]:
    tree_nodes = nodes if nodes is not None else _ax_nodes(page)
    wants = [_norm(label) for label in labels if str(label).strip()]
    if not wants:
        return []
    matches: List[Tuple[int, UiTarget]] = []
    for node in tree_nodes:
        if node.get("ignored"):
            continue
        role = _node_field(node, "role").strip().lower()
        if roles is not None and role not in roles:
            continue
        rank = _match_rank(node, wants, exact)
        if rank is None:
            continue
        target = _node_target(page, node)
        if target is not None:
            matches.append((rank, target))
    return matches


def _select_candidate(
    matches: Sequence[Tuple[int, UiTarget]],
    *,
    prefer_lowest: bool = False,
) -> Optional[UiTarget]:
    if not matches:
        return None
    best_rank = min(rank for rank, _ in matches)
    pool = [target for rank, target in matches if rank == best_rank]
    if prefer_lowest:
        return max(pool, key=lambda target: (target.y, target.x))
    return min(pool, key=lambda target: (target.width * target.height, target.y, target.x))


def _find_ax(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]] = None,
    exact: bool = False,
    prefer_lowest: bool = False,
    nodes: Optional[List[Dict[str, Any]]] = None,
) -> Optional[UiTarget]:
    matches = _ax_candidates(
        page,
        labels,
        roles=roles,
        exact=exact,
        nodes=nodes,
    )
    return _select_candidate(matches, prefer_lowest=prefer_lowest)


def _is_on_screen(page: PageSession, target: UiTarget, *, margin: float = 4.0) -> bool:
    width, height = page.viewport
    return (
        target.width >= 2.0
        and target.height >= 2.0
        and target.left >= -1.0
        and target.top >= -1.0
        and target.left + target.width <= width + 1.0
        and target.top + target.height <= height - margin
    )


def _wait_ax(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]] = None,
    exact: bool = False,
    enabled: bool = False,
    prefer_lowest: bool = False,
    timeout: float = 15.0,
    description: Optional[str] = None,
) -> UiTarget:
    def probe() -> Optional[UiTarget]:
        hit = _find_ax(
            page,
            labels,
            roles=roles,
            exact=exact,
            prefer_lowest=prefer_lowest,
        )
        if hit is None:
            return None
        if enabled and hit.disabled:
            return None
        return hit

    return wait_until(
        probe,
        timeout=timeout,
        description=description or f"accessible target {list(labels)}",
    )


def _wait_ax_onscreen(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]] = None,
    exact: bool = False,
    enabled: bool = False,
    prefer_lowest: bool = False,
    timeout: float = 15.0,
    description: Optional[str] = None,
) -> UiTarget:
    deadline = time.monotonic() + timeout
    last_scroll = time.monotonic()
    width, height = page.viewport
    while time.monotonic() < deadline:
        hit = _find_ax(
            page,
            labels,
            roles=roles,
            exact=exact,
            prefer_lowest=prefer_lowest,
        )
        if hit is not None:
            if _is_on_screen(page, hit):
                if not enabled or not hit.disabled:
                    return hit
            else:
                delta = 180.0 if hit.top + hit.height > height - 4.0 else -180.0
                page.scroll(width / 2.0, height / 2.0, delta)
                last_scroll = time.monotonic()
                time.sleep(0.2)
                continue
        elif time.monotonic() - last_scroll >= 1.0:
            page.scroll(width / 2.0, height / 2.0, 180.0)
            last_scroll = time.monotonic()
        time.sleep(0.12)
    raise TimeoutError(
        f"Timed out after {timeout:.1f}s waiting for on-screen {description or list(labels)}"
    )


def _tap_ax(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]] = None,
    exact: bool = True,
    enabled: bool = True,
    prefer_lowest: bool = False,
    timeout: float = 15.0,
    description: Optional[str] = None,
) -> UiTarget:
    hit = _wait_ax_onscreen(
        page,
        labels,
        roles=roles,
        exact=exact,
        enabled=enabled,
        prefer_lowest=prefer_lowest,
        timeout=timeout,
        description=description,
    )
    page.click(hit.x, hit.y)
    time.sleep(0.25)
    return hit


def _install_storage_write_spy(page: PageSession) -> None:
    page.evaluate(
        """(() => {
          if (window.__indigoStarMapPreferenceWrites) return true;
          window.__indigoStarMapPreferenceWrites = [];
          const proto = Storage.prototype;
          const originalSet = proto.setItem;
          const originalRemove = proto.removeItem;
          proto.setItem = function(key, value) {
            try {
              window.__indigoStarMapPreferenceWrites.push({
                op: "set",
                key: String(key),
                value: String(value)
              });
            } catch (_) {}
            return originalSet.call(this, key, value);
          };
          proto.removeItem = function(key) {
            try {
              window.__indigoStarMapPreferenceWrites.push({
                op: "remove",
                key: String(key),
                value: null
              });
            } catch (_) {}
            return originalRemove.call(this, key);
          };
          return true;
        })()"""
    )


def _read_storage_write_log(page: PageSession) -> List[Dict[str, Any]]:
    value = page.evaluate("window.__indigoStarMapPreferenceWrites || []")
    return value if isinstance(value, list) else []


def _local_storage_snapshot(page: PageSession) -> Dict[str, str]:
    value = page.evaluate(
        """(() => {
          const out = {};
          for (let i = 0; i < localStorage.length; i += 1) {
            const key = localStorage.key(i);
            if (key === null) continue;
            const raw = localStorage.getItem(key);
            out[key] = raw === null ? "" : raw;
          }
          return out;
        })()"""
    )
    return value if isinstance(value, dict) else {}


def _is_allowed_key(key: str) -> bool:
    if not 1 <= len(key) <= MAX_KEY_CHARS or not ALLOWED_KEY_RE.fullmatch(key):
        return False
    if key != "plate_focal_length_mm" and not key.startswith("star_map_"):
        return False
    return not any(part in key for part in SENSITIVE_KEY_PARTS)


def _is_allowed_value(value: Any) -> bool:
    return isinstance(value, str) and len(value) <= MAX_VALUE_CHARS and "\u0000" not in value


def _parse_namespace_payload(
    page: PageSession, *, context: str
) -> Tuple[Dict[str, Any], str, Dict[str, str]]:
    snapshot = _local_storage_snapshot(page)
    if STORAGE_KEY not in snapshot:
        raise AssertionError(
            f"[{context}] namespace {STORAGE_KEY!r} is absent; localStorage={snapshot!r}"
        )
    raw = snapshot[STORAGE_KEY]
    try:
        payload = json.loads(raw)
    except Exception as error:
        raise AssertionError(
            f"[{context}] namespace is not valid JSON: {raw!r}"
        ) from error
    if not isinstance(payload, dict):
        raise AssertionError(
            f"[{context}] namespace JSON must be an object, got {type(payload).__name__}"
        )
    return payload, raw, snapshot


def _assert_namespace_policy(
    payload: Dict[str, Any],
    *,
    context: str,
    required_keys: Sequence[str] = (),
) -> None:
    if len(payload) > MAX_ENTRIES:
        raise AssertionError(f"[{context}] too many preference entries: {len(payload)}")
    raw = json.dumps(payload, ensure_ascii=False)
    if len(raw) > MAX_PAYLOAD_CHARS:
        raise AssertionError(f"[{context}] preference payload is too large: {len(raw)}")
    for key, value in payload.items():
        if not _is_allowed_key(key):
            raise AssertionError(f"[{context}] disallowed preference key stored: {key!r}")
        if not _is_allowed_value(value):
            raise AssertionError(
                f"[{context}] disallowed preference value for {key!r}: {type(value).__name__}"
            )
    for key in required_keys:
        if key not in payload:
            raise AssertionError(
                f"[{context}] expected preference {key!r}; stored keys={sorted(payload)}"
            )


def _assert_no_sensitive_storage(
    page: PageSession,
    host: NavigationHost,
    control_credential: Optional[str],
    *,
    context: str,
) -> Dict[str, str]:
    snapshot = _local_storage_snapshot(page)
    if not snapshot:
        raise AssertionError(f"[{context}] expected persisted namespace in localStorage")
    for key, raw in snapshot.items():
        lower = key.lower()
        sensitive_hits = [part for part in SENSITIVE_KEY_PARTS if part in lower]
        if sensitive_hits:
            raise AssertionError(
                f"[{context}] localStorage key {key!r} contains sensitive marker {sensitive_hits}"
            )
        if key != STORAGE_KEY:
            raise AssertionError(
                f"[{context}] unexpected localStorage key {key!r}; "
                f"star-map preferences must use only {STORAGE_KEY!r}"
            )
        try:
            parsed = json.loads(raw)
        except Exception as error:
            raise AssertionError(
                f"[{context}] localStorage namespace must contain valid JSON: {raw!r}"
            ) from error
        if not isinstance(parsed, dict):
            raise AssertionError(f"[{context}] stored namespace is not a JSON object")
        _assert_namespace_policy(parsed, context=context)
    blob = json.dumps(snapshot, ensure_ascii=False)
    secrets = [host.state.control_token, host.state.view_token]
    if control_credential:
        secrets.append(control_credential)
    for secret in secrets:
        if secret and secret in blob:
            raise AssertionError(
                f"[{context}] a Host token or control credential was written to localStorage"
            )
    return snapshot


def _assert_app_writes(
    page: PageSession,
    *,
    context: str,
) -> List[Dict[str, Any]]:
    writes = _read_storage_write_log(page)
    if not writes:
        raise AssertionError(f"[{context}] no real UI localStorage writes were recorded")
    for index, entry in enumerate(writes):
        key = str(entry.get("key") or "")
        operation = str(entry.get("op") or "")
        if key != STORAGE_KEY:
            raise AssertionError(
                f"[{context}] app write #{index} targeted {key!r} instead of {STORAGE_KEY!r}"
            )
        if operation != "set":
            continue
        raw = str(entry.get("value") or "")
        try:
            payload = json.loads(raw)
        except Exception as error:
            raise AssertionError(
                f"[{context}] app write #{index} emitted invalid JSON: {raw!r}"
            ) from error
        if not isinstance(payload, dict):
            raise AssertionError(f"[{context}] app write #{index} is not a JSON object")
        _assert_namespace_policy(payload, context=f"{context} write #{index}")
    return writes


def _release_before_reload(page: PageSession, host: NavigationHost, button: UiTarget) -> None:
    page.click(button.x, button.y)

    def released() -> bool:
        with host.state.lock:
            return host.state.control_lease is None and any(
                record.action == "release" and record.ok for record in host.state.control_log
            )

    wait_until(released, timeout=8.0, description="Host accepted the explicit control release")


def _reload_page(page: PageSession, host: NavigationHost) -> None:
    page.evaluate("window.__indigoStarMapBeforeReload = 'stale-context'; true")
    # A unique same-origin URL forces a full document load while retaining
    # origin-scoped localStorage in the isolated browser context.
    reload_url = f"{host.base_url}/?star-map-preferences-reload={time.time_ns()}"
    page.navigate(reload_url, wait_load_s=30.0)
    wait_until(
        lambda: page.evaluate("typeof window.__indigoStarMapBeforeReload === 'undefined'"),
        timeout=8.0,
        description="full navigation replaced the JavaScript context",
    )
    _install_storage_write_spy(page)


def _wait_for_observing_tools_button(
    page: PageSession, *, timeout: float = 30.0
) -> UiTarget:
    deadline = time.monotonic() + timeout
    width, height = page.viewport
    last_wake = 0.0
    while time.monotonic() < deadline:
        hit = _find_ax(
            page,
            LABELS_OBSERVING_TOOLS,
            roles=OBSERVING_TOOL_ROLES,
            exact=True,
        )
        if hit is not None and not hit.disabled and _is_on_screen(page, hit):
            return hit
        now = time.monotonic()
        if now - last_wake >= 1.0:
            # The shared star-map HUD auto-hides after four idle seconds.
            page.click(width / 2.0, height / 2.0)
            last_wake = now
        time.sleep(0.25)
    raise TimeoutError(
        f"Timed out after {timeout:.1f}s waiting for the ready star-map HUD"
    )


def _open_star_map(page: PageSession) -> UiTarget:
    tab = _wait_ax_onscreen(
        page,
        LABELS_STAR_MAP_TAB,
        roles=STAR_MAP_TAB_ROLES,
        exact=True,
        enabled=True,
        timeout=30.0,
        description="Star map navigation entry",
    )
    page.click(tab.x, tab.y)
    time.sleep(0.35)
    ensure_star_map_controls(page)
    return _wait_for_observing_tools_button(page, timeout=30.0)


def _open_observing_tools(page: PageSession) -> None:
    button = _wait_for_observing_tools_button(page, timeout=15.0)
    page.click(button.x, button.y)
    wait_until(
        lambda: _find_ax(page, LABELS_CLOSE, roles=BUTTON_ROLES, exact=True) is not None,
        timeout=8.0,
        description="Observing tools panel opened",
    )
    time.sleep(0.25)


def _find_panel_target(
    page: PageSession,
    labels: Sequence[str],
    *,
    roles: Optional[Set[str]],
    timeout: float = 15.0,
) -> UiTarget:
    deadline = time.monotonic() + timeout
    width, height = page.viewport
    while time.monotonic() < deadline:
        nodes = _ax_nodes(page)
        close = _find_ax(
            page,
            LABELS_CLOSE,
            roles=BUTTON_ROLES,
            exact=True,
            prefer_lowest=True,
            nodes=nodes,
        )
        hit = _find_ax(
            page,
            labels,
            roles=roles,
            exact=False,
            nodes=nodes,
        )
        if close is not None:
            content_top = close.top + close.height + 2.0
            content_bottom = height - 64.0
            if (
                hit is not None
                and hit.top >= content_top - 2.0
                and hit.top + hit.height <= content_bottom
                and hit.left >= 0.0
                and hit.left + hit.width <= width
            ):
                return hit
            scroll_x = max(24.0, close.left - 120.0)
            scroll_y = min(height - 110.0, max(140.0, close.top + 150.0))
            if hit is not None:
                if hit.top + hit.height > content_bottom:
                    delta = 180.0
                elif hit.top < content_top:
                    delta = -180.0
                else:
                    return hit
            else:
                delta = 180.0
            page.scroll(scroll_x, scroll_y, delta)
        else:
            page.scroll(180.0, height - 200.0, 180.0)
        time.sleep(0.22)
    raise TimeoutError(
        f"Timed out after {timeout:.1f}s scrolling the observing panel to {list(labels)}"
    )


def _ax_textbox_state(
    page: PageSession,
    labels: Sequence[str],
    *,
    dialog_title: Optional[Sequence[str]] = None,
    ordinal: Optional[int] = None,
) -> Optional[Tuple[Dict[str, Any], UiTarget]]:
    nodes = _ax_nodes(page)
    wants = [_norm(label) for label in labels]
    fields: List[Tuple[Dict[str, Any], UiTarget]] = []
    for node in nodes:
        if node.get("ignored"):
            continue
        role = _node_field(node, "role").strip().lower()
        if role not in TEXTBOX_ROLES:
            continue
        target = _node_target(page, node)
        if target is None:
            continue
        fields.append((node, target))
        if _match_rank(node, wants, exact=False) is not None:
            return node, target
    if not fields or ordinal is None:
        return None
    fields.sort(key=lambda pair: (pair[1].top, pair[1].left))

    # Some Compose Web builds expose an EditableText node without merging the
    # visible label into its AX name. Fall back to the textboxes inside the open
    # center dialog, preserving vertical order for latitude then longitude.
    if dialog_title is not None:
        title = _select_candidate(
            _ax_candidates(page, dialog_title, exact=True, nodes=nodes)
        )
        if title is not None:
            width, _ = page.viewport
            scoped = [
                pair
                for pair in fields
                if pair[1].top >= title.top - 4.0
                and abs(pair[1].x - width / 2.0) <= width * 0.3
            ]
            if 0 <= ordinal < len(scoped):
                return scoped[ordinal]
    if 0 <= ordinal < len(fields):
        return fields[ordinal]
    return None


def _wait_textbox(
    page: PageSession,
    labels: Sequence[str],
    *,
    dialog_title: Optional[Sequence[str]] = None,
    ordinal: Optional[int] = None,
    timeout: float = 12.0,
    description: Optional[str] = None,
) -> UiTarget:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        state = _ax_textbox_state(
            page,
            labels,
            dialog_title=dialog_title,
            ordinal=ordinal,
        )
        if state is not None:
            _, target = state
            if _is_on_screen(page, target):
                return target
            width, height = page.viewport
            delta = 180.0 if target.top + target.height > height - 4.0 else -180.0
            page.scroll(width / 2.0, height / 2.0, delta)
            time.sleep(0.2)
        else:
            time.sleep(0.12)
    raise TimeoutError(
        f"Timed out after {timeout:.1f}s waiting for text field {description or list(labels)}"
    )


def _field_contains(
    page: PageSession,
    labels: Sequence[str],
    expected: str,
    *,
    dialog_title: Optional[Sequence[str]] = None,
    ordinal: Optional[int] = None,
) -> bool:
    state = _ax_textbox_state(
        page,
        labels,
        dialog_title=dialog_title,
        ordinal=ordinal,
    )
    if state is not None:
        node, _ = state
        for key in ("value", "name", "description"):
            if expected in _node_field(node, key):
                return True
    values = page.evaluate(
        """(() => {
          const values = [];
          const active = document.activeElement;
          if (active && typeof active.value === "string") values.push(active.value);
          document.querySelectorAll("input, textarea").forEach((el) => {
            if (el && typeof el.value === "string") values.push(el.value);
          });
          return values;
        })()"""
    )
    if isinstance(values, list):
        if any(expected in str(value) for value in values):
            return True
    return False


def _replace_field_text(
    page: PageSession,
    labels: Sequence[str],
    value: str,
    *,
    dialog_title: Optional[Sequence[str]] = None,
    ordinal: Optional[int] = None,
    timeout: float = 12.0,
) -> None:
    target = _wait_textbox(
        page,
        labels,
        dialog_title=dialog_title,
        ordinal=ordinal,
        timeout=timeout,
    )
    page.click(target.x, target.y)
    time.sleep(0.15)
    for event_type in ("keyDown", "keyUp"):
        page.send(
            "Input.dispatchKeyEvent",
            {
                "type": event_type,
                "key": "a",
                "code": "KeyA",
                "windowsVirtualKeyCode": 65,
                "modifiers": 2,
            },
        )
    time.sleep(0.05)
    page.send("Input.insertText", {"text": value})
    time.sleep(0.2)
    wait_until(
        lambda: _field_contains(
            page,
            labels,
            value,
            dialog_title=dialog_title,
            ordinal=ordinal,
        ),
        timeout=5.0,
        description=f"text field {list(labels)} contains {value!r}",
    )


def _assert_field_value(
    page: PageSession,
    labels: Sequence[str],
    expected: str,
    *,
    dialog_title: Optional[Sequence[str]] = None,
    ordinal: Optional[int] = None,
) -> None:
    if _field_contains(
        page,
        labels,
        expected,
        dialog_title=dialog_title,
        ordinal=ordinal,
    ):
        return
    target = _wait_textbox(
        page,
        labels,
        dialog_title=dialog_title,
        ordinal=ordinal,
    )
    page.click(target.x, target.y)
    time.sleep(0.15)
    wait_until(
        lambda: _field_contains(
            page,
            labels,
            expected,
            dialog_title=dialog_title,
            ordinal=ordinal,
        ),
        timeout=5.0,
        description=f"restored text field {list(labels)} contains {expected!r}",
    )


def _save_manual_observer_site(
    page: PageSession,
    *,
    hud_trigger_labels: Sequence[str],
    latitude: str,
    longitude: str,
) -> None:
    _tap_ax(
        page,
        hud_trigger_labels,
        roles=BUTTON_ROLES,
        exact=True,
        enabled=True,
        timeout=15.0,
        description="observer location trigger",
    )
    _wait_ax(
        page,
        LABELS_OBSERVING_LOCATION,
        exact=True,
        timeout=10.0,
        description="observer location dialog title",
    )
    # After a reload the HUD button and dialog button can share the same label.
    # The dialog action is always the lower of the two clickable nodes.
    _tap_ax(
        page,
        LABELS_MANUAL_LOCATION,
        roles=BUTTON_ROLES,
        exact=True,
        enabled=True,
        prefer_lowest=True,
        timeout=10.0,
        description="manual coordinate fields button",
    )
    _wait_textbox(
        page,
        LABELS_LATITUDE,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=0,
        timeout=10.0,
    )
    _replace_field_text(
        page,
        LABELS_LATITUDE,
        latitude,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=0,
    )
    _replace_field_text(
        page,
        LABELS_LONGITUDE,
        longitude,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=1,
    )
    _tap_ax(
        page,
        LABELS_USE_LOCATION,
        roles=BUTTON_ROLES,
        exact=True,
        enabled=True,
        timeout=6.0,
        description="Use this location confirmation",
    )
    # Compose Web can retain a dismissed modal's accessibility DOM until the
    # page reloads. The caller verifies the persisted value and reloads; no
    # coordinate fallback or cached modal node is used.
    time.sleep(0.5)


def _set_manual_star_map_time(page: PageSession, host: NavigationHost, text: str) -> None:
    _open_observing_tools(page)
    time_row = _find_panel_target(
        page,
        LABELS_TIME_ROW,
        roles=BUTTON_ROLES,
        timeout=15.0,
    )
    page.click(time_row.x, time_row.y)
    time.sleep(0.25)
    _wait_ax(
        page,
        LABELS_TIME_TITLE,
        exact=True,
        timeout=10.0,
        description="star map time dialog title",
    )
    _replace_field_text(
        page,
        LABELS_TIME_FIELD,
        text,
        dialog_title=LABELS_TIME_TITLE,
        ordinal=0,
    )
    # A full reload drops the credential, not the old lease. Advance its
    # deadline instead of sleeping 30s. The next status poll must actually
    # expire it, and the observer must still be able to save the typed value.
    with host.state.lock:
        lease = host.state.control_lease
        if lease is None:
            raise AssertionError("Expected an abandoned grant during time entry")
        lease.expires_at = time.time() - 1

    def expired() -> bool:
        with host.state.lock:
            return host.state.control_lease is None and len(host.state.state_polls) >= 2 and all(
                p["epoch"] > lease.epoch and not p["is_controller"]
                for p in host.state.state_polls[-2:]
            )

    wait_until(expired, timeout=8, description="two observer polls after the abandoned lease expired")
    _tap_ax(
        page,
        LABELS_SET,
        roles=BUTTON_ROLES,
        exact=True,
        enabled=True,
        prefer_lowest=True,
        timeout=6.0,
        description="star map time Set",
    )
    time.sleep(0.5)


def _assert_manual_site_payload(
    payload: Dict[str, Any],
    *,
    latitude: str,
    longitude: str,
    context: str,
) -> None:
    _assert_namespace_policy(
        payload,
        context=context,
        required_keys=(
            "star_map_client_site_latitude",
            "star_map_client_site_longitude",
            "star_map_client_site_elevation",
            "star_map_client_site_origin",
        ),
    )
    try:
        actual_lat = float(payload["star_map_client_site_latitude"])
        actual_lon = float(payload["star_map_client_site_longitude"])
    except (TypeError, ValueError) as error:
        raise AssertionError(f"[{context}] invalid persisted manual site coordinates") from error
    if abs(actual_lat - float(latitude)) > 1e-9 or abs(actual_lon - float(longitude)) > 1e-9:
        raise AssertionError(
            f"[{context}] persisted site mismatch: "
            f"expected ({latitude}, {longitude}), got ({actual_lat}, {actual_lon})"
        )
    if payload.get("star_map_client_site_origin") != "manual":
        raise AssertionError(
            f"[{context}] expected manual origin, got {payload.get('star_map_client_site_origin')!r}"
        )


def _verify_manual_site_fields_ui(
    page: PageSession,
    *,
    hud_trigger_labels: Sequence[str],
    latitude: str,
    longitude: str,
) -> None:
    site_button = _wait_ax_onscreen(
        page,
        hud_trigger_labels,
        roles=BUTTON_ROLES,
        exact=True,
        enabled=True,
        timeout=15.0,
        description="observer location HUD entry",
    )
    page.click(site_button.x, site_button.y)
    time.sleep(0.25)
    _wait_ax(
        page,
        LABELS_OBSERVING_LOCATION,
        exact=True,
        timeout=10.0,
        description="observer location dialog",
    )
    _tap_ax(
        page,
        LABELS_MANUAL_LOCATION,
        roles=BUTTON_ROLES,
        exact=True,
        prefer_lowest=True,
        timeout=10.0,
        description="manual coordinate fields",
    )
    _wait_textbox(
        page,
        LABELS_LATITUDE,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=0,
        timeout=10.0,
    )
    _assert_field_value(
        page,
        LABELS_LATITUDE,
        latitude,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=0,
    )
    _assert_field_value(
        page,
        LABELS_LONGITUDE,
        longitude,
        dialog_title=LABELS_OBSERVING_LOCATION,
        ordinal=1,
    )
    _tap_ax(
        page,
        LABELS_CANCEL,
        roles=BUTTON_ROLES,
        exact=True,
        prefer_lowest=True,
        timeout=6.0,
        description="close observer location dialog",
    )
    time.sleep(0.5)


def _verify_star_map_time_ui(page: PageSession, text: str) -> None:
    _open_observing_tools(page)
    time_row = _find_panel_target(
        page,
        (text,),
        roles=BUTTON_ROLES,
        timeout=15.0,
    )
    if text not in time_row.label:
        raise AssertionError(
            f"star-map time row did not show {text!r}; got {time_row.label!r}"
        )


def _raw_storage_set(page: PageSession, value: str) -> None:
    page.evaluate(
        f"localStorage.setItem({json.dumps(STORAGE_KEY)}, {json.dumps(value)}); true"
    )


def _diagnose_failure(
    page: PageSession,
    artifacts: pathlib.Path,
    error: BaseException,
) -> None:
    try:
        page.screenshot(artifacts / "star-map-preferences-failure.png")
    except Exception as screenshot_error:
        print(f"[diag] screenshot failed: {screenshot_error}", file=sys.stderr)
    try:
        print("[diag] AX labels:", page.dump_ax_labels(limit=120), file=sys.stderr)
    except Exception as ax_error:
        print(f"[diag] AX dump failed: {ax_error}", file=sys.stderr)
    try:
        print("[diag] localStorage:", _local_storage_snapshot(page), file=sys.stderr)
        print("[diag] app writes:", _read_storage_write_log(page), file=sys.stderr)
    except Exception as storage_error:
        print(f"[diag] storage dump failed: {storage_error}", file=sys.stderr)
    print(f"[diag] failure: {error}", file=sys.stderr)


def run(
    dist_dir: pathlib.Path,
    artifacts: pathlib.Path,
    chrome: Optional[str],
    stellarium_dir: Optional[pathlib.Path],
) -> None:
    validate_production_dist(dist_dir)
    artifacts.mkdir(parents=True, exist_ok=True)
    host_kwargs: Dict[str, Any] = {}
    if stellarium_dir is not None and stellarium_dir.is_dir():
        host_kwargs["stellarium_dir"] = stellarium_dir

    with NavigationHost(dist_dir, **host_kwargs) as host, ChromeBrowser(
        chrome_path=chrome, headless=True, viewport=(1280, 900)
    ) as browser:
        page = browser.new_page(isolated_context=True, viewport=(1280, 900))
        try:
            page.navigate(host.control_url, wait_load_s=30.0)
            wait_until(
                lambda: host.state.state_poll_count(role="control") >= 1,
                timeout=12.0,
                description="shared workspace opened the control session",
            )
            initial_storage = _local_storage_snapshot(page)
            if STORAGE_KEY in initial_storage:
                raise AssertionError(
                    "fresh isolated browser context unexpectedly already has star-map preferences"
                )
            _install_storage_write_spy(page)
            _tap_ax(
                page,
                LABELS_CLAIM,
                roles=BUTTON_ROLES,
                exact=False,
                enabled=True,
                timeout=15.0,
                description="claim control",
            )
            # Measure the fixed toolbar before opening the location dialog.
            # Chromium can retain the dismissed modal's AX tree until the next click.
            release_button = _wait_ax_onscreen(
                page,
                LABELS_RELEASE,
                roles=BUTTON_ROLES,
                exact=False,
                enabled=True,
                timeout=15.0,
                description="active control",
            )
            with host.state.lock:
                lease = host.state.control_lease
                control_credential = lease.credential if lease is not None else None
            if not control_credential:
                raise AssertionError("control claim did not create a Host control credential")

            _open_star_map(page)
            _save_manual_observer_site(
                page,
                hud_trigger_labels=LABELS_MOUNT_LOCATION,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
            )

            payload, _, _ = _parse_namespace_payload(page, context="initial manual site")
            _assert_manual_site_payload(
                payload,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
                context="initial manual site",
            )
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="initial manual site",
            )
            _assert_app_writes(page, context="initial manual site")
            _assert_no_browser_errors(page, "initial star-map persistence")
            _assert_strict_csp_on_responses(page, host.base_url)
            print("[PASS] real UI writes manual observer site into the isolated JSON namespace")

            _release_before_reload(page, host, release_button)
            _assert_no_sensitive_storage(page, host, control_credential, context="control release")
            _assert_app_writes(page, context="control release")
            # Full document reload in the same origin: cookies persist, JS memory does not.
            _reload_page(page, host)
            _wait_ax(
                page,
                LABELS_CLAIM,
                roles=BUTTON_ROLES,
                enabled=True,
                description="control available after reload without automatic reclaim",
            )
            print("[PASS] Host accepted release and the reloaded page has no control")
            payload, _, _ = _parse_namespace_payload(page, context="after site reload")
            _assert_manual_site_payload(
                payload,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
                context="after site reload",
            )
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="after site reload",
            )
            _open_star_map(page)
            _verify_manual_site_fields_ui(
                page,
                hud_trigger_labels=LABELS_MANUAL_LOCATION,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
            )
            _assert_no_browser_errors(page, "reloaded manual observer site")
            _assert_strict_csp_on_responses(page, host.base_url)
            print("[PASS] full reload restores manual coordinates through the visible location dialog")

            # Fresh document for the time dialog; Compose Web may retain a
            # dismissed modal's accessibility DOM until reload.
            _reload_page(page, host)
            # This grant must be held until we expire it with the dialog open,
            # including on slow CI machines. The first release uses the normal TTL.
            with host.state.lock:
                host.state.control_lease_seconds = 180.0
            _tap_ax(page, LABELS_CLAIM, roles=BUTTON_ROLES, exact=False, description="second claim")
            _wait_ax(page, LABELS_RELEASE, roles=BUTTON_ROLES, enabled=True, description="second grant")
            with host.state.lock:
                lease = host.state.control_lease
                if lease is None:
                    raise AssertionError("Host did not issue a second grant")
                control_credential = lease.credential
            _reload_page(page, host)
            _wait_ax(page, LABELS_TAKEOVER, roles=BUTTON_ROLES, enabled=True, description="observer after reload")
            _assert_no_sensitive_storage(page, host, control_credential, context="unreleased reload")
            _open_star_map(page)
            _set_manual_star_map_time(page, host, MANUAL_TIME_TEXT)
            expected_epoch = int(
                page.evaluate("new Date(2031, 1, 3, 4, 5, 0, 0).getTime()")
            )
            payload, _, _ = _parse_namespace_payload(page, context="initial manual time")
            _assert_namespace_policy(
                payload,
                context="initial manual time",
                required_keys=("star_map_epoch_millis",),
            )
            if payload.get("star_map_epoch_millis") != str(expected_epoch):
                raise AssertionError(
                    "star_map_epoch_millis mismatch: "
                    f"expected {expected_epoch}, got {payload.get('star_map_epoch_millis')!r}"
                )
            _assert_manual_site_payload(
                payload,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
                context="initial manual time",
            )
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="initial manual time",
            )
            _assert_app_writes(page, context="initial manual time")
            _assert_no_browser_errors(page, "initial manual star-map time")
            _assert_strict_csp_on_responses(page, host.base_url)
            print("[PASS] manual time survives lease expiry after a direct, unreleased reload")

            _reload_page(page, host)
            payload, _, _ = _parse_namespace_payload(page, context="after time reload")
            _assert_manual_site_payload(
                payload,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
                context="after time reload",
            )
            if payload.get("star_map_epoch_millis") != str(expected_epoch):
                raise AssertionError("manual star-map time did not survive reload")
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="after time reload",
            )
            _open_star_map(page)
            _verify_star_map_time_ui(page, MANUAL_TIME_TEXT)
            _verify_manual_site_fields_ui(
                page,
                hud_trigger_labels=LABELS_MANUAL_LOCATION,
                latitude=MANUAL_LATITUDE,
                longitude=MANUAL_LONGITUDE,
            )
            _assert_no_browser_errors(page, "reloaded star-map preferences")
            _assert_strict_csp_on_responses(page, host.base_url)
            print("[PASS] full reload restores both manual site and time through visible UI")

            # Malformed JSON must not crash the page or block later real UI writes.
            _raw_storage_set(page, "{broken")
            _reload_page(page, host)
            _open_star_map(page)
            _wait_ax_onscreen(
                page,
                LABELS_SET_LOCATION,
                roles=BUTTON_ROLES,
                exact=True,
                enabled=True,
                timeout=15.0,
                description="unset observer-location fallback after malformed JSON",
            )
            _save_manual_observer_site(
                page,
                hud_trigger_labels=LABELS_SET_LOCATION,
                latitude=RECOVERED_LATITUDE,
                longitude=RECOVERED_LONGITUDE,
            )
            recovered_payload, _, _ = _parse_namespace_payload(
                page,
                context="after malformed JSON recovery",
            )
            _assert_manual_site_payload(
                recovered_payload,
                latitude=RECOVERED_LATITUDE,
                longitude=RECOVERED_LONGITUDE,
                context="after malformed JSON recovery",
            )
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="after malformed JSON recovery",
            )
            _assert_app_writes(page, context="after malformed JSON recovery")
            _assert_no_browser_errors(page, "malformed preference JSON")
            _assert_strict_csp_on_responses(page, host.base_url)
            print("[PASS] malformed JSON falls back safely and a real UI write restores valid JSON")

            # Seed sensitive keys beside valid preferences, then force a real app write.
            seeded = dict(recovered_payload)
            seeded.update(
                {
                    "auth_token": "must-not-persist",
                    "star_map_control_credential": "must-not-persist",
                    "star_map_client_session": "must-not-persist",
                    "password": "must-not-persist",
                    "session": "must-not-persist",
                    "plate_focal_length_mm": "420",
                    "star_map_show_fov_overlay": "true",
                }
            )
            _raw_storage_set(page, json.dumps(seeded, ensure_ascii=False))
            _reload_page(page, host)
            _open_star_map(page)
            _open_observing_tools(page)
            overlay_switch = _find_panel_target(
                page,
                LABELS_FOV_OVERLAY,
                roles={*SWITCH_ROLES, *BUTTON_ROLES},
                timeout=15.0,
            )
            page.click(overlay_switch.x, overlay_switch.y)

            def sanitized() -> Optional[Tuple[Dict[str, Any], str]]:
                snapshot = _local_storage_snapshot(page)
                raw = snapshot.get(STORAGE_KEY)
                if raw is None:
                    return None
                try:
                    parsed = json.loads(raw)
                except Exception:
                    return None
                if not isinstance(parsed, dict):
                    return None
                if parsed.get("star_map_show_fov_overlay") != "false":
                    return None
                return parsed, raw

            final_payload, _ = wait_until(
                sanitized,
                timeout=8.0,
                description="FOV overlay switch persisted false and sanitized storage",
            )
            _assert_namespace_policy(
                final_payload,
                context="sensitive-key sanitization",
                required_keys=(
                    "star_map_show_fov_overlay",
                    "plate_focal_length_mm",
                    "star_map_client_site_latitude",
                    "star_map_client_site_longitude",
                ),
            )
            for forbidden in (
                "auth_token",
                "star_map_control_credential",
                "star_map_client_session",
                "password",
                "session",
            ):
                if forbidden in final_payload:
                    raise AssertionError(
                        f"sensitive preference key {forbidden!r} survived the app write"
                    )
            if final_payload.get("plate_focal_length_mm") != "420":
                raise AssertionError("safe allowed preference was not retained")
            _assert_manual_site_payload(
                final_payload,
                latitude=RECOVERED_LATITUDE,
                longitude=RECOVERED_LONGITUDE,
                context="sensitive-key sanitization",
            )
            _assert_no_sensitive_storage(
                page,
                host,
                control_credential,
                context="sensitive-key sanitization",
            )
            _assert_app_writes(page, context="sensitive-key sanitization")
            _assert_no_browser_errors(page, "sensitive-key sanitization")
            _assert_strict_csp_on_responses(page, host.base_url)
            page.screenshot(artifacts / "star-map-preferences.png")
            print("[PASS] real UI write drops injected sensitive keys and retains safe preferences")
            print(f"PASS star-map Web localStorage persistence ({STORAGE_KEY})")
        except Exception as error:
            _diagnose_failure(page, artifacts, error)
            raise
        finally:
            page.close()


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"),
        help="Current production Compose Wasm distribution directory.",
    )
    parser.add_argument("--chrome", help="Optional explicit Chrome/Chromium executable.")
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=pathlib.Path("build/remote-web-star-map-preferences"),
        help="Directory for failure screenshots and diagnostics.",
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
