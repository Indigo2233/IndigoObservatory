#!/usr/bin/env python3
"""Regression tests for scripts/verify_remote_web_bundle.py."""

from __future__ import annotations

import contextlib
import io
import json
import pathlib
import struct
import sys
import tempfile
import unittest
import zipfile


SCRIPTS_DIR = pathlib.Path(__file__).resolve().parents[1]
sys.path.insert(0, str(SCRIPTS_DIR))

import verify_remote_web_bundle as verifier  # noqa: E402


def _encode_utf8_string(value: str) -> bytes:
    raw = value.encode("utf-8")
    return bytes([len(value), len(raw)]) + raw + b"\x00"


def _build_string_pool(strings):
    encoded = [_encode_utf8_string(value) for value in strings]
    offsets = []
    cursor = 0
    for item in encoded:
        offsets.append(cursor)
        cursor += len(item)
    header_size = 28
    strings_start = header_size + 4 * len(strings)
    body = b"".join(struct.pack("<I", offset) for offset in offsets)
    body += b"".join(encoded)
    chunk_size = header_size + len(body)
    header = struct.pack(
        "<HHIIIIII",
        0x0001,
        header_size,
        chunk_size,
        len(strings),
        0,
        0x0100,
        strings_start,
        0,
    )
    return header + body


def _build_manifest_axml(package: str, version_code: int, version_name: str) -> bytes:
    strings = [
        "versionCode",
        "versionName",
        "manifest",
        "package",
        package,
        version_name,
    ]
    string_pool = _build_string_pool(strings)
    resource_ids = [0x0101021B, 0x0101021C]
    resource_map = struct.pack(
        "<HHI", 0x0180, 8, 8 + 4 * len(resource_ids)
    ) + struct.pack(f"<{len(resource_ids)}I", *resource_ids)

    attributes = [
        # package="..."
        struct.pack("<IIIHBBI", 0xFFFFFFFF, 3, 4, 8, 0, 0x03, 4),
        # versionCode="..."
        struct.pack("<IIIHBBI", 0xFFFFFFFF, 0, 0xFFFFFFFF, 8, 0, 0x10, version_code),
        # versionName="..."
        struct.pack("<IIIHBBI", 0xFFFFFFFF, 1, 0xFFFFFFFF, 8, 0, 0x03, 5),
    ]
    attr_ext = struct.pack(
        "<IIHHHHHH",
        0xFFFFFFFF,
        2,
        20,
        20,
        len(attributes),
        0,
        0,
        0,
    )
    start_chunk = struct.pack(
        "<HHIII",
        0x0102,
        16,
        16 + len(attr_ext) + 20 * len(attributes),
        0,
        0xFFFFFFFF,
    )
    start_chunk = start_chunk + attr_ext + b"".join(attributes)
    body = string_pool + resource_map + start_chunk
    return struct.pack("<HHI", 0x0003, 8, 8 + len(body)) + body


def _write_dist(root: pathlib.Path, *, include_map: bool = True) -> pathlib.Path:
    root.mkdir(parents=True, exist_ok=True)
    (root / "index.html").write_text(
        '<!doctype html><script src="indigo-remote.js"></script>',
        encoding="utf-8",
    )
    (root / "indigo-remote.js").write_text("console.log('ok');", encoding="utf-8")
    (root / "abcdef0123456789.wasm").write_bytes(b"\x00asm\x01\x00\x00\x00")
    (root / "composeResources").mkdir(parents=True, exist_ok=True)
    (root / "composeResources" / "strings.txt").write_text("ok", encoding="utf-8")
    if include_map:
        (root / "indigo-remote.js.map").write_text("{}", encoding="utf-8")
    return root


def _write_apk(
    path: pathlib.Path,
    dist_root: pathlib.Path,
    *,
    package: str = "com.example.remotetest",
    version_code: int = 80,
    version_name: str = "1.2.0-test",
    include_map: bool = False,
    wasm_override: bytes = None,
) -> None:
    with zipfile.ZipFile(path, "w", compression=zipfile.ZIP_DEFLATED) as archive:
        for file_path in sorted(dist_root.rglob("*")):
            if not file_path.is_file() or file_path.name.endswith(".map"):
                continue
            relative = file_path.relative_to(dist_root).as_posix()
            data = file_path.read_bytes()
            if relative.endswith(".wasm") and wasm_override is not None:
                data = wasm_override
            archive.writestr("assets/remote/compiled/" + relative, data)
        if include_map:
            archive.writestr("assets/remote/compiled/indigo-remote.js.map", "{}")
        archive.writestr(
            "AndroidManifest.xml",
            _build_manifest_axml(package, version_code, version_name),
        )


class VerifyRemoteWebBundleTest(unittest.TestCase):
    def test_scan_dist_hashes_assets_and_excludes_source_map(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            dist_dir = _write_dist(pathlib.Path(temp_dir) / "dist")
            dist = verifier.scan_dist(dist_dir)
            self.assertEqual(dist["wasms"], ["abcdef0123456789.wasm"])
            self.assertEqual(dist["sourceMaps"], ["indigo-remote.js.map"])
            self.assertNotIn("indigo-remote.js.map", dist["files"])
            self.assertEqual(len(dist["files"]["index.html"]["sha256"]), 64)
            manifest = verifier.build_manifest(dist)
            self.assertEqual(manifest["schemaVersion"], 1)
            self.assertEqual(manifest["hashAlgorithm"], "sha256")
            self.assertEqual(manifest["wasmFiles"], ["abcdef0123456789.wasm"])
            self.assertEqual(manifest["excludedSourceMaps"], ["indigo-remote.js.map"])
            with self.assertRaises(verifier.VerificationError):
                verifier.scan_dist(dist_dir, reject_source_maps=True)

    def test_manifest_round_trip_and_tamper_detection(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            dist_dir = _write_dist(pathlib.Path(temp_dir) / "dist")
            dist = verifier.scan_dist(dist_dir)
            manifest = verifier.build_manifest(dist)
            verifier.verify_manifest(dist, manifest)
            (dist_dir / "abcdef0123456789.wasm").write_bytes(b"tampered")
            tampered = verifier.scan_dist(dist_dir)
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_manifest(tampered, manifest)
            (dist_dir / "extra.txt").write_text("extra", encoding="utf-8")
            extra = verifier.scan_dist(dist_dir)
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_manifest(extra, manifest)

    def test_required_bundle_files_are_enforced(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            dist_dir = _write_dist(pathlib.Path(temp_dir) / "dist", include_map=False)
            (dist_dir / "indigo-remote.js").unlink()
            with self.assertRaises(verifier.VerificationError):
                verifier.scan_dist(dist_dir)
        with tempfile.TemporaryDirectory() as temp_dir:
            dist_dir = _write_dist(pathlib.Path(temp_dir) / "dist", include_map=False)
            (dist_dir / "abcdef0123456789.wasm").write_bytes(b"")
            with self.assertRaises(verifier.VerificationError):
                verifier.scan_dist(dist_dir)
        with tempfile.TemporaryDirectory() as temp_dir:
            dist_dir = _write_dist(pathlib.Path(temp_dir) / "dist", include_map=False)
            (dist_dir / "index.html").write_text("<html></html>", encoding="utf-8")
            with self.assertRaises(verifier.VerificationError):
                verifier.scan_dist(dist_dir)

    def test_app_assets_match_dist_and_reject_source_maps(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            base = pathlib.Path(temp_dir)
            dist_dir = _write_dist(base / "dist")
            dist = verifier.scan_dist(dist_dir)
            packaged = _write_dist(base / "packaged", include_map=False)
            result = verifier.verify_app_assets(packaged, dist)
            self.assertEqual(result["wasmFiles"], ["abcdef0123456789.wasm"])
            (packaged / "indigo-remote.js.map").write_text("{}", encoding="utf-8")
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_app_assets(packaged, dist)

    def test_android_manifest_parser_extracts_package_and_version(self):
        manifest = verifier.parse_android_manifest(
            _build_manifest_axml("com.example.remotetest", 80, "1.2.0-test")
        )
        self.assertEqual(
            manifest,
            {
                "package": "com.example.remotetest",
                "versionCode": 80,
                "versionName": "1.2.0-test",
            },
        )

    def test_apk_wasm_matches_dist_and_checks_identity(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            base = pathlib.Path(temp_dir)
            dist_dir = _write_dist(base / "dist")
            dist = verifier.scan_dist(dist_dir)
            apk = base / "app.apk"
            _write_apk(apk, dist_dir)
            result = verifier.verify_apk(
                apk,
                dist,
                expected_package="com.example.remotetest",
                expected_version_code=80,
                expected_version_name="1.2.0-test",
            )
            self.assertEqual(result["package"], "com.example.remotetest")
            self.assertEqual(result["versionCode"], 80)
            self.assertEqual(result["versionName"], "1.2.0-test")
            self.assertEqual(
                result["wasmFiles"][0]["sha256"],
                dist["files"]["abcdef0123456789.wasm"]["sha256"],
            )
            bad_apk = base / "bad.apk"
            _write_apk(bad_apk, dist_dir, wasm_override=b"different")
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_apk(bad_apk, dist)
            map_apk = base / "map.apk"
            _write_apk(map_apk, dist_dir, include_map=True)
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_apk(map_apk, dist)
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_apk(apk, dist, expected_package="com.example.other")
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_apk(apk, dist, expected_version_code=81)
            with self.assertRaises(verifier.VerificationError):
                verifier.verify_apk(apk, dist, expected_version_name="9.9.9")

    def test_cli_manifest_and_expected_manifest(self):
        with tempfile.TemporaryDirectory() as temp_dir:
            base = pathlib.Path(temp_dir)
            dist_dir = _write_dist(base / "dist")
            manifest_path = base / "manifest.json"
            report_path = base / "report.json"
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(
                io.StringIO()
            ):
                code = verifier.main(
                    [
                        "--dist-dir",
                        str(dist_dir),
                        "--manifest-out",
                        str(manifest_path),
                        "--report-out",
                        str(report_path),
                    ]
                )
            self.assertEqual(code, 0)
            self.assertIn("files", json.loads(manifest_path.read_text(encoding="utf-8")))
            self.assertIn("dist", json.loads(report_path.read_text(encoding="utf-8")))
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(
                io.StringIO()
            ):
                code = verifier.main(
                    [
                        "--dist-dir",
                        str(dist_dir),
                        "--expected-manifest",
                        str(manifest_path),
                    ]
                )
            self.assertEqual(code, 0)
            (dist_dir / "indigo-remote.js").write_text("changed", encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(
                io.StringIO()
            ):
                code = verifier.main(
                    [
                        "--dist-dir",
                        str(dist_dir),
                        "--expected-manifest",
                        str(manifest_path),
                    ]
                )
            self.assertEqual(code, 1)


if __name__ == "__main__":
    unittest.main()
