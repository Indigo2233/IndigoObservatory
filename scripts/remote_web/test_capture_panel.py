#!/usr/bin/env python3
"""Exercise the production Compose Wasm capture drawer with a simulated HTTP controller."""
from __future__ import annotations

import argparse
import base64
import pathlib
import sys
import time

from cdp_client import ChromeBrowser, UiTarget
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


def exercise(page, host, artifacts):
    actionable_roles = {
        "button", "tab", "checkbox", "switch", "radio", "menuitem",
        "menuitemcheckbox", "menuitemradio", "link",
    }

    def find_actionable_ax(*labels):
        """Prefer an interactive AX node when a preview legend repeats a control label."""
        wants = {label.strip().lower() for label in labels if label.strip()}
        tree = page.send("Accessibility.getFullAXTree")
        for node in tree.get("nodes") or []:
            if node.get("ignored"):
                continue
            role = str((node.get("role") or {}).get("value") or "").lower()
            if role not in actionable_roles:
                continue
            name = str((node.get("name") or {}).get("value") or "").strip()
            if name.lower() not in wants:
                continue
            backend_id = node.get("backendDOMNodeId")
            if not backend_id:
                continue
            try:
                box = page.send("DOM.getBoxModel", {"backendNodeId": backend_id})
            except Exception:
                continue
            quad = (box.get("model") or {}).get("border") or []
            if len(quad) < 8:
                continue
            xs = quad[0::2]
            ys = quad[1::2]
            left, right = min(xs), max(xs)
            top, bottom = min(ys), max(ys)
            width, height = right - left, bottom - top
            if width < 2 or height < 2:
                continue
            disabled = any(
                prop.get("name") == "disabled"
                and (prop.get("value") or {}).get("value") is True
                for prop in node.get("properties") or []
            )
            return UiTarget(
                label=name,
                x=(left + right) / 2.0,
                y=(top + bottom) / 2.0,
                left=left,
                top=top,
                width=width,
                height=height,
                disabled=disabled,
                source="axtree-actionable",
            )
        return None

    def click(*labels):
        # The preview legend repeats the ROI tab title as static text. Resolve the
        # interactive element before falling back to the generic text lookup.
        item = (
            find_actionable_ax(*labels)
            or page._find_via_axtree(labels, exact=True)
            or page.wait_for_target(labels, timeout=5.0, exact=True)
        )
        page.click(item.x, item.y)
        time.sleep(.2)
        return item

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
    page.wait_for_target(LABELS_CLAIM, timeout=30)
    click(*LABELS_CLAIM)
    page.wait_for_target(LABELS_RELEASE)
    click("拍摄", "Capture")

    # Each label must appear on the shared page, not just in the host's JSON.
    def expect(*labels):
        return page.wait_for_target(labels, timeout=6, exact=True)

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
    click("480x480")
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
    click("320x320")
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
    expect("480x480")
    click(*apply)
    if host.state.snapshot_commands(since_seq=count):
        raise AssertionError("Control loss left a stale ROI that could be applied")
    _assert_no_browser_errors(page, "capture")
    print("[PASS] Losing control invalidates pending edits. Claiming it again needs a new edit before Apply.")

    # Cache the actual compact layout button before the dialog is shown. Some
    # Chromium builds retain a dismissed popup's accessibility tree until focus
    # returns to the main canvas. Verify with a real pointer event at that spot.
    def resize(width, height):
        page.send("Emulation.setDeviceMetricsOverride", {
            "width": width, "height": height, "deviceScaleFactor": 1, "mobile": False,
        })
        time.sleep(.5)

    resize(430, 960)
    portrait_settings = expect("拍摄设置", "Capture settings")
    page.screenshot(artifacts / "portrait-settings.png")
    resize(1400, 1100)

    click("预览工具", "Preview tools")
    click("行星跟拍", "Planet tracking")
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

    def settled_click(*labels, timeout=5.0):
        deadline = time.monotonic() + timeout
        previous = None
        stable_since = 0.0
        while time.monotonic() < deadline:
            item = page._find_via_axtree(labels, exact=True) or page.find_target(labels, exact=True)
            if item is not None:
                box = (round(item.left, 1), round(item.top, 1), round(item.width, 1), round(item.height, 1))
                if box == previous:
                    if time.monotonic() - stable_since >= .6:
                        page.click(item.x, item.y)
                        time.sleep(.2)
                        return item
                else:
                    previous = box
                    stable_since = time.monotonic()
            time.sleep(.12)
        raise TimeoutError(f"Bottom sheet target did not settle: {list(labels)}")

    settled_click("图像", "Image")
    expect("翻转/旋转", "Flip/Rot")
    click("0°")
    expect("90°")
    page.screenshot(artifacts / "portrait-image.png")
    click("裁切区域", "ROI")
    expect("480x480")
    page.screenshot(artifacts / "portrait-roi.png")
    _assert_no_browser_errors(page, "portrait")
    print("[PASS] Portrait bottom sheet exposes image orientation and crop controls after rotation.")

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


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")
    main()
