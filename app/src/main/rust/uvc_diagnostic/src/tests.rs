use super::*;

#[test]
fn mean_receipt_interval_excludes_the_startup_drain_and_first_frame() {
    assert_eq!(uvc_diag_mean_period_us(1_000, 4_090_001_000, 11), 409_000);
    assert_eq!(uvc_diag_mean_period_us(1, 1_000_000_001, 2), 1_000_000);
    for (start, end, n) in [(0, 1, 0), (0, 1, 1), (1, 1, 2), (2, 1, 3), (-1, 2, 3)] {
        assert_eq!(uvc_diag_mean_period_us(start, end, n), -1);
    }
}

#[test]
fn first_still_luma_preserves_gray_and_handles_decoded_color() {
    let mut out = UvcBrightness::default();
    let gray = [0xff00_0000, 0xff40_4040, 0xffff_ffff];
    let color = [0xffff_0000, 0xff00_ff00, 0xff00_00ff];
    // SAFETY: All accepted lengths refer to valid disjoint slices. Invalid
    // lengths and null buffers must be rejected before any access.
    unsafe {
        assert_eq!(uvc_diag_brightness(gray.as_ptr(), 3, &mut out), 1);
        assert_eq!((out.mean, out.low, out.high), (319.0 / 3.0, 0, 255));
        assert_eq!(uvc_diag_brightness(color.as_ptr(), 3, &mut out), 1);
        assert_eq!((out.mean, out.low, out.high), (85.0, 29, 150));
        assert_eq!(uvc_diag_brightness(ptr::null(), 1, &mut out), 0);
        assert_eq!(uvc_diag_brightness(gray.as_ptr(), 0, &mut out), 0);
        assert_eq!(uvc_diag_brightness(gray.as_ptr(), usize::MAX, &mut out), 0);
        assert_eq!(uvc_diag_brightness(gray.as_ptr(), 1, ptr::null_mut()), 0);
    }
}

#[test]
fn preview_converts_decoded_argb_to_one_luma_byte_per_pixel() {
    let argb = [
        0xff00_0000,
        0xff40_4040,
        0xffff_ffff,
        0xffff_0000,
        0xff00_ff00,
        0xff00_00ff,
    ];
    let mut out = [99; 7];
    // SAFETY: Valid lengths fit the disjoint arrays. The null and invalid
    // lengths must be rejected before either pointer is accessed.
    unsafe {
        assert_eq!(
            uvc_diag_luma(argb.as_ptr(), argb.len(), out.as_mut_ptr()),
            1
        );
        assert_eq!(uvc_diag_luma(ptr::null(), 1, out.as_mut_ptr()), 0);
        assert_eq!(uvc_diag_luma(argb.as_ptr(), 1, ptr::null_mut()), 0);
        for count in [0, 4096 * 3072 + 1, usize::MAX] {
            assert_eq!(uvc_diag_luma(argb.as_ptr(), count, out.as_mut_ptr()), 0);
        }
    }
    assert_eq!(out, [0, 64, 255, 76, 150, 29, 99]);
}

#[test]
fn decoded_mjpeg_rgb24_preserves_channel_order_and_discards_alpha() {
    let input = [0xff12_3456, 0x80ff_0000, 0xff00_ff00, 0xff00_00ff];
    let mut out = [99; 13];
    // SAFETY: Valid sizes refer to disjoint buffers. Invalid counts are rejected first.
    let pack = |count, dst, cap| unsafe { uvc_diag_argb_rgb24(input.as_ptr(), count, dst, cap) };
    for count in [0, 4096 * 3072 + 1, usize::MAX] {
        assert_eq!(pack(count, out.as_mut_ptr(), out.len()), 0);
    }
    assert_eq!(pack(4, ptr::null_mut(), 12), 0);
    assert_eq!(pack(4, out.as_mut_ptr(), 11), 0);
    assert_eq!(out, [99; 13]);
    assert_eq!(pack(4, out.as_mut_ptr(), 12), 1);
    assert_eq!(out, [0x12, 0x34, 0x56, 255, 0, 0, 0, 255, 0, 0, 0, 255, 99]);
}

#[test]
fn yuyv_rgb24_shares_chroma_expands_video_range_and_skips_row_padding() {
    // Black, white, red, blue, and a pair with shared blue chroma but different Y.
    let input = [
        16, 128, 235, 128, 81, 90, 81, 240, 0, 1, 2, 3, 41, 240, 90, 110, 0, 128, 255, 128,
    ];
    let mut out = [99; 25];
    // SAFETY: The source omits the final row padding. Output has a guard byte.
    let result = unsafe {
        uvc_diag_rgb24(
            input.as_ptr(),
            input.len(),
            4,
            2,
            12,
            4,
            out.as_mut_ptr(),
            out.len(),
        )
    };
    assert_eq!(result, 1);
    assert_eq!(
        out,
        [
            0, 0, 0, 255, 255, 255, 254, 0, 0, 254, 0, 0, 0, 0, 255, 57, 57, 255, 0, 0, 0, 255,
            255, 255, 99
        ]
    );
}

#[test]
fn yuyv_rgb24_uses_the_negotiated_matrix_or_bt601_fallback() {
    let input = [100, 161, 100, 76];
    for (matrix, expected) in [
        (1, [5, 118, 168]),  // 709
        (2, [15, 127, 165]), // FCC
        (5, [5, 118, 166]),  // 240M
        (3, [15, 127, 164]),
        (4, [15, 127, 164]),
        (0, [15, 127, 164]),
        (-1, [15, 127, 164]),
        (255, [15, 127, 164]),
    ] {
        let mut out = [0; 6];
        // SAFETY: One packed YUYV pair and two disjoint output pixels.
        let result =
            unsafe { uvc_diag_rgb24(input.as_ptr(), 4, 2, 1, 0, matrix, out.as_mut_ptr(), 6) };
        assert_eq!(result, 1);
        assert_eq!(out, expected.repeat(2).as_slice(), "matrix {matrix}");
    }
}

#[test]
fn invalid_yuyv_rgb24_rejects_the_entire_frame_before_writing() {
    let input = [128; 16];
    let mut out = [99; 12];
    // SAFETY: Both slices cover the supplied lengths. Null buffers and invalid
    // geometry must fail before any access.
    let convert = |src, len, w, h, stride, dst, cap| unsafe {
        uvc_diag_rgb24(src, len, w, h, stride, 1, dst, cap)
    };
    let src = input.as_ptr();
    let dst = out.as_mut_ptr();
    assert_eq!(convert(ptr::null(), 8, 2, 2, 4, dst, 12), 0);
    assert_eq!(convert(src, 8, 2, 2, 4, ptr::null_mut(), 12), 0);
    assert_eq!(convert(src, 8, 2, 2, 4, dst, 11), 0);
    for (w, h, stride, len) in [
        (1, 2, 2, 4),
        (u32::MAX, 2, 4, 8),
        (2, 0, 4, 8),
        (2, 2, usize::MAX, 8),
        (2, 2, 3, 6),
        (2, 2, 6, 9),
        (2, 2, 0, 9),
    ] {
        assert_eq!(convert(src, len, w, h, stride, dst, 12), 0);
    }
    assert_eq!(out, [99; 12]);
}

fn frame(format: u32, stride: usize, bytes: &[u8], out: Option<&mut [u8]>) -> usize {
    let (output, capacity) = out.map_or((ptr::null_mut(), 0), |b| (b.as_mut_ptr(), b.len()));
    // SAFETY: The slices are valid and disjoint until the call returns.
    unsafe {
        uvc_diag_frame(
            format,
            2,
            2,
            stride,
            bytes.as_ptr(),
            bytes.len(),
            output,
            capacity,
        )
    }
}

#[test]
fn ranks_only_advertised_modes_without_rounding_discrete_rates() {
    let modes = [
        (MONO8, 1920, 1080, 333_333),
        (YUYV, 640, 480, 333_333),
        (MJPEG, 640, 480, 666_666),
        (MONO8, 640, 480, 100_000),
        (YUYV, 640, 480, 625_001),
    ];
    let best = modes
        .iter()
        .min_by_key(|&&(f, w, h, t)| uvc_diag_score(f, w, h, t));
    assert_eq!(best, Some(&modes[4]));
    assert!(uvc_diag_score(MONO8, 640, 480, 333_333) < uvc_diag_score(YUYV, 640, 480, 333_333));
}

#[test]
fn preview_prefers_near_30_fps_on_the_exact_descriptor_grid() {
    let score = uvc_preview_score(MJPEG, 1920, 1080, 333_333);
    for other in [
        uvc_preview_score(MJPEG, 1920, 1080, 166_666),
        uvc_preview_score(MJPEG, 1920, 1080, 2_000_000),
        uvc_preview_score(YUYV, 1920, 1080, 333_333),
        uvc_preview_score(MJPEG, 640, 480, 333_333),
    ] {
        assert!(score < other);
    }
    assert_eq!(uvc_preview_score(MJPEG, 0, 1080, 333_333), u64::MAX);
    assert_eq!(
        uvc_preview_interval(166_666, 2_000_000, 166_666, 666_664),
        333_332
    );
    assert_eq!(uvc_preview_interval(200_000, 400_000, 0, 380_000), 380_000);
    assert_eq!(uvc_preview_interval(0, 400_000, 100, 380_000), 0);
}

#[test]
fn rejects_unsupported_or_oversized_modes_before_negotiation() {
    for (f, w, h, t) in [
        (4, 640, 480, FPS_30),
        (MONO8, 0, 1, FPS_30),
        (MONO8, 1, 0, FPS_30),
        (YUYV, 639, 480, FPS_30),
        (MJPEG, u32::MAX, 1, FPS_30),
        (MONO8, 1, u32::MAX, FPS_30),
        (YUYV, 4096, 3072, FPS_30),
        (MJPEG, 640, 480, 0),
        (MJPEG, 640, 480, 1),
        (MJPEG, 640, 480, 999),
        (MJPEG, 640, 480, 50_000_001),
        (MJPEG, 640, 480, u32::MAX),
    ] {
        assert_eq!(uvc_diag_score(f, w, h, t), u64::MAX);
    }
    assert_ne!(uvc_diag_score(MJPEG, 640, 480, 1_000), u64::MAX);
    assert_ne!(uvc_diag_score(MJPEG, 640, 480, 50_000_000), u64::MAX);
}

#[test]
fn continuous_choice_respects_step_default_and_endpoints() {
    assert_eq!(
        uvc_diag_interval(300_000, 800_000, 50_000, 500_000),
        500_000
    );
    assert_eq!(
        uvc_diag_interval(300_000, 800_000, 50_000, 500_001),
        650_000
    );
    assert_eq!(uvc_diag_interval(800_000, 900_000, 1, 0), 800_000);
    assert_eq!(uvc_diag_interval(1, 300_000, 10, 0), 299_991);
    assert_eq!(uvc_diag_interval(200_000, 900_000, 500_000, 0), 700_000);
    assert_eq!(uvc_diag_interval(1, u32::MAX, u32::MAX, 0), 1);
    assert_eq!(uvc_diag_interval(0, 800_000, 1, 0), 0);
    assert_eq!(uvc_diag_interval(2, 1, 1, 0), 0);
    assert_eq!(uvc_diag_interval(5, 5, 0, 0), 5);
    assert_eq!(uvc_diag_interval(1, 10, 0, 6), 6);
    assert_eq!(uvc_diag_interval(1, 10, 0, 11), 0);
}

#[test]
fn packed_mono_and_padded_yuyv_copy_only_luma_to_opaque_pixels() {
    let expected = [
        0, 0, 0, 255, 31, 31, 31, 255, 48, 48, 48, 255, 255, 255, 255, 255,
    ];
    let mut output = [0u8; 16];
    let src = [0, 31, 48, 255];
    assert_eq!(frame(MONO8, 0, &src, None), 16);
    assert_eq!(frame(MONO8, 0, &src, Some(&mut output)), 16);
    assert_eq!(output, expected);
    let packed = [0, 128, 31, 128, 7, 9, 48, 180, 255, 165, 7, 9];
    for len in [10, 12] {
        output.fill(0);
        assert_eq!(frame(YUYV, 6, &packed[..len], Some(&mut output)), 16);
        assert_eq!(output, expected);
    }
}

#[test]
fn preview_uses_only_visible_luma_and_validates_before_writing() {
    for (format, stride, bytes) in [
        (MONO8, 0, &[11, 22, 33, 44][..]),
        (MONO8, 3, &[11, 22, 99, 33, 44]),
        (YUYV, 6, &[11, 123, 22, 127, 200, 201, 33, 22, 44, 55]),
    ] {
        let mut out = [99; 5];
        // SAFETY: Passed sizes are bounded by each array. A null output only sizes.
        let convert = |len, dst, cap| unsafe {
            uvc_diag_preview_frame(format, 2, 2, stride, bytes.as_ptr(), len, dst, cap)
        };
        assert_eq!(convert(bytes.len(), ptr::null_mut(), 0), 4);
        assert_eq!(convert(bytes.len() - 1, out.as_mut_ptr(), 4), 0);
        assert_eq!(convert(bytes.len(), out.as_mut_ptr(), 3), 0);
        assert_eq!(out, [99; 5]);
        assert_eq!(convert(bytes.len(), out.as_mut_ptr(), 4), 4);
        assert_eq!(out, [11, 22, 33, 44, 99]);
    }
}

#[test]
fn invalid_frame_or_short_destination_never_writes_partial_pixels() {
    let mut guard = [99; 16];
    for (f, stride, len) in [
        (0, 0, 4),
        (MONO8, 1, 4),
        (MONO8, usize::MAX, 4),
        (MONO8, 0, 5),
        (YUYV, 4, 7),
        (YUYV, 6, 9),
        (YUYV, 6, 13),
        (YUYV, 0, 0),
    ] {
        assert_eq!(frame(f, stride, &[128; 16][..len], Some(&mut guard)), 0);
    }
    assert_eq!(frame(MONO8, 0, &[128; 4], Some(&mut guard[..15])), 0);
    assert_eq!(guard, [99; 16]);
    // SAFETY: A null input is rejected without dereferencing it.
    assert_eq!(
        unsafe { uvc_diag_frame(MONO8, 2, 2, 0, ptr::null(), 4, ptr::null_mut(), 0) },
        0
    );
}

// Structural fixture only. The Android decoder checks JPEG coding tables
// and actual pixel data. APP data includes an embedded marker-like pair.
const JPEG: &[u8] = &[
    0xff, 0xd8, 0xff, 0xe0, 0, 4, 0xff, 0xd9, 0xff, 0xc0, 0, 17, 8, 0, 2, 0, 2, 3, 1, 0x22, 0, 2,
    0x11, 1, 3, 0x11, 1, 0xff, 0xda, 0, 12, 3, 1, 0, 2, 0x11, 3, 0x11, 0, 63, 0, 99, 0xff, 0, 0xff,
    0xd0, 88, 0xff, 0xd9,
];

#[test]
fn mjpeg_preserves_compressed_bytes_and_removes_trailing_padding() {
    let mut padded = JPEG.to_vec();
    padded.extend([0, 0]);
    assert_eq!(frame(MJPEG, 0, &padded, None), JPEG.len());
    let mut output = vec![0; JPEG.len()];
    assert_eq!(frame(MJPEG, 0, &padded, Some(&mut output)), JPEG.len());
    assert_eq!(output, JPEG);
    assert_eq!(frame(MJPEG, 0, JPEG, Some(&mut output[..3])), 0);
    // SAFETY: Input lies within padded. Null destination validates without copying.
    let preview_size = |len| unsafe {
        uvc_diag_preview_frame(MJPEG, 2, 2, 0, padded.as_ptr(), len, ptr::null_mut(), 0)
    };
    assert_eq!(preview_size(padded.len()), JPEG.len());
    assert_eq!(preview_size(JPEG.len() - 1), 0);
}

#[test]
fn mjpeg_requires_complete_scan_matching_dimensions_and_eight_bits() {
    for len in 0..JPEG.len() {
        assert_eq!(frame(MJPEG, 0, &JPEG[..len], None), 0);
    }
    for (offset, value) in [
        (0, 0),
        (5, 1),
        (9, 0xc2),
        (11, 255),
        (12, 12),
        (14, 1),
        (16, 3),
        (28, 0xd9),
    ] {
        let mut corrupt = JPEG.to_vec();
        corrupt[offset] = value;
        assert_eq!(frame(MJPEG, 0, &corrupt, None), 0);
    }
    let joined = [&JPEG[..JPEG.len() - 2], JPEG].concat();
    assert_eq!(frame(MJPEG, 0, &joined, None), 0);
}

// C ABI values from uvc_diagnostic.h, independent of the implementation.
const EXPOSURE: u32 = 1;
const GAIN: u32 = 2;
const TRIAL_EXPOSURE: u32 = 3;
const PREVIEW_LONG_EXPOSURE: u32 = 4;
const INVALID: i32 = -1;
const UNSUPPORTED: i32 = -2;
const RANGE: i64 = -3;
const TOO_LONG: i32 = -4;
const EXACT: i32 = 0;
const ROUNDED: i32 = 1;
const MISMATCH: i32 = 2;

#[test]
fn absolute_exposure_uses_unsigned_100us_units_and_checks_both_interval_limits() {
    assert_eq!(uvc_diag_exposure_us(1), 100);
    assert_eq!(uvc_diag_exposure_us(1_000), 100_000);
    assert_eq!(uvc_diag_exposure_us(4_294_967_295), 429_496_729_500);
    for invalid in [i64::MIN, -1, 0, 4_294_967_296, i64::MAX] {
        assert_eq!(uvc_diag_exposure_us(invalid), -1);
    }
    assert_eq!(uvc_diag_fits(-1, FPS_30), 1);
    assert_eq!(uvc_diag_fits(33_333, FPS_30), 1);
    assert_eq!(uvc_diag_fits(33_334, FPS_30), 0);
    assert_eq!(uvc_diag_fits(100, 1_000), 1);
    assert_eq!(uvc_diag_fits(5_000_000, 50_000_000), 1);
    for invalid in [i64::MIN, -2, 0, 99, 5_000_001, i64::MAX] {
        assert_eq!(uvc_diag_fits(invalid, 50_000_000), 0);
    }
    for invalid in [0, 1, 999, 50_000_001, u32::MAX] {
        assert_eq!(uvc_diag_fits(-1, invalid), 0);
        assert_eq!(uvc_diag_wait_ns(invalid, -1), -1);
        assert_eq!(uvc_diag_timeout_ns(invalid), -1);
    }
}

#[test]
fn one_rounding_from_the_minimum_handles_midpoints_and_unaligned_maxima() {
    // 300, 700, 1,100 and 1,500 us are legal. Rounding to 100 us
    // before considering the grid would incorrectly promote 499 to 700.
    for (request, raw) in [(300, 3), (499, 3), (500, 7), (1_299, 11), (1_700, 15)] {
        assert_eq!(uvc_diag_target(EXPOSURE, request, 3, 17, 4, FPS_30), raw);
    }
    for request in [i64::MIN, -1, 0, 299, 1_701, i64::MAX] {
        assert_eq!(uvc_diag_target(EXPOSURE, request, 3, 17, 4, FPS_30), RANGE);
    }
    // Both the original request and the rounded target must fit.
    for request in [500, 499] {
        let interval = if request == 500 { 6_000 } else { 4_980 };
        assert_eq!(
            uvc_diag_target(EXPOSURE, request, 3, 17, 4, interval),
            i64::from(TOO_LONG)
        );
    }
    assert_eq!(
        uvc_diag_target(EXPOSURE, 300, 3, 17, 4, 0),
        i64::from(INVALID)
    );
}

#[test]
fn gain_is_native_and_control_limits_must_fit_their_wire_width() {
    assert_eq!(uvc_diag_target(GAIN, 0, 0, 65535, -1, 0), 0);
    assert_eq!(uvc_diag_target(GAIN, 65535, 0, 65535, 1, 0), 65535);
    assert_eq!(uvc_diag_target(GAIN, 7, 2, 20, 3, 0), 8);
    assert_eq!(uvc_diag_target(GAIN, 7, 7, 7, 1, 0), 7);
    assert_eq!(uvc_diag_target(GAIN, -1, 0, 65535, 1, 0), RANGE);
    assert_eq!(uvc_diag_target(GAIN, 65536, 0, 65535, 1, 0), RANGE);
    for (kind, min, max, step) in [
        (0, 1, 100, 1),
        (GAIN, -2, 100, 1),
        (GAIN, 11, 10, 1),
        (GAIN, 0, 65536, 1),
        (GAIN, 0, 100, 65536),
        (EXPOSURE, 0, 100, 1),
        (EXPOSURE, 1, 4_294_967_296, 1),
        (EXPOSURE, 1, 100, 0),
        (EXPOSURE, 1, 100, -2),
        (EXPOSURE, 1, 100, i64::MAX),
    ] {
        assert_eq!(
            uvc_diag_target(kind, 100, min, max, step, FPS_30),
            i64::from(INVALID)
        );
    }
    for (min, max) in [(-1, -1), (-1, 100), (1, -1)] {
        assert_eq!(
            uvc_diag_target(GAIN, 7, min, max, 1, FPS_30),
            i64::from(UNSUPPORTED)
        );
    }
}

#[test]
fn readback_requires_confirmation_even_when_the_step_is_unavailable() {
    let result = |us, raw| uvc_diag_readback(EXPOSURE, us, 5, 500, -1, FPS_30, raw);
    assert_eq!(result(10_000, 100), EXACT);
    assert_eq!(result(10_050, 101), ROUNDED);
    assert_eq!(result(10_050, 100), MISMATCH);
    assert_eq!(result(10_050, -1), UNSUPPORTED);
    assert_eq!(result(10_050, 4), INVALID);
    assert_eq!(result(10_050, 501), INVALID);
    assert_eq!(result(10_050, 334), TOO_LONG);
    assert_eq!(result(40_000, 400), TOO_LONG);
    assert_eq!(uvc_diag_readback(GAIN, 7, 2, 20, 3, 0, 8), ROUNDED);
    assert_eq!(uvc_diag_readback(GAIN, 7, 2, 20, 3, 0, 5), MISMATCH);
    assert_eq!(uvc_diag_readback(GAIN, 7, 2, 20, -1, 0, 7), EXACT);
}

#[test]
fn exposure_policy_honors_supported_modes_and_manual_or_auto_only_cameras() {
    assert_eq!(uvc_diag_ae(0, -1, -1), 0);
    assert_eq!(uvc_diag_ae(1, 2, 15), 1);
    assert_eq!(uvc_diag_ae(2, 4, 15), 2);
    assert_eq!(uvc_diag_ae(1, 2, 6), 4);
    assert_eq!(uvc_diag_ae(2, 1, 9), 8);
    assert_eq!(uvc_diag_ae(1, 8, 10), UNSUPPORTED);
    assert_eq!(uvc_diag_ae(2, 1, 5), UNSUPPORTED);
    assert_eq!(uvc_diag_ae(1, -1, 3), UNSUPPORTED);
    assert_eq!(uvc_diag_ae(1, 2, 0), UNSUPPORTED);
    assert_eq!(uvc_diag_ae(1, 4, -1), 4);
    assert_eq!(uvc_diag_ae(2, 8, -1), 8);
    assert_eq!(uvc_diag_ae(1, 8, -1), 1);
    assert_eq!(uvc_diag_ae(2, 1, -1), 2);
    for (policy, current, mask) in [(3, 1, 3), (1, 3, 3), (2, 0, -1), (2, 1, 16)] {
        assert_eq!(uvc_diag_ae(policy, current, mask), INVALID);
    }
}

#[test]
fn longer_exposures_require_covering_modes_from_the_m1_camera_descriptors() {
    // Relevant YUY2 modes and intervals in the owner's 05E3:F12B log.
    let advertised = [
        (640, 480, 333_333),
        (640, 480, 666_666),
        (1024, 768, 666_666),
        (1024, 768, 1_000_000),
        (1280, 720, 1_000_000),
        (1280, 720, 2_000_000),
        (1280, 800, 2_000_000),
        (1920, 1080, 2_000_000),
    ];
    let best = |request| {
        advertised
            .into_iter()
            .filter(|&(_, _, t)| uvc_diag_fits(request, t) == 1)
            .min_by_key(|&(w, h, t)| uvc_diag_score(YUYV, w, h, t))
    };
    assert_eq!(best(10_000), Some((640, 480, 666_666)));
    assert_eq!(best(100_000), Some((1024, 768, 1_000_000)));
    assert_eq!(best(200_000), Some((1280, 720, 2_000_000)));
    assert_eq!(best(500_000), None);
}

#[test]
fn trial_prefers_the_longest_supported_modes_of_each_test_camera() {
    let best = |modes: &[(u32, u32, u32, u32)]| {
        modes
            .iter()
            .copied()
            .min_by_key(|&(f, w, h, t)| uvc_diag_trial_score(f, w, h, t))
    };
    let imx662 = [
        (MJPEG, 640, 480, 666_666),
        (YUYV, 1024, 768, 1_000_000),
        (YUYV, 1920, 1080, 2_000_000),
        (YUYV, 1280, 800, 2_000_000),
        (YUYV, 1280, 720, 2_000_000),
    ];
    let imx290 = [
        (YUYV, 640, 480, 333_333),
        (MJPEG, 1920, 1080, 666_666),
        (MJPEG, 640, 480, 666_666),
        (0, 640, 480, 2_000_000), // Unsupported H.264
    ];
    assert_eq!(best(&imx662), Some(imx662[4]));
    assert_eq!(best(&imx290), Some(imx290[2]));
    assert_eq!(uvc_diag_trial_score(0, 640, 480, 2_000_000), u64::MAX);
    assert_eq!(uvc_diag_trial_score(YUYV, 639, 480, 2_000_000), u64::MAX);
    assert_eq!(uvc_diag_trial_score(MJPEG, 640, 480, u32::MAX), u64::MAX);
}

#[test]
fn trial_continuous_period_stays_on_the_advertised_grid() {
    let choose = uvc_diag_trial_interval;
    assert_eq!(choose(300_001, 2_000_000, 50_000, 500_001), 1_950_001);
    assert_eq!(choose(300_001, 2_000_000, 0, 500_001), 500_001);
    assert_eq!(choose(300_001, 2_000_000, 0, 0), 0);
    assert_eq!(choose(2_000_000, 2_000_000, 0, 0), 2_000_000);
    assert_eq!(choose(2_000_000, 300_001, 1, 0), 0);
    assert_eq!(choose(0, u32::MAX, 1, 0), 0);
    assert_eq!(choose(1, u32::MAX, u32::MAX, 0), 0);
    assert_eq!(choose(1, u32::MAX, 1, 0), MAX_INTERVAL_100NS);
    assert_eq!(choose(1, u32::MAX, 0, u32::MAX), 0);
}

#[test]
fn exceeding_the_period_requires_a_trial_preset_and_exact_known_control_grid() {
    let target = |us, min, max, step| uvc_diag_target(TRIAL_EXPOSURE, us, min, max, step, 666_666);
    for us in [500_000, 1_000_000] {
        assert_eq!(uvc_diag_trial_valid(us), 1);
        assert_eq!(target(us, 1, 10_000, 1), us / 100);
        assert_eq!(target(us, 2, 10_000, 2), us / 100);
        assert_eq!(target(us, 1, 10_000, 2), i64::from(INVALID));
        assert_eq!(target(us, 1, 10_000, -1), i64::from(UNSUPPORTED));
        assert_eq!(target(us, 1, -1, 1), i64::from(UNSUPPORTED));
        assert_eq!(target(us, 1, 10_000, 0), i64::from(INVALID));
        assert_eq!(
            uvc_diag_target(EXPOSURE, us, 1, 10_000, 1, 666_666),
            i64::from(TOO_LONG)
        );
    }
    assert_eq!(target(500_000, 1, 5_000, 1), 5_000);
    assert_eq!(target(1_000_000, 1, 5_000, 1), RANGE);
    for us in [
        i64::MIN,
        -1,
        0,
        10_000,
        499_900,
        500_001,
        750_000,
        1_000_100,
        i64::MAX,
    ] {
        assert_eq!(uvc_diag_trial_valid(us), 0);
        assert!(target(us, 1, 20_000, 1) < 0);
    }
}

#[test]
fn long_preview_requires_exact_grid_and_readback_without_widening_trial_presets() {
    let target = |us, step| uvc_diag_target(PREVIEW_LONG_EXPOSURE, us, 1, 60_000, step, 666_666);
    for us in [250_000, 750_000, 5_000_000] {
        assert_eq!(target(us, 1), us / 100);
        assert_eq!(target(us, -1), i64::from(UNSUPPORTED));
        assert_eq!(target(us, 2), i64::from(INVALID));
        assert_eq!(uvc_diag_trial_valid(us), 0);
        assert_eq!(
            uvc_diag_target(TRIAL_EXPOSURE, us, 1, 60_000, 1, 666_666),
            i64::from(INVALID)
        );
        let read = |raw| uvc_diag_readback(PREVIEW_LONG_EXPOSURE, us, 1, 60_000, 1, 666_666, raw);
        assert_eq!(read(us / 100), EXACT);
        assert_eq!(read(us / 100 - 1), MISMATCH);
        let wait = uvc_diag_preview_long_wait_ns(666_666, us);
        let timeout = uvc_diag_preview_long_timeout_ns(666_666, us);
        assert_eq!(wait, 3_000 * us);
        assert!(timeout > wait + 1_000 * us);
        assert!(timeout <= 26_000_000_000);
    }
    for us in [0, 250_001, 5_000_100, i64::MAX] {
        assert!(target(us, 1) < 0);
        assert_eq!(uvc_diag_preview_long_wait_ns(666_666, us), -1);
        assert_eq!(uvc_diag_preview_long_timeout_ns(666_666, us), -1);
    }
}

#[test]
fn trial_rejects_clamps_and_changed_control_limits_after_startup() {
    let check = |us, max, raw| uvc_diag_readback(TRIAL_EXPOSURE, us, 1, max, 1, 2_000_000, raw);
    assert_eq!(check(500_000, 5_000, 5_000), EXACT);
    assert_eq!(check(1_000_000, 10_000, 10_000), EXACT);
    assert_eq!(check(1_000_000, 10_000, 5_000), MISMATCH);
    assert_eq!(check(500_000, 5_000, 2_000), MISMATCH);
    assert_eq!(check(500_000, 5_000, -1), UNSUPPORTED);
    assert_eq!(check(500_000, 5_000, 5_001), INVALID);
    assert_eq!(i64::from(check(1_000_000, 5_000, 5_000)), RANGE);
}

#[test]
fn trial_startup_wait_and_timeout_are_bounded_for_slow_cameras() {
    for (ticks, us, wait, timeout) in [
        (666_666, 500_000, 1_500_000_000, 10_000_000_000),
        (2_000_000, 1_000_000, 3_000_000_000, 10_000_000_000),
        (50_000_000, 500_000, 15_000_000_000, 26_000_000_000),
    ] {
        assert_eq!(uvc_diag_preview_long_wait_ns(ticks, us), wait);
        assert_eq!(uvc_diag_preview_long_timeout_ns(ticks, us), timeout);
        assert_eq!(uvc_diag_fresh(0, wait, 2, 100, 1, wait - 1, 2), 0);
        assert_eq!(uvc_diag_fresh(0, wait, 1, 100, 1, wait, 2), 0);
        assert_eq!(uvc_diag_fresh(0, wait, 2, 100, 1, wait, 2), 1);
    }
    for (ticks, us) in [
        (1, 500_000),
        (u32::MAX, 1_000_000),
        (FPS_30, -1),
        (FPS_30, i64::MAX),
    ] {
        assert!(uvc_diag_target(TRIAL_EXPOSURE, us, 1, 10_000, 1, ticks) < 0);
        assert_eq!(uvc_diag_preview_long_wait_ns(ticks, us), -1);
        assert_eq!(uvc_diag_preview_long_timeout_ns(ticks, us), -1);
    }
}

#[test]
fn continuous_mode_ceil_preserves_the_grid_and_default_without_overflow() {
    assert_eq!(
        uvc_diag_interval_valid(300_001, 2_000_000, 50_000, 500_001, 900_001),
        1
    );
    assert_eq!(
        uvc_diag_interval_valid(300_001, 2_000_000, 50_000, 500_001, 900_000),
        0
    );
    assert_eq!(
        uvc_diag_interval_valid(300_001, 2_000_000, 0, 500_001, 900_001),
        0
    );
    assert_eq!(
        uvc_diag_interval_valid(300_001, 2_000_000, 0, 500_001, 500_001),
        1
    );
    let choose = |us| uvc_diag_interval_for(300_001, 2_000_000, 50_000, 500_001, us);
    assert_eq!(choose(-1), 500_001);
    assert_eq!(choose(10_000), 500_001);
    assert_eq!(choose(100_000), 1_000_001);
    assert_eq!(choose(100_001), 1_050_001);
    assert_eq!(choose(200_000), 0);
    for invalid in [i64::MIN, -2, 0, i64::MAX] {
        assert_eq!(choose(invalid), 0);
    }
    assert_eq!(
        uvc_diag_interval_for(500_000, 500_000, 0, 0, 50_000),
        500_000
    );
    assert_eq!(
        uvc_diag_interval_for(300_000, 900_000, 0, 500_000, 65_000),
        0
    );
    assert_eq!(uvc_diag_interval_for(1, u32::MAX, u32::MAX, 0, 50_000), 0);
    assert_eq!(uvc_diag_interval_for(0, u32::MAX, 1, 0, 50_000), 0);
    assert_eq!(
        uvc_diag_interval_for(1, u32::MAX, 1, 0, 5_000_000),
        50_000_000
    );
}

#[test]
fn diagnostic_startup_and_write_drain_require_elapsed_time_and_two_distinct_frames() {
    let wait = uvc_diag_wait_ns(1_000_000, 50_000);
    assert_eq!(wait, 250_000_000);
    assert_eq!(uvc_diag_wait_ns(1_000_000, -1), 300_000_000);
    assert_eq!(uvc_capture_wait_ns(1_000_000, -1), 100_000_000);
    assert_eq!(uvc_diag_preview_long_wait_ns(1_000_000, -1), -1);
    assert_eq!(uvc_diag_wait_ns(1_000_000, 100_001), -1);
    assert_eq!(uvc_diag_wait_ns(50_000_000, 5_000_000), 15_000_000_000);
    assert_eq!(uvc_diag_timeout_ns(1_000_000), 6_000_000_000);
    assert_eq!(uvc_diag_timeout_ns(50_000_000), 26_000_000_000);
    let drain = |count, now| uvc_diag_fresh(100, wait, count, 200, 1, now, 2);
    assert_eq!(drain(0, wait + 100), 0);
    assert_eq!(drain(1, wait + 100), 0);
    assert_eq!(drain(2, wait + 99), 0);
    assert_eq!(drain(2, wait + 100), 1);
    assert_eq!(uvc_diag_fresh(300, wait, 0, -1, 0, 299, 3), INVALID);
    assert_eq!(uvc_diag_fresh(300, wait, 0, -1, 0, 301, 1), 0);
    assert_eq!(uvc_diag_fresh(300, 0, 0, -1, 0, 301, 1), 1);
}

#[test]
fn monotonic_frame_checks_cover_repeat_reorder_sequence_wrap_and_invalid_timing() {
    let fresh = |time, seq| uvc_diag_fresh(100, 0, 0, 110, 55, time, seq);
    assert_eq!(fresh(110, 56), INVALID);
    assert_eq!(fresh(109, 56), INVALID);
    assert_eq!(fresh(111, 55), INVALID);
    assert_eq!(fresh(111, 54), INVALID);
    assert_eq!(fresh(111, 55 + (1 << 31)), INVALID);
    assert_eq!(fresh(111, 99), 1);
    assert_eq!(uvc_diag_fresh(0, 0, 0, 100, u32::MAX, 101, 0), 1);
    assert_eq!(uvc_diag_fresh(0, -1, 0, -1, 0, 101, 0), INVALID);
    assert_eq!(uvc_diag_fresh(i64::MAX - 1, 10, 2, -1, 0, i64::MAX, 1), 0);
}

#[test]
fn duplicate_hint_tracks_frame_bytes_without_retaining_the_buffer() {
    let digest = |b: &[u8]| {
        // SAFETY: The data is initialized and borrowed for this call.
        unsafe { uvc_diag_fingerprint(b.as_ptr(), b.len()) }
    };
    let mut frame = vec![200; 614_400];
    let initial = digest(&frame);
    assert_eq!(initial, digest(&frame.clone()));
    frame[614_399] = 99;
    assert_ne!(initial, digest(&frame));
    assert_eq!(digest(&[]), 0);
}
