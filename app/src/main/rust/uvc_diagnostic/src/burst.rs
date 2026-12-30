//! Bounded UVC exposures. The caller pins one stream generation and owns
//! the buffers for its lifetime. A control readback cannot prove sensor timing.

use super::controls::{EXPOSURE_UNIT_US, TICKS_PER_US, nearest_steps};
use super::{
    MAX_INTERVAL_100NS, MIN_INTERVAL_100NS, MONO8, supported, uvc_diag_fingerprint, uvc_diag_fits,
    uvc_diag_preview_long_valid,
};
use std::slice;

pub(crate) const MAX_FRAMES: usize = 120;
const HISTORY: usize = MAX_FRAMES + 1; // Include the discarded startup image.
const MAX_REQUEST_US: i64 = 30_000_000;
const MAX_BUDGET_MS: i64 = 60_000;
const LIMITED_RANGE: i32 = 256;
const INVALID: i32 = -1;

/// The user requests a total, the camera receives just hardware_us.
/// Zero frames means the control or timing cannot support the request.
#[repr(C)]
#[derive(Default, Debug, PartialEq)]
pub struct UvcExposurePlan {
    pub hardware_us: i64,
    pub applied_us: i64,
    pub frames: i32,
    pub over_interval: i32,
}

/// Round native requests to the device grid. Like INDI V4L2, stack whole
/// frames at the highest writable step until the requested time is covered.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_exposure_plan(
    requested_us: i64,
    min_us: i64,
    max_us: i64,
    step_us: i64,
    interval_100ns: i64,
    budget_ms: i64,
) -> UvcExposurePlan {
    exposure_plan(
        requested_us,
        min_us,
        max_us,
        step_us,
        interval_100ns,
        budget_ms,
        false,
    )
}

/// Guide captures have a delivery deadline relative to the requested total.
/// Use the fewest whole exposures and round each to the next writable step.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_guide_exposure_plan(
    requested_us: i64,
    min_us: i64,
    max_us: i64,
    step_us: i64,
    interval_100ns: i64,
    budget_ms: i64,
) -> UvcExposurePlan {
    exposure_plan(
        requested_us,
        min_us,
        max_us,
        step_us,
        interval_100ns,
        budget_ms,
        true,
    )
}

fn exposure_plan(
    requested_us: i64,
    min_us: i64,
    max_us: i64,
    step_us: i64,
    interval_100ns: i64,
    budget_ms: i64,
    guide: bool,
) -> UvcExposurePlan {
    let control = |us| {
        (EXPOSURE_UNIT_US..=i64::from(u32::MAX) * EXPOSURE_UNIT_US).contains(&us)
            && us % EXPOSURE_UNIT_US == 0
    };
    if !control(min_us)
        || !control(max_us)
        || min_us > max_us
        || !(min_us..=MAX_REQUEST_US).contains(&requested_us)
        || (step_us != -1 && !control(step_us))
        || !(i64::from(MIN_INTERVAL_100NS)..=i64::from(MAX_INTERVAL_100NS))
            .contains(&interval_100ns)
        || !(1..=MAX_BUDGET_MS).contains(&budget_ms)
    {
        return UvcExposurePlan::default();
    }
    // GET_RES may be absent for ordinary single-frame writes with mandatory
    // readback. A stack or a long write needs a known hardware grid.
    let quantum = if step_us == -1 {
        EXPOSURE_UNIT_US
    } else {
        step_us
    };
    let available = (max_us - min_us) / quantum;
    let maximum = min_us + available * quantum;
    // Count against the maximum so a native setting rounded down stays one frame.
    let frames = 1 + (requested_us - 1) / maximum;
    let steps = if guide && frames > 1 {
        let per_frame = (requested_us + frames - 1) / frames;
        ((per_frame - min_us).max(0) + quantum - 1) / quantum
    } else {
        nearest_steps(requested_us - min_us, quantum, available)
    };
    let hardware_us = min_us + steps * quantum;
    let over_interval = uvc_diag_fits(hardware_us, interval_100ns as u32) == 0;
    if (step_us == -1 && (frames > 1 || over_interval))
        || uvc_diag_preview_long_valid(hardware_us) == 0
    {
        return UvcExposurePlan::default();
    }
    // The slower of stream cadence and exposure bounds delivery time.
    let period_ticks = interval_100ns.max(hardware_us * TICKS_PER_US);
    let applied_us = frames * hardware_us;
    if frames > MAX_FRAMES as i64
        || applied_us > MAX_REQUEST_US
        || frames * period_ticks >= budget_ms * 10_000
    {
        return UvcExposurePlan::default();
    }
    UvcExposurePlan {
        hardware_us,
        applied_us,
        frames: frames as i32,
        over_interval: i32::from(over_interval),
    }
}

/// UVC 1.5, table 3-19. Unspecified transfer defaults to BT.709.
/// Apply the inverse transfer to decoded luma before adding any samples.
/// For limited-range Y, expand 16..235 to byte codes as in INDI V4L2.
fn linear_lut(transfer: i32) -> Option<[f32; 256]> {
    let curve = transfer & !LIMITED_RANGE;
    if !(0..=7).contains(&curve) {
        return None;
    }
    Some(std::array::from_fn(|code| {
        let y = if transfer & LIMITED_RANGE != 0 {
            (code.clamp(16, 235) - 16) * 255 / 219
        } else {
            code
        };
        let v = f64::from(y as f32 / 255.0);
        let linear = match curve {
            2 => v.powf(2.2), // BT.470 M
            3 => v.powf(2.8), // BT.470 B/G
            5 if v < 0.0913 => v / 4.0,
            5 => ((v + 0.1115) / 1.1115).powf(1.0 / 0.45), // SMPTE 240M
            6 => v,
            7 if v <= 0.04045 => v / 12.92,
            7 => ((v + 0.055) / 1.055).powf(2.4), // sRGB
            _ if v < 0.081 => v / 4.5,
            _ => ((v + 0.099) / 1.099).powf(1.0 / 0.45), // BT.709, SMPTE 170M
        };
        linear as f32
    }))
}

fn mono16(linear: f32) -> [u8; 2] {
    ((linear.min(1.0) * 65535.0) as u16).to_le_bytes()
}

/// Deliver a native exposure on the same scale as a completed stack.
///
/// # Safety
/// The input and output are disjoint. The input contains count initialized
/// bytes and the output has exclusive capacity for twice that many bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_linear_frame(
    pixels: *const u8,
    count: usize,
    out: *mut u8,
    width: i32,
    height: i32,
    transfer: i32,
) -> i32 {
    if !supported(MONO8, width as u32, height as u32)
        || count != width as usize * height as usize
        || pixels.is_null()
        || out.is_null()
    {
        return 0;
    }
    let Some(linear) = linear_lut(transfer) else {
        return 0;
    };
    let codes = linear.map(mono16);
    // SAFETY: Geometry bounds both sizes. Output may be uninitialized.
    let input = unsafe { slice::from_raw_parts(pixels, count) };
    for (i, &code) in input.iter().enumerate() {
        unsafe { out.cast::<[u8; 2]>().add(i).write(codes[code as usize]) };
    }
    1
}

/// Accumulate linear samples as little-endian floats. Clip only at delivery.
///
/// # Safety
/// Non-null buffers must be disjoint, initialized and valid for their declared
/// lengths for the duration of the call. The caller owns sum and seen exclusively.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_burst_add(
    sum: *mut u8,
    sum_len: usize,
    seen: *mut i64,
    seen_len: usize,
    accepted: i32,
    pixels: *const u8,
    pixel_count: usize,
    width: i32,
    height: i32,
    transfer: i32,
) -> i32 {
    if !supported(MONO8, width as u32, height as u32)
        || pixel_count != width as usize * height as usize
        || sum_len != pixel_count * 4
        || seen_len != HISTORY
        || !(-2..MAX_FRAMES as i32).contains(&accepted)
        || sum.is_null()
        || seen.is_null()
        || pixels.is_null()
    {
        return INVALID;
    }
    let Some(linear) = linear_lut(transfer) else {
        return INVALID;
    };
    // SAFETY: Known sizes checked above. The caller guarantees alignment,
    // disjoint storage, and exclusive access to both writable buffers.
    let history = unsafe { slice::from_raw_parts_mut(seen, seen_len) };
    let samples = unsafe { slice::from_raw_parts_mut(sum.cast::<[u8; 4]>(), pixel_count) };
    let input = unsafe { slice::from_raw_parts(pixels, pixel_count) };
    // -1 records the usual discarded baseline. After an already-verified
    // guide restart (-2), the first complete frame is both baseline and input.
    let next = (accepted + 1).max(0) as usize;
    if history[..next].contains(&0) || history[next..].iter().any(|&entry| entry != 0) {
        return INVALID;
    }
    // Check the entire sum before updating a potentially pinned JNI array.
    let limit = 0.0..=accepted.max(0) as f32;
    if samples
        .iter()
        .any(|&p| !limit.contains(&f32::from_le_bytes(p)))
    {
        return INVALID;
    }
    // Exclude repeated images before transfer conversion or clipping.
    // A collision conservatively discards a candidate. Zero means unused.
    let fingerprint = unsafe { uvc_diag_fingerprint(pixels, pixel_count) }.max(1) as i64;
    if history[..next].contains(&fingerprint) {
        return 0;
    }
    if accepted != -1 {
        for (sample, &value) in samples.iter_mut().zip(input) {
            *sample = (f32::from_le_bytes(*sample) + linear[value as usize]).to_le_bytes();
        }
    }
    history[next] = fingerprint;
    if accepted == -2 {
        history[1] = fingerprint;
    }
    1
}

/// Return the MONO16 byte count after checking the acquisition geometry.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_burst_finish_size(frames: i32, width: i32, height: i32) -> i32 {
    if !(2..=MAX_FRAMES as i32).contains(&frames) || !supported(MONO8, width as u32, height as u32)
    {
        return 0;
    }
    width * height * 2
}

/// Convert complete float samples to MONO16 in the first half of the chunk.
/// Keep the same white level at every stack depth.
///
/// # Safety
/// The caller owns an initialized writable scratch buffer of `len` bytes.
/// On failure the caller must discard the buffer and the entire output plane.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_burst_finish_chunk(
    scratch: *mut u8,
    len: usize,
    frames: i32,
) -> i32 {
    if scratch.is_null()
        || !(2..=MAX_FRAMES as i32).contains(&frames)
        || len == 0
        || len > isize::MAX as usize
        || !len.is_multiple_of(4)
    {
        return 0;
    }
    // SAFETY: Length checked above, ownership per caller contract.
    let bytes = unsafe { slice::from_raw_parts_mut(scratch, len) };
    let limit = 0.0..=frames as f32;
    for index in 0..len / 4 {
        let value = f32::from_le_bytes(bytes[4 * index..][..4].try_into().unwrap());
        if !limit.contains(&value) {
            return 0;
        }
        bytes[2 * index..][..2].copy_from_slice(&mono16(value));
    }
    1
}

#[cfg(test)]
mod tests {
    use super::*;

    fn count(request: i64, us: i64, ticks: i64, budget: i64) -> i32 {
        // Pin the hardware grid to the readback so only the count can vary.
        uvc_diag_exposure_plan(request, us, us, 100, ticks, budget).frames
    }

    fn add(sum: &mut [u8], history: &mut [i64], n: i32, pixels: &[u8], w: i32, h: i32) -> i32 {
        // SAFETY: Slices guarantee declared size and exclusive access to outputs.
        unsafe {
            uvc_diag_burst_add(
                sum.as_mut_ptr(),
                sum.len(),
                history.as_mut_ptr(),
                history.len(),
                n,
                pixels.as_ptr(),
                pixels.len(),
                w,
                h,
                6,
            )
        }
    }

    #[test]
    fn single_through_camera_maximum_even_when_period_is_shorter_then_stack() {
        for (maximum, interval) in [(500_000, 666_666), (1_000_000, 2_000_000)] {
            let plan =
                |request| uvc_diag_exposure_plan(request, 100, maximum, 100, interval, 60_000);
            for request in [100, 10_000, 50_000, 250_000, 500_000, maximum] {
                let actual = plan(request);
                assert_eq!(actual.hardware_us, request);
                assert_eq!(actual.frames, 1);
                assert_eq!(actual.over_interval, i32::from(request * 10 > interval));
            }
            for (request, expected) in [
                (maximum + 1, 2),
                (maximum + 100, 2),
                (2 * maximum, 2),
                (2 * maximum + 1, 3),
                (2_000_000, if maximum == 500_000 { 4 } else { 2 }),
            ] {
                let actual = plan(request);
                assert_eq!(actual.frames, expected);
                assert_eq!(actual.over_interval, 1);
                assert_eq!(actual.hardware_us, maximum);
                assert_eq!(actual.applied_us, maximum * i64::from(expected));
            }
        }
    }

    #[test]
    fn respect_step_rounding_and_last_legal_point_on_offset_control_grid() {
        // min 300, step 400, largest representable setting 99,900 µs.
        let plan = |request| uvc_diag_exposure_plan(request, 300, 100_000, 400, 500_000, 60_000);
        assert_eq!(plan(299), UvcExposurePlan::default());
        assert_eq!(plan(499).hardware_us, 300);
        assert_eq!(plan(499).frames, 1);
        assert_eq!(plan(500).hardware_us, 700);
        assert_eq!(plan(99_900).frames, 1);
        assert_eq!(plan(99_901).frames, 2);
        assert_eq!(plan(199_801).hardware_us, 99_900);
        assert_eq!(plan(199_801).applied_us, 299_700);
        assert_eq!(plan(199_801).frames, 3);
        // Rounding down to the next shorter legal setting is still native.
        assert_eq!(plan(50_001).over_interval, 0);
        assert_eq!(plan(50_100).over_interval, 1);
    }

    #[test]
    fn fractional_requests_use_whole_maximum_frames_and_report_their_total() {
        for (maximum, frames, applied) in [(500_000, 3, 1_500_000), (1_000_000, 2, 2_000_000)] {
            for request in [1_194_909, 1_200_000, 1_500_000] {
                let plan = uvc_diag_exposure_plan(request, 100, maximum, 100, 666_666, 60_000);
                assert_eq!(plan.hardware_us, maximum);
                assert_eq!(plan.frames, frames);
                assert_eq!(plan.applied_us, applied);
            }
        }
    }

    #[test]
    fn budgets_apply_to_the_full_stack_even_when_the_request_would_fit() {
        let plan =
            |request, budget| uvc_diag_exposure_plan(request, 100, 700_000, 100, 666_666, budget);
        assert_eq!(plan(29_400_000, 60_000).frames, 42);
        assert_eq!(plan(29_400_001, 60_000).frames, 0);
        assert_eq!(plan(30_000_000, 60_000).frames, 0);
        assert_eq!(plan(700_001, 1_400).frames, 0);
        assert_eq!(plan(700_001, 1_401).applied_us, 1_400_000);
        assert_eq!(count(400_001, 400_000, 666_666, 60_000), 2);
        assert_eq!(count(30_000_000, 400_000, 666_666, 60_000), 75);
    }

    #[test]
    fn invalid_limits_unknown_steps_and_excessive_requests_fail_closed() {
        let plan = uvc_diag_exposure_plan;
        for bad in [i64::MIN, -1, 0, 1, 101, i64::MAX] {
            assert_eq!(plan(500_000, bad, 500_000, 100, 666_666, 60_000).frames, 0);
            assert_eq!(plan(500_000, 100, bad, 100, 666_666, 60_000).frames, 0);
            assert_eq!(plan(500_000, 100, 500_000, bad, 666_666, 60_000).frames, 0);
            assert_eq!(plan(500_000, 100, 500_000, 100, bad, 60_000).frames, 0);
        }
        for bad in [i64::MIN, -1, 0, 99, 30_000_001, i64::MAX] {
            assert_eq!(plan(bad, 100, 500_000, 100, 666_666, 60_000).frames, 0);
        }
        assert_eq!(plan(50_000, 100, 500_000, -1, 666_666, 60_000).frames, 1);
        assert_eq!(plan(50_001, 100, 50_000, -1, 666_666, 60_000).frames, 0);
        assert_eq!(
            plan(6_000_000, 100, 50_000, 100, 666_666, 60_000).frames,
            120
        );
        assert_eq!(plan(6_000_001, 100, 50_000, 100, 666_666, 60_000).frames, 0);
        assert_eq!(plan(6_000_000, 100, 50_000, 100, 666_666, 7_999).frames, 0);
        assert_eq!(
            plan(10_000_000, 100, 1_000_000, 100, 666_666, 10_000).frames,
            0
        );
        assert_eq!(
            plan(5_000_100, 100, 6_000_000, 100, 666_666, 60_000).frames,
            0
        );
    }

    #[test]
    fn count_uses_readback_with_ceil_and_a_separate_delivery_budget() {
        assert_eq!(count(2_000_000, 100_000, 2_000_000, 60_000), 20);
        assert_eq!(count(2_001_000, 100_000, 2_000_000, 60_000), 21);
        assert_eq!(count(2_000_000, 100_000, 5_000_000, 10_000), 0);
        assert_eq!(count(2_000_000, 100_000, 4_999_999, 10_000), 20);
        assert_eq!(count(6_000_000, 50_000, 666_666, 60_000), 120);
        assert_eq!(count(6_001_000, 50_000, 666_666, 60_000), 0);
        assert_eq!(count(6_000_000, 50_000, 5_000_000, 60_000), 0);
        assert_eq!(count(30_000_000, 250_000, 2_500_000, 60_000), 120);
        assert_eq!(count(30_001_000, 500_000, 5_000_000, 60_000), 0);
    }

    #[test]
    fn long_controls_may_exceed_frame_period_but_still_consume_their_exposure_budget() {
        assert_eq!(count(2_000_000, 500_000, 666_666, 10_000), 4);
        assert_eq!(count(2_000_000, 1_000_000, 2_000_000, 10_000), 2);
        assert_eq!(count(2_000_000, 1_000_000, 2_000_000, 2_000), 0);
        assert_eq!(count(2_000_000, 999_900, 2_000_000, 10_000), 3);
    }

    #[test]
    fn fixed_exposure_accepts_one_frame_and_rejects_invalid_units_and_extremes() {
        assert_eq!(count(100_000, 100_000, 2_000_000, 60_000), 1);
        for request in [i64::MIN, 0, 1, 99_999, i64::MAX] {
            assert_eq!(count(request, 100_000, 2_000_000, 60_000), 0);
        }
        for invalid in [i64::MIN, -1, 0, i64::MAX] {
            assert_eq!(count(2_000_000, invalid, 2_000_000, 60_000), 0);
            assert_eq!(count(2_000_000, 100_000, invalid, 60_000), 0);
            assert_eq!(count(2_000_000, 100_000, 2_000_000, invalid), 0);
        }
        assert_eq!(count(2_000_000, 100_001, 2_000_000, 60_000), 0);
        assert_eq!(count(2_000_000, 500_000, 999, 60_000), 0);
        assert_eq!(count(2_000_000, 500_000, 50_000_001, 60_000), 0);
        assert_eq!(count(2_000_000, 500_000, (1 << 32) + 666_666, 60_000), 0);
    }

    fn native(input: &[u8], transfer: i32) -> Vec<u16> {
        let mut out = vec![0; input.len() * 2];
        // SAFETY: Separate input/output slices with checked sizes.
        let ok = unsafe {
            uvc_diag_linear_frame(
                input.as_ptr(),
                input.len(),
                out.as_mut_ptr(),
                input.len() as i32,
                1,
                transfer,
            )
        };
        assert_eq!(ok, 1);
        out.chunks_exact(2)
            .map(|v| u16::from_le_bytes([v[0], v[1]]))
            .collect()
    }

    #[test]
    fn native_mono16_uses_declared_inverse_transfer_and_uvc_default() {
        // Independent inverse-transfer values including the two sides of each knee.
        assert_eq!(
            native(&[0, 20, 21, 100, 255], 1),
            [0, 1142, 1195, 10944, 65535]
        );
        assert_eq!(
            native(&[0, 10, 11, 100, 255], 7),
            [0, 198, 219, 8351, 65535]
        );
        assert_eq!(
            native(&[0, 23, 24, 100, 255], 5),
            [0, 1477, 1541, 11285, 65535]
        );
        assert_eq!(native(&[100], 2), [8357]);
        assert_eq!(native(&[100], 3), [4766]);
        let codes: Vec<u8> = (0..=255).collect();
        assert_eq!(native(&codes, 0), native(&codes, 1));
        assert_eq!(native(&codes, 4), native(&codes, 1));
        assert_eq!(
            native(&codes, 6),
            codes
                .iter()
                .map(|&v| 257 * u16::from(v))
                .collect::<Vec<_>>()
        );
    }

    #[test]
    fn limited_y_is_expanded_and_clamped_before_linearization() {
        let input = [0, 15, 16, 17, 102, 234, 235, 236, 255];
        let expanded = [0, 0, 0, 1, 100, 253, 255, 255, 255];
        for curve in 0..=7 {
            assert_eq!(
                native(&input, curve | LIMITED_RANGE),
                native(&expanded, curve)
            );
        }
    }

    #[test]
    fn native_and_sum_reject_unknown_curves_invalid_pointers_and_geometry() {
        let mut buf = [0; 4];
        let data = [1];
        for invalid in [-1, 8, 255, 264, 512, i32::MAX] {
            // SAFETY: All provided buffers have sufficient capacity.
            unsafe {
                assert_eq!(
                    uvc_diag_linear_frame(data.as_ptr(), 1, buf.as_mut_ptr(), 1, 1, invalid),
                    0
                );
                assert_eq!(
                    uvc_diag_burst_add(
                        buf.as_mut_ptr(),
                        4,
                        [0; HISTORY].as_mut_ptr(),
                        HISTORY,
                        -1,
                        data.as_ptr(),
                        1,
                        1,
                        1,
                        invalid
                    ),
                    INVALID
                );
            }
        }
        // SAFETY: Null pointers are explicitly allowed and checked at entry.
        unsafe {
            assert_eq!(
                uvc_diag_linear_frame(std::ptr::null(), 1, buf.as_mut_ptr(), 1, 1, 0),
                0
            );
            assert_eq!(
                uvc_diag_linear_frame(data.as_ptr(), 1, std::ptr::null_mut(), 1, 1, 0),
                0
            );
            assert_eq!(
                uvc_diag_linear_frame(data.as_ptr(), 1, buf.as_mut_ptr(), 1, 2, 0),
                0
            );
        }
    }

    fn finish(sum: &mut [u8], frames: i32) -> i32 {
        // SAFETY: The slice is initialized and exclusively borrowed.
        unsafe { uvc_diag_burst_finish_chunk(sum.as_mut_ptr(), sum.len(), frames) }
    }

    #[test]
    fn additive_uses_float_samples_until_final_mono16_saturation() {
        for (transfer, level, expected) in [
            (1, 100, 43777u16),
            (7, 100, 33406),
            (6, 100, 65535),
            (1 | LIMITED_RANGE, 102, 43777),
            (7, 1, 79),
        ] {
            let mut sum = [0; 8];
            let mut seen = [0; HISTORY];
            for n in -1..4 {
                // Vary pixel two to keep the input frames distinct.
                let data = [level, (n + 1) as u8];
                // SAFETY: Declared lengths and exclusivity match the arrays.
                let added = unsafe {
                    uvc_diag_burst_add(
                        sum.as_mut_ptr(),
                        sum.len(),
                        seen.as_mut_ptr(),
                        seen.len(),
                        n,
                        data.as_ptr(),
                        data.len(),
                        2,
                        1,
                        transfer,
                    )
                };
                assert_eq!(added, 1);
            }
            assert_eq!(finish(&mut sum, 4), 1);
            assert_eq!(&sum[..2], &expected.to_le_bytes());
        }
    }

    #[test]
    fn float_sum_does_not_clip_through_frame_limit() {
        let mut sum = [0; 12];
        let mut seen = [0; HISTORY];
        assert_eq!(add(&mut sum, &mut seen, -1, &[255; 3], 3, 1), 1);
        assert_eq!(sum, [0; 12]);
        for n in 0..120 {
            assert_eq!(add(&mut sum, &mut seen, n, &[0, 255, n as u8], 3, 1), 1);
            assert_eq!(&sum[4..8], &((n + 1) as f32).to_le_bytes());
        }
        let completed = (sum, seen);
        assert_eq!(add(&mut sum, &mut seen, 120, &[1, 2, 3], 3, 1), INVALID);
        assert_eq!((sum, seen), completed);
        assert_eq!(finish(&mut sum, 120), 1);
        assert_eq!(&sum[..6], &[0, 0, 255, 255, 255, 255]);
    }

    #[test]
    fn finish_rejects_invalid_depth_geometry_chunk_and_corrupt_samples() {
        assert_eq!(uvc_diag_burst_finish_size(120, 4096, 3072), 25_165_824);
        for (w, h) in [
            (0, 1),
            (-1, 2),
            (-1, -1),
            (4097, 1),
            (1, 3073),
            (i32::MAX, i32::MAX),
        ] {
            assert_eq!(uvc_diag_burst_finish_size(2, w, h), 0);
        }
        for invalid in [i32::MIN, -1, 0, 1, 121, i32::MAX] {
            assert_eq!(uvc_diag_burst_finish_size(invalid, 1, 1), 0);
            assert_eq!(finish(&mut [0; 4], invalid), 0);
        }
        for invalid in [-1.0, f32::NAN, f32::INFINITY, 2.001] {
            assert_eq!(finish(&mut invalid.to_le_bytes(), 2), 0);
        }
        assert_eq!(finish(&mut [], 2), 0);
        assert_eq!(finish(&mut [0; 2], 2), 0);
        // SAFETY: Null pointer is checked before constructing the slice.
        assert_eq!(
            unsafe { uvc_diag_burst_finish_chunk(std::ptr::null_mut(), 4, 2) },
            0
        );
    }

    #[test]
    fn verified_restart_includes_first_complete_frame_and_rejects_repeats() {
        let mut sum = [0; 4];
        let mut seen = [0; HISTORY];
        assert_eq!(add(&mut sum, &mut seen, -2, &[23], 1, 1), 1);
        assert_eq!(add(&mut sum, &mut seen, -2, &[45], 1, 1), INVALID);
        assert_eq!(add(&mut sum, &mut seen, 1, &[23], 1, 1), 0);
        assert_eq!(add(&mut sum, &mut seen, 1, &[45], 1, 1), 1);
        assert_eq!(finish(&mut sum, 2), 1);
        assert_eq!(&sum[..2], &[68, 68]);
    }

    #[test]
    fn reject_baseline_and_nonconsecutive_repeats_without_advancing() {
        let mut sum = [0; 4 * 4096];
        let mut seen = [0; HISTORY];
        let mut frame = [42; 4096];
        for (n, value) in [(-1, 1), (0, 2), (1, 3)] {
            frame[4095] = value;
            assert_eq!(add(&mut sum, &mut seen, n, &frame, 64, 64), 1);
        }
        let partial = (sum, seen);
        for value in [3, 1, 2] {
            frame[4095] = value;
            assert_eq!(add(&mut sum, &mut seen, 2, &frame, 64, 64), 0);
            assert_eq!((sum, seen), partial);
        }
        frame[4095] = 4;
        assert_eq!(add(&mut sum, &mut seen, 2, &frame, 64, 64), 1);
        assert_eq!(finish(&mut sum, 3), 1);
        assert_eq!(&sum[8190..8192], &[9, 9]);
    }

    #[test]
    fn invalid_layout_history_or_corrupt_sum_never_partially_writes() {
        let mut sum = [0; 8];
        let mut seen = [0; HISTORY];
        let input = [255, 12];
        assert_eq!(add(&mut sum, &mut seen, 0, &input, 2, 1), INVALID);
        assert_eq!(add(&mut sum, &mut seen, -1, &input, 2, 1), 1);
        let baseline = (sum, seen);
        for n in [i32::MIN, -2, -1, 1, 120, i32::MAX] {
            assert_eq!(add(&mut sum, &mut seen, n, &input, 2, 1), INVALID);
        }
        assert_eq!(add(&mut sum, &mut seen, 0, &input[..1], 2, 1), INVALID);
        assert_eq!(add(&mut sum[..3], &mut seen, 0, &input, 2, 1), INVALID);
        assert_eq!(add(&mut sum, &mut seen[..120], 0, &input, 2, 1), INVALID);
        assert_eq!(add(&mut sum, &mut seen, 0, &input, 2, 2), INVALID);
        assert_eq!(
            add(&mut sum, &mut seen, 0, &input, i32::MAX, i32::MAX),
            INVALID
        );
        assert_eq!((sum, seen), baseline);
        assert_eq!(add(&mut sum, &mut seen, 0, &[255; 2], 2, 1), 1);
        sum[4..8].copy_from_slice(&f32::NAN.to_le_bytes());
        let corrupt = (sum, seen);
        assert_eq!(add(&mut sum, &mut seen, 1, &[4, 5], 2, 1), INVALID);
        assert_eq!((sum, seen), corrupt);
    }
}
