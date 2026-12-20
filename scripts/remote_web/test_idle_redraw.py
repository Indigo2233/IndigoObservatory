"""Verify an idle telemetry page stays static and the live preview keeps drawing.

Run with python -B after wasmJsBrowserDistribution. This counts Skiko draw calls,
not vsyncs, frames or Compose recompositions. Capture is the positive control.
"""
from __future__ import annotations
import base64
import json
import time
from cdp_client import ChromeBrowser
from test_capture_panel import CameraHost, CameraState, ROOT
from test_mount_manual_move import (LABELS_CLAIM, LABELS_RELEASE, _assert_no_browser_errors,
                                   _navigate_to_mount_manual_card)

PROBE = """(() => {
    // Instrument the test tab only, before Skiko caches the GL methods.
    window.draws = 0;
    for (const gl of [window.WebGLRenderingContext, window.WebGL2RenderingContext]) {
        if (!gl) continue;
        for (const key of ['drawArrays','drawElements','drawArraysInstanced','drawElementsInstanced']) {
            const original = gl.prototype[key];
            if (!original) continue;
            gl.prototype[key] = function(...args) {
                if (this.canvas.isConnected) window.draws++;
                return original.apply(this, args);
            };
        }
    }
})();"""

class IdleCameraState(CameraState):
    last_mount_read = int(time.time() * 1000)

    # Android publishes the last successful mount clock read, not a ticking clock.
    # Keep serverTime, lease expiry, polling, frame IDs and actual JPEG downloads live.
    def build_state_json(self, *args, **kwargs):
        state = super().build_state_json(*args, **kwargs)
        if 'timeEpochMillis' in state.get('mount', {}):
            state['mount']['timeEpochMillis'] = self.last_mount_read
        return state

def main():
    with CameraHost(ROOT / "remote-shared/build/dist/wasmJs/productionExecutable") as host, ChromeBrowser(
            chrome_path=None, headless=True, viewport=(1400, 1100)) as browser:
        host.state = IdleCameraState(control_token=host.state.control_token, view_token=host.state.view_token)
        page = browser.new_page(isolated_context=True)
        host.jpeg = base64.b64decode(page.evaluate("""(() => {
            const c = document.createElement('canvas');
            c.width = 320; c.height = 180;
            c.getContext('2d').fillRect(0,0,320,180);
            return c.toDataURL('image/jpeg').split(',')[1];
        })()"""))
        def sample(name, *, expect_preview_jpeg):
            time.sleep(1.8)
            before = host.state.state_poll_count(role='control')
            page.evaluate("performance.clearResourceTimings();window.draws=0")
            time.sleep(6)
            result = page.evaluate("""({draws: window.draws, jpeg: performance.getEntriesByType('resource')
                .filter(x=>x.name.includes('/frame/main.jpg')).length})""")
            result.update(page=name, polls=host.state.state_poll_count(role='control') - before)
            print(json.dumps(result), flush=True)
            if result["polls"] < 5:
                raise AssertionError(f"Insufficient state polling on {name}: {result}")
            if expect_preview_jpeg:
                if result["jpeg"] < 5:
                    raise AssertionError(f"Insufficient live preview JPEG activity on {name}: {result}")
            elif result["jpeg"] != 0:
                raise AssertionError(f"Idle telemetry page requested remote JPEG frames: {result}")
            return result
        try:
            page.send("Page.addScriptToEvaluateOnNewDocument", {"source":PROBE})
            page.navigate(host.control_url)
            btn = page.wait_for_target(LABELS_CLAIM, timeout=30)
            page.click(btn.x,btn.y)
            page.wait_for_target(LABELS_RELEASE)
            _navigate_to_mount_manual_card(page)
            idle = sample('mount', expect_preview_jpeg=False)
            btn = page.wait_for_target(['拍摄','Capture'], timeout=15, exact=True)
            page.click(btn.x,btn.y)
            capture = sample('capture', expect_preview_jpeg=True)
            _assert_no_browser_errors(page, 'preview isolation')
            if not capture["draws"]:
                raise AssertionError("Live preview made no detectable WebGL draws")
            if idle["draws"]:
                raise AssertionError("Idle mount page repainted during unrelated JPEG refreshes")
        finally:
            page.close()


if __name__ == "__main__":
    main()
