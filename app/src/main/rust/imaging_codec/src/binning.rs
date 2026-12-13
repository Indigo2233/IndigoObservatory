use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, ReleaseMode};
use jni::sys::{jboolean, jint};
use std::panic::{AssertUnwindSafe, catch_unwind};

const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;

#[derive(Clone, Copy)]
enum Layout {
    Mono8,
    Mono16,
    Rgb24,
    Rgb48,
    Bayer8,
    Bayer16,
}

#[derive(Clone, Copy)]
struct BinSpec {
    source_width: usize,
    source_height: usize,
    output_width: usize,
    output_height: usize,
    bin: usize,
    bytes_per_pixel: usize,
    bayer: bool,
    little_endian: bool,
}

fn layout(bytes_per_pixel: usize, bayer: bool) -> Option<Layout> {
    match (bayer, bytes_per_pixel) {
        (true, 1) => Some(Layout::Bayer8),
        (true, 2) => Some(Layout::Bayer16),
        (false, 1) => Some(Layout::Mono8),
        (false, 2) => Some(Layout::Mono16),
        (false, 3) => Some(Layout::Rgb24),
        (false, 6) => Some(Layout::Rgb48),
        _ => None,
    }
}

fn frame_bytes(width: usize, height: usize, bytes_per_pixel: usize) -> Result<usize, String> {
    width
        .checked_mul(height)
        .and_then(|pixels| pixels.checked_mul(bytes_per_pixel))
        .ok_or_else(|| "software binning frame size overflow".to_string())
}

fn read_sample(source: &[u8], offset: usize, little_endian: bool) -> u16 {
    if little_endian {
        u16::from_le_bytes([source[offset], source[offset + 1]])
    } else {
        u16::from_be_bytes([source[offset], source[offset + 1]])
    }
}

fn write_sample(destination: &mut [u8], offset: usize, value: u16, little_endian: bool) {
    let bytes = if little_endian {
        value.to_le_bytes()
    } else {
        value.to_be_bytes()
    };
    destination[offset..offset + 2].copy_from_slice(&bytes);
}

fn average_color_block(source: &[u8], destination: &mut [u8], spec: BinSpec) {
    let BinSpec {
        source_width,
        output_width,
        output_height,
        bin,
        bytes_per_pixel,
        little_endian,
        ..
    } = spec;
    let channels = 3;
    let sample_bytes = bytes_per_pixel / channels;
    for output_y in 0..output_height {
        let source_y = output_y * bin;
        for output_x in 0..output_width {
            let source_x = output_x * bin;
            let mut sums = [0_u64; 3];
            for by in 0..bin {
                for bx in 0..bin {
                    let pixel = (source_y + by) * source_width + source_x + bx;
                    let offset = pixel * bytes_per_pixel;
                    for (channel, sum) in sums.iter_mut().enumerate() {
                        let value = if sample_bytes == 1 {
                            u16::from(source[offset + channel])
                        } else {
                            read_sample(source, offset + channel * 2, little_endian)
                        };
                        *sum += u64::from(value);
                    }
                }
            }
            let area = (bin * bin) as u64;
            let output_pixel = output_y * output_width + output_x;
            let output_offset = output_pixel * bytes_per_pixel;
            for (channel, sum) in sums.into_iter().enumerate() {
                let average = (sum / area) as u16;
                let channel_offset = output_offset + channel * sample_bytes;
                if sample_bytes == 1 {
                    destination[channel_offset] = average as u8;
                } else {
                    write_sample(destination, channel_offset, average, little_endian);
                }
            }
        }
    }
}

fn average_mono_block(source: &[u8], destination: &mut [u8], high_bit: bool, spec: BinSpec) {
    let BinSpec {
        source_width,
        output_width,
        output_height,
        bin,
        little_endian,
        ..
    } = spec;
    let area = (bin * bin) as u64;
    for output_y in 0..output_height {
        let source_y = output_y * bin;
        for output_x in 0..output_width {
            let source_x = output_x * bin;
            let mut sum = 0_u64;
            for by in 0..bin {
                for bx in 0..bin {
                    let pixel = (source_y + by) * source_width + source_x + bx;
                    let value = if high_bit {
                        u64::from(read_sample(source, pixel * 2, little_endian))
                    } else {
                        u64::from(source[pixel])
                    };
                    sum += value;
                }
            }
            let average = (sum / area) as u16;
            let output_pixel = output_y * output_width + output_x;
            if high_bit {
                write_sample(destination, output_pixel * 2, average, little_endian);
            } else {
                destination[output_pixel] = average as u8;
            }
        }
    }
}

fn average_bayer_block(source: &[u8], destination: &mut [u8], high_bit: bool, spec: BinSpec) {
    let BinSpec {
        source_width,
        source_height,
        output_width,
        output_height,
        bin,
        little_endian,
        ..
    } = spec;
    for output_y in 0..output_height {
        for output_x in 0..output_width {
            let first_x = (output_x / 2) * (2 * bin) + (output_x & 1);
            let first_y = (output_y / 2) * (2 * bin) + (output_y & 1);
            let mut sum = 0_u64;
            let mut count = 0_u64;
            for dy in 0..bin {
                let source_y = first_y + dy * 2;
                if source_y >= source_height {
                    break;
                }
                for dx in 0..bin {
                    let source_x = first_x + dx * 2;
                    if source_x >= source_width {
                        break;
                    }
                    let pixel = source_y * source_width + source_x;
                    sum += if high_bit {
                        u64::from(read_sample(source, pixel * 2, little_endian))
                    } else {
                        u64::from(source[pixel])
                    };
                    count += 1;
                }
            }
            let average = sum.checked_div(count).unwrap_or(0) as u16;
            let output_pixel = output_y * output_width + output_x;
            if high_bit {
                write_sample(destination, output_pixel * 2, average, little_endian);
            } else {
                destination[output_pixel] = average as u8;
            }
        }
    }
}

fn bin_into(source: &[u8], destination: &mut [u8], spec: BinSpec) -> Result<(), String> {
    let BinSpec {
        source_width,
        source_height,
        output_width,
        output_height,
        bin,
        bytes_per_pixel,
        bayer,
        ..
    } = spec;
    let layout = layout(bytes_per_pixel, bayer)
        .ok_or_else(|| "unsupported software binning pixel layout".to_string())?;
    if bin <= 1
        || source_width == 0
        || source_height == 0
        || output_width != source_width / bin
        || output_height != source_height / bin
        || output_width == 0
        || output_height == 0
    {
        return Err("invalid software binning geometry".to_string());
    }
    let required_source = frame_bytes(source_width, source_height, bytes_per_pixel)?;
    let required_destination = frame_bytes(output_width, output_height, bytes_per_pixel)?;
    if source.len() < required_source {
        return Err("truncated software binning source".to_string());
    }
    if destination.len() < required_destination {
        return Err("truncated software binning destination".to_string());
    }

    match layout {
        Layout::Mono8 => average_mono_block(source, destination, false, spec),
        Layout::Mono16 => average_mono_block(source, destination, true, spec),
        Layout::Rgb24 | Layout::Rgb48 => {
            average_color_block(source, destination, spec);
        }
        Layout::Bayer8 => average_bayer_block(source, destination, false, spec),
        Layout::Bayer16 => average_bayer_block(source, destination, true, spec),
    }
    Ok(())
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_SoftwareBinningNative_bin(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_array: JByteArray<'_>,
    destination_array: JByteArray<'_>,
    source_width: jint,
    source_height: jint,
    output_width: jint,
    output_height: jint,
    bin: jint,
    bytes_per_pixel: jint,
    bayer: jboolean,
    little_endian: jboolean,
) -> jint {
    if matches!(
        env.is_same_object(&source_array, &destination_array),
        Ok(true) | Err(_)
    ) {
        return INVALID_INPUT;
    }
    let Ok(source_width) = usize::try_from(source_width) else {
        return INVALID_INPUT;
    };
    let Ok(source_height) = usize::try_from(source_height) else {
        return INVALID_INPUT;
    };
    let Ok(output_width) = usize::try_from(output_width) else {
        return INVALID_INPUT;
    };
    let Ok(output_height) = usize::try_from(output_height) else {
        return INVALID_INPUT;
    };
    let Ok(bin) = usize::try_from(bin) else {
        return INVALID_INPUT;
    };
    let Ok(bytes_per_pixel) = usize::try_from(bytes_per_pixel) else {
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

    // SAFETY: JNI `jbyte` and `u8` have the same size and alignment. The acquired arrays remain
    // pinned until the elements guards are dropped after the synchronous bin operation.
    let source_bytes =
        unsafe { std::slice::from_raw_parts(source.as_ptr().cast::<u8>(), source.len()) };
    // SAFETY: `destination` is the `CopyBack` guard for a distinct Java byte array. The mutable
    // slice does not outlive the guard and no other Rust reference to it exists during the call.
    let destination_bytes = unsafe {
        std::slice::from_raw_parts_mut(destination.as_mut_ptr().cast::<u8>(), destination.len())
    };
    match catch_unwind(AssertUnwindSafe(|| {
        let spec = BinSpec {
            source_width,
            source_height,
            output_width,
            output_height,
            bin,
            bytes_per_pixel,
            bayer: bayer != 0,
            little_endian: little_endian != 0,
        };
        bin_into(source_bytes, destination_bytes, spec)
    })) {
        Ok(Ok(())) => 0,
        Ok(Err(_)) => INVALID_INPUT,
        Err(_) => NATIVE_PANIC,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[allow(clippy::too_many_arguments)]
    fn spec(
        source_width: usize,
        source_height: usize,
        output_width: usize,
        output_height: usize,
        bin: usize,
        bytes_per_pixel: usize,
        bayer: bool,
        little_endian: bool,
    ) -> BinSpec {
        BinSpec {
            source_width,
            source_height,
            output_width,
            output_height,
            bin,
            bytes_per_pixel,
            bayer,
            little_endian,
        }
    }

    #[test]
    fn mono8_averages_each_block() {
        let source = [0_u8, 10, 20, 30, 40, 50, 60, 70, 1, 1, 2, 2, 3, 3, 4, 4];
        let mut destination = [0_u8; 4];
        bin_into(
            &source,
            &mut destination,
            spec(4, 4, 2, 2, 2, 1, false, true),
        )
        .expect("bin");
        assert_eq!(destination, [25, 45, 2, 3]);
    }

    #[test]
    fn sixteen_bit_samples_follow_the_declared_byte_order() {
        for little_endian in [true, false] {
            let values = [100_u16, 200, 300, 400];
            let source: Vec<u8> = values
                .into_iter()
                .flat_map(|value| {
                    if little_endian {
                        value.to_le_bytes()
                    } else {
                        value.to_be_bytes()
                    }
                })
                .collect();
            let mut destination = [0_u8; 2];
            bin_into(
                &source,
                &mut destination,
                spec(2, 2, 1, 1, 2, 2, false, little_endian),
            )
            .expect("bin");
            let actual = if little_endian {
                u16::from_le_bytes(destination)
            } else {
                u16::from_be_bytes(destination)
            };
            assert_eq!(actual, 250);
        }
    }

    #[test]
    fn bayer_binning_keeps_samples_from_the_same_cfa_phase() {
        let source: Vec<u8> = (0_u8..64).collect();
        let mut destination = [0_u8; 16];
        bin_into(
            &source,
            &mut destination,
            spec(8, 8, 4, 4, 2, 1, true, true),
        )
        .expect("bin");
        assert_eq!(&destination[..4], &[9, 10, 13, 14]);
        assert_eq!(&destination[4..8], &[17, 18, 21, 22]);
    }

    #[test]
    fn color_binning_averages_each_channel_independently() {
        let source = [10_u8, 20, 30, 40, 50, 60, 70, 80, 90, 100, 110, 120];
        let mut destination = [0_u8; 3];
        bin_into(
            &source,
            &mut destination,
            spec(2, 2, 1, 1, 2, 3, false, true),
        )
        .expect("bin");
        assert_eq!(destination, [55, 65, 75]);
    }

    #[test]
    fn invalid_input_is_rejected_before_destination_is_written() {
        let source = [0_u8; 3];
        let mut destination = [0x5a_u8; 4];
        assert!(
            bin_into(
                &source,
                &mut destination,
                spec(2, 2, 1, 1, 2, 1, false, true),
            )
            .is_err()
        );
        assert_eq!(destination, [0x5a; 4]);
    }

    #[test]
    fn truncated_destination_is_rejected_before_any_block_is_written() {
        let source = [1_u8, 2, 3, 4];
        let mut destination = [];
        assert!(
            bin_into(
                &source,
                &mut destination,
                spec(2, 2, 1, 1, 2, 1, false, true),
            )
            .is_err()
        );
    }

    #[test]
    fn frame_size_overflow_is_rejected() {
        assert!(frame_bytes(usize::MAX, 2, 2).is_err());
    }
}
