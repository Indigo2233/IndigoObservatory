"""Exercise shared editors on production Compose Wasm, against a loopback-only Host.

From repository root run python -B scripts/remote_web/test_sequence_stack.py.
"""
from __future__ import annotations

import argparse
import pathlib
import tempfile
import time

from cdp_client import ChromeBrowser
from mock_host import MockRemoteHost, validate_production_dist
from test_mount_manual_move import LABELS_CLAIM, LABELS_RELEASE, wait_until, _assert_no_browser_errors


READ_ONLY_COMMANDS = frozenset({
    "sequence.document.get",
    "sequence.altitude.get",
})


def run(dist, artifacts, chrome, sequence_only, safety):
    validate_production_dist(dist)
    artifacts.mkdir(parents=True, exist_ok=True)
    with MockRemoteHost(dist) as host, ChromeBrowser(
        chrome_path=chrome, headless=True, viewport=(1280, 900)
    ) as browser:
        base_build_state = host.state.build_state_json

        def build_state_with_filter_wheel(grant, credential):
            state = base_build_state(grant, credential)
            state["accessories"]["filterWheel"] = {
                "connected": True,
                "slotNames": ["L", "R"],
            }
            return state

        # The fixture holds a persisted L-filter exposure. Connect the wheel so the
        # shared preflight accepts that existing plan instead of treating it as stale.
        host.state.build_state_json = build_state_with_filter_wheel
        page = browser.new_page(isolated_context=True)

        def find(*labels, scroll=False):
            return page.wait_for_target(labels, exact=True, timeout=8, scroll_into_view=scroll)

        def tap(*labels, scroll=False):
            target = find(*labels, scroll=scroll)
            page.click(target.x, target.y)
            time.sleep(0.2)

        def commands():
            return host.state.snapshot_commands(since_seq=0)

        def altitude_queries():
            return [
                item for item in commands()
                if item.command_type == "sequence.altitude.get"
            ]

        def audited_commands():
            # Only the explicit read-only whitelist may run before Save. Every
            # other command stays in the audit stream and must match the exact
            # write sequences below.
            return [
                item for item in commands()
                if item.command_type not in READ_ONLY_COMMANDS
            ]

        try:
            page.navigate(host.control_url, wait_load_s=30)
            tap(*LABELS_CLAIM)
            find(*LABELS_RELEASE)
            tap("工具", "Tools")
            tap("序列", "Sequence")
            tap("展开顶部", "Show top bar")
            tap("+ 添加曝光", "+ Add exposure", scroll=True)
            # Let Host refresh several times. Local edits must survive a normal poll.
            before = host.state.state_poll_count()
            wait_until(lambda: host.state.state_poll_count() >= before + 2, timeout=5,
                       description="two fresh polls with unsaved edits")
            if safety:
                network = {"latency": 0, "downloadThroughput": -1, "uploadThroughput": -1}
                page.send("Network.emulateNetworkConditions", {**network, "offline": True})
                try:
                    find("修改已保留，连接恢复后可继续。", "Your edits are kept until the connection returns.", scroll=True)
                finally:
                    page.send("Network.emulateNetworkConditions", {**network, "offline": False})
                find(*LABELS_RELEASE)
            find("保存序列", "Save sequence", scroll=True)
            page.screenshot(artifacts / "sequence-edited.png")
            wait_until(altitude_queries, timeout=4, description="shared sequence altitude query")
            assert not audited_commands(), (
                "editing must not send any command outside the read-only whitelist before Save: "
                f"{[item.command_type for item in commands()]}"
            )
            tap("保存序列", "Save sequence", scroll=True)
            wait_until(audited_commands, timeout=4, description="sequence.configure")
            assert [cmd.command_type for cmd in audited_commands()] == ["sequence.configure"], commands()
            cmd = audited_commands()[0]
            assert cmd.ok and cmd.payload["fullDraft"] is True
            draft = cmd.payload
            if safety:
                assert draft.get("expectedRevision") == 1
            assert draft["guideBefore"] and draft["ditherEvery"] == 3
            assert draft["targets"][0]["name"] == draft["title"] == "M42"
            first, second = draft["rows"]
            assert first["binX"] == 2 and first["offset"] == 7 and first["filterName"] == "L"
            assert first["exposureSeconds"] == 4.5 and first["count"] == 15
            assert second["exposureSeconds"] == 30 and second["count"] == 1
            _assert_no_browser_errors(page, "sequence")
            print("[PASS] Sequence status/edit, 2 polls, add exposure, full save with old fields, no start")
            if safety:
                polls = host.state.state_poll_count()
                wait_until(lambda: host.state.state_poll_count() >= polls + 2, timeout=6,
                           description="saved revision acknowledged")
                tap("+ 添加曝光", "+ Add exposure", scroll=True)
                find("保存序列", "Save sequence", scroll=True)
                with host.state.lock:
                    updated_targets = [dict(item) for item in host.state.sequence_draft["targets"]]
                    updated_targets[0]["name"] = "M31"
                    host.state.sequence_draft.update(
                        revision=3,
                        title="M31",
                        targets=updated_targets,
                    )
                page.scroll(640, 450, -1600)
                time.sleep(0.5)
                reload_button = ("放弃当前修改并载入主机版本", "Discard local edits and reload")
                find(*reload_button)
                page.screenshot(artifacts / "sequence-conflict.png")
                assert [item.command_type for item in audited_commands()] == ["sequence.configure"], (
                    "Host edits must not trigger a stale save", commands()
                )
                tap(*reload_button)
                find("M31")
                with host.state.lock:
                    host.state.sequence_draft.update(
                        mode="advanced", revision=4, planTitle="M31-review", plannedFrames=20,
                        overviewZh="目标 M31，随后曝光", overviewEn="Slew to M31, then expose",
                        overviewComplete=True,
                    )
                find("M31-review")
                find("目标 M31，随后曝光", "Slew to M31, then expose")
                tap("开始", "Start", scroll=True)
                find("现在启动这份计划？", "Start this plan now?")
                page.screenshot(artifacts / "sequence-review.png")
                tap("取消", "Cancel")
                assert [item.command_type for item in audited_commands()] == ["sequence.configure"], (
                    "cancel must not start the reviewed plan", commands()
                )
                _assert_no_browser_errors(page, "sequence safety")
                print("[PASS] Reconnect retains edits, stale plan blocked, reviewed advanced plan cancelled")
                # Start stack verification in a fresh page to avoid a stale modal accessibility subtree.
                page.close()
                lease = host.state.control_lease
                if lease is not None:
                    session = host.state.sessions[lease.session_id]
                    status, _ = host.state.handle_control(session, "release", lease.credential, lease.instance_id)
                    assert status == 200
                page = browser.new_page(isolated_context=True)
                page.navigate(host.control_url, wait_load_s=30)
                tap(*LABELS_CLAIM)
                find(*LABELS_RELEASE)
                tap("工具", "Tools")
            if sequence_only:
                return

            page.scroll(640, 450, -1600)
            time.sleep(0.5)
            if not safety:
                tap("返回", "Back")
            tap("实时叠加", "Live stacking")
            deep_sky = find("深空", "Deep sky")
            planetary = find("行星", "Planetary")
            page.click(planetary.x, planetary.y)
            find("重置并切换", "Reset and switch")
            page.screenshot(artifacts / "stack-confirm.png")
            tap("取消", "Cancel")
            assert [item.command_type for item in audited_commands()] == ["sequence.configure"], (
                "cancel must not change the stack", commands()
            )
            # Compose may retain the modal accessibility subtree until the next gesture.
            # Reuse the tab centre measured before opening the first confirmation.
            page.click(planetary.x, planetary.y)
            time.sleep(0.4)
            tap("重置并切换", "Reset and switch")
            wait_until(lambda: len(audited_commands()) == 2, timeout=4, description="stack.target.set")
            change = audited_commands()[-1]
            assert change.ok and change.command_type == "stack.target.set"
            assert change.payload["target"] == "PLANETARY" and change.payload["resetConfirmed"] is True
            assert host.state.stack_state["phase"] == "empty"
            polls = host.state.state_poll_count()
            wait_until(lambda: host.state.state_poll_count() >= polls + 2, timeout=5,
                       description="client received empty stack")
            # A stale result would require a second destructive confirmation. A genuinely
            # empty stack instead lets the browser switch back with resetConfirmed=false.
            page.click(deep_sky.x, deep_sky.y)
            wait_until(lambda: len(audited_commands()) >= 3, timeout=4, description="switch from empty stack")
            change_back = audited_commands()[-1]
            assert len(audited_commands()) == 3 and change_back.command_type == "stack.target.set"
            assert change_back.payload["target"] == "DEEP_SKY" and change_back.payload["resetConfirmed"] is False
            page.scroll(640, 450, 400)
            time.sleep(0.5)
            page.screenshot(artifacts / "stack-empty.png")
            _assert_no_browser_errors(page, "live stack")
            print("[PASS] Live stack discard confirmation, cancel, switch with consent, no start")
        except Exception:
            page.screenshot(artifacts / "sequence-stack-failure.png")
            print(page.dump_ax_labels(limit=50))
            raise
        finally:
            page.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--chrome")
    parser.add_argument("--dist-dir", type=pathlib.Path, default="remote-shared/build/dist/wasmJs/productionExecutable")
    parser.add_argument("--artifacts-dir", type=pathlib.Path, default="build/remote-web-report")
    parser.add_argument("--sequence-only", action="store_true")
    parser.add_argument("--safety", action="store_true", help="Also check versioned drafts and preflight confirmation.")
    args = parser.parse_args()
    tmp = pathlib.Path("build/remote-web-tmp").resolve()
    tmp.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(tmp)
    run(args.dist_dir, args.artifacts_dir, args.chrome, args.sequence_only, args.safety)
