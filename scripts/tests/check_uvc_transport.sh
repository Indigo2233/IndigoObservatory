#!/usr/bin/env bash
# Linux host test. Run after assembleDebug so the headers come from the same
# hash-checked libuvc source and generated config as the ARM64 library.
set -euo pipefail
cd "$(dirname "$0")/../.."
builds=(app/.cxx/Debug/*/arm64-v8a/uvc/libuvc/libuvc_config.h)
if [[ -z ${1:-} && ${#builds[@]} != 1 ]]; then
    echo 'Pass the ARM64 CMake build directory to select one of the debug builds.' >&2
    exit 1
fi
build=${1:-${builds[0]%/uvc/libuvc/libuvc_config.h}}
apk=${2:-app/build/outputs/apk/debug/app-debug.apk}
out=out/uvc-test
mkdir -p "$out"
cargo build --manifest-path app/src/main/rust/uvc_diagnostic/Cargo.toml \
    --release --locked --offline --target-dir "$out"
common=(-std=c++17 -Wall -Wextra -Werror -Iapp/src/main/cpp/uvc
    -I"$build/uvc" -I"$build/_deps/indigo_libuvc-src/include" -Iapp/src/main/cpp/qhyccd/libusb-1.0
    -DLIBUVC_NUM_TRANSFER_BUFS=16 -DLIBUVC_PACKETS_PER_TRANSFER_MAX=8)
g++ "${common[@]}" scripts/tests/uvc_controls_test.cpp app/src/main/cpp/uvc/uvc_controls.cpp \
    -o "$out/uvc_controls_test"
timeout 10 "$out/uvc_controls_test"
g++ "${common[@]}" scripts/tests/uvc_transport_test.cpp app/src/main/cpp/uvc/uvc_{transport,settings,controls}.cpp \
    "$out/release/libuvc_diagnostic.a" -Wl,--wrap=libusb_init -pthread -ldl -o "$out/uvc_transport_test"
timeout 10 "$out/uvc_transport_test"

lib=libindigo_uvc_jni.so
unzip -p "$apk" "lib/arm64-v8a/$lib" >"$out/$lib"
readelf -Wd "$out/$lib" >"$out/dependencies.txt"
readelf -W --dyn-syms "$out/$lib" >"$out/symbols.txt"
grep -F '(SONAME)' "$out/dependencies.txt" | grep -F "[$lib]"
grep -F '(NEEDED)' "$out/dependencies.txt" | grep -F '[libusb1.0.so]'
if grep '(NEEDED)' "$out/dependencies.txt" | grep -Ev '\[lib(c|m|log|dl|usb1\.0)\.so\]'; then
    echo 'Unexpected UVC dependency' >&2
    exit 1
fi
exports=$(awk '$7 != "UND" && $1 ~ /^[0-9]+:/ { print $8 }' "$out/symbols.txt" | LC_ALL=C sort)
prefix=Java_com_indigo_mobileobservatory_camera_uvc_UvcNative
[[ "$exports" == "$(printf '%s\n' "${prefix}_"{brightness,burstAdd,burstFinish,exposurePlan,guideExposurePlan,guidePrimeUs,guideReuseBlocker,linearFrame,luma,preview,run})" ]]
unzip -p "$apk" lib/arm64-v8a/libusb1.0.so | cmp - app/src/main/jniLibs/arm64-v8a/libusb1.0.so
grep -E ' UND libusb_init_context$' "$out/symbols.txt"
grep -E ' UND libusb_wrap_sys_device$' "$out/symbols.txt"
if grep -E ' UND (libusb_(init|set_option)$|uvc_)' "$out/symbols.txt"; then
    echo 'Unexpected USB initialization or external libuvc symbol' >&2
    exit 1
fi
printf 'Verified ARM64 UVC linkage to QHY libusb with exports\n%s\n' "$exports"
