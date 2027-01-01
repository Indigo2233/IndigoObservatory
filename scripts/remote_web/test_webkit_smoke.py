#!/usr/bin/env python3
"""Local Playwright WebKit smoke for strict-CSP Compose Wasm (P3/P4).

This is a local engine smoke test for the existing shared workspace and the
P4 public Live route.  It serves an already-built dist with the loopback mock
Hosts and never builds Wasm, edits product code, or touches real hardware.

Playwright WebKit is an engine approximation. It does not establish real
iPhone/iPad Safari 18.2+ compatibility.
"""

from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import io
import json
import pathlib
import platform
import sys
import time
import traceback
import urllib.parse
from typing import Any, Dict, List, Optional, Sequence, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
ROOT = pathlib.Path(__file__).resolve().parents[2]
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

try:
    from playwright.sync_api import Page, Response, sync_playwright
    PLAYWRIGHT_IMPORT_ERROR: Optional[BaseException] = None
except ImportError as exc:  # pragma: no cover - environment diagnostic
    PLAYWRIGHT_IMPORT_ERROR = exc

try:
    from PIL import Image
    PILLOW_IMPORT_ERROR: Optional[BaseException] = None
except ImportError as exc:  # pragma: no cover - environment diagnostic
    Image = None  # type: ignore[assignment]
    PILLOW_IMPORT_ERROR = exc

from mock_host import STRICT_CSP, MockRemoteHost
from mock_live_host import LiveConfig, MockLiveHost

DEFAULT_ARTIFACTS = pathlib.Path("out/parity/webkit-smoke")
DEFAULT_DIST_CANDIDATES = (
    pathlib.Path("out/parity/wave3-live-dev-dist"),
    pathlib.Path("out/parity/wave3-dev-dist"),
)

VIEWPORT = {"width": 1280, "height": 900}
MIN_PIXEL_SAMPLES = 1_500
STABLE_SCREENSHOT_SECONDS = 1.0
DEFAULT_TIMEOUT = 45.0

# WebKit/Skiko logs these GL diagnostics while still rendering the Compose
# canvas successfully.  They are recorded as environment diagnostics; any
# other console error, page exception, CSP violation, or failed request fails
# the smoke test.
KNOWN_WEBKIT_DIAGNOSTICS = (
    "WebGL: non-portable extension enabled: WEBGL_polygon_mode",
    "WebGL: INVALID_ENUM: getParameter: invalid parameter name, "
    "WEBGL_debug_renderer_info not enabled",
)

CSP_INIT_SCRIPT = """
window.__indigoWebkitSmokeCspViolations = [];
window.addEventListener("securitypolicyviolation", function (event) {
  window.__indigoWebkitSmokeCspViolations.push({
    blockedURI: String(event.blockedURI || ""),
    violatedDirective: String(event.violatedDirective || ""),
    effectiveDirective: String(event.effectiveDirective || ""),
    originalPolicy: String(event.originalPolicy || "")
  });
});
"""

LIVE_FORBIDDEN_BUTTONS = (
    "拍摄",
    "星图",
    "器材",
    "影像",
    "文件",
    "设置",
    "目标库",
    "申请控制权",
    "接管控制权",
    "释放控制权",
    "Capture",
    "Star map",
    "Equipment",
    "Media",
    "Files",
    "Settings",
    "Target library",
    "Claim control",
    "Take over control",
    "Release control",
)

WORKSPACE_FORBIDDEN_BUTTONS = (
    "申请控制权",
    "接管控制权",
    "释放控制权",
    "Claim control",
    "Take over control",
    "Release control",
)


def _utc_now() -> str:
    return (
        datetime.datetime.now(datetime.timezone.utc)
        .isoformat()
        .replace("+00:00", "Z")
    )


def _sha256(path: pathlib.Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _quiet_server(host: Any) -> None:
    """Keep expected browser keep-alive resets out of the smoke output."""
    server = getattr(host, "_server", None)
    if server is not None:
        server.handle_error = lambda *_args, **_kwargs: None


def _solid_jpeg(width: int, height: int, color: Tuple[int, int, int]) -> bytes:
    assert Image is not None
    image = Image.new("RGB", (width, height), color)
    buffer = io.BytesIO()
    image.save(buffer, format="JPEG", quality=95)
    data = buffer.getvalue()
    if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
        raise AssertionError("Pillow did not produce a valid JPEG fixture")
    return data


def _wait_until(
    predicate,
    *,
    timeout: float,
    description: str,
    interval: float = 0.2,
):
    deadline = time.monotonic() + timeout
    last: Any = None
    while time.monotonic() < deadline:
        last = predicate()
        if last:
            return last
        time.sleep(interval)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s waiting for {description}; last={last!r}"
    )


def _attach_capture(page: Page) -> Dict[str, Any]:
    capture: Dict[str, Any] = {
        "page": page,
        "console": [],
        "pageErrors": [],
        "failedRequests": [],
        "responses": [],
        "requests": [],
        "dialogs": [],
    }
    page.add_init_script(CSP_INIT_SCRIPT)
    page.on(
        "console",
        lambda msg: capture["console"].append((msg.type, msg.text)),
    )

    def on_page_error(error: Exception) -> None:
        # The message alone loses the Wasm function indices needed to locate a trap.
        message = str(error)
        stack = getattr(error, "stack", None)
        if stack:
            message = stack if message in stack else f"{message}\n{stack}"
        capture["pageErrors"].append(message)

    page.on("pageerror", on_page_error)
    page.on(
        "requestfailed",
        lambda request: capture["failedRequests"].append(
            f"{request.method} {request.url} :: {request.failure}"
        ),
    )
    page.on(
        "request",
        lambda request: capture["requests"].append((request.method, request.url)),
    )

    def on_response(response: Response) -> None:
        try:
            csp = response.headers.get("content-security-policy")
        except Exception:
            csp = None
        try:
            method = response.request.method
        except Exception:
            method = ""
        capture["responses"].append(
            {
                "status": response.status,
                "url": response.url,
                "method": method,
                "csp": csp,
            }
        )

    page.on("response", on_response)

    def on_dialog(dialog) -> None:
        capture["dialogs"].append(dialog.message)
        try:
            dialog.dismiss()
        except Exception:
            pass

    page.on("dialog", on_dialog)
    return capture


def _aria_snapshot(page: Page) -> str:
    return page.locator("body").aria_snapshot(timeout=4_000)


def _assert_no_page_errors(capture: Dict[str, Any], label: str) -> None:
    if capture["pageErrors"]:
        raise AssertionError(f"[{label}] page error: {capture['pageErrors'][0]}")


def _wait_for_aria_groups(
    capture: Dict[str, Any],
    groups: Sequence[Sequence[str]],
    *,
    timeout: float,
    description: str,
) -> str:
    deadline = time.monotonic() + timeout
    last_snapshot = ""
    last_error: Optional[BaseException] = None
    missing: List[Sequence[str]] = list(groups)
    while time.monotonic() < deadline:
        _assert_no_page_errors(capture, description)
        try:
            last_snapshot = _aria_snapshot(capture["page"])
            last_error = None
        except Exception as exc:
            last_error = exc
            time.sleep(0.25)
            continue
        _assert_no_page_errors(capture, description)
        missing = [
            group
            for group in groups
            if not any(option in last_snapshot for option in group)
        ]
        if not missing:
            return last_snapshot
        time.sleep(0.25)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s waiting for {description}; "
        f"missing={list(missing)!r}; last_error={last_error!r}; "
        f"snapshot={last_snapshot[:1200]!r}"
    )


def _wait_for_role_any(
    page: Page,
    role: str,
    names: Sequence[str],
    *,
    timeout: float,
    description: str,
) -> str:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for name in names:
            try:
                if page.get_by_role(role, name=name, exact=True).count() > 0:
                    return name
            except Exception:
                pass
        time.sleep(0.2)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s waiting for {description} "
        f"({role} {list(names)!r})"
    )


def _click_role_via_canvas(
    page: Page,
    role: str,
    names: Sequence[str],
    *,
    timeout: float,
    description: str,
) -> Dict[str, Any]:
    """Use the Compose semantics node for location and a real mouse click.

    Compose Wasm places its semantic DOM over the canvas for assistive tech
    while the canvas owns pointer input.  Playwright therefore gets the
    semantic bounding box and sends the real click to the canvas coordinates.
    """
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for name in names:
            try:
                locator = page.get_by_role(role, name=name, exact=True)
                if locator.count() == 0:
                    continue
                box = locator.first.bounding_box()
            except Exception:
                continue
            if not box or box["width"] <= 0 or box["height"] <= 0:
                continue
            x = box["x"] + box["width"] / 2.0
            y = box["y"] + box["height"] / 2.0
            page.mouse.move(x, y)
            page.mouse.click(x, y)
            return {"role": role, "name": name, "x": x, "y": y}
        time.sleep(0.2)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s locating {description} "
        f"({role} {list(names)!r})"
    )


def _screenshot_probe(
    page: Page,
    color: str,
) -> Tuple[bytes, int, bytes]:
    assert Image is not None
    data = page.screenshot(full_page=False)
    with Image.open(io.BytesIO(data)) as image:
        rgb = image.convert("RGB")
        width, height = rgb.size
        pixels = rgb.load()
        count = 0
        samples = bytearray()
        for y in range(0, height, 4):
            for x in range(0, width, 4):
                r, g, b = pixels[x, y]
                samples.extend((r, g, b))
                if color == "magenta":
                    matched = r >= 170 and b >= 150 and g <= 110
                elif color == "green":
                    matched = g >= 170 and r <= 110 and b <= 150
                else:
                    raise ValueError(f"unknown color fixture: {color}")
                if matched:
                    count += 1
    return data, count, hashlib.sha256(samples).digest()


def _wait_for_rendered_color(
    page: Page,
    path: pathlib.Path,
    color: str,
    *,
    timeout: float,
) -> int:
    deadline = time.monotonic() + timeout
    last_count = 0
    last_signature: Optional[bytes] = None
    stable_since = 0.0
    last_error: Optional[BaseException] = None
    while time.monotonic() < deadline:
        try:
            data, last_count, signature = _screenshot_probe(page, color)
            last_error = None
            now = time.monotonic()
            if last_count >= MIN_PIXEL_SAMPLES:
                if signature == last_signature:
                    if now - stable_since >= STABLE_SCREENSHOT_SECONDS:
                        path.write_bytes(data)
                        return last_count
                else:
                    last_signature = signature
                    stable_since = now
            else:
                last_signature = None
                stable_since = 0.0
        except Exception as exc:
            last_error = exc
            last_signature = None
            stable_since = 0.0
        time.sleep(0.25)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s waiting for stable rendered {color} frame; "
        f"last_count={last_count}, last_error={last_error!r}"
    )


def _assert_roles_absent(
    page: Page,
    labels: Sequence[str],
    *,
    description: str,
) -> None:
    present: List[str] = []
    for label in labels:
        try:
            if page.get_by_role("button", name=label, exact=True).count() > 0:
                present.append(label)
        except Exception:
            continue
    if present:
        raise AssertionError(f"{description}: unexpected buttons {present!r}")


def _same_origin(url: str, base_url: str) -> bool:
    return url == base_url or url.startswith(base_url + "/")


def _assert_runtime_clean(
    capture: Dict[str, Any],
    base_url: str,
    *,
    label: str,
    allow_mutating_requests: bool = False,
) -> Dict[str, Any]:
    _assert_no_page_errors(capture, label)
    if capture["dialogs"]:
        raise AssertionError(f"[{label}] unexpected dialogs: {capture['dialogs'][:5]!r}")
    if capture["failedRequests"]:
        raise AssertionError(
            f"[{label}] failed requests: {capture['failedRequests'][:5]!r}"
        )

    unexpected_errors = [
        text
        for kind, text in capture["console"]
        if kind == "error"
        and not any(marker in text for marker in KNOWN_WEBKIT_DIAGNOSTICS)
    ]
    if unexpected_errors:
        raise AssertionError(
            f"[{label}] unexpected console errors: {unexpected_errors[:5]!r}"
        )
    csp_console = [
        text
        for _kind, text in capture["console"]
        if "content security policy" in text.lower()
    ]
    if csp_console:
        raise AssertionError(f"[{label}] CSP console messages: {csp_console[:5]!r}")

    page: Page = capture["page"]
    try:
        violations = page.evaluate(
            "window.__indigoWebkitSmokeCspViolations || []"
        )
    except Exception as exc:
        raise AssertionError(f"[{label}] could not read CSP violations: {exc!r}") from exc
    if violations:
        raise AssertionError(f"[{label}] CSP violations: {violations[:5]!r}")

    bad_responses = [
        {"status": item["status"], "url": item["url"]}
        for item in capture["responses"]
        if int(item["status"]) >= 400
        and "/favicon.ico" not in urllib.parse.urlsplit(item["url"]).path
    ]
    if bad_responses:
        raise AssertionError(f"[{label}] HTTP errors: {bad_responses[:5]!r}")

    same_origin_200 = [
        item
        for item in capture["responses"]
        if int(item["status"]) == 200 and _same_origin(item["url"], base_url)
    ]
    if len(same_origin_200) < 3:
        raise AssertionError(
            f"[{label}] expected same-origin resources, got {same_origin_200!r}"
        )
    bad_csp = [
        {"url": item["url"], "csp": item["csp"]}
        for item in same_origin_200
        if item["csp"] != STRICT_CSP
    ]
    if bad_csp:
        raise AssertionError(f"[{label}] strict CSP mismatch: {bad_csp[:5]!r}")

    if not allow_mutating_requests:
        mutating = [
            (method, url)
            for method, url in capture["requests"]
            if _same_origin(url, base_url)
            and method.upper() not in ("GET", "HEAD", "OPTIONS")
        ]
        if mutating:
            raise AssertionError(f"[{label}] unexpected mutating requests: {mutating[:5]!r}")

    def wasm_responses() -> List[Dict[str, Any]]:
        result = []
        for item in capture["responses"]:
            path = urllib.parse.urlsplit(item["url"]).path.lower()
            if int(item["status"]) == 200 and path.endswith(".wasm"):
                result.append(item)
        return result

    wasm = wasm_responses()
    if len({item["url"] for item in wasm}) < 2:
        raise AssertionError(
            f"[{label}] expected at least two Compose Wasm responses, got {wasm!r}"
        )

    known_diagnostics = sorted(
        {
            text
            for _kind, text in capture["console"]
            if any(marker in text for marker in KNOWN_WEBKIT_DIAGNOSTICS)
        }
    )
    return {
        "sameOrigin200": len(same_origin_200),
        "wasmResponses": [
            {
                "status": item["status"],
                "url": item["url"],
            }
            for item in wasm
        ],
        "knownDiagnostics": known_diagnostics,
        "allConsole": [
            {"type": kind, "text": text} for kind, text in capture["console"]
        ],
    }


def _record_check(result: Dict[str, Any], message: str) -> None:
    result["checks"].append(message)
    print(f"[PASS] {result['mode']}: {message}", flush=True)


def _new_result(mode: str) -> Dict[str, Any]:
    return {
        "mode": mode,
        "passed": False,
        "checks": [],
        "error": None,
        "traceback": None,
        "runtime": None,
        "artifacts": {},
    }


def _run_live(
    browser,
    dist: pathlib.Path,
    artifacts: pathlib.Path,
    timeout: float,
) -> Dict[str, Any]:
    result = _new_result("live")
    host: Optional[MockLiveHost] = None
    context = None
    capture: Optional[Dict[str, Any]] = None
    try:
        host = MockLiveHost(dist)
        _quiet_server(host)
        main_jpeg = _solid_jpeg(320, 180, (255, 0, 223))
        stack_jpeg = _solid_jpeg(320, 180, (0, 255, 64))
        host.live.set_frame("main", 12, main_jpeg)
        host.live.set_frame("stack", 4, stack_jpeg)
        config = LiveConfig(
            source_mode="compare",
            title="M42 猎户座大星云",
            object_type="发射星云",
            distance="约 1,350 光年",
            description="Plain text only <b>literal</b>",
            show_viewer_count=True,
            show_stack_stats=True,
            allow_save_preview=False,
            stack_count=12,
            total_exposure_seconds=360.0,
        )
        watch_code = "webkit-smoke-code"
        if not host.live.start(config=config, watch_code=watch_code):
            raise AssertionError("Mock Live did not enter LIVE")
        host.start()

        context = browser.new_context(viewport=VIEWPORT)
        page = context.new_page()
        capture = _attach_capture(page)
        page.goto(
            host.live_entry_url(watch_code),
            wait_until="domcontentloaded",
            timeout=int(timeout * 1000),
        )

        snapshot = _wait_for_aria_groups(
            capture,
            (
                ("靛空台 Live", "Indigo Observatory · Live"),
                ("M42 猎户座大星云",),
                ("发射星云",),
                ("约 1,350 光年",),
                ("Plain text only <b>literal</b>",),
                ("LIVE",),
                ("1 人观看", "1 watching"),
                ("已叠加 12 张", "Frames 12"),
                ("累计曝光 360.0 秒", "Exposure 360.0 s"),
            ),
            timeout=timeout,
            description="public Live Compose content",
        )
        _record_check(result, "Compose Wasm rendered public Live text and stats")

        parsed = urllib.parse.urlsplit(page.url)
        if parsed.path != "/live" or parsed.query:
            raise AssertionError(
                f"Live entry did not redirect to clean /live: {page.url!r}"
            )
        if watch_code in page.url:
            raise AssertionError("Watch code remained in the browser URL")
        if urllib.parse.urlsplit(host.live_entry_url(watch_code)).query == "":
            raise AssertionError("Live entry helper did not include the watch code")
        open_log = host.live.snapshot_open_log()
        if not open_log or open_log[-1].get("status") != 303:
            raise AssertionError(f"Expected 303 open log, got {open_log[-1:]!r}")
        set_cookie = str(open_log[-1].get("set_cookie") or "")
        for marker in ("indigo_live=", "Path=/", "HttpOnly", "SameSite=Strict"):
            if marker not in set_cookie:
                raise AssertionError(
                    f"Expected {marker!r} in server Set-Cookie, got {set_cookie!r}"
                )
        if watch_code in set_cookie or open_log[-1].get("location") != "/live":
            raise AssertionError(f"Unexpected Live open log: {open_log[-1]!r}")
        _record_check(result, "host redirect and raw Set-Cookie keep code out of URL/cookie")

        cookies = context.cookies(host.base_url)
        live_cookie = next(
            (cookie for cookie in cookies if cookie.get("name") == "indigo_live"),
            None,
        )
        if live_cookie is None:
            raise AssertionError("indigo_live cookie missing after redirect")
        if live_cookie.get("httpOnly") is not True:
            raise AssertionError(f"indigo_live cookie is not HttpOnly: {live_cookie!r}")
        if live_cookie.get("path") != "/":
            raise AssertionError(f"indigo_live path is not /: {live_cookie!r}")
        if any(cookie.get("name") == "indigo_remote" for cookie in cookies):
            raise AssertionError("Live entry created an indigo_remote cookie")
        if page.evaluate("document.cookie.includes('indigo_live')") is not False:
            raise AssertionError("HttpOnly indigo_live cookie is visible to JavaScript")
        result["cookieSameSiteReportedByWebKit"] = live_cookie.get("sameSite")
        _record_check(result, "HttpOnly indigo_live cookie is isolated from scripts")

        _assert_roles_absent(
            page,
            LIVE_FORBIDDEN_BUTTONS,
            description="Live read-only boundary",
        )
        _record_check(result, "public Live accessibility tree exposes no control actions")

        runtime = _assert_runtime_clean(capture, host.base_url, label="live")
        result["runtime"] = runtime
        _record_check(
            result,
            f"strict CSP and runtime clean ({len(runtime['wasmResponses'])} Wasm responses)",
        )

        _wait_until(
            lambda: any(
                item.get("status") == 200 and item.get("source") == "main"
                for item in host.live.snapshot_frame_log()
            ),
            timeout=timeout,
            description="initial public main frame request",
        )
        _wait_for_aria_groups(
            capture,
            (
                ("实时叠加", "Live stack"),
                ("全屏观看", "Full screen"),
            ),
            timeout=12.0,
            description="Live frame stats and viewer footer",
        )
        main_path = artifacts / "live-main.png"
        main_samples = _wait_for_rendered_color(
            page,
            main_path,
            "magenta",
            timeout=timeout,
        )
        result["artifacts"]["main"] = str(main_path)
        result["mainColorSamples"] = main_samples
        _record_check(
            result,
            f"main frame rendered visibly in WebKit ({main_samples} magenta samples)",
        )

        click_stack = _click_role_via_canvas(
            page,
            "button",
            ("叠加", "Stack"),
            timeout=12.0,
            description="Live stack source button",
        )
        _wait_until(
            lambda: any(
                item.get("status") == 200 and item.get("source") == "stack"
                for item in host.live.snapshot_frame_log()
            ),
            timeout=timeout,
            description="stack frame request after real canvas click",
        )
        stack_path = artifacts / "live-stack.png"
        stack_samples = _wait_for_rendered_color(
            page,
            stack_path,
            "green",
            timeout=timeout,
        )
        result["artifacts"]["stack"] = str(stack_path)
        result["stackColorSamples"] = stack_samples
        result["stackClick"] = click_stack
        _record_check(
            result,
            f"read-only source switch rendered stack frame ({stack_samples} green samples)",
        )

        red_click = _click_role_via_canvas(
            page,
            "button",
            ("红光模式", "Red light"),
            timeout=12.0,
            description="Live red-light toggle",
        )
        normal_label = _wait_for_role_any(
            page,
            "button",
            ("标准光", "Normal light"),
            timeout=12.0,
            description="Live normal-light toggle after enabling red mode",
        )
        restore_click = _click_role_via_canvas(
            page,
            "button",
            ("标准光", "Normal light"),
            timeout=12.0,
            description="Live normal-light restore toggle",
        )
        red_label = _wait_for_role_any(
            page,
            "button",
            ("红光模式", "Red light"),
            timeout=12.0,
            description="Live red-light label after restoring normal mode",
        )
        result["redLightToggle"] = {
            "enable": red_click,
            "normalLabel": normal_label,
            "restore": restore_click,
            "restoredRedLabel": red_label,
        }
        _record_check(result, "red-light mode toggles and restores via real interactions")

        if page.evaluate("document.querySelectorAll('b,x-live-probe,img#xss-probe').length") != 0:
            raise AssertionError("Public description markup became DOM elements")
        if host.live.snapshot_private_visits():
            raise AssertionError(
                f"Live page touched private routes: {host.live.snapshot_private_visits()[:5]!r}"
            )
        _record_check(result, "description stays literal and Live never touches private routes")

        runtime = _assert_runtime_clean(capture, host.base_url, label="live-final")
        result["runtime"] = runtime
        result["passed"] = True
    except Exception as exc:
        result["error"] = f"{type(exc).__name__}: {exc}"
        result["traceback"] = traceback.format_exc()
        if capture is not None:
            try:
                failure_path = artifacts / "live-failure.png"
                capture["page"].screenshot(path=str(failure_path), full_page=False)
                result["artifacts"]["failure"] = str(failure_path)
            except Exception:
                pass
            result["runtime"] = {
                "pageErrors": capture["pageErrors"],
                "failedRequests": capture["failedRequests"],
                "allConsole": [
                    {"type": kind, "text": text}
                    for kind, text in capture["console"]
                ],
            }
    finally:
        if capture is not None and result.get("runtime") is None:
            result["runtime"] = {
                "pageErrors": capture["pageErrors"],
                "failedRequests": capture["failedRequests"],
                "allConsole": [
                    {"type": kind, "text": text}
                    for kind, text in capture["console"]
                ],
            }
        if context is not None:
            try:
                context.close()
            except Exception:
                pass
        if host is not None:
            try:
                host.stop()
            except Exception:
                pass
    return result


def _run_workspace(
    browser,
    dist: pathlib.Path,
    artifacts: pathlib.Path,
    timeout: float,
) -> Dict[str, Any]:
    result = _new_result("workspace")
    host: Optional[MockRemoteHost] = None
    context = None
    capture: Optional[Dict[str, Any]] = None
    try:
        host = MockRemoteHost(dist)
        _quiet_server(host)
        host.start()
        context = browser.new_context(viewport=VIEWPORT)
        page = context.new_page()
        capture = _attach_capture(page)
        page.goto(
            host.view_url,
            wait_until="domcontentloaded",
            timeout=int(timeout * 1000),
        )

        snapshot = _wait_for_aria_groups(
            capture,
            (
                ("靛空台", "Indigo Observatory"),
                ("只读观看", "只读", "Read-only", "View-only"),
                ("星图", "Star map"),
                ("拍摄", "Capture"),
                ("影像", "Media"),
                ("器材", "Equipment"),
                ("工具", "Tools"),
            ),
            timeout=timeout,
            description="shared workspace read-only shell",
        )
        if urllib.parse.urlsplit(page.url).path != "/":
            raise AssertionError(
                f"View link did not redirect to shared workspace root: {page.url!r}"
            )
        _record_check(result, "read-only shared workspace loaded Compose Wasm and navigation")

        _assert_roles_absent(
            page,
            WORKSPACE_FORBIDDEN_BUTTONS,
            description="view-only workspace boundary",
        )
        runtime = _assert_runtime_clean(
            capture,
            host.base_url,
            label="workspace",
        )
        result["runtime"] = runtime
        _record_check(
            result,
            f"strict CSP and GET-only traffic ({len(runtime['wasmResponses'])} Wasm responses)",
        )

        equipment_click = _click_role_via_canvas(
            page,
            "button",
            ("器材", "Equipment"),
            timeout=12.0,
            description="workspace equipment navigation",
        )
        result["equipmentClick"] = equipment_click
        _wait_for_aria_groups(
            capture,
            (
                (
                    "主相机 未连接",
                    "导星相机 未连接",
                    "赤道仪 已连接",
                    "Main camera: not connected",
                    "Guide camera: not connected",
                    "Main camera Disconnected",
                    "Guide camera Disconnected",
                    "Mount Connected",
                ),
                ("此连接为只读观看", "只读观看", "Read-only", "View-only"),
            ),
            timeout=timeout,
            description="equipment page rows and read-only notice",
        )
        page.wait_for_timeout(700)
        equipment_path = artifacts / "workspace-equipment.png"
        page.screenshot(path=str(equipment_path), full_page=False)
        result["artifacts"]["equipment"] = str(equipment_path)
        _record_check(result, "equipment navigation works and preserves read-only state")

        _click_role_via_canvas(
            page,
            "button",
            ("工具", "Tools"),
            timeout=12.0,
            description="workspace tools navigation",
        )
        _wait_for_aria_groups(
            capture,
            (
                ("工具台", "Tool bench", "实时叠加", "Live stacking"),
                ("后期叠加", "Post stacking", "Post-processing"),
            ),
            timeout=timeout,
            description="read-only tools page",
        )
        _record_check(result, "tools navigation exposes the shared tool page")

        _click_role_via_canvas(
            page,
            "button",
            ("拍摄", "Capture"),
            timeout=12.0,
            description="workspace capture navigation",
        )
        _wait_for_aria_groups(
            capture,
            (
                ("未连接相机", "No camera connected"),
                ("扫描设备", "Scan devices"),
                ("只读观看", "只读", "Read-only", "View-only"),
            ),
            timeout=timeout,
            description="read-only capture page",
        )
        _record_check(result, "capture navigation returns to the shared capture page")

        _assert_roles_absent(
            page,
            WORKSPACE_FORBIDDEN_BUTTONS,
            description="view-only workspace boundary after navigation",
        )
        runtime = _assert_runtime_clean(
            capture,
            host.base_url,
            label="workspace-final",
        )
        result["runtime"] = runtime
        result["passed"] = True
    except Exception as exc:
        result["error"] = f"{type(exc).__name__}: {exc}"
        result["traceback"] = traceback.format_exc()
        if capture is not None:
            try:
                failure_path = artifacts / "workspace-failure.png"
                capture["page"].screenshot(path=str(failure_path), full_page=False)
                result["artifacts"]["failure"] = str(failure_path)
            except Exception:
                pass
            result["runtime"] = {
                "pageErrors": capture["pageErrors"],
                "failedRequests": capture["failedRequests"],
                "allConsole": [
                    {"type": kind, "text": text}
                    for kind, text in capture["console"]
                ],
            }
    finally:
        if capture is not None and result.get("runtime") is None:
            result["runtime"] = {
                "pageErrors": capture["pageErrors"],
                "failedRequests": capture["failedRequests"],
                "allConsole": [
                    {"type": kind, "text": text}
                    for kind, text in capture["console"]
                ],
            }
        if context is not None:
            try:
                context.close()
            except Exception:
                pass
        if host is not None:
            try:
                host.stop()
            except Exception:
                pass
    return result


def _resolve_dist(arg: Optional[str]) -> pathlib.Path:
    if arg:
        path = pathlib.Path(arg)
        return (path if path.is_absolute() else ROOT / path).resolve()
    for candidate in DEFAULT_DIST_CANDIDATES:
        path = (ROOT / candidate).resolve()
        if path.is_dir():
            return path
    raise FileNotFoundError(
        "No dev dist found. Expected out/parity/wave3-live-dev-dist "
        "or out/parity/wave3-dev-dist."
    )


def _validate_dist(dist: pathlib.Path) -> Tuple[str, Dict[str, str]]:
    if not dist.is_dir():
        raise FileNotFoundError(f"dist directory not found: {dist}")
    required = ("index.html", "indigo-remote.js")
    for name in required:
        if not (dist / name).is_file():
            raise FileNotFoundError(f"missing dist file: {dist / name}")
    wasm_files = sorted(path for path in dist.rglob("*.wasm") if path.is_file())
    if len(wasm_files) < 2:
        raise FileNotFoundError(
            f"expected at least two .wasm files in {dist}, found {len(wasm_files)}"
        )
    js = (dist / "indigo-remote.js").read_text(encoding="utf-8", errors="replace")
    header_end = js.find("*/")
    body = js[header_end + 2 :] if js.lstrip().startswith("/*") and header_end >= 0 else js
    if 'eval("' in body or "eval('" in body:
        raise ValueError(
            f"{dist / 'indigo-remote.js'} contains webpack runtime eval. "
            "Strict CSP does not allow unsafe-eval; use an expanded dev copy "
            "such as out/parity/wave3-live-dev-dist (or a production dist)."
        )
    fingerprints: Dict[str, str] = {}
    for name in required:
        path = dist / name
        fingerprints[path.name] = _sha256(path)
    for path in wasm_files:
        fingerprints[path.name] = _sha256(path)
    return str(dist), fingerprints


def _limitations() -> List[str]:
    return [
        "Playwright WebKit does not establish Safari compatibility on iPhone/iPad.",
        "No real iOS/iPadOS touch, Safari JIT, WKWebView, device memory, thermal, "
        "safe-area, virtual-keyboard, or network-transition verification was performed.",
    ]


def main(argv: Optional[Sequence[str]] = None) -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    if hasattr(sys.stderr, "reconfigure"):
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist-dir",
        help="Existing strict-CSP Wasm dist (default: out/parity/wave3-live-dev-dist).",
    )
    parser.add_argument(
        "--mode",
        choices=("both", "live", "workspace"),
        default="both",
        help="Smoke target: public Live, shared workspace, or both (default).",
    )
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=DEFAULT_ARTIFACTS,
        help="Directory for screenshots and summary.json under out/parity.",
    )
    parser.add_argument(
        "--timeout",
        type=float,
        default=DEFAULT_TIMEOUT,
        help="Timeout in seconds for page readiness and frame checks.",
    )
    args = parser.parse_args(argv)

    if PLAYWRIGHT_IMPORT_ERROR is not None:
        print(
            f"[ERROR] Python Playwright import failed: {PLAYWRIGHT_IMPORT_ERROR!r}. "
            "Install it with: python -m pip install playwright && "
            "python -m playwright install webkit",
            file=sys.stderr,
        )
        return 2
    if PILLOW_IMPORT_ERROR is not None:
        print(
            f"[ERROR] Pillow import failed: {PILLOW_IMPORT_ERROR!r}. "
            "Install Pillow with: python -m pip install pillow",
            file=sys.stderr,
        )
        return 2

    try:
        dist = _resolve_dist(args.dist_dir)
        dist_text, fingerprints = _validate_dist(dist)
    except Exception as exc:
        print(f"[ERROR] dist validation failed: {type(exc).__name__}: {exc}", file=sys.stderr)
        return 2

    artifacts = args.artifacts_dir
    if not artifacts.is_absolute():
        artifacts = ROOT / artifacts
    artifacts = artifacts.resolve()
    artifacts.mkdir(parents=True, exist_ok=True)

    started_at = _utc_now()
    summary: Dict[str, Any] = {
        "schemaVersion": 1,
        "startedAt": started_at,
        "finishedAt": None,
        "passed": False,
        "mode": args.mode,
        "dist": {"path": dist_text, "sha256": fingerprints},
        "strictCsp": STRICT_CSP,
        "environment": {
            "python": sys.version.split()[0],
            "platform": platform.platform(),
            "pillow": getattr(Image, "__version__", None) if Image is not None else None,
            "playwright": None,
            "webkitVersion": None,
            "webkitExecutable": None,
            "userAgent": None,
        },
        "modes": [],
        "limitations": _limitations(),
    }

    try:
        from importlib.metadata import version as package_version

        summary["environment"]["playwright"] = package_version("playwright")
    except Exception:
        summary["environment"]["playwright"] = "unknown"

    print(
        f"[INFO] dist={dist_text} js={fingerprints.get('indigo-remote.js', '')[:12]}",
        flush=True,
    )
    results: List[Dict[str, Any]] = []
    exit_code = 0
    with sync_playwright() as playwright:
        try:
            browser = playwright.webkit.launch(headless=True)
        except Exception as exc:
            summary["environment"]["webkitExecutable"] = playwright.webkit.executable_path
            summary["setupError"] = f"{type(exc).__name__}: {exc}"
            summary["finishedAt"] = _utc_now()
            (artifacts / "summary.json").write_text(
                json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
                encoding="utf-8",
            )
            print(
                f"[ERROR] Playwright WebKit launch failed: {type(exc).__name__}: {exc}\n"
                "Install the matching browser with: python -m playwright install webkit",
                file=sys.stderr,
            )
            return 2
        try:
            summary["environment"]["webkitVersion"] = browser.version
            summary["environment"]["webkitExecutable"] = playwright.webkit.executable_path
            context = browser.new_context(viewport=VIEWPORT)
            page = context.new_page()
            summary["environment"]["userAgent"] = page.evaluate("navigator.userAgent")
            context.close()
            print(
                f"[INFO] Python {summary['environment']['python']} "
                f"Playwright {summary['environment']['playwright']} "
                f"WebKit {summary['environment']['webkitVersion']} "
                f"executable={summary['environment']['webkitExecutable']}",
                flush=True,
            )

            modes = ["live", "workspace"] if args.mode == "both" else [args.mode]
            for mode in modes:
                if mode == "live":
                    result = _run_live(browser, dist, artifacts, args.timeout)
                else:
                    result = _run_workspace(browser, dist, artifacts, args.timeout)
                results.append(result)
                if not result["passed"]:
                    print(
                        f"[FAIL] {mode}: {result.get('error')}",
                        file=sys.stderr,
                        flush=True,
                    )
                    exit_code = 1
        finally:
            browser.close()

    summary["finishedAt"] = _utc_now()
    summary["modes"] = results
    summary["passed"] = bool(results) and all(item["passed"] for item in results)
    summary_path = artifacts / "summary.json"
    summary_path.write_text(
        json.dumps(summary, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    passed_count = sum(1 for item in results if item["passed"])
    print(
        f"SUMMARY webkit_smoke passed={passed_count}/{len(results)} "
        f"failed={len(results) - passed_count} summary={summary_path}",
        flush=True,
    )
    if exit_code != 0:
        for item in results:
            if not item["passed"] and item.get("traceback"):
                print(item["traceback"], file=sys.stderr, flush=True)
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
