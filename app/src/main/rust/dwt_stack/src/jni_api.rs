//! Android JNI boundary for deterministic detection and DWT registration.

#![allow(unsafe_code)]

use crate::detection::DetectorWorkspace;
use crate::error::{BackendError, BackendResult};
use crate::register::{RegistrationConfig, Star, match_stars, register_stars_cancellable};
use jni::JNIEnv;
use jni::objects::{JClass, JObject, ReleaseMode};
use jni::sys::{jdouble, jint, jlong, jsize};
use std::panic::{AssertUnwindSafe, catch_unwind};

struct AndroidDetector {
    workspace: DetectorWorkspace,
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
