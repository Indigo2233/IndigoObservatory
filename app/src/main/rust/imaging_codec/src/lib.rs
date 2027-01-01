//! Rust pixel transforms for FITS, standard SER, and packed SER.

#![allow(unsafe_code)]

mod astap_input;
mod background;
mod bayer8;
mod binning;
mod daheng_frame;
mod display;
mod fits_integer;
mod fits_preview;
mod lp700;
mod mp4_yuv;
mod preview_histogram;
mod recording;
mod stack_display;

use jni::JNIEnv;
use jni::objects::{
    JByteArray, JByteBuffer, JClass, JDoubleArray, JFloatArray, JIntArray, JObject, JObjectArray,
    JString, ReleaseMode,
};
use jni::sys::{jboolean, jint, jlong, jsize};
use std::io::Write;
use std::panic::{AssertUnwindSafe, catch_unwind};

const PACKED_SER_CANCELLED: &str = "packed SER decode cancelled";

fn handle_pointer(handle: jlong) -> Option<usize> {
    let pointer = handle as usize;
    (pointer != 0).then_some(pointer)
}

fn ascii_bytes(text: &str) -> Vec<u8> {
    text.chars()
        .map(|character| {
            if character.is_ascii() {
                character as u8
            } else {
                b'?'
            }
        })
        .collect()
}

fn pack_bits(src: &[u8], pixel_count: usize, bits: usize) -> Result<Vec<u8>, String> {
    if !matches!(bits, 8 | 10 | 12 | 14 | 16) {
        return Err("unsupported packed SER bit depth".into());
    }
    let total_bits = pixel_count
        .checked_mul(bits)
        .ok_or_else(|| "packed SER size overflow".to_string())?;
    let output_len = total_bits.div_ceil(8);
    if bits == 8 {
        if src.len() < pixel_count {
            return Err("truncated 8-bit SER input".into());
        }
        return Ok(src[..pixel_count].to_vec());
    }
    if src.len() < pixel_count.saturating_mul(2) {
        return Err("truncated 16-bit SER input".into());
    }
    let mut output = vec![0_u8; output_len];
    let mask = (1_u32 << bits) - 1;
    let mut bit_position = 0_usize;
    for index in 0..pixel_count {
        let value = u16::from_le_bytes([src[index * 2], src[index * 2 + 1]]) as u32 & mask;
        let byte = bit_position / 8;
        let shift = bit_position % 8;
        let packed = (value as u64) << shift;
        for offset in 0..3 {
            let destination = byte + offset;
            if destination < output.len() {
                output[destination] |= ((packed >> (offset * 8)) & 0xff) as u8;
            }
        }
        bit_position += bits;
    }
    Ok(output)
}

fn unpack_bits_cancellable(
    src: &[u8],
    pixel_count: usize,
    bits: usize,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Vec<u8>, String> {
    if !matches!(bits, 8 | 10 | 12 | 14 | 16) {
        return Err("unsupported packed SER bit depth".into());
    }
    if cancelled() {
        return Err(PACKED_SER_CANCELLED.into());
    }
    if bits == 8 {
        if src.len() < pixel_count {
            return Err("truncated packed 8-bit SER frame".into());
        }
        return Ok(src[..pixel_count].to_vec());
    }
    if bits == 16 {
        let required = pixel_count
            .checked_mul(2)
            .ok_or_else(|| "SER output size overflow".to_string())?;
        if src.len() < required {
            return Err("truncated 16-bit SER frame".into());
        }
        return Ok(src[..required].to_vec());
    }
    let required_bits = pixel_count
        .checked_mul(bits)
        .ok_or_else(|| "packed SER size overflow".to_string())?;
    if src.len() < required_bits.div_ceil(8) {
        return Err("truncated packed SER frame".into());
    }
    let mut output = vec![0_u8; pixel_count * 2];
    let mask = (1_u32 << bits) - 1;
    let mut bit_position = 0_usize;
    for index in 0..pixel_count {
        if index.is_multiple_of(16_384) && index != 0 && cancelled() {
            return Err(PACKED_SER_CANCELLED.into());
        }
        let byte = bit_position / 8;
        let shift = bit_position % 8;
        let mut word = u32::from(src[byte]);
        if byte + 1 < src.len() {
            word |= u32::from(src[byte + 1]) << 8;
        }
        if byte + 2 < src.len() {
            word |= u32::from(src[byte + 2]) << 16;
        }
        let value = ((word >> shift) & mask) as u16;
        output[index * 2..index * 2 + 2].copy_from_slice(&value.to_le_bytes());
        bit_position += bits;
    }
    Ok(output)
}

fn decode_packed_region(
    src: &[u8],
    bit_offset: usize,
    count: usize,
    bits: usize,
) -> Result<Vec<u8>, String> {
    if !matches!(bits, 10 | 12 | 14) {
        return Err("packed SER region supports 10, 12, and 14 bits".into());
    }
    let needed_bits = bit_offset
        .checked_add(count.saturating_mul(bits))
        .ok_or_else(|| "packed SER region overflow".to_string())?;
    if src.len() < needed_bits.div_ceil(8) {
        return Err("truncated packed SER region".into());
    }
    let mut output = vec![0_u8; count.saturating_mul(2)];
    let mask = (1_u32 << bits) - 1;
    for index in 0..count {
        let bit = bit_offset + index * bits;
        let byte = bit / 8;
        let shift = bit % 8;
        let mut word = u32::from(src[byte]);
        if byte + 1 < src.len() {
            word |= u32::from(src[byte + 1]) << 8;
        }
        if byte + 2 < src.len() {
            word |= u32::from(src[byte + 2]) << 16;
        }
        let value = ((word >> shift) & mask) as u16;
        output[index * 2..index * 2 + 2].copy_from_slice(&value.to_le_bytes());
    }
    Ok(output)
}

const FITS_BLOCK_BYTES: usize = 2880;
const FITS_WRITE_CHUNK_PIXELS: usize = 524_288;

#[cfg(test)]
fn fits_write_bytes<W: std::io::Write>(
    writer: &mut W,
    header: &[u8],
    src: &[u8],
    pixel_count: usize,
    frame_bytes_per_pixel: usize,
    is_16_bit: bool,
    target_bits: usize,
) -> Result<u64, String> {
    if frame_bytes_per_pixel == 0 || frame_bytes_per_pixel > 2 {
        return Err("invalid FITS source bytes per pixel".into());
    }
    writer
        .write_all(header)
        .map_err(|error| format!("FITS header write failed: {error}"))?;
    let raw_size = pixel_count
        .checked_mul(if is_16_bit { 2 } else { 1 })
        .ok_or_else(|| "FITS frame byte size overflow".to_string())?;
    if is_16_bit {
        if frame_bytes_per_pixel >= 2 && raw_size > src.len() {
            return Err("Truncated FITS frame".into());
        }
        let shift = target_bits.saturating_sub(8);
        let mut out = vec![0_u8; FITS_WRITE_CHUNK_PIXELS.min(pixel_count).max(1) * 2];
        let mut offset = 0;
        while offset < pixel_count {
            let count = (pixel_count - offset).min(FITS_WRITE_CHUNK_PIXELS);
            let out_slice = &mut out[..count * 2];
            if frame_bytes_per_pixel == 2 {
                let src_slice = &src[offset * 2..(offset + count) * 2];
                for (pair, dst) in src_slice.chunks_exact(2).zip(out_slice.chunks_exact_mut(2)) {
                    dst[0] = pair[1] ^ 0x80;
                    dst[1] = pair[0];
                }
            } else {
                let available = src.len().saturating_sub(offset).min(count);
                for i in 0..available {
                    let unsigned = (src[offset + i] as u16) << shift;
                    let signed = unsigned.wrapping_sub(32768);
                    let bytes = signed.to_be_bytes();
                    out_slice[i * 2] = bytes[0];
                    out_slice[i * 2 + 1] = bytes[1];
                }
                for i in available..count {
                    out_slice[i * 2] = 0x80;
                    out_slice[i * 2 + 1] = 0x00;
                }
            }
            writer
                .write_all(out_slice)
                .map_err(|error| format!("FITS pixel write failed: {error}"))?;
            offset += count;
        }
    } else {
        let available = pixel_count.min(src.len());
        if available > 0 {
            writer
                .write_all(&src[..available])
                .map_err(|error| format!("FITS pixel write failed: {error}"))?;
        }
        let mut missing = pixel_count - available;
        if missing > 0 {
            let zeros = [0_u8; 65536];
            while missing > 0 {
                let count = missing.min(zeros.len());
                writer
                    .write_all(&zeros[..count])
                    .map_err(|error| format!("FITS zero-pad write failed: {error}"))?;
                missing -= count;
            }
        }
    }
    let padding = (FITS_BLOCK_BYTES - (raw_size % FITS_BLOCK_BYTES)) % FITS_BLOCK_BYTES;
    if padding > 0 {
        let pad = [0_u8; FITS_BLOCK_BYTES];
        writer
            .write_all(&pad[..padding])
            .map_err(|error| format!("FITS block padding write failed: {error}"))?;
    }
    writer
        .flush()
        .map_err(|error| format!("FITS flush failed: {error}"))?;
    Ok((header.len() + raw_size + padding) as u64)
}

fn fits_samples(
    src: &[u8],
    source_offset: usize,
    count: usize,
    frame_bytes_per_pixel: usize,
    target_bits: usize,
) -> Result<Vec<u8>, String> {
    if frame_bytes_per_pixel == 0 || frame_bytes_per_pixel > 2 {
        return Err("invalid FITS source bytes per pixel".into());
    }
    let shift = target_bits.saturating_sub(8);
    let mut output = vec![0_u8; count.saturating_mul(2)];
    for index in 0..count {
        let source = source_offset + index;
        let source_start = source.saturating_mul(frame_bytes_per_pixel);
        let unsigned = if frame_bytes_per_pixel == 1 {
            (src.get(source_start).copied().unwrap_or(0) as u16) << shift
        } else {
            let low = src.get(source_start).copied().unwrap_or(0) as u16;
            let high = src.get(source_start + 1).copied().unwrap_or(0) as u16;
            low | (high << 8)
        };
        let signed = unsigned.wrapping_sub(32768);
        output[index * 2..index * 2 + 2].copy_from_slice(&signed.to_be_bytes());
    }
    Ok(output)
}

fn fits_header(cards: &[String]) -> Vec<u8> {
    const CARD_LENGTH: usize = 80;
    const BLOCK_LENGTH: usize = 2880;
    let header_size = cards
        .len()
        .saturating_mul(CARD_LENGTH)
        .div_ceil(BLOCK_LENGTH)
        .saturating_mul(BLOCK_LENGTH);
    let mut header = vec![b' '; header_size];
    for (index, card) in cards.iter().enumerate() {
        let bytes = ascii_bytes(card);
        let length = bytes.len().min(CARD_LENGTH);
        let start = index * CARD_LENGTH;
        header[start..start + length].copy_from_slice(&bytes[..length]);
    }
    header
}

#[allow(clippy::too_many_arguments)]
fn ser_header(
    pser: bool,
    color_id: u32,
    width: u32,
    height: u32,
    bit_depth: u32,
    frame_count: u32,
    observer: &str,
    instrument: &str,
    telescope: &str,
    file_time: u64,
) -> Result<Vec<u8>, String> {
    if width == 0 || height == 0 || !(1..=16).contains(&bit_depth) {
        return Err("invalid SER header geometry".into());
    }
    let mut header = vec![0_u8; 178];
    let id: &[u8] = if pser {
        b"PSER-RECORDER\0"
    } else {
        b"LUCAM-RECORDER"
    };
    header[..id.len()].copy_from_slice(id);
    header[14..18].copy_from_slice(&0_u32.to_le_bytes());
    header[18..22].copy_from_slice(&color_id.to_le_bytes());
    // Existing SER software (Siril, SER Player and this app's COMPATIBILITY
    // reader) treats 0 as little-endian. The original SER specification defines
    // LittleEndian as a boolean where 1 means little-endian. Keep 0 here and
    // write little-endian samples to stay compatible with existing recordings.
    header[22..26].copy_from_slice(&0_u32.to_le_bytes());
    header[26..30].copy_from_slice(&width.to_le_bytes());
    header[30..34].copy_from_slice(&height.to_le_bytes());
    header[34..38].copy_from_slice(&bit_depth.to_le_bytes());
    header[38..42].copy_from_slice(&frame_count.to_le_bytes());
    let write_text = |destination: &mut [u8], text: &str| {
        let bytes = ascii_bytes(text);
        let length = bytes.len().min(destination.len());
        destination[..length].copy_from_slice(&bytes[..length]);
    };
    write_text(&mut header[42..82], observer);
    write_text(&mut header[82..122], instrument);
    write_text(&mut header[122..162], telescope);
    header[162..170].copy_from_slice(&file_time.to_le_bytes());
    header[170..178].copy_from_slice(&file_time.to_le_bytes());
    Ok(header)
}

fn parse_ser_header(bytes: &[u8], file_length: u64) -> Result<Vec<i64>, String> {
    if bytes.len() < 178 {
        return Err("Truncated SER header".into());
    }
    let id = std::str::from_utf8(&bytes[..14])
        .unwrap_or("")
        .trim_end_matches('\0');
    let pser = match id {
        "LUCAM-RECORDER" => false,
        "PSER-RECORDER" => true,
        _ => return Err("Invalid SER signature".into()),
    };
    let read_u32 = |offset: usize| {
        u32::from_le_bytes([
            bytes[offset],
            bytes[offset + 1],
            bytes[offset + 2],
            bytes[offset + 3],
        ])
    };
    let color_id = read_u32(18);
    let endian = read_u32(22);
    let width = read_u32(26);
    let height = read_u32(30);
    let depth = read_u32(34);
    let frames = read_u32(38);
    if endian > 1 {
        return Err("Invalid SER byte-order flag".into());
    }
    if width == 0 || height == 0 {
        return Err("Invalid SER dimensions".into());
    }
    if !(1..=16).contains(&depth) {
        return Err("Invalid SER sample depth".into());
    }
    if frames == 0 {
        return Err("SER contains no readable frames".into());
    }
    if pser && (color_id >= 100 || !matches!(depth, 8 | 10 | 12 | 14 | 16)) {
        return Err("Unsupported packed SER format".into());
    }
    let bytes_per_frame = if pser {
        u64::from(width)
            .checked_mul(u64::from(height))
            .and_then(|pixels| pixels.checked_mul(u64::from(depth)))
            .map(|bits| bits.div_ceil(8))
    } else {
        let sample_bytes = if depth > 8 { 2_u64 } else { 1 };
        let channels = if color_id >= 100 { 3_u64 } else { 1 };
        u64::from(width)
            .checked_mul(u64::from(height))
            .and_then(|pixels| pixels.checked_mul(sample_bytes))
            .and_then(|bytes| bytes.checked_mul(channels))
    }
    .ok_or_else(|| "SER frame size overflow".to_string())?;
    if bytes_per_frame == 0 || bytes_per_frame > i32::MAX as u64 {
        return Err("Frame allocation exceeds addressable memory".into());
    }
    let data_end = 178_u64
        .checked_add(
            bytes_per_frame
                .checked_mul(u64::from(frames))
                .ok_or_else(|| "SER data length overflow".to_string())?,
        )
        .ok_or_else(|| "SER data length overflow".to_string())?;
    if file_length < data_end {
        return Err(format!(
            "Truncated SER frames: need {data_end} bytes, found {file_length}"
        ));
    }
    let trailer_size = u64::from(frames) * 8;
    let trailing = file_length - data_end;
    if trailing != 0 && trailing < trailer_size {
        return Err("Truncated SER timestamp trailer".into());
    }
    let timestamp_offset = if trailing >= trailer_size {
        data_end as i64
    } else {
        -1
    };
    Ok(vec![
        if pser { 1 } else { 0 },
        i64::from(color_id),
        i64::from(endian),
        i64::from(width),
        i64::from(height),
        i64::from(depth),
        i64::from(frames),
        bytes_per_frame as i64,
        timestamp_offset,
    ])
}

fn read_bytes(env: &mut JNIEnv<'_>, array: &JByteArray<'_>) -> Result<Vec<u8>, String> {
    let length = env
        .get_array_length(array)
        .map_err(|error| error.to_string())?;
    let mut bytes = vec![0_u8; length.max(0) as usize];
    // SAFETY: `u8` and JNI `jbyte` have the same size and alignment. The buffer is initialized,
    // writable, and exposed only for this call while `bytes` remains exclusively borrowed.
    let signed =
        unsafe { std::slice::from_raw_parts_mut(bytes.as_mut_ptr().cast::<i8>(), bytes.len()) };
    env.get_byte_array_region(array, 0, signed)
        .map_err(|error| error.to_string())?;
    Ok(bytes)
}

fn return_bytes(env: &mut JNIEnv<'_>, result: Result<Vec<u8>, String>) -> jni::sys::jbyteArray {
    let values = match result {
        Ok(values) => values,
        Err(message) if message == PACKED_SER_CANCELLED => {
            let _ = env.throw_new(
                "java/util/concurrent/CancellationException",
                "Packed SER decode cancelled",
            );
            return std::ptr::null_mut();
        }
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message);
            return std::ptr::null_mut();
        }
    };
    match env.new_byte_array(values.len() as jsize) {
        Ok(array) => {
            // SAFETY: `u8` and JNI `jbyte` have the same size and alignment. The source is
            // initialized and read-only for the duration of the JNI copy.
            let signed =
                unsafe { std::slice::from_raw_parts(values.as_ptr().cast::<i8>(), values.len()) };
            if env.set_byte_array_region(&array, 0, signed).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn return_longs(env: &mut JNIEnv<'_>, result: Result<Vec<i64>, String>) -> jni::sys::jlongArray {
    let values = match result {
        Ok(values) => values,
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message);
            return std::ptr::null_mut();
        }
    };
    match env.new_long_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_long_array_region(&array, 0, &values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn return_ints(env: &mut JNIEnv<'_>, result: Result<Vec<i32>, String>) -> jni::sys::jintArray {
    let values = match result {
        Ok(values) => values,
        Err(message) => {
            throw_processing_error(env, &message);
            return std::ptr::null_mut();
        }
    };
    match env.new_int_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_int_array_region(&array, 0, &values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn return_floats(env: &mut JNIEnv<'_>, result: Result<Vec<f32>, String>) -> jni::sys::jfloatArray {
    let values = match result {
        Ok(values) => values,
        Err(message) => {
            throw_processing_error(env, &message);
            return std::ptr::null_mut();
        }
    };
    match env.new_float_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_float_array_region(&array, 0, &values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn throw_processing_error(env: &mut JNIEnv<'_>, message: &str) {
    let class = if message.ends_with("cancelled") {
        "java/util/concurrent/CancellationException"
    } else {
        "java/lang/IllegalArgumentException"
    };
    let _ = env.throw_new(class, message);
}

fn throw_astap_error(env: &mut JNIEnv<'_>, message: &str) {
    let class = if message.ends_with("cancelled") {
        "java/util/concurrent/CancellationException"
    } else {
        "java/io/IOException"
    };
    let _ = env.throw_new(class, message);
}

fn read_ints(env: &JNIEnv<'_>, values: &JIntArray<'_>) -> Result<Vec<i32>, String> {
    let length = env
        .get_array_length(values)
        .map_err(|error| error.to_string())?;
    let mut result = vec![0_i32; length.max(0) as usize];
    if !result.is_empty() {
        env.get_int_array_region(values, 0, &mut result)
            .map_err(|error| error.to_string())?;
    }
    Ok(result)
}

fn read_floats(env: &JNIEnv<'_>, values: &JFloatArray<'_>) -> Result<Vec<f32>, String> {
    if values.is_null() {
        return Ok(Vec::new());
    }
    let length = env
        .get_array_length(values)
        .map_err(|error| error.to_string())?;
    let mut result = vec![0.0_f32; length.max(0) as usize];
    if !result.is_empty() {
        env.get_float_array_region(values, 0, &mut result)
            .map_err(|error| error.to_string())?;
    }
    Ok(result)
}

fn read_doubles(env: &JNIEnv<'_>, values: &JDoubleArray<'_>) -> Result<Vec<f64>, String> {
    if values.is_null() {
        return Ok(Vec::new());
    }
    let length = env
        .get_array_length(values)
        .map_err(|error| error.to_string())?;
    let mut result = vec![0.0_f64; length.max(0) as usize];
    if !result.is_empty() {
        env.get_double_array_region(values, 0, &mut result)
            .map_err(|error| error.to_string())?;
    }
    Ok(result)
}

fn return_doubles(
    env: &mut JNIEnv<'_>,
    result: Result<Vec<f64>, String>,
) -> jni::sys::jdoubleArray {
    let values = match result {
        Ok(values) => values,
        Err(message) => {
            throw_processing_error(env, &message);
            return std::ptr::null_mut();
        }
    };
    match env.new_double_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_double_array_region(&array, 0, &values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

fn stack_parameters(values: &[f64], flags: &[i32]) -> Result<stack_display::Parameters, String> {
    if values.len() != 11 || flags.len() != 6 {
        return Err("Invalid stack processing parameters".into());
    }
    Ok(stack_display::Parameters {
        preset: u32::try_from(flags[0])
            .map_err(|_| "Invalid stack processing preset".to_string())?,
        black_point: values[0],
        white_point: values[1],
        midtone: values[2],
        curve: values[3],
        brightness: values[4],
        local_contrast: values[5],
        highlight_compression: values[6],
        sharpening: values[7],
        auto_white_balance: flags[2] != 0,
        red_balance: values[8],
        blue_balance: values[9],
        saturation: values[10],
        stretch_enabled: flags[3] != 0,
        white_balance_enabled: flags[4] != 0,
        saturation_enabled: flags[5] != 0,
        display_version: u32::try_from(flags[1])
            .map_err(|_| "Invalid stack display version".to_string())?,
    })
}

fn stack_background(
    coefficients: &[f64],
    anchors: &[f64],
    strength: f64,
) -> Result<stack_display::BackgroundCorrection, String> {
    if !coefficients.len().is_multiple_of(6) {
        return Err("Invalid background coefficient payload".into());
    }
    let mut values = Vec::with_capacity(coefficients.len() / 6);
    for coefficient in coefficients.chunks_exact(6) {
        values.push([
            coefficient[0],
            coefficient[1],
            coefficient[2],
            coefficient[3],
            coefficient[4],
            coefficient[5],
        ]);
    }
    Ok(stack_display::BackgroundCorrection {
        coefficients: values,
        anchors: anchors.to_vec(),
        strength,
    })
}

fn prepared_mut(handle: jlong) -> Option<&'static mut stack_display::Prepared> {
    if handle == 0 {
        return None;
    }
    // SAFETY: Kotlin serializes calls for one handle and only the owner releases it.
    unsafe { (handle as *mut stack_display::Prepared).as_mut() }
}

fn prepared_ref(handle: jlong) -> Option<&'static stack_display::Prepared> {
    if handle == 0 {
        return None;
    }
    // SAFETY: The pointer remains live for the synchronized JNI call.
    unsafe { (handle as *const stack_display::Prepared).as_ref() }
}

fn auto_stretch_mut(handle: jlong) -> Option<&'static mut stack_display::AutoStretch> {
    if handle == 0 {
        return None;
    }
    // SAFETY: Kotlin serializes calls for one handle and only the owner releases it.
    unsafe { (handle as *mut stack_display::AutoStretch).as_mut() }
}

fn auto_stretch_ref(handle: jlong) -> Option<&'static stack_display::AutoStretch> {
    if handle == 0 {
        return None;
    }
    // SAFETY: The pointer remains live for the synchronized JNI call.
    unsafe { (handle as *const stack_display::AutoStretch).as_ref() }
}

fn recipe_from_values(values: &[f32]) -> Result<Option<lp700::ArgbRecipe>, String> {
    if values.is_empty() {
        return Ok(None);
    }
    if values.len() != 8 {
        return Err("Invalid LP700 recipe".into());
    }
    Ok(Some(lp700::ArgbRecipe {
        gains: [values[0], values[1], values[2]],
        background: lp700::BackgroundBalance {
            gains: [values[3], values[4], values[5]],
            high: values[6] as i32,
            fade_end: values[7] as i32,
        },
    }))
}

fn recipe_values(recipe: lp700::ArgbRecipe) -> Vec<f32> {
    vec![
        recipe.gains[0],
        recipe.gains[1],
        recipe.gains[2],
        recipe.background.gains[0],
        recipe.background.gains[1],
        recipe.background.gains[2],
        recipe.background.high as f32,
        recipe.background.fade_end as f32,
    ]
}

fn java_cancel_check(
    native_env: *mut jni::sys::JNIEnv,
    object: jni::sys::jobject,
    method: jni::sys::jmethodID,
) -> bool {
    // SAFETY: the environment, object and method ID are copied from a live JNI call. The object
    // and method ID remain valid until the native function returns, and the callback signature is
    // the Kotlin `isCancelled(): Boolean` method decoded into `()Z`.
    unsafe {
        let call = (**native_env).CallBooleanMethodA;
        let exception_check = (**native_env).ExceptionCheck;
        match call {
            Some(call) => {
                let result = call(native_env, object, method, std::ptr::null());
                exception_check.is_none_or(|check| check(native_env) != 0) || result != 0
            }
            None => true,
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsHeader(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    cards: JObjectArray<'_>,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<u8>, String> {
        let count = env
            .get_array_length(&cards)
            .map_err(|error| error.to_string())?;
        let mut decoded = Vec::with_capacity(count.max(0) as usize);
        for index in 0..count {
            let object = env
                .get_object_array_element(&cards, index)
                .map_err(|error| error.to_string())?;
            let string = JString::from(object);
            let value: String = env
                .get_string(&string)
                .map_err(|error| error.to_string())?
                .into();
            decoded.push(value);
        }
        Ok(fits_header(&decoded))
    }))
    .unwrap_or_else(|_| Err("FITS header encoder panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsWriteFile(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    path: JString<'_>,
    header: JByteArray<'_>,
    source: JByteArray<'_>,
    pixel_count: jint,
    frame_bytes_per_pixel: jint,
    is_16_bit: jboolean,
    target_bits: jint,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<u64, String> {
        let path_str: String = env
            .get_string(&path)
            .map_err(|error| error.to_string())?
            .into();
        let header_bytes = env
            .convert_byte_array(&header)
            .map_err(|error| error.to_string())?;
        let pixel_count =
            usize::try_from(pixel_count).map_err(|_| "invalid FITS pixel count".to_string())?;
        let bytes_per_pixel = usize::try_from(frame_bytes_per_pixel)
            .map_err(|_| "invalid FITS source layout".to_string())?;
        let target_bits =
            usize::try_from(target_bits).map_err(|_| "invalid FITS target depth".to_string())?;
        let is_16 = is_16_bit != 0;
        let source_len = usize::try_from(
            env.get_array_length(&source)
                .map_err(|error| error.to_string())?,
        )
        .map_err(|_| "invalid FITS source length".to_string())?;
        let raw_size = pixel_count
            .checked_mul(if is_16 { 2 } else { 1 })
            .ok_or_else(|| "FITS frame byte size overflow".to_string())?;
        if is_16 && bytes_per_pixel >= 2 && raw_size > source_len {
            return Err("Truncated FITS frame".into());
        }
        let file = std::fs::File::create(&path_str)
            .map_err(|error| format!("Cannot create FITS file {path_str}: {error}"))?;
        let mut writer = std::io::BufWriter::with_capacity(1024 * 1024, file);
        writer
            .write_all(&header_bytes)
            .map_err(|error| format!("FITS header write failed: {error}"))?;
        let chunk_pixels = FITS_WRITE_CHUNK_PIXELS.min(pixel_count).max(1);
        let mut src_i8 = vec![0_i8; chunk_pixels * bytes_per_pixel];
        if is_16 {
            let shift = target_bits.saturating_sub(8);
            let mut out = vec![0_u8; chunk_pixels * 2];
            let mut offset = 0;
            while offset < pixel_count {
                let count = (pixel_count - offset).min(chunk_pixels);
                let byte_offset = offset * bytes_per_pixel;
                let req_bytes = count * bytes_per_pixel;
                let avail_bytes = source_len.saturating_sub(byte_offset).min(req_bytes);
                if avail_bytes > 0 {
                    env.get_byte_array_region(
                        &source,
                        byte_offset as jsize,
                        &mut src_i8[..avail_bytes],
                    )
                    .map_err(|error| error.to_string())?;
                }
                let out_slice = &mut out[..count * 2];
                if bytes_per_pixel == 2 {
                    for (pair, dst) in src_i8[..req_bytes]
                        .chunks_exact(2)
                        .zip(out_slice.chunks_exact_mut(2))
                    {
                        dst[0] = (pair[1] as u8) ^ 0x80;
                        dst[1] = pair[0] as u8;
                    }
                } else {
                    for (idx, &raw) in src_i8[..avail_bytes].iter().enumerate() {
                        let unsigned = (raw as u8 as u16) << shift;
                        let signed = unsigned.wrapping_sub(32768);
                        let bytes = signed.to_be_bytes();
                        out_slice[idx * 2] = bytes[0];
                        out_slice[idx * 2 + 1] = bytes[1];
                    }
                    for idx in avail_bytes..count {
                        out_slice[idx * 2] = 0x80;
                        out_slice[idx * 2 + 1] = 0x00;
                    }
                }
                writer
                    .write_all(out_slice)
                    .map_err(|error| format!("FITS pixel write failed: {error}"))?;
                offset += count;
            }
        } else {
            let mut out = vec![0_u8; chunk_pixels];
            let mut offset = 0;
            while offset < pixel_count {
                let count = (pixel_count - offset).min(chunk_pixels);
                let avail = source_len.saturating_sub(offset).min(count);
                if avail > 0 {
                    env.get_byte_array_region(&source, offset as jsize, &mut src_i8[..avail])
                        .map_err(|error| error.to_string())?;
                    for (src_b, dst_b) in src_i8[..avail].iter().zip(out[..avail].iter_mut()) {
                        *dst_b = *src_b as u8;
                    }
                }
                if avail < count {
                    out[avail..count].fill(0);
                }
                writer
                    .write_all(&out[..count])
                    .map_err(|error| format!("FITS pixel write failed: {error}"))?;
                offset += count;
            }
        }
        let padding = (FITS_BLOCK_BYTES - (raw_size % FITS_BLOCK_BYTES)) % FITS_BLOCK_BYTES;
        if padding > 0 {
            let pad = [0_u8; FITS_BLOCK_BYTES];
            writer
                .write_all(&pad[..padding])
                .map_err(|error| format!("FITS block padding write failed: {error}"))?;
        }
        writer
            .flush()
            .map_err(|error| format!("FITS flush failed: {error}"))?;
        Ok((header_bytes.len() + raw_size + padding) as u64)
    }))
    .unwrap_or_else(|_| Err("FITS file write panicked".into()));
    match result {
        Ok(written) => written as jlong,
        Err(message) => {
            let _ = env.throw_new("java/lang/IllegalStateException", message);
            -1
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_serHeader(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    pser: jboolean,
    color_id: jint,
    width: jint,
    height: jint,
    bit_depth: jint,
    frame_count: jint,
    observer: JString<'_>,
    instrument: JString<'_>,
    telescope: JString<'_>,
    file_time: jlong,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<u8>, String> {
        let observer: String = env
            .get_string(&observer)
            .map_err(|error| error.to_string())?
            .into();
        let instrument: String = env
            .get_string(&instrument)
            .map_err(|error| error.to_string())?
            .into();
        let telescope: String = env
            .get_string(&telescope)
            .map_err(|error| error.to_string())?
            .into();
        let color_id = u32::try_from(color_id).map_err(|_| "invalid SER color id".to_string())?;
        let width = u32::try_from(width).map_err(|_| "invalid SER width".to_string())?;
        let height = u32::try_from(height).map_err(|_| "invalid SER height".to_string())?;
        let depth = u32::try_from(bit_depth).map_err(|_| "invalid SER depth".to_string())?;
        let frames =
            u32::try_from(frame_count).map_err(|_| "invalid SER frame count".to_string())?;
        let file_time = u64::try_from(file_time).map_err(|_| "invalid SER time".to_string())?;
        ser_header(
            pser != 0,
            color_id,
            width,
            height,
            depth,
            frames,
            &observer,
            &instrument,
            &telescope,
            file_time,
        )
    }))
    .unwrap_or_else(|_| Err("SER header encoder panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_parseSerHeader(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    header: JByteArray<'_>,
    file_length: jlong,
) -> jni::sys::jlongArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<i64>, String> {
        let header = read_bytes(&mut env, &header)?;
        let file_length =
            u64::try_from(file_length).map_err(|_| "invalid SER file length".to_string())?;
        parse_ser_header(&header, file_length)
    }))
    .unwrap_or_else(|_| Err("SER header parser panicked".into()));
    return_longs(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_pserPack(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteArray<'_>,
    bits: jint,
    pixel_count: jint,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let source = read_bytes(&mut env, &source)?;
        let bits = usize::try_from(bits).map_err(|_| "invalid bit depth".to_string())?;
        let pixels = usize::try_from(pixel_count).map_err(|_| "invalid pixel count".to_string())?;
        pack_bits(&source, pixels, bits)
    }))
    .unwrap_or_else(|_| Err("packed SER encoder panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_pserUnpack(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteArray<'_>,
    bits: jint,
    pixel_count: jint,
    cancelled: JObject<'_>,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let source = read_bytes(&mut env, &source)?;
        let bits = usize::try_from(bits).map_err(|_| "invalid bit depth".to_string())?;
        let pixels = usize::try_from(pixel_count).map_err(|_| "invalid pixel count".to_string())?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = method.into_raw();
        // SAFETY: `CallBooleanMethodA` and `ExceptionCheck` are copied from the live JNI table.
        // The callback object and method ID remain valid for this invocation, and the method
        // signature `()Z` and null argument list match the JVM declaration.
        let call = unsafe { (**native_env).CallBooleanMethodA };
        let exception_check = unsafe { (**native_env).ExceptionCheck };
        let mut is_cancelled = || match call {
            Some(call) => unsafe {
                let result = call(native_env, cancelled_raw, method_raw, std::ptr::null());
                exception_check
                    .map(|check| check(native_env) != 0)
                    .unwrap_or(true)
                    || result != 0
            },
            None => true,
        };
        unpack_bits_cancellable(&source, pixels, bits, &mut is_cancelled)
    }))
    .unwrap_or_else(|_| Err("packed SER decoder panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_serUnpackRegion(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteArray<'_>,
    bit_offset: jint,
    count: jint,
    bits: jint,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let source = read_bytes(&mut env, &source)?;
        let bit_offset =
            usize::try_from(bit_offset).map_err(|_| "invalid packed bit offset".to_string())?;
        let count = usize::try_from(count).map_err(|_| "invalid pixel count".to_string())?;
        let bits = usize::try_from(bits).map_err(|_| "invalid bit depth".to_string())?;
        decode_packed_region(&source, bit_offset, count, bits)
    }))
    .unwrap_or_else(|_| Err("packed SER region decoder panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsSamples(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteArray<'_>,
    source_offset: jint,
    count: jint,
    frame_bytes_per_pixel: jint,
    target_bits: jint,
) -> jni::sys::jbyteArray {
    let result = catch_unwind(AssertUnwindSafe(|| {
        let source_offset =
            usize::try_from(source_offset).map_err(|_| "invalid FITS source offset".to_string())?;
        let count = usize::try_from(count).map_err(|_| "invalid FITS sample count".to_string())?;
        let bytes_per_pixel = usize::try_from(frame_bytes_per_pixel)
            .map_err(|_| "invalid FITS source layout".to_string())?;
        let target_bits =
            usize::try_from(target_bits).map_err(|_| "invalid FITS target depth".to_string())?;
        let byte_offset = source_offset
            .checked_mul(bytes_per_pixel)
            .ok_or_else(|| "FITS source offset overflow".to_string())?;
        let byte_count = count
            .checked_mul(bytes_per_pixel)
            .ok_or_else(|| "FITS source length overflow".to_string())?;
        if byte_count > jsize::MAX as usize {
            return Err("FITS chunk exceeds JNI limits".into());
        }
        let mut source_bytes = vec![0_i8; byte_count];
        if byte_count > 0 {
            env.get_byte_array_region(&source, byte_offset as jsize, &mut source_bytes)
                .map_err(|error| error.to_string())?;
        }
        let source_bytes: Vec<u8> = source_bytes.into_iter().map(|value| value as u8).collect();
        fits_samples(&source_bytes, 0, count, bytes_per_pixel, target_bits)
    }))
    .unwrap_or_else(|_| Err("FITS sample transform panicked".into()));
    return_bytes(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_bayerDemosaic8(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JIntArray<'_>,
    output: JIntArray<'_>,
    width: jint,
    height: jint,
    pattern: jint,
    directional_mode: jboolean,
) -> jboolean {
    if source.is_null() || output.is_null() {
        return jni::sys::JNI_FALSE;
    }
    if !matches!(env.is_same_object(&source, &output), Ok(false)) {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Bayer source and output must be distinct arrays",
        );
        return jni::sys::JNI_FALSE;
    }
    let width = usize::try_from(width).unwrap_or(0);
    let height = usize::try_from(height).unwrap_or(0);
    let pattern = usize::try_from(pattern).unwrap_or(usize::MAX);
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        // SAFETY: Both arrays are live and distinct. The source is read-only and the output uses
        // CopyBack, so no mutable and immutable views alias.
        let source_values = unsafe { env.get_array_elements(&source, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: The output is a live distinct primitive array and is released with CopyBack.
        let mut output_values = unsafe { env.get_array_elements(&output, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        bayer8::demosaic8(
            &source_values,
            &mut output_values,
            width,
            height,
            pattern,
            directional_mode != 0,
            || false,
        )
    }));
    match result {
        Ok(Ok(())) => jni::sys::JNI_TRUE,
        Ok(Err(message)) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message);
            jni::sys::JNI_FALSE
        }
        Err(_) => {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "Bayer demosaic panicked",
            );
            jni::sys::JNI_FALSE
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsWindow(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    values: JIntArray<'_>,
    low_fraction: jni::sys::jdouble,
    high_fraction: jni::sys::jdouble,
) -> jni::sys::jintArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<i32>, String> {
        let values = read_ints(&env, &values)?;
        let window = display::fits_window(&values, low_fraction, high_fraction)?;
        Ok(vec![window.black, window.white])
    }))
    .unwrap_or_else(|_| Err("FITS display window panicked".into()));
    return_ints(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_applyDisplayToneCurve(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    pixels: JIntArray<'_>,
    gamma: jni::sys::jfloat,
    cancelled: JObject<'_>,
) -> jboolean {
    if pixels.is_null() || cancelled.is_null() {
        return jni::sys::JNI_FALSE;
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The pixel array is live and is the only mutable native view of that array.
        let mut values = unsafe { env.get_array_elements(&pixels, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        display::apply_display_tone_curve(&mut values, gamma, &mut is_cancelled)
    }));
    match result {
        Ok(Ok(())) => jni::sys::JNI_TRUE,
        Ok(Err(message)) => {
            if !env.exception_check().unwrap_or(true) {
                throw_processing_error(&mut env, &message);
            }
            jni::sys::JNI_FALSE
        }
        Err(_) => {
            let _ = env.throw_new(
                "java/lang/IllegalArgumentException",
                "FITS display tone curve panicked",
            );
            jni::sys::JNI_FALSE
        }
    }
}

fn bayer_pattern_code(pattern: &str) -> Result<Option<usize>, String> {
    if pattern.is_empty() {
        return Ok(None);
    }
    match pattern {
        "RGGB" => Ok(Some(0)),
        "GRBG" => Ok(Some(1)),
        "GBRG" => Ok(Some(2)),
        "BGGR" => Ok(Some(3)),
        _ => Err(format!("Unsupported Bayer pattern: {pattern}")),
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsPreviewDecode(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteBuffer<'_>,
    source_width: jint,
    source_height: jint,
    bitpix: jint,
    channels: jint,
    bscale: jni::sys::jdouble,
    bzero: jni::sys::jdouble,
    bayer_pattern: JString<'_>,
    maximum_bayer_side: jint,
    cancelled: JObject<'_>,
) -> jni::sys::jintArray {
    if data.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "FITS preview input is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<i32>, String> {
        let source_width =
            usize::try_from(source_width).map_err(|_| "Invalid FITS width".to_string())?;
        let source_height =
            usize::try_from(source_height).map_err(|_| "Invalid FITS height".to_string())?;
        let channels =
            usize::try_from(channels).map_err(|_| "Invalid FITS channel count".to_string())?;
        let maximum_bayer_side = usize::try_from(maximum_bayer_side)
            .map_err(|_| "Invalid FITS preview limit".to_string())?;
        let pattern: String = env
            .get_string(&bayer_pattern)
            .map_err(|error| error.to_string())?
            .into();
        let pattern = bayer_pattern_code(pattern.trim())?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        let address = env
            .get_direct_buffer_address(&data)
            .map_err(|error| error.to_string())?;
        let capacity = env
            .get_direct_buffer_capacity(&data)
            .map_err(|error| error.to_string())?;
        if address.is_null() {
            return Err("FITS preview mapping is unavailable".into());
        }
        // SAFETY: The direct buffer remains reachable and unmodified for this JNI call. Its
        // capacity comes from the JVM and its address is the mapped data region start.
        let bytes = unsafe { std::slice::from_raw_parts(address, capacity) };
        let preview = fits_preview::decode(
            bytes,
            fits_preview::DecodeParameters {
                source_width,
                source_height,
                bitpix,
                channels,
                bscale,
                bzero,
                bayer_pattern: pattern,
                maximum_bayer_side,
            },
            &mut is_cancelled,
        )?;
        let width = i32::try_from(preview.width)
            .map_err(|_| "FITS preview width exceeds JNI limits".to_string())?;
        let height = i32::try_from(preview.height)
            .map_err(|_| "FITS preview height exceeds JNI limits".to_string())?;
        let gains = preview.lp700_gains.unwrap_or([0.0; 3]);
        let gain_count = if preview.lp700_gains.is_some() { 3 } else { 0 };
        let capacity = 6_usize
            .checked_add(preview.base_pixels.len())
            .ok_or_else(|| "FITS preview output size overflow".to_string())?;
        let mut encoded = Vec::with_capacity(capacity);
        encoded.extend_from_slice(&[
            width,
            height,
            gain_count,
            gains[0].to_bits() as i32,
            gains[1].to_bits() as i32,
            gains[2].to_bits() as i32,
        ]);
        encoded.extend_from_slice(&preview.base_pixels);
        Ok(encoded)
    }))
    .unwrap_or_else(|_| Err("FITS preview decoder panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_ints(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsPreviewRender(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    base_pixels: JIntArray<'_>,
    output: JIntArray<'_>,
    width: jint,
    height: jint,
    apply_lp700: jboolean,
    gains: JFloatArray<'_>,
    cancelled: JObject<'_>,
) -> jboolean {
    if base_pixels.is_null() || output.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "FITS preview source is unavailable",
        );
        return jni::sys::JNI_FALSE;
    }
    if !matches!(env.is_same_object(&base_pixels, &output), Ok(false)) {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "FITS preview source and output must be distinct arrays",
        );
        return jni::sys::JNI_FALSE;
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let width = usize::try_from(width).map_err(|_| "Invalid FITS preview width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid FITS preview height".to_string())?;
        let gains = read_floats(&env, &gains)?;
        let gains = if gains.len() == 3 {
            Some([gains[0], gains[1], gains[2]])
        } else if gains.is_empty() {
            None
        } else {
            return Err("Invalid LP700 gains".into());
        };
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: Source and output are live, distinct arrays. The source is read-only and the
        // output uses CopyBack.
        let base_values = unsafe { env.get_array_elements(&base_pixels, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: The output is a live distinct primitive array and is released with CopyBack.
        let mut output_values = unsafe { env.get_array_elements(&output, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        fits_preview::render_into(
            &base_values,
            &mut output_values,
            width,
            height,
            apply_lp700 != 0,
            gains,
            &mut is_cancelled,
        )
    }))
    .unwrap_or_else(|_| Err("FITS preview renderer panicked".into()));
    match result {
        Ok(()) => jni::sys::JNI_TRUE,
        Err(message) => {
            if !env.exception_check().unwrap_or(true) {
                throw_processing_error(&mut env, &message);
            }
            jni::sys::JNI_FALSE
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_lp700ApplyToArgb(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    pixels: JIntArray<'_>,
    gains: JFloatArray<'_>,
    recipe: JFloatArray<'_>,
    cancelled: JObject<'_>,
) -> jni::sys::jfloatArray {
    if pixels.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "LP700 pixel buffer is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let gains = read_floats(&env, &gains)?;
        let gains = if gains.len() == 3 {
            Some([gains[0], gains[1], gains[2]])
        } else if gains.is_empty() {
            None
        } else {
            return Err("Invalid LP700 gains".into());
        };
        let encoded_recipe = read_floats(&env, &recipe)?;
        let recipe = recipe_from_values(&encoded_recipe)?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The pixel array is live and is the only mutable native view of that array.
        let mut pixel_values = unsafe { env.get_array_elements(&pixels, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        let result = lp700::apply_to_argb(&mut pixel_values, gains, recipe, &mut is_cancelled)?;
        Ok(recipe_values(result))
    }))
    .unwrap_or_else(|_| Err("LP700 mapping panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_floats(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_lp700MapLinearRgb(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JFloatArray<'_>,
    width: jint,
    cancelled: JObject<'_>,
) -> jni::sys::jfloatArray {
    if source.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "LP700 linear source is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let source = read_floats(&env, &source)?;
        let width = usize::try_from(width).map_err(|_| "Invalid LP700 image width".to_string())?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        lp700::map_linear_rgb(&source, width, &mut is_cancelled)
    }))
    .unwrap_or_else(|_| Err("LP700 linear mapping panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_floats(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_lp700ApplyBackgroundWhiteBalance(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    pixels: JIntArray<'_>,
    background: JFloatArray<'_>,
    cancelled: JObject<'_>,
) -> jni::sys::jfloatArray {
    if pixels.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "LP700 background buffer is unavailable",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let background = read_floats(&env, &background)?;
        let background = if background.is_empty() {
            None
        } else if background.len() == 5 {
            Some(lp700::BackgroundBalance {
                gains: [background[0], background[1], background[2]],
                high: background[3] as i32,
                fade_end: background[4] as i32,
            })
        } else {
            return Err("Invalid LP700 background recipe".into());
        };
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The pixel array is live and is the only mutable native view of that array.
        let mut pixel_values = unsafe { env.get_array_elements(&pixels, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        let result = lp700::apply_background_white_balance(
            &mut pixel_values,
            background,
            &mut is_cancelled,
        )?;
        Ok(vec![
            result.gains[0],
            result.gains[1],
            result.gains[2],
            result.high as f32,
            result.fade_end as f32,
        ])
    }))
    .unwrap_or_else(|_| Err("LP700 background white balance panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_floats(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_astapGrayWritePixels(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_path: JString<'_>,
    target_path: JString<'_>,
    data_offset: jlong,
    width: jint,
    height: jint,
    bytes_per_pixel: jint,
    bzero: jni::sys::jdouble,
    pattern: jint,
    cancelled: JObject<'_>,
) {
    if source_path.is_null() || target_path.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "ASTAP grayscale input is unavailable",
        );
        return;
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let source_path: String = env
            .get_string(&source_path)
            .map_err(|error| error.to_string())?
            .into();
        let target_path: String = env
            .get_string(&target_path)
            .map_err(|error| error.to_string())?
            .into();
        let data_offset =
            u64::try_from(data_offset).map_err(|_| "Invalid FITS data offset".to_string())?;
        let width = usize::try_from(width).map_err(|_| "Invalid ASTAP image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid ASTAP image height".to_string())?;
        let bytes_per_pixel = usize::try_from(bytes_per_pixel)
            .map_err(|_| "Invalid ASTAP source layout".to_string())?;
        let pattern =
            usize::try_from(pattern).map_err(|_| "Invalid ASTAP Bayer phase".to_string())?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        let mut source = std::fs::File::open(source_path).map_err(|error| error.to_string())?;
        let mut output = std::fs::OpenOptions::new()
            .append(true)
            .open(target_path)
            .map_err(|error| error.to_string())?;
        astap_input::write_gray_pixels(
            &mut source,
            &mut output,
            data_offset,
            width,
            height,
            bytes_per_pixel,
            bzero,
            pattern,
            &mut is_cancelled,
        )
    }))
    .unwrap_or_else(|_| Err("ASTAP grayscale conversion panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return;
    }
    if let Err(message) = result {
        throw_astap_error(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_astapSum2WritePixels(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source_path: JString<'_>,
    target_path: JString<'_>,
    data_offset: jlong,
    width: jint,
    height: jint,
    source_bytes_per_pixel: jint,
    output_bitpix: jint,
    cancelled: JObject<'_>,
) {
    if source_path.is_null() || target_path.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "ASTAP sum2 input is unavailable",
        );
        return;
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let source_path: String = env
            .get_string(&source_path)
            .map_err(|error| error.to_string())?
            .into();
        let target_path: String = env
            .get_string(&target_path)
            .map_err(|error| error.to_string())?
            .into();
        let data_offset =
            u64::try_from(data_offset).map_err(|_| "Invalid FITS data offset".to_string())?;
        let width = usize::try_from(width).map_err(|_| "Invalid ASTAP image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid ASTAP image height".to_string())?;
        let source_bytes_per_pixel = usize::try_from(source_bytes_per_pixel)
            .map_err(|_| "Invalid ASTAP source layout".to_string())?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        let mut source = std::fs::File::open(source_path).map_err(|error| error.to_string())?;
        let mut output = std::fs::OpenOptions::new()
            .append(true)
            .open(target_path)
            .map_err(|error| error.to_string())?;
        astap_input::write_sum2_pixels(
            &mut source,
            &mut output,
            data_offset,
            width,
            height,
            source_bytes_per_pixel,
            output_bitpix,
            &mut is_cancelled,
        )
    }))
    .unwrap_or_else(|_| Err("ASTAP sum2 conversion panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return;
    }
    if let Err(message) = result {
        throw_astap_error(&mut env, &message);
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackProcessFull(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JFloatArray<'_>,
    output: JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    parameters: JDoubleArray<'_>,
    flags: JIntArray<'_>,
    background_coefficients: JDoubleArray<'_>,
    background_anchors: JDoubleArray<'_>,
    background_strength: jni::sys::jdouble,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    if source.is_null() || output.is_null() || cancelled.is_null() {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Stack source or output is unavailable",
        );
        return std::ptr::null_mut();
    }
    if !matches!(env.is_same_object(&source, &output), Ok(false)) {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Stack source and output must be distinct arrays",
        );
        return std::ptr::null_mut();
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let width = usize::try_from(width).map_err(|_| "Invalid stack image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid stack image height".to_string())?;
        let channels =
            usize::try_from(channels).map_err(|_| "Invalid stack channel count".to_string())?;
        let values = read_doubles(&env, &parameters)?;
        let flags = read_ints(&env, &flags)?;
        if values.len() != 11 || flags.len() != 6 {
            return Err("Invalid stack processing parameters".into());
        }
        let parameters = stack_display::Parameters {
            preset: u32::try_from(flags[0])
                .map_err(|_| "Invalid stack processing preset".to_string())?,
            black_point: values[0],
            white_point: values[1],
            midtone: values[2],
            curve: values[3],
            brightness: values[4],
            local_contrast: values[5],
            highlight_compression: values[6],
            sharpening: values[7],
            auto_white_balance: flags[2] != 0,
            red_balance: values[8],
            blue_balance: values[9],
            saturation: values[10],
            stretch_enabled: flags[3] != 0,
            white_balance_enabled: flags[4] != 0,
            saturation_enabled: flags[5] != 0,
            display_version: u32::try_from(flags[1])
                .map_err(|_| "Invalid stack display version".to_string())?,
        };
        let coefficient_values = read_doubles(&env, &background_coefficients)?;
        let anchors = read_doubles(&env, &background_anchors)?;
        if !coefficient_values.len().is_multiple_of(6) {
            return Err("Invalid background coefficient payload".into());
        }
        let mut coefficients = Vec::with_capacity(coefficient_values.len() / 6);
        for values in coefficient_values.chunks_exact(6) {
            coefficients.push([
                values[0], values[1], values[2], values[3], values[4], values[5],
            ]);
        }
        let background = stack_display::BackgroundCorrection {
            coefficients,
            anchors,
            strength: background_strength,
        };
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: Source and output are live, distinct arrays. The source is read-only and the
        // output uses CopyBack.
        let source_values = unsafe { env.get_array_elements(&source, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: The output is a live distinct primitive array and is released with CopyBack.
        let mut output_values = unsafe { env.get_array_elements(&output, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        let gains = stack_display::process(
            &source_values,
            &mut output_values,
            width,
            height,
            channels,
            parameters,
            &background,
            &mut is_cancelled,
        )?;
        Ok(gains.to_vec())
    }))
    .unwrap_or_else(|_| Err("Stack processing panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_backgroundEstimate(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    parameters: JDoubleArray<'_>,
    masks: JDoubleArray<'_>,
    points: JDoubleArray<'_>,
    stars: JDoubleArray<'_>,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        if source.is_null() || cancelled.is_null() {
            return Err("Background source or cancellation callback is unavailable".into());
        }
        let width =
            usize::try_from(width).map_err(|_| "Invalid background image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid background image height".to_string())?;
        let channels = usize::try_from(channels)
            .map_err(|_| "Invalid background channel count".to_string())?;
        let expected = width
            .checked_mul(height)
            .and_then(|value| value.checked_mul(channels))
            .ok_or_else(|| "Background image is too large".to_string())?;
        let available = env
            .get_array_length(&source)
            .map_err(|error| error.to_string())?
            .max(0) as usize;
        if available < expected {
            return Err("Background source array is too short".into());
        }
        let parameter_values = read_doubles(&env, &parameters)?;
        if parameter_values.len() != 5 {
            return Err("Invalid background parameter payload".into());
        }
        let masks = read_doubles(&env, &masks)?;
        let points = read_doubles(&env, &points)?;
        let stars = read_doubles(&env, &stars)?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The source array is live for this call and only read.
        let source_values = unsafe { env.get_array_elements(&source, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        let parameters = background::Parameters {
            enabled: parameter_values[3] != 0.0,
            strength: parameter_values[0],
            grid_size: parameter_values[1] as i32,
            manual: parameter_values[4] != 0.0,
            sample_radius: parameter_values[2],
        };
        let estimate = background::estimate(
            &source_values[..expected],
            width,
            height,
            channels,
            parameters,
            &masks,
            &points,
            &stars,
            &mut is_cancelled,
        )?;
        Ok(background::encode(&estimate))
    }))
    .unwrap_or_else(|_| Err("Background estimate panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_backgroundEstimateDirect(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JByteBuffer<'_>,
    width: jint,
    height: jint,
    channels: jint,
    parameters: JDoubleArray<'_>,
    masks: JDoubleArray<'_>,
    points: JDoubleArray<'_>,
    stars: JDoubleArray<'_>,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        if source.is_null() || cancelled.is_null() {
            return Err("Background source or cancellation callback is unavailable".into());
        }
        let width =
            usize::try_from(width).map_err(|_| "Invalid background image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid background image height".to_string())?;
        let channels = usize::try_from(channels)
            .map_err(|_| "Invalid background channel count".to_string())?;
        let expected = width
            .checked_mul(height)
            .and_then(|value| value.checked_mul(channels))
            .ok_or_else(|| "Background image is too large".to_string())?;
        let required_bytes = expected
            .checked_mul(std::mem::size_of::<f32>())
            .ok_or_else(|| "Background image byte size overflow".to_string())?;
        let capacity = env
            .get_direct_buffer_capacity(&source)
            .map_err(|error| error.to_string())?;
        if capacity < required_bytes {
            return Err("Background direct buffer is too short".into());
        }
        let address = env
            .get_direct_buffer_address(&source)
            .map_err(|error| error.to_string())?;
        if address.is_null() || !(address as usize).is_multiple_of(std::mem::align_of::<f32>()) {
            return Err("Background direct-buffer address is invalid".into());
        }
        let parameter_values = read_doubles(&env, &parameters)?;
        if parameter_values.len() != 5 {
            return Err("Invalid background parameter payload".into());
        }
        let masks = read_doubles(&env, &masks)?;
        let points = read_doubles(&env, &points)?;
        let stars = read_doubles(&env, &stars)?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The direct buffer is live for this call, is naturally aligned for f32,
        // and has at least `required_bytes` accessible bytes.
        let source_values = unsafe { std::slice::from_raw_parts(address as *const f32, expected) };
        let parameters = background::Parameters {
            enabled: parameter_values[3] != 0.0,
            strength: parameter_values[0],
            grid_size: parameter_values[1] as i32,
            manual: parameter_values[4] != 0.0,
            sample_radius: parameter_values[2],
        };
        let estimate = background::estimate(
            source_values,
            width,
            height,
            channels,
            parameters,
            &masks,
            &points,
            &stars,
            &mut is_cancelled,
        )?;
        Ok(background::encode(&estimate))
    }))
    .unwrap_or_else(|_| Err("Background estimate panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_backgroundApply(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    source: JFloatArray<'_>,
    output: JFloatArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    coefficients: JDoubleArray<'_>,
    anchors: JDoubleArray<'_>,
    strength: jni::sys::jdouble,
    cancelled: JObject<'_>,
) -> jboolean {
    if source.is_null() || output.is_null() || cancelled.is_null() {
        return 0;
    }
    if !matches!(env.is_same_object(&source, &output), Ok(false)) {
        let _ = env.throw_new(
            "java/lang/IllegalArgumentException",
            "Background source and output must be distinct arrays",
        );
        return 0;
    }
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let width =
            usize::try_from(width).map_err(|_| "Invalid background image width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "Invalid background image height".to_string())?;
        let channels = usize::try_from(channels)
            .map_err(|_| "Invalid background channel count".to_string())?;
        let expected = width
            .checked_mul(height)
            .and_then(|value| value.checked_mul(channels))
            .ok_or_else(|| "Background image is too large".to_string())?;
        let source_length = env
            .get_array_length(&source)
            .map_err(|error| error.to_string())?
            .max(0) as usize;
        let output_length = env
            .get_array_length(&output)
            .map_err(|error| error.to_string())?
            .max(0) as usize;
        if source_length < expected || output_length < expected {
            return Err("Background buffers are too short".into());
        }
        let coefficients = background::decode_coefficients(&read_doubles(&env, &coefficients)?)?;
        let anchors = read_doubles(&env, &anchors)?;
        let cancel_class = env
            .get_object_class(&cancelled)
            .map_err(|error| error.to_string())?;
        let cancel_method = env
            .get_method_id(&cancel_class, "isCancelled", "()Z")
            .map_err(|error| error.to_string())?;
        let native_env = env.get_native_interface();
        let cancelled_raw = cancelled.as_raw();
        let method_raw = cancel_method.into_raw();
        let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
        // SAFETY: The arrays are live, distinct and capacity-checked; the source is read-only.
        let source_values = unsafe { env.get_array_elements(&source, ReleaseMode::NoCopyBack) }
            .map_err(|error| error.to_string())?;
        // SAFETY: The output is released with CopyBack after complete native work.
        let mut output_values = unsafe { env.get_array_elements(&output, ReleaseMode::CopyBack) }
            .map_err(|error| error.to_string())?;
        background::apply(
            &source_values[..expected],
            &mut output_values[..expected],
            width,
            height,
            channels,
            &coefficients,
            &anchors,
            strength,
            &mut is_cancelled,
        )
    }))
    .unwrap_or_else(|_| Err("Background correction panicked".into()));
    if env.exception_check().unwrap_or(true) {
        return 0;
    }
    match result {
        Ok(()) => 1,
        Err(message) => {
            throw_processing_error(&mut env, &message);
            0
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPrepareCreate(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    width: jint,
    height: jint,
    channels: jint,
    parameters: JDoubleArray<'_>,
    flags: JIntArray<'_>,
    background_coefficients: JDoubleArray<'_>,
    background_anchors: JDoubleArray<'_>,
    background_strength: jni::sys::jdouble,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(
        || -> Result<stack_display::Prepared, String> {
            let width =
                usize::try_from(width).map_err(|_| "Invalid stack image width".to_string())?;
            let height =
                usize::try_from(height).map_err(|_| "Invalid stack image height".to_string())?;
            let channels =
                usize::try_from(channels).map_err(|_| "Invalid stack channel count".to_string())?;
            let parameters =
                stack_parameters(&read_doubles(&env, &parameters)?, &read_ints(&env, &flags)?)?;
            let background = stack_background(
                &read_doubles(&env, &background_coefficients)?,
                &read_doubles(&env, &background_anchors)?,
                background_strength,
            )?;
            stack_display::Prepared::new(width, height, channels, parameters, background)
        },
    ))
    .unwrap_or_else(|_| Err("Prepared stack creation panicked".into()));
    match result {
        Ok(prepared) => Box::into_raw(Box::new(prepared)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPrepareCollectRows(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    rows: JFloatArray<'_>,
    first_row: jint,
    row_count: jint,
    cancelled: JObject<'_>,
) -> jboolean {
    prepared_row_call(
        &mut env, handle, rows, first_row, row_count, cancelled, false,
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPrepareLuminanceRows(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    rows: JFloatArray<'_>,
    first_row: jint,
    row_count: jint,
    cancelled: JObject<'_>,
) -> jboolean {
    prepared_row_call(
        &mut env, handle, rows, first_row, row_count, cancelled, true,
    )
}

fn prepared_row_call(
    env: &mut JNIEnv<'_>,
    handle: jlong,
    rows: JFloatArray<'_>,
    first_row: jint,
    row_count: jint,
    cancelled: JObject<'_>,
    luminance: bool,
) -> jboolean {
    if rows.is_null() || cancelled.is_null() {
        return 0;
    }
    let Ok(first_row) = usize::try_from(first_row) else {
        return 0;
    };
    let Ok(row_count) = usize::try_from(row_count) else {
        return 0;
    };
    let Some(prepared) = prepared_ref(handle) else {
        return 0;
    };
    let expected = match prepared
        .width()
        .checked_mul(prepared.channels())
        .and_then(|row| row.checked_mul(row_count))
    {
        Some(value) => value,
        None => return 0,
    };
    let available = match env.get_array_length(&rows) {
        Ok(value) => value.max(0) as usize,
        Err(_) => return 0,
    };
    if available < expected {
        return 0;
    }
    let values = match unsafe { env.get_array_elements(&rows, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return 0,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return 0,
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return 0,
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
    let result = prepared_mut(handle).map(|prepared| {
        if luminance {
            prepared.prepare_luminance_rows(
                &values[..expected],
                first_row,
                row_count,
                &mut is_cancelled,
            )
        } else {
            prepared.collect_rows(&values[..expected], first_row, row_count, &mut is_cancelled)
        }
    });
    match result {
        Some(Ok(())) => 1,
        Some(Err(error)) => {
            throw_processing_error(env, &error.to_string());
            0
        }
        None => {
            throw_processing_error(env, "Prepared stack handle is closed");
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPrepareFinishStatistics(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cancelled: JObject<'_>,
) -> jni::sys::jdoubleArray {
    if cancelled.is_null() {
        return std::ptr::null_mut();
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return std::ptr::null_mut(),
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return std::ptr::null_mut(),
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
    let result = prepared_mut(handle)
        .ok_or_else(|| "Prepared stack handle is closed".to_string())
        .and_then(|prepared| prepared.finish_statistics(&mut is_cancelled))
        .map(|gains| gains.to_vec());
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPrepareFinishFilters(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    cancelled: JObject<'_>,
) -> jboolean {
    if cancelled.is_null() {
        return 0;
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return 0,
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return 0,
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
    match prepared_mut(handle).map(|prepared| prepared.finish_filters(&mut is_cancelled)) {
        Some(Ok(())) => 1,
        Some(Err(error)) => {
            throw_processing_error(&mut env, &error.to_string());
            0
        }
        None => {
            throw_processing_error(&mut env, "Prepared stack handle is closed");
            0
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPreparedWriteRow(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    source_row: JFloatArray<'_>,
    y: jint,
    x_step: jint,
    preview: jboolean,
    output: JFloatArray<'_>,
    cancelled: JObject<'_>,
) -> jboolean {
    if source_row.is_null() || output.is_null() || cancelled.is_null() {
        return 0;
    }
    if !matches!(env.is_same_object(&source_row, &output), Ok(false)) {
        return 0;
    }
    let Ok(y) = usize::try_from(y) else {
        return 0;
    };
    let Ok(x_step) = usize::try_from(x_step) else {
        return 0;
    };
    let Some(prepared) = prepared_ref(handle) else {
        return 0;
    };
    let source_length = prepared.width() * prepared.channels();
    let output_length = prepared.width().div_ceil(x_step) * prepared.channels();
    let source_available = match env.get_array_length(&source_row) {
        Ok(value) => value.max(0) as usize,
        Err(_) => return 0,
    };
    let output_available = match env.get_array_length(&output) {
        Ok(value) => value.max(0) as usize,
        Err(_) => return 0,
    };
    if source_available < source_length || output_available < output_length {
        return 0;
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return 0,
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return 0,
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
    let source = match unsafe { env.get_array_elements(&source_row, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return 0,
    };
    let mut destination = match unsafe { env.get_array_elements(&output, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return 0,
    };
    match prepared_mut(handle).map(|prepared| {
        prepared.write_row(
            &source[..source_length],
            y,
            x_step,
            preview != 0,
            &mut destination[..output_length],
            &mut is_cancelled,
        )
    }) {
        Some(Ok(())) => 1,
        Some(Err(error)) => {
            throw_processing_error(&mut env, &error.to_string());
            0
        }
        None => {
            throw_processing_error(&mut env, "Prepared stack handle is closed");
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPreparedMetadata(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jni::sys::jlongArray {
    let Some(prepared) = prepared_ref(handle) else {
        return std::ptr::null_mut();
    };
    let values = [
        prepared.working_plane_count() as jlong,
        if prepared.noise_estimated() { 1 } else { 0 },
        if prepared.preview_tone_lut_allocated() {
            1
        } else {
            0
        },
        prepared.multiscale_grid_size().min(jlong::MAX as usize) as jlong,
        prepared.retained_bytes().min(jlong::MAX as usize) as jlong,
    ];
    match env.new_long_array(values.len() as jsize) {
        Ok(array) => {
            if env.set_long_array_region(&array, 0, &values).is_err() {
                std::ptr::null_mut()
            } else {
                array.into_raw()
            }
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackPreparedRelease(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if let Some(pointer) = handle_pointer(handle) {
        // SAFETY: The handle came from `Box::into_raw` and is consumed once.
        unsafe {
            drop(Box::from_raw(pointer as *mut stack_display::Prepared));
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackAutoStretchCreate(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    width: jint,
    height: jint,
    channels: jint,
    parameters: JDoubleArray<'_>,
    flags: JIntArray<'_>,
    background_coefficients: JDoubleArray<'_>,
    background_anchors: JDoubleArray<'_>,
    background_strength: jni::sys::jdouble,
) -> jlong {
    let result = catch_unwind(AssertUnwindSafe(
        || -> Result<stack_display::AutoStretch, String> {
            let width =
                usize::try_from(width).map_err(|_| "Invalid auto-stretch width".to_string())?;
            let height =
                usize::try_from(height).map_err(|_| "Invalid auto-stretch height".to_string())?;
            let channels = usize::try_from(channels)
                .map_err(|_| "Invalid auto-stretch channel count".to_string())?;
            let parameters =
                stack_parameters(&read_doubles(&env, &parameters)?, &read_ints(&env, &flags)?)?;
            let background = stack_background(
                &read_doubles(&env, &background_coefficients)?,
                &read_doubles(&env, &background_anchors)?,
                background_strength,
            )?;
            stack_display::AutoStretch::new(width, height, channels, parameters, background)
        },
    ))
    .unwrap_or_else(|_| Err("Auto-stretch creation panicked".into()));
    match result {
        Ok(auto_stretch) => Box::into_raw(Box::new(auto_stretch)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackAutoStretchCollectRows(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    rows: JFloatArray<'_>,
    first_row: jint,
    row_count: jint,
    cancelled: JObject<'_>,
) -> jboolean {
    if rows.is_null() || cancelled.is_null() {
        return 0;
    }
    let Ok(first_row) = usize::try_from(first_row) else {
        return 0;
    };
    let Ok(row_count) = usize::try_from(row_count) else {
        return 0;
    };
    let Some(auto_stretch) = auto_stretch_ref(handle) else {
        return 0;
    };
    let expected = match auto_stretch
        .width()
        .checked_mul(auto_stretch.channels())
        .and_then(|row| row.checked_mul(row_count))
    {
        Some(value) => value,
        None => return 0,
    };
    let available = match env.get_array_length(&rows) {
        Ok(value) => value.max(0) as usize,
        Err(_) => return 0,
    };
    if available < expected {
        return 0;
    }
    let values = match unsafe { env.get_array_elements(&rows, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return 0,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return 0,
    };
    let cancel_method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return 0,
    };
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = cancel_method.into_raw();
    let mut is_cancelled = || java_cancel_check(native_env, cancelled_raw, method_raw);
    match auto_stretch_mut(handle).map(|auto_stretch| {
        auto_stretch.collect_rows(&values[..expected], first_row, row_count, &mut is_cancelled)
    }) {
        Some(Ok(())) => 1,
        Some(Err(error)) => {
            throw_processing_error(&mut env, &error.to_string());
            0
        }
        None => {
            throw_processing_error(&mut env, "Auto-stretch handle is closed");
            0
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackAutoStretchFinishStats(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) -> jni::sys::jdoubleArray {
    let result = auto_stretch_mut(handle)
        .ok_or_else(|| "Auto-stretch handle is closed".to_string())
        .map(|auto_stretch| auto_stretch.finish_stats().to_vec());
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackAutoStretchEstimate(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
    raw_samples: JFloatArray<'_>,
    indices: JIntArray<'_>,
    coverage: JIntArray<'_>,
) -> jni::sys::jdoubleArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f64>, String> {
        let samples = read_floats(&env, &raw_samples)?;
        let indices = read_ints(&env, &indices)?;
        let coverage = read_ints(&env, &coverage)?;
        let auto_stretch =
            auto_stretch_ref(handle).ok_or_else(|| "Auto-stretch handle is closed".to_string())?;
        Ok(auto_stretch
            .estimate_from_samples(&samples, &indices, &coverage)?
            .unwrap_or_default())
    }))
    .unwrap_or_else(|_| Err("Auto-stretch estimate panicked".into()));
    return_doubles(&mut env, result)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_stackAutoStretchRelease(
    _env: JNIEnv<'_>,
    _class: JClass<'_>,
    handle: jlong,
) {
    if let Some(pointer) = handle_pointer(handle) {
        // SAFETY: The handle came from `Box::into_raw` and is consumed once.
        unsafe {
            drop(Box::from_raw(pointer as *mut stack_display::AutoStretch));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn packed_round_trip_at_every_supported_depth() {
        for bits in [10_usize, 12, 14] {
            let values: Vec<u16> = (0..37).map(|value| value * 7).collect();
            let source: Vec<u8> = values
                .iter()
                .flat_map(|value| value.to_le_bytes())
                .collect();
            let packed = pack_bits(&source, values.len(), bits).expect("pack");
            let unpacked =
                unpack_bits_cancellable(&packed, values.len(), bits, || false).expect("unpack");
            assert_eq!(unpacked, source);
        }
    }

    #[test]
    fn packed_decode_observes_cancellation_after_partial_work() {
        let source = vec![0_u8; 60_000];
        let mut checks = 0;
        let error = unpack_bits_cancellable(&source, 40_000, 12, || {
            checks += 1;
            checks == 2
        })
        .expect_err("cancelled");
        assert_eq!(error, PACKED_SER_CANCELLED);
        assert_eq!(checks, 2);
    }

    #[test]
    fn region_decoder_handles_non_byte_alignment() {
        let values: Vec<u16> = (0..64).map(|value| value * 13).collect();
        let source: Vec<u8> = values
            .iter()
            .flat_map(|value| value.to_le_bytes())
            .collect();
        let packed = pack_bits(&source, values.len(), 12).expect("pack");
        let decoded = decode_packed_region(&packed, 12, 31, 12).expect("region");
        assert_eq!(decoded, source[2..64]);
    }

    #[test]
    fn fits_16_bit_samples_are_signed_big_endian() {
        let source = [0_u8, 0, 0xff, 0xff];
        assert_eq!(
            fits_samples(&source, 0, 2, 2, 16).expect("fits"),
            vec![0x80, 0, 0x7f, 0xff]
        );
    }

    #[test]
    fn fits_header_uses_80_byte_cards_and_2880_byte_blocks() {
        let header = fits_header(&["SIMPLE  =                    T".into(), "END".into()]);
        assert_eq!(header.len(), 2880);
        assert_eq!(&header[..21], b"SIMPLE  =            ");
        assert_eq!(&header[80..83], b"END");
        assert!(header[83..].iter().all(|byte| *byte == b' '));
    }

    #[test]
    fn text_headers_preserve_the_us_ascii_contract() {
        let fits = fits_header(&["OBJECT  = '星' ".into()]);
        assert!(fits.iter().all(u8::is_ascii));
        assert!(fits.windows(3).any(|window| window == b"'?'"));

        let ser = ser_header(false, 0, 2, 2, 8, 1, "观测者", "相机", "滤镜", 42).expect("header");
        assert!(ser.iter().all(u8::is_ascii));
        assert_eq!(&ser[42..45], b"???".as_slice());
        assert_eq!(&ser[82..84], b"??".as_slice());
        assert_eq!(&ser[122..124], b"??".as_slice());
    }

    #[test]
    fn fits_write_bytes_matches_fits_samples_and_2880_padding() {
        let header = fits_header(&["SIMPLE  =                    T".into(), "END".into()]);
        let source = [0x00_u8, 0x00, 0xff, 0xff, 0x34, 0x12];
        let mut out = Vec::new();
        let written = fits_write_bytes(&mut out, &header, &source, 3, 2, true, 16).expect("write");
        assert_eq!(written as usize, out.len());
        assert_eq!(out.len(), 2880 * 2);
        let expected_samples = fits_samples(&source, 0, 3, 2, 16).expect("samples");
        assert_eq!(&out[2880..2886], expected_samples.as_slice());
        assert!(out[2886..].iter().all(|&b| b == 0));

        let mut out8 = Vec::new();
        let written8 =
            fits_write_bytes(&mut out8, &header, &[10_u8, 20, 30], 5, 1, false, 8).expect("write8");
        assert_eq!(written8 as usize, out8.len());
        assert_eq!(out8.len(), 2880 * 2);
        assert_eq!(&out8[2880..2885], &[10, 20, 30, 0, 0]);
    }

    #[test]
    fn ser_header_round_trips_numeric_fields() {
        let header = ser_header(
            true, 8, 1920, 1080, 12, 37, "observer", "camera", "filter", 42,
        )
        .expect("header");
        let parsed = parse_ser_header(&header, 178 + 37 * ((1920_u64 * 1080 * 12).div_ceil(8)))
            .expect("parse");
        assert_eq!(parsed[0], 1);
        assert_eq!(parsed[1], 8);
        assert_eq!(parsed[3], 1920);
        assert_eq!(parsed[4], 1080);
        assert_eq!(parsed[5], 12);
        assert_eq!(parsed[6], 37);
        assert_eq!(parsed[8], -1);
    }

    #[test]
    fn ser_header_uses_compatible_little_endian_flag() {
        for pser in [false, true] {
            let header = ser_header(pser, 0, 2, 2, 16, 1, "", "", "", 42).expect("header");
            assert_eq!(&header[22..26], &[0, 0, 0, 0]);
            let parsed = parse_ser_header(&header, 178 + 8).expect("parse");
            assert_eq!(parsed[2], 0);
        }
    }

    #[test]
    fn packed_rgb_ser_is_rejected_before_its_frame_layout_is_misread() {
        for color_id in [100, 101] {
            let header = ser_header(true, color_id, 2, 2, 12, 1, "", "", "", 42).expect("header");
            assert_eq!(
                parse_ser_header(&header, u64::MAX).expect_err("packed RGB"),
                "Unsupported packed SER format"
            );
        }
    }
}
