use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, ReleaseMode};
use jni::sys::{jboolean, jfloat, jint};
use std::panic::{AssertUnwindSafe, catch_unwind};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;
const PARALLEL_BAYER_PIXELS: usize = 1_000_000;

#[derive(Clone, Copy)]
struct ConvertSpec {
    width: usize,
    height: usize,
    output_width: usize,
    output_height: usize,
    kind: u8,
    high_bit: bool,
    display_bits: u32,
    left_aligned: bool,
    big_endian: bool,
    bgr: bool,
    red_gain: f32,
    green_gain: f32,
    blue_gain: f32,
    phase: u8,
    parallel_bayer: bool,
}

fn checked_len(width: usize, height: usize) -> Result<usize, String> {
    width
        .checked_mul(height)
        .ok_or_else(|| "MP4 frame size overflow".to_string())
}

fn checked_uv_len(width: usize, height: usize) -> Result<usize, String> {
    width
        .checked_mul(height.div_ceil(2))
        .ok_or_else(|| "MP4 chroma size overflow".to_string())
}

fn display_shift(spec: ConvertSpec) -> u32 {
    if !spec.high_bit {
        0
    } else if spec.left_aligned {
        8
    } else {
        spec.display_bits.saturating_sub(8)
    }
}

fn sample8(source: &[u8], index: usize, high_bit: bool, shift: u32, big_endian: bool) -> u8 {
    if high_bit {
        let Some(first) = source.get(index * 2).copied() else {
            return 0;
        };
        let Some(second) = source.get(index * 2 + 1).copied() else {
            return 0;
        };
        let value = if big_endian {
            u16::from_be_bytes([first, second])
        } else {
            u16::from_le_bytes([first, second])
        };
        ((value >> shift).min(255)) as u8
    } else {
        source.get(index).copied().unwrap_or(0)
    }
}

fn gain8(value: u8, gain: f32) -> u8 {
    (f32::from(value) * gain).to_int_clamped()
}

trait FloatToU8 {
    fn to_int_clamped(self) -> u8;
}

impl FloatToU8 for f32 {
    fn to_int_clamped(self) -> u8 {
        if self.is_nan() {
            0
        } else {
            self.trunc().clamp(0.0, 255.0) as u8
        }
    }
}

fn y8(red: u8, green: u8, blue: u8) -> u8 {
    let value = (66 * i32::from(red) + 129 * i32::from(green) + 25 * i32::from(blue) + 128) >> 8;
    (value + 16).clamp(16, 235) as u8
}

fn u8_chroma(red: u8, green: u8, blue: u8) -> u8 {
    let value = (-38 * i32::from(red) - 74 * i32::from(green) + 112 * i32::from(blue) + 128) >> 8;
    (value + 128).clamp(16, 240) as u8
}

fn v8(red: u8, green: u8, blue: u8) -> u8 {
    let value = (112 * i32::from(red) - 94 * i32::from(green) - 18 * i32::from(blue) + 128) >> 8;
    (value + 128).clamp(16, 240) as u8
}

fn fill_mono(source: &[u8], output: &mut [u8], spec: ConvertSpec) {
    let pixels = spec.width * spec.height;
    if spec.high_bit {
        let shift = display_shift(spec);
        for (index, value) in output[..pixels].iter_mut().enumerate() {
            *value = sample8(source, index, true, shift, spec.big_endian);
        }
    } else {
        let copied = pixels.min(source.len()).min(output.len());
        output[..copied].copy_from_slice(&source[..copied]);
        output[copied..pixels].fill(0);
    }
}

fn fill_rgb(source: &[u8], output_y: &mut [u8], output_uv: &mut [u8], spec: ConvertSpec) {
    let shift = display_shift(spec);
    for y in 0..spec.height {
        for x in 0..spec.width {
            let base = (y * spec.width + x) * 3;
            let first = gain8(
                sample8(source, base, spec.high_bit, shift, spec.big_endian),
                if spec.bgr {
                    spec.blue_gain
                } else {
                    spec.red_gain
                },
            );
            let green = gain8(
                sample8(source, base + 1, spec.high_bit, shift, spec.big_endian),
                spec.green_gain,
            );
            let last = gain8(
                sample8(source, base + 2, spec.high_bit, shift, spec.big_endian),
                if spec.bgr {
                    spec.red_gain
                } else {
                    spec.blue_gain
                },
            );
            let red = if spec.bgr { last } else { first };
            let blue = if spec.bgr { first } else { last };
            output_y[y * spec.width + x] = y8(red, green, blue);
            if y.is_multiple_of(2) && x.is_multiple_of(2) {
                let index = (y / 2) * spec.width + x;
                if index + 1 < output_uv.len() {
                    output_uv[index] = u8_chroma(red, green, blue);
                    output_uv[index + 1] = v8(red, green, blue);
                }
            }
        }
    }
}

fn bayer_rgb(
    grey: &[u8],
    width: usize,
    height: usize,
    x: usize,
    y: usize,
    phase: u8,
) -> (u8, u8, u8) {
    let (red_x, red_y) = match phase {
        0 => (0, 0),
        1 => (1, 0),
        2 => (0, 1),
        _ => (1, 1),
    };
    let current = grey[y * width + x];
    let left = grey[y * width + x.saturating_sub(1)];
    let right = grey[y * width + (x + 1).min(width - 1)];
    let top = grey[y.saturating_sub(1) * width + x];
    let bottom = grey[(y + 1).min(height - 1) * width + x];
    let top_left = grey[y.saturating_sub(1) * width + x.saturating_sub(1)];
    let top_right = grey[y.saturating_sub(1) * width + (x + 1).min(width - 1)];
    let bottom_left = grey[(y + 1).min(height - 1) * width + x.saturating_sub(1)];
    let bottom_right = grey[(y + 1).min(height - 1) * width + (x + 1).min(width - 1)];
    let horizontal_green = ((u16::from(left) + u16::from(right)) >> 1) as u8;
    let vertical_green = ((u16::from(top) + u16::from(bottom)) >> 1) as u8;
    let diagonal = ((u16::from(top_left)
        + u16::from(top_right)
        + u16::from(bottom_left)
        + u16::from(bottom_right))
        >> 2) as u8;

    if x % 2 == red_x && y % 2 == red_y {
        (current, horizontal_green, diagonal)
    } else if x % 2 != red_x && y % 2 != red_y {
        (diagonal, horizontal_green, current)
    } else if y % 2 == red_y {
        (horizontal_green, current, vertical_green)
    } else {
        (vertical_green, current, horizontal_green)
    }
}

fn convert_bayer_rows(
    grey: &[u8],
    output_y: &mut [u8],
    output_uv: &mut [u8],
    first_y: usize,
    last_y: usize,
    spec: ConvertSpec,
) {
    let uv_first_row = first_y / 2;
    for y in first_y..last_y {
        for x in 0..spec.width {
            let (red, green, blue) = bayer_rgb(grey, spec.width, spec.height, x, y, spec.phase);
            let red = gain8(red, spec.red_gain);
            let green = gain8(green, spec.green_gain);
            let blue = gain8(blue, spec.blue_gain);
            output_y[(y - first_y) * spec.width + x] = y8(red, green, blue);
            if y.is_multiple_of(2) && x.is_multiple_of(2) {
                let uv_row = y / 2 - uv_first_row;
                let index = uv_row * spec.width + x;
                if index + 1 < output_uv.len() {
                    output_uv[index] = u8_chroma(red, green, blue);
                    output_uv[index + 1] = v8(red, green, blue);
                }
            }
        }
    }
}

fn fill_bayer(
    source: &[u8],
    grey: &mut [u8],
    output_y: &mut [u8],
    output_uv: &mut [u8],
    spec: ConvertSpec,
) {
    let pixels = spec.width * spec.height;
    if spec.high_bit {
        let shift = display_shift(spec);
        for (index, value) in grey[..pixels].iter_mut().enumerate() {
            *value = sample8(source, index, true, shift, spec.big_endian);
        }
    } else {
        let copied = pixels.min(source.len()).min(grey.len());
        grey[..copied].copy_from_slice(&source[..copied]);
        grey[copied..pixels].fill(0);
    }
    output_uv.fill(128);

    if spec.parallel_bayer
        && spec.width.is_multiple_of(2)
        && pixels >= PARALLEL_BAYER_PIXELS
        && std::thread::available_parallelism().is_ok_and(|count| count.get() > 1)
    {
        let split = (spec.height / 2) & !1;
        let uv_split = (split / 2) * spec.width;
        let (top_y, bottom_y) = output_y.split_at_mut(split * spec.width);
        let (top_uv, bottom_uv) = output_uv.split_at_mut(uv_split);
        std::thread::scope(|scope| {
            scope.spawn(|| convert_bayer_rows(grey, top_y, top_uv, 0, split, spec));
            convert_bayer_rows(grey, bottom_y, bottom_uv, split, spec.height, spec);
        });
    } else {
        convert_bayer_rows(grey, output_y, output_uv, 0, spec.height, spec);
    }
}

fn scale_nv12(
    source_y: &[u8],
    source_uv: &[u8],
    destination_y: &mut [u8],
    destination_uv: &mut [u8],
    spec: ConvertSpec,
) {
    if spec.width == spec.output_width && spec.width.is_multiple_of(2) {
        for y in 0..spec.output_height {
            let source_row = (y * spec.height) / spec.output_height;
            destination_y[y * spec.output_width..(y + 1) * spec.output_width]
                .copy_from_slice(&source_y[source_row * spec.width..(source_row + 1) * spec.width]);
        }
        let source_uv_height = spec.height.div_ceil(2);
        let destination_uv_height = spec.output_height.div_ceil(2);
        for y in 0..destination_uv_height {
            let source_row =
                ((y * source_uv_height) / destination_uv_height).min(source_uv_height - 1);
            destination_uv[y * spec.output_width..(y + 1) * spec.output_width].copy_from_slice(
                &source_uv[source_row * spec.width..(source_row + 1) * spec.width],
            );
        }
        return;
    }

    for y in 0..spec.output_height {
        let source_y_row = (y * spec.height) / spec.output_height;
        for x in 0..spec.output_width {
            let source_x = (x * spec.width) / spec.output_width;
            destination_y[y * spec.output_width + x] =
                source_y[source_y_row * spec.width + source_x];
        }
    }
    let destination_uv_height = spec.output_height.div_ceil(2);
    let source_uv_height = spec.height.div_ceil(2);
    destination_uv.fill(128);
    for y in 0..destination_uv_height {
        let source_row = ((y * source_uv_height) / destination_uv_height).min(source_uv_height - 1);
        for x in (0..spec.output_width).step_by(2) {
            let source_x =
                (((x * spec.width) / spec.output_width) & !1).min(spec.width.saturating_sub(2));
            let source_offset = source_row * spec.width + source_x;
            let destination_offset = y * spec.output_width + x;
            if source_offset + 1 < source_uv.len() && destination_offset + 1 < destination_uv.len()
            {
                destination_uv[destination_offset] = source_uv[source_offset];
                destination_uv[destination_offset + 1] = source_uv[source_offset + 1];
            }
        }
    }
}

fn convert(
    source: &[u8],
    output_y: &mut [u8],
    output_uv: &mut [u8],
    grey: &mut [u8],
    destination_y: &mut [u8],
    destination_uv: &mut [u8],
    spec: ConvertSpec,
) -> Result<(), String> {
    if spec.width == 0
        || spec.height == 0
        || spec.output_width == 0
        || spec.output_height == 0
        || !(1..=16).contains(&spec.display_bits)
        || !matches!(spec.kind, 0..=2)
        || !spec.red_gain.is_finite()
        || !spec.green_gain.is_finite()
        || !spec.blue_gain.is_finite()
    {
        return Err("invalid MP4 conversion parameters".to_string());
    }
    let source_pixels = checked_len(spec.width, spec.height)?;
    let source_uv_len = checked_uv_len(spec.width, spec.height)?;
    let output_pixels = checked_len(spec.output_width, spec.output_height)?;
    let output_uv_len = checked_uv_len(spec.output_width, spec.output_height)?;
    if output_y.len() < source_pixels || output_uv.len() < source_uv_len {
        return Err("truncated MP4 source planes".to_string());
    }
    if spec.kind == 2 && grey.len() < source_pixels {
        return Err("truncated MP4 Bayer scratch".to_string());
    }
    let scaling = spec.width != spec.output_width || spec.height != spec.output_height;
    if scaling && (destination_y.len() < output_pixels || destination_uv.len() < output_uv_len) {
        return Err("truncated MP4 destination planes".to_string());
    }
    if scaling && spec.width < 2 {
        return Err("MP4 chroma scaling requires width of at least two".to_string());
    }

    output_uv[..source_uv_len].fill(128);
    match spec.kind {
        0 => fill_mono(source, &mut output_y[..source_pixels], spec),
        1 => fill_rgb(
            source,
            &mut output_y[..source_pixels],
            &mut output_uv[..source_uv_len],
            spec,
        ),
        2 => fill_bayer(
            source,
            &mut grey[..source_pixels],
            &mut output_y[..source_pixels],
            &mut output_uv[..source_uv_len],
            spec,
        ),
        _ => unreachable!(),
    }
    if scaling {
        scale_nv12(
            &output_y[..source_pixels],
            &output_uv[..source_uv_len],
            &mut destination_y[..output_pixels],
            &mut destination_uv[..output_uv_len],
            spec,
        );
    }
    Ok(())
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_Mp4YuvConverterNative_convert(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_array: JByteArray<'_>,
    output_y_array: JByteArray<'_>,
    output_uv_array: JByteArray<'_>,
    grey_array: JByteArray<'_>,
    destination_y_array: JByteArray<'_>,
    destination_uv_array: JByteArray<'_>,
    width: jint,
    height: jint,
    output_width: jint,
    output_height: jint,
    kind: jint,
    high_bit: jboolean,
    display_bits: jint,
    left_aligned: jboolean,
    big_endian: jboolean,
    bgr: jboolean,
    red_gain: jfloat,
    green_gain: jfloat,
    blue_gain: jfloat,
    phase: jint,
    parallel_bayer: jboolean,
) -> jint {
    let Ok(width) = usize::try_from(width) else {
        return INVALID_INPUT;
    };
    let Ok(height) = usize::try_from(height) else {
        return INVALID_INPUT;
    };
    let Ok(output_width) = usize::try_from(output_width) else {
        return INVALID_INPUT;
    };
    let Ok(output_height) = usize::try_from(output_height) else {
        return INVALID_INPUT;
    };
    let Ok(kind) = u8::try_from(kind) else {
        return INVALID_INPUT;
    };
    let Ok(display_bits) = u32::try_from(display_bits) else {
        return INVALID_INPUT;
    };
    let Ok(phase) = u8::try_from(phase) else {
        return INVALID_INPUT;
    };
    for pair in [
        (&source_array, &output_y_array),
        (&source_array, &output_uv_array),
        (&source_array, &grey_array),
        (&source_array, &destination_y_array),
        (&source_array, &destination_uv_array),
        (&output_y_array, &output_uv_array),
        (&output_y_array, &destination_y_array),
        (&output_y_array, &destination_uv_array),
        (&grey_array, &output_y_array),
        (&grey_array, &output_uv_array),
        (&output_uv_array, &destination_y_array),
        (&output_uv_array, &destination_uv_array),
        (&grey_array, &destination_y_array),
        (&grey_array, &destination_uv_array),
        (&destination_y_array, &destination_uv_array),
    ] {
        if !matches!(env.is_same_object(pair.0, pair.1), Ok(false)) {
            return INVALID_INPUT;
        }
    }

    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut output_y =
        match unsafe { env.get_array_elements(&output_y_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };
    let mut output_uv =
        match unsafe { env.get_array_elements(&output_uv_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };
    let mut grey = match unsafe { env.get_array_elements(&grey_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut destination_y =
        match unsafe { env.get_array_elements(&destination_y_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };
    let mut destination_uv =
        match unsafe { env.get_array_elements(&destination_uv_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID_INPUT,
        };

    // SAFETY: JNI `jbyte` and `u8` have the same size and alignment. Distinct arrays are pinned
    // by their element guards for the synchronous conversion, and their lengths come from JNI.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: Every output array was checked distinct from all other arrays and remains pinned
    // until its corresponding guard is released after this function returns.
    let output_y_bytes = unsafe {
        std::slice::from_raw_parts_mut(output_y.as_mut_ptr().cast::<u8>(), output_y.len())
    };
    // SAFETY: See the `output_y_bytes` argument above. `output_uv` is a distinct pinned array.
    let output_uv_bytes = unsafe {
        std::slice::from_raw_parts_mut(output_uv.as_mut_ptr().cast::<u8>(), output_uv.len())
    };
    // SAFETY: `grey` is a distinct pinned scratch array and does not alias either output plane.
    let grey_bytes =
        unsafe { std::slice::from_raw_parts_mut(grey.as_mut_ptr().cast::<u8>(), grey.len()) };
    // SAFETY: `destination_y` is a distinct pinned output array.
    let destination_y_bytes = unsafe {
        std::slice::from_raw_parts_mut(destination_y.as_mut_ptr().cast::<u8>(), destination_y.len())
    };
    // SAFETY: `destination_uv` is a distinct pinned output array.
    let destination_uv_bytes = unsafe {
        std::slice::from_raw_parts_mut(
            destination_uv.as_mut_ptr().cast::<u8>(),
            destination_uv.len(),
        )
    };

    match catch_unwind(AssertUnwindSafe(|| {
        convert(
            source_bytes,
            output_y_bytes,
            output_uv_bytes,
            grey_bytes,
            destination_y_bytes,
            destination_uv_bytes,
            ConvertSpec {
                width,
                height,
                output_width,
                output_height,
                kind,
                high_bit: high_bit != 0,
                display_bits,
                left_aligned: left_aligned != 0,
                big_endian: big_endian != 0,
                bgr: bgr != 0,
                red_gain,
                green_gain,
                blue_gain,
                phase,
                parallel_bayer: parallel_bayer != 0,
            },
        )
    })) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn spec(kind: u8, width: usize, height: usize) -> ConvertSpec {
        ConvertSpec {
            width,
            height,
            output_width: width,
            output_height: height,
            kind,
            high_bit: false,
            display_bits: 8,
            left_aligned: false,
            big_endian: false,
            bgr: false,
            red_gain: 1.0,
            green_gain: 1.0,
            blue_gain: 1.0,
            phase: 0,
            parallel_bayer: false,
        }
    }

    #[test]
    fn rgb_primaries_produce_expected_yuv() {
        for (rgb, expected) in [
            ([255_u8, 0, 0], [82_u8, 90, 240]),
            ([0, 255, 0], [144, 54, 34]),
            ([0, 0, 255], [41, 240, 110]),
        ] {
            let source: Vec<u8> = rgb.into_iter().cycle().take(4 * 4 * 3).collect();
            let mut y = [0_u8; 16];
            let mut uv = [0_u8; 8];
            convert(
                &source,
                &mut y,
                &mut uv,
                &mut [],
                &mut [],
                &mut [],
                spec(1, 4, 4),
            )
            .expect("convert");
            assert_eq!(y[5], expected[0]);
            assert_eq!(&uv[..2], &expected[1..]);
        }
    }

    #[test]
    fn mono_copy_and_nearest_scaling_preserve_rows() {
        let source: Vec<u8> = (0_u8..16).map(|value| value * 3).collect();
        let mut y = [0_u8; 16];
        let mut uv = [128_u8; 8];
        convert(
            &source,
            &mut y,
            &mut uv,
            &mut [],
            &mut [],
            &mut [],
            spec(0, 4, 4),
        )
        .expect("convert");
        let mut scaled_y = [0_u8; 4];
        let mut scaled_uv = [0_u8; 2];
        let mut spec = spec(0, 4, 4);
        spec.output_width = 2;
        spec.output_height = 2;
        convert(
            &source,
            &mut y,
            &mut uv,
            &mut [],
            &mut scaled_y,
            &mut scaled_uv,
            spec,
        )
        .expect("scale");
        assert_eq!(scaled_y, [0, 6, 24, 30]);
        assert_eq!(scaled_uv, [128, 128]);
    }

    #[test]
    fn bayer_parallel_and_sequential_outputs_match() {
        let width = 1200;
        let height = 835;
        let source: Vec<u8> = (0..width * height * 2)
            .map(|index| ((index * 37 + index / 17) & 255) as u8)
            .collect();
        let mut grey_sequential = vec![0_u8; width * height];
        let mut y_sequential = vec![0_u8; width * height];
        let mut uv_sequential = vec![0_u8; width * height.div_ceil(2)];
        let mut sequential = spec(2, width, height);
        sequential.high_bit = true;
        sequential.display_bits = 16;
        sequential.red_gain = 1.4;
        sequential.green_gain = 0.8;
        sequential.blue_gain = 1.2;
        convert(
            &source,
            &mut y_sequential,
            &mut uv_sequential,
            &mut grey_sequential,
            &mut [],
            &mut [],
            sequential,
        )
        .expect("sequential");

        let mut grey_parallel = vec![0_u8; width * height];
        let mut y_parallel = vec![0_u8; width * height];
        let mut uv_parallel = vec![0_u8; width * height.div_ceil(2)];
        let mut parallel = sequential;
        parallel.parallel_bayer = true;
        convert(
            &source,
            &mut y_parallel,
            &mut uv_parallel,
            &mut grey_parallel,
            &mut [],
            &mut [],
            parallel,
        )
        .expect("parallel");
        assert_eq!(
            y_parallel
                .iter()
                .zip(&y_sequential)
                .position(|(parallel, sequential)| parallel != sequential),
            None
        );
        assert_eq!(
            uv_parallel
                .iter()
                .zip(&uv_sequential)
                .position(|(parallel, sequential)| parallel != sequential),
            None
        );
    }

    #[test]
    fn uniform_bright_bayer_keeps_neutral_chroma_and_expected_luma() {
        let width = 4;
        let height = 4;
        let source = [200_u8; 16];
        let mut y = [0_u8; 16];
        let mut uv = [0_u8; 8];
        convert(
            &source,
            &mut y,
            &mut uv,
            &mut [0_u8; 16],
            &mut [],
            &mut [],
            spec(2, width, height),
        )
        .expect("convert");
        assert!(y.iter().all(|value| *value == 188));
        assert!(uv.iter().all(|value| *value == 128));
    }
}
