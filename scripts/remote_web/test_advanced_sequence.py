"""Browser edit, drag, template and conflict checks against a loopback-only mock Host."""
from __future__ import annotations

import argparse
import json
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
AUTO_BACKGROUND_READS = frozenset({
    "sequence.altitude.get",
})


def tree():
    def area(name, items):
        return {"$type": name + "AreaContainer", "$id": name, "Parent": {"$ref": "root"},
                "Items": {"$values": items}}
    exposure = {"$type": "TakeExposure", "$id": "exp", "Parent": {"$ref": "Start"},
                "ExposureTime": 12.5, "VendorExtension": [1, None, "keep"]}
    return {"$type": "SequenceRootContainer", "$id": "root", "Name": "M42-test",
            "Items": {"$values": [area("Start", [exposure]), area("Target", []), area("End", [])]}}


def run(dist, artifacts, chrome, *, portrait=False):
    validate_production_dist(dist)
    artifacts.mkdir(parents=True, exist_ok=True)
    with MockRemoteHost(dist) as host, ChromeBrowser(
        chrome_path=chrome, headless=True, viewport=(480, 1000) if portrait else (1440, 1100)
    ) as browser:
        with host.state.lock:
            host.state.sequence_draft.update(
                treeEditor=True, mode="advanced", planTitle="M42-test",
                overviewZh="测试曝光 12.5 s", overviewEn="Test exposure 12.5 s",
                overviewComplete=True, setTemplates=[] if portrait else ["Fixture set"],
            )
            host.state.sequence_tree = json.dumps(tree())
            host.state.sequence_set = json.dumps({
                "$type": "SequentialContainer", "$id": "template", "Name": "Luminance",
                "Parent": {"$ref": "old"}, "Items": {"$values": []},
            })
        page = browser.new_page(isolated_context=True)

        def find(*labels, scroll=False):
            return page.wait_for_target(labels, exact=True, timeout=14, scroll_into_view=scroll)

        def tap(*labels, scroll=False):
            target = find(*labels, scroll=scroll)
            # A navigation transition may expose the new label before its
            # final hit box settles. Re-read the target before pointer input.
            time.sleep(0.25)
            current = page.find_target(labels, exact=True)
            if current is not None:
                target = current
            page.click(target.x, target.y)
            time.sleep(0.25)

        def commands():
            return host.state.snapshot_commands(since_seq=0)

        def command_types():
            return [item.command_type for item in commands()]

        def audited_commands():
            # The automatic Host altitude read is the only background command
            # excluded from exact action sequences. Keep document reads, loads
            # and every state-changing command in the audit stream.
            return [
                item for item in commands()
                if item.command_type not in AUTO_BACKGROUND_READS
            ]

        def audited_command_types():
            return [item.command_type for item in audited_commands()]

        def altitude_queries():
            return [
                item for item in commands()
                if item.command_type in AUTO_BACKGROUND_READS
            ]

        try:
            page.navigate(host.control_url, wait_load_s=30)
            tap(*LABELS_CLAIM)
            find(*LABELS_RELEASE)
            if portrait:
                # The portrait navigation bar is at the edge of the Skiko canvas.
                page.click(429, 967)
                tap("序列", "Sequence")
                # Compose resources can finish loading after the first frame and
                # reflow the tree. Wait for the node's label and hit box to settle.
                node_labels = ("开始曝光", "Take Exposure")
                node = find(*node_labels)
                stable = 0
                deadline = time.monotonic() + 5
                while stable < 5 and time.monotonic() < deadline:
                    time.sleep(0.2)
                    current = page.find_target(node_labels, exact=True)
                    if current is not None and current.label == node.label and abs(current.y - node.y) < 0.5:
                        stable += 1
                    else:
                        node = current or node
                        stable = 0
                page.click(node.x, node.y)
                time.sleep(0.35)
                exposure_value = find("12.5")
                stable = 0
                deadline = time.monotonic() + 5
                while stable < 3 and time.monotonic() < deadline:
                    time.sleep(0.15)
                    current = page.find_target(("12.5",), exact=True)
                    if current is not None and abs(current.y - exposure_value.y) < 0.5:
                        stable += 1
                    else:
                        exposure_value = current or exposure_value
                        stable = 0

                def dispatch_key(key, code, vk, modifiers=0):
                    for event in ("keyDown", "keyUp"):
                        page.send("Input.dispatchKeyEvent", {
                            "type": event,
                            "key": key,
                            "code": code,
                            "windowsVirtualKeyCode": vk,
                            "modifiers": modifiers,
                        })

                replaced = False
                for _ in range(3):
                    page.click(exposure_value.x, exposure_value.y)
                    time.sleep(0.3)
                    dispatch_key("a", "KeyA", 65, modifiers=2)
                    time.sleep(0.08)
                    dispatch_key("Backspace", "Backspace", 8)
                    # If Ctrl+A was dropped while DOM text focus was initializing,
                    # clear any remaining characters explicitly from the end.
                    dispatch_key("End", "End", 35)
                    for _ in range(10):
                        dispatch_key("Backspace", "Backspace", 8)
                    time.sleep(0.08)
                    page.send("Input.insertText", {"text": "26"})
                    time.sleep(0.35)
                    if page.find_target(("26",), exact=True) is not None:
                        replaced = True
                        break
                assert replaced, "portrait exposure field did not update to 26"
                time.sleep(0.35)
                tap("应用", "Apply")
                time.sleep(0.5)
                page.screenshot(artifacts / "sequence-tree-portrait.png")
                wait_until(altitude_queries, timeout=4, description="shared sequence altitude query")
                assert all(item.command_type in READ_ONLY_COMMANDS for item in commands()), command_types()
                assert audited_command_types() == ["sequence.document.get"], command_types()
                page.scroll(6, 197, 1300)
                time.sleep(0.5)
                # Compose Web can keep a dismissed dialog's accessibility tree on Chromium.
                # The full-width Apply control is fixed above the bottom action row here.
                page.click(page.viewport[0] / 2, page.viewport[1] - 193)
                wait_until(lambda: len(audited_commands()) >= 2, timeout=6, description="apply portrait field edit")
                assert audited_command_types() == ["sequence.document.get", "sequence.document.set"], command_types()
                assert audited_commands()[-1].payload["expectedRevision"] == 1
                item = json.loads(host.state.sequence_tree)["Items"]["$values"][0]["Items"]["$values"][0]
                assert item["ExposureTime"] == 26 and item["VendorExtension"] == [1, None, "keep"]
                _assert_no_browser_errors(page, "portrait sequence field")
                print("[PASS] Portrait keyboard field edit is local until applied to the matching revision")
                return
            tap("工具", "Tools")
            tap("序列", "Sequence")
            tap("展开顶部", "Show top bar")
            # Store the positions before interacting with the drag Popup. Its Skiko
            # accessibility subtree can outlive the actual popup after pointer-up.
            undo = find("撤销", "Undo")
            redo = find("重做", "Redo")
            template = find("模板", "Templates")
            handle = find("拖动", "Drag")
            end = find("结束", "End")
            # Start's empty drop zone expands by 36dp when dragging begins, shifting End down by 36dp.
            end_drop_y = end.y + 68
            page.screenshot(artifacts / "sequence-tree.png")
            wait_until(altitude_queries, timeout=4, description="shared sequence altitude query")
            assert all(item.command_type in READ_ONLY_COMMANDS for item in commands()), command_types()
            assert audited_command_types() == ["sequence.document.get"], command_types()
            assert audited_commands()[0].payload["expectedRevision"] == 1
            page.mouse_move(handle.x, handle.y)
            page.mouse_down(handle.x, handle.y)
            try:
                for step in range(1, 13):
                    page.mouse_move(handle.x + (end.x - handle.x) * step / 12,
                                    handle.y + (end_drop_y - handle.y) * step / 12, buttons=1)
                    time.sleep(0.04)
            finally:
                page.mouse_up(end.x, end_drop_y)
            time.sleep(0.25)
            page.click(undo.x, undo.y)
            time.sleep(0.25)
            page.click(redo.x, redo.y)
            time.sleep(0.25)
            page.click(template.x, template.y)
            time.sleep(0.4)
            # Closing the drag Popup can leave a stale Skiko accessibility subtree.
            # The mock exposes one set, directly under the Templates header.
            page.click(template.x, template.y + 76)
            wait_until(lambda: len(audited_commands()) >= 2, timeout=4, description="read instruction set")
            polls = host.state.state_poll_count()
            wait_until(lambda: host.state.state_poll_count() >= polls + 2, timeout=6, description="two polls")
            assert audited_command_types() == ["sequence.document.get", "sequence.template.load"], command_types()
            page.scroll(150, 250, 950)
            time.sleep(0.5)
            page.screenshot(artifacts / "sequence-tree-apply.png")
            # The drag Popup leaves a stale accessibility subtree. Apply now sits
            # inside the scrollable body above Discard and Start in this viewport.
            page.click(page.viewport[0] / 2, page.viewport[1] - 144)
            wait_until(lambda: len(audited_commands()) >= 3, timeout=4, description="apply document")
            assert audited_commands()[2].command_type == "sequence.document.set", command_types()
            assert audited_commands()[2].payload["expectedRevision"] == 1
            start_area, targets, end_area = json.loads(host.state.sequence_tree)["Items"]["$values"]
            inserted, = start_area["Items"]["$values"]
            assert inserted["$id"] != "template" and inserted["Parent"] == {"$ref": "Start"}
            assert not targets["Items"]["$values"]
            moved, = end_area["Items"]["$values"]
            assert moved["$id"] == "exp" and moved["Parent"] == {"$ref": "End"}
            assert moved["VendorExtension"] == [1, None, "keep"] and moved["ExposureTime"] == 12.5
            print("[PASS] Advanced tree, drag between areas, undo/redo, snippet IDs and explicit apply")
            # Use a new accessibility tree after the native drag Popup.
            page.close()
            lease = host.state.control_lease
            if lease is not None:
                session = host.state.sessions[lease.session_id]
                host.state.handle_control(session, "release", lease.credential, lease.instance_id)
            page = browser.new_page(isolated_context=True)
            page.navigate(host.control_url, wait_load_s=30)
            tap(*LABELS_CLAIM)
            find(*LABELS_RELEASE)
            tap("工具", "Tools")
            tap("序列", "Sequence")
            tap("展开顶部", "Show top bar")
            tap("展开", "Expand")
            tap("复制", "Duplicate", "Copy")
            time.sleep(0.4)
            page.scroll(150, 250, 950)
            time.sleep(0.4)
            find("应用到主机", "Apply to host", scroll=True)
            # Scroll the page body so the bottom action row is fully exposed.
            page.scroll(78, 500, 240)
            time.sleep(0.4)
            # A dirty tree disables Start and must not open the confirmation or send a command.
            tap("开始", "Start")
            time.sleep(0.3)
            assert page.find_target(["现在启动这份计划？", "Start this plan now?"], exact=True) is None
            with host.state.lock:
                host.state.sequence_draft.update(revision=3)
            find("主机的计划有变动。当前修改已保留，无法直接覆盖主机。",
                 "The plan changed on the host. Your edits are kept and cannot overwrite the newer plan.")
            find("放弃当前修改并载入主机版本", "Discard local edits and reload")
            page.screenshot(artifacts / "sequence-tree-conflict.png")
            assert len(audited_commands()) == 4 and audited_commands()[3].payload["expectedRevision"] == 2, command_types()
            tap("放弃当前修改并载入主机版本", "Discard local edits and reload")
            wait_until(lambda: len(audited_commands()) >= 5, timeout=6, description="read changed document")
            assert audited_command_types()[-1] == "sequence.document.get"
            assert audited_commands()[-1].payload["expectedRevision"] == 3
            assert "sequence.start" not in command_types()
            print("[PASS] Advanced conflict blocks write and start, explicit discard reloads current revision")
            find("全部折叠", "Collapse all")
            page.scroll(150, 250, 950)
            time.sleep(0.5)
            page.scroll(78, 500, 240)
            time.sleep(0.4)
            tap("开始", "Start")
            find("现在启动这份计划？", "Start this plan now?")
            find("测试曝光 12.5 s", "Test exposure 12.5 s")
            page.screenshot(artifacts / "sequence-tree-review.png")
            tap("取消", "Cancel")
            assert len(audited_commands()) == 5 and "sequence.start" not in command_types()
            _assert_no_browser_errors(page, "advanced sequence")
            print("[PASS] Start reviews the active plan and cancellation sends no device commands")
        except Exception:
            page.screenshot(artifacts / "sequence-tree-failure.png")
            print(command_types(), page.dump_ax_labels(limit=90))
            raise
        finally:
            page.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--chrome")
    parser.add_argument("--dist-dir", type=pathlib.Path, default="remote-shared/build/dist/wasmJs/productionExecutable")
    parser.add_argument("--artifacts-dir", type=pathlib.Path, default="build/remote-web-report")
    args = parser.parse_args()
    tmp = pathlib.Path("build/remote-web-tmp").resolve()
    tmp.mkdir(parents=True, exist_ok=True)
    tempfile.tempdir = str(tmp)
    run(args.dist_dir, args.artifacts_dir, args.chrome)
    run(args.dist_dir, args.artifacts_dir, args.chrome, portrait=True)
