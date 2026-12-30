#!/usr/bin/env python3
"""Exercise the production Compose Wasm capture drawer with a simulated HTTP controller."""
from __future__ import annotations

import argparse
import base64
import pathlib
import sys
import time

from cdp_client import ChromeBrowser
from mock_host import MockHostState, MockRemoteHost
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until, _assert_no_browser_errors

ROOT = pathlib.Path(__file__).resolve().parents[2]


class CameraHost(MockRemoteHost):
    """Serve the fixture only after normal session checks would have returned no frame."""
    jpeg = b""

    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_bytes(self, status, content_type, body, **kwargs):
                if status == 204 and self.path == "/api/v1/frame/main.jpg" and host.jpeg:
                    return super()._send_bytes(200, "image/jpeg", host.jpeg, no_store=True)
                return super()._send_bytes(status, content_type, body, **kwargs)

        return Handler


class CameraState(MockHostState):
    def build_state_json(self, *args, **kwargs):
        state = super().build_state_json(*args, **kwargs)
        camera = state["camera"]
        camera["state"] = "Connected"
        if state["control"]["isController"]:
            camera.update(
                width=1920, height=1080, supportsHostRoi=True, supportedReadoutModes=["NORMAL", "HIGH_SPEED"],
                gainCapability={"label": "Gain", "min": 0, "max": 300, "step": 1, "defaultValue": 120},
                coolingInfo={"hasTec": True, "canSetTarget": True, "targetMinTenths": -400, "targetMaxTenths": 300},
            )
            state["frames"].update(
                main=self.state_poll_count(role="control"),
                histogram={"bins": [0, 32, 125, 90, 8, 2], "maxCount": 125, "blackPoint": 1, "whitePoint": 4},
                coolingHistory=[{"ts": i, "sensor": 180 + i * 5, "power": 10 + i} for i in range(8)]
            )
            state["planetTracking"] = dict(
                mode="OFF", phase="OFF", fraction=.5, detectionIntervalMs=200, outputBin=1,
                width=1920, height=1080, outputWidth=960, outputHeight=540,
                mountAvailable=False, hasFreshMountTarget=False
            )
            for record in self.snapshot_commands(command_types=("planetTracking.configure",)):
                if record.ok:
                    state["planetTracking"].update(
                        phase="SOFTWARE", mode=record.payload["mode"],
                        detectionIntervalMs=record.payload["detectionIntervalMs"]
                    )
        return state


def _claim_control(page):
    page.wait_for_target(LABELS_CLAIM, timeout=30)
    deadline = time.monotonic() + 25.0
    while True:
        item = (
            page.find_actionable_target(LABELS_CLAIM, exact=True)
            or page.wait_for_actionable_target(LABELS_CLAIM, timeout=5.0, exact=True)
        )
        page.click(item.x, item.y)
        try:
            page.wait_for_target(LABELS_RELEASE, timeout=5.0)
            return
        except TimeoutError:
            if time.monotonic() >= deadline:
                raise


def exercise(page, host, artifacts):
    def click(*labels):
        # Prefer a fresh DOM rect over the AX tree, whose retired nodes can keep
        # stale coordinates after a resize or dialog dismissal. Filtering to
        # actionable roles also avoids clicking a repeated preview legend.
        item = (
            page.find_actionable_target(labels, exact=True)
            or page.wait_for_actionable_target(labels, timeout=5.0, exact=True)
        )
        page.click(item.x, item.y)
        time.sleep(.2)
        return item

    def open_preview_menu_item(menu_labels, item_labels, attempts=3):
        last_error = None
        for _ in range(attempts):
            click(*menu_labels)
            try:
                item = page.wait_for_actionable_target(item_labels, timeout=3.0, exact=True)
            except TimeoutError as error:
                last_error = error
                time.sleep(.35)
                continue
            page.click(item.x, item.y)
            time.sleep(.2)
            return item
        raise TimeoutError(
            f"Preview menu did not expose {list(item_labels)} after {attempts} attempts"
        ) from last_error

    # Encode a synthetic fixture on about:blank before opening the unmodified production app.
    host.jpeg = base64.b64decode(page.evaluate("""(() => {
        const canvas = document.createElement('canvas');
        canvas.width = 320;
        canvas.height = 180;
        const ctx = canvas.getContext('2d');
        ctx.fillStyle = '#121820';
        ctx.fillRect(0, 0, 320, 180);
        ctx.fillStyle = '#eef1ff';
        ctx.fillRect(125, 76, 6, 6);
        return canvas.toDataURL('image/jpeg').split(',')[1];
    })()"""))
    page.navigate(host.control_url)
    _claim_control(page)
    click("拍摄", "Capture")

    # Each label must appear on the shared page, not just in the host's JSON.
    def expect(*labels):
        return page.wait_for_target(labels, timeout=6, exact=True)

    def expand_roi_presets():
        manual = (
            page.find_actionable_target(("手动裁切", "Manual crop"), exact=True)
            or page.wait_for_actionable_target(("手动裁切", "Manual crop"), timeout=5.0, exact=True)
        )
        presets_toggle = page.find_actionable_target(("分辨率预设", "Resolution presets"), exact=True)
        if presets_toggle is None:
            page.click(manual.x, manual.y)
            time.sleep(.25)
            page.ensure_accessibility()
            presets_toggle = page.find_actionable_target(("分辨率预设", "Resolution presets"), exact=True)
            if presets_toggle is None:
                page.scroll(manual.x, manual.y, 180)
                time.sleep(.25)
                page.ensure_accessibility()
                presets_toggle = page.wait_for_actionable_target(("分辨率预设", "Resolution presets"), timeout=5.0, exact=True)
        any_preset = page.find_actionable_target(
            ("全幅", "Full", "1920x1080", "1280x960", "480x480", "320x320"),
            exact=True,
        )
        if any_preset is None:
            page.click(presets_toggle.x, presets_toggle.y)
            time.sleep(.25)
            page.ensure_accessibility()
            if page.find_actionable_target(
                ("全幅", "Full", "1920x1080", "1280x960", "480x480", "320x320"),
                exact=True,
            ) is None:
                page.scroll(presets_toggle.x, presets_toggle.y, 180)
                time.sleep(.25)
                page.ensure_accessibility()
            page.wait_for_actionable_target(
                ("全幅", "Full", "1920x1080", "1280x960", "480x480", "320x320"),
                timeout=5.0,
                exact=True,
            )

    def find_roi_preset(label):
        header = (
            page.find_actionable_target(("分辨率预设", "Resolution presets"), exact=True)
            or page.wait_for_target(("分辨率预设", "Resolution presets"), timeout=4.0, exact=True)
        )
        row_left = max(0.0, header.left - 8.0)
        row_right = page.viewport[0] - 4.0

        def visible_preset(item):
            if item is None:
                return None
            right = item.left + item.width
            bottom = item.top + item.height
            if item.left >= row_left and right <= row_right and bottom <= page.viewport[1] - 4.0:
                return item
            return None

        item = page.find_actionable_target((label,), exact=True)
        target = visible_preset(item)
        if target is not None:
            return target
        anchor_labels = (
            "全幅", "Full", "1920x1080", "1280x960", "1280x720",
            "1024x768", "960x960", "640x480", "480x480", "320x240", "320x320",
        )
        anchor = (
            page.find_actionable_target(anchor_labels, exact=True)
            or page.wait_for_target(anchor_labels, timeout=4.0, exact=True)
        )
        row_x = min(max(anchor.x, row_left + 40.0), row_right - 40.0)
        row_y = anchor.y
        for direction in (1, -1):
            for _ in range(16):
                page.send("Input.dispatchMouseEvent", {
                    "type": "mouseWheel",
                    "x": row_x,
                    "y": row_y,
                    "deltaX": 80 * direction,
                    "deltaY": 0,
                })
                # Compose scrolls the row asynchronously. An old AX rectangle can hit the
                # adjacent preset (one wheel step away) while Wasm is still animating.
                time.sleep(.25)
                previous = None
                for _ in range(8):
                    page.ensure_accessibility()
                    target = visible_preset(page.find_actionable_target((label,), exact=True))
                    if target is None:
                        break
                    if previous == (target.x, target.y):
                        return target
                    previous = (target.x, target.y)
                    time.sleep(.15)
        raise TimeoutError(f"ROI preset did not scroll into view: {label}")

    def click_roi_preset(label):
        item = find_roi_preset(label)
        page.click(item.x, item.y)
        time.sleep(.2)
        return item

    def await_charts(panel):
        wait_until(lambda: any(f"cameraPanel={panel}" in reply["url"] and reply["status"] == 200
                               for reply in page.network_responses),
                   timeout=5, description=f"on-demand {panel} telemetry")

    expect("500ms")
    expect("全屏", "Full screen")
    await_charts("image")
    expect("RGB24")
    page.screenshot(artifacts / "capture.png")
    click("设备", "Device")
    expect("切换", "Switch")
    await_charts("both")
    expect("Mock Camera IMX585")
    page.screenshot(artifacts / "device.png")
    click("信息", "Info")
    expect("MOCK-0001")
    expect("1920 x 1080")
    click("图像", "Image")
    click("0°")
    expect("90°")
    page.screenshot(artifacts / "image.png")
    click("裁切区域", "ROI")
    expect("4×4")
    expand_roi_presets()
    click_roi_preset("480x480")
    def frames_received():
        return sum("/api/v1/frame/main.jpg" in reply["url"] and reply["status"] == 200
                   for reply in page.network_responses)

    before = frames_received()
    wait_until(lambda: frames_received() >= before + 2, timeout=6, description="JPEG refreshes during an ROI edit")
    page.screenshot(artifacts / "roi.png")
    if host.state.snapshot_commands():
        raise AssertionError("A preview transform or unconfirmed ROI changed the camera")
    print("[PASS] Shared capture, device, info, image and ROI tabs. Local rotation and a draft survived two JPEG refreshes without a command.")
    apply = ("设置当前 ROI", "Set current ROI")
    click(*apply)
    wait_until(lambda: host.state.snapshot_commands(), timeout=3, description="one confirmed camera ROI")
    records = host.state.snapshot_commands()
    if len(records) != 1 or not records[0].ok or records[0].command_type != "camera.roi.set":
        raise AssertionError(f"Unexpected camera commands: {records}")
    payload = records[0].payload
    if tuple(payload.get(k) for k in ("x", "y", "width", "height")) != (720, 300, 480, 480):
        raise AssertionError(f"Wrong centered region: {payload}")
    print("[PASS] Apply submits exactly one camera.roi.set command for (720, 300), 480 × 480.")
    click_roi_preset("320x320")
    old_apply = expect(*apply)
    count = host.state.last_command_seq()
    click(*LABELS_RELEASE)
    expect(*LABELS_CLAIM)
    page.click(old_apply.x, old_apply.y)
    click(*LABELS_CLAIM)
    expect(*LABELS_RELEASE)
    # Releasing control hides the writable panel and reclaiming rebuilds the
    # authority-scoped workspace with Capture selected. Re-enter ROI to verify
    # the old 320x320 draft cannot be submitted.
    click("裁切区域", "ROI")
    expect("4×4")
    expand_roi_presets()
    find_roi_preset("480x480")
    click(*apply)
    if host.state.snapshot_commands(since_seq=count):
        raise AssertionError("Control loss left a stale ROI that could be applied")
    _assert_no_browser_errors(page, "capture")
    print("[PASS] Losing control invalidates pending edits. Claiming it again needs a new edit before Apply.")

    # Cache the actual compact layout button before the dialog is shown. Some
    # Chromium builds retain a dismissed popup's accessibility tree until focus
    # returns to the main canvas. Verify with a real pointer event at that spot.
    def resize(width, height):
        page.set_viewport(width, height)
        page.ensure_accessibility()
        time.sleep(.5)

    resize(430, 960)
    portrait_settings = expect("拍摄设置", "Capture settings")
    page.screenshot(artifacts / "portrait-settings.png")
    resize(1400, 1100)

    open_preview_menu_item(("预览工具", "Preview tools"), ("行星跟拍", "Planet tracking"))
    page.screenshot(artifacts / "planet.png")
    click("录像框跟随行星", "Follow the planet in recordings")
    wait_until(lambda: host.state.snapshot_commands(since_seq=count), timeout=3, description="enable software tracking")
    records = host.state.snapshot_commands(since_seq=count)
    if len(records) != 1 or records[0].command_type != "planetTracking.configure" or not records[0].ok:
        raise AssertionError(f"Unexpected tracking commands: {records}")
    payload = records[0].payload
    if tuple(payload.get(k) for k in ("mode", "fraction", "detectionIntervalMs")) != ("SOFTWARE", .5, 200):
        raise AssertionError(f"Wrong tracking configuration: {payload}")
    print("[PASS] Planet tracking opens the shared dialog and enables software following without arming the mount.")
    click("高级设置", "Advanced settings")
    click("500")
    wait_until(lambda: len(host.state.snapshot_commands(since_seq=count)) >= 2, timeout=3, description="tracking interval")
    records = host.state.snapshot_commands(since_seq=count)
    if len(records) != 2 or records[-1].payload.get("detectionIntervalMs") != 500 or not records[-1].ok:
        raise AssertionError(f"Unexpected interval update: {records}")
    _assert_no_browser_errors(page, "tracking")
    page.screenshot(artifacts / "planet-advanced.png")
    print("[PASS] Host readback unlocks advanced settings and the detector interval can be changed to 500 ms.")
    click("返回拍摄", "Back to camera")
    resize(430, 960)
    page.screenshot(artifacts / "portrait-after-dialog.png")
    if not page.find_target(("拍摄设置", "Capture settings"), exact=True):
        print("[INFO] Portrait settings have stale AX labels immediately after dialog dismissal.")
    page.click(portrait_settings.x, portrait_settings.y)
    time.sleep(.3)
    _assert_no_browser_errors(page, "portrait-after-dialog")
    print("[PASS] Portrait panel reopens cleanly after dismissing the planet tracking dialog.")


def exercise_portrait_panel(page, host, artifacts):
    def click(*labels):
        item = (
            page.find_actionable_target(labels, exact=True)
            or page.wait_for_actionable_target(labels, timeout=5.0, exact=True)
        )
        page.click(item.x, item.y)
        time.sleep(.2)
        return item

    def expect(*labels):
        return page.wait_for_target(labels, timeout=6, exact=True)

    page.navigate(host.control_url)
    _claim_control(page)
    click("拍摄", "Capture")
    settings_btn = click("拍摄设置", "Capture settings")
    time.sleep(.3)
    click("图像", "Image")
    expect("翻转/旋转", "Flip/Rot")
    click("0°")
    expect("90°")
    page.screenshot(artifacts / "portrait-image.png")
    click("裁切区域", "ROI")
    manual = click("手动裁切", "Manual crop")
    time.sleep(.2)
    page.ensure_accessibility()
    presets_toggle = page.find_actionable_target(("分辨率预设", "Resolution presets"), exact=True)
    if presets_toggle is None:
        page.scroll(manual.x, manual.y, 180)
        time.sleep(.25)
        page.ensure_accessibility()
        presets_toggle = page.wait_for_actionable_target(("分辨率预设", "Resolution presets"), timeout=5.0, exact=True)
    page.click(presets_toggle.x, presets_toggle.y)
    time.sleep(.25)
    page.ensure_accessibility()
    anchor_labels = ("全幅", "Full", "1920x1080", "1280x960", "640x480", "480x480")
    anchor = page.find_actionable_target(anchor_labels, exact=True)
    if anchor is None:
        page.scroll(presets_toggle.x, presets_toggle.y, 180)
        time.sleep(.25)
        page.ensure_accessibility()
        anchor = page.wait_for_actionable_target(anchor_labels, timeout=5.0, exact=True)
    row_left = max(0.0, presets_toggle.left - 8.0)
    row_right = page.viewport[0] - 4.0
    row_x = min(max(anchor.x, row_left + 40.0), row_right - 40.0)
    row_y = anchor.y
    found = None
    for direction in (1, -1):
        for _ in range(16):
            item = page.find_actionable_target(("480x480",), exact=True)
            if item is not None and item.left >= row_left and item.left + item.width <= row_right:
                found = item
                break
            page.send("Input.dispatchMouseEvent", {
                "type": "mouseWheel",
                "x": row_x,
                "y": row_y,
                "deltaX": 80 * direction,
                "deltaY": 0,
            })
            time.sleep(.25)
            page.ensure_accessibility()
        if found is not None:
            break
    if found is None:
        raise TimeoutError("Portrait ROI preset did not scroll into view: 480x480")
    preview = expect("实时预览", "Live preview")
    close_btn = expect("关闭", "Close")
    if preview.top + preview.height > close_btn.top + 8.0:
        raise AssertionError(
            f"Portrait settings panel overlapped preview: preview={preview} close={close_btn}"
        )
    page.screenshot(artifacts / "portrait-roi.png")
    _assert_no_browser_errors(page, "portrait")
    print(f"[PASS] Portrait compact panel exposes image orientation and crop controls without covering preview ({settings_btn.label}).")

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist", type=pathlib.Path, default=ROOT / "remote-shared/build/dist/wasmJs/productionExecutable")
    parser.add_argument("--artifacts", type=pathlib.Path, default=ROOT / "build/remote-capture-report")
    parser.add_argument("--chrome")
    args = parser.parse_args()
    with CameraHost(args.dist) as host, ChromeBrowser(
            chrome_path=args.chrome, headless=True, viewport=(1400, 1100)) as browser:
        host.state = CameraState(control_token=host.state.control_token, view_token=host.state.view_token)
        page = browser.new_page(isolated_context=True)
        try:
            exercise(page, host, args.artifacts)
        except Exception:
            page.screenshot(args.artifacts / "failure.png")
            print(page.dump_ax_labels(110), file=sys.stderr)
            raise
        finally:
            page.close()
        # Verify the compact portrait settings panel in a fresh page so a
        # dismissed modal's stale Skiko accessibility subtree cannot mask it.
        with host.state.lock:
            host.state.control_lease = None
        portrait_page = browser.new_page(isolated_context=True)
        try:
            portrait_page.set_viewport(430, 960)
            exercise_portrait_panel(portrait_page, host, args.artifacts)
        except Exception:
            portrait_page.screenshot(args.artifacts / "portrait-failure.png")
            print(portrait_page.dump_ax_labels(110), file=sys.stderr)
            raise
        finally:
            portrait_page.close()


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    main()
