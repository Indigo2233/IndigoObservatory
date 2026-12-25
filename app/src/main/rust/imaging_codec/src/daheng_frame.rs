use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, ReleaseMode};
use jni::sys::{jint, jlong};
use std::panic::{AssertUnwindSafe, catch_unwind};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;

#[derive(Clone, Copy)]
pub(crate) struct FrameCropSpec {
    pub source_width: usize,
    pub source_height: usize,
    pub payload_size: usize,
    pub crop_x: usize,
    pub crop_y: usize,
    pub output_width: usize,
    pub output_height: usize,
    pub bytes_per_pixel: usize,
}

pub(crate) struct DahengExposureAccumulator {
    sums: Vec<u64>,
    width: usize,
    height: usize,
    bytes_per_pixel: usize,
    accumulated: usize,
}

impl DahengExposureAccumulator {
    pub(crate) fn new() -> Self {
        Self {
            sums: Vec::new(),
            width: 0,
            height: 0,
            bytes_per_pixel: 0,
            accumulated: 0,
        }
    }

    pub(crate) fn reset(&mut self) {
        self.sums.fill(0);
        self.accumulated = 0;
    }

    /// Accumulates one strided/cropped frame and writes the averaged output when `sub_count`
    /// frames have been collected.
    ///
    /// Returns `Ok(0)` when an averaged frame was written to `destination` (and resets internal
    /// state for the next exposure), or `Ok(accumulated)` (`1..sub_count`) while waiting for
    /// additional subframes.
    pub(crate) fn add_frame(
        &mut self,
        source: &[u8],
        destination: &mut [u8],
        spec: FrameCropSpec,
        sub_count: usize,
    ) -> Result<usize, String> {
        if sub_count == 0 {
            return Err("sub_count must be positive".into());
        }
        let stride = validate_and_resolve_stride(source, destination, spec)?;
        let channels = channels_per_pixel(spec.bytes_per_pixel)?;
        let sample_count = spec
            .output_width
            .checked_mul(spec.output_height)
            .and_then(|pixels| pixels.checked_mul(channels))
            .ok_or_else(|| "accumulator sample count overflow".to_string())?;

        if self.accumulated == 0
            || self.width != spec.output_width
            || self.height != spec.output_height
            || self.bytes_per_pixel != spec.bytes_per_pixel
            || self.sums.len() != sample_count
        {
            self.sums.clear();
            self.sums.resize(sample_count, 0);
            self.width = spec.output_width;
            self.height = spec.output_height;
            self.bytes_per_pixel = spec.bytes_per_pixel;
            self.accumulated = 0;
        }

        let sample_bytes = sample_byte_width(spec.bytes_per_pixel)?;
        let mut sample_index = 0_usize;
        for y in 0..spec.output_height {
            let row_start = (spec.crop_y + y) * stride + spec.crop_x * spec.bytes_per_pixel;
            let row_end = row_start + spec.output_width * spec.bytes_per_pixel;
            let row = &source[row_start..row_end];
            if sample_bytes == 1 {
                for &byte in row {
                    self.sums[sample_index] += u64::from(byte);
                    sample_index += 1;
                }
            } else {
                for chunk in row.chunks_exact(2) {
                    let value = u16::from_le_bytes([chunk[0], chunk[1]]);
                    self.sums[sample_index] += u64::from(value);
                    sample_index += 1;
                }
            }
        }

        self.accumulated += 1;
        if self.accumulated < sub_count {
            return Ok(self.accumulated);
        }

        let divisor = self.accumulated as u64;
        if sample_bytes == 1 {
            for (slot, &sum) in destination.iter_mut().zip(self.sums.iter()) {
                *slot = (sum / divisor).min(u64::from(u8::MAX)) as u8;
            }
        } else {
            for (chunk, &sum) in destination.chunks_exact_mut(2).zip(self.sums.iter()) {
                let avg = (sum / divisor).min(u64::from(u16::MAX)) as u16;
                chunk.copy_from_slice(&avg.to_le_bytes());
            }
        }

        self.reset();
        Ok(0)
    }
}

fn channels_per_pixel(bytes_per_pixel: usize) -> Result<usize, String> {
    match bytes_per_pixel {
        1 | 2 => Ok(1),
        3 | 6 => Ok(3),
        _ => Err("unsupported Daheng bytes_per_pixel".into()),
    }
}

fn sample_byte_width(bytes_per_pixel: usize) -> Result<usize, String> {
    match bytes_per_pixel {
        1 | 3 => Ok(1),
        2 | 6 => Ok(2),
        _ => Err("unsupported Daheng bytes_per_pixel".into()),
    }
}

pub(crate) fn resolve_row_stride(
    width: usize,
    height: usize,
    bytes_per_pixel: usize,
    payload_size: usize,
    actual_size: usize,
) -> Result<usize, String> {
    if width == 0 || height == 0 {
        return Err("source dimensions must be positive".into());
    }
    let _ = channels_per_pixel(bytes_per_pixel)?;
    let row_bytes = width
        .checked_mul(bytes_per_pixel)
        .ok_or_else(|| "row byte size overflow".to_string())?;
    let expected_size = row_bytes
        .checked_mul(height)
        .ok_or_else(|| "frame byte size overflow".to_string())?;
    if actual_size < expected_size {
        return Err("truncated source frame".into());
    }

    let data_size = if payload_size >= expected_size && payload_size <= actual_size {
        payload_size
    } else if payload_size == 0 && actual_size > expected_size {
        actual_size
    } else {
        expected_size
    };

    if data_size > expected_size && data_size % height == 0 {
        let stride = data_size / height;
        if stride >= row_bytes
            && stride
                .checked_mul(height)
                .is_some_and(|total| total <= actual_size)
        {
            return Ok(stride);
        }
    }
    Ok(row_bytes)
}

fn validate_and_resolve_stride(
    source: &[u8],
    destination: &[u8],
    spec: FrameCropSpec,
) -> Result<usize, String> {
    if spec.output_width == 0 || spec.output_height == 0 {
        return Err("output dimensions must be positive".into());
    }
    let stride = resolve_row_stride(
        spec.source_width,
        spec.source_height,
        spec.bytes_per_pixel,
        spec.payload_size,
        source.len(),
    )?;
    let crop_right = spec
        .crop_x
        .checked_add(spec.output_width)
        .ok_or_else(|| "crop X overflow".to_string())?;
    let crop_bottom = spec
        .crop_y
        .checked_add(spec.output_height)
        .ok_or_else(|| "crop Y overflow".to_string())?;
    if crop_right > spec.source_width || crop_bottom > spec.source_height {
        return Err("crop region exceeds source frame".into());
    }
    let required_dest = spec
        .output_width
        .checked_mul(spec.output_height)
        .and_then(|pixels| pixels.checked_mul(spec.bytes_per_pixel))
        .ok_or_else(|| "destination byte size overflow".to_string())?;
    if destination.len() < required_dest {
        return Err("destination buffer too small".into());
    }
    let last_row_offset = (crop_bottom - 1)
        .checked_mul(stride)
        .and_then(|base| base.checked_add(crop_right * spec.bytes_per_pixel))
        .ok_or_else(|| "source offset overflow".to_string())?;
    if last_row_offset > source.len() {
        return Err("source buffer smaller than strided crop region".into());
    }
    Ok(stride)
}

pub(crate) fn normalize_crop_into(
    source: &[u8],
    destination: &mut [u8],
    spec: FrameCropSpec,
) -> Result<(), String> {
    let stride = validate_and_resolve_stride(source, destination, spec)?;
    let out_row_bytes = spec.output_width * spec.bytes_per_pixel;
    for y in 0..spec.output_height {
        let src_start = (spec.crop_y + y) * stride + spec.crop_x * spec.bytes_per_pixel;
        let dst_start = y * out_row_bytes;
        destination[dst_start..dst_start + out_row_bytes]
            .copy_from_slice(&source[src_start..src_start + out_row_bytes]);
    }
    Ok(())
}

#[allow(clippy::too_many_arguments)]
fn parse_spec(
    source_width: jint,
    source_height: jint,
    payload_size: jint,
    crop_x: jint,
    crop_y: jint,
    output_width: jint,
    output_height: jint,
    bytes_per_pixel: jint,
) -> Option<FrameCropSpec> {
    Some(FrameCropSpec {
        source_width: usize::try_from(source_width).ok()?,
        source_height: usize::try_from(source_height).ok()?,
        payload_size: usize::try_from(payload_size).ok()?,
        crop_x: usize::try_from(crop_x).ok()?,
        crop_y: usize::try_from(crop_y).ok()?,
        output_width: usize::try_from(output_width).ok()?,
        output_height: usize::try_from(output_height).ok()?,
        bytes_per_pixel: usize::try_from(bytes_per_pixel).ok()?,
    })
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_DahengFrameNative_normalizeCrop(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_array: JByteArray<'_>,
    destination_array: JByteArray<'_>,
    source_width: jint,
    source_height: jint,
    payload_size: jint,
    crop_x: jint,
    crop_y: jint,
    output_width: jint,
    output_height: jint,
    bytes_per_pixel: jint,
) -> jint {
    if matches!(
        env.is_same_object(&source_array, &destination_array),
        Ok(true) | Err(_)
    ) {
        return INVALID_INPUT;
    }
    let Some(spec) = parse_spec(
        source_width,
        source_height,
        payload_size,
        crop_x,
        crop_y,
        output_width,
        output_height,
        bytes_per_pixel,
    ) else {
        return INVALID_INPUT;
    };

    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut destination =
        match unsafe { env.get_array_elements(&destination_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };

    // SAFETY: JNI `jbyte` and `u8` have identical layout and alignment; the guard keeps the
    // pinned buffer valid for the duration of the synchronous copy.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: `destination` is a distinct `CopyBack` array guard with exclusive mutable access.
    let destination_bytes = unsafe {
        std::slice::from_raw_parts_mut(destination.as_mut_ptr().cast::<u8>(), destination.len())
    };
    match catch_unwind(AssertUnwindSafe(|| {
        normalize_crop_into(source_bytes, destination_bytes, spec)
    })) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_DahengFrameNative_accumulatorCreate(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
) -> jlong {
    let boxed = Box::new(DahengExposureAccumulator::new());
    Box::into_raw(boxed) as usize as jlong
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_DahengFrameNative_accumulatorReset(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let ptr = handle as usize as *mut DahengExposureAccumulator;
    if ptr.is_null() {
        return;
    }
    // SAFETY: Handle originates from `accumulatorCreate` and Kotlin synchronizes exclusive access.
    unsafe {
        (*ptr).reset();
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_DahengFrameNative_accumulatorRelease(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    let ptr = handle as usize as *mut DahengExposureAccumulator;
    if ptr.is_null() {
        return;
    }
    // SAFETY: Handle originates from `accumulatorCreate`, is released once under lock, and never reused.
    unsafe {
        drop(Box::from_raw(ptr));
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_DahengFrameNative_accumulatorAddFrame(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    source_array: JByteArray<'_>,
    destination_array: JByteArray<'_>,
    source_width: jint,
    source_height: jint,
    payload_size: jint,
    crop_x: jint,
    crop_y: jint,
    output_width: jint,
    output_height: jint,
    bytes_per_pixel: jint,
    sub_count: jint,
) -> jint {
    let ptr = handle as usize as *mut DahengExposureAccumulator;
    if ptr.is_null() {
        return INVALID_INPUT;
    }
    if matches!(
        env.is_same_object(&source_array, &destination_array),
        Ok(true) | Err(_)
    ) {
        return INVALID_INPUT;
    }
    let Ok(sub_count) = usize::try_from(sub_count) else {
        return INVALID_INPUT;
    };
    let Some(spec) = parse_spec(
        source_width,
        source_height,
        payload_size,
        crop_x,
        crop_y,
        output_width,
        output_height,
        bytes_per_pixel,
    ) else {
        return INVALID_INPUT;
    };

    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut destination =
        match unsafe { env.get_array_elements(&destination_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };

    // SAFETY: JNI `jbyte` and `u8` have identical layout and alignment; the guard keeps the
    // pinned buffer valid for the duration of the synchronous accumulation.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: `destination` is a distinct `CopyBack` array guard with exclusive mutable access.
    let destination_bytes = unsafe {
        std::slice::from_raw_parts_mut(destination.as_mut_ptr().cast::<u8>(), destination.len())
    };
    // SAFETY: Handle originates from `accumulatorCreate` and Kotlin synchronizes exclusive access.
    let accumulator = unsafe { &mut *ptr };
    match catch_unwind(AssertUnwindSafe(|| {
        accumulator.add_frame(source_bytes, destination_bytes, spec, sub_count)
    })) {
        Ok(Ok(status)) => jint::try_from(status).unwrap_or(INVALID_INPUT),
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn normalize_crop_unpacks_row_padding_and_crops_in_one_pass() {
        // 4x3 mono8 with 2 bytes row padding -> stride = 6, total = 18 bytes.
        let source = [
            1_u8, 2, 3, 4, 0, 0, // row 0
            5, 6, 7, 8, 0, 0, // row 1
            9, 10, 11, 12, 0, 0, // row 2
        ];
        let mut dst = [0_u8; 4];
        let spec = FrameCropSpec {
            source_width: 4,
            source_height: 3,
            payload_size: 18,
            crop_x: 1,
            crop_y: 1,
            output_width: 2,
            output_height: 2,
            bytes_per_pixel: 1,
        };
        normalize_crop_into(&source, &mut dst, spec).expect("normalize crop");
        assert_eq!(dst, [6, 7, 10, 11]);
    }

    #[test]
    fn oversized_buffer_with_exact_payload_size_does_not_infer_fake_stride() {
        // Exact payload is 4x2 = 8 bytes inside a larger 16-byte buffer (divisible by height).
        let mut source = vec![0xEE_u8; 16];
        source[..8].copy_from_slice(&[10, 20, 30, 40, 50, 60, 70, 80]);
        let mut dst = [0_u8; 8];
        let spec = FrameCropSpec {
            source_width: 4,
            source_height: 2,
            payload_size: 8,
            crop_x: 0,
            crop_y: 0,
            output_width: 4,
            output_height: 2,
            bytes_per_pixel: 1,
        };
        normalize_crop_into(&source, &mut dst, spec).expect("exact payload");
        assert_eq!(dst, [10, 20, 30, 40, 50, 60, 70, 80]);
    }

    #[test]
    fn accumulator_averages_16bit_little_endian_and_resets_after_completion_and_explicit_reset() {
        let mut acc = DahengExposureAccumulator::new();
        let f1: Vec<u8> = [100_u16, 1000]
            .into_iter()
            .flat_map(u16::to_le_bytes)
            .collect();
        let f2: Vec<u8> = [300_u16, 3000]
            .into_iter()
            .flat_map(u16::to_le_bytes)
            .collect();
        let mut dst = [0_u8; 4];
        let spec = FrameCropSpec {
            source_width: 2,
            source_height: 1,
            payload_size: 4,
            crop_x: 0,
            crop_y: 0,
            output_width: 2,
            output_height: 1,
            bytes_per_pixel: 2,
        };

        // Partial accumulation followed by explicit reset must drop prior subframe.
        assert_eq!(acc.add_frame(&f1, &mut dst, spec, 2).expect("sub1"), 1);
        acc.reset();
        assert_eq!(
            acc.add_frame(&f2, &mut dst, spec, 2).expect("fresh sub1"),
            1
        );
        assert_eq!(
            acc.add_frame(&f2, &mut dst, spec, 2).expect("fresh sub2"),
            0
        );
        let out0 = u16::from_le_bytes([dst[0], dst[1]]);
        let out1 = u16::from_le_bytes([dst[2], dst[3]]);
        assert_eq!((out0, out1), (300, 3000));

        // Next cycle starts clean after automatic reset.
        assert_eq!(
            acc.add_frame(&f1, &mut dst, spec, 2).expect("cycle2 sub1"),
            1
        );
        assert_eq!(
            acc.add_frame(&f2, &mut dst, spec, 2).expect("cycle2 sub2"),
            0
        );
        let out0 = u16::from_le_bytes([dst[0], dst[1]]);
        let out1 = u16::from_le_bytes([dst[2], dst[3]]);
        assert_eq!((out0, out1), (200, 2000));
    }

    #[test]
    fn accumulator_averages_rgb24_per_channel() {
        let mut acc = DahengExposureAccumulator::new();
        let f1 = [10_u8, 20, 30];
        let f2 = [30_u8, 40, 50];
        let mut dst = [0_u8; 3];
        let spec = FrameCropSpec {
            source_width: 1,
            source_height: 1,
            payload_size: 3,
            crop_x: 0,
            crop_y: 0,
            output_width: 1,
            output_height: 1,
            bytes_per_pixel: 3,
        };
        assert_eq!(acc.add_frame(&f1, &mut dst, spec, 2).expect("rgb1"), 1);
        assert_eq!(acc.add_frame(&f2, &mut dst, spec, 2).expect("rgb2"), 0);
        assert_eq!(dst, [20, 30, 40]);
    }

    #[test]
    fn invalid_crop_and_truncated_source_are_rejected() {
        let source = [1_u8, 2, 3, 4];
        let mut dst = [0_u8; 4];
        let bad_crop = FrameCropSpec {
            source_width: 2,
            source_height: 2,
            payload_size: 4,
            crop_x: 1,
            crop_y: 0,
            output_width: 2,
            output_height: 2,
            bytes_per_pixel: 1,
        };
        assert!(normalize_crop_into(&source, &mut dst, bad_crop).is_err());

        let truncated = FrameCropSpec {
            source_width: 3,
            source_height: 2,
            payload_size: 6,
            crop_x: 0,
            crop_y: 0,
            output_width: 2,
            output_height: 2,
            bytes_per_pixel: 1,
        };
        assert!(normalize_crop_into(&source, &mut dst, truncated).is_err());
    }
}
