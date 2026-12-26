"""Smoke tests for the Web guiding, plate solving and solar tools. No device is contacted."""
import argparse
import base64
import pathlib
import tempfile
import time
import urllib.parse

from cdp_client import ChromeBrowser
from mock_host import MockRemoteHost, validate_production_dist
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until

# 1x1 PNG. Preview availability, not image processing, is under test.
FRAME = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")


class ToolsHost(MockRemoteHost):
    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_bytes(self, status, content_type, body, **kwargs):
                if status == 204 and self.path.startswith("/api/v1/frame/"):
                    status, content_type, body = 200, "image/png", FRAME
                super()._send_bytes(status, content_type, body, **kwargs)

            def _send_json(self, status, obj, **kwargs):
                path = urllib.parse.urlsplit(self.path).path
                if status == 200 and path == "/api/v1/state" and obj["control"]["isController"]:
                    obj["frames"].update(main=1, guide=1)
                    obj["mount"].update(canSolarSweep=True, trackingRate="SOLAR",
                                        trackingEnabled=True, slewRate="RATE_16X")
                    obj["host"]["solarScan"].update(paired=True, hasRequiredDispersion=True)
                    obj["camera"]["state"] = "Connected"
                    obj["host"]["plateSolve"].update(hints=dict(focalLengthMm=420, pixelSizeUm=3.76))
                    commands = host.state.snapshot_commands()
                    cmd = {e.command_type: e.payload for e in commands if e.ok}
                    if "plateSolve.file" in cmd:
                        obj["host"]["plateSolve"].update(
                            status="READY", sequence=4, raDeg=45.0, decDeg=-12.5, matchedStars=58,
                            framing=dict(frame="J2000", raHours=3.0, decDegrees=-12.5,
                                         widthDeg=3.0, heightDeg=2.0, positionAngleDeg=-33.0))
                    manual = next((e.command_type for e in reversed(commands) if e.command_type in (
                        "solar.manual.prepare", "solar.manual.record", "solar.manual.finish"
                    )), None)
                    recording = manual == "solar.manual.record"
                    obj["host"]["solarScan"].update(manualTrialPreparing=manual == "solar.manual.prepare",
                                                    manualTrialRecording=recording, hardwareActive=recording,
                                                    phase="RECORDING" if recording else "IDLE", busy=recording)
                    active = cmd.get("guide.exposure.setRunning", {}).get("enabled", False)
                    guiding = next((e.command_type == "guide.start" for e in reversed(commands)
                                    if e.command_type in ("guide.start", "guide.running.set")), False)
                    selected = "guide.star.autoSelect" in cmd or "guide.star.select" in cmd
                    # The decoded preview size intentionally differs from the sensor dimensions.
                    star = {"x": 450, "y": 200, "snr": 10}
                    obj["guide"].update(
                        connected=True, exposing=active, running=guiding, frameWidth=640, frameHeight=480,
                        stars=[star] if active else [], primaryStar=star if selected else None,
                        referenceStars=[star] if selected else [], selectedReference=selected,
                        history=[[1735689600000 + i * 1000, 0.2, -0.3, 11, 15, 0.1, 0.1] for i in range(3)]
                    )
                if status == 200 and path == "/api/v1/files":
                    obj = dict(obj, total=2, files=[
                        dict(id="fit", name="M42.fits", kind="FITS", scope="captures", size=2890),
                        dict(id="ser", name="Mars.ser", kind="SER", scope="recordings", size=3000)
                    ])
                super()._send_json(status, obj, **kwargs)
        return Handler


def click(page, labels, exact=True):
    hit = page.wait_for_target(labels, exact=exact, timeout=15)
    if hit.disabled:
        def enabled():
            item = page.find_target(labels, exact=exact)
            return item if item and not item.disabled else None
        hit = wait_until(enabled, timeout=5, description=f"enable {labels}")
    page.click(hit.x, hit.y)
    return hit


def run(check, host, page, work):
    page.navigate(host.control_url, wait_load_s=30)
    click(page, LABELS_CLAIM, exact=False)
    page.wait_for_target(LABELS_RELEASE, exact=False)
    click(page, ("Tools", "工具"))

    def command(labels, name, **expected):
        previous = host.state.last_command_seq()
        if isinstance(labels, tuple):
            hit = click(page, labels)
        else:
            hit = labels
            page.click(hit.x, hit.y)
        events = wait_until(lambda: host.state.snapshot_commands(since_seq=previous),
                            timeout=5, description=name)
        assert len(events) == 1 and events[0].ok and events[0].command_type == name, events
        assert expected.items() <= events[0].payload.items(), events
        time.sleep(.35)
        return hit

    check(host, page, work, command)


def guide(host, page, work, command):
    click(page, ("Guiding", "导星"))
    click(page, ("Rotate guide preview 90° clockwise", "顺时针旋转导星预览 90°"))
    command(("Loop exposures", "开始曝光"), "guide.exposure.setRunning", enabled=True)
    # Rotate first, then tap near the detected star. Expect exact sensor coordinates,
    # not coordinates in the scaled browser preview or an unsnapped center tap.
    page.wait_for_target(("Stop exposures", "停止曝光"))
    image = page.wait_for_target(("Monochrome guide image; pan, zoom and tap a star", "导星灰度图像，可平移缩放与点选星点"))
    # Offset (130, -40) becomes (40, 130) after a clockwise turn. Miss by 5 screen px.
    scale = min(image.width / 480, image.height / 640)
    image.x += 40 * scale + 5
    image.y += 130 * scale
    command(image, "guide.star.select", x=450, y=200)
    command(("Auto-select", "自动选星"), "guide.star.autoSelect")
    command(("Start guiding", "开始导星"), "guide.start")
    command(("Stop guiding", "停止导星"), "guide.running.set", enabled=False)
    command(("Stop exposures", "停止曝光"), "guide.exposure.setRunning", enabled=False)
    page.screenshot(work / "guide.png")
    page.wait_for_target(("3 / 100",), timeout=6)
    click(page, ("Graph settings", "曲线设置"))
    page.wait_for_target(("History samples", "历史采样点数"))
    page.wait_for_target(("Graph and scatter range", "曲线与散点范围"))
    click(page, ("50",))
    page.screenshot(work / "guide_plots.png")
    click(page, ("Close", "关闭"))
    print("PASS guide rotation, sensor-coordinate selection, exposure, guiding, history and graph settings")


def solve(host, page, work, command):
    click(page, ("Plate solve", "图像解析"))
    opts = dict(useMountHint=True, searchRadiusDeg=30, blindFallback=True,
                focalLengthMm=420, pixelSizeUm=3.76)
    solve_button = command(("Capture and solve", "拍摄并解析", "Solve", "解析"), "camera.solveCurrent", **opts)
    click(page, ("App images", "应用内影像", "Choose Host image", "选择主机图像"))
    page.wait_for_target(("M42.fits",))
    assert page.find_target(("Mars.ser",)) is None
    click(page, ("M42.fits",))
    # On Wasm the accessibility tree may retain only dialog semantics after it closes.
    time.sleep(.4)
    file_solve_button = page.find_target(("Solve", "解析")) or solve_button
    command(file_solve_button, "plateSolve.file", fileId="fit", **opts)
    page.screenshot(work / "solve.png")
    before = host.state.last_command_seq()
    page.evaluate("""(() => {
        const bridge = window.IndigoStellariumHost, call = bridge.call.bind(bridge);
        window.skyCalls = [];
        bridge.call = (method, args) => {
            const ok = call(method, args);
            if (ok) window.skyCalls.push([method, ...args]);
            return ok;
        };
    })()""")
    page.scroll(650, 820, 1500)
    time.sleep(.4)
    # In Chrome the closed picker may still own the AX tree. The shared
    # result card's view-framing button is full-width in the fixed
    # 1640 × 1200 landscape viewport.
    view = page.find_target(("Open in star map", "在星图中查看", "转到星图"))
    page.click(view.x, view.y) if view else page.click(850, 1032)
    calls = wait_until(lambda: page.evaluate(
        "window.skyCalls.some(c => c[0] === 'setCurrentRectFovOverlay') && window.skyCalls"),
        timeout=35, description="Stellarium solved frame")
    assert ["centerOnRaDec", 3, -12.5, 0, "ICRF"] in calls, calls
    assert ["setFovDegrees", 4.5, 0] in calls, calls
    rectangle = next(c for c in calls if c[0] == "setCurrentRectFovOverlay")
    assert rectangle[1:4] == [3, 2, False] and rectangle[5:] == [3, -12.5, "ICRF", -33], rectangle
    # A successful JS call alone does not ensure the map used the new
    # observer. Check the rendered polygon in the real Stellarium frame.
    wait_until(lambda: page.evaluate("""(() => {
        const entry = Array.from(window.IndigoStellariumHost.entries.values())[0];
        const doc = entry.frame.contentDocument;
        const polygon = doc.querySelector('#fov-current polygon');
        if (!polygon) return false;
        const r = polygon.getBoundingClientRect();
        const {innerWidth: w, innerHeight: h} = doc.defaultView;
        return r.width > w / 5 && r.height > h / 5 && r.left >= 0 && r.top >= 0 &&
            r.right <= w && r.bottom <= h && Math.abs(r.left + r.right - w) < 0.05 * w &&
            Math.abs(r.top + r.bottom - h) < 0.05 * h;
    })()"""), timeout=8, description="exposure polygon centered in the sky viewport")
    page.screenshot(work / "solved-frame.png")
    page.click(115, 127)
    wait_until(lambda: page.evaluate("window.IndigoStellariumHost.entries.size === 0"), timeout=6, description="leave map")
    time.sleep(.4)
    page.screenshot(work / "after-map.png")
    assert host.state.last_command_seq() == before, "Viewing an exposure must never issue a device command"
    command(page.find_target(("Solve", "解析")) or file_solve_button, "plateSolve.file", fileId="fit", **opts)
    print("PASS current/FITS solve, J2000 rotated exposure in Stellarium, return to source without a slew")


def solar(host, page, work, command):
    click(page, ("Solar line scan", "太阳线扫"))
    command(("Prepare manual trial", "准备手动试扫"), "solar.manual.prepare")
    north = ("Move north", "向北移动")
    page.wait_for_target(north)
    command(("Start recording", "开始录制"), "solar.manual.record")
    page.wait_for_target(("End recording", "结束录制"), timeout=6)
    west = page.wait_for_target(("Move west", "向西移动"))
    assert page.find_target(north) is None and page.find_target(("Move south", "向南移动")) is None, \
        "Recording must disable the DEC axis"
    page.mouse_move(west.x, west.y)
    page.mouse_down(west.x, west.y)
    try:
        wait_until(lambda: len(host.state.snapshot_commands(command_types=("solar.manual.hold",))) >= 3,
                   timeout=5, description="solar manual hold and renew twice")
    finally:
        page.mouse_up(west.x, west.y)
    release = wait_until(lambda: host.state.snapshot_commands(command_types=("solar.manual.release",)),
                         timeout=4, description="solar manual release")
    holds = host.state.snapshot_commands(command_types=("solar.manual.hold",))
    assert len(release) == 1 and release[0].ok and release[0].seq > holds[-1].seq
    for hold in holds:
        assert hold.ok and hold.payload["direction"] == "WEST" and hold.payload["manual"] is True
        assert hold.payload["token"] == release[0].payload["token"]
    command(("End recording", "结束录制"), "solar.manual.finish")
    page.screenshot(work / "solar.png")
    print("PASS solar prepare, trial, RA only, renew, release and finish")
    click(page, ("Timed trials and sweep calibration", "定时试扫与往复标定"))
    page.wait_for_target(("Test west", "向西试转"), timeout=6, scroll_into_view=True)
    command(("Test west", "向西试转"), "solar.mountTest", direction="WEST")
    repeat = page.wait_for_target(("Supervised repeat scan", "值守自动往复"), timeout=6,
                                  scroll_into_view=True, exact=True)
    page.click(repeat.x, repeat.y)
    start = ("Start scanning", "开始扫描")
    page.wait_for_target(start, timeout=5)
    assert not host.state.snapshot_commands(command_types=("solar.reciprocating.start",))
    page.screenshot(work / "solar_confirmation.png")
    command(start, "solar.reciprocating.start", count=2, deleteSerAfterReconstruction=False)
    print("PASS solar mount test and supervised repeat gate, two sweeps, default keep SER")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"))
    parser.add_argument("--chrome")
    parser.add_argument("--artifacts-dir", type=pathlib.Path,
                        default=pathlib.Path("build/remote-web-tools"))
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    with ChromeBrowser(chrome_path=args.chrome) as browser:
        for test in (guide, solve, solar):
            sky = pathlib.Path("app/src/stellarium/assets/stellarium") if test == solve else None
            with ToolsHost(args.dist_dir, stellarium_dir=sky) as mock:
                tab = browser.new_page(isolated_context=True, viewport=(1640, 1200))
                try:
                    run(test, mock, tab, report)
                except Exception:
                    tab.screenshot(report / f"fail_{test.__name__}.png")
                    print("UI labels:", tab.dump_ax_labels(limit=40))
                    raise
                finally:
                    tab.close()
