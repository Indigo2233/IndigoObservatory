use super::{MAX_INPUT, MAX_INTERVAL_100NS, MIN_INTERVAL_100NS, uvc_diag_interval};
use std::{hash::DefaultHasher, hash::Hasher, slice};

// Keep in sync with cpp/uvc/uvc_diagnostic.h.
const EXPOSURE: u32 = 1;
const GAIN: u32 = 2;
const TRIAL_EXPOSURE: u32 = 3;
const PREVIEW_LONG_EXPOSURE: u32 = 4;
const INVALID: i32 = -1;
const UNSUPPORTED: i32 = -2;
const RANGE: i32 = -3;
const TOO_LONG: i32 = -4;
const EXACT: i32 = 0;
const ROUNDED: i32 = 1;
const MISMATCH: i32 = 2;

pub(crate) const EXPOSURE_UNIT_US: i64 = 100;
pub(crate) const TICKS_PER_US: i64 = 10;
const NS_PER_TICK: i64 = 100;
const SECOND_NS: i64 = 1_000_000_000;

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_exposure_us(raw: i64) -> i64 {
    if (1..=i64::from(u32::MAX)).contains(&raw) {
        raw * EXPOSURE_UNIT_US
    } else {
        -1
    }
}

fn valid_interval(interval: u32) -> bool {
    (MIN_INTERVAL_100NS..=MAX_INTERVAL_100NS).contains(&interval)
}

/// The caller must also check the camera's writable range after selecting
/// manual exposure. Neither the preset nor the readback proves integration.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_trial_valid(exposure_us: i64) -> i32 {
    i32::from(matches!(exposure_us, 500_000 | 1_000_000))
}

/// Only the preview path accepts arbitrary long control settings. Keep the
/// maximum no longer than the slowest supported period so the restart drain
/// remains bounded. The camera must also verify the exact step in target().
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_preview_long_valid(exposure_us: i64) -> i32 {
    i32::from(
        (EXPOSURE_UNIT_US..=i64::from(MAX_INTERVAL_100NS) / TICKS_PER_US).contains(&exposure_us)
            && exposure_us % EXPOSURE_UNIT_US == 0,
    )
}

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_trial_score(format: u32, width: u32, height: u32, interval: u32) -> u64 {
    let score = super::uvc_diag_score(format, width, height, interval);
    if score == u64::MAX {
        return score;
    }
    // Replace the usual rate preference with the longest real period first.
    // For a tie the low 32 bits (distance from 15 fps) would be identical.
    (u64::from(MAX_INTERVAL_100NS - interval) << 32) | (score >> 32)
}

/// Take the last point of a continuous descriptor inside diagnostic limits.
/// If the step is unknown we only have evidence for the default.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_trial_interval(min: u32, max: u32, step: u32, default: u32) -> u32 {
    let limit = max.min(MAX_INTERVAL_100NS);
    if min == 0 || min > limit {
        return 0;
    }
    let ticks = if min == max {
        min
    } else if step == 0 {
        default
    } else {
        limit - (limit - min) % step
    };
    if uvc_diag_interval_valid(min, max, step, default, ticks) == 1 {
        ticks
    } else {
        0
    }
}

/// Revalidate a previous choice against this session's continuous descriptor.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_interval_valid(
    min: u32,
    max: u32,
    step: u32,
    default: u32,
    ticks: u32,
) -> i32 {
    if min == 0 || !valid_interval(ticks) || !(min..=max).contains(&ticks) {
        return 0;
    }
    i32::from(
        min == max
            || if step == 0 {
                ticks == default
            } else {
                (ticks - min).is_multiple_of(step)
            },
    )
}

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_fits(exposure_us: i64, interval: u32) -> i32 {
    let range = EXPOSURE_UNIT_US..=i64::from(interval) / TICKS_PER_US;
    i32::from(valid_interval(interval) && (exposure_us == -1 || range.contains(&exposure_us)))
}

/// Preserve the normal diagnostic cadence when possible. Otherwise move
/// up the descriptor's interval grid, rounding toward a longer period.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_interval_for(
    min: u32,
    max: u32,
    step: u32,
    default: u32,
    exposure_us: i64,
) -> u32 {
    let preferred = uvc_diag_interval(min, max, step, default);
    if uvc_diag_fits(exposure_us, preferred) == 1 {
        return preferred;
    }
    let limit = max.min(MAX_INTERVAL_100NS);
    if min == 0 || min > limit || step == 0 || uvc_diag_fits(exposure_us, limit) == 0 {
        return 0;
    }
    // Exposure and limit were bounded above. Do not invent a rate between
    // the final grid point and an unaligned maximum.
    let required = (exposure_us * TICKS_PER_US).max(i64::from(MIN_INTERVAL_100NS)) as u32;
    let count = required.saturating_sub(min).div_ceil(step);
    if count > (limit - min) / step {
        return 0;
    }
    min + count * step
}

fn target(
    kind: u32,
    request: i64,
    min: i64,
    max: i64,
    step: i64,
    interval: u32,
) -> Result<i64, i32> {
    let (unit, wire_min, wire_max) = match kind {
        EXPOSURE | TRIAL_EXPOSURE | PREVIEW_LONG_EXPOSURE => {
            (EXPOSURE_UNIT_US, 1, i64::from(u32::MAX))
        }
        GAIN => (1, 0, i64::from(u16::MAX)),
        _ => return Err(INVALID),
    };
    let long = matches!(kind, TRIAL_EXPOSURE | PREVIEW_LONG_EXPOSURE);
    if min == -1 || max == -1 || (long && step == -1) {
        return Err(UNSUPPORTED);
    }
    // Ordinary controls permit missing GET_RES with mandatory readback.
    let step = if step == -1 { 1 } else { step };
    if min < wire_min || max < min || max > wire_max || !(1..=wire_max).contains(&step) {
        return Err(INVALID);
    }
    if !(min * unit..=max * unit).contains(&request) {
        return Err(RANGE);
    }
    if long {
        // Never round a long write. The preview planner has already rounded
        // the user's entry and diagnostics allow only the two trial presets.
        if !valid_interval(interval)
            || uvc_diag_preview_long_valid(request) == 0
            || (kind == TRIAL_EXPOSURE && uvc_diag_trial_valid(request) == 0)
        {
            return Err(INVALID);
        }
        let raw = request / unit;
        return if (raw - min) % step == 0 {
            Ok(raw)
        } else {
            Err(INVALID)
        };
    }
    // Round once in the request domain. Rounding first to 100 us and then
    // to the camera's step can cross a midpoint. Ties favor the higher step.
    let delta = request - min * unit;
    let quantum = step * unit;
    let steps = nearest_steps(delta, quantum, (max - min) / step);
    let raw = min + steps * step;
    if kind == EXPOSURE {
        if !valid_interval(interval) {
            return Err(INVALID);
        }
        if uvc_diag_fits(request.max(raw * unit), interval) == 0 {
            return Err(TOO_LONG);
        }
    }
    Ok(raw)
}

/// Inputs bounded by the UVC wire range. Exact ties round up.
pub(crate) fn nearest_steps(delta: i64, quantum: i64, available: i64) -> i64 {
    ((delta + quantum / 2) / quantum).min(available)
}

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_target(
    kind: u32,
    request: i64,
    min: i64,
    max: i64,
    step: i64,
    interval: u32,
) -> i64 {
    target(kind, request, min, max, step, interval).unwrap_or_else(i64::from)
}

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_readback(
    kind: u32,
    request: i64,
    min: i64,
    max: i64,
    step: i64,
    interval: u32,
    actual: i64,
) -> i32 {
    let expected = match target(kind, request, min, max, step, interval) {
        Ok(value) => value,
        Err(err) => return err,
    };
    if actual == -1 {
        return UNSUPPORTED;
    }
    if !(min..=max).contains(&actual) {
        return INVALID;
    }
    let applied = if kind != GAIN {
        let us = uvc_diag_exposure_us(actual);
        if kind == EXPOSURE && uvc_diag_fits(us, interval) == 0 {
            return TOO_LONG;
        }
        us
    } else {
        actual
    };
    if actual != expected {
        MISMATCH
    } else if applied != request {
        ROUNDED
    } else {
        EXACT
    }
}

#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_ae(policy: i32, current: i32, mask: i32) -> i32 {
    // UVC CT_AE_MODE_CONTROL. Shutter priority permits manual exposure
    // with automatic iris. Aperture priority permits automatic exposure.
    let (preferred, alternate) = match policy {
        0 => return 0,
        1 => (1, 4),
        2 => (2, 8),
        _ => return INVALID,
    };
    if current == -1 {
        return UNSUPPORTED;
    }
    if !matches!(current, 1 | 2 | 4 | 8) || !(-1..=15).contains(&mask) {
        return INVALID;
    }
    if mask == -1 {
        // Retain a known compatible mode. Otherwise try the preferred
        // setting and require confirmation before writing exposure or gain.
        return if current == alternate {
            alternate
        } else {
            preferred
        };
    }
    if mask & preferred != 0 {
        preferred
    } else if mask & alternate != 0 {
        alternate
    } else {
        UNSUPPORTED
    }
}

/// Give the sensor two frame periods plus one integration after restart.
/// If integration is unknown, budget a whole frame period for it.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_wait_ns(interval: u32, exposure_us: i64) -> i64 {
    if uvc_diag_fits(exposure_us, interval) == 0 {
        return -1;
    }
    let period = i64::from(interval) * NS_PER_TICK;
    let integration = if exposure_us == -1 {
        period
    } else {
        exposure_us * 1_000
    };
    2 * period + integration
}

/// Allow at least two further periods after the longest drain, bounded to
/// 26 seconds by the diagnostic's maximum five-second frame interval.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_timeout_ns(interval: u32) -> i64 {
    if !valid_interval(interval) {
        return -1;
    }
    (6 * SECOND_NS).max(5 * i64::from(interval) * NS_PER_TICK + SECOND_NS)
}

/// Require one hardware period. A setting within the negotiated interval
/// or an unknown integration uses the descriptor period (exposure_us = -1).
#[unsafe(no_mangle)]
pub extern "C" fn uvc_capture_wait_ns(interval: u32, exposure_us: i64) -> i64 {
    if !valid_interval(interval)
        || (exposure_us != -1 && uvc_diag_preview_long_valid(exposure_us) == 0)
    {
        return -1;
    }
    (i64::from(interval) * NS_PER_TICK).max(exposure_us * 1_000)
}

/// Allow the device to slow down without assuming it will. The existing
/// freshness check also requires two advancing frames before acceptance.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_preview_long_wait_ns(interval: u32, exposure_us: i64) -> i64 {
    let period = uvc_capture_wait_ns(interval, exposure_us);
    if exposure_us < 0 || period < 0 {
        -1
    } else {
        3 * period
    }
}

/// Allow the startup drain and first capture even if the camera slows down.
/// The five-second exposure and period limits cap this at 26 s.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_preview_long_timeout_ns(interval: u32, exposure_us: i64) -> i64 {
    let timeout = uvc_diag_timeout_ns(interval);
    if timeout < 0 || uvc_diag_preview_long_valid(exposure_us) == 0 {
        return -1;
    }
    timeout
        .max(10 * SECOND_NS)
        .max(5 * exposure_us * 1_000 + SECOND_NS)
}

/// Compare sequence numbers modulo 2^32. A jump of half the sequence
/// space or more is ambiguous or backwards. A restart resets both clocks.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_fresh(
    epoch_ns: i64,
    wait_ns: i64,
    discarded: u32,
    previous_ns: i64,
    previous_seq: u32,
    frame_ns: i64,
    seq: u32,
) -> i32 {
    fresh(
        epoch_ns,
        wait_ns,
        discarded >= 2 || wait_ns == 0,
        previous_ns,
        previous_seq,
        frame_ns,
        seq,
    )
}

/// Enforce timestamps and sequence without the two extra cold-start frames.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_capture_fresh(
    epoch_ns: i64,
    wait_ns: i64,
    previous_ns: i64,
    previous_seq: u32,
    frame_ns: i64,
    seq: u32,
) -> i32 {
    if wait_ns <= 0 {
        return INVALID;
    }
    fresh(
        epoch_ns,
        wait_ns,
        true,
        previous_ns,
        previous_seq,
        frame_ns,
        seq,
    )
}

fn fresh(
    epoch_ns: i64,
    wait_ns: i64,
    drained: bool,
    previous_ns: i64,
    previous_seq: u32,
    frame_ns: i64,
    seq: u32,
) -> i32 {
    if epoch_ns < 0 || wait_ns < 0 || previous_ns < -1 || frame_ns < epoch_ns {
        return INVALID;
    }
    if previous_ns != -1
        && (frame_ns <= previous_ns || !(1..1 << 31).contains(&seq.wrapping_sub(previous_seq)))
    {
        return INVALID;
    }
    i32::from(drained && frame_ns - epoch_ns >= wait_ns)
}

/// In-session hint for exact byte repeats. Padding, metadata or JPEG encoding
/// may change even on repeated exposures. Never use this as a freshness test.
///
/// # Safety
/// Non-null data must point to at least length initialized bytes.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_fingerprint(data: *const u8, length: usize) -> u64 {
    if data.is_null() || !(1..=MAX_INPUT).contains(&length) {
        return 0;
    }
    let mut hasher = DefaultHasher::new();
    // SAFETY: The length is bounded and the caller supplies readable bytes.
    hasher.write(unsafe { slice::from_raw_parts(data, length) });
    hasher.finish()
}
