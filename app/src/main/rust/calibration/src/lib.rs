use jni::objects::{JByteBuffer, JClass, JFloatArray, JObject, JShortArray, ReleaseMode};
use jni::sys::{jboolean, jdouble, jint, jlong};
use jni::JNIEnv;

const INVALID: jint = -1;
const NONFINITE_INPUT: jint = -2;
const CANCELLED: jint = -3;
const NONFINITE_OUTPUT: jint = -4;
const INVALID_SOURCE: jint = -5;
const INVALID_FLAT: jint = -6;

fn cancellation_callback(
    env: &JNIEnv,
    cancelled: &JObject,
    method: jni::objects::JMethodID,
) -> impl FnMut() -> bool {
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = method.into_raw();
    let call = unsafe { (**native_env).CallBooleanMethodA };
    let exception_check = unsafe { (**native_env).ExceptionCheck };
    let exception_clear = unsafe { (**native_env).ExceptionClear };
    move || match call {
        Some(call) => unsafe {
            let result = call(native_env, cancelled_raw, method_raw, std::ptr::null());
            if exception_check
                .map(|check| check(native_env) != 0)
                .unwrap_or(true)
            {
                if let Some(clear) = exception_clear {
                    clear(native_env);
                }
                true
            } else {
                result != 0
            }
        },
        None => true,
    }
}

struct BigEndianSamples<'a> {
    bytes: &'a [u8],
}

#[inline(always)]
unsafe fn read_big_endian_f32(pointer: *const u8, index: usize) -> f32 {
    let bits = pointer.add(index * 4).cast::<u32>().read_unaligned();
    f32::from_bits(u32::from_be(bits))
}

#[allow(clippy::too_many_arguments)]
fn calibrate(
    src: &[f32],
    dst: &mut [f32],
    width: usize,
    height: usize,
    channels: usize,
    start_offset: usize,
    master_row_pitch: usize,
    subtraction: Option<&BigEndianSamples<'_>>,
    flat: Option<&BigEndianSamples<'_>>,
    mut cancel: impl FnMut() -> bool,
) -> jint {
    if width == 0 || height == 0 || (channels != 1 && channels != 3) {
        return INVALID;
    }
    let Some(row_samples) = width.checked_mul(channels) else {
        return INVALID;
    };
    let Some(samples) = row_samples.checked_mul(height) else {
        return INVALID;
    };
    if src.len() < samples || dst.len() < samples {
        return INVALID;
    }
    if height > 1 && master_row_pitch < row_samples {
        return INVALID;
    }
    let Some(last_row_offset) = height
        .checked_sub(1)
        .and_then(|rows| rows.checked_mul(master_row_pitch))
    else {
        return INVALID;
    };
    let Some(last_index) = start_offset
        .checked_add(last_row_offset)
        .and_then(|offset| offset.checked_add(row_samples))
    else {
        return INVALID;
    };
    let required_bytes = match last_index.checked_mul(4) {
        Some(value) => value,
        None => return INVALID,
    };
    if subtraction.is_some_and(|samples| samples.bytes.len() < required_bytes)
        || flat.is_some_and(|samples| samples.bytes.len() < required_bytes)
    {
        return INVALID;
    }

    let subtraction = subtraction.map(|samples| samples.bytes.as_ptr());
    let flat = flat.map(|samples| samples.bytes.as_ptr());
    match channels {
        1 => dispatch_calibration::<1>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            subtraction,
            flat,
            &mut cancel,
        ),
        3 => dispatch_calibration::<3>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            subtraction,
            flat,
            &mut cancel,
        ),
        _ => INVALID,
    }
}

#[allow(clippy::too_many_arguments)]
fn dispatch_calibration<const CHANNELS: usize>(
    src: &[f32],
    dst: &mut [f32],
    width: usize,
    height: usize,
    start_offset: usize,
    master_row_pitch: usize,
    subtraction: Option<*const u8>,
    flat: Option<*const u8>,
    cancel: &mut impl FnMut() -> bool,
) -> jint {
    match (subtraction, flat) {
        (Some(subtraction), Some(flat)) => calibrate_channels::<CHANNELS, true, true>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            subtraction,
            flat,
            cancel,
        ),
        (Some(subtraction), None) => calibrate_channels::<CHANNELS, true, false>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            subtraction,
            std::ptr::null(),
            cancel,
        ),
        (None, Some(flat)) => calibrate_channels::<CHANNELS, false, true>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            std::ptr::null(),
            flat,
            cancel,
        ),
        (None, None) => calibrate_channels::<CHANNELS, false, false>(
            src,
            dst,
            width,
            height,
            start_offset,
            master_row_pitch,
            std::ptr::null(),
            std::ptr::null(),
            cancel,
        ),
    }
}

#[allow(clippy::too_many_arguments)]
fn calibrate_channels<const CHANNELS: usize, const HAS_SUBTRACTION: bool, const HAS_FLAT: bool>(
    src: &[f32],
    dst: &mut [f32],
    width: usize,
    height: usize,
    start_offset: usize,
    master_row_pitch: usize,
    subtraction: *const u8,
    flat: *const u8,
    cancel: &mut impl FnMut() -> bool,
) -> jint {
    let row_samples = width * CHANNELS;
    let samples = row_samples * height;
    debug_assert!(src.len() >= samples);
    debug_assert!(dst.len() >= samples);
    let src = src.as_ptr();
    let dst = dst.as_mut_ptr();

    // SAFETY: `calibrate` validated lengths, master ranges and checked arithmetic. Every
    // master index is below the validated byte range, and all derived offsets are bounded.
    unsafe {
        for y in 0..height {
            if cancel() {
                return CANCELLED;
            }
            let input_start = y * row_samples;
            let master_row = y * master_row_pitch;
            let master_byte_base = (start_offset + master_row) * 4;
            let subtraction_row = if HAS_SUBTRACTION {
                subtraction.add(master_byte_base)
            } else {
                std::ptr::null()
            };
            let flat_row = if HAS_FLAT {
                flat.add(master_byte_base)
            } else {
                std::ptr::null()
            };
            for x in 0..row_samples {
                let input_index = input_start + x;
                if input_index.is_multiple_of(16384) && input_index != input_start && cancel() {
                    return CANCELLED;
                }
                let input = *src.add(input_index);
                if !input.is_finite() {
                    return NONFINITE_INPUT;
                }
                let subtraction_value = if HAS_SUBTRACTION {
                    read_big_endian_f32(subtraction_row, x)
                } else {
                    0.0
                };
                let flat_value = if HAS_FLAT {
                    read_big_endian_f32(flat_row, x)
                } else {
                    1.0
                };
                let value = ((input as f64 - subtraction_value as f64) / flat_value as f64) as f32;
                if !value.is_finite() {
                    return NONFINITE_OUTPUT;
                }
                *dst.add(input_index) = value;
            }
        }
    }
    0
}

fn direct_samples<'a>(
    env: &JNIEnv<'a>,
    buffer: &'a JByteBuffer<'a>,
) -> Option<BigEndianSamples<'a>> {
    if buffer.is_null() {
        return None;
    }
    let address = env.get_direct_buffer_address(buffer).ok()?;
    let capacity = env.get_direct_buffer_capacity(buffer).ok()?;
    if address.is_null() {
        return None;
    }
    Some(BigEndianSamples {
        bytes: unsafe { std::slice::from_raw_parts(address, capacity) },
    })
}

#[allow(clippy::too_many_arguments)]
fn accumulate_mean(
    output: &mut [f32],
    source: &[f32],
    divisor: f64,
    counts: Option<&mut [i16]>,
    prepared_flat: bool,
    cancelled: &mut dyn FnMut() -> bool,
) -> Result<usize, jint> {
    if source.len() < output.len() {
        return Err(INVALID);
    }
    let mut clipped = 0_usize;
    match counts {
        Some(counts) if counts.len() >= output.len() => {
            for index in 0..output.len() {
                if index % 16_384 == 0 && cancelled() {
                    return Err(CANCELLED);
                }
                let value = source[index];
                if !value.is_finite()
                    || !((0.0..=1.0).contains(&value) || prepared_flat && value > 1.0)
                {
                    return Err(INVALID_SOURCE);
                }
                if value == 0.0 || (value == 1.0 && !prepared_flat) {
                    clipped += 1;
                    continue;
                }
                let count = counts[index] as u16 as u32;
                if count >= u16::MAX as u32 {
                    return Err(INVALID_FLAT);
                }
                let next = count + 1;
                output[index] += (value - output[index]) / next as f32;
                counts[index] = next as i16;
            }
        }
        Some(_) => return Err(INVALID),
        None => {
            if !divisor.is_finite() || divisor <= 0.0 {
                return Err(INVALID);
            }
            let divisor = divisor as f32;
            for index in 0..output.len() {
                if index % 16_384 == 0 && cancelled() {
                    return Err(CANCELLED);
                }
                let value = source[index];
                if !value.is_finite() || !(0.0..=1.0).contains(&value) {
                    return Err(INVALID_SOURCE);
                }
                output[index] += (value - output[index]) / divisor;
            }
        }
    }
    Ok(clipped)
}

fn group_for(index: usize, width: usize, channels: usize, bayer: bool) -> usize {
    if channels == 3 {
        index % 3
    } else if bayer {
        let pixel = index;
        ((pixel / width) & 1) * 2 + ((pixel % width) & 1)
    } else {
        0
    }
}

fn normalize_flat(
    output: &mut [f32],
    counts: &[i16],
    width: usize,
    channels: usize,
    bayer: bool,
    bias: Option<&BigEndianSamples<'_>>,
    cancelled: &mut dyn FnMut() -> bool,
) -> Result<usize, jint> {
    if width == 0 || output.is_empty() || !output.len().is_multiple_of(width) {
        return Err(INVALID);
    }
    if channels != 1 && channels != 3 {
        return Err(INVALID);
    }
    if counts.len() < output.len() {
        return Err(INVALID);
    }
    if bias.is_some_and(|samples| samples.bytes.len() < output.len() * 4) {
        return Err(INVALID);
    }
    let groups = if bayer { 4 } else { channels };
    let mut sums = vec![0.0_f64; groups];
    let mut group_counts = vec![0_u64; groups];
    let mut valid = vec![false; output.len()];
    let mut invalid = 0_usize;
    for index in 0..output.len() {
        if index % 16_384 == 0 && cancelled() {
            return Err(CANCELLED);
        }
        let bias_value = bias
            .map(|samples| unsafe { read_big_endian_f32(samples.bytes.as_ptr(), index) })
            .unwrap_or(0.0);
        let corrected = output[index] as f64 - bias_value as f64;
        let usable = counts[index] as u16 != 0 && corrected.is_finite() && corrected > 1.0e-6;
        if !usable {
            invalid += 1;
            continue;
        }
        valid[index] = true;
        let group = group_for(index, width, channels, bayer);
        sums[group] += corrected;
        group_counts[group] += 1;
        output[index] = corrected as f32;
    }
    for group in 0..groups {
        if group_counts[group] == 0 {
            return Err(INVALID_FLAT);
        }
        sums[group] /= group_counts[group] as f64;
    }
    for index in 0..output.len() {
        if index % 16_384 == 0 && cancelled() {
            return Err(CANCELLED);
        }
        if valid[index] {
            output[index] =
                (output[index] as f64 / sums[group_for(index, width, channels, bayer)]) as f32;
        } else {
            output[index] = f32::NAN;
        }
    }
    for index in 0..output.len() {
        if index % 16_384 == 0 && cancelled() {
            return Err(CANCELLED);
        }
        if valid[index] {
            continue;
        }
        let pixel = index / channels;
        let channel = index % channels;
        let x = pixel % width;
        let y = pixel / width;
        let group = group_for(index, width, channels, bayer);
        let mut values = Vec::with_capacity(24);
        for dy in -2_i32..=2 {
            for dx in -2_i32..=2 {
                if dx == 0 && dy == 0 {
                    continue;
                }
                let nx = x as i32 + dx;
                let ny = y as i32 + dy;
                if nx < 0 || ny < 0 || nx >= width as i32 {
                    continue;
                }
                let candidate_pixel = ny as usize * width + nx as usize;
                if candidate_pixel >= output.len() / channels {
                    continue;
                }
                let candidate = candidate_pixel * channels + channel;
                if group_for(candidate, width, channels, bayer) != group || !valid[candidate] {
                    continue;
                }
                values.push(output[candidate]);
            }
        }
        if values.is_empty() {
            return Err(INVALID_FLAT);
        }
        values.sort_by(f32::total_cmp);
        let middle = values.len() / 2;
        let repaired = if values.len() % 2 == 1 {
            values[middle]
        } else {
            (values[middle - 1] + values[middle]) / 2.0
        };
        if !repaired.is_finite() || repaired <= 1.0e-6 {
            return Err(INVALID_FLAT);
        }
        output[index] = repaired;
    }
    Ok(invalid)
}

fn validate_samples(values: impl Iterator<Item = f32>, flat: bool) -> bool {
    values.into_iter().all(|value| {
        value.is_finite()
            && if flat {
                value > 1.0e-6
            } else {
                (0.0..=1.0).contains(&value)
            }
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativeCalibrationBridge_validateHeap(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    samples: JFloatArray<'_>,
    flat: jboolean,
) -> jboolean {
    // SAFETY: JNI owns the live array reference for this call and the guard releases it on
    // every return path.
    let Ok(values) = (unsafe { env.get_array_elements(&samples, ReleaseMode::NoCopyBack) }) else {
        return 0;
    };
    validate_samples(values.iter().copied(), flat != 0) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativeCalibrationBridge_validateDirect(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    buffer: JByteBuffer<'_>,
    sample_count: jint,
    flat: jboolean,
) -> jboolean {
    let Some(samples) = direct_samples(&env, &buffer) else {
        return 0;
    };
    let count = usize::try_from(sample_count).unwrap_or(0);
    if count == 0 || samples.bytes.len() < count.saturating_mul(4) {
        return 0;
    }
    let values =
        (0..count).map(|index| unsafe { read_big_endian_f32(samples.bytes.as_ptr(), index) });
    validate_samples(values, flat != 0) as jboolean
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativeCalibrationBridge_accumulateMean(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    output_array: JFloatArray<'_>,
    source_array: JFloatArray<'_>,
    divisor: jdouble,
    counts_array: JShortArray<'_>,
    prepared_flat: jboolean,
    cancelled: JObject<'_>,
) -> jint {
    if cancelled.is_null() {
        return INVALID;
    }
    match env.is_same_object(&output_array, &source_array) {
        Ok(false) => {}
        _ => return INVALID,
    }
    // SAFETY: Output and source are distinct JVM arrays. The output guard uses CopyBack and
    // the source guard is read-only, preventing aliased mutable slices.
    let Ok(mut output) = (unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) })
    else {
        return INVALID;
    };
    // SAFETY: The source reference remains live until this function returns and is never
    // modified by native code.
    let Ok(source) = (unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) })
    else {
        return INVALID;
    };
    let flat = !counts_array.is_null();
    let mut counts = if flat {
        // SAFETY: A non-null counts array is live, uses CopyBack, and has a distinct JVM type
        // from the float arrays.
        match unsafe { env.get_array_elements(&counts_array, ReleaseMode::CopyBack) } {
            Ok(counts) => Some(counts),
            Err(_) => return INVALID,
        }
    } else {
        None
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let result = accumulate_mean(
        &mut output,
        &source,
        divisor,
        counts.as_deref_mut(),
        prepared_flat != 0,
        &mut cancel,
    );
    match result {
        Ok(clipped) => clipped.min(jint::MAX as usize) as jint,
        Err(code) => code,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativeCalibrationBridge_normalizeFlat(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    output_array: JFloatArray<'_>,
    counts_array: JShortArray<'_>,
    bias_buffer: JByteBuffer<'_>,
    width: jint,
    channels: jint,
    bayer: jboolean,
    cancelled: JObject<'_>,
) -> jint {
    if cancelled.is_null() {
        return INVALID;
    }
    // SAFETY: The JNI array stays live for this invocation and is released with CopyBack.
    let Ok(mut output) = (unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) })
    else {
        return INVALID;
    };
    // SAFETY: Counts are read-only and have a distinct JVM element type from the output.
    let Ok(counts) = (unsafe { env.get_array_elements(&counts_array, ReleaseMode::NoCopyBack) })
    else {
        return INVALID;
    };
    let bias = if bias_buffer.is_null() {
        None
    } else {
        match direct_samples(&env, &bias_buffer) {
            Some(samples) => Some(samples),
            None => return INVALID,
        }
    };
    let width = usize::try_from(width).unwrap_or(0);
    let channels = usize::try_from(channels).unwrap_or(0);
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let result = normalize_flat(
        &mut output,
        &counts,
        width,
        channels,
        bayer != 0,
        bias.as_ref(),
        &mut cancel,
    );
    match result {
        Ok(invalid) => invalid.min(jint::MAX as usize) as jint,
        Err(code) => code,
    }
}

#[allow(clippy::too_many_arguments)]
#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativeCalibrationBridge_apply(
    mut env: JNIEnv,
    _class: JClass,
    src_array: JFloatArray,
    dst_array: JFloatArray,
    width: jint,
    height: jint,
    channels: jint,
    start_offset: jlong,
    master_row_pitch: jlong,
    subtraction_buffer: JByteBuffer,
    flat_buffer: JByteBuffer,
    cancelled: JObject,
) -> jint {
    if width <= 0
        || height <= 0
        || (channels != 1 && channels != 3)
        || start_offset < 0
        || master_row_pitch < 0
        || cancelled.is_null()
    {
        return INVALID;
    }
    let Ok(width) = usize::try_from(width) else {
        return INVALID;
    };
    let Ok(height) = usize::try_from(height) else {
        return INVALID;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return INVALID;
    };
    let Ok(start_offset) = usize::try_from(start_offset) else {
        return INVALID;
    };
    let Ok(master_row_pitch) = usize::try_from(master_row_pitch) else {
        return INVALID;
    };
    match env.is_same_object(&src_array, &dst_array) {
        Ok(false) => {}
        _ => return INVALID,
    }
    let src = match unsafe { env.get_array_elements(&src_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut dst = match unsafe { env.get_array_elements(&dst_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let subtraction = if subtraction_buffer.is_null() {
        None
    } else {
        match direct_samples(&env, &subtraction_buffer) {
            Some(samples) => Some(samples),
            None => return INVALID,
        }
    };
    let flat = if flat_buffer.is_null() {
        None
    } else {
        match direct_samples(&env, &flat_buffer) {
            Some(samples) => Some(samples),
            None => return INVALID,
        }
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    calibrate(
        &src,
        &mut dst,
        width,
        height,
        channels,
        start_offset,
        master_row_pitch,
        subtraction.as_ref(),
        flat.as_ref(),
        &mut cancel,
    )
}

#[cfg(test)]
mod tests {
    use super::{accumulate_mean, calibrate, normalize_flat, BigEndianSamples};

    fn biased_samples(values: &[f32]) -> Vec<u8> {
        values
            .iter()
            .flat_map(|value| value.to_bits().to_be_bytes())
            .collect()
    }

    #[test]
    fn applies_bias_and_flat_with_region_pitch() {
        let src = [0.5_f32, 0.7, 0.9, 1.1];
        let mut dst = [0.0_f32; 4];
        let subtraction = biased_samples(&[9.0, 9.0, 9.0, 0.1, 0.2, 9.0, 0.1, 0.1, 9.0]);
        let flat = biased_samples(&[9.0, 9.0, 9.0, 0.5, 0.4, 9.0, 2.0, 2.0, 9.0]);
        let subtraction = BigEndianSamples {
            bytes: &subtraction,
        };
        let flat = BigEndianSamples { bytes: &flat };
        assert_eq!(
            calibrate(
                &src,
                &mut dst,
                2,
                2,
                1,
                3,
                3,
                Some(&subtraction),
                Some(&flat),
                || false
            ),
            0
        );
        for (actual, expected) in dst.into_iter().zip([0.8, 1.25, 0.4, 0.5]) {
            assert!((actual - expected).abs() < f32::EPSILON);
        }
    }

    #[test]
    fn applies_rgb_bias_and_flat_with_compile_time_specialization() {
        let src = [
            0.5_f32, 0.7, 0.9, 1.1, 1.3, 1.5, 1.7, 1.9, 2.1, 2.3, 2.5, 2.7,
        ];
        let mut dst = [0.0_f32; 12];
        let subtraction = biased_samples(&[0.0; 12]);
        let flat = biased_samples(&[0.5, 1.0, 2.0, 0.5, 1.0, 2.0, 0.5, 1.0, 2.0, 0.5, 1.0, 2.0]);
        let subtraction = BigEndianSamples {
            bytes: &subtraction,
        };
        let flat = BigEndianSamples { bytes: &flat };
        assert_eq!(
            calibrate(
                &src,
                &mut dst,
                4,
                1,
                3,
                0,
                12,
                Some(&subtraction),
                Some(&flat),
                || false
            ),
            0
        );
        for (index, value) in dst.iter().enumerate() {
            let expected = src[index] / [0.5_f32, 1.0, 2.0][index % 3];
            assert!((*value - expected).abs() < f32::EPSILON);
        }
    }

    #[test]
    fn specializes_subtraction_only_flat_only_and_copy_paths() {
        let src = [0.5_f32, 0.75];
        let subtraction_bytes = biased_samples(&[0.1, 0.25]);
        let flat_bytes = biased_samples(&[0.5, 1.5]);
        let subtraction = BigEndianSamples {
            bytes: &subtraction_bytes,
        };
        let flat = BigEndianSamples { bytes: &flat_bytes };
        for (has_subtraction, has_flat) in [(true, false), (false, true), (false, false)] {
            let mut dst = [0.0_f32; 2];
            assert_eq!(
                calibrate(
                    &src,
                    &mut dst,
                    2,
                    1,
                    1,
                    0,
                    2,
                    has_subtraction.then_some(&subtraction),
                    has_flat.then_some(&flat),
                    || false
                ),
                0
            );
            for (index, value) in dst.iter().enumerate() {
                let subtract = if has_subtraction {
                    subtraction_bytes[..]
                        .chunks_exact(4)
                        .nth(index)
                        .map(|bytes| {
                            f32::from_bits(u32::from_be_bytes([
                                bytes[0], bytes[1], bytes[2], bytes[3],
                            ]))
                        })
                        .unwrap()
                } else {
                    0.0
                };
                let divide = if has_flat {
                    flat_bytes[..]
                        .chunks_exact(4)
                        .nth(index)
                        .map(|bytes| {
                            f32::from_bits(u32::from_be_bytes([
                                bytes[0], bytes[1], bytes[2], bytes[3],
                            ]))
                        })
                        .unwrap()
                } else {
                    1.0
                };
                let expected = ((src[index] as f64 - subtract as f64) / divide as f64) as f32;
                assert!((*value - expected).abs() < f32::EPSILON);
            }
        }
    }

    #[test]
    fn rejects_nonfinite_input_output_and_cancellation() {
        let mut dst = [0.0_f32; 4];
        assert_eq!(
            calibrate(
                &[0.0, f32::NAN, 0.0, 0.0],
                &mut dst,
                2,
                2,
                1,
                0,
                2,
                None,
                None,
                || false
            ),
            -2
        );
        let zero_flat = biased_samples(&[0.0; 4]);
        let zero_flat = BigEndianSamples { bytes: &zero_flat };
        assert_eq!(
            calibrate(
                &[0.0; 4],
                &mut dst,
                2,
                2,
                1,
                0,
                2,
                None,
                Some(&zero_flat),
                || false
            ),
            -4
        );
        assert_eq!(
            calibrate(&[0.0; 4], &mut dst, 2, 2, 1, 0, 2, None, None, || true),
            -3
        );
    }

    #[test]
    fn rejects_rows_that_overlap_or_exceed_master_buffer() {
        let mut dst = [0.0_f32; 4];
        let subtraction = biased_samples(&[0.0; 6]);
        let subtraction = BigEndianSamples {
            bytes: &subtraction,
        };
        assert_eq!(
            calibrate(
                &[0.0; 4],
                &mut dst,
                2,
                2,
                1,
                0,
                1,
                Some(&subtraction),
                None,
                || false
            ),
            -1
        );
        assert_eq!(
            calibrate(
                &[0.0; 4],
                &mut dst,
                2,
                2,
                1,
                3,
                2,
                Some(&subtraction),
                None,
                || false
            ),
            -1
        );
    }

    #[test]
    fn cancels_within_large_rows_and_at_each_row_start() {
        let mut dst = [0.0_f32; 16_385];
        let mut calls = 0;
        assert_eq!(
            calibrate(
                &[0.0; 16_385],
                &mut dst,
                16_385,
                1,
                1,
                0,
                16_385,
                None,
                None,
                || {
                    calls += 1;
                    calls == 2
                }
            ),
            -3
        );
        assert_eq!(calls, 2);
    }

    #[test]
    fn mean_and_flat_normalization_cancel_after_partial_work() {
        let source = vec![1.0_f32; 40_000];
        let mut mean = vec![0.0_f32; 40_000];
        let mut checks = 0;
        assert_eq!(
            accumulate_mean(&mut mean, &source, 2.0, None, false, &mut || {
                checks += 1;
                checks == 2
            }),
            Err(-3)
        );

        let mut flat = vec![0.5_f32; 40_000];
        let counts = vec![1_i16; 40_000];
        let mut checks = 0;
        assert_eq!(
            normalize_flat(&mut flat, &counts, 400, 1, false, None, &mut || {
                checks += 1;
                checks == 2
            }),
            Err(-3)
        );
    }
}
