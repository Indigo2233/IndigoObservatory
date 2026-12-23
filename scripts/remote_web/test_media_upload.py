"""Exercise Web upload, preview and download against a loopback mock Host.

Build the production distribution first, then run from the repository root:
python -B scripts/remote_web/test_media_upload.py
"""
from __future__ import annotations

import argparse
import base64
import hashlib
import pathlib
import tempfile
import urllib.parse

from cdp_client import ChromeBrowser
from mock_host import CONTROL_HEADER, INSTANCE_HEADER, MockRemoteHost, validate_production_dist
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until

IMPORT = ("Import", "导入")
INPUT = "input[type=file]"
NAME = "猎户座 + 01.ser"
IMAGE_NAME = "M42.png"
IMAGE = base64.b64decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=")
IMAGE_PATH = "/api/v1/files/image"


class UploadHost(MockRemoteHost):
    def __init__(self, dist):
        self.uploads = []
        self.listed = False
        self.tickets = []
        self.downloads = []
        super().__init__(dist)

    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                if (status == 200 and urllib.parse.urlsplit(self.path).path == "/api/v1/files"
                        and len(host.uploads) == 2):
                    host.listed = True
                    obj = dict(obj, total=2, files=[{
                        "name": IMAGE_NAME, "id": "image", "kind": "PNG", "scope": "captures",
                        "size": len(IMAGE), "modifiedMs": 1735689600100,
                    }, {
                        "name": NAME, "id": "f-01", "kind": "SER", "scope": "recordings",
                        "size": host.uploads[-1][1], "modifiedMs": 1735689600000,
                    }])
                super()._send_json(status, obj, **kwargs)

            def do_GET(self):
                if urllib.parse.urlsplit(self.path).path != IMAGE_PATH:
                    return super().do_GET()
                if (not host.state.touch_session(self._session_id()) or self.headers.get(CONTROL_HEADER)
                        or self.path not in host.tickets or self.path in host.downloads):
                    return self._send_json(403, {"ok": False})
                host.downloads.append(self.path)
                self._send_bytes(200, "image/png", IMAGE, no_store=True)

            def do_POST(self):
                parsed = urllib.parse.urlsplit(self.path)
                if parsed.path not in ("/api/v1/files/import", IMAGE_PATH + "/ticket"):
                    return super().do_POST()
                grant = host.state.touch_session(self._session_id())
                credential = self.headers.get(CONTROL_HEADER)
                lease = host.state.control_lease
                if not (self._check_same_origin() and grant and lease
                        and self.headers.get(INSTANCE_HEADER) == lease.instance_id
                        and host.state.observe_control(grant, credential)["isController"]):
                    self.close_connection = True
                    return self._send_json(403, {"ok": False})
                length = int(self.headers["Content-Length"])
                if parsed.path == IMAGE_PATH + "/ticket":
                    if self.rfile.read(length) != b"{}":
                        return self._send_json(400, {"ok": False})
                    url = f"{IMAGE_PATH}?ticket=once_{len(host.tickets)}"
                    host.tickets.append(url)
                    return self._send_json(200, {"ok": True, "url": url})
                if self.headers.get("Content-Type") != "application/octet-stream":
                    self.close_connection = True
                    return self._send_json(415, {"ok": False})
                name = urllib.parse.parse_qs(parsed.query)["name"][0]
                remaining = length
                digest = hashlib.sha256()
                while remaining:
                    chunk = self.rfile.read(min(remaining, 65536))
                    if not chunk:
                        return
                    remaining -= len(chunk)
                    digest.update(chunk)
                host.uploads.append((name, length, digest.digest()))
                if len(host.uploads) == 1:
                    return self._send_json(415, {"ok": False, "reason": "UNSUPPORTED"})
                self._send_json(200, {"ok": True})
        return Handler


def click(page, labels, exact=True):
    button = page.wait_for_target(labels, exact=exact, timeout=25)
    page.click(button.x, button.y)


def open_picker(page):
    click(page, IMPORT)
    wait_until(lambda: page.evaluate(f"!!document.querySelector('{INPUT}')"),
               timeout=5, description="browser file input")


def select_file(page, path):
    root = page.send("DOM.getDocument")["root"]["nodeId"]
    node = page.send("DOM.querySelector", {"nodeId": root, "selector": INPUT})["nodeId"]
    page.send("DOM.setFileInputFiles", {"nodeId": node, "files": [str(path)]})


def run(host, page, work):
    path = work / NAME
    # Binary transport fixture, deliberately not a real SER. Codec validation lives on Android.
    data = bytes(range(256)) * 4097
    path.write_bytes(data)
    expected = (NAME, len(data), hashlib.sha256(data).digest())
    page.navigate(host.control_url, wait_load_s=30)
    page.send("Page.setInterceptFileChooserDialog", {"enabled": True})
    click(page, LABELS_CLAIM, exact=False)
    page.wait_for_target(LABELS_RELEASE, exact=False)
    click(page, ("Media", "影像"))
    open_picker(page)
    page.evaluate(f"document.querySelector('{INPUT}').dispatchEvent(new Event('cancel'))")
    wait_until(lambda: not page.evaluate(f"!!document.querySelector('{INPUT}')"),
               timeout=3, description="cancel clears file chooser")
    assert not host.uploads
    open_picker(page)
    select_file(page, path)
    page.wait_for_target(("Choose a JPEG", "请选择 JPEG"), exact=False, timeout=8)
    assert host.uploads == [expected]
    open_picker(page)
    select_file(page, path)
    wait_until(lambda: host.listed, timeout=8, description="refresh file list after upload")
    assert host.uploads == [expected, expected]
    page.wait_for_target((NAME,), timeout=8)

    page.send("Browser.setDownloadBehavior", {
        "behavior": "allow", "downloadPath": str(work), "browserContextId": page.browser_context_id,
    })
    click(page, (IMAGE_NAME,))
    def rendered_preview():
        if not host.downloads:
            return None
        surface = page._find_via_dom((IMAGE_NAME,), exact=True)
        if surface is None or surface.width < 100 or surface.height < 100:
            return None
        return surface

    wait_until(rendered_preview, timeout=6, description="render preview")
    assert host.downloads == host.tickets and len(host.downloads) == 1
    click(page, ("Download", "下载"))
    downloaded = work / IMAGE_NAME
    def complete_download():
        try:
            return downloaded.read_bytes() == IMAGE
        except (FileNotFoundError, PermissionError):
            # Chromium may still own the temporary file handle on Windows.
            return False

    wait_until(complete_download, timeout=8, description="browser download")
    assert host.downloads == host.tickets and len(host.downloads) == 2
    print("PASS PNG preview and exact browser download with two fresh tickets")
    click(page, ("Back", "返回"))
    open_picker(page)
    with host.state.lock:
        host.state.control_lease = None
        host.state.control_epoch += 1
    wait_until(lambda: not page.evaluate(f"!!document.querySelector('{INPUT}')"),
               timeout=8, description="control loss dismisses file chooser")
    assert len(host.uploads) == 2
    print("PASS cancel, 415/retry, Unicode name, binary body + control headers, refresh, revocation")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"))
    parser.add_argument("--chrome")
    parser.add_argument("--artifacts-dir", type=pathlib.Path,
                        default=pathlib.Path("build/remote-web-media"))
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    with UploadHost(args.dist_dir) as mock, ChromeBrowser(chrome_path=args.chrome) as browser:
        tab = browser.new_page(isolated_context=True, viewport=(1200, 1100))
        try:
            with tempfile.TemporaryDirectory() as folder:
                run(mock, tab, pathlib.Path(folder))
        except Exception:
            tab.screenshot(report / "fail_media_upload.png")
            print("UI labels:", tab.dump_ax_labels(limit=20))
            raise
        finally:
            tab.close()
