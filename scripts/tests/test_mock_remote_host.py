"""Negative contracts for the strict-CSP browser Host. No Wasm or hardware needed."""

from http.client import HTTPConnection
from pathlib import Path
import sys
import time
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "remote_web"))
from mock_host import MockRemoteHost
from mock_live_host import LiveBroadcastState, LiveConfig, LIVE_CODE_FORBIDDEN_SOURCE, LIVE_CODE_INVALID_SOURCE
from test_shared_navigation import NavigationState


class CommandContracts(unittest.TestCase):
    def setUp(self):
        self.state = NavigationState()
        self.grant = self.state.open_session(self.state.control_token, "web")
        self.credential = self.state.handle_control(self.grant, "claim", None, "browser")[1]["credential"]
        self.index = 0
        self.state.auxiliary_revision = "revision-1"
        self.target = dict(revision="revision-1", raHours=3.2, decDegrees=-5, frame="J2000")
        self.center = dict(self.target, name="M42", confirmed=True, axis="primary", goal="FIELD", handoff=False)
        self.manual = dict(ownerToken="browser-token", direction="WEST", durationMs=1200)

    def tearDown(self):
        self.state.handle_control(self.grant, "release", self.credential, "browser")

    def command(self, kind, **fields):
        self.index += 1
        payload = {"commandId": f"test-command-{self.index}", "type": kind, **fields}
        return self.state.handle_command(self.grant, self.credential, payload)

    def test_unknown_and_old_names_fail(self):
        for cmd in ("mount.unsupported", "sequence.configure.v2", "pointing.auxiliary.sovle"):
            self.assertEqual(400, self.command(cmd)[0])

    def test_main_center_settings_are_bounded_and_cannot_accept_auxiliary_fields(self):
        cmd = "mount.precisionGoto.start"
        target = dict(name="M42", raHours=5.4, decDegrees=-5.1, frame="J2000", toleranceArcmin=2)
        settings = dict(exposureUs=500_000, gain=120, focal=250, searchRadius=10, blindFallback=True)
        self.assertTrue(self.command(cmd, **target, settings=settings)[1]["ok"])
        for fields in (dict(focal=0), dict(gain=10_001), dict(searchRadius=181), dict(blindFallback="true")):
            self.assertEqual(400, self.command(cmd, **target, settings=dict(settings, **fields))[0])
        self.assertEqual(400, self.command(cmd, **target, confirmed=True)[0])
        self.assertEqual(400, self.command(cmd, **target, axis="secondary")[0])

    def test_malformed_and_stale_auxiliary_do_not_move_or_publish(self):
        cmd = "mount.auxiliaryCenter.start"
        for fields in (dict(axis="main"), dict(axis="secondary"), dict(confirmed=False), dict(confirmed="true"),
                       dict(goal="PRECISION", toleranceArcmin=31), dict(goal="FIELD", toleranceArcmin=2),
                       dict(frame="ICRS"), dict(sync=True), dict(decDegrees=True), dict(solarBody="Sun")):
            self.assertEqual(400, self.command(cmd, **dict(self.center, **fields))[0])
        for fields in (dict(revision="old"), dict(handoff=True)):
            status, body, _ = self.command(cmd, **dict(self.center, **fields))
            self.assertEqual(200, status)
            self.assertFalse(body["ok"])
        self.assertIsNone(self.state.auxiliary_center)
        self.assertFalse(self.command("pointing.auxiliary.solve", revision="stale")[1]["ok"])
        self.assertEqual(400, self.command("pointing.auxiliary.push", **self.target, tracking="false")[0])
        self.assertEqual(0, self.state.plate_sequence)

    def test_center_consumes_revision_except_exact_replay(self):
        cmd = "mount.auxiliaryCenter.start"
        center = dict(self.center, axis="secondary", goal="PRECISION", toleranceArcmin=2, commandId="test-center")
        self.assertTrue(self.command(cmd, **center)[1]["ok"])
        self.assertTrue(self.command(cmd, **center)[2])
        self.assertEqual(409, self.command(cmd, **dict(center, toleranceArcmin=3))[0])
        projected = self.state.build_state_json(self.grant, self.credential)["mount"]
        self.assertTrue(projected["precisionGoto"]["auxiliary"]["secondaryOnly"])
        self.assertFalse(projected["precisionGoto"]["auxiliary"]["eyepiece"])
        self.assertNotEqual("revision-1", projected["auxiliary"]["revision"])
        self.assertFalse(self.command(cmd, **self.center)[1]["ok"])
        self.assertFalse(self.command("pointing.auxiliary.push", **self.target, tracking=False)[1]["ok"])

    def test_takeover_revokes_motion_and_private_state(self):
        self.assertTrue(self.command("pointing.auxiliary.solve", revision="revision-1")[1]["ok"])
        solve = self.state.build_state_json(self.grant, self.credential)["host"]["plateSolve"]
        self.assertNotIn("hints", solve)
        self.assertEqual("Mock finder", solve["auxiliaryHints"]["instrumentName"])
        self.assertTrue(self.command("mount.manual.start", **self.manual)[1]["ok"])
        viewer = self.state.open_session(self.state.view_token, "web")
        public = self.state.build_state_json(viewer, None)
        self.assertNotIn(viewer.session_id[:12], str(public))
        self.assertNotIn("auxiliary", public["mount"])
        self.assertNotIn("plateSolve", public["host"])
        new = self.state.open_session(self.state.control_token, "web")
        replacement = self.state.handle_control(new, "takeover", None, "browser-2")[1]["credential"]
        self.assertIsNone(self.state.manual_lease)
        self.assertEqual(409, self.command("mount.auxiliaryCenter.start", **self.center)[0])
        self.assertNotEqual("revision-1", self.state.auxiliary_revision)
        self.assertEqual({"status": "IDLE"}, self.state.build_state_json(new, replacement)["host"]["plateSolve"])

    def test_sequence_policy_command_review_and_stale_revision(self):
        draft = dict(fullDraft=True, rows=[], centerBefore=True, expectedRevision=1, title="M42",
                     raHours=5.4, decDegrees=-5.1, centerPolicy="v1/AUX_TO_PRIMARY/FIELD/HANDOFF")
        cmd = "sequence.configure.center"
        self.assertEqual(400, self.command("sequence.configure", **draft)[0])
        for policy in ("v1/AUX_ONLY/FIELD/KEEP", "v1/PRIMARY/1/HANDOFF", "v1/AUX_ONLY/31/KEEP", {}):
            self.assertEqual(400, self.command(cmd, **dict(draft, centerPolicy=policy))[0])
        self.assertFalse(self.command(cmd, **draft, rotateBefore=True)[1]["ok"])
        self.assertTrue(self.command(cmd, **draft)[1]["ok"])
        status, body, _ = self.command(cmd, **draft)
        self.assertEqual((200, False, "sequence_changed"), (status, body["ok"], body["message"]))
        for command in ("sequence.document.set", "sequence.start"):
            self.assertFalse(self.command(command, expectedRevision=2)[1]["ok"])
        self.assertTrue(self.command("sequence.start", expectedRevision=2, centerPolicyReviewed=True)[1]["ok"])
        self.assertFalse(self.command("sequence.start", expectedRevision=2, centerPolicyReviewed=True)[1]["ok"])

    def test_manual_start_renew_stop_and_late_start(self):
        cmd = "mount.manual.start"
        for duration in (99, 1501, "100", True):
            self.assertEqual(400, self.command(cmd, **dict(self.manual, durationMs=duration))[0])
        self.assertTrue(self.command(cmd, **self.manual)[1]["ok"])
        other = dict(self.manual, ownerToken="other-token")
        self.assertFalse(self.command(cmd, **other)[1]["ok"])
        self.assertFalse(self.command("mount.manual.renew", **other)[1]["ok"])
        self.command("mount.manual.stop", ownerToken=other["ownerToken"])
        self.assertTrue(self.command("mount.manual.renew", **self.manual)[1]["ok"])
        self.command("mount.manual.stop", ownerToken=self.manual["ownerToken"])
        for stale in (self.manual, other):
            self.assertFalse(self.command(cmd, **stale)[1]["ok"])
        self.assertIsNone(self.state.active_manual_lease())

    def wait_for_stop_without_polling(self):
        limit = time.monotonic() + 2
        while time.monotonic() < limit:
            with self.state.lock:
                if self.state.manual_lease is None:
                    return
            time.sleep(0.01)
        self.fail("watchdog required an HTTP poll")

    def test_expired_manual_cannot_revive(self):
        self.command("mount.manual.start", **dict(self.manual, durationMs=100))
        epoch = self.state.control_epoch
        self.wait_for_stop_without_polling()
        self.assertEqual(epoch, self.state.control_epoch)
        self.assertFalse(self.command("mount.manual.renew", **self.manual)[1]["ok"])
        self.assertFalse(self.command("mount.manual.start", **self.manual)[1]["ok"])

    def test_control_expiry_stops_manual_immediately(self):
        self.state.control_lease.expires_at = time.time() + 0.1
        epoch = self.state.control_epoch
        self.assertTrue(self.command("mount.manual.start", **self.manual)[1]["ok"])
        self.wait_for_stop_without_polling()
        self.assertGreater(self.state.control_epoch, epoch)
        self.assertIsNone(self.state.control_lease)


class TransportContracts(unittest.TestCase):
    def test_request_body_limits(self):
        with MockRemoteHost(Path(__file__).parent) as host:
            for method, route, body in (("GET", "state", "a"), ("POST", "control", "x" * 4097),
                                        ("POST", "command", "x" * (512 * 1024 + 1))):
                connection = HTTPConnection(host.host, host.port, timeout=3)
                try:
                    connection.request(method, f"/api/v1/{route}", body=body)
                    response = connection.getresponse()
                    self.assertEqual(400, response.status)
                    response.read()
                finally:
                    connection.close()

    def test_public_frame_metadata_cannot_reveal_a_private_source(self):
        live = LiveBroadcastState()
        live.start(config=LiveConfig(source_mode="main"))
        live.set_frame("stack", 5, b"private")
        sid = live.open_session(live.watch_code, None).session_id
        metadata = live.handle_state(sid)[1]["broadcast"]["frames"]
        self.assertEqual({"main"}, set(metadata))
        for source, status, reason in (("stack", 403, LIVE_CODE_FORBIDDEN_SOURCE),
                                       ("unknown", 400, LIVE_CODE_INVALID_SOURCE)):
            result = live.handle_frame(sid, [source])
            self.assertEqual((status, reason), (result.status, result.code))


if __name__ == "__main__":
    unittest.main()
