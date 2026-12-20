use jni::objects::{JClass, JDoubleArray, JFloatArray, JObject, ReleaseMode};
use jni::sys::{jboolean, jint};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;
const CANCELLED: jint = -3;

#[derive(Clone, Copy)]
pub(crate) struct QualityRequest {
    pub(crate) width: usize,
    pub(crate) height: usize,
    pub(crate) channels: usize,
    pub(crate) left: usize,
    pub(crate) top: usize,
    pub(crate) roi_width: usize,
    pub(crate) roi_height: usize,
    pub(crate) edges: [bool; 4],
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct Quality {
    pub(crate) score: f64,
    pub(crate) sharpness: f64,
    pub(crate) noise: f64,
    pub(crate) contrast: f64,
    pub(crate) target_fraction: f64,
    pub(crate) rejection: i32,
}

impl Quality {
    fn values(self) -> [f64; 6] {
        [
            self.score,
            self.sharpness,
            self.noise,
            self.contrast,
            self.target_fraction,
            f64::from(self.rejection),
        ]
    }
}

fn luma(samples: &[f32], request: QualityRequest, x: usize, y: usize) -> f32 {
    let index = (y * request.width + x) * request.channels;
    if request.channels == 1 {
        samples[index]
    } else {
        samples[index] * 0.2126 + samples[index + 1] * 0.7152 + samples[index + 2] * 0.0722
    }
}

fn smooth(samples: &[f32], request: QualityRequest, x: usize, y: usize) -> f64 {
    let left = x.saturating_sub(1);
    let right = (x + 1).min(request.width - 1);
    let top = y.saturating_sub(1);
    let bottom = (y + 1).min(request.height - 1);
    let numerator = luma(samples, request, x, y) * 4.0
        + luma(samples, request, left, y) * 2.0
        + luma(samples, request, right, y) * 2.0
        + luma(samples, request, x, top) * 2.0
        + luma(samples, request, x, bottom) * 2.0
        + luma(samples, request, left, top)
        + luma(samples, request, right, top)
        + luma(samples, request, left, bottom)
        + luma(samples, request, right, bottom);
    f64::from(numerator) / 16.0
}

fn quantile(histogram: &[i32], count: usize, fraction: f64) -> f64 {
    let target = ((count as f64 * fraction).ceil() as usize).max(1);
    let mut cumulative = 0_usize;
    for (index, value) in histogram.iter().enumerate() {
        cumulative += (*value).max(0) as usize;
        if cumulative >= target {
            return index as f64 / 1023.0;
        }
    }
    0.0
}

pub(crate) fn measure_quality(
    samples: &[f32],
    request: QualityRequest,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Quality, String> {
    if request.width == 0
        || request.height == 0
        || !matches!(request.channels, 1 | 3)
        || request.roi_width < 12
        || request.roi_height < 12
        || request.left.checked_add(request.roi_width).is_none()
        || request.top.checked_add(request.roi_height).is_none()
        || request.left + request.roi_width > request.width
        || request.top + request.roi_height > request.height
    {
        return Err("invalid planetary quality geometry".to_string());
    }
    let expected = request
        .width
        .checked_mul(request.height)
        .and_then(|pixels| pixels.checked_mul(request.channels))
        .ok_or_else(|| "planetary quality sample size overflow".to_string())?;
    if samples.len() < expected {
        return Err("truncated planetary quality samples".to_string());
    }

    let right = request.left + request.roi_width;
    let bottom = request.top + request.roi_height;
    let stride = ((request.roi_width * request.roi_height) as f64 / 200_000.0)
        .sqrt()
        .max(1.0) as usize;
    let stride = stride.max(1);
    let mut histogram = [0_i32; 1024];
    let mut noise_histogram = [0_i32; 1024];
    let mut count = 0_usize;
    let mut saturated = 0_usize;
    for y in (request.top + 2..bottom - 2).step_by(stride) {
        if cancelled() {
            return Err("cancelled".to_string());
        }
        for x in (request.left + 2..right - 2).step_by(stride) {
            let value = luma(samples, request, x, y);
            if !value.is_finite() {
                continue;
            }
            histogram[(value * 1023.0).clamp(0.0, 1023.0) as usize] += 1;
            if value >= 0.995 {
                saturated += 1;
            }
            let laplacian = 4.0 * value
                - luma(samples, request, x - 1, y)
                - luma(samples, request, x + 1, y)
                - luma(samples, request, x, y - 1)
                - luma(samples, request, x, y + 1);
            noise_histogram[(laplacian.abs() * 1023.0).clamp(0.0, 1023.0) as usize] += 1;
            count += 1;
        }
    }

    let background = quantile(&histogram, count, 0.1);
    let high = quantile(&histogram, count, 0.98);
    let contrast = high - background;
    let noise = quantile(&noise_histogram, count, 0.5) / 3.016;
    let threshold = background + 0.006_f64.max((contrast * 0.12).max(noise * 4.0));
    let mut target = 0_usize;
    let mut gradient = 0.0_f64;
    for y in (request.top + 2..bottom - 2).step_by(stride) {
        if cancelled() {
            return Err("cancelled".to_string());
        }
        for x in (request.left + 2..right - 2).step_by(stride) {
            let value = smooth(samples, request, x, y);
            if !value.is_finite() || value <= threshold || value >= 0.995 {
                continue;
            }
            let gx =
                (smooth(samples, request, x + 1, y) - smooth(samples, request, x - 1, y)) * 0.5;
            let gy =
                (smooth(samples, request, x, y + 1) - smooth(samples, request, x, y - 1)) * 0.5;
            if !gx.is_finite() || !gy.is_finite() {
                continue;
            }
            gradient += (gx * gx + gy * gy - noise * noise * 0.15).max(0.0);
            target += 1;
        }
    }

    let edge_step = (request.width.min(request.height) / 512).max(1);
    let mut border_signal = 0_usize;
    let mut border_count = 0_usize;
    for x in (1..request.width - 1).step_by(edge_step) {
        for y in [1, request.height - 2] {
            if (y == 1 && !request.edges[1]) || (y == request.height - 2 && !request.edges[3]) {
                continue;
            }
            if x >= request.left && x < right && y >= request.top && y < bottom {
                border_count += 1;
                if luma(samples, request, x, y) > threshold as f32 {
                    border_signal += 1;
                }
            }
        }
    }
    for y in (1..request.height - 1).step_by(edge_step) {
        for x in [1, request.width - 2] {
            if (x == 1 && !request.edges[0]) || (x == request.width - 2 && !request.edges[2]) {
                continue;
            }
            if x >= request.left && x < right && y >= request.top && y < bottom {
                border_count += 1;
                if luma(samples, request, x, y) > threshold as f32 {
                    border_signal += 1;
                }
            }
        }
    }

    let fraction = target as f64 / count.max(1) as f64;
    let sharpness = (gradient / target.max(1) as f64).sqrt();
    let snr = contrast / noise.max(0.001);
    let rejection = if saturated as f64 > count as f64 * 0.25 {
        2
    } else if count < 32 || contrast < 0.008 {
        1
    } else if snr < 5.0 {
        4
    } else if target < 20 || sharpness < 0.00015 {
        1
    } else if border_count > 0
        && border_signal as f64 > border_count as f64 * 0.04
        && fraction < 0.65
    {
        3
    } else {
        0
    };
    let score = (sharpness / contrast.max(0.02) * (snr / (snr + 8.0)) * contrast.sqrt() * 10.0)
        .clamp(0.0, 1.0);
    Ok(Quality {
        score: if rejection == 0 { score } else { 0.0 },
        sharpness,
        noise,
        contrast,
        target_fraction: fraction,
        rejection,
    })
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_PlanetaryQualityNative_measure(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    samples_array: JFloatArray<'_>,
    result_array: JDoubleArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    left: jint,
    top: jint,
    roi_width: jint,
    roi_height: jint,
    edge_left: jboolean,
    edge_top: jboolean,
    edge_right: jboolean,
    edge_bottom: jboolean,
    cancelled: JObject<'_>,
) -> jint {
    let Ok(width) = usize::try_from(width) else {
        return INVALID_INPUT;
    };
    let Ok(height) = usize::try_from(height) else {
        return INVALID_INPUT;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return INVALID_INPUT;
    };
    let Ok(left) = usize::try_from(left) else {
        return INVALID_INPUT;
    };
    let Ok(top) = usize::try_from(top) else {
        return INVALID_INPUT;
    };
    let Ok(roi_width) = usize::try_from(roi_width) else {
        return INVALID_INPUT;
    };
    let Ok(roi_height) = usize::try_from(roi_height) else {
        return INVALID_INPUT;
    };
    if matches!(
        env.is_same_object(&samples_array, &result_array),
        Ok(true) | Err(_)
    ) {
        return INVALID_INPUT;
    }
    let samples = match unsafe { env.get_array_elements(&samples_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut result = match unsafe { env.get_array_elements(&result_array, ReleaseMode::CopyBack) } {
        Ok(values) if values.len() >= 6 => values,
        _ => return INVALID_INPUT,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID_INPUT,
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID_INPUT,
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    // SAFETY: Both function pointers are copied from the live JNI invocation table.
    let call = unsafe { (**native_env).CallBooleanMethodA };
    let exception_check = unsafe { (**native_env).ExceptionCheck };
    let request = QualityRequest {
        width,
        height,
        channels,
        left,
        top,
        roi_width,
        roi_height,
        edges: [
            edge_left != 0,
            edge_top != 0,
            edge_right != 0,
            edge_bottom != 0,
        ],
    };
    // SAFETY: The float array is pinned read-only for this call, and its length is supplied by
    // the live JNI element guard.
    let samples_slice = unsafe { std::slice::from_raw_parts(samples.as_ptr(), samples.len()) };
    // SAFETY: The result array is a distinct pinned copy-back guard. The mutable slice ends
    // before that guard is released.
    let result_slice = unsafe { std::slice::from_raw_parts_mut(result.as_mut_ptr(), result.len()) };
    let status = catch_unwind(AssertUnwindSafe(|| {
        measure_quality(samples_slice, request, || {
            // SAFETY: The callback object and method ID stay valid for this synchronous call.
            // The callback is invoked while the float array is pinned, and the Kotlin predicate
            // reads an atomic cancellation flag without re-entering this native module.
            match call {
                Some(call) => {
                    let value =
                        unsafe { call(native_env, cancelled_raw, method_raw, std::ptr::null()) };
                    exception_check
                        .map(|check| unsafe { check(native_env) != 0 })
                        .unwrap_or(true)
                        || value != 0
                }
                None => true,
            }
        })
    }));
    match status {
        Ok(Ok(quality)) => {
            result_slice[..6].copy_from_slice(&quality.values());
            0
        }
        Ok(Err(message)) if message == "cancelled" => CANCELLED,
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn image(width: usize, height: usize) -> Vec<f32> {
        let mut values = vec![0.1_f32; width * height];
        let center_x = width as f32 * 0.5;
        let center_y = height as f32 * 0.5;
        for y in 0..height {
            for x in 0..width {
                let dx = (x as f32 - center_x) / (width as f32 * 0.34);
                let dy = (y as f32 - center_y) / (height as f32 * 0.34);
                let radius = (dx * dx + dy * dy).sqrt();
                if radius < 1.0 {
                    values[y * width + x] = 0.35 + 0.45 * (1.0 - radius);
                }
            }
        }
        values
    }

    fn request() -> QualityRequest {
        QualityRequest {
            width: 160,
            height: 120,
            channels: 1,
            left: 20,
            top: 4,
            roi_width: 120,
            roi_height: 112,
            edges: [true; 4],
        }
    }

    #[test]
    fn valid_disk_is_measured_and_roi_outside_signal_is_ignored() {
        let mut values = image(160, 120);
        let quality = measure_quality(&values, request(), || false).expect("quality");
        assert_eq!(quality.rejection, 0);
        assert!(quality.score > 0.0);
        for y in 0..120 {
            for x in 0..18 {
                values[y * 160 + x] = (x * 37 + y * 13) as f32 / 5000.0;
            }
        }
        let polluted = measure_quality(&values, request(), || false).expect("quality");
        assert_eq!(quality.score, polluted.score);
    }

    #[test]
    fn black_uniform_roi_is_low_signal() {
        let values = vec![0.0_f32; 160 * 120];
        let quality = measure_quality(&values, request(), || false).expect("quality");
        assert_eq!(quality.rejection, 1);
        assert_eq!(quality.score, 0.0);
    }

    #[test]
    fn cancellation_is_observed_between_rows() {
        let values = image(160, 120);
        let mut checks = 0;
        let error = measure_quality(&values, request(), || {
            checks += 1;
            checks == 2
        })
        .expect_err("cancelled");
        assert_eq!(error, "cancelled");
        assert_eq!(checks, 2);
    }

    #[test]
    fn edge_flags_apply_to_the_matching_physical_sides() {
        let mut values = image(160, 120);
        let request = QualityRequest {
            width: 160,
            height: 120,
            channels: 1,
            left: 0,
            top: 0,
            roi_width: 160,
            roi_height: 120,
            edges: [false, true, false, true],
        };
        for x in 1..159 {
            values[160 + x] = 1.0;
            values[118 * 160 + x] = 1.0;
        }
        let with_horizontal_edges = measure_quality(&values, request, || false).expect("edges");
        let without_horizontal_edges = measure_quality(
            &values,
            QualityRequest {
                edges: [false; 4],
                ..request
            },
            || false,
        )
        .expect("edges");
        assert_eq!(with_horizontal_edges.rejection, 3);
        assert_eq!(without_horizontal_edges.rejection, 0);
    }
}
