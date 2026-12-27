"""Compose Wasm guide tuning, calibration library, background masks and live export on a loopback Host."""
import argparse
import json
import pathlib
import tempfile
import time
import urllib.parse

from cdp_client import ChromeBrowser, _SHADOW_SCAN_JS
from mock_host import validate_production_dist
from test_mount_manual_move import _assert_no_browser_errors, wait_until
from test_observing_tools import ToolsHost, click, run


def reveal_dialog_control(
    page, close_button, labels, *, exact=True, direction=1, timeout=10.0
):
    dialog_top = close_button.top - 20.0
    top_limit = close_button.top + close_button.height + 8.0
    bottom_limit = page.viewport[1] - dialog_top - 8.0
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        page.ensure_accessibility()
        hit = page.find_target(labels, exact=exact)
        if (
            hit is not None
            and hit.height < 200
            and hit.top >= top_limit
            and hit.top + hit.height <= bottom_limit
        ):
            return hit
        page.scroll(page.viewport[0] / 2.0, page.viewport[1] / 2.0, direction * 180.0)
        time.sleep(.18)
    raise TimeoutError(f"Timed out after {timeout:.1f}s scrolling dialog to {list(labels)}")


class DetailsHost(ToolsHost):
    stacked = False
    propose_crop = False
    plan_range = False

    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                path = urllib.parse.urlsplit(self.path).path
                if status == 200 and path == "/api/v1/state" and obj["control"]["isController"]:
                    obj["frames"]["stack"] = 1 if host.stacked else 0
                    params = dict(hysteresis=0.13, slopeWeight=3.5, predictionGain=0.3, periodSeconds=425,
                                  fastSwitch=True, estimatePeriod=True, exposureFactor=2.5)
                    obj["guide"].update(
                        filterParameters=params, decFilterParameters=dict(params, hysteresis=0.18),
                        algorithm="HYSTERESIS", decAlgorithm="HYSTERESIS", focalLengthMm=220,
                        arcsecPerPixel=3.75, effectivePixelUm=4.0, recommendedPulseMs=450, rateSidereal=0.5,
                        measuredStar=dict(x=450, y=200, snr=13), rmsByWindow={"100": [0.2, 0.3, 0.4]},
                        profile=dict(width=3, height=3, pixels=[1, 5, 1, 5, 22, 5, 1, 5, 1],
                                     hfrPx=1.15, saturated=False, saturationLevel=255, flux=46, peak=22,
                                     background=1, x=[-1, 0, 1], y=[-1, 0, 1], row=[5, 22, 5], column=[5, 22, 5]))
                    masters = [dict(id="dark1", type="DARK", name="Dark 30 s", width=960,
                                    height=600, layout="MONO16", frameCount=12)]
                    commands = [e.payload for e in host.state.snapshot_commands() if e.command_type == "stack.edit"]
                    selected = {"DARK": "dark1"} if any(c["operation"] == "CALIBRATION_SELECT" for c in commands) else {}
                    recipe = dict(schema=1, preset="NATURAL", displayVersion=3, blackPoint=0, whitePoint=1,
                                  midtone=0.5, curve=4, brightness=1, localContrast=0, highlightCompression=0.3,
                                  sharpening=0, autoWhiteBalance=False, redBalance=1, blueBalance=1, saturation=1,
                                  stretchEnabled=True, whiteBalanceEnabled=True, saturationEnabled=True,
                                  background=dict(enabled=True, strength=0.8, gridSize=12, mode="AUTO",
                                                  sampleRadius=0.025, samplePoints=[], targetMasks=[]))
                    obj["stack"].update(
                        phase="paused" if host.stacked else "empty", hasResult=host.stacked,
                        accepted=5 if host.stacked else 0, generation=7, target="DEEP_SKY",
                        workbench=dict(
                            calibration=dict(masters=masters, selectedIds=selected, initialized=True,
                                             locked=host.stacked, busy=False),
                            busy=False, rendering=False, exporting=False,
                            exported=any(c["operation"] == "EXPORT" for c in commands),
                            offlineLocked=False, isBayer=False, algorithm="DDFAPD", processing=recipe))
                    if host.propose_crop:
                        obj["stack"]["workbench"].update(
                            readiness="memory_budget", recommendedBin=2,
                            recommendedRoi=dict(x=20, y=16, width=768, height=512))
                    if host.plan_range:
                        applied = [c for c in commands if c["operation"] == "ROI_APPLY"]
                        current = applied[-1]["recommendedRoi"] if applied else dict(x=0, y=0, width=1280, height=960)
                        obj["stack"]["workbench"].update(supportsPlanner=True, planner=dict(
                            revision=24 if applied else 23, sensorWidth=1280, sensorHeight=960, current=current,
                            hardwareBin=1, softwareBin=1, phase="APPLIED" if applied else "IDLE", reason=""))
                if host.plan_range and status == 200 and path == "/api/v1/command":
                    command = host.state.snapshot_commands()[-1].payload
                    if command.get("operation") == "ROI_PLAN":
                        square = command["aspect"] == "SQUARE"
                        maximum = (dict(x=0 if command["centerX"] < 500 else 384, y=224, width=512, height=512)
                                   if square else dict(x=160, y=120, width=960, height=720))
                        obj = dict(obj, result=dict(maximum=maximum, workingBytes=512 << 20, budgetBytes=256 << 20,
                                                   totalBytes=640 << 20, systemBudgetBytes=1024 << 20,
                                                   maximumWorkingBytes=128 << 20, issue="memory_budget"))
                super()._send_json(status, obj, **kwargs)
        return Handler


def guide_details(host, page, work, command):
    click(page, ("Guiding", "导星"))
    # Both the application bar and workbench have Settings. Capture the workbench
    # target before a Compose dialog temporarily replaces the exposed accessibility tree.
    # Wait for both guide_details.xml (HFR) and guide_workbench.xml (toolbar actions)
    # resources to finish loading so the horizontal toolbar layout has settled.
    page.wait_for_target(("HFR 1.15",), timeout=10)
    page.wait_for_target(("Devices", "设备连接"), timeout=10)
    page.wait_for_target(("Guide", "开始导星"), timeout=10)
    labels = json.dumps(["Settings", "设置"])
    hits = page.evaluate(f"({_SHADOW_SCAN_JS})({labels}, {{exact:true,visibleOnly:true}})")
    settings = max(hits, key=lambda hit: hit["y"])
    assert settings["y"] > 80, hits
    click(page, ("HFR 1.15",), exact=False)
    page.wait_for_target(("Star energy profile", "星点能量分布"))
    page.screenshot(work / "profile.png")
    click(page, ("Close", "关闭"))
    # Compose Wasm may retain closed dialog semantics until the next gesture,
    # and slower CI runners may still be settling the dismiss transition.
    for attempt in range(3):
        time.sleep(.6)
        page.click(settings["x"], settings["y"])
        try:
            page.wait_for_target(("Guide settings", "导星设置"), timeout=8)
            break
        except TimeoutError:
            if attempt == 2:
                raise
    click(page, ("Algorithms", "算法"))
    command(("Increase Hysteresis", "增大滞后系数"), "guide.filter.set", dec=False, hysteresis=0.14,
            periodSeconds=425, exposureFactor=2.5)
    page.screenshot(work / "filters.png")
    click(page, ("Optics", "光学"))
    command(("Increase Guide focal length", "增大导星镜焦距"), "guide.focalLength.set", value=221)
    print("[PASS] Measured profile, full RA filter write and focal-length edit")


def calibration(host, page, work, command):
    click(page, ("Live stacking", "实时叠加"))
    labels = ("Calibration · None", "校准 · 未使用")
    page.wait_for_target(labels, exact=True, timeout=8, scroll_into_view=True)
    click(page, labels)
    click(page, ("DARK · Dark frames", "DARK · 暗场"), exact=False)
    page.screenshot(work / "masters.png")
    master = page.wait_for_target(("Dark 30 s",), exact=False)
    command(master, "stack.edit", operation="CALIBRATION_SELECT", id="dark1", calibration="DARK", generation=7)
    click(page, ("Build from My recordings", "从我的录像制作"))
    command(("Mars.ser",), "stack.edit", operation="CALIBRATION_CREATE", id="ser", cfa="AUTO", calibration="DARK")
    print("[PASS] Calibration master selection and creation from opaque SER id")


def masks(host, page, work, command):
    click(page, ("Live stacking", "实时叠加"))
    background = ("Background · Auto GC", "背景 · 自动 GC")
    page.wait_for_target(("Calibration · None", "校准 · 未使用"), exact=True, timeout=8)
    details = page.wait_for_target(
        ("Quality and dropped-frame details", "质量与丢帧详情"),
        exact=True,
        timeout=8,
        scroll_into_view=True,
    )
    page.click(details.x, details.y)
    page.wait_for_target(background, exact=True, timeout=8, scroll_into_view=True)
    export = page.wait_for_target(
        ("Save FITS + PNG", "保存 FITS + PNG"),
        exact=True,
        timeout=8,
        scroll_into_view=True,
    )
    click(page, background, exact=True)
    page.wait_for_target(("Manual DBE", "手动 DBE"), exact=True, timeout=5)
    click(page, ("Advanced image adjustments", "展开高级图像调节"))
    click(page, ("Protect background target", "框选需要保护的天体"))
    page.wait_for_target(("Drag a rectangle", "拖动", "拖出"), exact=False, timeout=5)
    page.mouse_down(420, 410)
    for delta in range(20, 241, 20):
        page.mouse_move(420 + delta, 410 + delta, buttons=1)
        time.sleep(.025)
    page.mouse_up(660, 650)
    page.wait_for_target(("Protected regions: 1", "天体保护区域：1"), timeout=5)
    page.screenshot(work / "mask.png")
    command(("Apply", "应用"), "stack.edit", operation="RECIPE", generation=7, target="DEEP_SKY")
    protected = host.state.snapshot_commands()[-1].payload["recipe"]["background"]["targetMasks"]
    assert len(protected) == 1
    left, top, right, bottom = protected[0]
    assert 0 <= left < right <= 1 and 0 <= top < bottom <= 1
    time.sleep(.4)
    command(export, "stack.edit", operation="EXPORT", generation=7)
    page.screenshot(work / "export.png")
    print("[PASS] Dragged normalized target mask, Apply, then explicit live export")


def recommendations(host, page, work, command):
    click(page, ("Live stacking", "实时叠加"))
    details = page.wait_for_target(("Quality and dropped-frame details", "质量与丢帧详情"),
                                   exact=True, timeout=10, scroll_into_view=True)
    page.click(details.x, details.y)
    roi_labels = ("Use 768×512 capture ROI", "使用 768×512 可启动裁切")
    bin_labels = ("Use full-frame 2× camera binning", "使用全幅 2× 像素合并")
    roi = page.wait_for_target(roi_labels, exact=True, timeout=10, scroll_into_view=True)
    page.screenshot(work / "recommendations.png")
    command(roi, "stack.edit", operation="USE_ROI", generation=7, target="DEEP_SKY",
            recommendedRoi=dict(x=20, y=16, width=768, height=512))
    bin_target = page.wait_for_target(bin_labels, exact=True, timeout=10, scroll_into_view=True)
    command(bin_target, "stack.edit", operation="USE_BIN",
            generation=7, target="DEEP_SKY", recommendedBin=2)
    print("[PASS] Host crop and bin proposals are echoed unchanged, without starting the stack")


def range_planner(host, page, work, command):
    click(page, ("Live stacking", "实时叠加"))
    details = page.wait_for_target(("Quality and dropped-frame details", "质量与丢帧详情"),
                                   exact=True, timeout=10, scroll_into_view=True)
    page.click(details.x, details.y)
    planner = page.wait_for_target(("Stacking range", "叠加范围"), exact=True, timeout=10, scroll_into_view=True)
    page.click(planner.x, planner.y)
    close_roi = page.wait_for_target(("Close", "关闭"), exact=True)
    page.wait_for_target(("960×720",), timeout=8)
    click(page, ("1:1",))
    page.wait_for_target(("512×512",), timeout=8)
    hint = page.wait_for_target(("Solid: current ROI", "实线："), timeout=5)
    page.click(820 - 56, hint.top - 80)
    commands = lambda: [e.payload for e in host.state.snapshot_commands(command_types=("stack.edit",)) if e.ok]
    moved = wait_until(lambda: next((c for c in commands() if c.get("centerX", 640) < 500), None),
                       timeout=5, description="Host re-planned the off-centre click")
    assert moved["aspect"] == "SQUARE" and moved["layoutRevision"] == 23, moved
    why = reveal_dialog_control(page, close_roi, ("Why this limit?", "为什么有限制？"))
    page.click(why.x, why.y)
    page.wait_for_target(("128 MiB",), timeout=5)
    reveal_dialog_control(page, close_roi, ("128 MiB",), exact=False)
    page.screenshot(work / "range.png")
    assert all(c["operation"] == "ROI_PLAN" for c in commands()), commands()
    apply = reveal_dialog_control(
        page, close_roi, ("Use this range", "使用此范围"), direction=-1
    )
    page.click(apply.x, apply.y)
    page.wait_for_target(("Capture range applied.", "采集范围已应用。"), timeout=8)
    applied, = [c for c in commands() if c["operation"] != "ROI_PLAN"]
    assert applied["operation"] == "ROI_APPLY"
    for field in ("generation", "target", "centerX", "centerY", "layoutRevision", "aspect"):
        assert applied[field] == moved[field], applied
    assert applied["recommendedRoi"] == dict(x=0, y=224, width=512, height=512), applied
    print("[PASS] Full ROI planning, 1:1 ratio, off-centre click, Host memory budgets and explicit apply")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"))
    parser.add_argument("--chrome")
    parser.add_argument("--artifacts-dir", type=pathlib.Path,
                        default=pathlib.Path("build/remote-web-guide-stack"))
    parser.add_argument("--case", choices=["guide_details", "calibration", "masks", "recommendations", "range_planner"])
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    with ChromeBrowser(chrome_path=args.chrome) as browser:
        for test in (guide_details, calibration, masks, recommendations, range_planner):
            if args.case and test.__name__ != args.case:
                continue
            with DetailsHost(args.dist_dir) as mock:
                mock.stacked = test == masks
                mock.propose_crop = test == recommendations
                mock.plan_range = test == range_planner
                tab = browser.new_page(isolated_context=True, viewport=(1640, 1200))
                try:
                    run(test, mock, tab, report)
                    _assert_no_browser_errors(tab, test.__name__)
                except Exception:
                    tab.screenshot(report / f"fail_{test.__name__}.png")
                    print("UI labels:", tab.dump_ax_labels(limit=60))
                    raise
                finally:
                    tab.close()
