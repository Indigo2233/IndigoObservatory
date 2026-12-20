"""Exercise the production Wasm scan demo, Host SER reconstruction and history. Loopback only."""
import argparse
import pathlib
import tempfile
import time
import urllib.parse

from cdp_client import ChromeBrowser
from mock_host import validate_production_dist
from test_media_upload import IMAGE, IMAGE_NAME, UploadHost
from test_observing_tools import click, run
from test_mount_manual_move import _assert_no_browser_errors, wait_until


def reveal_dialog_control(page, close_button, labels, *, exact=False, timeout=10.0):
    """Scroll the centered options dialog until a control is visible and clickable."""
    top_limit = close_button.top + close_button.height + 8.0
    bottom_limit = page.viewport[1] - close_button.top
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        page.ensure_accessibility()
        hit = page.find_target(labels, exact=exact)
        if hit is not None and hit.top >= top_limit and hit.top + hit.height <= bottom_limit:
            return hit
        page.scroll(page.viewport[0] / 2.0, page.viewport[1] / 2.0, 180.0)
        time.sleep(.18)
    raise TimeoutError(f"Timed out after {timeout:.1f}s scrolling options to {list(labels)}")


class SolarHost(UploadHost):
    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                path = urllib.parse.urlsplit(self.path).path
                if status == 200 and path == "/api/v1/state" and obj["control"]["isController"]:
                    obj["protocol"]["capabilities"].append("solar.history")
                    obj["host"]["solarScan"].update(
                        lastManualTrialFileId="f-abcdef012345", lastManualTrialName="trial.ser",
                        hasRuns=True, historyRevision=1,
                    )
                if status == 200 and path == "/api/v1/files":
                    obj = dict(obj, total=2, files=[
                        dict(id="f-abcdef012346", name="scan.ser", kind="SER", scope="recordings", size=3999),
                        dict(id="f-abcdef012347", name="reject.mp4", kind="MP4", scope="recordings", size=100)
                    ])
                if status == 200 and path == "/api/v1/command" and obj["ok"]:
                    cmd = next(e for e in host.state.snapshot_commands() if e.command_id == obj["commandId"])
                    if cmd.command_type == "solar.history":
                        files = []
                        if cmd.payload["operation"] == "DETAIL":
                            files.append(dict(fileId="f-abcdef012348", name="out.fits", product="LINEAR_FITS"))
                            files.append(dict(fileId="image", name=IMAGE_NAME, product="DISPLAY_PNG",
                                              scope="captures", kind="PNG", size=len(IMAGE)))
                        leg = dict(number=1, recordingFrames=42, files=files)
                        record = dict(id="solar-run1", title="Scan 42", date="2026-12-17 08:00", legs=[leg])
                        obj = dict(obj, result=dict(runs=[record], trash=[]))
                super()._send_json(status, obj, **kwargs)
        return Handler


def demo(host, page, work, command):
    click(page, ("Solar line scan", "太阳线扫"))
    click(page, ("Try without equipment", "无设备试用"))
    page.wait_for_target(("Exit scan demo", "退出线扫演示"))
    click(page, ("Prepare manual trial", "准备手动试扫"))
    click(page, ("Start recording", "开始录制"))
    page.wait_for_target(("End recording", "结束录制"))
    page.wait_for_target(("Move west", "向西移动"))
    assert not page.find_target(("Move north", "向北移动"))
    click(page, ("End recording", "结束录制"))
    page.screenshot(work / "solar-demo.png")
    click(page, ("Exit scan demo", "退出线扫演示"))
    assert not host.state.snapshot_commands(), "Demo must not dispatch any device command"
    print("PASS solar demo is entirely local")


def reconstruct(host, page, work, command):
    click(page, ("Solar line scan", "太阳线扫"))
    click(page, ("Reconstruct this SER", "重建这段 SER"))
    page.wait_for_target(("trial.ser",))
    submit = page.wait_for_target(("Reconstruct and save", "重建并保存"))
    click(page, ("Output and correction", "产物与校正"))
    close_options = page.wait_for_target(("Close", "关闭"), exact=True)
    correction = ("Scan corrections", "扫描校正")
    correction_target = reveal_dialog_control(page, close_options, correction, exact=True)
    page.click(correction_target.x, correction_target.y)
    bands = reveal_dialog_control(page, close_options, ("Vertical bands", "竖条带"), exact=True)
    assert bands.width < 300 and bands.height < 120, bands
    page.screenshot(work / "solar-corrections.png")
    page.click(close_options.x, close_options.y)
    time.sleep(.4)
    command(submit, "solar.reconstruct", fileId="f-abcdef012345")
    request = host.state.snapshot_commands()[-1].payload
    assert set(request["settings"]["products"]) == {"DISPLAY_PNG", "LINEAR_FITS"}
    assert "physicalSourcePath" not in request["settings"]["flat"]
    assert not request.get("flatFileId")
    print("PASS solar manual trial opens full reconstruction settings and submits opaque file ID")


def picker(host, page, work, command):
    click(page, ("Solar line scan", "太阳线扫"))
    click(page, ("Manual reconstruction", "手动重建"))
    submit = page.wait_for_target(("Reconstruct and save", "重建并保存"))
    # The disabled action shows the same label as a status hint at the bottom.
    choose = page._find_via_axtree(("Choose SER", "选择 SER"), exact=True)
    assert choose and choose.y < submit.y / 2 and not choose.disabled, choose
    page.click(choose.x, choose.y)
    page.wait_for_target(("scan.ser",))
    assert not page.find_target(("reject.mp4",))
    click(page, ("scan.ser",))
    time.sleep(.5)
    page.screenshot(work / "solar-source.png")
    command(submit, "solar.reconstruct", fileId="f-abcdef012346")
    print("PASS solar SER picker filters non-SER files")


def history(host, page, work, command):
    click(page, ("Solar line scan", "太阳线扫"))
    command(("History", "历史"), "solar.history", operation="LIST", ids=[])
    hit = page.wait_for_target(("Scan 42",), exact=True)
    command(hit, "solar.history", operation="DETAIL", ids=["solar-run1"])
    page.wait_for_target(("Linear FITS", "线性 FITS"))
    page.screenshot(work / "solar-history.png")
    assert len(host.state.snapshot_commands()) == 2
    assert not host.tickets and not host.downloads
    with tempfile.TemporaryDirectory(dir=work) as destination:
        page.send("Browser.setDownloadBehavior", {
            "behavior": "allow", "downloadPath": destination, "browserContextId": page.browser_context_id,
        })
        click(page, ("Display PNG", "显示 PNG"))
        downloaded = pathlib.Path(destination) / IMAGE_NAME
        def saved():
            try:
                return downloaded.read_bytes() == IMAGE
            except (FileNotFoundError, PermissionError):
                # Windows may expose the final name before Chromium releases the file.
                return False
        wait_until(saved, timeout=8, description="solar product download")
    assert host.downloads == host.tickets and len(host.downloads) == 1
    print("PASS solar history LIST and DETAIL, then single-use ticket and exact PNG download")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"))
    parser.add_argument("--chrome")
    parser.add_argument("--artifacts-dir", type=pathlib.Path, default=pathlib.Path("build/remote-web-solar"))
    parser.add_argument("--only", choices=("demo", "reconstruct", "picker", "history"))
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    with ChromeBrowser(chrome_path=args.chrome) as browser:
        for test in (demo, reconstruct, picker, history):
            if args.only and args.only != test.__name__:
                continue
            with SolarHost(args.dist_dir) as mock:
                tab = browser.new_page(isolated_context=True, viewport=(1640, 1200))
                try:
                    run(test, mock, tab, report)
                    _assert_no_browser_errors(tab, test.__name__)
                except Exception:
                    tab.screenshot(report / f"fail_{test.__name__}.png")
                    print("UI labels:", tab.dump_ax_labels(limit=50))
                    raise
                finally:
                    tab.close()
