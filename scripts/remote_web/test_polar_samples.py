"""Real browser, simulated captures. Geometry and lease validation run on the Host JVM."""
from pathlib import Path
import tempfile
import time

from cdp_client import ChromeBrowser
from mock_host import MockHostState, MockRemoteHost, validate_production_dist
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until
from test_media_upload import click


class PolarHostState(MockHostState):
    def __init__(self):
        super().__init__()
        self.sequence = 0
        self.workflow = None

    def build_state_json(self, grant, credential):
        with self.lock:
            body = super().build_state_json(grant, credential)
            if body["control"]["isController"]:
                body["camera"]["state"] = "connected"
                body["protocol"]["capabilities"].extend(["polar.axis", "polar.workflow"])
                body["host"]["plateSolve"]["hints"] = {"focalLengthMm": 400, "pixelSizeUm": 3.76}
                if self.sequence:
                    body["host"]["polarSolve"] = {
                        "sequence": self.sequence, "status": "READY", "raDeg": 120 + self.sequence * 25,
                        "decDeg": 27, "capturedAtUtcMs": 1735689600000 + self.sequence * 30000
                    }
                if self.workflow:
                    body["host"]["polarSolve"].update(workflow=True, **self.workflow)
            return body

    def handle_command(self, grant, credential, payload):
        with self.lock:
            response = super().handle_command(grant, credential, payload)
            status, body, replay = response
            if status == 200 and not replay and body["ok"]:
                if payload["type"] == "polar.captureSolve":
                    self.sequence += 1
                    body["result"] = {"sequence": self.sequence}
                elif payload["type"] == "polar.axis":
                    body["result"] = dict(reference=self.sequence, axisAzimuthDeg=0.7, axisAltitudeDeg=32.1,
                                          azimuthErrorDeg=0.5, altitudeErrorDeg=0.2, totalErrorDeg=0.5385)
                elif payload["type"] == "polar.workflow":
                    self.sequence += 1
                    self.workflow = dict(status="CAPTURING" if payload["continuous"] else "READY",
                                         point=4 if payload["reference"] else 3,
                                         axis=dict(reference=payload["reference"] or self.sequence, axisAzimuthDeg=0.6,
                                                   axisAltitudeDeg=32.2, azimuthErrorDeg=0.4,
                                                   altitudeErrorDeg=0.1, totalErrorDeg=0.4123))
                    # Simulate a missing start acknowledgement for the correction
                    # phase. Stop must be able to use the ID in the next snapshot.
                    body["result"] = {} if payload["continuous"] else {"sequence": self.sequence}
                elif payload["type"] == "polar.cancel":
                    self.workflow["status"] = "CANCELLED"
            return response


def run(page, host, report):
    page.navigate(host.control_url, wait_load_s=30)
    click(page, LABELS_CLAIM, exact=False)
    page.wait_for_target(LABELS_RELEASE, exact=False)
    click(page, ("Tools", "工具"))
    click(page, ("Polar alignment", "极轴校准"), exact=False)
    for index in (1, 2, 3):
        click(page, ("Take test exposure", "试拍", "拍摄测试"), exact=False)
        page.wait_for_target((f"Point {index}", f"第 {index} 点"), timeout=12)
    click(page, ("Calculate", "计算"))
    page.wait_for_target(("0.5385°",), exact=False, timeout=12)
    log = host.state.snapshot_commands()
    assert [event.command_type for event in log] == ["polar.captureSolve"] * 3 + ["polar.axis"]
    assert all(event.payload["exposureUs"] == 100000 for event in log[:3])
    assert all(event.payload["focalLengthMm"] == 400 for event in log[:3])
    assert [log[3].payload[k] for k in ("first", "second", "third")] == [1, 2, 3]
    assert abs(log[-1].payload["latitudeDeg"] - 32.0603) < 1e-5
    page.screenshot(report / "three-points.png")
    click(page, ("Clear samples", "清空测量点"))
    first = ("Point 1", "第 1 点")
    wait_until(lambda: not page.find_target(first) and not page.find_target(("0.5385°",)),
               timeout=8, description="clear points and prior solution")
    click(page, ("Take test exposure", "试拍", "拍摄测试"), exact=False)
    page.wait_for_target(first, timeout=12)
    click(page, LABELS_RELEASE, exact=False)
    page.wait_for_target(LABELS_CLAIM, exact=False)
    click(page, LABELS_CLAIM, exact=False)
    page.wait_for_target(LABELS_RELEASE, exact=False)
    # Claiming control rebuilds the authority-scoped workspace at Capture.
    # Re-enter the polar tool to verify the new seat has no old samples.
    click(page, ("Tools", "工具"))
    click(page, ("Polar alignment", "极轴校准"), exact=False)
    page.wait_for_target(("Clear samples", "清空测量点"), exact=False)
    assert not page.find_target(first), "a new seat inherited the previous capture"
    assert [event.command_type for event in host.state.snapshot_commands()] == [
        "polar.captureSolve", "polar.captureSolve", "polar.captureSolve", "polar.axis", "polar.captureSolve"
    ]
    print("PASS three distinct capture IDs, exposure, site, axis result, clear, seat change, no automatic motion")
    # The grant and the first private site snapshot can arrive separately.
    page.wait_for_target(("32.0603",), timeout=8)
    page.wait_for_target(("118.7969",), timeout=8)
    click(page, ("Motorized RA movement", "自动转动赤经轴"))
    start = ("Start three-point alignment", "开始三点校准")
    click(page, start)
    page.wait_for_target(("Check for obstructions", "请确认镜筒"), exact=False)
    assert len(host.state.snapshot_commands()) == 5
    click(page, start)
    wait_until(lambda: host.state.snapshot_commands()[-1].command_type == "polar.workflow",
               timeout=8, description="start confirmed motion")
    # Chrome may keep the closed dialog's AX tree. Check the rendered page
    # and use the fixed 1850 x 1610 viewport in that case. The fallback
    # coordinates target the controls in the shared polar workflow panel.
    time.sleep(1.2)
    page.screenshot(report / "alignment-result.png")
    step = host.state.snapshot_commands()[-1].payload
    assert step["latitudeDeg"] == 32.0603 and step["longitudeDeg"] == 118.7969
    assert step["reference"] == 0 and step["distanceDeg"] == 10 and step["east"] is True
    def press(labels, x, y):
        node = page.find_target(labels)
        page.click(node.x, node.y) if node else page.click(x, y)
        time.sleep(.55)

    press(("Auto refresh", "自动刷新"), 1093, 648)
    press(("Start updates", "开始刷新"), 1110, 778)
    wait_until(lambda: len(host.state.snapshot_commands()) == 7,
               timeout=8, description="start continuous measurement")
    time.sleep(.8)
    adjustment = host.state.snapshot_commands()[-1].payload
    assert adjustment["reference"] == 5 and adjustment["continuous"] and "distanceDeg" not in adjustment
    press(("Stop alignment", "停止校准"), 1100, 202)
    wait_until(lambda: host.state.snapshot_commands()[-1].command_type == "polar.cancel",
               timeout=5, description="stop update loop")
    assert host.state.snapshot_commands()[-1].payload["sequence"] == 6
    print("PASS motor confirmation, fixed reference, continuous adjustment and sequence-scoped cancel")


if __name__ == "__main__":
    dist = Path("remote-shared/build/dist/wasmJs/productionExecutable")
    validate_production_dist(dist)
    report = Path("build/remote-web-polar").resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    mock = MockRemoteHost(dist)
    mock.state = PolarHostState()
    with mock, ChromeBrowser() as browser:
        tab = browser.new_page(viewport=(1850, 1610))
        try:
            run(tab, mock, report)
        except Exception:
            tab.screenshot(report / "failed.png")
            print([evt.payload for evt in mock.state.snapshot_commands()])
            print(tab.dump_ax_labels(limit=110))
            raise
        finally:
            tab.close()
