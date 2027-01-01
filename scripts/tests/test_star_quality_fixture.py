#!/usr/bin/env python3
"""Exercise the strict-CSP star quality fixture over loopback, without Chrome."""
from __future__ import annotations

import http.client
from concurrent.futures import ThreadPoolExecutor
import json
import pathlib
import sys
import tempfile
import unittest
import urllib.parse

ROOT = pathlib.Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts" / "remote_web"))

from mock_host import CONTROL_HEADER, COOKIE_NAME, STRICT_CSP  # noqa: E402
from test_star_quality import (  # noqa: E402
    ARCHIVE, AUTOFOCUS, CAPABILITIES, FITS, FITS_REVISION, FOCUS_SCANS, GROUP, RUN, QualityHost,
)


class StarQualityFixtureTest(unittest.TestCase):
    def setUp(self):
        output = ROOT / "build" / "star-quality"
        output.mkdir(parents=True, exist_ok=True)
        temp = tempfile.TemporaryDirectory(dir=output)
        self.addCleanup(temp.cleanup)
        self.host = QualityHost(pathlib.Path(temp.name), CAPABILITIES).start()
        self.addCleanup(self.host.stop)
        self.host.jpeg_by_side = {side: f"fixture-{side}".encode() for side in (128, 256, 768, 960)}
        self.host.png_by_side = {side: f"tiles-{side}".encode() for side in (128, 192, 256, 768, 960)}
        state = self.host.state
        self.controller = state.open_session(state.control_token, "web")
        self.viewer = state.open_session(state.view_token, "web")
        code, claim = state.handle_control(self.controller, "claim", None, "fixture")
        self.assertEqual(code, 200)
        self.credential = claim["credential"]
        self.epoch = claim["control"]["epoch"]

    def request(self, path, *, viewer=False, body=None, status=200):
        session = self.viewer if viewer else self.controller
        headers = {"Cookie": f"{COOKIE_NAME}={session.session_id}", "Origin": self.host.base_url}
        if not viewer:
            headers[CONTROL_HEADER] = self.credential
        if body is not None:
            headers["Content-Type"] = "application/json"
        connection = http.client.HTTPConnection(self.host.host, self.host.port, timeout=3)
        try:
            connection.request("GET" if body is None else "POST", path,
                               None if body is None else json.dumps(body, ensure_ascii=False).encode("utf-8"), headers)
            response = connection.getresponse()
            data = response.read()
            self.assertEqual(response.status, status, data[:256])
            self.assertEqual(response.getheader("Content-Security-Policy"), STRICT_CSP)
            if response.getheader("Content-Type") in ("image/jpeg", "image/png"):
                self.assertEqual(response.getheader("Content-Type"),
                                 "image/png" if data.startswith(b"tiles-") else "image/jpeg")
                return data
            return json.loads(data)
        finally:
            connection.close()

    def inspect(self, action, *, viewer=False, status=200, **query):
        params = {"action": action, "epoch": self.epoch, **query}
        return self.request("/api/v1/inspection?" + urllib.parse.urlencode(params), viewer=viewer, status=status)

    def review(self, action, *, viewer=False, status=200, **fields):
        return self.request("/api/v1/inspection/review", viewer=viewer, status=status,
                            body={"action": action, "epoch": self.epoch, **fields})

    def test_private_metadata_and_opaque_ids(self):
        public = self.request("/api/v1/state", viewer=True)
        self.assertNotIn("history", public["sequence"])
        state = self.request("/api/v1/state")
        self.assertTrue(set(CAPABILITIES).issubset(state["protocol"]["capabilities"]))
        self.assertEqual(state["sequence"]["history"], dict(ARCHIVE, run=RUN))
        group = self.request("/api/v1/files")["files"][0]
        self.assertEqual(group["archive"], ARCHIVE)
        self.assertNotIn("relativePath", group)
        history = self.inspect("history", run=RUN, end=60)
        self.assertEqual(len(history["frames"]), 60)
        self.assertFalse(history["frames"][58]["available"])
        frame = history["frames"][35]
        self.assertEqual(frame["frameId"], "member-036")
        self.assertEqual(self.inspect("preview", run=GROUP, frame=frame["frameId"]), b"fixture-960")
        self.assertEqual(self.inspect("cover", run=GROUP), b"fixture-256")
        self.inspect("preview", run=RUN, frame="member-059", status=404)
        archived = self.inspect("history", run=GROUP, end=60)["frames"]
        self.assertEqual(archived[35]["name"], "M51-036.fits")
        self.assertEqual(archived[35]["filter"], "R")
        self.assertEqual(archived[0]["capturedTime"], "23:45:00")
        self.assertEqual(archived[-1]["capturedTime"], "00:14:30")
        self.inspect("history", run=RUN, end=60, viewer=True, status=403)
        self.inspect("history", run=RUN, end=60, epoch=self.epoch - 1, status=409)
        self.request(f"/api/v1/files/{GROUP}/preview?frame=0", status=404)
        self.request(f"/api/v1/files/{GROUP}/preview?frame=0", viewer=True, status=403)
        self.review("open", run=GROUP, viewer=True, status=403)
        self.review("open", run=GROUP, epoch=self.epoch - 1, status=409)
        self.assertFalse(self.host.review_events)

    def test_review_rejects_oversized_body_before_open(self):
        self.review("open", request="review-large", run=GROUP, padding="星" * (32 * 1024), status=400)
        self.assertIsNone(self.host.review_key)

    def test_cancel_may_precede_a_review_open(self):
        self.inspect("cancelOpen", request="review-early")
        self.review("open", request="review-early", run=GROUP, status=404)
        self.assertIsNone(self.host.review_key)
        self.assertIn("key", self.review("open", request="review-later", run=GROUP))

    def test_cancel_does_not_wait_for_the_read_slot_and_requires_its_own_epoch(self):
        self.host.live = self.host.hold_next_pin = True
        with ThreadPoolExecutor(max_workers=1) as pool:
            first = pool.submit(self.inspect, "pin", source="live", request="pin-1", status=404)
            try:
                self.assertTrue(self.host.pin_entered.wait(2))
                self.assertEqual(self.inspect("pin", source="live", status=409)["code"], "busy")
                self.assertEqual(self.inspect("cancelOpen", epoch=self.epoch - 1, request="pin-1",
                                              status=409)["code"], "control_lost")
                self.inspect("cancelOpen", request="pin-2")
                self.assertFalse(self.host.pin_cancelled.is_set())
                self.inspect("cancelOpen", request="pin-1")
                self.assertFalse(first.result(timeout=2)["ok"])
                self.assertTrue(self.inspect("pin", source="live", request="pin-3")["key"])
            finally:
                self.host.pin_cancelled.set()

    def test_visual_only_pin_and_linear_measurement(self):
        self.assertEqual(self.inspect("pin", source="live")["error"], "no_stream")
        self.host.live = True
        live = self.inspect("pin", source="live")
        self.assertFalse(live["canMeasure"])
        self.inspect("measure", key=live["key"], status=404)
        self.inspect("pin", source="saved", id=FITS, member=0, modified=8123, contentRevision="stale", status=404)
        frame = self.inspect("pin", source="saved", id=FITS, member=0, modified=8123, contentRevision=FITS_REVISION)
        self.assertIsNone(frame.get("summary"))
        key = frame["key"]
        layout = self.inspect("layout", key=key, block=256)
        self.assertEqual(len(layout["tiles"]), 9)
        self.assertEqual(self.inspect("atlas", key=key, block=256), b"tiles-768")
        self.assertEqual(self.inspect("measure", key=key)["distribution"]["hfr"]["values"][4], 1.75)
        self.assertEqual(self.inspect("measure", key=key, model="gaussian")["psf"]["validStars"], 18)
        self.inspect("release", key=key)
        self.inspect("overview", key=key, block=256, status=404)

    def test_pins_preserve_per_frame_measurements_and_unmeasured_status(self):
        sequence = self.inspect("pin", source="sequence", run=RUN, frame="member-036")
        expected = {"status": "valid", "hfr": 1.19, "validStars": 24, "coverage": 8}
        self.assertEqual(sequence["summary"], expected)
        self.inspect("release", key=sequence["key"])
        archive = self.inspect("pin", source="sequence", run=GROUP, frame="member-060")
        self.assertEqual(archive["summary"], dict(expected, hfr=2.60))
        self.inspect("release", key=archive["key"])
        review = self.review("open", run=GROUP)["key"]
        frame = self.inspect("pin", source="review", review=review, id="light-036")
        self.assertEqual(frame["summary"], expected)
        for number, summary in ((37, dict(expected, hfr=2.37)), (57, None),
                                (59, {"status": "few_stars", "validStars": 2})):
            frame = self.inspect("pin", source="review", review=review, id=f"light-{number:03d}", lock=frame["key"])
            self.assertEqual(frame["summary"], summary)
        self.assertFalse(self.host.calls("measure"))
        self.inspect("release", key=frame["key"])
        self.review("close", key=review)

    def test_focus_reports_require_current_control_and_explicit_selection(self):
        for viewer in (False, True):
            state = self.request("/api/v1/state", viewer=viewer)
            self.assertNotIn(FOCUS_SCANS[0]["id"], json.dumps(state))
            self.assertNotIn("regions", state["focuser"])
        self.assertFalse(self.host.requests)
        scans = self.inspect("focusList")["scans"]
        self.assertEqual(scans, list(FOCUS_SCANS))
        self.assertFalse(self.host.calls("focusReport"))
        valid, simulation = scans
        measured = self.inspect("focusReport", id=valid["id"])
        self.assertEqual(measured["scanId"], valid["id"])
        self.assertEqual(measured["direction"], "inward")
        self.assertEqual(measured["plane"]["unit"], "steps")
        self.assertEqual([r["index"] for r in measured["regions"]], [0, 2, 4, 6, 8])
        self.assertEqual(len(measured["regions"][0]["samples"]), 5)
        self.assertNotIn("signature", measured)
        self.assertNotIn("path", json.dumps(measured))
        simulated = self.inspect("focusReport", id=simulation["id"])
        self.assertTrue(simulated["simulated"])
        self.assertIsNone(simulated["plane"])
        self.assertFalse(simulated["regions"])
        self.inspect("focusReport", id="../scan-001", status=404)
        self.inspect("focusReport", id="unknown", status=404)
        self.inspect("focusList", viewer=True, status=403)
        self.inspect("focusReport", id=valid["id"], viewer=True, status=403)
        self.inspect("focusList", epoch=self.epoch - 1, status=409)
        status, _ = self.host.state.handle_control(self.controller, "release", self.credential, "fixture")
        self.assertEqual(status, 200)
        self.inspect("focusList", status=409)
        self.inspect("focusReport", id=valid["id"], status=409)
        self.assertFalse(self.host.state.snapshot_commands())

    def test_optional_region_recording_is_scoped_to_a_mock_autofocus_start(self):
        def start(command_id, **fields):
            return dict(type=AUTOFOCUS, commandId=command_id, exposureSeconds=2.0, stepSize=40,
                        offsetSteps=4, framesPerPosition=1, **fields)

        path = "/api/v1/command"
        self.assertTrue(self.request(path, body=start("ordinary-af"))["ok"])
        armed = start("recorded-af", recordField=True)
        self.assertTrue(self.request(path, body=armed)["ok"])
        calls = self.host.state.snapshot_commands()
        self.assertEqual([cmd.command_type for cmd in calls], [AUTOFOCUS, AUTOFOCUS])
        self.assertNotIn("recordField", calls[0].payload)
        self.assertIs(calls[1].payload["recordField"], True)
        self.assertFalse(self.host.requests)
        self.request(path, body=start("forbidden-af", recordField=True), viewer=True, status=403)
        self.request(path, body=start("malformed-af", recordField=1), status=400)
        self.host.state.extra_capabilities = tuple(c for c in CAPABILITIES if c != "inspection.focus")
        self.assertNotIn("inspection.focus", self.request("/api/v1/state")["protocol"]["capabilities"])
        self.inspect("focusList", status=404)
        self.inspect("focusReport", id=FOCUS_SCANS[0]["id"], status=404)
        self.request(path, body=start("legacy-unsupported", recordField=True), status=400)
        self.assertTrue(self.request(path, body=start("legacy-default"))["ok"])

    def test_review_selected_history_single_measurement_and_reordered_stops(self):
        selected = dict(revision=ARCHIVE["revision"], count=ARCHIVE["count"], number=57, frame="member-057")
        self.review("open", run=GROUP, history=dict(selected, frame="member-058"), status=400)
        self.review("open", run=GROUP, history=dict(selected, revision=-1), status=400)
        key = self.review("open", run=GROUP, history=selected)["key"]
        args = dict(key=key, query={"sort": "capture", "filters": {}, "descending": False, "keptOnly": False})
        initial = self.review("page", offset=0, **args)
        pin = self.inspect("pin", source="review", review=key, id="light-057")
        self.assertIsNone(pin["summary"])
        report = self.inspect("measure", key=pin["key"], model="gaussian")
        self.assertTrue(report["reviewUpdated"])
        self.assertNotIn("reviewUpdated", self.inspect("measure", key=pin["key"]))
        self.inspect("release", key=pin["key"])
        page = self.review("page", offset=0, anchor="light-057", **args)
        self.assertEqual((page["offset"], page["revision"], page["unmeasured"]), (0, initial["revision"] + 1, 1))
        self.assertEqual(page["frames"][56]["hfr"], report["hfr"])
        first = page["batchTicket"]
        self.review("stop", key=key, batch=first)
        self.review("begin", batchTicket=first, **args, status=400)
        lost = self.review("page", offset=0, **args)["batchTicket"]
        self.assertEqual(self.review("begin", batchTicket=lost, **args), {"batch": lost, "total": 1})
        current = self.review("page", offset=0, stopBatch=lost, **args)["batchTicket"]
        self.assertNotEqual(current, lost)
        self.review("begin", batchTicket=current, **args)
        self.review("stop", key=key, batch=lost)
        self.review("next", key=key, batch=lost, index=0, status=400)
        self.assertEqual(self.review("next", key=key, batch=current, index=0)["done"], 1)
        self.assertEqual(self.review("page", offset=0, **args)["unmeasured"], 0)

    def test_viewer_holds_order_across_pages_until_anchor_resolves_in_new_order(self):
        self.host.review_ids.update(f"light-{n:03d}" for n in range(61, 126))
        key = self.review("open", run=GROUP)["key"]
        args = dict(key=key, query=dict(sort="hfr", filters={}, descending=False, keptOnly=False))
        before = self.review("page", offset=0, anchor="light-057", **args)
        self.assertEqual((before["offset"], len(before["frames"])), (96, 29))
        pin = self.inspect("pin", source="review", review=key, id="light-057")
        self.assertTrue(self.inspect("measure", key=pin["key"])["reviewUpdated"])
        self.inspect("release", key=pin["key"])
        held = self.review("page", offset=96, viewing=before["revision"], **args)
        self.assertEqual(held["revision"], before["revision"])
        self.assertEqual([r["id"] for r in held["frames"]], [r["id"] for r in before["frames"]])
        self.assertEqual(next(r for r in held["frames"] if r["number"] == 57)["hfr"], 2.57)
        after = self.review("page", offset=96, anchor="light-057", **args)
        self.assertEqual((after["offset"], after["revision"]), (0, before["revision"] + 1))
        self.assertIn("light-057", [r["id"] for r in after["frames"]])

    def test_review_session_revision_and_handoff(self):
        key = self.review("open", run=GROUP)["key"]
        query = {"sort": "capture", "filters": {}, "descending": False, "keptOnly": False}
        before = self.review("page", key=key, query=query, offset=0)
        self.assertEqual((before["kept"], before["unmeasured"]), (60, 2))
        batch = self.review("begin", key=key, query=query)
        for i in range(batch["total"]):
            step = self.review("next", key=key, batch=batch["batch"], index=i)
            self.assertEqual(step["done"], i + 1)
        self.review("stop", key=key, batch=batch["batch"])
        self.assertEqual(before["options"]["filter"], ["L", "R"])
        filtered = self.review("page", key=key, query=dict(query, filters={"filter": "R"}), offset=0)
        self.assertEqual([frame["number"] for frame in filtered["frames"]], [35, 36, 37])
        fid = filtered["frames"][1]["id"]
        self.assertEqual(self.inspect("reviewThumb", group=key, id=fid), b"tiles-192")
        self.review("mark", key=key, id=fid, excluded=True)
        after = self.review("page", key=key, query=dict(query, keptOnly=True), offset=0)
        self.assertEqual((after["total"], after["excluded"], after["seconds"]), (59, 1, 1770))
        self.assertNotIn(fid, [frame["id"] for frame in after["frames"]])
        for revision in (before["revision"], after["revision"]):
            self.assertEqual(self.review("submit", key=key, query=query, revision=revision,
                                         replace=False)["status"], "stale")
        submit = dict(key=key, query=dict(query, keptOnly=True), revision=after["revision"])
        first = self.review("submit", **submit, replace=False)
        self.assertEqual(first["status"], "conflict")
        with self.host.review_slot:
            self.assertEqual(self.review("submit", **submit, replace=False, status=409)["code"], "busy")
            self.review("cancelReplacement", key=key, proposal=first["proposal"])
        self.assertFalse(self.host.conflict)
        second = self.review("submit", **submit, replace=False)["proposal"]
        self.review("cancelReplacement", key=key, proposal=first["proposal"])
        self.assertEqual(self.review("submit", **submit, replace=True, proposal=first["proposal"])["status"], "stale")
        self.assertFalse(self.host.prepared)
        self.assertEqual(self.review("submit", **submit, replace=True, proposal=second)["status"], "ready")
        self.assertEqual(len(self.host.prepared), 59)
        self.assertNotIn(fid, self.host.prepared)
        self.assertFalse(self.host.state.snapshot_commands())
        self.review("close", key=key)
        self.inspect("reviewThumb", group=key, id=fid, status=404)


if __name__ == "__main__":
    unittest.main()
