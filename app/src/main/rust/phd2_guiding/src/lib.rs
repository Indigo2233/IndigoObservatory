//! Rust replacement for the PHD2 Gaussian-process and Z-filter numerical core.

#![allow(unsafe_code)]

mod guider;
mod zfilter;

use guider::GaussianProcessGuider;
use jni::JNIEnv;
use jni::objects::{JClass, JDoubleArray, JObject};
use jni::sys::{jboolean, jdouble, jdoubleArray, jlong, jsize};
use std::panic::{AssertUnwindSafe, catch_unwind};
use zfilter::z_filter_coefficients;

fn model(handle: jlong) -> Option<&'static mut GaussianProcessGuider> {
    let pointer = usize::try_from(handle).ok()?;
    if pointer == 0 {
        return None;
    }
    // SAFETY: `create` returns an owning pointer from `Box::into_raw`; Kotlin serializes calls
    // for one handle and `destroy` consumes it once.
    Some(unsafe { &mut *(pointer as *mut GaussianProcessGuider) })
}

fn throw(env: &mut JNIEnv<'_>, message: &str) {
    let _ = env.throw_new("java/lang/IllegalStateException", message);
}

fn return_doubles(env: &mut JNIEnv<'_>, values: &[f64]) -> jdoubleArray {
    match env.new_double_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_double_array_region(&array, 0, values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_create(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        Box::into_raw(Box::new(GaussianProcessGuider::default())) as jlong
    }))
    .unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_destroy(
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
            drop(Box::from_raw(pointer as *mut GaussianProcessGuider));
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_configure(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    prediction_gain: jdouble,
    period_seconds: jdouble,
    estimate_period: jboolean,
) {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        if !prediction_gain.is_finite()
            || !(0.0..=1.0).contains(&prediction_gain)
            || !period_seconds.is_finite()
            || !(10.0..=2000.0).contains(&period_seconds)
        {
            return Err("Invalid PHD2 predictive parameters".into());
        }
        let model = model(handle).ok_or_else(|| "PHD2 predictive model is closed".to_string())?;
        model.configure(prediction_gain, period_seconds, estimate_period != 0);
        Ok(())
    }));
    match result {
        Ok(Ok(())) => {}
        Ok(Err(message)) => throw(&mut env, &message),
        Err(_) => throw(&mut env, "PHD2 configure panicked"),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_zfilterCoefficients(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    exposure_factor: jdouble,
) -> jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        if !exposure_factor.is_finite() || !(1.0..=20.0).contains(&exposure_factor) {
            return Err("Invalid PHD2 Z-filter exposure factor".into());
        }
        let values = z_filter_coefficients(exposure_factor);
        if values.iter().any(|value| !value.is_finite()) {
            return Err("Invalid PHD2 Z-filter coefficient".into());
        }
        Ok(values)
    }));
    match result {
        Ok(Ok(values)) => return_doubles(&mut env, &values),
        Ok(Err(message)) => {
            throw(&mut env, &message);
            std::ptr::null_mut()
        }
        Err(_) => {
            throw(&mut env, "PHD2 Z-filter panicked");
            std::ptr::null_mut()
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_guide_NativePhd2_result(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    input: jdouble,
    snr: jdouble,
    exposure: jdouble,
    timestamp: jdouble,
    aggression: jdouble,
    min_move: jdouble,
) -> jdouble {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<f64, String> {
        if !input.is_finite()
            || !snr.is_finite()
            || !exposure.is_finite()
            || exposure <= 0.0
            || !timestamp.is_finite()
            || timestamp < 0.0
            || !aggression.is_finite()
            || !(0.0..=1.0).contains(&aggression)
            || !min_move.is_finite()
            || min_move < 0.0
        {
            return Err("Invalid PHD2 guide measurement".into());
        }
        let model = model(handle).ok_or_else(|| "PHD2 predictive model is closed".to_string())?;
        let value = model.result(input, snr, exposure, timestamp, aggression, min_move)?;
        if value.is_finite() {
            Ok(value)
        } else {
            Err("Non-finite PHD2 predictive correction".into())
        }
    }));
    match result {
        Ok(Ok(value)) => value,
        Ok(Err(message)) => {
            throw(&mut env, &message);
            0.0
        }
        Err(_) => {
            throw(&mut env, "PHD2 result panicked");
            0.0
        }
    }
}

#[allow(dead_code)]
fn _array_type(_: JDoubleArray<'_>, _: JObject<'_>) {}
