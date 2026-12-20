use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, ReleaseMode};
use jni::sys::{jboolean, jint};
use std::panic::{AssertUnwindSafe, catch_unwind};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;

#[derive(Clone, Copy)]
struct NormalizeSpec {
    pixels: usize,
    input_sample_bytes: usize,
    output_sample_bytes: usize,
    input_bits: u32,
    output_bits: u32,
    channels: usize,
    left_aligned: bool,
    little_endian: bool,
    bgr: bool,
}

fn checked_frame_bytes(
    pixels: usize,
    channels: usize,
    sample_bytes: usize,
) -> Result<usize, String> {
    pixels
        .checked_mul(channels)
        .and_then(|samples| samples.checked_mul(sample_bytes))
        .ok_or_else(|| "raw recording frame size overflow".to_string())
}

fn validate(spec: NormalizeSpec) -> Result<(usize, usize), String> {
    if spec.pixels == 0
        || !matches!(spec.channels, 1 | 3)
        || !matches!(spec.input_sample_bytes, 1 | 2)
        || !matches!(spec.output_sample_bytes, 1 | 2)
        || spec.input_bits == 0
        || spec.output_bits == 0
        || spec.input_bits > (spec.input_sample_bytes as u32 * 8)
        || spec.output_bits > (spec.output_sample_bytes as u32 * 8)
        || (spec.channels == 3 && spec.input_sample_bytes != spec.output_sample_bytes)
    {
        return Err("invalid raw recording sample layout".to_string());
    }
    Ok((
        checked_frame_bytes(spec.pixels, spec.channels, spec.input_sample_bytes)?,
        checked_frame_bytes(spec.pixels, spec.channels, spec.output_sample_bytes)?,
    ))
}

fn read_container(source: &[u8], index: usize, sample_bytes: usize, little_endian: bool) -> u32 {
    if sample_bytes == 1 {
        u32::from(source[index])
    } else if little_endian {
        u32::from(u16::from_le_bytes([source[index], source[index + 1]]))
    } else {
        u32::from(u16::from_be_bytes([source[index], source[index + 1]]))
    }
}

fn read_canonical(
    source: &[u8],
    index: usize,
    spec: NormalizeSpec,
    maximum: u64,
    output_maximum: u64,
) -> Result<u32, String> {
    let offset = index * spec.input_sample_bytes;
    let container = read_container(source, offset, spec.input_sample_bytes, spec.little_endian);
    let shift = if spec.left_aligned {
        spec.input_sample_bytes * 8 - spec.input_bits as usize
    } else {
        0
    };
    let value = u64::from(container >> shift);
    if value > maximum {
        return Err("raw sample exceeds explicit camera bit depth".to_string());
    }
    let canonical = if maximum == output_maximum {
        value
    } else {
        (value * output_maximum + maximum / 2) / maximum
    };
    Ok(canonical as u32)
}

fn write_canonical(destination: &mut [u8], index: usize, sample_bytes: usize, value: u32) {
    let offset = index * sample_bytes;
    destination[offset] = value as u8;
    if sample_bytes == 2 {
        destination[offset + 1] = (value >> 8) as u8;
    }
}

fn can_copy_directly(spec: NormalizeSpec) -> bool {
    spec.input_bits == spec.input_sample_bytes as u32 * 8
        && (spec.input_sample_bytes == 1 || spec.little_endian)
        && (spec.channels == 1 || !spec.bgr)
}

fn normalize_into(
    source: &[u8],
    destination: &mut [u8],
    spec: NormalizeSpec,
) -> Result<(), String> {
    let (required_source, required_destination) = validate(spec)?;
    if source.len() < required_source {
        return Err("truncated raw recording frame".to_string());
    }
    if destination.len() < required_destination {
        return Err("raw recording destination is too small".to_string());
    }
    if can_copy_directly(spec) {
        destination[..required_destination].copy_from_slice(&source[..required_destination]);
        return Ok(());
    }

    let maximum = (1_u64 << spec.input_bits) - 1;
    let output_maximum = (1_u64 << spec.output_bits) - 1;
    if spec.channels == 1 {
        for index in 0..spec.pixels {
            let value = read_canonical(source, index, spec, maximum, output_maximum)?;
            write_canonical(destination, index, spec.output_sample_bytes, value);
        }
    } else {
        for pixel in 0..spec.pixels {
            let index = pixel * 3;
            let first = read_canonical(source, index, spec, maximum, output_maximum)?;
            let green = read_canonical(source, index + 1, spec, maximum, output_maximum)?;
            let last = read_canonical(source, index + 2, spec, maximum, output_maximum)?;
            write_canonical(
                destination,
                index,
                spec.output_sample_bytes,
                if spec.bgr { last } else { first },
            );
            write_canonical(destination, index + 1, spec.output_sample_bytes, green);
            write_canonical(
                destination,
                index + 2,
                spec.output_sample_bytes,
                if spec.bgr { first } else { last },
            );
        }
    }
    Ok(())
}

fn normalize_in_place(buffer: &mut [u8], spec: NormalizeSpec) -> Result<(), String> {
    let (required_source, required_destination) = validate(spec)?;
    if buffer.len() < required_source {
        return Err("truncated raw recording frame".to_string());
    }
    if buffer.len() < required_destination {
        return Err("raw recording destination is too small".to_string());
    }
    if spec.output_sample_bytes > spec.input_sample_bytes {
        return Err("raw recording in-place expansion is unsupported".to_string());
    }
    if can_copy_directly(spec) {
        return Ok(());
    }

    let maximum = (1_u64 << spec.input_bits) - 1;
    let output_maximum = (1_u64 << spec.output_bits) - 1;
    if spec.channels == 1 {
        for index in 0..spec.pixels {
            let value = read_canonical(buffer, index, spec, maximum, output_maximum)?;
            write_canonical(buffer, index, spec.output_sample_bytes, value);
        }
    } else {
        for pixel in 0..spec.pixels {
            let index = pixel * 3;
            let first = read_canonical(buffer, index, spec, maximum, output_maximum)?;
            let green = read_canonical(buffer, index + 1, spec, maximum, output_maximum)?;
            let last = read_canonical(buffer, index + 2, spec, maximum, output_maximum)?;
            write_canonical(
                buffer,
                index,
                spec.output_sample_bytes,
                if spec.bgr { last } else { first },
            );
            write_canonical(buffer, index + 1, spec.output_sample_bytes, green);
            write_canonical(
                buffer,
                index + 2,
                spec.output_sample_bytes,
                if spec.bgr { first } else { last },
            );
        }
    }
    Ok(())
}

fn mutate_array(
    env: &mut JNIEnv<'_>,
    source: &JByteArray<'_>,
    destination: &JByteArray<'_>,
    allow_alias: bool,
    spec: NormalizeSpec,
) -> jint {
    let same_object = match env.is_same_object(source, destination) {
        Ok(value) => value,
        Err(_) => return INVALID_INPUT,
    };
    if same_object {
        if !allow_alias {
            return INVALID_INPUT;
        }
        let mut values = match unsafe { env.get_array_elements(destination, ReleaseMode::CopyBack) }
        {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };
        // SAFETY: JNI `jbyte` and `u8` have the same size and alignment. `destination` is pinned
        // for the full synchronous call and no other borrowed view of this array is created.
        let bytes = unsafe {
            std::slice::from_raw_parts_mut(values.as_mut_ptr().cast::<u8>(), values.len())
        };
        return match catch_unwind(AssertUnwindSafe(|| normalize_in_place(bytes, spec))) {
            Ok(Ok(())) => 0,
            Ok(Err(_)) => INVALID_INPUT,
            Err(_) => NATIVE_PANIC,
        };
    }

    let source = match unsafe { env.get_array_elements(source, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut destination =
        match unsafe { env.get_array_elements(destination, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };
    // SAFETY: JNI `jbyte` and `u8` have the same size and alignment. The guards cover distinct
    // arrays, remain pinned for this call, and expose initialized memory for its full duration.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: Destination is a distinct, pinned `CopyBack` array. The mutable slice ends before
    // the element guard is released.
    let destination_bytes = unsafe {
        std::slice::from_raw_parts_mut(destination.as_mut_ptr().cast::<u8>(), destination.len())
    };
    match catch_unwind(AssertUnwindSafe(|| {
        normalize_into(source_bytes, destination_bytes, spec)
    })) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_RawRecordingNormalizerNative_normalize(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteArray<'_>,
    destination: JByteArray<'_>,
    pixels: jint,
    input_sample_bytes: jint,
    output_sample_bytes: jint,
    input_bits: jint,
    output_bits: jint,
    channels: jint,
    left_aligned: jboolean,
    little_endian: jboolean,
    bgr: jboolean,
    allow_alias: jboolean,
) -> jint {
    let Ok(pixels) = usize::try_from(pixels) else {
        return INVALID_INPUT;
    };
    let Ok(input_sample_bytes) = usize::try_from(input_sample_bytes) else {
        return INVALID_INPUT;
    };
    let Ok(output_sample_bytes) = usize::try_from(output_sample_bytes) else {
        return INVALID_INPUT;
    };
    let Ok(input_bits) = u32::try_from(input_bits) else {
        return INVALID_INPUT;
    };
    let Ok(output_bits) = u32::try_from(output_bits) else {
        return INVALID_INPUT;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return INVALID_INPUT;
    };
    mutate_array(
        &mut env,
        &source,
        &destination,
        allow_alias != 0,
        NormalizeSpec {
            pixels,
            input_sample_bytes,
            output_sample_bytes,
            input_bits,
            output_bits,
            channels,
            left_aligned: left_aligned != 0,
            little_endian: little_endian != 0,
            bgr: bgr != 0,
        },
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[allow(clippy::too_many_arguments)]
    fn spec(
        pixels: usize,
        input_sample_bytes: usize,
        output_sample_bytes: usize,
        input_bits: u32,
        output_bits: u32,
        channels: usize,
        left_aligned: bool,
        little_endian: bool,
        bgr: bool,
    ) -> NormalizeSpec {
        NormalizeSpec {
            pixels,
            input_sample_bytes,
            output_sample_bytes,
            input_bits,
            output_bits,
            channels,
            left_aligned,
            little_endian,
            bgr,
        }
    }

    #[test]
    fn left_aligned_twelve_bit_mono_is_compacted() {
        let source: Vec<u8> = [0_u16, 16, 0x8000, 0xfff0]
            .into_iter()
            .flat_map(u16::to_le_bytes)
            .collect();
        let mut destination = [0xff_u8; 8];
        normalize_into(
            &source,
            &mut destination,
            spec(4, 2, 2, 12, 12, 1, true, true, false),
        )
        .expect("normalize");
        assert_eq!(destination, [0, 0, 1, 0, 0, 8, 0xff, 0x0f]);
    }

    #[test]
    fn big_endian_bgr_is_scaled_and_reordered() {
        let values = [0x3039_u16, 0x5ba0, 0x8707];
        let source: Vec<u8> = values.into_iter().flat_map(u16::to_be_bytes).collect();
        let mut destination = [0_u8; 6];
        normalize_into(
            &source,
            &mut destination,
            spec(1, 2, 2, 16, 16, 3, false, false, true),
        )
        .expect("normalize");
        let words: Vec<u16> = destination
            .chunks_exact(2)
            .map(|bytes| u16::from_le_bytes([bytes[0], bytes[1]]))
            .collect();
        assert_eq!(words, [0x8707, 0x5ba0, 0x3039]);
    }

    #[test]
    fn canonical_sixteen_bit_samples_are_little_endian() {
        let source = [0x12_u8, 0x34, 0xab, 0xcd];
        let mut destination = [0_u8; 4];
        normalize_into(
            &source,
            &mut destination,
            spec(2, 2, 2, 16, 16, 1, false, false, false),
        )
        .expect("normalize");
        assert_eq!(destination, [0x34, 0x12, 0xcd, 0xab]);
    }

    #[test]
    fn in_place_mono_compaction_is_forward_safe() {
        let mut buffer: Vec<u8> = [0_u16, 1 << 8, 255 << 8]
            .into_iter()
            .flat_map(u16::to_le_bytes)
            .collect();
        normalize_in_place(&mut buffer, spec(3, 2, 1, 8, 8, 1, true, true, false))
            .expect("normalize");
        assert_eq!(&buffer[..3], &[0, 1, 255]);
    }

    #[test]
    fn invalid_sample_and_capacity_fail_before_writes() {
        let source = [0xff_u8; 8];
        let mut destination = [0x5a_u8; 8];
        assert!(
            normalize_into(
                &source,
                &mut destination,
                spec(4, 2, 2, 12, 12, 1, false, true, false),
            )
            .is_err()
        );
        assert_eq!(destination, [0x5a; 8]);

        let source = [0_u8; 8];
        let mut destination = [0x5a_u8; 2];
        assert!(
            normalize_into(
                &source,
                &mut destination,
                spec(4, 2, 2, 12, 12, 1, false, true, false),
            )
            .is_err()
        );
        assert_eq!(destination, [0x5a; 2]);
    }
}
