#!/usr/bin/env python3
"""Verify the production Wasm/Web bundle and APK packaging integrity."""

from __future__ import annotations

import argparse
import hashlib
import json
import pathlib
import struct
import sys
import zipfile
from typing import Any, Dict, List, Optional, Sequence, Tuple


SCHEMA_VERSION = 1
REQUIRED_FILES = ("index.html", "indigo-remote.js")
DEFAULT_DIST_RELATIVE = pathlib.Path(
    "remote-shared/build/dist/wasmJs/productionExecutable"
)
APK_COMPILED_PREFIX = "assets/remote/compiled/"
APK_REMOTE_PREFIX = "assets/remote/"

XMLElementChunk = 0x0102
RES_STRING_POOL_TYPE = 0x0001
RES_XML_TYPE = 0x0003
RES_XML_RESOURCE_MAP_TYPE = 0x0180
TYPE_STRING = 0x03
TYPE_INT_DEC = 0x10
TYPE_INT_HEX = 0x11


class VerificationError(RuntimeError):
    """Raised when a bundle or package fails a verification rule."""


def _sha256_file(path: pathlib.Path) -> Dict[str, Any]:
    digest = hashlib.sha256()
    byte_count = 0
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
            byte_count += len(chunk)
    return {"bytes": byte_count, "sha256": digest.hexdigest()}


def _sha256_zip_entry(archive: zipfile.ZipFile, info: zipfile.ZipInfo) -> Dict[str, Any]:
    digest = hashlib.sha256()
    byte_count = 0
    with archive.open(info, "r") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
            byte_count += len(chunk)
    return {"bytes": byte_count, "sha256": digest.hexdigest()}


def _is_source_map(relative_path: str) -> bool:
    return relative_path.lower().endswith(".map")


def _is_root_wasm(relative_path: str) -> bool:
    return "/" not in relative_path and relative_path.endswith(".wasm")


def _collect_directory_files(root: pathlib.Path) -> Tuple[Dict[str, Dict[str, Any]], List[str]]:
    if not root.is_dir():
        raise VerificationError(f"Directory not found: {root}")
    records: Dict[str, Dict[str, Any]] = {}
    source_maps: List[str] = []
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        relative = path.relative_to(root).as_posix()
        if _is_source_map(relative):
            source_maps.append(relative)
            continue
        records[relative] = _sha256_file(path)
    return records, source_maps


def _check_required_bundle(
    records: Dict[str, Dict[str, Any]],
    label: str,
    *,
    require_index_reference: bool,
    index_text: Optional[str],
) -> List[str]:
    missing = [name for name in REQUIRED_FILES if name not in records]
    wasms = sorted(name for name in records if _is_root_wasm(name))
    if missing:
        raise VerificationError(
            f"{label} is missing required files: {', '.join(missing)}"
        )
    if not wasms:
        raise VerificationError(f"{label} contains no root-level .wasm file")
    empty = [
        name
        for name in list(REQUIRED_FILES) + wasms
        if int(records[name]["bytes"]) <= 0
    ]
    if empty:
        raise VerificationError(
            f"{label} contains empty required files: {', '.join(empty)}"
        )
    if require_index_reference:
        if index_text is None:
            raise VerificationError(f"{label} index.html could not be read as UTF-8")
        if "indigo-remote.js" not in index_text:
            raise VerificationError(
                f"{label} index.html does not reference indigo-remote.js"
            )
    return wasms


def scan_dist(
    dist_dir: pathlib.Path, *, reject_source_maps: bool = False
) -> Dict[str, Any]:
    root = dist_dir.resolve()
    records, source_maps = _collect_directory_files(root)
    index_text: Optional[str] = None
    index_path = root / "index.html"
    if index_path.is_file():
        index_text = index_path.read_text(encoding="utf-8", errors="replace")
    wasms = _check_required_bundle(
        records,
        "productionExecutable",
        require_index_reference=True,
        index_text=index_text,
    )
    if source_maps and reject_source_maps:
        raise VerificationError(
            "productionExecutable contains source maps: "
            + ", ".join(source_maps)
        )
    return {
        "path": str(root),
        "files": records,
        "wasms": wasms,
        "sourceMaps": source_maps,
    }


def build_manifest(dist: Dict[str, Any]) -> Dict[str, Any]:
    return {
        "schemaVersion": SCHEMA_VERSION,
        "hashAlgorithm": "sha256",
        "requiredFiles": list(REQUIRED_FILES),
        "wasmFiles": list(dist["wasms"]),
        "files": dist["files"],
        "excludedSourceMaps": list(dist["sourceMaps"]),
    }


def _compare_records(
    expected: Dict[str, Dict[str, Any]],
    actual: Dict[str, Dict[str, Any]],
    label: str,
) -> None:
    missing = sorted(set(expected) - set(actual))
    extra = sorted(set(actual) - set(expected))
    if missing:
        raise VerificationError(
            f"{label} is missing files: {', '.join(missing[:8])}"
        )
    if extra:
        raise VerificationError(
            f"{label} contains unexpected files: {', '.join(extra[:8])}"
        )
    mismatches: List[str] = []
    for name in sorted(expected):
        if (
            int(expected[name].get("bytes", -1)) != int(actual[name]["bytes"])
            or str(expected[name].get("sha256", "")).lower()
            != str(actual[name]["sha256"]).lower()
        ):
            mismatches.append(name)
    if mismatches:
        raise VerificationError(
            f"{label} hash or size mismatch: {', '.join(mismatches[:8])}"
        )


def verify_manifest(dist: Dict[str, Any], manifest: Dict[str, Any]) -> None:
    if manifest.get("schemaVersion") != SCHEMA_VERSION:
        raise VerificationError(
            f"Unsupported manifest schemaVersion: {manifest.get('schemaVersion')!r}"
        )
    if str(manifest.get("hashAlgorithm", "")).lower() != "sha256":
        raise VerificationError(
            f"Unsupported manifest hashAlgorithm: {manifest.get('hashAlgorithm')!r}"
        )
    files = manifest.get("files")
    if not isinstance(files, dict) or not files:
        raise VerificationError("Manifest does not contain a non-empty files map")
    expected: Dict[str, Dict[str, Any]] = {}
    for name, record in files.items():
        if (
            not isinstance(name, str)
            or not isinstance(record, dict)
            or "bytes" not in record
            or "sha256" not in record
        ):
            raise VerificationError(f"Invalid manifest record for {name!r}")
        expected[name] = record
    _compare_records(expected, dist["files"], "productionExecutable manifest")
    manifest_wasms = manifest.get("wasmFiles")
    if not isinstance(manifest_wasms, list) or sorted(manifest_wasms) != dist["wasms"]:
        raise VerificationError(
            "Manifest wasmFiles does not match productionExecutable"
        )


def verify_app_assets(app_assets_dir: pathlib.Path, dist: Dict[str, Any]) -> Dict[str, Any]:
    root = app_assets_dir.resolve()
    records, source_maps = _collect_directory_files(root)
    if source_maps:
        raise VerificationError(
            f"Packaged app assets contain source maps: {', '.join(source_maps)}"
        )
    index_path = root / "index.html"
    index_text = (
        index_path.read_text(encoding="utf-8", errors="replace")
        if index_path.is_file()
        else None
    )
    wasms = _check_required_bundle(
        records,
        "Packaged app assets",
        require_index_reference=True,
        index_text=index_text,
    )
    _compare_records(dist["files"], records, "Packaged app assets")
    if wasms != dist["wasms"]:
        raise VerificationError(
            "Packaged app assets wasm list does not match productionExecutable"
        )
    return {
        "path": str(root),
        "fileCount": len(records),
        "wasmFiles": wasms,
    }


def _decode_len8(data: bytes, offset: int) -> Tuple[int, int]:
    first = data[offset]
    offset += 1
    if first & 0x80:
        second = data[offset]
        offset += 1
        return ((first & 0x7F) << 8) | second, offset
    return first, offset


def _decode_len16(data: bytes, offset: int) -> Tuple[int, int]:
    value = struct.unpack_from("<H", data, offset)[0]
    offset += 2
    if value & 0x8000:
        low = struct.unpack_from("<H", data, offset)[0]
        offset += 2
        value = ((value & 0x7FFF) << 16) | low
    return value, offset


def _parse_string_pool(data: bytes, offset: int, header_size: int) -> List[str]:
    string_count, _style_count, flags, strings_start, _styles_start = struct.unpack_from(
        "<5I", data, offset + 8
    )
    utf8 = bool(flags & 0x0100)
    offsets = (
        struct.unpack_from(f"<{string_count}I", data, offset + header_size)
        if string_count
        else ()
    )
    base = offset + strings_start
    strings: List[str] = []
    for relative in offsets:
        cursor = base + relative
        if utf8:
            _char_length, cursor = _decode_len8(data, cursor)
            byte_length, cursor = _decode_len8(data, cursor)
            raw = data[cursor : cursor + byte_length]
            strings.append(raw.decode("utf-8", errors="replace"))
        else:
            char_length, cursor = _decode_len16(data, cursor)
            raw = data[cursor : cursor + char_length * 2]
            strings.append(raw.decode("utf-16-le", errors="replace"))
    return strings


def parse_android_manifest(data: bytes) -> Dict[str, Any]:
    """Extract package, versionCode and versionName from Android binary XML."""
    if len(data) < 8:
        raise VerificationError("AndroidManifest.xml is too short")
    chunk_type, header_size, total_size = struct.unpack_from("<HHI", data, 0)
    if chunk_type != RES_XML_TYPE:
        raise VerificationError("AndroidManifest.xml is not Android binary XML")
    end = min(len(data), total_size)
    offset = header_size
    strings: List[str] = []
    resource_ids: List[int] = []
    while offset + 8 <= end:
        child_type, child_header_size, child_size = struct.unpack_from(
            "<HHI", data, offset
        )
        if child_size < 8 or offset + child_size > end:
            raise VerificationError("Android binary XML contains an invalid chunk")
        if child_type == RES_STRING_POOL_TYPE:
            strings = _parse_string_pool(data, offset, child_header_size)
        elif child_type == RES_XML_RESOURCE_MAP_TYPE:
            count = (child_size - child_header_size) // 4
            resource_ids = list(
                struct.unpack_from(
                    f"<{count}I", data, offset + child_header_size
                )
                if count
                else ()
            )
        elif child_type == XMLElementChunk and strings:
            ext_offset = offset + child_header_size
            if ext_offset + 20 > end:
                raise VerificationError("Truncated start-element chunk")
            (
                _namespace,
                element_name_index,
                attribute_start,
                attribute_size,
                attribute_count,
                _id_index,
                _class_index,
                _style_index,
            ) = struct.unpack_from("<IIHHHHHH", data, ext_offset)
            element_name = (
                strings[element_name_index]
                if element_name_index < len(strings)
                else ""
            )
            if element_name == "manifest":
                attrs: Dict[str, Tuple[int, Any]] = {}
                attr_base = ext_offset + attribute_start
                for index in range(attribute_count):
                    attr_offset = attr_base + index * attribute_size
                    if attr_offset + 20 > end:
                        raise VerificationError("Truncated manifest attribute")
                    (
                        _ns_index,
                        name_index,
                        raw_value_index,
                        _typed_size,
                        _res0,
                        data_type,
                        data_value,
                    ) = struct.unpack_from("<IIIHBBI", data, attr_offset)
                    name = strings[name_index] if name_index < len(strings) else ""
                    resource_id = (
                        resource_ids[name_index]
                        if name_index < len(resource_ids)
                        else 0
                    )
                    value: Any = None
                    if data_type == TYPE_STRING:
                        string_index = (
                            data_value
                            if data_value < len(strings)
                            else raw_value_index
                        )
                        if string_index < len(strings):
                            value = strings[string_index]
                    elif data_type in (TYPE_INT_DEC, TYPE_INT_HEX):
                        value = data_value
                    elif (
                        raw_value_index != 0xFFFFFFFF
                        and raw_value_index < len(strings)
                    ):
                        value = strings[raw_value_index]
                    attrs[name] = (resource_id, value)
                package = attrs.get("package", (0, None))[1]
                version_code_value = attrs.get(
                    "versionCode", (0x0101021B, None)
                )[1]
                if version_code_value is None:
                    for name, (resource_id, value) in attrs.items():
                        if resource_id == 0x0101021B:
                            version_code_value = value
                            break
                version_name_value = attrs.get(
                    "versionName", (0x0101021C, None)
                )[1]
                if version_name_value is None:
                    for name, (resource_id, value) in attrs.items():
                        if resource_id == 0x0101021C:
                            version_name_value = value
                            break
                version_code: Optional[int] = None
                if isinstance(version_code_value, int):
                    version_code = version_code_value
                elif isinstance(version_code_value, str):
                    try:
                        version_code = int(version_code_value, 0)
                    except ValueError:
                        version_code = None
                return {
                    "package": package if isinstance(package, str) else None,
                    "versionCode": version_code,
                    "versionName": (
                        version_name_value
                        if isinstance(version_name_value, str)
                        else None
                    ),
                }
        offset += child_size
    raise VerificationError("AndroidManifest.xml does not contain a manifest element")


def verify_apk(
    apk_path: pathlib.Path,
    dist: Dict[str, Any],
    *,
    expected_package: Optional[str] = None,
    expected_version_code: Optional[int] = None,
    expected_version_name: Optional[str] = None,
) -> Dict[str, Any]:
    path = apk_path.resolve()
    if not path.is_file():
        raise VerificationError(f"APK not found: {path}")
    compiled: Dict[str, Dict[str, Any]] = {}
    remote_source_maps: List[str] = []
    manifest_bytes: Optional[bytes] = None
    index_text: Optional[str] = None
    try:
        with zipfile.ZipFile(path, "r") as archive:
            for info in sorted(archive.infolist(), key=lambda item: item.filename):
                name = info.filename
                if name.endswith("/"):
                    continue
                if name == "AndroidManifest.xml":
                    manifest_bytes = archive.read(info)
                if name.startswith(APK_REMOTE_PREFIX) and _is_source_map(name):
                    remote_source_maps.append(name)
                if not name.startswith(APK_COMPILED_PREFIX):
                    continue
                relative = name[len(APK_COMPILED_PREFIX) :]
                if _is_source_map(relative):
                    remote_source_maps.append(name)
                    continue
                if relative in compiled:
                    raise VerificationError(
                        f"APK {path.name} contains duplicate entry: {name}"
                    )
                compiled[relative] = _sha256_zip_entry(archive, info)
                if relative == "index.html":
                    index_text = archive.read(info).decode(
                        "utf-8", errors="replace"
                    )
    except (OSError, zipfile.BadZipFile) as exc:
        raise VerificationError(f"Cannot read APK {path}: {exc}") from exc
    if remote_source_maps:
        raise VerificationError(
            f"APK {path.name} contains remote source maps: "
            + ", ".join(sorted(set(remote_source_maps)))
        )
    wasms = _check_required_bundle(
        compiled,
        f"APK {path.name} web assets",
        require_index_reference=True,
        index_text=index_text,
    )
    _compare_records(dist["files"], compiled, f"APK {path.name} web assets")
    if wasms != dist["wasms"]:
        raise VerificationError(
            f"APK {path.name} wasm list does not match productionExecutable"
        )
    manifest_info: Optional[Dict[str, Any]] = None
    manifest_error: Optional[str] = None
    if manifest_bytes is None:
        manifest_error = "APK has no AndroidManifest.xml"
    else:
        try:
            manifest_info = parse_android_manifest(manifest_bytes)
        except (VerificationError, struct.error, IndexError, ValueError) as exc:
            manifest_error = str(exc)
    if manifest_error and (
        expected_package is not None
        or expected_version_code is not None
        or expected_version_name is not None
    ):
        raise VerificationError(
            f"Cannot verify APK {path.name} identity: {manifest_error}"
        )
    if expected_package is not None:
        actual_package = (manifest_info or {}).get("package")
        if actual_package != expected_package:
            raise VerificationError(
                f"APK {path.name} package mismatch: {actual_package!r} != {expected_package!r}"
            )
    if expected_version_code is not None:
        actual_code = (manifest_info or {}).get("versionCode")
        if actual_code != expected_version_code:
            raise VerificationError(
                f"APK {path.name} versionCode mismatch: {actual_code!r} != {expected_version_code!r}"
            )
    if expected_version_name is not None:
        actual_name = (manifest_info or {}).get("versionName")
        if actual_name != expected_version_name:
            raise VerificationError(
                f"APK {path.name} versionName mismatch: {actual_name!r} != {expected_version_name!r}"
            )
    return {
        "path": str(path),
        "package": (manifest_info or {}).get("package"),
        "versionCode": (manifest_info or {}).get("versionCode"),
        "versionName": (manifest_info or {}).get("versionName"),
        "manifestError": manifest_error,
        "wasmFiles": [
            {
                "name": name,
                "bytes": compiled[name]["bytes"],
                "sha256": compiled[name]["sha256"],
            }
            for name in wasms
        ],
        "fileCount": len(compiled),
    }


def _write_json(path: pathlib.Path, payload: Any) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(payload, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )


def run(args: argparse.Namespace) -> Dict[str, Any]:
    repo_root = args.repo_root.resolve()
    dist_dir = (
        args.dist_dir.resolve()
        if args.dist_dir is not None
        else repo_root / DEFAULT_DIST_RELATIVE
    )
    dist = scan_dist(dist_dir, reject_source_maps=args.reject_dist_sourcemaps)
    if dist["sourceMaps"]:
        print(
            "[WARN] productionExecutable contains source maps excluded from the "
            "runtime manifest: "
            + ", ".join(dist["sourceMaps"]),
            file=sys.stderr,
        )
    manifest = build_manifest(dist)
    if args.expected_manifest is not None:
        expected_path = args.expected_manifest.resolve()
        try:
            expected_manifest = json.loads(expected_path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError) as exc:
            raise VerificationError(
                f"Cannot read expected manifest {expected_path}: {exc}"
            ) from exc
        verify_manifest(dist, expected_manifest)
    if args.manifest_out is not None:
        _write_json(args.manifest_out.resolve(), manifest)
    report: Dict[str, Any] = {
        "schemaVersion": SCHEMA_VERSION,
        "dist": {
            "path": dist["path"],
            "fileCount": len(dist["files"]),
            "wasmFiles": [
                {
                    "name": name,
                    "bytes": dist["files"][name]["bytes"],
                    "sha256": dist["files"][name]["sha256"],
                }
                for name in dist["wasms"]
            ],
            "excludedSourceMaps": dist["sourceMaps"],
        },
        "appAssets": [],
        "apks": [],
    }
    for path in args.app_assets_dir:
        report["appAssets"].append(verify_app_assets(path, dist))
    for path in args.apk:
        report["apks"].append(
            verify_apk(
                path,
                dist,
                expected_package=args.expected_package,
                expected_version_code=args.expected_version_code,
                expected_version_name=args.expected_version_name,
            )
        )
    if args.report_out is not None:
        _write_json(args.report_out.resolve(), report)
    return report


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--repo-root",
        type=pathlib.Path,
        default=pathlib.Path(__file__).resolve().parents[1],
        help="Repository root used for the default distribution path.",
    )
    parser.add_argument(
        "--dist-dir",
        type=pathlib.Path,
        help="Production Wasm distribution directory.",
    )
    parser.add_argument(
        "--manifest-out",
        type=pathlib.Path,
        help="Write a deterministic SHA-256 manifest for runtime distribution files.",
    )
    parser.add_argument(
        "--expected-manifest",
        type=pathlib.Path,
        help="Verify productionExecutable against a previously written manifest.",
    )
    parser.add_argument(
        "--report-out",
        type=pathlib.Path,
        help="Write a JSON verification report.",
    )
    parser.add_argument(
        "--app-assets-dir",
        type=pathlib.Path,
        action="append",
        default=[],
        help="Verify packaged app web assets (for example app/build/generated/remoteWebAssets/remote/compiled).",
    )
    parser.add_argument(
        "--apk",
        type=pathlib.Path,
        action="append",
        default=[],
        help="Verify an APK against the production distribution; may be repeated.",
    )
    parser.add_argument("--expected-package")
    parser.add_argument("--expected-version-code", type=int)
    parser.add_argument("--expected-version-name")
    parser.add_argument(
        "--reject-dist-sourcemaps",
        action="store_true",
        help="Fail if productionExecutable still contains Gradle source map files.",
    )
    return parser


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if (
        args.expected_package is not None
        or args.expected_version_code is not None
        or args.expected_version_name is not None
    ) and not args.apk:
        parser.error("Package identity checks require at least one --apk")
    try:
        report = run(args)
    except VerificationError as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    print(
        "Verified production bundle: "
        f"files={report['dist']['fileCount']} "
        f"wasms={len(report['dist']['wasmFiles'])}"
    )
    for wasm in report["dist"]["wasmFiles"]:
        print(
            f"  wasm {wasm['name']} bytes={wasm['bytes']} sha256={wasm['sha256']}"
        )
    for item in report["appAssets"]:
        print(f"Verified packaged app assets: {item['path']}")
    for item in report["apks"]:
        identity = (
            f"package={item['package']} versionCode={item['versionCode']} "
            f"versionName={item['versionName']}"
        )
        print(f"Verified APK web bundle: {item['path']} ({identity})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
