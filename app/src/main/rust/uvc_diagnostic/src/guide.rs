//! Timing policy for the secondary camera, based on its confirmed controls
//! and measured USB delivery cadence, independent of USB IDs.
use super::*;

/// Suggest a single short exposure retry only on sustained slow long exposures.
/// The caller applies the same device grid and readback checks to the retry.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_guide_prime_us(hardware_us: i64, period_ns: i64) -> i64 {
    if (200_000..=5_000_000).contains(&hardware_us) && period_ns > hardware_us * 1600 {
        16_000
    } else {
        0
    }
}

/// Null permits reuse. Otherwise return a static diagnostic for the USB log.
/// A missing output (-1) is allowed only while building the first stack.
/// Both raw ages are -1 until a decoded input exists on this physical stream.
/// The collector always starts a new interval, including on a warm handoff.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_guide_reuse_blocker(
    exposure_us: i64,
    hardware_us: i64,
    frames: i32,
    period_ns: i64,
    since_raw_ns: i64,
    since_output_ns: i64,
    since_first_raw_ns: i64,
    prior_period_ns: i64,
    since_start_ns: i64,
    prior_startup_ns: i64,
) -> *const std::ffi::c_char {
    const JITTER_NS: i64 = 100_000_000;
    if !(500_000..=5_000_000).contains(&exposure_us)
        || uvc_diag_preview_long_valid(hardware_us) == 0
        || !(1..=burst::MAX_FRAMES as i32).contains(&frames)
    {
        return c"invalid_plan".as_ptr();
    }
    let deadline_ns = exposure_us * 1000 + 750_000_000;
    let startup = since_output_ns == -1;
    let pending = since_raw_ns == -1;
    if pending
        && (!startup
            || since_first_raw_ns != -1
            || period_ns != 0
            || !(hardware_us * 1000..=5_750_000_000).contains(&prior_startup_ns)
            || !(0..=prior_startup_ns + JITTER_NS).contains(&since_start_ns))
    {
        return c"no_raw".as_ptr();
    }
    if startup && (frames == 1 || !(since_raw_ns..=deadline_ns).contains(&since_first_raw_ns)) {
        return c"startup_stale".as_ptr();
    }
    // Until the second raw frame there is no measured interval. Never mask a slow
    // current stream with a previous reading, even at the second (start) check.
    // A native exposure delivers its first raw frame immediately. Its age
    // fixes the phase even though the reader has not measured a period yet.
    let first_native =
        period_ns == 0 && frames == 1 && since_raw_ns >= 0 && since_output_ns == since_raw_ns;
    let use_prior = period_ns == 0 && (startup || first_native);
    let period_ns = if use_prior {
        if since_first_raw_ns != since_raw_ns || prior_period_ns == 0 {
            return c"no_cadence".as_ptr();
        }
        prior_period_ns
    } else {
        period_ns
    };
    if !(1..=5_750_000_000).contains(&period_ns)
        || period_ns < hardware_us * 900
        || uvc_guide_prime_us(hardware_us, period_ns) != 0
    {
        return c"cadence".as_ptr();
    }
    // With only historical timing, don't predict across a boundary that may
    // already be queued for delivery. A live measurement supersedes this guard.
    if first_native && since_raw_ns > period_ns - JITTER_NS {
        return c"raw_stale".as_ptr();
    }
    if !pending && !(0..=period_ns + JITTER_NS).contains(&since_raw_ns) {
        return c"raw_stale".as_ptr();
    }
    if !startup && !(since_raw_ns..=deadline_ns).contains(&since_output_ns) {
        return c"output_stale".as_ptr();
    }
    // Discard the crossing frame, then collect N independent raw exposures.
    let period = period_ns.max(hardware_us * 1000);
    // Before the first raw frame allow at least a full crossing period,
    // or the rest of the last physical startup if that is longer.
    let crossing = if pending {
        period.max(prior_startup_ns - since_start_ns)
    } else if use_prior && startup {
        period
    } else {
        (period - since_raw_ns).max(0)
    };
    let delay = crossing + i64::from(frames) * period + JITTER_NS;
    if delay > deadline_ns {
        return c"first_frame_deadline".as_ptr();
    }
    ptr::null()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guide_uses_native_then_equal_legal_subexposures() {
        let plan = |us, max| uvc_guide_exposure_plan(us, 100, max, 100, FPS_30.into(), 60_000);
        for (requested, max, n, hardware) in [
            (500_000, 500_000, 1, 500_000),
            (1_000_000, 1_000_000, 1, 1_000_000),
            (1_000_000, 500_000, 2, 500_000),
            (1_100_000, 500_000, 3, 366_700),
            (1_100_000, 1_000_000, 2, 550_000),
        ] {
            let p = plan(requested, max);
            assert_eq!((p.frames, p.hardware_us), (n, hardware));
            assert_eq!(p.applied_us, hardware * i64::from(n));
        }
        let offset = uvc_guide_exposure_plan(100_001, 300, 100_000, 400, 333_333, 60_000);
        assert_eq!((offset.hardware_us, offset.frames), (50_300, 2));
        assert_eq!(plan(5_000_000, 20_000).frames, 0);
        assert_eq!(
            uvc_guide_exposure_plan(1_100_000, 100, 500_000, -1, 333_333, 60_000).frames,
            0
        );
        assert_eq!(
            uvc_guide_exposure_plan(1_100_000, 100, 500_000, 100, 333_333, 1100).frames,
            0
        );
    }

    #[test]
    fn healthy_half_second_stream_reuses_at_every_phase_of_a_stack() {
        for frames in 1..=10 {
            let exposure = i64::from(frames) * 500_000;
            for ms in 0..i64::from(frames) * 502 {
                let blocker = uvc_guide_reuse_blocker(
                    exposure,
                    500_000,
                    frames,
                    502_000_000,
                    ms % 502 * 1_000_000,
                    ms * 1_000_000,
                    -1,
                    0,
                    0,
                    0,
                );
                assert!(blocker.is_null(), "frames={frames}, phase={ms} ms");
            }
        }
    }

    #[test]
    fn one_second_period_checks_only_the_new_deadline_for_healthy_outputs() {
        for frames in 1..=5 {
            let exposure = i64::from(frames) * 1_000_000;
            let first_safe = (356 + 6 * i64::from(frames)) * 1_000_000;
            for partial in 0..frames {
                let reuse = |age| {
                    uvc_guide_reuse_blocker(
                        exposure,
                        1_000_000,
                        frames,
                        1_006_000_000,
                        age,
                        i64::from(partial) * 1_006_000_000 + age,
                        -1,
                        0,
                        0,
                        0,
                    )
                    .is_null()
                };
                assert!(!reuse(first_safe - 1));
                assert!(reuse(first_safe));
                assert!(reuse(1_006_000_000));
            }
        }
    }

    #[test]
    fn first_native_output_uses_its_phase_and_recent_cadence() {
        let reuse = |age, prior| {
            uvc_guide_reuse_blocker(1_000_000, 1_000_000, 1, 0, age, age, age, prior, 0, 0)
                .is_null()
        };
        let p = 1_006_000_000;
        // 644 ms remaining + 1006 ms exposure + 100 ms margin = 1750 ms.
        assert!(!reuse(361_999_999, p));
        assert!(reuse(362_000_000, p));
        assert!(reuse(906_000_000, p));
        assert!(!reuse(906_000_001, p));
        // Stop times from the native 1 s runs, including the cases after
        // a healthy interval was observed just before a physical restart.
        for (period, ages) in [
            (1_006_230_364, &[604_687_084][..]),
            (
                1_006_238_228,
                &[750_913_698, 691_086_041, 634_204_479, 781_843_854][..],
            ),
            (
                1_005_954_218,
                &[753_452_448, 677_070_000, 633_334_062, 631_164_427][..],
            ),
        ] {
            for &age in ages {
                assert!(reuse(age, period));
            }
        }
    }

    #[test]
    fn native_history_cannot_override_live_timing_or_inconsistent_receipts() {
        let p = 1_006_000_000;
        let age = 650_000_000;
        let reuse = |live, raw, output, first, prior| {
            uvc_guide_reuse_blocker(
                1_000_000, 1_000_000, 1, live, raw, output, first, prior, 0, 0,
            )
            .is_null()
        };
        assert!(!reuse(0, age, age, age, 0));
        assert!(!reuse(0, age, age, age, 2 * p));
        assert!(!reuse(0, age, age, age, 899_999_999));
        assert!(!reuse(0, age, age + 1, age, p));
        assert!(!reuse(0, age, age, age + 1, p));
        assert!(!reuse(0, age, -1, age, p));
        assert!(!reuse(0, -1, -1, -1, p));
        assert!(!reuse(p, 40_825_157, 40_825_157, p + 40_825_157, p));
        assert!(!reuse(2 * p, age, age, 2 * p + age, p));
        assert!(reuse(p, p - 1, p - 1, 2 * p - 1, 0));
    }

    #[test]
    fn pending_stream_requires_time_for_startup_and_a_full_new_stack() {
        // Stop offsets and previous periods from the six no-raw transitions.
        // Physical startup is estimated from neighboring runs with matching controls.
        for (hardware, n, elapsed_ms, period, startup_ms, allow) in [
            (500_000, 10, 1212, 502_101_771, 1400, true),
            (500_000, 2, 1141, 502_088_698, 1400, true),
            (1_000_000, 2, 1147, 1_006_093_854, 1220, false),
            (1_000_000, 5, 1074, 1_006_076_458, 1220, false),
            (1_000_000, 2, 1127, 1_006_050_051, 1220, false),
            (1_000_000, 1, 1080, 1_006_003_229, 1220, false),
        ] {
            let reason = uvc_guide_reuse_blocker(
                hardware * i64::from(n),
                hardware,
                n,
                0,
                -1,
                -1,
                -1,
                period,
                elapsed_ms * 1_000_000,
                startup_ms * 1_000_000,
            );
            assert_eq!(reason.is_null(), allow, "hardware={hardware} frames={n}");
        }
    }

    #[test]
    fn pending_stream_rejects_missing_inconsistent_or_stalled_history() {
        let reuse = |age, startup, prior| {
            uvc_guide_reuse_blocker(5_000_000, 500_000, 10, 0, -1, -1, -1, prior, age, startup)
                .is_null()
        };
        let startup = 1_400_000_000;
        let p = 502_000_000;
        // At 770 ms elapsed, 630 ms of startup + 5020 ms + 100 ms exactly fits.
        assert!(!reuse(769_999_999, startup, p));
        assert!(reuse(770_000_000, startup, p));
        assert!(reuse(1_500_000_000, startup, p));
        assert!(!reuse(1_500_000_001, startup, p));
        assert!(!reuse(-1, startup, p));
        assert!(!reuse(startup, i64::MAX, p));
        assert!(!reuse(startup, 0, p));
        assert!(!reuse(startup, startup, 0));
        assert!(!reuse(startup, startup, 2 * p));
        for (period, raw, output, first) in [
            (p, -1, -1, -1),
            (0, -1, 0, -1),
            (0, -1, -1, 0),
            (0, -2, -1, -2),
            (0, 0, -1, -1),
        ] {
            assert!(
                !uvc_guide_reuse_blocker(
                    5_000_000, 500_000, 10, period, raw, output, first, p, startup, startup
                )
                .is_null()
            );
        }
    }

    #[test]
    fn first_stack_uses_measured_or_conservative_single_frame_timing() {
        // Exposure transitions 2 -> 5 -> 2 -> 1 s, then 2 -> 5 s on the slower sensor.
        for (exposure, hardware, n, live, raw, first, prior, expected) in [
            (
                5_000_000,
                500_000,
                10,
                502_001_198,
                346_593_854,
                1_350_596_250,
                0,
                true,
            ),
            (
                2_000_000,
                500_000,
                4,
                0,
                328_191_041,
                328_191_041,
                502_710_729,
                true,
            ),
            (
                1_000_000,
                500_000,
                2,
                0,
                95_085_937,
                95_085_937,
                501_912_083,
                true,
            ),
            (
                5_000_000,
                1_000_000,
                5,
                0,
                873_096_302,
                873_096_302,
                1_005_711_823,
                false,
            ),
            (
                5_000_000,
                1_000_000,
                5,
                1_005_711_823,
                873_096_302,
                1_878_808_125,
                0,
                true,
            ),
        ] {
            let reason =
                uvc_guide_reuse_blocker(exposure, hardware, n, live, raw, -1, first, prior, 0, 0);
            assert_eq!(reason.is_null(), expected);
        }
    }

    #[test]
    fn first_stack_never_masks_missing_stale_or_slow_input() {
        let reuse = |live, raw, first, prior| {
            uvc_guide_reuse_blocker(2_000_000, 500_000, 4, live, raw, -1, first, prior, 0, 0)
                .is_null()
        };
        let p = 502_000_000;
        assert!(!reuse(0, 0, 0, 0));
        assert!(!reuse(0, 0, p, p));
        assert!(!reuse(0, 0, 0, 2 * p));
        assert!(!reuse(2 * p, 0, 2 * p, p));
        assert!(!reuse(p, 0, 2_750_000_001, p));
        assert!(!reuse(p, 1, 0, p));
        assert!(!reuse(p, p + 100_000_001, 2 * p, p));
        assert!(reuse(0, 0, 0, 530_000_000));
        assert!(!reuse(0, p, p, 530_000_001));
        assert!(!uvc_guide_reuse_blocker(500_000, 500_000, 1, 0, 0, -1, 0, p, 0, 0).is_null());
        assert!(!uvc_guide_reuse_blocker(2_000_000, 500_000, 4, 0, 0, 0, 0, p, 0, 0).is_null());
    }

    #[test]
    fn reuse_rejects_stale_streams_and_unhealthy_cadence() {
        let reuse = |period, raw, output| {
            uvc_guide_reuse_blocker(2_000_000, 500_000, 4, period, raw, output, -1, 0, 0, 0)
                .is_null()
        };
        assert!(reuse(502_000_000, 602_000_000, 2_750_000_000));
        assert!(!reuse(502_000_000, 602_000_001, 2_750_000_000));
        assert!(!reuse(502_000_000, 0, 2_750_000_001));
        assert!(!reuse(502_000_000, 1, 0));
        assert!(!reuse(502_000_000, -1, 0));
        assert!(!reuse(502_000_000, i64::MAX, i64::MAX));
        assert!(!reuse(502_000_000, 0, i64::MAX));
        assert!(!reuse(449_999_999, 0, 0));
        assert!(!reuse(1_004_000_000, 990_000_000, 990_000_000));
        assert_eq!(uvc_guide_prime_us(500_000, 1_004_000_000), 16_000);
        assert_eq!(uvc_guide_prime_us(1_000_000, 1_006_000_000), 0);
    }

    #[test]
    fn warm_start_still_checks_duration_and_sequence() {
        let wait = uvc_capture_wait_ns(FPS_30, 500_000);
        assert_eq!(wait, 500_000_000);
        assert_eq!(uvc_capture_wait_ns(2_000_000, 100_000), 200_000_000);
        assert_eq!(uvc_capture_fresh(10, wait, -1, 0, wait + 9, 1), 0);
        assert_eq!(uvc_capture_fresh(10, wait, -1, 0, wait + 10, 1), 1);
        assert_eq!(uvc_capture_fresh(10, wait, wait + 10, 2, wait + 20, 2), -1);
        assert_eq!(uvc_capture_fresh(10, wait, wait + 10, 1, wait + 9, 2), -1);
        assert_eq!(uvc_capture_fresh(10, 0, -1, 0, wait + 10, 1), -1);
    }
}
