"""Exercise Web media playback, frame stepping, revocation and Back navigation.

The mock Host renders preview frames for SER, MP4, FITS and JPEG items through
GET /api/v1/files/<id>/preview?frame=N, returning a JPEG plus X-Indigo-Frame-Count.
Requires the ``files.preview`` protocol capability and an active control credential.

Build the production distribution first, then run from the repository root:
python -B scripts/remote_web/test_media_frames.py
"""
from __future__ import annotations

import argparse
import base64
import pathlib
import re
import tempfile
import time
import urllib.parse

import mock_host
from cdp_client import ChromeBrowser
from mock_host import CONTROL_HEADER, MockRemoteHost, validate_production_dist
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until

# The mock Host advertises the preview capability this scenario exercises.
if "files.preview" not in mock_host.ALL_CAPABILITIES:
    mock_host.ALL_CAPABILITIES.append("files.preview")

PREVIEW_PATH = re.compile(r"^/api/v1/files/([^/]+)/preview$")
ITEMS = [
    {"id": "ser-01", "name": "M42_lightning.ser", "kind": "SER", "scope": "recordings", "size": 4096},
    {"id": "mp4-01", "name": "Jupiter.mp4", "kind": "MP4", "scope": "recordings", "size": 4096},
    {"id": "fit-01", "name": "NGC7000.fits", "kind": "FITS", "scope": "captures", "size": 8192,
     "contentRevision": "r2-" + "A" * 43},
    {"id": "jpg-01", "name": "Andromeda.jpg", "kind": "JPG", "scope": "captures", "size": 2048},
]
FRAME_COUNTS = {"ser-01": 100, "mp4-01": 20, "fit-01": 1, "jpg-01": 1}
MEDIA_TAB = ("Media", "影像")
PLAY = ("Play", "播放")
PAUSE = ("Pause", "暂停")
NEXT_FRAME = ("Next frame", "下一帧")
PREV_FRAME = ("Prev frame", "上一帧")
BACK = ("Back", "返回")
READ_ONLY = ("Read only", "只读")


class FramesHost(MockRemoteHost):
    def __init__(self, dist):
        self.jpeg = b""
        self.preview_requests = []
        super().__init__(dist)

    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                path = urllib.parse.urlsplit(self.path).path
                if status == 200 and path == "/api/v1/files":
                    obj = dict(
                        obj,
                        total=len(ITEMS),
                        offset=0,
                        limit=100,
                        files=[dict(item) for item in ITEMS],
                    )
                super()._send_json(status, obj, **kwargs)

            def do_GET(self):
                parsed = urllib.parse.urlsplit(self.path)
                match = PREVIEW_PATH.match(parsed.path)
                if match is None:
                    return super().do_GET()
                file_id = match.group(1)
                grant = host.state.touch_session(self._session_id())
                if grant is None:
                    return self._send_json(401, {"ok": False, "message": "unauthorized"})
                if grant.role != "control":
                    return self._send_json(403, {"ok": False, "message": "control session required"})
                if not host.state.observe_control(grant, self.headers.get(CONTROL_HEADER))["isController"]:
                    return self._send_json(409, {"ok": False, "message": "claim control first"})
                query = urllib.parse.parse_qs(parsed.query)
                expected = next((item.get("contentRevision") for item in ITEMS if item["id"] == file_id), None)
                if query.get("revision") != ([expected] if expected else None):
                    return self._send_json(404, {"ok": False, "message": "wrong file revision"})
                raw = (query.get("frame") or [None])[0]
                try:
                    frame = int(raw) if raw is not None else -1
                except ValueError:
                    frame = -1
                count = FRAME_COUNTS.get(file_id)
                if count is None or frame < 0 or frame >= count:
                    return self._send_json(404, {"ok": False, "message": "frame unavailable"})
                host.preview_requests.append((file_id, frame, time.monotonic()))
                self._send_bytes(
                    200,
                    "image/jpeg",
                    host.jpeg,
                    extra_headers={"X-Indigo-Frame-Count": str(count)},
                    no_store=True,
                )

        return Handler


def click(page, labels, *, exact=True, timeout=20):
    target = page.wait_for_target(labels, exact=exact, timeout=timeout, scroll_into_view=True)
    page.click(target.x, target.y)
    return target


def requests_for(host, file_id):
    return [(frame, at) for fid, frame, at in list(host.preview_requests) if fid == file_id]


def wait_for_frame(host, file_id, frame=None, *, after=0, timeout=10, description=""):
    def ready():
        entries = requests_for(host, file_id)
        if len(entries) <= after:
            return None
        if frame is None:
            return entries[after:]
        update = entries[after:]
        return [entry for entry in update if entry[0] == frame] or None

    return wait_until(
        ready,
        timeout=timeout,
        description=description or f"{file_id} preview frame {frame}",
    )


def wait_counter(page, frame, count, *, timeout=8):
    text = f"{frame + 1} / {count}"
    return wait_until(
        lambda: page.find_target((text,), exact=False) is not None,
        timeout=timeout,
        description=f"frame counter {text}",
    )


def assert_quiet(host, file_id, *, duration=0.6):
    before = len(requests_for(host, file_id))
    time.sleep(duration)
    after = len(requests_for(host, file_id))
    assert after == before, f"{file_id} kept requesting frames: {after - before} extra"


def displayed_frame(page, count):
    """Read the frame index shown by the shared player counters, or None."""
    page.ensure_accessibility()
    pattern = re.compile(r"^\s*(\d+)\s*/\s*" + str(count) + r"\s*$")
    for label in page.dump_ax_labels(limit=160):
        name = label.split(":", 1)[-1]
        match = pattern.match(name)
        if match:
            return int(match.group(1)) - 1
    return None


def wait_displayed_at_least(page, count, minimum, *, timeout=8):
    deadline = time.monotonic() + timeout
    value = None
    while time.monotonic() < deadline:
        value = displayed_frame(page, count)
        if value is not None and value >= minimum:
            return value
        time.sleep(0.08)
    raise AssertionError(f"displayed frame did not reach {minimum} (last={value})")


def press_and_hold(page, labels, hold_seconds):
    """Press a transport button, keep it held for hold_seconds, then release."""
    target = page.wait_for_target(labels, exact=True, timeout=8)
    page.mouse_move(target.x, target.y)
    page.mouse_down(target.x, target.y)
    try:
        time.sleep(hold_seconds)
    finally:
        page.mouse_up(target.x, target.y)


def slider_geometry(page, frame_count):
    """Derive the full-width frame slider from its transport row.

    Compose Web exposes no slider accessibility role here. The 36 dp Rewind
    button is flush with the row start, and the end-aligned frame counter is
    flush with the row end, so both bound the slider directly above them.
    """
    play = page.find_target(PLAY, exact=True)
    if play is None:
        raise AssertionError("Play control missing before slider drag")
    rewind = page.find_target(("快退", "Rewind"), exact=True)
    counter = page.find_target((f"1 / {frame_count}",), exact=True)
    left = (rewind.x - 18.0) if rewind is not None else (play.x - 98.0)
    right = (counter.left + counter.width) if counter is not None else (float(page.viewport[0]) - 22.0)
    # A 32 dp slider sits above the 44 dp transport row with 4 dp panel padding.
    y = play.y - 38.0
    return left, right, y


def drag_slider(page, frame_count, fraction):
    left, right, y = slider_geometry(page, frame_count)
    # Material's slider keeps the thumb center 10 dp inside each track end.
    track_left = left + 10.0
    track_width = max(1.0, right - left - 20.0)
    start_x = track_left
    target_x = track_left + track_width * max(0.0, min(1.0, fraction))
    page.mouse_move(start_x, y)
    page.mouse_down(start_x, y)
    try:
        for step in range(1, 9):
            page.mouse_move(start_x + (target_x - start_x) * step / 8.0, y, buttons=1)
            time.sleep(0.03)
    finally:
        page.mouse_up(target_x, y)


def assert_sequential(frames, *, start, label):
    assert frames, f"{label}: no frames requested"
    assert frames[0] == start, f"{label}: expected frame {start}, got {frames[0]}"
    for previous, current in zip(frames, frames[1:]):
        assert current == previous + 1, f"{label}: frame jump {previous} -> {current} in {frames}"


def exercise_ser(host, page, work):
    name = "M42_lightning.ser"
    count = FRAME_COUNTS["ser-01"]
    click(page, (name,), exact=True, timeout=15)
    wait_for_frame(host, "ser-01", 0, timeout=10, description="SER initial preview frame")
    wait_counter(page, 0, count)
    play = page.wait_for_target(PLAY, exact=True, timeout=8)
    assert not play.disabled, "Play should be enabled for multi-frame SER"
    page.wait_for_target(NEXT_FRAME, exact=True, timeout=5)
    page.screenshot(work / "media_frames_ser.png")

    # Step one frame forward, then back, through the shared transport.
    before = len(requests_for(host, "ser-01"))
    click(page, NEXT_FRAME, exact=True)
    wait_for_frame(host, "ser-01", 1, after=before, timeout=8, description="next frame")
    wait_counter(page, 1, count)
    before = len(requests_for(host, "ser-01"))
    click(page, PREV_FRAME, exact=True)
    wait_for_frame(host, "ser-01", 0, after=before, timeout=8, description="previous frame")
    wait_counter(page, 0, count)
    assert [f for f, _ in requests_for(host, "ser-01")][-2:] == [1, 0]

    # Drag the slider to about 40% and accept the rounded frame from the shared player.
    before = len(requests_for(host, "ser-01"))
    drag_slider(page, count, 0.4)
    seeked_entry = wait_until(
        lambda: next(
            (entry for entry in requests_for(host, "ser-01")[before:] if 32 <= entry[0] <= 48),
            None,
        ),
        timeout=8,
        description="slider seek frame",
    )
    seeked = seeked_entry[0]
    wait_counter(page, seeked, count)
    print(f"[PASS] SER slider seek requested frame {seeked}")

    # Play from the seeked frame, observe pacing, then pause and confirm requests stop.
    before = len(requests_for(host, "ser-01"))
    click(page, PLAY, exact=True)
    page.wait_for_target(PAUSE, exact=True, timeout=6)
    wait_until(
        lambda: len(requests_for(host, "ser-01")) >= before + 3,
        timeout=8,
        description="SER playback requests",
    )
    pause = page.find_target(PAUSE, exact=True)
    if pause is not None:
        page.click(pause.x, pause.y)
    page.wait_for_target(PLAY, exact=True, timeout=6)
    time.sleep(0.25)
    assert_quiet(host, "ser-01", duration=0.6)
    paused_at = len(requests_for(host, "ser-01"))
    paused_frames = [f for f, _ in requests_for(host, "ser-01")[before:paused_at]]
    assert_sequential(paused_frames, start=seeked + 1, label="SER playback")
    print(f"[PASS] SER playback advanced sequentially {paused_frames[0]}..{paused_frames[-1]} and paused")

    # Resume and let one playback pass stop at the last frame.
    resume_before = len(requests_for(host, "ser-01"))
    click(page, PLAY, exact=True)
    page.wait_for_target(PAUSE, exact=True, timeout=6)
    page.wait_for_target(PLAY, exact=True, timeout=25)
    wait_counter(page, count - 1, count, timeout=10)
    time.sleep(0.2)
    resumed = [f for f, _ in requests_for(host, "ser-01")[resume_before:]]
    assert_sequential(resumed, start=paused_frames[-1] + 1, label="SER resumed playback")
    assert resumed[-1] == count - 1, f"expected final frame {count - 1}, got {resumed[-1]}"
    assert_quiet(host, "ser-01", duration=0.5)
    print(f"[PASS] SER playback resumed to the final frame {count - 1} and stopped")

    # Consecutive same-direction steps must advance from the latest frame index.
    step_before = len(requests_for(host, "ser-01"))
    cursor = step_before
    expected_prev = list(range(count - 2, count - 7, -1))
    for target in expected_prev:
        click(page, PREV_FRAME, exact=True)
        wait_for_frame(host, "ser-01", target, after=cursor, timeout=8,
                       description=f"consecutive prev frame {target}")
        cursor = len(requests_for(host, "ser-01"))
        wait_counter(page, target, count)
    time.sleep(0.15)
    consecutive_prev = [f for f, _ in requests_for(host, "ser-01")[step_before:]]
    assert consecutive_prev == expected_prev, \
        f"consecutive Prev expected {expected_prev}, got {consecutive_prev}"
    assert_quiet(host, "ser-01", duration=0.3)

    next_before = len(requests_for(host, "ser-01"))
    cursor = next_before
    expected_next = list(range(expected_prev[-1] + 1, expected_prev[-1] + 4))
    for target in expected_next:
        click(page, NEXT_FRAME, exact=True)
        wait_for_frame(host, "ser-01", target, after=cursor, timeout=8,
                       description=f"consecutive next frame {target}")
        cursor = len(requests_for(host, "ser-01"))
        wait_counter(page, target, count)
    time.sleep(0.15)
    consecutive_next = [f for f, _ in requests_for(host, "ser-01")[next_before:]]
    assert consecutive_next == expected_next, \
        f"consecutive Next expected {expected_next}, got {consecutive_next}"
    print(f"[PASS] SER consecutive stepping advanced {consecutive_prev} then {consecutive_next}")

    # Long press Previous: repeat advances backward every tick and stops on release.
    hold_start_frame = displayed_frame(page, count)
    assert hold_start_frame == consecutive_next[-1], \
        f"frame before hold Prev was {hold_start_frame}, expected {consecutive_next[-1]}"
    hold_before = len(requests_for(host, "ser-01"))
    press_and_hold(page, PREV_FRAME, 1.0)
    time.sleep(0.4)
    held_prev = [f for f, _ in requests_for(host, "ser-01")[hold_before:]]
    assert held_prev, "long press Prev requested no frames"
    assert held_prev[0] == hold_start_frame - 1, \
        f"long press Prev first frame {held_prev[0]}, expected {hold_start_frame - 1}"
    assert all(later <= earlier for earlier, later in zip(held_prev, held_prev[1:])), \
        f"long press Prev did not step backward: {held_prev}"
    unique_prev = list(dict.fromkeys(held_prev))
    assert unique_prev == list(range(unique_prev[0], unique_prev[0] - len(unique_prev), -1)), \
        f"long press Prev skipped frames: {held_prev}"
    assert len(unique_prev) >= 4, f"long press Prev repeated too few frames: {held_prev}"
    assert held_prev[-1] <= hold_start_frame - 4, \
        f"long press Prev stopped too early: {held_prev}"
    prev_hold_end = wait_displayed_at_least(page, count, held_prev[-1])
    assert held_prev[-1] <= prev_hold_end <= held_prev[-1] + 2, \
        f"displayed frame after hold Prev {prev_hold_end}, last request {held_prev[-1]}"
    assert_quiet(host, "ser-01", duration=0.6)
    print(f"[PASS] SER long-press Prev stepped frames {held_prev[0]}..{held_prev[-1]} and stopped on release")

    # Long press Next: repeat advances forward every tick and stops on release.
    hold_before = len(requests_for(host, "ser-01"))
    press_and_hold(page, NEXT_FRAME, 0.9)
    time.sleep(0.4)
    held_next = [f for f, _ in requests_for(host, "ser-01")[hold_before:]]
    assert held_next, "long press Next requested no frames"
    assert held_next[0] == prev_hold_end + 1, \
        f"long press Next first frame {held_next[0]}, expected {prev_hold_end + 1}"
    assert all(later >= earlier for earlier, later in zip(held_next, held_next[1:])), \
        f"long press Next did not step forward: {held_next}"
    unique_next = list(dict.fromkeys(held_next))
    assert unique_next == list(range(unique_next[0], unique_next[0] + len(unique_next))), \
        f"long press Next skipped frames: {held_next}"
    assert len(unique_next) >= 4, f"long press Next repeated too few frames: {held_next}"
    assert held_next[-1] >= prev_hold_end + 4, f"long press Next stopped too early: {held_next}"
    next_hold_end = wait_displayed_at_least(page, count, held_next[-1])
    assert held_next[-1] <= next_hold_end <= held_next[-1] + 2, \
        f"displayed frame after hold Next {next_hold_end}, last request {held_next[-1]}"
    assert_quiet(host, "ser-01", duration=0.6)
    print(f"[PASS] SER long-press Next stepped frames {held_next[0]}..{held_next[-1]} and stopped on release")

    # Back returns to the media list and stops preview requests.
    click(page, BACK, exact=True)
    page.wait_for_target(("Jupiter.mp4",), exact=True, timeout=10)
    assert_quiet(host, "ser-01", duration=0.5)
    print("[PASS] Back returns from SER detail to the media list")


def exercise_mp4(host, page):
    count = FRAME_COUNTS["mp4-01"]
    click(page, ("Jupiter.mp4",), exact=True, timeout=10)
    wait_for_frame(host, "mp4-01", 0, timeout=10, description="MP4 initial preview frame")
    wait_counter(page, 0, count)
    before = len(requests_for(host, "mp4-01"))
    click(page, PLAY, exact=True)
    page.wait_for_target(PAUSE, exact=True, timeout=6)
    wait_until(
        lambda: len(requests_for(host, "mp4-01")) >= before + 4,
        timeout=8,
        description="MP4 playback requests",
    )
    pause = page.find_target(PAUSE, exact=True)
    assert pause is not None, "MP4 playback should still be running before pause"
    page.click(pause.x, pause.y)
    page.wait_for_target(PLAY, exact=True, timeout=6)
    time.sleep(0.25)
    assert_quiet(host, "mp4-01", duration=0.6)
    played = requests_for(host, "mp4-01")[before:]
    assert_sequential([f for f, _ in played], start=1, label="MP4 playback")
    assert played[-1][0] < count - 1, f"MP4 playback did not pause early: {played[-1][0]}"
    # MP4 preview frames are paced every 100 ms by the shared player.
    intervals = [later[1] - earlier[1] for earlier, later in zip(played, played[1:])]
    assert intervals and min(intervals) >= 0.075, f"MP4 frames arrived too fast: {intervals}"
    print(f"[PASS] MP4 playback requested frames {[f for f, _ in played]} at ~100 ms pacing")
    click(page, BACK, exact=True)
    page.wait_for_target(("M42_lightning.ser",), exact=True, timeout=10)
    assert_quiet(host, "mp4-01", duration=0.4)


def exercise_fits(host, page):
    click(page, ("NGC7000.fits",), exact=True, timeout=10)
    wait_for_frame(host, "fit-01", 0, timeout=10, description="FITS preview frame")
    time.sleep(0.5)
    assert len(requests_for(host, "fit-01")) == 1, "FITS preview must request a single frame"
    assert page.find_target(PLAY, exact=True) is None, "single-frame FITS must not show Play"
    assert page.find_target(NEXT_FRAME, exact=True) is None, "single-frame FITS must not show frame stepping"
    assert page.find_target(("1 / 1",), exact=False) is None, "single-frame FITS must not show a frame counter"
    print("[PASS] FITS still preview loads one frame without transport controls")
    click(page, BACK, exact=True)
    page.wait_for_target(("Andromeda.jpg",), exact=True, timeout=10)


def exercise_revocation(host, page, work):
    before = len(requests_for(host, "ser-01"))
    click(page, ("M42_lightning.ser",), exact=True, timeout=10)
    wait_for_frame(host, "ser-01", 0, after=before, timeout=10, description="SER reopen preview")
    wait_counter(page, 0, FRAME_COUNTS["ser-01"])
    click(page, PLAY, exact=True)
    page.wait_for_target(PAUSE, exact=True, timeout=6)
    wait_until(
        lambda: len(requests_for(host, "ser-01")) >= before + 2,
        timeout=8,
        description="SER playback before revocation",
    )
    with host.state.lock:
        host.state.control_lease = None
        host.state.control_epoch += 1
    wait_until(
        lambda: page.find_target(PLAY, exact=True) is None and page.find_target(PAUSE, exact=True) is None,
        timeout=8,
        description="player closes after control loss",
    )
    time.sleep(0.25)
    frozen = len(requests_for(host, "ser-01"))
    time.sleep(0.75)
    assert len(requests_for(host, "ser-01")) == frozen, "preview kept requesting frames after revocation"
    page.screenshot(work / "media_frames_revoked.png")
    # The revoked viewer keeps navigation usable, but Host files stay hidden.
    click(page, MEDIA_TAB, exact=True, timeout=10)
    page.wait_for_target(READ_ONLY, exact=False, timeout=10)
    time.sleep(0.5)
    assert page.find_target(("M42_lightning.ser",), exact=True) is None, "revoked viewer still saw file names"
    assert len(requests_for(host, "ser-01")) == frozen, "revoked viewer requested another preview frame"
    print("[PASS] control revocation stops playback, closes the player and hides files")


def run(host, page, work):
    # Generate a real baseline JPEG that the same browser and Skia decoder accept.
    host.jpeg = base64.b64decode(
        page.evaluate(
            """(() => {
                const c = document.createElement('canvas');
                c.width = 64; c.height = 48;
                const g = c.getContext('2d');
                g.fillStyle = '#18304a'; g.fillRect(0, 0, 64, 48);
                g.fillStyle = '#e8c98a'; g.fillRect(20, 12, 24, 24);
                return c.toDataURL('image/jpeg', 0.9).split(',')[1];
            })()"""
        )
    )
    page.navigate(host.control_url, wait_load_s=30)
    click(page, LABELS_CLAIM, exact=False, timeout=25)
    page.wait_for_target(LABELS_RELEASE, exact=False, timeout=10)
    click(page, MEDIA_TAB, exact=True, timeout=10)
    page.wait_for_target(("M42_lightning.ser",), exact=True, timeout=12)

    exercise_ser(host, page, work)
    exercise_mp4(host, page)
    exercise_fits(host, page)
    exercise_revocation(host, page, work)
    assert all(frame >= 0 for _, frame, _ in host.preview_requests)
    print("[PASS] media frames: playback, frame stepping, slider, MP4 pacing, FITS still, revocation and Back")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        default=pathlib.Path("remote-shared/build/dist/wasmJs/productionExecutable"),
    )
    parser.add_argument("--chrome")
    parser.add_argument(
        "--artifacts-dir",
        type=pathlib.Path,
        default=pathlib.Path("build/remote-web-media"),
    )
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    report = args.artifacts_dir.resolve()
    report.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(report)
    with FramesHost(args.dist_dir) as mock, ChromeBrowser(chrome_path=args.chrome) as browser:
        tab = browser.new_page(isolated_context=True, viewport=(1200, 1100))
        try:
            with tempfile.TemporaryDirectory() as folder:
                run(mock, tab, pathlib.Path(folder))
        except Exception:
            tab.screenshot(report / "fail_media_frames.png")
            print("Requests:", mock.preview_requests[-20:])
            print("UI labels:", tab.dump_ax_labels(limit=40))
            raise
        finally:
            tab.close()
