"""Exercise the read-only site horizon with production Wasm and the real Stellarium iframe."""
import argparse
import pathlib
import tempfile
from urllib.parse import urlsplit

from cdp_client import ChromeBrowser
from mock_host import CONTROL_HEADER, validate_production_dist
from test_mount_manual_move import (
    LABELS_CLAIM, LABELS_RELEASE, _assert_strict_csp_on_responses, wait_until,
)
from test_shared_navigation import (
    LABELS_BACK, LABELS_STAR_MAP_TAB, LABELS_TAKEOVER, NavigationHost, find, tap,
)


class HorizonHost(NavigationHost):
    def _make_handler(self):
        host = self
        host.revision = None
        host.reads = []

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                if status == 200 and urlsplit(self.path).path == "/api/v1/state":
                    if obj["control"]["isController"] and host.revision is not None:
                        obj["horizonRevision"] = host.revision
                super()._send_json(status, obj, **kwargs)

            def do_GET(self):
                if urlsplit(self.path).path != "/api/v1/horizon":
                    return super().do_GET()
                with host.state.lock:
                    grant = host.state.touch_session(self._session_id())
                    active = grant and host.state.observe_control(
                        grant, self.headers.get(CONTROL_HEADER)
                    )["isController"]
                    revision = host.revision if active else None
                    host.reads.append(revision)
                if not active:
                    return self._send_json(403, {"ok": False})
                altitude = -8 if revision == "1" else 12
                self._send_json(200, dict(revision=revision, points=[
                    dict(azimuthDeg=az, altitudeDeg=altitude) for az in range(0, 360, 2)
                ]))

        return Handler


# Aim the browsing camera due north at 0°. The test never sets the profile itself.
AIM = """(() => {
    const host = window.IndigoStellariumHost;
    const entry = host.entries.get(host.activeId);
    if (!entry?.ready) return false;
    const api = entry.frame.contentWindow.MercStarMap;
    api.setPhoneFollow(true);
    const ok = api.setPhoneOrientation(0, 0, Date.now());
    api.setPhoneFollow(false);
    api.setFovDegrees(60, 0);
    return ok;
})()"""

# Inspect both actual canvas layers. A successful bridge call alone does not prove
# that a negative altitude survived the transfer or that the renderer updated.
RIDGE = """(() => {
    const host = window.IndigoStellariumHost;
    const entry = host.entries.get(host.activeId);
    if (!entry?.ready) return null;
    const doc = entry.frame.contentDocument;
    const column = kind => {
        const c = doc.getElementById('horizon-' + kind + '-canvas');
        const pixels = c.getContext('2d').getImageData(c.width >> 1, 0, 1, c.height).data;
        for (let y = 0; y < c.height; y++) {
            if (pixels[y * 4 + 3] > 100) return y / c.height;
        }
        return null;
    };
    return [column('line'), column('fill')];
})()"""


def check(host, page, report):
    page.navigate(host.control_url, wait_load_s=30)
    find(page, LABELS_CLAIM, timeout=30)
    assert not host.reads, "profile requested before claiming control"
    tap(page, LABELS_CLAIM)
    find(page, LABELS_RELEASE)
    tap(page, ("Tools", "工具"))
    find(page, ("Solar line scan", "太阳线扫"), exact=False)
    tool = ("Site horizon", "观测点地平线")
    assert page.find_target(tool, exact=False) is None, "dead entry on a host without a horizon"
    assert not host.reads, "reading an absent profile"
    with host.state.lock:
        host.revision = "1"
    tap(page, tool, exact=False, scroll=True)
    find(page, ("Scan or edit on the host phone.", "请在主机手机上扫描或编辑。"), exact=False)
    page.screenshot(report / "horizon-detail.png")
    tap(page, LABELS_BACK)
    tap(page, LABELS_STAR_MAP_TAB)
    wait_until(lambda: page.evaluate(AIM), timeout=35, description="active Stellarium iframe")

    def check_ridge(low, high):
        values = page.evaluate(RIDGE)
        return values and all(y is not None and low < y < high for y in values)

    wait_until(lambda: check_ridge(.55, .8), timeout=10, description="negative ridge below map center")
    page.screenshot(report / "horizon-negative.png")
    assert host.reads and set(host.reads) == {"1"}, host.reads
    with host.state.lock:
        host.revision = "2"
    wait_until(lambda: check_ridge(.2, .45), timeout=10, description="updated ridge above map center")
    page.screenshot(report / "horizon-positive.png")
    tap(page, ("Sky layers", "星图图层"))
    layer = ("Site horizon", "站点地平线")
    tap(page, layer, exact=False)
    wait_until(lambda: page.evaluate(RIDGE) == [None, None],
               timeout=8, description="hidden horizon clears both canvases")
    tap(page, layer, exact=False)
    wait_until(lambda: check_ridge(.2, .45), timeout=8, description="restored positive ridge")
    polls = host.state.state_poll_count()
    wait_until(lambda: host.state.state_poll_count() >= polls + 3,
               timeout=8, description="stable revision polls")
    assert host.reads.count("2") == 1 and None not in host.reads, host.reads

    lease = host.state.control_lease
    grant = host.state.sessions[lease.session_id]
    status, _ = host.state.handle_control(grant, "takeover", None, "second-controller")
    assert status == 200
    find(page, LABELS_TAKEOVER, timeout=15)
    wait_until(lambda: page.evaluate("window.IndigoStellariumHost.entries.size === 0")
               or page.evaluate(RIDGE) == [None, None],
               timeout=8, description="revoked controller lost the private silhouette")
    polls = host.state.state_poll_count()
    wait_until(lambda: host.state.state_poll_count() >= polls + 3,
               timeout=8, description="read-only polls after takeover")
    assert host.reads.count("2") == 1 and None not in host.reads, host.reads
    assert not host.state.snapshot_commands(), "reading a horizon must not command any device"
    _assert_strict_csp_on_responses(page, host.base_url)
    assert not page.csp_violations and not page.page_exceptions, (page.csp_violations, page.page_exceptions)
    print("PASS site horizon: read-only detail, -8/+12 degree canvas pixels, revision caching and revoke")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"))
    parser.add_argument("--artifacts-dir", type=pathlib.Path, default=pathlib.Path("build/remote-web-horizon"))
    parser.add_argument("--chrome")
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    sky = pathlib.Path("app/src/stellarium/assets/stellarium")
    with HorizonHost(args.dist_dir, stellarium_dir=sky) as mock, ChromeBrowser(chrome_path=args.chrome) as browser:
        tab = browser.new_page(isolated_context=True)
        try:
            check(mock, tab, report)
        except Exception:
            tab.screenshot(report / "horizon-failure.png")
            print("Profile requests:", mock.reads, "ridge:", tab.evaluate(RIDGE))
            print("UI labels:", tab.dump_ax_labels(limit=60))
            raise
        finally:
            tab.close()
