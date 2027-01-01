#!/usr/bin/env python3
"""Exercise private sequence history and original-frame inspection under production Wasm CSP.

Run python -B scripts/remote_web/test_star_quality.py after building the distribution.
The browser receives JPEG previews, lossless PNG tiles and host summaries, never filesystem paths.
"""
from __future__ import annotations

import argparse
import base64
import json
import pathlib
import threading
import time
import urllib.parse
from unittest.mock import patch

import mock_host
from cdp_client import ChromeBrowser
from mock_host import CONTROL_HEADER, validate_production_dist
from test_capture_panel import CameraHost, CameraState, _claim_control
from test_mount_manual_move import (
    LABELS_CLAIM,
    LABELS_EQUIPMENT_TAB,
    _assert_public_projection_clean,
    _assert_no_browser_errors,
    _assert_strict_csp_on_responses,
    wait_until,
)
from test_sequence_stack import READ_ONLY_COMMANDS

ROOT = pathlib.Path(__file__).resolve().parents[2]
CAPABILITIES = ("sequence.history", "files.preview", "inspection.stars", "inspection.review", "inspection.focus",
                "inspection.cancelOpen")
AUTOFOCUS = "focuser.autofocus.start"
FOCUS_SCANS = (
    {"id": "scan-001", "label": "2026-11-03 21:40:52", "filter": "L"},
    {"id": "scan-002", "label": "2026-11-01 20:17:26", "filter": "R", "reason": "simulated"},
)
FOCUS_RECORD = ("Record regions", "记录分区")
FOCUS_REPORT = ("Field review", "焦面复核")
FOCUS_START = ("Start autofocus", "开始自动对焦")
FOCUS_CONFIRM = ("Record regional measurements?", "记录分区测量？")
FOCUS_PLANE = ("Focus differences · steps", "焦位差 · 步")
FOCUS_SIMULATED = ("Simulated scan. No measured focus positions.", "模拟扫描，无实测焦位")
RUN = "active-run"
GROUP = "sg-" + "a" * 32
FITS = "f-" + "1" * 24
FITS_REVISION = "r2-" + "B" * 43
JPEG = "f-" + "2" * 24
ARCHIVE = {"run": GROUP, "count": 60, "revision": 912}
ITEMS = [
    {"id": GROUP, "name": "M51 session", "scope": "sequence-group", "kind": "SEQUENCE",
     "size": 0, "modifiedMs": 3912, "archive": ARCHIVE},
    {"id": FITS, "name": "M31.fits", "scope": "captures", "kind": "FITS", "size": 12288, "modifiedMs": 8123,
     "contentRevision": FITS_REVISION},
    {"id": JPEG, "name": "Display.jpg", "scope": "captures", "kind": "JPG", "size": 1024, "modifiedMs": 8130},
]
QUALITY = ("Image quality", "画质检查")
BACK = ("Back", "返回")
MEDIA = ("Media", "影像")
CAPTURE = ("Capture", "拍摄")
PREVIEW_TOOLS = ("Preview tools", "预览工具")
REGIONS = ("Regions", "分区")
MORE = ("Analysis options", "分析选项")
HISTORY = ("View capture history, 60 frames", "查看拍摄历史，共 60 张", "60/60 ›", "60 ›")


def frame_hfr(number):
    return 1.19 if number == 36 else 2 + number / 100


def history_row(number, run=RUN):
    archived = run == GROUP
    missing = archived and number in (57, 58)
    few = number == 59
    seconds = (23 * 3600 + 45 * 60 + (number - 1) * 30) % 86400
    return {
        "frameId": f"member-{number:03d}",
        "name": f"M51-{number:03d}.fits" if archived else f"science-{number:03d}.fits",
        "filter": "R" if number in (35, 36, 37) else "L",
        "capturedTime": time.strftime("%H:%M:%S", time.gmtime(seconds)), "exposureSeconds": 30.0,
        "hfr": None if missing or few else frame_hfr(number), "starCount": None if missing else 2 if few else 24,
        "measurement": "unmeasured" if missing else "few" if few else "valid", "measurementVersion": 1,
        "imageType": "LIGHT", "available": archived or not few, "target": "M51", "focusSegment": 1,
    }


def saved_summary(number):
    if number == 59:
        return {"status": "few_stars", "validStars": 2}
    return {"status": "valid", "hfr": frame_hfr(number), "validStars": 24, "coverage": 8}


def mock_layout(query):
    block = int(query["block"])
    assert block in (128, 256, 512)
    block = min(block, 320)

    def rect(index, left, top, side):
        return {"index": index, "displayIndex": index, "left": left, "top": top, "width": side, "height": side}

    starts = (0, (960 - block) // 2, 960 - block)
    left = min(max(int(query.get("x", 480)) - block // 2, 0), 960 - block)
    top = min(max(int(query.get("y", 480)) - block // 2, 0), 960 - block)
    return {
        "blockSize": block,
        "tiles": [rect(i, starts[i % 3], starts[i // 3], block) for i in range(9)],
        "regions": [rect(i, i % 3 * 320, i // 3 * 320, 320) for i in range(9)],
        "window": rect(0, left, top, block),
    }


def mock_report(model=None):
    values = [1.31, 1.42, 1.53, 1.64, 1.75, 1.86, 1.97, 2.08, None]
    report = {
        "status": "valid", "detected": 31, "sampled": 28, "validStars": 24, "coverage": 8,
        "hfr": 2.17, "hfrMad": 0.11, "fwhm": 4.28, "fwhmCount": 19,
        "eccentricity": 0.24, "eccentricityCount": 18, "rejected": {"saturated": 3},
        "regions": [{"index": i, "validStars": 3 if i < 8 else 0} for i in range(9)],
        "distribution": {"hfr": {"values": values, "cells": [0.2, 0.3, 0.4, 0.5, 0.6, 0.7, 0.8, 0.9, None],
                                 "min": 1.31, "max": 2.08, "validRegions": 8}},
        "stars": [{"x": 485, "y": 465, "region": 4, "hfr": 1.75, "fwhm": 3.52,
                   "eccentricity": 0.16, "peak": 9312, "flux": 31243, "angleDeg": 34.2}],
    }
    if model:
        assert model in ("gaussian", "moffat4")
        report["psf"] = {"status": "valid", "model": model, "validStars": 18, "attempted": 24,
                         "coverage": 8, "fwhm": 3.96, "eccentricity": 0.21, "residual": 0.034}
    return report


def focus_report(scan_id):
    scan = next((record for record in FOCUS_SCANS if record["id"] == scan_id), None)
    assert scan is not None, "unknown focus record"
    report = dict(version=1, scanId=scan_id, label=scan["label"], filter=scan["filter"], direction="inward")
    if scan.get("reason") == "simulated":
        return dict(report, status="unmeasurable", validated=False, simulated=True, interruption="simulated",
                    positions=0, sampleCount=0, regions=[], plane=None)
    # Synthetic host-side results. No raw images, optical identities or paths.
    samples = [dict(position=position, hfr=hfr, uncertainty=0.07, stars=12)
               for position, hfr in ((9920, 3.26), (9960, 2.39), (10000, 1.91), (10040, 2.45), (10080, 3.32))]
    regions = [dict(index=index, valid=True, bestPosition=best, uncertainty=1.45, model="hyperbolic",
                    minHfr=1.91, scaleB=55.0, rSquared=0.99, samples=samples, omitted=[], rejectedPositions=[])
               for index, best in ((0, 9991), (2, 10003), (4, 9998), (6, 9997), (8, 10009))]
    return dict(report, status="valid", validated=True, fullField=True, simulated=False, positions=5, sampleCount=5,
                regions=regions, plane=dict(unit="steps", diagonal=0, diagonalSigma=1, leftRight=12, leftRightSigma=1.45, topBottom=6,
                                           topBottomSigma=1.45, cornerCenter=2, cornerCenterSigma=1.62),
                repeatability={"status": "consistent", "count": 3})


class QualityState(CameraState):
    def __init__(self, capabilities):
        super().__init__()
        self.extra_capabilities = capabilities
        self.sequence_draft.update(phase="completed", framesDone=60, plannedFrames=60)
        self.sequence_draft["rows"][0]["count"] = 60

    def build_state_json(self, grant, credential):
        state = super().build_state_json(grant, credential)
        protocol = state["protocol"]
        protocol["capabilities"] = list(dict.fromkeys(protocol["capabilities"] + list(self.extra_capabilities)))
        if state["control"]["isController"]:
            state["focuser"].update(connected=True, position=10000, moving=False)
        if state["control"]["isController"] and "sequence.history" in self.extra_capabilities:
            state["sequence"]["history"] = dict(ARCHIVE, run=RUN)
        return state

    def handle_command(self, grant, credential, payload):
        if payload.get("type") != AUTOFOCUS:
            return super().handle_command(grant, credential, payload)
        valid = ("recordField" not in payload or
                 ("inspection.focus" in self.extra_capabilities and type(payload["recordField"]) is bool))
        # Scope this fixture's mock-only acknowledgement to one command. Keep
        # the standard mock's grant, command ID, replay checks and command log.
        with self.lock, patch.object(mock_host, "_ACK_COMMANDS",
                                    mock_host._ACK_COMMANDS | ({AUTOFOCUS} if valid else set())):
            return super().handle_command(grant, credential, payload)


class QualityHost(CameraHost):
    def __init__(self, dist, capabilities):
        self.requests = []
        self.rejected = []
        self.preview_requests = []
        self.review_events = []
        self.marked = set()
        self.prepared = []
        self.review_key = None
        self.review_revision = 1
        self.lose_on_submit = None
        self.lost_frame = None
        self.conflict = None
        self.stacking = False
        self.inspection_slot = threading.BoundedSemaphore(1)
        self.review_slot = threading.BoundedSemaphore(1)
        self.open_slot = threading.BoundedSemaphore(1)
        self.thumb_slot = threading.BoundedSemaphore(1)
        self.cancelled_reviews = set()
        self.open_request = None
        self.hold_next_pin = False
        self.pin_entered = threading.Event()
        self.pin_cancelled = threading.Event()
        self.pending_pin = None
        self.unmeasured = [57, 58]
        self.measure_total = 0
        self.batch_ticket = self.batch = None
        self.review_ids = {f"light-{n:03d}" for n in range(1, 61)}
        self.viewer_order = None
        self.jpeg_by_side = {}
        self.png_by_side = {}
        self.active = None
        self.live = False
        self.pin_count = 0
        super().__init__(dist)
        self.state = QualityState(capabilities)

    def calls(self, action):
        return [q for q in list(self.requests) if q["action"] == action]

    def reviews(self, action):
        return [body for body in list(self.review_events) if body["action"] == action]

    def review_page(self, query, offset, anchor=None, viewing=None, *, all_rows=False):
        assert offset >= 0 and (anchor is None or viewing is None)
        filters = query.get("filters", {})
        assert filters in ({}, {"filter": "R"}, {"filter": "L"})
        rows = []
        for frame_id in sorted(self.review_ids):
            n = int(frame_id.split("-")[1])
            band = "R" if n in (35, 36, 37) else "L"
            if filters and filters["filter"] != band:
                continue
            known = n not in self.unmeasured
            rows.append({
                "id": frame_id, "name": f"M51-{n:03d}.fits", "number": n,
                "filter": band, "exposureSeconds": 30,
                "status": "unmeasured" if not known else "few" if n == 59 else "valid",
                "stars": None if not known else 2 if n == 59 else 24,
                "hfr": None if not known or n == 59 else frame_hfr(n),
                "excluded": frame_id in self.marked, "available": True,
            })
        missing = next((r for r in rows if r["number"] == self.lost_frame), None)
        if missing:
            missing.update(available=False, status="missing", stars=None, hfr=None)
        sort = query.get("sort", "capture")
        assert sort in ("hfr", "capture")
        if sort == "hfr":
            rows.sort(key=lambda r: (r["hfr"] is None, r["hfr"]))
        if query.get("descending"):
            rows.reverse()
        kept = sum(not row["excluded"] for row in rows)
        excluded = len(rows) - kept
        if query.get("keptOnly"):
            rows = [row for row in rows if not row["excluded"]]
        revision = self.review_revision
        # While stepping through a viewer, retain the order but present updated metrics.
        if self.viewer_order and self.viewer_order[:2] == (query, viewing):
            revision = viewing
            by_id = {row["id"]: row for row in rows}
            rows = [by_id[fid] for fid in self.viewer_order[2]]
        else:
            self.viewer_order = (query, revision, [row["id"] for row in rows])
        if anchor is not None:
            position = next((i for i, row in enumerate(rows) if row["id"] == anchor),
                            min(offset, max(0, len(rows) - 1)))
            offset = position // 96 * 96
        page = {
            "revision": revision, "total": len(rows), "frames": rows if all_rows else rows[offset:offset + 96],
            "options": {"filter": ["L", "R"]},
            "kept": kept, "excluded": excluded, "seconds": 30 * kept,
            "unmeasured": sum(row["status"] == "unmeasured" for row in rows), "canSubmit": kept > 0,
        }
        if anchor is not None:
            page["offset"] = offset
        if missing and not missing["excluded"]:
            page.update(canSubmit=False, issue={"id": missing["id"], "number": missing["number"], "reason": "missing"})
        return page

    def stop_batch(self, token):
        if self.batch_ticket == token:
            self.batch_ticket = None
        if self.batch == token:
            self.batch = None

    def review(self, body):
        assert "inspection.review" in self.state.extra_capabilities
        action = body["action"]
        self.review_events.append(body)
        if action == "open":
            assert body.get("run") == GROUP or body.get("items") == [
                {"id": FITS, "modified": 8123, "contentRevision": FITS_REVISION}]
            if "history" in body:
                assert body.get("run") == GROUP
                history = body["history"]
                expected = {"revision": ARCHIVE["revision"], "count": ARCHIVE["count"]}
                if "number" in history:
                    number = history["number"]
                    assert 1 <= number <= ARCHIVE["count"]
                    expected.update(number=number, frame=history_row(number, GROUP)["frameId"])
                assert history == expected
            self.batch_ticket = self.batch = None
            self.conflict = None
            self.open_request = body.get("request")
            if self.open_request in self.cancelled_reviews:
                return None
            self.review_key = f"session-{len(self.review_events)}"
            self.viewer_order = None
            return {"key": self.review_key}
        assert self.review_key and body["key"] == self.review_key
        if action == "cancelReplacement":
            if self.conflict == body["proposal"]:
                self.conflict = None
            return {"ok": True}
        if action == "page":
            if "stopBatch" in body:
                self.stop_batch(body["stopBatch"])
            if self.batch_ticket is None:
                self.batch_ticket = f"ticket-{len(self.review_events)}"
            page = self.review_page(body["query"], body["offset"], body.get("anchor"), body.get("viewing"))
            return dict(page, batchTicket=self.batch_ticket)
        if action == "mark":
            self.viewer_order = None
            self.conflict = None
            assert self.batch is None
            assert body["id"] in self.review_ids and isinstance(body["excluded"], bool)
            if body["excluded"]:
                self.marked.add(body["id"])
            else:
                self.marked.discard(body["id"])
            self.review_revision += 1
            return {"ok": True}
        if action == "begin":
            assert not body["query"]["filters"] and not body["query"]["keptOnly"]
            assert self.batch is None
            if "batchTicket" in body:
                assert self.batch_ticket and body["batchTicket"] == self.batch_ticket
            token = body.get("batchTicket", f"legacy-{len(self.review_events)}")
            self.batch_ticket = None
            self.measure_total = len(self.unmeasured)
            self.batch = token if self.measure_total else None
            return {"total": self.measure_total, "batch": token}
        if action == "next":
            self.viewer_order = None
            assert self.batch and body["batch"] == self.batch and self.unmeasured
            assert body["index"] == self.measure_total - len(self.unmeasured)
            self.unmeasured.pop()
            if not self.unmeasured:
                self.batch = None
            self.review_revision += 1
            return {"done": self.measure_total - len(self.unmeasured)}
        if action == "stop":
            self.stop_batch(body["batch"])
            return {"ok": True}
        if action == "submit":
            if self.batch or not body["query"]["keptOnly"] or body["revision"] != self.review_revision:
                return {"status": "stale"}
            if self.stacking:
                return {"status": "busy"}
            if self.lose_on_submit is not None:
                self.lost_frame, self.lose_on_submit = self.lose_on_submit, None
                self.review_revision += 1
                issue = self.review_page(body["query"], 0)["issue"]
                return {"status": "stale", "issue": dict(issue, reason="source_changed")}
            assert self.review_page(body["query"], 0)["canSubmit"]
            if not body["replace"]:
                self.conflict = f"proposal-{len(self.review_events)}"
                return {"status": "conflict", "proposal": self.conflict}
            if not self.conflict or self.conflict != body.get("proposal"):
                return {"status": "stale"}
            self.conflict = None
            page = self.review_page(body["query"], 0, all_rows=True)
            self.prepared = [row["id"] for row in page["frames"]]
            return {"status": "ready"}
        if action == "close":
            self.review_key = None
            self.conflict = None
            return {"ok": True}
        raise AssertionError(f"unexpected review action {action}")

    def inspect(self, query):
        action = query["action"]
        if action in ("focusList", "focusReport"):
            assert "inspection.focus" in self.state.extra_capabilities
            if action == "focusList":
                assert set(query) == {"action", "epoch"}
                return {"scans": list(FOCUS_SCANS)}
            assert set(query) == {"action", "epoch", "id"}
            return focus_report(query["id"])
        if action in ("history", "preview", "cover"):
            assert "sequence.history" in self.state.extra_capabilities
            assert query["run"] in (GROUP, RUN)
            if action == "history":
                end = int(query["end"])
                assert 1 <= end <= ARCHIVE["count"]
                return {"run": query["run"], "revision": ARCHIVE["revision"], "end": end,
                        "frames": [history_row(n, query["run"]) for n in range(max(1, end - 95), end + 1)]}
            if action == "cover":
                assert query["run"] == GROUP and "frame" not in query
                return self.jpeg_by_side[256]
            assert any(query["frame"] == f"member-{n:03d}" for n in range(1, 61) if query["run"] == GROUP or n != 59)
            return self.jpeg_by_side[960]

        assert "inspection.stars" in self.state.extra_capabilities
        if action == "cancelOpen":
            assert "inspection.cancelOpen" in self.state.extra_capabilities
            if query["request"].startswith("review-"):
                self.cancelled_reviews.add(query["request"])
                if query["request"] == self.open_request:
                    self.review_key = None
            elif query["request"] == self.pending_pin:
                self.pin_cancelled.set()
            return {"ok": True}
        if action == "reviewThumb":
            assert self.review_key and query["group"] == self.review_key
            assert query["id"] in self.review_ids
            return self.png_by_side[192]
        if action == "pin":
            if self.hold_next_pin:
                self.hold_next_pin = False
                self.pending_pin = query["request"]
                self.pin_entered.set()
                assert self.pin_cancelled.wait(12), "pending pin not cancelled"
                self.pending_pin = None
                return {"error": "cancelled"}
            source = query["source"]
            assert source in ("live", "saved", "sequence", "review")
            if source == "live" and not self.live:
                return {"error": "no_stream"}
            summary = None
            if source == "review":
                assert self.review_key and query["review"] == self.review_key
                assert query["id"] in self.review_ids
                if self.active:
                    assert query.get("lock") == self.active[0]
                number = int(query["id"].removeprefix("light-"))
                if number not in self.unmeasured:
                    summary = saved_summary(number)
            if source == "saved":
                assert query["id"] in (FITS, JPEG) and query["member"] == "0"
                assert query.get("contentRevision") == (FITS_REVISION if query["id"] == FITS else None)
            if source == "sequence":
                assert query["run"] in (GROUP, RUN)
                assert query["frame"] in ("member-036", "member-060")
                summary = saved_summary(int(query["frame"].removeprefix("member-")))
            self.pin_count += 1
            key = f"pinned-{self.pin_count}"
            measurable = source != "live" and query.get("id") != JPEG
            self.active = (key, measurable, summary, (self.review_key, number) if source == "review" else None)
            return {"key": key, "width": 960, "height": 960, "rotation": 0, "flipH": False, "flipV": False,
                    "member": 0, "count": 1, "label": "Pinned light", "canMeasure": measurable,
                    "stamp": "main-sensor" if measurable else None,
                    "focusScan": FOCUS_SCANS[0]["id"] if query.get("id") == FITS else None,
                    "previewOnly": source == "live", "cropped": False,
                    "summary": summary}
        if action == "cancelMeasurement":
            assert query.get("request")
            return {"ok": True}
        if action == "release":
            if self.active and self.active[0] == query["key"]:
                self.active = None
            return {"ok": True}
        assert self.active and query["key"] == self.active[0], "request for an unpinned image"
        if action == "layout":
            return mock_layout(query)
        if action == "measure":
            assert self.active[1], "preview pixels used as a measurement"
            report = mock_report(query.get("model"))
            if self.active[2]:
                report.update(self.active[2])
            elif self.active[3]:
                group, number = self.active[3]
                assert group == self.review_key
                report.update(saved_summary(number))
                if number in self.unmeasured and self.batch is None:
                    self.unmeasured.remove(number)
                    self.review_revision += 1
                    report["reviewUpdated"] = True
            return report
        if action in ("atlas", "overview", "window"):
            block = mock_layout(query)["blockSize"]
            side = {"atlas": block * 3, "overview": 960, "window": block}[action]
            return self.png_by_side[side]
        raise AssertionError(f"unexpected inspection action {action}")

    def _make_handler(self):
        host = self

        class Handler(super()._make_handler()):
            def _send_json(self, status, obj, **kwargs):
                if status == 200 and urllib.parse.urlsplit(self.path).path == "/api/v1/files":
                    items = ITEMS if "sequence.history" in host.state.extra_capabilities else ITEMS[1:]
                    obj = dict(obj, files=items, total=len(items), offset=0, limit=100)
                return super()._send_json(status, obj, **kwargs)

            def _authorize(self, epoch=None):
                grant = host.state.touch_session(self._session_id())
                if grant is None:
                    return 401
                if grant.role != "control":
                    return 403
                control = host.state.observe_control(grant, self.headers.get(CONTROL_HEADER))
                return 200 if control["isController"] and (epoch is None or str(control["epoch"]) == str(epoch)) else 409

            def _private(self, fields, review=False):
                def check():
                    status = self._authorize(fields.get("epoch", -1))
                    if status != 200:
                        self._send_json(status, {"ok": False, "code": "control_lost", "message": "control required"})
                    return status == 200

                if not check():
                    return
                action = fields.get("action")
                release = action in (("close", "stop", "cancelReplacement") if review
                                     else ("release", "cancelMeasurement", "cancelOpen"))
                slot = (host.open_slot if review and action == "open" else host.review_slot if review
                        else host.thumb_slot if action == "reviewThumb" else host.inspection_slot)
                if not release and not slot.acquire(timeout=0.12 if action in ("pin", "open", "page", "reviewThumb") else 0):
                    return self._send_json(409, {"ok": False, "code": "busy",
                                                "message": "review busy" if review else "inspection busy"})
                try:
                    if review:
                        data = host.review(fields)
                    else:
                        assert all("/" not in value and "\\" not in value for value in fields.values())
                        host.requests.append(fields)
                        data = host.inspect(fields)
                except (KeyError, TypeError, ValueError, AssertionError) as error:
                    host.rejected.append((self.path, str(error)))
                    if not check():
                        return
                    if review and (action == "open" or fields.get("key") == host.review_key):
                        return self._send_json(400, {"ok": False, "message": "invalid inspection"})
                    return self._send_json(404, {"ok": False, "message": "not found"})
                finally:
                    if not release:
                        slot.release()
                if not check():
                    return
                if data is None:
                    return self._send_json(404, {"ok": False, "message": "not found"})
                if isinstance(data, bytes):
                    mime = "image/jpeg" if action in ("cover", "preview") else "image/png"
                    return self._send_bytes(200, mime, data, no_store=True)
                if not review and action == "pin" and data == {"error": "cancelled"} and host.pin_cancelled.is_set():
                    # The held pin's fetch has been aborted. Do not wait for a
                    # subsequent HTTP request on this abandoned socket.
                    self.close_connection = True
                    try:
                        self._send_json(404, {"ok": False, "message": "file not found"})
                    except (BrokenPipeError, ConnectionAbortedError, ConnectionResetError):
                        pass
                    return
                self._send_json(200, data)

            def do_POST(self):
                if urllib.parse.urlsplit(self.path).path != "/api/v1/inspection/review":
                    return super().do_POST()
                raw = self._read_body(max_chars=96 * 1024)
                if raw is None:
                    return
                if len(raw) > 96 * 1024:
                    return self._send_json(400, {"ok": False, "message": "invalid request length"})
                try:
                    assert self._check_json_content_type() and self._check_same_origin()
                    body = json.loads(raw)
                except (KeyError, TypeError, ValueError, AssertionError) as error:
                    host.rejected.append((self.path, str(error)))
                    return self._send_json(403, {"ok": False, "message": "invalid private review request"})
                return self._private(body, review=True)

            def do_GET(self):
                url = urllib.parse.urlsplit(self.path)
                if url.path != "/api/v1/inspection" and not url.path.startswith("/api/v1/files/"):
                    return super().do_GET()
                query = dict(urllib.parse.parse_qsl(url.query, keep_blank_values=True))
                try:
                    if url.path.startswith("/api/v1/files/"):
                        status = self._authorize()
                        if status != 200:
                            return self._send_json(status, {"ok": False, "code": "control_lost"})
                        if (url.path not in (f"/api/v1/files/{FITS}/preview", f"/api/v1/files/{JPEG}/preview")
                                or query.get("frame") != "0"
                                or query.get("revision") != (FITS_REVISION if FITS in url.path else None)):
                            return self._send_json(404, {"ok": False, "message": "not found"})
                        host.preview_requests.append(url.path)
                        return self._send_bytes(200, "image/jpeg", host.jpeg_by_side[256],
                                                extra_headers={"X-Indigo-Frame-Count": "1"}, no_store=True)
                except (KeyError, ValueError, AssertionError) as error:
                    host.rejected.append((url.path, query, str(error)))
                    return self._send_json(403, {"ok": False, "message": "invalid private inspection request"})
                return self._private(query)

        return Handler



def setup_images(page, host):
    # Only use about:blank to encode fixtures. The production page remains untouched.
    for side in (128, 192, 256, 320, 384, 768, 960):
        data = page.evaluate("""((side) => {
            const c = document.createElement("canvas");
            c.width = c.height = side;
            const g = c.getContext("2d");
            g.fillStyle = "#0a1021";
            g.fillRect(0, 0, side, side);
            for (let i = 0; i < 127; i++) {
                g.fillStyle = ["#ffdfb5", "#bcddff", "#ffffff"][i % 3];
                g.fillRect((i * 59 + 12) % side, (i * 83 + 43) % side, 2, 2);
            }
            return [c.toDataURL("image/jpeg", 0.9).split(",")[1], c.toDataURL("image/png").split(",")[1]];
        })(""" + str(side) + ")")
        host.jpeg_by_side[side] = base64.b64decode(data[0])
        host.png_by_side[side] = base64.b64decode(data[1])
    host.jpeg = host.jpeg_by_side[320]


def see(page, labels, *, exact=True, timeout=10):
    return page.wait_for_target(labels, exact=exact, timeout=timeout)


def tap(page, labels, *, exact=True):
    target = see(page, labels, exact=exact)
    if target.disabled:
        target = wait_until(lambda: enabled(page, labels, exact), timeout=5, description=str(labels))
    page.click(target.x, target.y)
    time.sleep(.2)


def tap_tagged(page, tag, labels):
    # Compose puts testTag on the semantics element as its DOM id. A retained
    # layer may expose a second Back or Close, or the same checkbox label as
    # the confirmation. Require both the expected tag and accessible label.
    locate = """((tag, labels) => {
        function find(root) {
            const match = root.getElementById(tag);
            if (match) return match;
            for (const node of root.querySelectorAll('*')) {
                if (node.shadowRoot) {
                    const hit = find(node.shadowRoot);
                    if (hit) return hit;
                }
            }
        }
        const item = find(document);
        if (!item || item.getAttribute('aria-disabled') === 'true') return null;
        const names = [item.getAttribute('aria-label'), item.innerText.trim()];
        if (!labels.some(label => names.includes(label))) return null;
        const box = item.getBoundingClientRect();
        const x = box.left + box.width / 2, y = box.top + box.height / 2;
        return box.width > 1 && box.height > 1 && x > 0 && y > 0 &&
            x < innerWidth && y < innerHeight ? [x, y] : null;
    })"""
    query = f"{locate}({json.dumps(tag)}, {json.dumps(labels)})"
    point = wait_until(lambda: page.evaluate(query), timeout=10, description=f"{tag} {labels}")
    page.click(*point)
    time.sleep(.2)


def enabled(page, labels, exact):
    target = page.find_target(labels, exact=exact)
    return target if target and not target.disabled else None


def expect_call(host, action, count=1, **fields):
    def matching():
        calls = [c for c in host.calls(action) if all(c.get(k) == v for k, v in fields.items())]
        return calls[-1] if len(calls) >= count else None

    return wait_until(matching, timeout=10, description=f"{count} {action} requests with {fields}")


def revoke_after_heartbeat(host):
    # Exercise revocation via the state poll. Injecting it in the middle of
    # a heartbeat legitimately yields a 409, which this suite must not ignore.
    state = host.state
    with state.lock:
        assert state.control_lease is not None
        epoch = state.control_epoch
        cursor = len(state.control_log)

    def revoke():
        with state.lock:
            assert state.control_lease is not None and state.control_epoch == epoch
            if not any(event.action == "heartbeat" and event.ok and event.epoch == epoch
                       for event in state.control_log[cursor:]):
                return False
            state._end_control_locked()
            return True

    wait_until(revoke, timeout=10, description="revoke the active lease after its heartbeat")


def polls(host, additional=2):
    initial = host.state.state_poll_count(role="control")
    wait_until(lambda: host.state.state_poll_count(role="control") >= initial + additional,
               timeout=12, description="two more control state polls")


def row(number):
    return f"Frame {number} ·", f"第 {number} 张 ·"


def check_frame_header(page, number, hfr):
    heading = see(page, row(number), exact=False)
    metrics = see(page, (f"HFR {hfr} px · 24 valid stars", f"HFR {hfr} px · 24 颗有效星"))
    assert heading.top + heading.height <= metrics.top + 1, (
        f"Frame {number} metadata and HFR overlap in the preview", heading, metrics
    )


def summary(page, hfr):
    # Check the complete summary so a matching HFR in the underlying list or
    # a stale value from the previous frame cannot satisfy this assertion.
    see(page, (f"HFR {hfr} px   24 stars · 8/9 regions", f"HFR {hfr} px   24 颗星 · 覆盖 8/9 区"))


def leave_inspection(page, host):
    key = host.active[0]
    tap_tagged(page, "star-back", BACK)
    expect_call(host, "release", key=key)
    assert host.active is None


def switch_tabs(browser, page, host):
    # Use a real tab change, including visibilitychange, instead of a focus event.
    see(page, ("1:1",))  # Zoom controls only appear after decoding the preview.
    page.set_focus(False)
    other = browser.create_background_tab(page.browser_context_id)
    try:
        wait_until(lambda: page.evaluate("document.hidden"), timeout=5, description="history is hidden")
        polls(host)
    finally:
        browser.close_target(other)
        browser.activate_target(page.target_id)
        page.set_focus(True)
    wait_until(lambda: page.evaluate("!document.hidden"), timeout=5, description="history is visible")
    polls(host, additional=1)
    see(page, ("1:1",))


def exercise_sequence(page, host, browser):
    tap(page, ("Tools", "工具"))
    tap(page, ("Sequence", "序列"))
    if page.find_target(("Show top bar", "展开顶部"), exact=True):
        tap(page, ("Show top bar", "展开顶部"))
    see(page, HISTORY)
    polls(host)
    assert not host.requests, "history fetched before opening it"
    tap(page, HISTORY)
    expect_call(host, "history", run=RUN, end="60")
    tap(page, row(59), exact=False)
    see(page, ("science-059.fits",))
    see(page, ("Original unavailable", "原片不可用"), exact=False)
    assert page.find_target(QUALITY, exact=True) is None
    assert not host.calls("preview")
    tap_tagged(page, "sequence-history-back", BACK)
    tap(page, ("Earlier", "较早"))
    see(page, row(48), exact=False)
    tap(page, ("Earlier", "较早"))
    tap(page, row(36), exact=False)
    expect_call(host, "preview", run=RUN, frame="member-036")
    see(page, ("science-036.fits",))
    switch_tabs(browser, page, host)
    check_frame_header(page, 36, "1.19")
    assert len(host.calls("history")) == 1, "12-row navigation refetched the same 96-row window"
    tap(page, QUALITY)
    expect_call(host, "pin", source="sequence", run=RUN, frame="member-036")
    expect_call(host, "atlas", block="256")
    summary(page, "1.19")
    polls(host)
    assert not host.calls("measure"), "opening a saved summary must not refit the entire field"
    tap(page, REGIONS)
    assert "model" not in expect_call(host, "measure", key=host.active[0])
    tap(page, ("1.75",))
    expect_call(host, "window", x="485", y="465")
    see(page, ("Pixel 485, 465", "原片坐标 485，465"))
    see(page, ("HFR 1.75 px",), exact=False)
    tap(page, REGIONS)
    tap(page, ("Image", "原片"))
    expect_call(host, "overview")
    tap(page, ("Mosaic", "九宫格"))
    expect_call(host, "atlas", count=2, block="256")
    tap(page, MORE)
    tap(page, ("128 px tiles", "每格 128 px"))
    expect_call(host, "atlas", block="128")
    see(page, ("128 px",))
    assert len(host.calls("measure")) == 1, "display navigation refitted the same image"
    tap(page, MORE)
    tap(page, ("Elliptical Gaussian", "椭圆高斯"))
    expect_call(host, "measure", model="gaussian")
    see(page, ("Fitted 18 of 24", "拟合成功 18 / 24"))
    see(page, ("3.96 px",))
    assert len(host.calls("pin")) == 1 and len(host.calls("measure")) == 2
    tap_tagged(page, "star-back", BACK)
    leave_inspection(page, host)
    see(page, ("science-036.fits",))
    assert len(host.calls("preview")) == 1, "returning decoded the same original twice"


def exercise_capture(page, host):
    tap(page, CAPTURE)
    see(page, PREVIEW_TOOLS)
    with host.state.lock:
        host.state.sequence_draft.update(phase="running", framesDone=36, locked=True)
    polls(host)
    see(page, ("36/60",))

    def controls():
        # The shutter and record dock are intentionally at the bottom edge.
        names = (("Pause preview", "暂停预览"), PREVIEW_TOOLS,
                 ("Take photo", "拍照"), ("Start recording", "开始录制"), ("Pause", "暂停"))
        return [wait_until(lambda: page.find_target(labels, exact=True), timeout=6,
                           description=str(labels)) for labels in names]

    original = controls()
    assert not host.requests
    tap(page, PREVIEW_TOOLS)
    tap(page, QUALITY)
    expect_call(host, "pin", source="live")
    see(page, ("No preview frame.", "暂无画面"), exact=False)
    host.live = True
    tap(page, ("Retry", "重试"))
    expect_call(host, "atlas")
    see(page, ("Preview only", "仅预览"))
    see(page, MORE)
    assert page.find_target(REGIONS, exact=True) is None
    first = host.active[0]
    for before, during in zip(original, controls()):
        assert (before.left, before.top, before.width, before.height) == (
            during.left, during.top, during.width, during.height), (before, during)
    # Test the actual canvas hit path. Retained accessibility nodes alone can
    # report a perfect layout while a sibling surface eats every pointer event.
    pause, tools = original[:2]
    page.click(tools.x, tools.y)
    marker = ("Image center", "图像中心")
    see(page, marker)
    assert page.find_target(QUALITY, exact=True) is None, "recursive Live entry"
    page.click(pause.x, pause.y)  # outside the menu, dismissed by its scrim
    wait_until(lambda: page.find_target(marker, exact=True) is None, timeout=5,
               description="preview tool menu closes without changing camera state")
    see(page, MORE)
    with host.state.lock:
        host.state.sequence_draft.update(phase="paused")
    polls(host)
    resume = see(page, ("Resume", "继续"))
    assert not resume.disabled and (resume.x, resume.y) == (original[-1].x, original[-1].y)
    assert host.active[0] == first and len(host.calls("pin")) == 2, "live polls changed the pinned frame"
    tap_tagged(page, "star-refresh", ("Refresh", "刷新"))
    expect_call(host, "atlas", count=2)
    assert host.active[0] != first and not host.calls("measure")
    revoke_after_heartbeat(host)
    see(page, LABELS_CLAIM, exact=False)
    wait_until(lambda: page.find_target(MORE, exact=True) is None, timeout=8,
               description="inspection closes when the control grant expires")
    frozen = len(host.requests)
    polls(host)
    assert len(host.requests) == frozen, "private requests continued after revocation"


def exercise_media(page, host, browser):
    tap(page, MEDIA)
    see(page, ("M51 session",))
    assert not host.calls("history") and not host.calls("preview")
    if page.find_target(("Grid view", "九宫格视图"), exact=True):
        assert not host.calls("cover"), "the list decoded group cover images"
        tap(page, ("Grid view", "九宫格视图"))
    expect_call(host, "cover", run=GROUP)
    tap(page, ("List view", "列表视图"))
    # Wait for the list semantics before using the row coordinates. The same
    # filename can still be exposed at its old grid position during the switch.
    see(page, ("Grid view", "九宫格视图"))
    assert not host.calls("history") and not host.calls("preview")
    tap(page, ("M31.fits",))
    tap(page, QUALITY)
    expect_call(host, "pin", source="saved", id=FITS, member="0", modified="8123")
    expect_call(host, "atlas")
    see(page, ("Visual only", "仅目视"))
    polls(host)
    assert not host.calls("measure")
    tap(page, ("Measure", "测量"))
    summary(page, "2.17")
    pinned = host.active
    tap(page, MORE)
    tap(page, FOCUS_REPORT)
    expect_call(host, "focusList")
    expect_call(host, "focusReport", id=FOCUS_SCANS[0]["id"])
    see(page, FOCUS_PLANE)
    tap_tagged(page, "focus-field-close", ("Close", "关闭"))
    wait_until(lambda: not page.find_target(FOCUS_PLANE, exact=True),
               timeout=6, description="field report dismissed")
    summary(page, "2.17")
    assert host.active == pinned and len(host.calls("pin")) == 1 and len(host.calls("measure")) == 1
    leave_inspection(page, host)
    tap(page, BACK)
    tap(page, ("Display.jpg",))
    tap(page, QUALITY)
    expect_call(host, "pin", source="saved", id=JPEG, member="0", modified="8130")
    see(page, ("Open a linear FITS for measurements.", "测量星点请选择线性 FITS 原片"))
    assert len(host.calls("measure")) == 1 and page.find_target(REGIONS, exact=True) is None
    leave_inspection(page, host)
    tap(page, BACK)
    tap(page, ("M51 session",))
    expect_call(host, "history", run=GROUP, end="60")
    tap(page, row(60), exact=False)
    expect_call(host, "preview", run=GROUP, frame="member-060")
    see(page, ("M51-060.fits",))
    switch_tabs(browser, page, host)
    check_frame_header(page, 60, "2.60")
    assert len(host.calls("history")) == 1 and len(host.calls("preview")) == 1
    tap(page, QUALITY)
    expect_call(host, "pin", source="sequence", run=GROUP, frame="member-060")
    summary(page, "2.60")
    polls(host)
    assert len(host.calls("measure")) == 1, "opening a measured archive frame re-ran the full field"
    leave_inspection(page, host)


def exercise_review(page, host):
    tap(page, MEDIA)
    tap(page, ("M51 session",))
    see(page, row(60), exact=False)
    assert not host.review_events
    tap(page, ("Frame review", "筛片"))
    see(page, ("M51-001.fits",))
    expect_call(host, "reviewThumb", id="light-001")
    polls(host)
    assert [event["run"] for event in host.reviews("open")] == [GROUP]
    assert len(host.reviews("page")) == 1 and not host.reviews("begin")
    assert len(host.calls("reviewThumb")) < 60, "opening the group requested every thumbnail"
    assert not host.calls("pin") and not host.calls("measure")
    tap(page, ("Measure 2 unmeasured frames", "补测未测帧 · 2 张"))
    wait_until(lambda: host.reviews("stop"), timeout=10, description="measurement batch released")
    assert [q["index"] for q in host.reviews("next")] == [0, 1]
    assert host.reviews("begin")[0]["batchTicket"] == host.reviews("stop")[0]["batch"]
    tap(page, ("Filters", "筛选"))
    tap(page, ("Filter", "滤镜"))
    tap(page, ("R",))
    tap(page, ("Apply", "应用"))
    see(page, ("Keep 3 · Exclude 0", "保留 3 张 · 排除 0 张"), exact=False)
    assert host.reviews("page")[-1]["query"]["filters"] == {"filter": "R"}
    tap(page, ("M51-036.fits",))
    expect_call(host, "pin", source="review", id="light-036")
    summary(page, "1.19")
    assert not host.calls("measure"), "opening a measured review frame re-ran the full field"
    first = host.active[0]
    tap(page, ("Next", "下一张"))
    expect_call(host, "pin", source="review", id="light-037", lock=first)
    summary(page, "2.37")
    assert not host.calls("measure"), "paging through measured frames re-ran the full field"
    second = host.active[0]
    tap(page, ("Previous", "上一张"))
    expect_call(host, "pin", source="review", id="light-036", lock=second)
    summary(page, "1.19")
    polls(host)
    assert not host.calls("measure"), "going back re-ran the full field"
    leave_inspection(page, host)
    tap(page, ("Filters · 1", "筛选 · 1"))
    tap(page, ("Clear filters", "清空筛选"))
    tap(page, ("Apply", "应用"))
    see(page, ("Keep 60 · Exclude 0", "保留 60 张 · 排除 0 张"), exact=False)
    tap(page, ("Capture order", "拍摄顺序"))
    tap(page, ("HFR",))
    see(page, ("M51-036.fits",))
    ordered = host.reviews("page")[-1]["query"]
    assert ordered["sort"] == "hfr" and not ordered["filters"]

    def exclude_36():
        see(page, ("M51-036.fits",))
        tap_tagged(page, "review-mark-36", ("Exclude", "排除"))
        see(page, ("Frame 36 excluded", "已排除第 36 张"))
        see(page, ("Keep 59 · Exclude 1", "保留 59 张 · 排除 1 张"), exact=False)
        assert host.marked == {"light-036"}

    exclude_36()
    tap(page, ("Undo", "撤销"))
    see(page, ("Keep 60 · Exclude 0", "保留 60 张 · 排除 0 张"), exact=False)
    assert not host.marked
    exclude_36()
    assert [(m["id"], m["excluded"]) for m in host.reviews("mark")] == [
        ("light-036", True), ("light-036", False), ("light-036", True)
    ]
    tap(page, ("Use for stacking", "用于后期叠加"))
    see(page, ("Prepare draft", "准备草稿"))
    see(page, ("1770 s total", "总曝光 1770 秒"), exact=False)
    assert host.reviews("page")[-1]["query"]["keptOnly"]
    assert not host.reviews("submit") and not host.prepared
    host.stacking = True
    tap(page, ("Prepare draft", "准备草稿"))
    see(page, ("Stacking in progress. Try again later.", "正在叠加，请稍后再试。"))
    assert not host.conflict and not host.prepared
    host.stacking = False
    tap(page, ("Prepare draft", "准备草稿"))
    see(page, ("Replace the existing stacking draft?", "替换已有的后期叠加草稿？"))
    first_proposal = host.conflict
    assert first_proposal and not host.prepared
    tap_tagged(page, "review-cancel-replacement", ("Cancel", "取消"))
    wait_until(lambda: host.conflict is None, timeout=5, description="dismissed proposal released")
    assert host.reviews("cancelReplacement")[-1]["proposal"] == first_proposal and not host.prepared
    tap(page, ("Prepare draft", "准备草稿"))
    see(page, ("Replace the existing stacking draft?", "替换已有的后期叠加草稿？"))
    assert host.conflict and host.conflict != first_proposal
    tap(page, ("Replace draft", "替换草稿"))
    see(page, ("Draft ready on the host. Stacking has not started. Open Post stacking on the host.",
               "主机已准备好草稿，尚未启动叠加。请在主机打开「后期叠加」。"))
    assert [event["replace"] for event in host.reviews("submit")] == [False, False, False, True]
    assert len(host.prepared) == 59 and "light-036" not in host.prepared
    tap_tagged(page, "review-back", BACK)
    see(page, ("M51-036.fits",))
    tap_tagged(page, "review-back", BACK)
    wait_until(lambda: host.reviews("close"), timeout=10, description="screen releases review session")
    see(page, row(36), exact=False)
    assert len(host.calls("history")) == 1 and not host.calls("preview")
    pin_count = len(host.calls("pin"))
    tap(page, ("Frame review", "筛片"))
    see(page, ("M51-036.fits",))
    assert host.reviews("open")[-1]["history"]["frame"] == "member-036"
    assert len(host.calls("pin")) == pin_count, "locating a row implicitly opened an image"
    tap_tagged(page, "review-back", BACK)
    wait_until(lambda: len(host.reviews("close")) == 2, timeout=10, description="second review released")
    see(page, row(36), exact=False)

    # Removing a file between preview and confirmation must locate its old row,
    # leave the existing draft intact, then allow an explicit exclusion and retry.
    tap(page, ("Frame review", "筛片"))
    see(page, ("M51-036.fits",))
    tap(page, ("Use for stacking", "用于后期叠加"))
    host.lose_on_submit = 37
    tap(page, ("Prepare draft", "准备草稿"))
    see(page, ("Frame 37 is missing or changed.", "第 37 张缺失或已更改。"), exact=False)
    see(page, ("Original unavailable", "原片不可用"), exact=False)
    assert host.reviews("page")[-1].get("anchor") == "light-037"
    assert len(host.prepared) == 59 and "light-037" in host.prepared
    tap_tagged(page, "review-mark-37", ("Exclude", "排除"))
    see(page, ("Keep 58 · Exclude 2", "保留 58 张 · 排除 2 张"), exact=False)
    tap(page, ("Use for stacking", "用于后期叠加"))
    tap(page, ("Prepare draft", "准备草稿"))
    tap(page, ("Replace draft", "替换草稿"))
    see(page, ("Draft ready on the host.", "主机已准备好草稿"), exact=False)
    assert set(host.prepared) == host.review_ids - {"light-036", "light-037"}
    tap_tagged(page, "review-back", BACK)
    tap_tagged(page, "review-back", BACK)
    wait_until(lambda: len(host.reviews("close")) == 3, timeout=10, description="recovered review released")


def open_focuser(page):
    tap(page, LABELS_EQUIPMENT_TAB)
    card = page.wait_for_target(("Focuser", "调焦器"), exact=False, timeout=10, scroll_into_view=True)
    page.click(card.x, card.y)
    page.wait_for_target(FOCUS_START, exact=True, timeout=10, scroll_into_view=True)


def start_autofocus(page, host, *, recorded=False):
    def commands():
        return host.state.snapshot_commands(command_types=(AUTOFOCUS,))

    count = len(commands())
    page.wait_for_target(FOCUS_START, exact=True, timeout=10, scroll_into_view=True)
    tap(page, FOCUS_START)
    wait_until(lambda: len(commands()) > count, timeout=8, description="mock autofocus start")
    calls = commands()
    assert len(calls) == count + 1 and calls[-1].ok, calls
    payload = calls[-1].payload
    assert (payload["exposureSeconds"], payload["stepSize"], payload["offsetSteps"],
            payload["framesPerPosition"]) == (2, 40, 4, 1), payload
    if recorded:
        assert payload.get("recordField") is True, payload
    else:
        assert "recordField" not in payload, payload


def exercise_capture_focus(page, host):
    tap(page, CAPTURE)
    tap(page, PREVIEW_TOOLS)
    tap(page, ("Autofocus", "自动对焦"))
    page.wait_for_target(FOCUS_RECORD, exact=False, timeout=10, scroll_into_view=True)
    tap(page, FOCUS_RECORD, exact=False)
    see(page, FOCUS_CONFIRM)
    tap_tagged(page, "focus-field-cancel", ("Cancel", "取消"))
    tap(page, FOCUS_REPORT)
    expect_call(host, "focusList")
    tap_tagged(page, "focus-field-close", ("Close", "关闭"))
    see(page, FOCUS_START)
    assert not host.state.snapshot_commands(command_types=(AUTOFOCUS,))


def exercise_focus(page, host):
    open_focuser(page)
    page.wait_for_target(FOCUS_RECORD, exact=False, timeout=10, scroll_into_view=True)
    see(page, FOCUS_REPORT)
    polls(host)
    assert not host.requests, "opening the focuser eagerly requested field reports"
    cancel = ("Cancel", "取消")
    tap(page, FOCUS_RECORD, exact=False)
    see(page, FOCUS_CONFIRM)
    see(page, ("Autofocus during a sequence is unchanged.", "序列中的自动对焦不受影响"), exact=False)
    tap_tagged(page, "focus-field-cancel", cancel)
    wait_until(lambda: not page.find_target(FOCUS_CONFIRM, exact=True), timeout=6, description="recording cancelled")
    assert not host.state.snapshot_commands(command_types=(AUTOFOCUS,))
    start_autofocus(page, host)
    tap(page, FOCUS_RECORD, exact=False)
    see(page, FOCUS_CONFIRM)
    tap_tagged(page, "focus-field-confirm", FOCUS_RECORD)
    wait_until(lambda: not page.find_target(FOCUS_CONFIRM, exact=True), timeout=6, description="recording armed")
    assert len(host.state.snapshot_commands(command_types=(AUTOFOCUS,))) == 1
    start_autofocus(page, host, recorded=True)
    polls(host)
    assert not host.requests, "recording preference must not launch a separate scan or load"

    tap(page, FOCUS_REPORT)
    first, second = FOCUS_SCANS
    expect_call(host, "focusList")
    expect_call(host, "focusReport", id=first["id"])
    see(page, FOCUS_PLANE)
    see(page, ("Consistent across 3 scans", "3 次扫描结果一致"))
    see(page, ("12.0 ± 1.45",), exact=False)
    tap(page, ("Top left", "左上"), exact=False)
    see(page, ("Position · HFR ± error · stars", "焦位 · HFR ± 误差 · 星数"))
    see(page, ("9920 · 3.26 ± 0.07 px",), exact=False)
    tap_tagged(page, "focus-field-back", BACK)
    see(page, FOCUS_PLANE)
    polls(host)
    assert len(host.calls("focusList")) == len(host.calls("focusReport")) == 1
    tap(page, (first["label"],), exact=False)
    tap(page, (second["label"],), exact=False)
    expect_call(host, "focusReport", id=second["id"])
    see(page, FOCUS_SIMULATED)
    assert page.find_target(FOCUS_PLANE, exact=True) is None
    assert [call["id"] for call in host.calls("focusReport")] == [first["id"], second["id"]]
    assert len(host.calls("focusList")) == 1

    revoke_after_heartbeat(host)
    see(page, LABELS_CLAIM, exact=False)
    wait_until(lambda: not page.find_target(FOCUS_SIMULATED + FOCUS_REPORT + FOCUS_RECORD, exact=False),
               timeout=8, description="revoked field report closes")
    frozen = len(host.requests)
    polls(host)
    assert len(host.requests) == frozen
    _claim_control(page)
    open_focuser(page)
    start_autofocus(page, host)
    assert len(host.requests) == frozen, "control changes cannot restore a previous user's scan"


def exercise_focus_legacy(page, host):
    open_focuser(page)
    polls(host)
    assert not page.find_target(FOCUS_RECORD + FOCUS_REPORT, exact=False)
    start_autofocus(page, host)
    assert not host.requests and not host.review_events


def exercise_pending_pin(page, host):
    host.live = host.hold_next_pin = True
    tap(page, CAPTURE)
    tap(page, PREVIEW_TOOLS)
    tap(page, QUALITY)
    wait_until(host.pin_entered.is_set, timeout=8, description="pending live source")
    request = host.pending_pin
    assert request.startswith("pin-")
    tap_tagged(page, "star-back", BACK)
    wait_until(host.pin_cancelled.is_set, timeout=8, description="pending pin cancelled by its page")
    assert [q["request"] for q in host.calls("cancelOpen")] == [request]
    assert not host.active and not host.calls("atlas")
    tap(page, PREVIEW_TOOLS)
    tap(page, QUALITY)
    expect_call(host, "atlas")
    see(page, ("Preview only", "仅预览"))
    assert host.calls("pin")[-1]["request"] != request
    leave_inspection(page, host)


def exercise_viewer(page, host):
    wait_until(lambda: host.state.state_poll_count(role="view") >= 2, timeout=30,
               description="viewer state polls")
    _assert_public_projection_clean(host.state.last_public_state_json)
    assert "history" not in host.state.last_public_state_json["sequence"]
    tap(page, MEDIA)
    see(page, ("Read only", "只读"), exact=False)
    assert not page.find_target(("M51 session", "M31.fits", "Frame review", "筛片") + QUALITY, exact=True)
    assert not host.requests and not host.preview_requests and not host.review_events


def exercise_legacy(page, host):
    tap(page, CAPTURE)
    tap(page, PREVIEW_TOOLS)
    see(page, ("Planet tracking", "行星跟拍"))
    assert page.find_target(QUALITY, exact=True) is None
    assert not host.requests and not host.review_events


CASES = {
    "sequence": exercise_sequence,
    "capture": exercise_capture,
    "pending-pin": exercise_pending_pin,
    "media": exercise_media,
    "review": exercise_review,
    "focus": exercise_focus,
    "capture-focus": exercise_capture_focus,
    "focus-legacy": exercise_focus_legacy,
    "viewer": exercise_viewer,
    "legacy": exercise_legacy,
}


def run(browser, name, dist, artifacts):
    capabilities = ("files.preview",) if name == "legacy" else CAPABILITIES
    if name == "focus-legacy":
        capabilities = tuple(cap for cap in capabilities if cap != "inspection.focus")
    with QualityHost(dist, capabilities) as host:
        page = browser.new_page(isolated_context=True)
        try:
            setup_images(page, host)
            if name == "viewer":
                page.navigate(host.view_url, wait_load_s=30)
            else:
                page.navigate(host.control_url, wait_load_s=30)
                _claim_control(page)
            if name in ("sequence", "media"):
                CASES[name](page, host, browser)
            else:
                CASES[name](page, host)
            assert not host.rejected, host.rejected
            writes = [c.command_type for c in host.state.snapshot_commands()
                      if c.command_type not in READ_ONLY_COMMANDS]
            expected = {"focus": [AUTOFOCUS] * 3, "focus-legacy": [AUTOFOCUS]}.get(name, [])
            assert writes == expected, f"expected {expected}, observed state-changing commands: {writes}"
            _assert_strict_csp_on_responses(page, host.base_url)
            _assert_no_browser_errors(page, f"star quality {name}")
            page.screenshot(artifacts / f"star-quality-{name}.png")
            print(f"[PASS] star quality: {name}")
        except Exception:
            page.screenshot(artifacts / f"star-quality-{name}-failed.png")
            print("Labels:", page.dump_ax_labels(limit=90))
            print("Inspection:", host.requests[-20:], "Rejected:", host.rejected)
            print("Review:", host.review_events[-12:])
            raise
        finally:
            page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--chrome")
    parser.add_argument("--dist-dir", type=pathlib.Path,
                        default=ROOT / "remote-shared/build/dist/wasmJs/productionExecutable")
    parser.add_argument("--artifacts-dir", type=pathlib.Path, default=ROOT / "build/remote-web/star-quality")
    parser.add_argument("--case", choices=tuple(CASES), action="append", help="run only selected scenarios")
    args = parser.parse_args()
    validate_production_dist(args.dist_dir)
    args.artifacts_dir.mkdir(parents=True, exist_ok=True)
    with ChromeBrowser(chrome_path=args.chrome, headless=True, viewport=(1280, 1150)) as browser:
        for name in args.case or CASES:
            run(browser, name, args.dist_dir, args.artifacts_dir)


if __name__ == "__main__":
    main()
