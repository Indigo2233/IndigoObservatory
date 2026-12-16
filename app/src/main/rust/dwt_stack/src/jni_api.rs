//! Android JNI boundary for deterministic detection and DWT registration.

#![allow(unsafe_code)]

use crate::detection::DetectorWorkspace;
use crate::error::{BackendError, BackendResult};
use crate::register::{RegistrationConfig, Star, match_stars, register_stars_cancellable};
use crate::shift_add::StreamingPwsShiftAdd;
use crate::streaming::{StreamingDrizzle, StreamingMetrics, metrics_from_stars};
use jni::JNIEnv;
use jni::objects::{JClass, JDoubleArray, JFloatArray, JObject, JShortArray, ReleaseMode};
use jni::sys::{jboolean, jdouble, jint, jlong, jsize};
use std::panic::{AssertUnwindSafe, catch_unwind};

const DRIZZLE_INVALID: jint = -1;
const DRIZZLE_COVERAGE_LIMIT: jint = -2;
const DRIZZLE_CANCELLED: jint = -3;

struct AndroidDetector {
    workspace: DetectorWorkspace,
}

fn with_streaming<T>(handle: jlong, action: impl FnOnce(&mut StreamingDrizzle) -> T) -> Option<T> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: `createDrizzle` returns an owning pointer from `Box::into_raw`.
    // Kotlin serializes calls for one handle, and `releaseDrizzle` consumes it once.
    let stack = unsafe { &mut *(pointer as *mut StreamingDrizzle) };
    Some(action(stack))
}

fn with_streaming_shared<T>(
    handle: jlong,
    action: impl FnOnce(&StreamingDrizzle) -> T,
) -> Option<T> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: The pointer is live for the duration of the synchronized JNI call,
    // and this path only creates a shared reference.
    let stack = unsafe { &*(pointer as *const StreamingDrizzle) };
    Some(action(stack))
}

fn with_shift_add<T>(
    handle: jlong,
    action: impl FnOnce(&mut StreamingPwsShiftAdd) -> T,
) -> Option<T> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: `createShiftAdd` returns an owning pointer from `Box::into_raw`.
    // Kotlin serializes calls for one handle, and `releaseShiftAdd` consumes it once.
    let stack = unsafe { &mut *(pointer as *mut StreamingPwsShiftAdd) };
    Some(action(stack))
}

fn with_shift_add_shared<T>(
    handle: jlong,
    action: impl FnOnce(&StreamingPwsShiftAdd) -> T,
) -> Option<T> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: The pointer is live for the duration of the synchronized JNI call,
    // and this path only creates a shared reference.
    let stack = unsafe { &*(pointer as *const StreamingPwsShiftAdd) };
    Some(action(stack))
}

fn read_f64_array(env: &mut JNIEnv<'_>, values: &JDoubleArray<'_>) -> BackendResult<Vec<f64>> {
    let length = env.get_array_length(values).map_err(jni_error)?.max(0) as usize;
    let mut output = vec![0.0; length];
    env.get_double_array_region(values, 0, &mut output)
        .map_err(jni_error)?;
    Ok(output)
}

fn streaming_metrics(
    noise: jdouble,
    fwhm: jdouble,
    has_flux: jboolean,
    flux: jdouble,
) -> BackendResult<StreamingMetrics> {
    Ok(StreamingMetrics {
        noise: noise as f32,
        fwhm: fwhm as f32,
        flux: (has_flux != 0).then_some(flux as f32),
    })
}

fn encode_double_values(env: &mut JNIEnv<'_>, values: Vec<f64>) -> jni::sys::jdoubleArray {
    match env.new_double_array(values.len() as jsize) {
        Ok(array) => {
            // SAFETY: The array was allocated with the exact destination length.
            if env.set_double_array_region(&array, 0, &values).is_err() {
                return std::ptr::null_mut();
            }
            array.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_metricsFromStars(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    radii: JDoubleArray<'_>,
    fluxes: JDoubleArray<'_>,
    noise: jdouble,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> BackendResult<Vec<f64>> {
        let radii = read_f64_array(&mut env, &radii)?;
        let fluxes = read_f64_array(&mut env, &fluxes)?;
        let metrics = metrics_from_stars(&radii, &fluxes, noise as f32)?;
        Ok(vec![
            f64::from(metrics.fwhm),
            metrics.flux.map_or(0.0, f64::from),
            if metrics.flux.is_some() { 1.0 } else { 0.0 },
        ])
    }))
    .unwrap_or_else(|_| {
        Err(BackendError::Message(
            "DWT metric calculation panicked".into(),
        ))
    });
    match result {
        Ok(values) => encode_double_values(&mut env, values),
        Err(error) => {
            throw_runtime(&mut env, &error.to_string());
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_createDrizzle(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    width: jint,
    height: jint,
    channels: jint,
    reference: JFloatArray<'_>,
    noise: jdouble,
    fwhm: jdouble,
    has_flux: jboolean,
    flux: jdouble,
    pixfrac: jdouble,
) -> jlong {
    let Ok(width) = usize::try_from(width) else {
        return 0;
    };
    let Ok(height) = usize::try_from(height) else {
        return 0;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return 0;
    };
    let result = catch_unwind(AssertUnwindSafe(|| -> BackendResult<StreamingDrizzle> {
        let expected = width
            .checked_mul(height)
            .and_then(|value| value.checked_mul(channels))
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        let mut native_env = _env;
        let available = native_env
            .get_array_length(&reference)
            .map_err(jni_error)?
            .max(0) as usize;
        if available < expected {
            return Err(BackendError::BufferLengthMismatch {
                name: "DWT reference pixels",
                expected,
                actual: available,
            });
        }
        let values = unsafe { native_env.get_array_elements(&reference, ReleaseMode::NoCopyBack) }
            .map_err(jni_error)?;
        StreamingDrizzle::new(
            width,
            height,
            channels,
            &values[..expected],
            streaming_metrics(noise, fwhm, has_flux, flux)?,
            pixfrac as f32,
        )
    }))
    .unwrap_or_else(|_| Err(BackendError::Message("DWT drizzle create panicked".into())));
    match result {
        Ok(stack) => Box::into_raw(Box::new(stack)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_accumulateDrizzle(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    pixels: JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    scale: jdouble,
    theta: jdouble,
    tx: jdouble,
    ty: jdouble,
    noise: jdouble,
    fwhm: jdouble,
    has_flux: jboolean,
    flux: jdouble,
    sigma_threshold: jdouble,
    warmup_samples: jint,
    cancelled: JObject<'_>,
) -> jint {
    if pixels.is_null() || cancelled.is_null() {
        return DRIZZLE_INVALID;
    }
    let Ok(width) = usize::try_from(width) else {
        return DRIZZLE_INVALID;
    };
    let Ok(height) = usize::try_from(height) else {
        return DRIZZLE_INVALID;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return DRIZZLE_INVALID;
    };
    let Ok(warmup_samples) = u32::try_from(warmup_samples) else {
        return DRIZZLE_INVALID;
    };
    let expected = width
        .checked_mul(height)
        .and_then(|value| value.checked_mul(channels));
    let Some(expected) = expected else {
        return DRIZZLE_INVALID;
    };
    let available = match env.get_array_length(&pixels) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID,
    };
    if available < expected {
        return DRIZZLE_INVALID;
    }
    let values = match unsafe { env.get_array_elements(&pixels, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return DRIZZLE_INVALID,
    };
    let transform = match crate::geometry::SimilarityTransform::new(scale, theta, tx, ty) {
        Ok(transform) => transform,
        Err(_) => return DRIZZLE_INVALID,
    };
    let metrics = match streaming_metrics(noise, fwhm, has_flux, flux) {
        Ok(metrics) => metrics,
        Err(_) => return DRIZZLE_INVALID,
    };
    let callback = cancelled;
    let mut is_cancelled = || is_cancelled(&mut env, &callback);
    let result = with_streaming(handle, |stack| {
        stack.add_frame(
            &values[..expected],
            width,
            height,
            channels,
            transform,
            metrics,
            sigma_threshold as f32,
            warmup_samples,
            &mut is_cancelled,
        )
    });
    match result {
        Some(Ok(rejected)) => rejected.min(jint::MAX as u64) as jint,
        Some(Err(error)) if error.to_string().contains("cancelled") => DRIZZLE_CANCELLED,
        Some(Err(error)) if error.to_string().contains("coverage limit") => DRIZZLE_COVERAGE_LIMIT,
        _ => DRIZZLE_INVALID,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_readDrizzleRows(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    first_row: jint,
    row_count: jint,
    mean: JFloatArray<'_>,
    m2: JFloatArray<'_>,
    coverage: JShortArray<'_>,
) -> jlong {
    let Ok(first_row) = usize::try_from(first_row) else {
        return DRIZZLE_INVALID as jlong;
    };
    let Ok(row_count) = usize::try_from(row_count) else {
        return DRIZZLE_INVALID as jlong;
    };
    if row_count == 0 {
        return DRIZZLE_INVALID as jlong;
    }
    let Some((width, channels)) =
        with_streaming_shared(handle, |stack| (stack.width(), stack.channels()))
    else {
        return DRIZZLE_INVALID as jlong;
    };
    let Some(samples) = width
        .checked_mul(row_count)
        .and_then(|value| value.checked_mul(channels))
    else {
        return DRIZZLE_INVALID as jlong;
    };
    let Some(pixels) = width.checked_mul(row_count) else {
        return DRIZZLE_INVALID as jlong;
    };
    let mean_len = match env.get_array_length(&mean) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    let coverage_len = match env.get_array_length(&coverage) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    if mean_len < samples || coverage_len < pixels {
        return DRIZZLE_INVALID as jlong;
    }
    let mut mean_values = match unsafe { env.get_array_elements(&mean, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    let mut m2_values = if m2.as_raw().is_null() {
        None
    } else {
        let m2_len = match env.get_array_length(&m2) {
            Ok(length) => length.max(0) as usize,
            Err(_) => return DRIZZLE_INVALID as jlong,
        };
        if m2_len < samples {
            return DRIZZLE_INVALID as jlong;
        }
        match unsafe { env.get_array_elements(&m2, ReleaseMode::CopyBack) } {
            Ok(values) => Some(values),
            Err(_) => return DRIZZLE_INVALID as jlong,
        }
    };
    let mut coverage_buffer = vec![0_u16; pixels];
    let result = with_streaming_shared(handle, |stack| {
        stack.read_rows(
            first_row,
            row_count,
            &mut mean_values[..samples],
            m2_values.as_mut().map(|values| &mut values[..samples]),
            &mut coverage_buffer,
        )
    });
    if !matches!(result, Some(Ok(()))) {
        return DRIZZLE_INVALID as jlong;
    }
    let mut coverage_values =
        match unsafe { env.get_array_elements(&coverage, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return DRIZZLE_INVALID as jlong,
        };
    for (destination, source) in coverage_values[..pixels].iter_mut().zip(coverage_buffer) {
        *destination = source as jni::sys::jshort;
    }
    samples as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_releaseDrizzleM2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let _ = with_streaming(handle, StreamingDrizzle::release_m2);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_releaseDrizzle(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let Ok(pointer) = usize::try_from(handle) else {
        return;
    };
    if pointer != 0 {
        // SAFETY: The handle came from `Box::into_raw` and is consumed exactly once.
        unsafe {
            drop(Box::from_raw(pointer as *mut StreamingDrizzle));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_drizzleRetainedBytes(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_streaming_shared(handle, |stack| {
        stack.retained_bytes().min(jlong::MAX as usize) as jlong
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_drizzleAcceptedFrames(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_streaming_shared(handle, |stack| jlong::from(stack.accepted_frames())).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtDrizzleNative_drizzleRejectedSamples(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_streaming_shared(handle, |stack| {
        stack.rejected_pixels().min(jlong::MAX as u64) as jlong
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_createShiftAdd(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    width: jint,
    height: jint,
    channels: jint,
    reference: JFloatArray<'_>,
    noise: jdouble,
    fwhm: jdouble,
    has_flux: jboolean,
    flux: jdouble,
) -> jlong {
    let Ok(width) = usize::try_from(width) else {
        return 0;
    };
    let Ok(height) = usize::try_from(height) else {
        return 0;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return 0;
    };
    let result = catch_unwind(AssertUnwindSafe(
        || -> BackendResult<StreamingPwsShiftAdd> {
            let expected = width
                .checked_mul(height)
                .and_then(|value| value.checked_mul(channels))
                .ok_or(BackendError::InvalidDimensions { width, height })?;
            let mut native_env = _env;
            let available = native_env
                .get_array_length(&reference)
                .map_err(jni_error)?
                .max(0) as usize;
            if available < expected {
                return Err(BackendError::BufferLengthMismatch {
                    name: "PWS reference pixels",
                    expected,
                    actual: available,
                });
            }
            let values =
                unsafe { native_env.get_array_elements(&reference, ReleaseMode::NoCopyBack) }
                    .map_err(jni_error)?;
            StreamingPwsShiftAdd::new(
                width,
                height,
                channels,
                &values[..expected],
                streaming_metrics(noise, fwhm, has_flux, flux)?,
            )
        },
    ))
    .unwrap_or_else(|_| {
        Err(BackendError::Message(
            "PWS shift-and-add create panicked".into(),
        ))
    });
    match result {
        Ok(stack) => Box::into_raw(Box::new(stack)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_accumulateShiftAdd(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    pixels: JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    scale: jdouble,
    theta: jdouble,
    tx: jdouble,
    ty: jdouble,
    noise: jdouble,
    fwhm: jdouble,
    has_flux: jboolean,
    flux: jdouble,
    sigma_threshold: jdouble,
    warmup_samples: jint,
    cancelled: JObject<'_>,
) -> jint {
    if pixels.is_null() || cancelled.is_null() {
        return DRIZZLE_INVALID;
    }
    let Ok(width) = usize::try_from(width) else {
        return DRIZZLE_INVALID;
    };
    let Ok(height) = usize::try_from(height) else {
        return DRIZZLE_INVALID;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return DRIZZLE_INVALID;
    };
    let Ok(warmup_samples) = u32::try_from(warmup_samples) else {
        return DRIZZLE_INVALID;
    };
    let Some(expected) = width
        .checked_mul(height)
        .and_then(|value| value.checked_mul(channels))
    else {
        return DRIZZLE_INVALID;
    };
    let available = match env.get_array_length(&pixels) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID,
    };
    if available < expected {
        return DRIZZLE_INVALID;
    }
    let values = match unsafe { env.get_array_elements(&pixels, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return DRIZZLE_INVALID,
    };
    let transform = match crate::geometry::SimilarityTransform::new(scale, theta, tx, ty) {
        Ok(transform) => transform,
        Err(_) => return DRIZZLE_INVALID,
    };
    let metrics = match streaming_metrics(noise, fwhm, has_flux, flux) {
        Ok(metrics) => metrics,
        Err(_) => return DRIZZLE_INVALID,
    };
    let callback = cancelled;
    let mut is_cancelled = || is_cancelled(&mut env, &callback);
    let result = with_shift_add(handle, |stack| {
        stack.add_frame(
            &values[..expected],
            width,
            height,
            channels,
            transform,
            metrics,
            sigma_threshold as f32,
            warmup_samples,
            &mut is_cancelled,
        )
    });
    match result {
        Some(Ok(rejected)) => rejected.min(jint::MAX as u64) as jint,
        Some(Err(error)) if error.to_string().contains("cancelled") => DRIZZLE_CANCELLED,
        Some(Err(error)) if error.to_string().contains("coverage limit") => DRIZZLE_COVERAGE_LIMIT,
        _ => DRIZZLE_INVALID,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_readShiftAddRows(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    first_row: jint,
    row_count: jint,
    mean: JFloatArray<'_>,
    m2: JFloatArray<'_>,
    coverage: JShortArray<'_>,
) -> jlong {
    let Ok(first_row) = usize::try_from(first_row) else {
        return DRIZZLE_INVALID as jlong;
    };
    let Ok(row_count) = usize::try_from(row_count) else {
        return DRIZZLE_INVALID as jlong;
    };
    if row_count == 0 {
        return DRIZZLE_INVALID as jlong;
    }
    let Some((width, channels)) =
        with_shift_add_shared(handle, |stack| (stack.width(), stack.channels()))
    else {
        return DRIZZLE_INVALID as jlong;
    };
    let Some(samples) = width
        .checked_mul(row_count)
        .and_then(|value| value.checked_mul(channels))
    else {
        return DRIZZLE_INVALID as jlong;
    };
    let Some(pixels) = width.checked_mul(row_count) else {
        return DRIZZLE_INVALID as jlong;
    };
    let mean_len = match env.get_array_length(&mean) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    let coverage_len = match env.get_array_length(&coverage) {
        Ok(length) => length.max(0) as usize,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    if mean_len < samples || coverage_len < pixels {
        return DRIZZLE_INVALID as jlong;
    }
    let mut mean_values = match unsafe { env.get_array_elements(&mean, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return DRIZZLE_INVALID as jlong,
    };
    let mut m2_values = if m2.as_raw().is_null() {
        None
    } else {
        let m2_len = match env.get_array_length(&m2) {
            Ok(length) => length.max(0) as usize,
            Err(_) => return DRIZZLE_INVALID as jlong,
        };
        if m2_len < samples {
            return DRIZZLE_INVALID as jlong;
        }
        match unsafe { env.get_array_elements(&m2, ReleaseMode::CopyBack) } {
            Ok(values) => Some(values),
            Err(_) => return DRIZZLE_INVALID as jlong,
        }
    };
    let mut coverage_buffer = vec![0_u16; pixels];
    let result = with_shift_add_shared(handle, |stack| {
        stack.read_rows(
            first_row,
            row_count,
            &mut mean_values[..samples],
            m2_values.as_mut().map(|values| &mut values[..samples]),
            &mut coverage_buffer,
        )
    });
    if !matches!(result, Some(Ok(()))) {
        return DRIZZLE_INVALID as jlong;
    }
    let mut coverage_values =
        match unsafe { env.get_array_elements(&coverage, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return DRIZZLE_INVALID as jlong,
        };
    for (destination, source) in coverage_values[..pixels].iter_mut().zip(coverage_buffer) {
        *destination = source as jni::sys::jshort;
    }
    samples as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_releaseShiftAddM2(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let _ = with_shift_add(handle, StreamingPwsShiftAdd::release_m2);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_releaseShiftAdd(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let Ok(pointer) = usize::try_from(handle) else {
        return;
    };
    if pointer != 0 {
        // SAFETY: The handle came from `Box::into_raw` and is consumed exactly once.
        unsafe {
            drop(Box::from_raw(pointer as *mut StreamingPwsShiftAdd));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_shiftAddRetainedBytes(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_shift_add_shared(handle, |stack| {
        stack.retained_bytes().min(jlong::MAX as usize) as jlong
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_shiftAddAcceptedFrames(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_shift_add_shared(handle, |stack| jlong::from(stack.accepted_frames())).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtShiftAddNative_shiftAddRejectedSamples(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_shift_add_shared(handle, |stack| {
        stack.rejected_pixels().min(jlong::MAX as u64) as jlong
    })
    .unwrap_or(0)
}

fn with_detector<T>(handle: jlong, action: impl FnOnce(&mut AndroidDetector) -> T) -> Option<T> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: `createDetector` returns an owning pointer from `Box::into_raw`.
    // Kotlin serializes calls for one handle, and `destroyDetector` consumes it once.
    let detector = unsafe { &mut *(pointer as *mut AndroidDetector) };
    Some(action(detector))
}

fn throw_runtime(env: &mut JNIEnv<'_>, message: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", message);
}

fn is_cancelled(env: &mut JNIEnv<'_>, callback: &JObject<'_>) -> bool {
    if callback.is_null() {
        return false;
    }
    // SAFETY: Kotlin passes `java.util.function.BooleanSupplier`.
    match env.call_method(callback, "isCancelled", "()Z", &[]) {
        Ok(value) => match value.z() {
            Ok(cancelled) => cancelled,
            Err(_) => {
                let _ = env.exception_clear();
                true
            }
        },
        Err(_) => {
            // A callback exception aborts native work. Clear it here so the JNI return path
            // can report cancellation consistently to Kotlin.
            let _ = env.exception_clear();
            true
        }
    }
}

fn jni_error(error: jni::errors::Error) -> BackendError {
    BackendError::Message(error.to_string())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_createDetector(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        Box::into_raw(Box::new(AndroidDetector {
            workspace: DetectorWorkspace::default(),
        })) as jlong
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_destroyDetector(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let Ok(pointer) = usize::try_from(handle) else {
        return;
    };
    if pointer != 0 {
        // SAFETY: The handle came from `Box::into_raw` and is consumed exactly once.
        unsafe {
            drop(Box::from_raw(pointer as *mut AndroidDetector));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_retainedBytes(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jlong {
    with_detector(handle, |detector| {
        detector.workspace.retained_bytes().min(jlong::MAX as usize) as jlong
    })
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_releaseWorkspace(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let _ = with_detector(handle, |detector| detector.workspace.release());
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_detect(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    pixels: jni::objects::JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    maximum_stars: jint,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> BackendResult<Vec<f64>> {
        let width =
            usize::try_from(width).map_err(|_| BackendError::Message("invalid width".into()))?;
        let height =
            usize::try_from(height).map_err(|_| BackendError::Message("invalid height".into()))?;
        let channels = usize::try_from(channels)
            .map_err(|_| BackendError::Message("invalid channel count".into()))?;
        let maximum_stars = usize::try_from(maximum_stars)
            .map_err(|_| BackendError::Message("invalid star limit".into()))?;
        let samples_len = width
            .checked_mul(height)
            .and_then(|value| value.checked_mul(channels))
            .ok_or_else(|| BackendError::Message("image is too large".into()))?;
        if samples_len > jsize::MAX as usize {
            return Err(BackendError::Message(
                "image exceeds JNI array limits".into(),
            ));
        }
        let available = env.get_array_length(&pixels).map_err(jni_error)?.max(0) as usize;
        if available < samples_len {
            return Err(BackendError::Message(
                "image array is shorter than its geometry".into(),
            ));
        }
        // SAFETY: The array guard pins or copies a live primitive array with at least
        // `samples_len` elements. It remains in scope for the full native call, and native
        // code never modifies the read-only view.
        let samples = unsafe { env.get_array_elements(&pixels, ReleaseMode::NoCopyBack) }
            .map_err(jni_error)?;

        let callback = cancelled;
        let converted = {
            let mut cancel_check = || is_cancelled(&mut env, &callback);
            with_detector(handle, |detector| {
                detector.workspace.detect(
                    &samples[..samples_len],
                    width,
                    height,
                    channels,
                    maximum_stars,
                    &mut cancel_check,
                )
            })
        };
        let field = converted
            .ok_or_else(|| BackendError::Message("detector handle is closed".into()))??;
        let mut encoded = vec![
            field.background,
            field.noise,
            field.median_elongation,
            field.stars.len() as f64,
        ];
        encoded.reserve(field.stars.len() * 5);
        for star in field.stars {
            encoded.extend_from_slice(&[star.x, star.y, star.flux, star.radius, star.elongation]);
        }
        Ok(encoded)
    }));
    encode_double_array(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_DwtStarRegistrationNative_register(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    reference: jni::objects::JDoubleArray<'_>,
    source: jni::objects::JDoubleArray<'_>,
    match_radius: jdouble,
    minimum_matches: jint,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> BackendResult<Option<Vec<f64>>> {
        let reference = decode_stars(&mut env, reference)?;
        let source = decode_stars(&mut env, source)?;
        let minimum_matches = usize::try_from(minimum_matches)
            .map_err(|_| BackendError::Message("invalid match minimum".into()))?;
        let config = RegistrationConfig {
            min_matches: minimum_matches,
            match_radius,
            ..RegistrationConfig::default()
        };
        let mut cancel_check = || is_cancelled(&mut env, &cancelled);
        match register_stars_cancellable(&reference, &source, config, &mut cancel_check) {
            Ok(registration) => {
                let transform = registration.transform;
                let pairs = match_stars(&reference, &source, transform, config.match_radius);
                let mut ratios: Vec<f64> = pairs
                    .iter()
                    .filter_map(|&(source_index, reference_index)| {
                        let source_flux = source[source_index].peak;
                        let reference_flux = reference[reference_index].peak;
                        (reference_flux.is_finite()
                            && reference_flux > 0.0
                            && source_flux.is_finite()
                            && source_flux > 0.0)
                            .then_some(source_flux / reference_flux)
                    })
                    .collect();
                ratios.sort_by(f64::total_cmp);
                let transparency = if ratios.is_empty() {
                    0.0
                } else {
                    let middle = ratios.len() / 2;
                    if ratios.len() % 2 == 1 {
                        ratios[middle]
                    } else {
                        (ratios[middle - 1] + ratios[middle]) / 2.0
                    }
                };
                Ok(Some(vec![
                    transform.scale,
                    transform.theta,
                    transform.tx,
                    transform.ty,
                    registration.matches as f64,
                    registration.rms,
                    transparency,
                ]))
            }
            Err(BackendError::Message(message))
                if message.contains("insufficient") || message.contains("failed") =>
            {
                Ok(None)
            }
            Err(error) => Err(error),
        }
    }));
    match result {
        Ok(Ok(Some(values))) => match env.new_double_array(values.len() as jsize) {
            Ok(array) => {
                // SAFETY: The array was just allocated with the exact destination length.
                if env.set_double_array_region(&array, 0, &values).is_err() {
                    return std::ptr::null_mut();
                }
                array.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        },
        Ok(Ok(None)) => std::ptr::null_mut(),
        Ok(Err(error)) => {
            throw_runtime(&mut env, &error.to_string());
            std::ptr::null_mut()
        }
        Err(_) => {
            throw_runtime(&mut env, "native star registration panicked");
            std::ptr::null_mut()
        }
    }
}

fn encode_double_array(
    env: &mut JNIEnv<'_>,
    result: Result<BackendResult<Vec<f64>>, Box<dyn std::any::Any + Send>>,
) -> jni::sys::jdoubleArray {
    match result {
        Ok(Ok(values)) => match env.new_double_array(values.len() as jsize) {
            Ok(array) => {
                // SAFETY: The array was just allocated with the exact destination length.
                if env.set_double_array_region(&array, 0, &values).is_err() {
                    return std::ptr::null_mut();
                }
                array.into_raw()
            }
            Err(_) => std::ptr::null_mut(),
        },
        Ok(Err(error)) => {
            throw_runtime(env, &error.to_string());
            std::ptr::null_mut()
        }
        Err(_) => {
            throw_runtime(env, "native star detection panicked");
            std::ptr::null_mut()
        }
    }
}

fn decode_stars(
    env: &mut JNIEnv<'_>,
    encoded: jni::objects::JDoubleArray<'_>,
) -> BackendResult<Vec<Star>> {
    // SAFETY: Reading the immutable JNI array length does not mutate JVM state.
    let length = env.get_array_length(&encoded).map_err(jni_error)?.max(0) as usize;
    if length % 3 != 0 {
        return Err(BackendError::Message(
            "star array must contain x, y, peak triples".into(),
        ));
    }
    let mut values = vec![0.0_f64; length];
    // SAFETY: The destination has exactly `length` elements and the source reference is live.
    env.get_double_array_region(&encoded, 0, &mut values)
        .map_err(jni_error)?;
    Ok(values
        .chunks_exact(3)
        .map(|star| Star {
            x: star[0],
            y: star[1],
            peak: star[2],
        })
        .collect())
}
