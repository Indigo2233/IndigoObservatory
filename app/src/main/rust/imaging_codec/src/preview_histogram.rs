use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JIntArray, ReleaseMode};
use jni::sys::{jboolean, jint};
use std::panic::{AssertUnwindSafe, catch_unwind};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;

fn mono8(source: &[u8], bins: &mut [i32], pixels: usize) -> Result<(), String> {
    if source.len() < pixels {
        return Err("truncated 8-bit histogram frame".to_string());
    }
    for index in 0..pixels {
        bins[usize::from(source[index])] += 1;
    }
    Ok(())
}

fn mono_high(
    source: &[u8],
    bins: &mut [i32],
    pixels: usize,
    shift: u32,
    big_endian: bool,
) -> Result<(), String> {
    let required = pixels
        .checked_mul(2)
        .ok_or_else(|| "histogram frame size overflow".to_string())?;
    if source.len() < required {
        return Err("truncated high-bit histogram frame".to_string());
    }
    for index in 0..pixels {
        let offset = index * 2;
        let value = if big_endian {
            u16::from_be_bytes([source[offset], source[offset + 1]])
        } else {
            u16::from_le_bytes([source[offset], source[offset + 1]])
        };
        bins[usize::from(value >> shift).min(1023)] += 1;
    }
    Ok(())
}

fn rgb24(source: &[u8], bins: &mut [i32], pixels: usize) {
    for index in 0..pixels {
        let offset = index * 3;
        if offset + 2 >= source.len() {
            break;
        }
        let red = i32::from(source[offset]);
        let green = i32::from(source[offset + 1]);
        let blue = i32::from(source[offset + 2]);
        let luma = (red * 299 + green * 587 + blue * 114) / 1000;
        bins[luma.clamp(0, 255) as usize] += 1;
    }
}

fn rgb48(source: &[u8], bins: &mut [i32], pixels: usize) {
    for index in 0..pixels {
        let offset = index * 6;
        if offset + 5 >= source.len() {
            break;
        }
        let red = i32::from(u16::from_le_bytes([source[offset], source[offset + 1]]));
        let green = i32::from(u16::from_le_bytes([source[offset + 2], source[offset + 3]]));
        let blue = i32::from(u16::from_le_bytes([source[offset + 4], source[offset + 5]]));
        let luma = (red * 299 + green * 587 + blue * 114) / 1000;
        bins[(luma >> 6).clamp(0, 1023) as usize] += 1;
    }
}

fn histogram(
    source: &[u8],
    bins: &mut [i32],
    pixels: usize,
    kind: u8,
    shift: u32,
    big_endian: bool,
) -> Result<(), String> {
    let required_bins = match kind {
        0 | 2 => 256,
        1 | 3 => 1024,
        _ => return Err("invalid histogram frame kind".to_string()),
    };
    if bins.len() < required_bins {
        return Err("histogram bin array is too small".to_string());
    }
    bins[..required_bins].fill(0);
    match kind {
        0 => mono8(source, bins, pixels),
        1 => mono_high(source, bins, pixels, shift, big_endian),
        2 => {
            rgb24(source, bins, pixels);
            Ok(())
        }
        3 => {
            rgb48(source, bins, pixels);
            Ok(())
        }
        _ => unreachable!(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_FrameProcessorNative_histogram(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_array: JByteArray<'_>,
    bins_array: JIntArray<'_>,
    pixels: jint,
    kind: jint,
    shift: jint,
    big_endian: jboolean,
) -> jint {
    let Ok(pixels) = usize::try_from(pixels) else {
        return INVALID_INPUT;
    };
    let Ok(kind) = u8::try_from(kind) else {
        return INVALID_INPUT;
    };
    let Ok(shift) = u32::try_from(shift) else {
        return INVALID_INPUT;
    };
    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };
    let mut bins = match unsafe { env.get_array_elements(&bins_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID_INPUT,
    };

    // SAFETY: JNI `jbyte` and `u8` have the same size and alignment. The source is pinned and
    // read-only for the synchronous histogram pass.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: The destination is a distinct JNI int array pinned with copy-back, and the slice
    // does not outlive its element guard.
    let bins_slice = unsafe { std::slice::from_raw_parts_mut(bins.as_mut_ptr(), bins.len()) };
    match catch_unwind(AssertUnwindSafe(|| {
        histogram(
            source_bytes,
            bins_slice,
            pixels,
            kind,
            shift,
            big_endian != 0,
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

    #[test]
    fn high_bit_histogram_applies_shift_and_byte_order() {
        let values = [0_u16, 64, 512, 4095];
        for big_endian in [false, true] {
            let source: Vec<u8> = values
                .into_iter()
                .flat_map(|value| {
                    if big_endian {
                        value.to_be_bytes()
                    } else {
                        value.to_le_bytes()
                    }
                })
                .collect();
            let mut bins = vec![0_i32; 1024];
            histogram(&source, &mut bins, 4, 1, 2, big_endian).expect("histogram");
            assert_eq!(bins[0], 1);
            assert_eq!(bins[16], 1);
            assert_eq!(bins[128], 1);
            assert_eq!(bins[1023], 1);
        }
    }

    #[test]
    fn rgb_histograms_match_integer_luma_formula() {
        let source = [255_u8, 0, 0, 0, 255, 0, 0, 0, 255];
        let mut bins = vec![0_i32; 256];
        histogram(&source, &mut bins, 3, 2, 0, false).expect("rgb24");
        assert_eq!(bins[76], 1);
        assert_eq!(bins[149], 1);
        assert_eq!(bins[29], 1);

        let mut wide = [0_u8; 18];
        for (index, value) in [65535_u16, 0, 0].into_iter().enumerate() {
            wide[index * 2..index * 2 + 2].copy_from_slice(&value.to_le_bytes());
        }
        let mut bins = vec![0_i32; 1024];
        histogram(&wide, &mut bins, 1, 3, 0, false).expect("rgb48");
        assert_eq!(bins[306], 1);
    }

    #[test]
    fn truncated_mono_is_rejected_and_rgb_stops_at_complete_pixels() {
        let mut bins = vec![0_i32; 256];
        assert!(histogram(&[0, 1], &mut bins, 3, 0, 0, false).is_err());
        bins.fill(0);
        histogram(&[255, 0, 0, 1, 2], &mut bins, 2, 2, 0, false).expect("rgb24");
        assert_eq!(bins.iter().sum::<i32>(), 1);
    }
}
