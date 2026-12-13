//! Rust pixel transforms for FITS, standard SER, and packed SER.

#![allow(unsafe_code)]

mod binning;
mod mp4_yuv;
mod preview_histogram;
mod recording;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jint, jlong, jsize};
use std::panic::{AssertUnwindSafe, catch_unwind};

const PACKED_SER_CANCELLED: &str = "packed SER decode cancelled";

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
