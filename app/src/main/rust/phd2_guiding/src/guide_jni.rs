use crate::backlash::BacklashCompensation;
use crate::calibration::{
    CalibrationAction, CalibrationConfig, CalibrationProgress, CalibrationSession,
};
use crate::guide_filter::{FilterParameters, GuideFilter};
use crate::guide_math::{
    Calibration, auto_select_star, dither_has_settled, match_shift, match_star, project_error,
    reference_stars, rms, usable_stars,
};
use crate::guide_profile::{measure_profile, render_star_view};
use crate::guide_stars::{FrameInfo, SampleLayout, Star, detect_stars, find_star, flatten_stars};
use crate::mass_checker::MassChecker;
use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JFloatArray, JLongArray, ReleaseMode};
use jni::sys::{jboolean, jdouble, jdoubleArray, jfloatArray, jint, jlong, jsize};
use std::panic::{AssertUnwindSafe, catch_unwind};

const STAR_WIDTH: usize = 8;

fn throw(env: &mut JNIEnv<'_>, message: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", message);
}

fn return_floats(env: &mut JNIEnv<'_>, values: &[f32]) -> jfloatArray {
    match env.new_float_array(values.len() as jsize) {
        Ok(array) if env.set_float_array_region(&array, 0, values).is_ok() => array.into_raw(),
        _ => std::ptr::null_mut(),
    }
}

fn return_doubles(env: &mut JNIEnv<'_>, values: &[f64]) -> jdoubleArray {
    match env.new_double_array(values.len() as jsize) {
        Ok(array) if env.set_double_array_region(&array, 0, values).is_ok() => array.into_raw(),
        _ => std::ptr::null_mut(),
    }
}

fn read_floats(env: &mut JNIEnv<'_>, array: &JFloatArray<'_>) -> Result<Vec<f32>, String> {
    // SAFETY: The JNI array remains live for this call and is only read.
    let elements = unsafe { env.get_array_elements(array, ReleaseMode::NoCopyBack) }
        .map_err(|error| error.to_string())?;
    Ok(elements.iter().copied().collect())
}

fn read_longs(env: &mut JNIEnv<'_>, array: &JLongArray<'_>) -> Result<Vec<i64>, String> {
    // SAFETY: The JNI array remains live for this call and is only read.
    let elements = unsafe { env.get_array_elements(array, ReleaseMode::NoCopyBack) }
        .map_err(|error| error.to_string())?;
    Ok(elements.iter().copied().collect())
}

fn parse_stars(values: &[f32]) -> Result<Vec<Star>, String> {
    if !values.len().is_multiple_of(STAR_WIDTH) {
        return Err("Invalid guide star payload".into());
    }
    Ok(values
        .chunks_exact(STAR_WIDTH)
        .map(|star| Star {
            x: star[0],
            y: star[1],
            snr: star[2],
            flux: star[3],
            radius: star[4],
            saturated: star[5] != 0.0,
            hfd: star[6],
            peak_fraction: star[7],
        })
        .collect())
}

fn one_star(values: &[f32]) -> Result<Star, String> {
    parse_stars(values)?
        .into_iter()
        .next()
        .ok_or_else(|| "Guide star is unavailable".into())
}

fn state<T>(handle: jlong) -> Result<&'static mut T, String> {
    let pointer =
        handle_pointer(handle).ok_or_else(|| "Invalid native guide handle".to_string())?;
    if pointer == 0 {
        return Err("Native guide handle is closed".into());
    }
    // SAFETY: State handles are owning pointers from Box::into_raw. Kotlin serializes
    // calls for each handle and destroy consumes it once.
    Ok(unsafe { &mut *(pointer as *mut T) })
}

fn into_handle<T>(value: T) -> jlong {
    Box::into_raw(Box::new(value)) as jlong
}

fn destroy<T>(handle: jlong) {
    let Some(pointer) = handle_pointer(handle) else {
        return;
    };
    if pointer != 0 {
        // SAFETY: The handle came from Box::into_raw and destroy consumes it once.
        unsafe {
            drop(Box::from_raw(pointer as *mut T));
        }
    }
}

fn handle_pointer(handle: jlong) -> Option<usize> {
    let pointer = handle as usize;
    (pointer != 0).then_some(pointer)
}

fn frame_info(
    width: jint,
    height: jint,
    bytes_per_pixel: jint,
    native_bits: jint,
    bayer: jboolean,
    rgb_mode: jint,
) -> Result<FrameInfo, String> {
    let width = usize::try_from(width).map_err(|_| "Invalid guide frame width".to_string())?;
    let height = usize::try_from(height).map_err(|_| "Invalid guide frame height".to_string())?;
    let bytes_per_pixel = usize::try_from(bytes_per_pixel)
        .map_err(|_| "Invalid guide frame bytes per pixel".to_string())?;
    let native_bits = u32::try_from(native_bits)
        .map_err(|_| "Invalid guide frame native bit depth".to_string())?;
    let layout = match rgb_mode {
        1 => SampleLayout::Rgb24,
        2 => SampleLayout::Rgb48,
        _ if bytes_per_pixel == 1 => SampleLayout::Mono8,
        _ => SampleLayout::U16,
    };
    Ok(FrameInfo {
        width,
        height,
        bytes_per_pixel,
        native_bits,
        bayer: bayer != 0,
        layout,
    })
}

fn calibration_config(
    steps: jint,
    distance_px: f32,
    initial_pulse_ms: jint,
    arcsec_per_pixel: f64,
    guide_rate_sidereal: f32,
    declination_deg: f32,
) -> CalibrationConfig {
    CalibrationConfig {
        steps,
        distance_px,
        initial_pulse_ms,
        arcsec_per_pixel: arcsec_per_pixel
            .is_finite()
            .then_some(arcsec_per_pixel as f32),
        guide_rate_sidereal,
        declination_deg,
    }
}

fn calibration_action(action: CalibrationAction) -> Vec<f64> {
    match action {
        CalibrationAction::Pulse {
            direction,
            pulse_ms,
            progress,
        } => {
            let mut values = vec![
                0.0,
                f64::from(direction),
                f64::from(pulse_ms),
                if progress.is_some() { 1.0 } else { 0.0 },
            ];
            append_progress(&mut values, progress);
            values
        }
        CalibrationAction::Complete { outcome, progress } => {
            let calibration = outcome.calibration;
            let advisories = outcome
                .advisories
                .iter()
                .fold(0_i32, |mask, advisory| mask | (1_i32 << advisory));
            let mut values = vec![
                1.0,
                f64::from(calibration.east_x_per_ms),
                f64::from(calibration.east_y_per_ms),
                f64::from(calibration.north_x_per_ms),
                f64::from(calibration.north_y_per_ms),
                f64::from(calibration.dec_backlash_ms),
                f64::from(outcome.pulse_ms),
                f64::from(outcome.east_steps),
                f64::from(outcome.north_steps),
                f64::from(outcome.east_travel_px),
                f64::from(outcome.north_travel_px),
                f64::from(outcome.ra_return_residual_px),
                f64::from(outcome.dec_return_residual_px),
                f64::from(outcome.fit_residual_px),
                f64::from(advisories),
                1.0,
            ];
            append_progress(&mut values, Some(progress));
            values
        }
    }
}

fn append_progress(values: &mut Vec<f64>, progress: Option<CalibrationProgress>) {
    let progress = progress.unwrap_or(CalibrationProgress {
        phase: 0,
        step: 0,
        distance_px: 0.0,
        x_px: 0.0,
        y_px: 0.0,
        pulse_ms: 0,
    });
    values.extend_from_slice(&[
        f64::from(progress.phase),
        f64::from(progress.step),
        f64::from(progress.distance_px),
        f64::from(progress.x_px),
        f64::from(progress.y_px),
        f64::from(progress.pulse_ms),
    ]);
}

fn round_positive(value: f64) -> i32 {
    (value + 0.5).floor() as i32
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_detectStars(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    width: jint,
    height: jint,
    bytes_per_pixel: jint,
    native_bits: jint,
    bayer: jboolean,
    rgb_mode: jint,
    max_stars: jint,
    saturation_level: jint,
    preferred_x: jdouble,
    preferred_y: jdouble,
    include_rejected: jboolean,
) -> jfloatArray {
    if data.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Guide frame is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let info = frame_info(width, height, bytes_per_pixel, native_bits, bayer, rgb_mode)?;
        let max_stars = usize::try_from(max_stars.max(0))
            .map_err(|_| "Invalid guide star limit".to_string())?;
        let preferred = if preferred_x.is_finite() && preferred_y.is_finite() {
            Some((preferred_x as f32, preferred_y as f32))
        } else {
            None
        };
        // SAFETY: The live byte array remains pinned and read-only for this native call.
        let source = unsafe { env.get_array_elements(&data, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: Java bytes and Rust u8 have the same one-byte representation.
        let bytes =
            unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
        let stars = detect_stars(
            bytes,
            info,
            max_stars,
            (saturation_level >= 0).then_some(saturation_level),
            preferred,
            include_rejected != 0,
        )?;
        Ok(flatten_stars(&stars))
    }))
    .unwrap_or_else(|_| Err("Guide star detection panicked".into()));
    match result {
        Ok(values) => return_floats(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_starFind(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    width: jint,
    height: jint,
    bytes_per_pixel: jint,
    native_bits: jint,
    bayer: jboolean,
    rgb_mode: jint,
    base_x: jint,
    base_y: jint,
    search: jint,
    max_adu: jint,
    min_hfd: jdouble,
    max_hfd: jdouble,
) -> jdoubleArray {
    if data.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Guide frame is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let info = frame_info(width, height, bytes_per_pixel, native_bits, bayer, rgb_mode)?;
        let search =
            usize::try_from(search).map_err(|_| "Invalid guide star search radius".to_string())?;
        // SAFETY: The live byte array remains pinned and read-only for this native call.
        let source = unsafe { env.get_array_elements(&data, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: Java bytes and Rust u8 have the same one-byte representation.
        let bytes =
            unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
        let measurement = find_star(
            bytes, info, base_x, base_y, search, max_adu, min_hfd, max_hfd,
        )?;
        Ok(vec![
            measurement.x,
            measurement.y,
            measurement.mass,
            measurement.snr,
            measurement.hfd,
            f64::from(measurement.peak),
            measurement.radius,
            f64::from(measurement.result.code()),
        ])
    }))
    .unwrap_or_else(|_| Err("Guide star measurement panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_matchShift(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    reference: JFloatArray<'_>,
    current: JFloatArray<'_>,
    primary: JFloatArray<'_>,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let reference = parse_stars(&read_floats(&mut env, &reference)?)?;
        let current = parse_stars(&read_floats(&mut env, &current)?)?;
        let primary_values = read_floats(&mut env, &primary)?;
        let primary = if primary_values.is_empty() {
            None
        } else {
            Some(one_star(&primary_values)?)
        };
        Ok(match_shift(&reference, &current, primary)
            .map(|(x, y)| vec![f64::from(x), f64::from(y)])
            .unwrap_or_default())
    }))
    .unwrap_or_else(|_| Err("Guide shift matching panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_trackedShift(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    mass_handle: jlong,
    reference: JFloatArray<'_>,
    current: JFloatArray<'_>,
    primary: JFloatArray<'_>,
    exposure_ms: jint,
    now_ms: jlong,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let reference = parse_stars(&read_floats(&mut env, &reference)?)?;
        let current = parse_stars(&read_floats(&mut env, &current)?)?;
        let primary_values = read_floats(&mut env, &primary)?;
        let primary = if primary_values.is_empty() {
            None
        } else {
            Some(one_star(&primary_values)?)
        };
        let Some(primary_star) = primary else {
            return Ok(vec![1.0, f64::NAN, f64::NAN]);
        };
        if !current.contains(&primary_star) || usable_stars(&[primary_star], true).is_empty() {
            return Ok(vec![1.0, f64::NAN, f64::NAN]);
        }
        let checker = state::<MassChecker>(mass_handle)?;
        checker.set_exposure(exposure_ms, false)?;
        let (rejected, _) = checker.check_mass(f64::from(primary_star.flux), 0.5);
        checker.append(f64::from(primary_star.flux), now_ms);
        if rejected {
            return Ok(vec![2.0, f64::NAN, f64::NAN]);
        }
        Ok(
            match match_shift(&reference, &current, Some(primary_star)) {
                Some((x, y)) => vec![0.0, f64::from(x), f64::from(y)],
                None => vec![3.0, f64::NAN, f64::NAN],
            },
        )
    }))
    .unwrap_or_else(|_| Err("Tracked guide shift calculation panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_matchStar(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    reference: JFloatArray<'_>,
    current: JFloatArray<'_>,
    search_radius_px: f32,
) -> jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let reference = one_star(&read_floats(&mut env, &reference)?)?;
        let current = parse_stars(&read_floats(&mut env, &current)?)?;
        Ok(match_star(&reference, &current, search_radius_px)
            .map(|star| flatten_stars(&[star]))
            .unwrap_or_default())
    }))
    .unwrap_or_else(|_| Err("Guide star matching panicked".into()));
    match result {
        Ok(values) => return_floats(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_referenceStars(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    primary: JFloatArray<'_>,
    stars: JFloatArray<'_>,
    multi_star: jboolean,
) -> jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let primary = one_star(&read_floats(&mut env, &primary)?)?;
        let stars = parse_stars(&read_floats(&mut env, &stars)?)?;
        Ok(flatten_stars(&reference_stars(
            primary,
            &stars,
            multi_star != 0,
        )))
    }))
    .unwrap_or_else(|_| Err("Guide reference selection panicked".into()));
    match result {
        Ok(values) => return_floats(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_usableStars(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    stars: JFloatArray<'_>,
    allow_saturated: jboolean,
) -> jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let stars = parse_stars(&read_floats(&mut env, &stars)?)?;
        Ok(flatten_stars(&usable_stars(&stars, allow_saturated != 0)))
    }))
    .unwrap_or_else(|_| Err("Guide star quality filtering panicked".into()));
    match result {
        Ok(values) => return_floats(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_autoSelectStar(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    stars: JFloatArray<'_>,
) -> jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let stars = parse_stars(&read_floats(&mut env, &stars)?)?;
        Ok(auto_select_star(&stars)
            .map(|star| flatten_stars(&[star]))
            .unwrap_or_default())
    }))
    .unwrap_or_else(|_| Err("Guide star automatic selection panicked".into()));
    match result {
        Ok(values) => return_floats(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_projectError(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    east_x: f32,
    east_y: f32,
    north_x: f32,
    north_y: f32,
    dec_backlash_ms: jint,
    dx: f32,
    dy: f32,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        project_error(
            Calibration {
                east_x_per_ms: east_x,
                east_y_per_ms: east_y,
                north_x_per_ms: north_x,
                north_y_per_ms: north_y,
                dec_backlash_ms,
            },
            dx,
            dy,
        )
        .map(|(east, north)| vec![f64::from(east), f64::from(north)])
        .unwrap_or_default()
    }))
    .unwrap_or_default();
    return_doubles(&mut env, &result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_rms(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    ra_values: JFloatArray<'_>,
    dec_values: JFloatArray<'_>,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let result = rms(
            &read_floats(&mut env, &ra_values)?,
            &read_floats(&mut env, &dec_values)?,
        );
        Ok(vec![
            f64::from(result.ra_px),
            f64::from(result.dec_px),
            f64::from(result.total_px),
        ])
    }))
    .unwrap_or_else(|_| Err("Guide RMS calculation panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_ditherSettled(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    timestamps: JLongArray<'_>,
    ra_errors: JFloatArray<'_>,
    dec_errors: JFloatArray<'_>,
    ra_corrections: JFloatArray<'_>,
    dec_corrections: JFloatArray<'_>,
    started_ms: jlong,
    ra_min_move_px: f32,
    dec_min_move_px: f32,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        let Ok(timestamps) = read_longs(&mut env, &timestamps) else {
            return 0;
        };
        let Ok(ra_errors) = read_floats(&mut env, &ra_errors) else {
            return 0;
        };
        let Ok(dec_errors) = read_floats(&mut env, &dec_errors) else {
            return 0;
        };
        let Ok(ra_corrections) = read_floats(&mut env, &ra_corrections) else {
            return 0;
        };
        let Ok(dec_corrections) = read_floats(&mut env, &dec_corrections) else {
            return 0;
        };
        dither_has_settled(
            &timestamps,
            &ra_errors,
            &dec_errors,
            &ra_corrections,
            &dec_corrections,
            started_ms,
            ra_min_move_px,
            dec_min_move_px,
        ) as jboolean
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_createFilter(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    ra: jboolean,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| into_handle(GuideFilter::new(ra != 0)))).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_destroyFilter(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    destroy::<GuideFilter>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_resetFilter(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if let Err(message) = state::<GuideFilter>(handle).map(GuideFilter::reset) {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_filterResult(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    input: jdouble,
    algorithm: jint,
    aggression: jdouble,
    min_move: jdouble,
    hysteresis: jdouble,
    slope_weight: jdouble,
    fast_switch: jboolean,
    prediction_gain: jdouble,
    period_seconds: jdouble,
    estimate_period: jboolean,
    exposure_factor: jdouble,
    snr: jdouble,
    exposure_seconds: jdouble,
    timestamp_seconds: jdouble,
) -> jdouble {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        state::<GuideFilter>(handle)?.result(
            input,
            algorithm,
            aggression,
            min_move,
            FilterParameters {
                hysteresis,
                slope_weight,
                fast_switch: fast_switch != 0,
                prediction_gain,
                period_seconds,
                estimate_period: estimate_period != 0,
                exposure_factor,
            },
            snr,
            exposure_seconds,
            timestamp_seconds,
        )
    }))
    .unwrap_or_else(|_| Err("PHD2 guide filter panicked".into()));
    match result {
        Ok(value) => value,
        Err(message) => {
            throw(&mut env, &message);
            0.0
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_solveCorrection(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    ra_filter_handle: jlong,
    dec_filter_handle: jlong,
    backlash_handle: jlong,
    east_x_per_ms: f32,
    east_y_per_ms: f32,
    north_x_per_ms: f32,
    north_y_per_ms: f32,
    calibration_backlash_ms: jint,
    dx: f32,
    dy: f32,
    algorithm: jint,
    ra_aggressiveness: f32,
    dec_aggressiveness: f32,
    min_move_px: f32,
    backlash_enabled: jboolean,
    reverse_ra: jboolean,
    reverse_dec: jboolean,
    dec_algorithm: jint,
    dec_min_move_px: f32,
    ra_hysteresis: f64,
    ra_slope_weight: f64,
    ra_fast_switch: jboolean,
    ra_prediction_gain: f64,
    ra_period_seconds: f64,
    ra_estimate_period: jboolean,
    ra_exposure_factor: f64,
    dec_hysteresis: f64,
    dec_slope_weight: f64,
    dec_fast_switch: jboolean,
    dec_prediction_gain: f64,
    dec_period_seconds: f64,
    dec_estimate_period: jboolean,
    dec_exposure_factor: f64,
    snr: f32,
    exposure_seconds: f64,
    timestamp_seconds: f64,
    max_ra_pulse_ms: jint,
    max_dec_pulse_ms: jint,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let calibration = Calibration {
            east_x_per_ms,
            east_y_per_ms,
            north_x_per_ms,
            north_y_per_ms,
            dec_backlash_ms: calibration_backlash_ms,
        };
        let Some((east_axis, north_axis)) = project_error(calibration, dx, dy) else {
            return Ok(Vec::new());
        };
        let ra_rate = east_x_per_ms.hypot(east_y_per_ms);
        let dec_rate = north_x_per_ms.hypot(north_y_per_ms);
        let ra_error = -east_axis * ra_rate;
        let dec_error = -north_axis * dec_rate;
        let ra = state::<GuideFilter>(ra_filter_handle)?.result(
            -f64::from(ra_error),
            algorithm,
            f64::from(ra_aggressiveness),
            f64::from(min_move_px),
            FilterParameters {
                hysteresis: ra_hysteresis,
                slope_weight: ra_slope_weight,
                fast_switch: ra_fast_switch != 0,
                prediction_gain: ra_prediction_gain,
                period_seconds: ra_period_seconds,
                estimate_period: ra_estimate_period != 0,
                exposure_factor: ra_exposure_factor,
            },
            f64::from(snr),
            exposure_seconds,
            timestamp_seconds,
        )? / f64::from(ra_rate);
        let dec = state::<GuideFilter>(dec_filter_handle)?.result(
            -f64::from(dec_error),
            dec_algorithm,
            f64::from(dec_aggressiveness),
            f64::from(dec_min_move_px),
            FilterParameters {
                hysteresis: dec_hysteresis,
                slope_weight: dec_slope_weight,
                fast_switch: dec_fast_switch != 0,
                prediction_gain: dec_prediction_gain,
                period_seconds: dec_period_seconds,
                estimate_period: dec_estimate_period != 0,
                exposure_factor: dec_exposure_factor,
            },
            f64::from(snr),
            exposure_seconds,
            timestamp_seconds,
        )? / f64::from(dec_rate);
        let ra_ms = round_positive(ra.abs()).clamp(0, max_ra_pulse_ms.clamp(1, 5000));
        let dec_ms = round_positive(dec.abs()).clamp(0, max_dec_pulse_ms.clamp(1, 5000));
        let ra_direction = if ra_ms == 0 {
            -1
        } else if (ra > 0.0) ^ (reverse_ra != 0) {
            2
        } else {
            3
        };
        let dec_direction = if dec_ms == 0 {
            -1
        } else if (dec > 0.0) ^ (reverse_dec != 0) {
            0
        } else {
            1
        };
        let compensated_dec_ms = state::<BacklashCompensation>(backlash_handle)?.pulse(
            dec_ms,
            (dec_direction >= 0).then_some(dec_direction),
            calibration_backlash_ms,
            backlash_enabled != 0,
        );
        Ok(vec![
            f64::from(ra_error),
            f64::from(dec_error),
            f64::from(ra_ms),
            f64::from(dec_ms),
            f64::from(ra_direction),
            f64::from(dec_direction),
            f64::from(compensated_dec_ms),
        ])
    }))
    .unwrap_or_else(|_| Err("Guide correction solution panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_createMassChecker(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| into_handle(MassChecker::default()))).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_destroyMassChecker(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    destroy::<MassChecker>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_resetMassChecker(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if let Err(message) = state::<MassChecker>(handle).map(MassChecker::reset) {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_setMassExposure(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    milliseconds: jint,
    automatic: jboolean,
) {
    let result = catch_unwind(AssertUnwindSafe(|| {
        state::<MassChecker>(handle)?.set_exposure(milliseconds, automatic != 0)
    }))
    .unwrap_or_else(|_| Err("PHD2 mass checker panicked".into()));
    if let Err(message) = result {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_checkMass(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    mass: jdouble,
    threshold: jdouble,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let (rejected, limits) = state::<MassChecker>(handle)?.check_mass(mass, threshold);
        Ok(vec![
            if rejected { 1.0 } else { 0.0 },
            limits[0],
            limits[1],
            limits[2],
            limits[3],
        ])
    }))
    .unwrap_or_else(|_| Err("PHD2 mass checker panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_appendMass(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    mass: jdouble,
    now_ms: jlong,
) {
    let result = catch_unwind(AssertUnwindSafe(|| {
        state::<MassChecker>(handle).map(|checker| checker.append(mass, now_ms))
    }))
    .unwrap_or_else(|_| Err("PHD2 mass checker panicked".into()));
    if let Err(message) = result {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_createBacklash(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        into_handle(BacklashCompensation::default())
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_destroyBacklash(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    destroy::<BacklashCompensation>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_resetBacklash(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if let Err(message) = state::<BacklashCompensation>(handle).map(BacklashCompensation::reset) {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_acceptBacklashDirection(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    direction: jint,
) {
    let result = catch_unwind(AssertUnwindSafe(|| {
        state::<BacklashCompensation>(handle)?.accepted(direction)
    }))
    .unwrap_or_else(|_| Err("PHD2 backlash compensation panicked".into()));
    if let Err(message) = result {
        throw(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_backlashPulse(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    base_ms: jint,
    direction: jint,
    backlash_ms: jint,
    enabled: jboolean,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<jint, String> {
        Ok(state::<BacklashCompensation>(handle)?.pulse(
            base_ms,
            (direction >= 0).then_some(direction),
            backlash_ms,
            enabled != 0,
        ))
    }))
    .unwrap_or_else(|_| Err("PHD2 backlash compensation panicked".into()));
    match result {
        Ok(value) => value,
        Err(message) => {
            throw(&mut env, &message);
            0
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_measureProfile(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    width: jint,
    height: jint,
    bytes_per_pixel: jint,
    native_bits: jint,
    bayer: jboolean,
    rgb_mode: jint,
    star: JFloatArray<'_>,
    saturation_level: jint,
) -> jdoubleArray {
    if data.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Guide frame is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let info = frame_info(width, height, bytes_per_pixel, native_bits, bayer, rgb_mode)?;
        let star = one_star(&read_floats(&mut env, &star)?)?;
        // SAFETY: The live byte array remains pinned and read-only for this native call.
        let source = unsafe { env.get_array_elements(&data, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: Java bytes and Rust u8 have the same one-byte representation.
        let bytes =
            unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
        Ok(measure_profile(
            bytes,
            info,
            star,
            (saturation_level >= 0).then_some(saturation_level),
        )?
        .unwrap_or_default())
    }))
    .unwrap_or_else(|_| Err("Guide star profile measurement panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_renderStarView(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    pixels: JFloatArray<'_>,
    width: jint,
    height: jint,
    bayer: jboolean,
    raw: jboolean,
    scale: jint,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let width = usize::try_from(width).map_err(|_| "Invalid guide view width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid guide view height".to_string())?;
        let source = read_floats(&mut env, &pixels)?;
        let (rendered, output_width, output_height) =
            render_star_view(width, height, &source, bayer != 0, raw != 0, scale)?;
        let mut values = Vec::with_capacity(2 + rendered.len());
        values.push(output_width as f64);
        values.push(output_height as f64);
        values.extend(rendered.into_iter().map(f64::from));
        Ok(values)
    }))
    .unwrap_or_else(|_| Err("Guide star view rendering panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_calibrationPulseMs(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    steps: jint,
    distance_px: f32,
    initial_pulse_ms: jint,
    arcsec_per_pixel: jdouble,
    guide_rate_sidereal: f32,
    declination_deg: f32,
) -> jint {
    let result = catch_unwind(AssertUnwindSafe(|| {
        calibration_config(
            steps,
            distance_px,
            initial_pulse_ms,
            arcsec_per_pixel,
            guide_rate_sidereal,
            declination_deg,
        )
        .pulse_ms()
    }))
    .unwrap_or_else(|_| Err("Calibration configuration panicked".into()));
    match result {
        Ok(value) => value,
        Err(message) => {
            throw(&mut env, &message);
            0
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_createCalibration(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    steps: jint,
    distance_px: f32,
    initial_pulse_ms: jint,
    arcsec_per_pixel: jdouble,
    guide_rate_sidereal: f32,
    declination_deg: f32,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| {
        CalibrationSession::new(calibration_config(
            steps,
            distance_px,
            initial_pulse_ms,
            arcsec_per_pixel,
            guide_rate_sidereal,
            declination_deg,
        ))
        .map(into_handle)
    }))
    .unwrap_or_else(|_| Err("Calibration session creation panicked".into()));
    match result {
        Ok(handle) => handle,
        Err(message) => {
            throw(&mut env, &message);
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_destroyCalibration(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    destroy::<CalibrationSession>(handle);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_calibrationStart(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    stars: JFloatArray<'_>,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let stars = parse_stars(&read_floats(&mut env, &stars)?)?;
        Ok(calibration_action(
            state::<CalibrationSession>(handle)?.start(stars)?,
        ))
    }))
    .unwrap_or_else(|_| Err("Calibration session panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_calibrationAdvance(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    stars: JFloatArray<'_>,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let stars = parse_stars(&read_floats(&mut env, &stars)?)?;
        Ok(calibration_action(
            state::<CalibrationSession>(handle)?.advance(stars)?,
        ))
    }))
    .unwrap_or_else(|_| Err("Calibration session panicked".into()));
    match result {
        Ok(values) => return_doubles(&mut env, &values),
        Err(message) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
mod handle_tests {
    use super::handle_pointer;

    #[test]
    fn signed_jlong_handle_preserves_pointer_bits() {
        assert_eq!(handle_pointer(0), None);
        if usize::BITS == 64 {
            assert_eq!(handle_pointer(i64::MIN), Some(1_usize << 63));
            assert_eq!(handle_pointer(-1), Some(usize::MAX));
        }
    }
}
