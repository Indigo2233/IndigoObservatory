#!/usr/bin/env python3
"""Strict-CSP Chromium regression for the public P4 Web Live Compose Wasm page.

Uses the production (or --dist-dir) remote-shared Wasm bundle and an independent
loopback mock Host implementing out/parity/live-broadcast-contract.md. The test
drives only the real Live page, real accessibility targets and real network
downloads; it never connects to hardware or the private workspace APIs.
"""

from __future__ import annotations

import argparse
import base64
import pathlib
import struct
import sys
import time
import traceback
import urllib.parse
import zlib
from typing import Any, Callable, Dict, List, Optional, Sequence, Tuple

SCRIPT_DIR = pathlib.Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from cdp_client import ChromeBrowser, PageSession
from mock_host import STRICT_CSP, validate_production_dist
from mock_live_host import (
    LIVE_COOKIE,
    LIVE_VIEWER_TIMEOUT_S,
    LiveConfig,
    MockLiveHost,
)

ROOT = pathlib.Path(__file__).resolve().parents[2]

BRAND = ("Indigo Observatory · Live", "靛空台 Live")
TITLE = ("M42 猎户座大星云",)
OBJECT_TYPE = ("发射星云",)
DISTANCE = ("约 1,350 光年",)
DESCRIPTION_PLAIN = ("plain text only",)
STATUS_LIVE = ("LIVE",)
STATUS_PAUSED = ("PAUSED",)
STATUS_ENDED = ("ENDED", "已结束")
ENDED_DETAIL = (
    "Viewing access ended. Scan the current live code.",
    "观看已失效，请重新扫码。",
)
PAUSED_NOTE = (
    "Broadcast paused. Showing the last image.",
    "广播已暂停，显示上次画面。",
)
VIEWER_COUNT = ("1 watching", "1 人观看")
STACK_STATS_TITLE = ("Live stack", "实时叠加")
STACK_COUNT = ("Frames 12", "已叠加 12 张")
EXPOSURE_SECONDS = ("Exposure 360.0 s", "累计曝光 360.0 秒")
SOURCE_MAIN = ("Single frame", "单帧")
SOURCE_STACK = ("Stack", "叠加")
SOURCE_LABEL = ("Image source", "画面来源")
FULLSCREEN = ("Full screen", "全屏观看")
EXIT_FULLSCREEN = ("Exit full screen", "退出全屏")
ROTATE_IMAGE = ("Rotate image", "旋转画面")
RED_MODE = ("Red light", "红光模式")
NORMAL_MODE = ("Normal light", "标准光")
SAVE_PREVIEW = ("Save preview", "保存预览")
SAVE_STARTED = ("Download started", "已开始下载")
WAITING_FRAME = ("Waiting for image…", "正在等待画面…")

LIVE_DESCRIPTION = (
    '<b>plain text only</b>\n'
    '<img id="xss-probe" src="x" onerror="window.__liveXss=1">\n'
    '<x-live-probe id="xss-probe2">raw</x-live-probe>'
)

FORBIDDEN_CONTROL_EXACT = (
    ("拍摄", "Capture"),
    ("星图", "Star map"),
    ("器材", "Equipment"),
    ("影像", "Media"),
    ("文件", "Files"),
    ("控制", "Control"),
    ("设置", "Settings"),
    ("目标库", "Target library"),
    ("赤道仪控制", "Mount control"),
    ("申请控制权", "Claim control"),
    ("接管控制权", "Take over control"),
    ("释放控制权", "Release control"),
)

FORBIDDEN_CONTROL_PHRASES = (
    "claim control",
    "release control",
    "take over control",
    "remote host",
    "host settings",
    "capture settings",
    "preview tools",
    "mount control",
    "target library",
    "sequence editor",
    "file list",
    "start capture",
    "stop all",
    "申请控制权",
    "接管控制权",
    "释放控制权",
    "主机设置",
    "拍摄设置",
    "预览工具",
    "赤道仪控制",
    "目标库",
    "序列编辑",
    "文件列表",
    "开始拍摄",
    "停止全部",
    "远程观测",
)

COLOR_MAGENTA = "magenta"
COLOR_YELLOW = "yellow"
COLOR_GREEN = "green"
COLOR_CYAN = "cyan"
MIN_COLOR_COUNT = 2_000
MAX_FORBIDDEN_COLOR_COUNT = 500


def wait_until(
    predicate: Callable[[], Any],
    *,
    timeout: float,
    description: str,
    interval: float = 0.12,
) -> Any:
    deadline = time.monotonic() + timeout
    last: Any = None
    while time.monotonic() < deadline:
        last = predicate()
        if last:
            return last
        time.sleep(interval)
    raise AssertionError(
        f"Timed out after {timeout:.1f}s waiting for: {description} (last={last!r})"
    )


def wait_absent(
    page: PageSession,
    labels: Sequence[str],
    *,
    timeout: float = 8.0,
    exact: bool = True,
    description: Optional[str] = None,
) -> None:
    wait_until(
        lambda: page.find_target(labels, exact=exact) is None,
        timeout=timeout,
        description=description or f"UI target absent: {list(labels)}",
    )


def click_target(
    page: PageSession,
    labels: Sequence[str],
    *,
    timeout: float = 12.0,
    exact: bool = True,
) -> None:
    target = page.wait_for_target(labels, timeout=timeout, exact=exact)
    if target.disabled:
        raise AssertionError(f"Target is disabled: {target.label!r}")
    page.click(target.x, target.y)


def ax_names(page: PageSession) -> List[str]:
    names: List[str] = []
    for entry in page.dump_ax_labels(limit=240):
        role, separator, name = entry.partition(":")
        if separator and role == "RootWebArea":
            continue
        names.append(name if separator else entry)
    return names


def make_jpeg(page: PageSession, background: str, accent: str) -> bytes:
    encoded = page.evaluate(
        f"""(() => {{
            const canvas = document.createElement('canvas');
            canvas.width = 320;
            canvas.height = 180;
            const ctx = canvas.getContext('2d');
            ctx.fillStyle = '{background}';
            ctx.fillRect(0, 0, 320, 180);
            ctx.fillStyle = '{accent}';
            ctx.fillRect(24, 24, 72, 60);
            return canvas.toDataURL('image/jpeg', 0.95).split(',')[1];
        }})()"""
    )
    data = base64.b64decode(str(encoded))
    if len(data) < 4 or data[:2] != b"\xff\xd8" or data[-2:] != b"\xff\xd9":
        raise AssertionError("Browser fixture did not produce a valid JPEG")
    return data


def decode_png(png: bytes, *, max_rows: Optional[int] = None) -> Dict[str, Any]:
    """Minimal PNG decoder for Chrome screenshots (8-bit RGB/RGBA, non-interlaced)."""
    if png[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("Invalid PNG signature")
    pos = 8
    width = height = bit_depth = color_type = interlace = None
    idat = bytearray()
    while pos + 8 <= len(png):
        length = struct.unpack(">I", png[pos : pos + 4])[0]
        chunk_type = png[pos + 4 : pos + 8]
        chunk = png[pos + 8 : pos + 8 + length]
        pos += 12 + length
        if chunk_type == b"IHDR":
            width, height, bit_depth, color_type, _comp, _filt, interlace = struct.unpack(
                ">IIBBBBB", chunk
            )
        elif chunk_type == b"IDAT":
            idat.extend(chunk)
        elif chunk_type == b"IEND":
            break
    if (
        width is None
        or height is None
        or bit_depth != 8
        or color_type not in (2, 6)
        or interlace != 0
    ):
        raise ValueError(
            f"Unsupported screenshot PNG format: {width}x{height} "
            f"depth={bit_depth} color={color_type} interlace={interlace}"
        )
    bpp = 3 if color_type == 2 else 4
    stride = width * bpp
    raw = zlib.decompress(bytes(idat))
    if len(raw) < height * (stride + 1):
        raise ValueError("Truncated PNG image data")
    rows = height if max_rows is None else min(height, max(1, max_rows))
    prev = bytearray(stride)
    pixels = bytearray()
    offset = 0
    for _ in range(rows):
        filter_type = raw[offset]
        offset += 1
        scan = bytearray(raw[offset : offset + stride])
        offset += stride
        if filter_type == 0:
            pass
        elif filter_type == 1:
            for i in range(bpp, stride):
                scan[i] = (scan[i] + scan[i - bpp]) & 0xFF
        elif filter_type == 2:
            for i in range(stride):
                scan[i] = (scan[i] + prev[i]) & 0xFF
        elif filter_type == 3:
            for i in range(stride):
                left = scan[i - bpp] if i >= bpp else 0
                scan[i] = (scan[i] + ((left + prev[i]) >> 1)) & 0xFF
        elif filter_type == 4:
            for i in range(stride):
                left = scan[i - bpp] if i >= bpp else 0
                up = prev[i]
                up_left = prev[i - bpp] if i >= bpp else 0
                prediction = left + up - up_left
                pa = abs(prediction - left)
                pb = abs(prediction - up)
                pc = abs(prediction - up_left)
                predictor = left if (pa <= pb and pa <= pc) else (up if pb <= pc else up_left)
                scan[i] = (scan[i] + predictor) & 0xFF
        else:
            raise ValueError(f"Unsupported PNG filter type: {filter_type}")
        pixels.extend(scan)
        prev = scan
    return {
        "width": width,
        "height": height,
        "bpp": bpp,
        "rows": rows,
        "pixels": bytes(pixels),
    }


def pixel_at(decoded: Dict[str, Any], x: int, y: int) -> Tuple[int, int, int]:
    if x < 0 or y < 0 or x >= decoded["width"] or y >= decoded["rows"]:
        raise ValueError("Pixel outside decoded PNG region")
    index = (y * decoded["width"] + x) * decoded["bpp"]
    pixels = decoded["pixels"]
    return pixels[index], pixels[index + 1], pixels[index + 2]


def color_counts(decoded: Dict[str, Any]) -> Dict[str, int]:
    width = decoded["width"]
    rows = decoded["rows"]
    bpp = decoded["bpp"]
    pixels = decoded["pixels"]
    counts = {
        COLOR_MAGENTA: 0,
        COLOR_YELLOW: 0,
        COLOR_GREEN: 0,
        COLOR_CYAN: 0,
    }
    for y in range(0, rows, 2):
        row = y * width * bpp
        for x in range(0, width, 2):
            index = row + x * bpp
            r = pixels[index]
            g = pixels[index + 1]
            b = pixels[index + 2]
            if r >= 180 and b >= 160 and g <= 100:
                counts[COLOR_MAGENTA] += 1
            if r >= 180 and g >= 160 and b <= 100:
                counts[COLOR_YELLOW] += 1
            if g >= 170 and r <= 100 and b <= 130:
                counts[COLOR_GREEN] += 1
            if g >= 170 and b >= 160 and r <= 100:
                counts[COLOR_CYAN] += 1
    return counts


def wait_for_rendered_color(
    page: PageSession,
    screenshot_path: pathlib.Path,
    expected: str,
    *,
    forbidden: Optional[str] = None,
    timeout: float = 12.0,
) -> Tuple[Dict[str, int], Dict[str, Any]]:
    deadline = time.monotonic() + timeout
    last_counts: Dict[str, int] = {}
    last_error: Optional[BaseException] = None
    while time.monotonic() < deadline:
        png = page.screenshot(screenshot_path).read_bytes()
        try:
            decoded = decode_png(png)
        except Exception as exc:
            last_error = exc
            time.sleep(0.25)
            continue
        counts = color_counts(decoded)
        last_counts = counts
        if counts[expected] >= MIN_COLOR_COUNT and (
            forbidden is None or counts[forbidden] <= MAX_FORBIDDEN_COLOR_COUNT
        ):
            return counts, decoded
        time.sleep(0.25)
    raise AssertionError(
        f"Rendered screenshot did not show {expected} "
        f"(counts={last_counts}, error={last_error!r})"
    )


def screenshot_header_pixel(
    page: PageSession,
    screenshot_path: pathlib.Path,
) -> Tuple[int, int, int]:
    png = page.screenshot(screenshot_path).read_bytes()
    decoded = decode_png(png, max_rows=6)
    return pixel_at(decoded, 4, 4)


def assert_no_dom_or_text_injection(page: PageSession) -> None:
    if page.evaluate("window.__liveXss === undefined || window.__liveXss === null") is not True:
        raise AssertionError("Public description HTML event handler executed in the Live page")
    if page.evaluate(
        "document.getElementById('xss-probe') === null && "
        "document.getElementById('xss-probe2') === null"
    ) is not True:
        raise AssertionError("Public description markup was parsed into DOM elements")
    if page.evaluate(
        "Array.from(document.querySelectorAll('b')).some("
        "el => (el.textContent || '').includes('plain text only'))"
    ) is not False:
        raise AssertionError("Public description <b> markup became a DOM element")
    visible_text = "\n".join(ax_names(page))
    if "<b>plain text only</b>" not in visible_text:
        raise AssertionError("Public description was not rendered as literal plain text")


def assert_no_control_or_private_entries(host: MockLiveHost, page: PageSession) -> None:
    private_visits = host.live.snapshot_private_visits()
    if private_visits:
        raise AssertionError(f"Live page requested private Host routes: {private_visits[:5]}")
    forbidden_urls: List[str] = []
    for response in page.network_responses:
        path = urllib.parse.urlsplit(str(response.get("url") or "")).path
        if path == "/session" or (
            path.startswith("/api/v1/") and not path.startswith("/api/v1/live/")
        ):
            forbidden_urls.append(path)
    if forbidden_urls:
        raise AssertionError(f"Live page loaded private URLs: {sorted(set(forbidden_urls))}")
    for labels in FORBIDDEN_CONTROL_EXACT:
        hit = page.find_target(labels, exact=True)
        if hit is not None:
            raise AssertionError(f"Live page exposed control/private entry: {hit.label!r}")
    names = [name.casefold() for name in ax_names(page)]
    for phrase in FORBIDDEN_CONTROL_PHRASES:
        if any(phrase.casefold() in name for name in names):
            raise AssertionError(f"Live AX tree exposed forbidden phrase: {phrase!r}")


def assert_strict_csp(page: PageSession, base_url: str) -> None:
    same_origin = [
        response
        for response in page.network_responses
        if str(response.get("url") or "").startswith(base_url)
    ]
    if not same_origin:
        raise AssertionError("No same-origin responses recorded from MockLiveHost")
    bad = [
        (
            response.get("url"),
            response.get("status"),
            response.get("headers", {}).get("content-security-policy"),
        )
        for response in same_origin
        if response.get("headers", {}).get("content-security-policy") != STRICT_CSP
    ]
    if bad:
        raise AssertionError(f"Responses missing the strict CSP header: {bad[:5]}")


def assert_browser_clean(
    page: PageSession,
    *,
    label: str,
    allow_live_unauthorized: bool = False,
) -> None:
    if page.csp_violations:
        raise AssertionError(f"[{label}] CSP violations: {page.csp_violations[:5]}")
    if page.page_exceptions:
        raise AssertionError(f"[{label}] Uncaught page exceptions: {page.page_exceptions[:5]}")
    bad: List[Dict[str, Any]] = []
    for response in page.network_responses:
        status = int(response.get("status") or 0)
        if status < 400:
            continue
        url = str(response.get("url") or "")
        if "/favicon.ico" in url:
            continue
        if (
            allow_live_unauthorized
            and status == 401
            and urllib.parse.urlsplit(url).path.startswith("/api/v1/live/")
        ):
            continue
        bad.append({"url": url, "status": status})
    if bad:
        raise AssertionError(f"[{label}] Unexpected HTTP error responses: {bad[:5]}")


def frame_requests(
    host: MockLiveHost,
    *,
    source: Optional[str] = None,
    status: Optional[int] = None,
) -> List[Dict[str, Any]]:
    result: List[Dict[str, Any]] = []
    for record in host.live.snapshot_frame_log():
        if source is not None and record.get("source") != source:
            continue
        if status is not None and record.get("status") != status:
            continue
        result.append(record)
    return result


def exercise(host: MockLiveHost, browser: ChromeBrowser, artifacts: pathlib.Path) -> None:
    artifacts.mkdir(parents=True, exist_ok=True)
    download_dir = artifacts / "downloads"
    download_dir.mkdir(parents=True, exist_ok=True)
    for old in download_dir.glob("indigo-live-*"):
        if old.is_file():
            old.unlink()

    page = browser.new_page(isolated_context=True)
    try:
        main_magenta = make_jpeg(page, "#ff00df", "#ffffff")
        main_yellow = make_jpeg(page, "#ffe600", "#ffffff")
        main_cyan = make_jpeg(page, "#00e6ff", "#ffffff")
        stack_green = make_jpeg(page, "#00ff40", "#00008a")

        host.live.set_frame("main", 12, main_magenta)
        host.live.set_frame("stack", 4, stack_green)
        config = LiveConfig(
            source_mode="compare",
            title="M42 猎户座大星云",
            object_type="发射星云",
            distance="约 1,350 光年",
            description=LIVE_DESCRIPTION,
            show_viewer_count=True,
            show_stack_stats=True,
            allow_save_preview=False,
            stack_count=12,
            total_exposure_seconds=360.0,
        )
        if not host.live.start(config=config, watch_code="live-watch-1"):
            raise AssertionError("Mock Live broadcast did not enter LIVE")
        initial_code = host.live.watch_code
        if not initial_code:
            raise AssertionError("Mock Live broadcast did not create a watch code")

        page.navigate(host.live_entry_url(initial_code), wait_load_s=25.0)
        page.wait_for_target(BRAND, timeout=35.0, exact=True)

        location = page.evaluate(
            "({pathname: location.pathname, search: location.search, href: location.href})"
        )
        if not isinstance(location, dict) or location.get("pathname") != "/live":
            raise AssertionError(f"/live?code= did not redirect to /live: {location!r}")
        if location.get("search"):
            raise AssertionError(f"/live redirect retained a query string: {location.get('search')!r}")
        if initial_code in str(location.get("href") or ""):
            raise AssertionError("Watch code remained in the browser URL after redirect")

        cookies = page.send("Network.getCookies", {"urls": [host.base_url + "/live"]}).get(
            "cookies", []
        )
        live_cookie = next((c for c in cookies if c.get("name") == LIVE_COOKIE), None)
        if live_cookie is None:
            raise AssertionError("indigo_live cookie was not set after /live?code= redirect")
        if live_cookie.get("httpOnly") is not True:
            raise AssertionError(f"indigo_live cookie must be HttpOnly: {live_cookie}")
        if str(live_cookie.get("sameSite") or "").lower() != "strict":
            raise AssertionError(f"indigo_live cookie must be SameSite=Strict: {live_cookie}")
        if live_cookie.get("path") != "/":
            raise AssertionError(f"indigo_live cookie path must be /: {live_cookie}")
        if any(c.get("name") == "indigo_remote" for c in cookies):
            raise AssertionError("Live entry created an indigo_remote session cookie")
        if page.evaluate("document.cookie.includes('indigo_live')") is not False:
            raise AssertionError("HttpOnly indigo_live cookie is visible to JavaScript")

        open_log = host.live.snapshot_open_log()
        if not open_log or open_log[-1].get("status") != 303:
            raise AssertionError(f"Live entry did not return HTTP 303: {open_log[-1:]}")
        opened = open_log[-1]
        if opened.get("location") != "/live":
            raise AssertionError(f"Live entry redirected to the wrong location: {opened}")
        set_cookie = str(opened.get("set_cookie") or "")
        if not set_cookie.startswith(f"{LIVE_COOKIE}=") or "HttpOnly" not in set_cookie or "SameSite=Strict" not in set_cookie:
            raise AssertionError(f"Unexpected Live Set-Cookie header: {set_cookie!r}")
        if initial_code in set_cookie:
            raise AssertionError("Watch code appeared in Set-Cookie")

        wasm_responses = [
            r
            for r in page.network_responses
            if r.get("status") == 200
            and urllib.parse.urlsplit(str(r.get("url") or "")).path.endswith(".wasm")
        ]
        if not wasm_responses:
            raise AssertionError("The Live page did not load the Compose Wasm bundle")

        page.wait_for_target(TITLE, timeout=15.0, exact=True)
        page.wait_for_target(OBJECT_TYPE, timeout=8.0, exact=True)
        page.wait_for_target(DISTANCE, timeout=8.0, exact=True)
        page.wait_for_target(DESCRIPTION_PLAIN, timeout=8.0, exact=False)
        page.wait_for_target(VIEWER_COUNT, timeout=8.0, exact=True)
        page.wait_for_target(STACK_COUNT, timeout=8.0, exact=True)
        page.wait_for_target(EXPOSURE_SECONDS, timeout=8.0, exact=True)
        if page.find_target(SAVE_PREVIEW, exact=True) is not None:
            raise AssertionError("Save preview appeared while allowSavePreview=false")
        assert_no_dom_or_text_injection(page)
        assert_no_control_or_private_entries(host, page)
        assert_browser_clean(page, label="live initial load")
        print("[PASS] /live?code= redirect, HttpOnly cookie, real Compose Wasm and public fields", flush=True)

        wait_until(
            lambda: frame_requests(host, source="main", status=200),
            timeout=10.0,
            description="initial defaultSource=main frame request",
        )
        if frame_requests(host, source="stack"):
            raise AssertionError("Initial compare view fetched stack before it was selected")
        counts, magenta_shot = wait_for_rendered_color(
            page, artifacts / "live-main-magenta.png", COLOR_MAGENTA
        )
        r, g, b = pixel_at(magenta_shot, 4, 4)
        if b <= r:
            raise AssertionError(f"Normal theme header pixel is not blue-toned: {(r, g, b)}")
        print("[PASS] LIVE default main frame is rendered visibly", flush=True)

        initial_main_count = len(frame_requests(host, source="main", status=200))
        time.sleep(2.4)
        if len(frame_requests(host, source="main", status=200)) != initial_main_count:
            raise AssertionError("Unchanged frameSeq re-requested the Live JPEG")
        print("[PASS] Stable frameSeq does not re-fetch the image", flush=True)

        page.send(
            "Browser.setDownloadBehavior",
            {
                "behavior": "allow",
                "downloadPath": str(download_dir),
                "browserContextId": page.browser_context_id,
            },
        )
        host.live.configure(allow_save_preview=True)
        page.wait_for_target(SAVE_PREVIEW, timeout=8.0, exact=True)
        stack_button = page.wait_for_target(SOURCE_STACK, exact=True)

        def assert_stack_position(stage: str) -> None:
            current = page.wait_for_target(SOURCE_STACK, exact=True)
            if abs(current.x - stack_button.x) > 1 or abs(current.y - stack_button.y) > 1:
                raise AssertionError(
                    f"Stack button moved {stage}: {stack_button!r} -> {current!r}"
                )

        click_target(page, SAVE_PREVIEW)
        page.wait_for_target(SAVE_STARTED, timeout=6.0, exact=True)
        assert_stack_position("when download feedback appeared")
        downloaded = download_dir / "indigo-live-main-12.jpg"

        def downloaded_exact() -> bool:
            try:
                return downloaded.is_file() and downloaded.read_bytes() == main_magenta
            except (FileNotFoundError, PermissionError, OSError):
                return False

        wait_until(
            downloaded_exact,
            timeout=10.0,
            description="browser download of the cached public JPEG",
        )
        if len(frame_requests(host, source="main", status=200)) != initial_main_count:
            raise AssertionError("Saving the preview triggered another frame request")
        host.live.configure(allow_save_preview=False)
        wait_absent(page, SAVE_PREVIEW, timeout=8.0)
        print("[PASS] allowSavePreview gates a real browser JPEG download", flush=True)

        click_target(page, RED_MODE)
        page.wait_for_target(NORMAL_MODE, timeout=6.0, exact=True)
        r, g, b = screenshot_header_pixel(page, artifacts / "live-red-mode.png")
        if r <= b:
            raise AssertionError(f"Red-light theme did not switch colors: {(r, g, b)}")
        click_target(page, NORMAL_MODE)
        page.wait_for_target(RED_MODE, timeout=6.0, exact=True)
        r, g, b = screenshot_header_pixel(page, artifacts / "live-normal-mode.png")
        if b <= r:
            raise AssertionError(f"Normal theme was not restored: {(r, g, b)}")
        print("[PASS] Red-light mode toggles and restores", flush=True)

        click_target(page, FULLSCREEN)
        page.wait_for_target(EXIT_FULLSCREEN, timeout=8.0, exact=True)
        page.wait_for_target(ROTATE_IMAGE, timeout=6.0, exact=True)
        fullscreen_png = artifacts / "live-fullscreen.png"
        fullscreen_counts, fullscreen_shot = wait_for_rendered_color(
            page, fullscreen_png, COLOR_MAGENTA
        )
        corner = pixel_at(fullscreen_shot, 4, 4)
        if max(corner) > 20:
            raise AssertionError(
                f"Full-screen viewer did not cover the page with black: {corner}"
            )
        click_target(page, EXIT_FULLSCREEN)
        wait_absent(page, EXIT_FULLSCREEN, timeout=8.0)
        page.wait_for_target(FULLSCREEN, timeout=8.0, exact=True)
        print(
            f"[PASS] Full-screen viewer opens and exits "
            f"(magenta pixels={fullscreen_counts[COLOR_MAGENTA]})",
            flush=True,
        )

        host.live.set_frame("main", 13, main_yellow)
        wait_until(
            lambda: any(
                r.get("frame_seq") == 13
                for r in frame_requests(host, source="main", status=200)
            ),
            timeout=8.0,
            description="main frameSeq=13 fetch",
        )
        wait_for_rendered_color(
            page,
            artifacts / "live-main-yellow.png",
            COLOR_YELLOW,
            forbidden=COLOR_MAGENTA,
        )
        print("[PASS] frameSeq change fetches and renders the updated frame", flush=True)

        wait_absent(page, SAVE_STARTED)
        assert_stack_position("after download feedback expired")
        # Hold back the next source's first image so its loading layout is observable.
        host.live.clear_frame("stack")
        click_target(page, SOURCE_STACK)
        page.wait_for_target(WAITING_FRAME, timeout=8.0, exact=True)
        assert_stack_position("while waiting for the first stack frame")
        host.live.set_frame("stack", 4, stack_green)
        wait_until(
            lambda: frame_requests(host, source="stack", status=200),
            timeout=8.0,
            description="compare mode stack frame request",
        )
        wait_for_rendered_color(
            page,
            artifacts / "live-stack-green.png",
            COLOR_GREEN,
            forbidden=COLOR_YELLOW,
        )
        assert_stack_position("after the first stack frame arrived")
        click_target(page, SOURCE_MAIN)
        wait_until(
            lambda: len(frame_requests(host, source="main", status=200)) >= 3,
            timeout=8.0,
            description="return to main source in compare mode",
        )
        wait_for_rendered_color(
            page,
            artifacts / "live-main-returned.png",
            COLOR_YELLOW,
            forbidden=COLOR_GREEN,
        )
        print("[PASS] Compare switch fetches main/stack independently", flush=True)

        main_only_count = len(frame_requests(host, source="main", status=200))
        host.live.configure(source_mode="main")
        wait_absent(page, SOURCE_MAIN, timeout=8.0)
        wait_absent(page, SOURCE_STACK, timeout=8.0)
        wait_absent(page, SOURCE_LABEL, timeout=8.0)
        time.sleep(1.3)
        if len(frame_requests(host, source="main", status=200)) != main_only_count:
            raise AssertionError("main-only mode re-fetched an already current main frame")
        print("[PASS] main source mode hides compare controls and keeps the current frame", flush=True)

        host.live.configure(show_viewer_count=False, show_stack_stats=False)
        wait_absent(page, VIEWER_COUNT, timeout=8.0)
        wait_absent(page, STACK_STATS_TITLE, timeout=8.0)
        wait_absent(page, STACK_COUNT, timeout=8.0)
        wait_absent(page, EXPOSURE_SECONDS, timeout=8.0)
        print("[PASS] Viewer count and stack stats obey Host gates", flush=True)

        host.live.pause()
        page.wait_for_target(STATUS_PAUSED, timeout=8.0, exact=True)
        page.wait_for_target(PAUSED_NOTE, timeout=8.0, exact=True)
        before_pause_state = len(host.live.snapshot_state_log())
        before_pause_frames = len(host.live.snapshot_frame_log())
        wait_for_rendered_color(
            page,
            artifacts / "live-paused.png",
            COLOR_YELLOW,
            forbidden=COLOR_GREEN,
        )
        time.sleep(2.4)
        if len(host.live.snapshot_frame_log()) != before_pause_frames:
            raise AssertionError("PAUSED state continued requesting Live frames")
        if len(host.live.snapshot_state_log()) - before_pause_state < 2:
            raise AssertionError("PAUSED viewer did not keep polling state for resume/revoke")
        print("[PASS] PAUSED keeps the last image and stops frame requests", flush=True)

        host.live.resume()
        page.wait_for_target(STATUS_LIVE, timeout=8.0, exact=True)
        host.live.set_frame("main", 14, main_cyan)
        wait_until(
            lambda: any(
                r.get("frame_seq") == 14
                for r in frame_requests(host, source="main", status=200)
            ),
            timeout=8.0,
            description="main frameSeq=14 after resume",
        )
        wait_for_rendered_color(
            page,
            artifacts / "live-resumed-cyan.png",
            COLOR_CYAN,
            forbidden=COLOR_YELLOW,
        )
        print("[PASS] Resume fetches the next frame", flush=True)

        time.sleep(0.4)
        open_entries_before_hidden = len(host.live.snapshot_open_log())
        live_generation_before_hidden = host.live.generation
        hidden_state_baseline = len(host.live.snapshot_state_log())
        hidden_frame_baseline = len(host.live.snapshot_frame_log())
        page.set_focus(False)
        bg_tab = browser.create_background_tab(page.browser_context_id)
        try:
            wait_until(
                lambda: page.evaluate("document.visibilityState") == "hidden",
                timeout=6.0,
                description="Live page visibility hidden after tab switch",
            )
            time.sleep(0.6)
            hidden_state_baseline = len(host.live.snapshot_state_log())
            hidden_frame_baseline = len(host.live.snapshot_frame_log())
            host.live.set_frame("main", 15, main_magenta)
            time.sleep(LIVE_VIEWER_TIMEOUT_S + 1.2)
            if page.evaluate("document.visibilityState") != "hidden":
                raise AssertionError("Live page became visible during the dormant-session hold")
            if len(host.live.snapshot_state_log()) != hidden_state_baseline:
                raise AssertionError("Hidden Live page kept polling /api/v1/live/state")
            if len(host.live.snapshot_frame_log()) != hidden_frame_baseline:
                raise AssertionError("Hidden Live page kept requesting Live frames")
            if host.live.viewer_count() != 0:
                raise AssertionError(
                    "Mock active viewer did not expire after the 15s Host window"
                )
            if host.live.retained_session_count() != 1:
                raise AssertionError(
                    "Expired viewer session was not retained for same-generation recovery"
                )
        finally:
            browser.close_target(bg_tab)
            browser.activate_target(page.target_id)
            page.set_focus(True)
        wait_until(
            lambda: page.evaluate("document.visibilityState") == "visible",
            timeout=6.0,
            description="Live page visibility restored",
        )
        wait_until(
            lambda: len(host.live.snapshot_state_log()) > hidden_state_baseline,
            timeout=6.0,
            description="state polling resumes after visibility returns",
        )
        resumed_states = host.live.snapshot_state_log()[hidden_state_baseline:]
        if not any(
            r.get("status") == 200 and r.get("broadcast_status") == "LIVE"
            for r in resumed_states
        ):
            raise AssertionError(
                f"Retained Live session did not recover as LIVE: {resumed_states[-5:]}"
            )
        if any(r.get("status") == 401 for r in resumed_states):
            raise AssertionError(
                f"Retained same-generation Live cookie was rejected: {resumed_states[-5:]}"
            )
        if any(
            r.get("generation") != live_generation_before_hidden
            for r in resumed_states
        ):
            raise AssertionError(
                f"Retained viewer recovered under a different generation: {resumed_states[-5:]}"
            )
        if len(host.live.snapshot_open_log()) != open_entries_before_hidden:
            raise AssertionError(
                "Resuming a retained Live session unexpectedly opened a new session"
            )
        wait_until(
            lambda: host.live.viewer_count() == 1,
            timeout=4.0,
            description="retained viewer becomes active again",
        )
        page.wait_for_target(STATUS_LIVE, timeout=8.0, exact=True)
        wait_absent(page, STATUS_ENDED, timeout=4.0, exact=True)
        wait_until(
            lambda: any(
                r.get("frame_seq") == 15
                for r in frame_requests(host, source="main", status=200)
            ),
            timeout=8.0,
            description="frameSeq=15 fetched after visibility returns",
        )
        wait_for_rendered_color(
            page,
            artifacts / "live-dormant-resumed-magenta.png",
            COLOR_MAGENTA,
            forbidden=COLOR_CYAN,
        )
        assert_no_control_or_private_entries(host, page)
        assert_browser_clean(page, label="live visible again")
        print(
            "[PASS] Hidden >15s expires active viewer; retained cookie resumes LIVE and fetches a new frame",
            flush=True,
        )

        assert_strict_csp(page, host.base_url)
        rotation_state_start = len(host.live.snapshot_state_log())
        new_code = host.live.rotate_watch_code("live-watch-2")
        if new_code != "live-watch-2":
            raise AssertionError(f"Unexpected rotated watch code: {new_code!r}")
        page.wait_for_target(STATUS_ENDED, timeout=10.0, exact=True)
        page.wait_for_target(ENDED_DETAIL, timeout=8.0, exact=True)
        wait_until(
            lambda: any(
                r.get("status") == 401
                for r in host.live.snapshot_state_log()[rotation_state_start:]
            ),
            timeout=8.0,
            description="old indigo_live cookie receives 401 after rotation",
        )
        for labels, exact in (
            (TITLE, True),
            (OBJECT_TYPE, True),
            (DISTANCE, True),
            (DESCRIPTION_PLAIN, False),
            (SOURCE_MAIN, True),
            (SOURCE_STACK, True),
            (FULLSCREEN, True),
            (SAVE_PREVIEW, True),
        ):
            wait_absent(page, labels, timeout=8.0, exact=exact)
        revoked_png = artifacts / "live-revoked.png"
        revoked_decoded = decode_png(page.screenshot(revoked_png).read_bytes())
        revoked_counts = color_counts(revoked_decoded)
        if max(revoked_counts.values()) > MAX_FORBIDDEN_COLOR_COUNT:
            raise AssertionError(f"Old public image remained after rotation: {revoked_counts}")
        ended_state_count = len(host.live.snapshot_state_log())
        ended_frame_count = len(host.live.snapshot_frame_log())
        time.sleep(2.4)
        if len(host.live.snapshot_state_log()) != ended_state_count:
            raise AssertionError("Revoked Live page continued polling /api/v1/live/state")
        if len(host.live.snapshot_frame_log()) != ended_frame_count:
            raise AssertionError("Revoked Live page continued requesting frames")
        stale_status = page.evaluate(
            "fetch('/api/v1/live/state', {cache: 'no-store'}).then(r => r.status)",
            await_promise=True,
        )
        if stale_status != 401:
            raise AssertionError(f"Old Live cookie returned {stale_status}, expected 401")
        if host.live.retained_session_count() != 0 or host.live.viewer_count() != 0:
            raise AssertionError("Rotate did not clear active and dormant Live sessions")
        assert_no_control_or_private_entries(host, page)
        assert_browser_clean(page, label="live revoked", allow_live_unauthorized=True)
        assert_strict_csp(page, host.base_url)
        print("[PASS] Rotate invalidates the old cookie, clears content and stops requests", flush=True)

        second_page = browser.new_page(isolated_context=True)
        try:
            second_page.navigate(host.live_entry_url(), wait_load_s=25.0)
            second_page.wait_for_target(BRAND, timeout=35.0, exact=True)
            second_page.wait_for_target(TITLE, timeout=15.0, exact=True)
            stop_state_start = len(host.live.snapshot_state_log())
            host.live.stop()
            second_page.wait_for_target(STATUS_ENDED, timeout=10.0, exact=True)
            second_page.wait_for_target(ENDED_DETAIL, timeout=8.0, exact=True)
            wait_absent(second_page, TITLE, timeout=8.0, exact=True)
            wait_until(
                lambda: any(
                    r.get("status") == 401
                    for r in host.live.snapshot_state_log()[stop_state_start:]
                ),
                timeout=8.0,
                description="old cookie receives 401 after stop",
            )
            if host.live.retained_session_count() != 0 or host.live.viewer_count() != 0:
                raise AssertionError("Stop did not clear active and dormant Live sessions")
            assert_no_control_or_private_entries(host, second_page)
            assert_strict_csp(second_page, host.base_url)
            assert_browser_clean(
                second_page,
                label="live stopped",
                allow_live_unauthorized=True,
            )
        finally:
            second_page.close()
        print("[PASS] Stop invalidates the active viewer and clears the page", flush=True)
    except Exception:
        try:
            page.screenshot(artifacts / "live-public-failure.png")
            print("Visible accessibility labels:", file=sys.stderr)
            for entry in page.dump_ax_labels(limit=140):
                print(entry, file=sys.stderr)
            print(
                "Live state request tail:",
                host.live.snapshot_state_log()[-5:],
                file=sys.stderr,
            )
            print(
                "Live frame request tail:",
                host.live.snapshot_frame_log()[-5:],
                file=sys.stderr,
            )
        except Exception:
            pass
        raise
    finally:
        page.close()


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist-dir",
        "--dist",
        dest="dist_dir",
        type=pathlib.Path,
        default=ROOT / "remote-shared/build/dist/wasmJs/productionExecutable",
        help="Compose Wasm distribution directory (default: productionExecutable)",
    )
    parser.add_argument("--chrome", help="Explicit Chrome/Chromium executable path")
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=ROOT / "build/remote-web-live-public",
        help="Screenshots, downloads and failure diagnostics",
    )
    args = parser.parse_args(argv)
    dist_dir = args.dist_dir.resolve()
    artifacts = args.artifacts_dir.resolve()
    try:
        validate_production_dist(dist_dir)
    except Exception as exc:
        print(f"FAIL live_public: invalid Wasm distribution: {exc}", file=sys.stderr)
        return 2

    artifacts.mkdir(parents=True, exist_ok=True)
    try:
        with MockLiveHost(dist_dir) as host, ChromeBrowser(
            chrome_path=args.chrome,
            headless=True,
            viewport=(1280, 900),
        ) as browser:
            exercise(host, browser, artifacts)
            print("PASS live_public: strict-CSP public Web Live regression passed.", flush=True)
        return 0
    except Exception as exc:
        print(f"FAIL live_public: {exc}", file=sys.stderr)
        traceback.print_exc()
        return 1


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    raise SystemExit(main())
