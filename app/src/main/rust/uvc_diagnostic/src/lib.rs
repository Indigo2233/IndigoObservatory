//! UVC modes, controls, frame timing and bounded diagnostic and preview conversion.
//! No frame produced here carries science pixel traits or a measured exposure.

use std::{mem::MaybeUninit, ptr, slice};

mod burst;
pub use burst::*;
mod controls;
pub use controls::*;
mod guide;
pub use guide::*;

// Keep in sync with cpp/uvc/uvc_diagnostic.h.
const MONO8: u32 = 1;
const YUYV: u32 = 2;
const MJPEG: u32 = 3;
const MAX_INPUT: usize = 16 * 1024 * 1024;
// Exclude implausible rates (including libuvc's 1-tick substitute for zero)
// and frame periods longer than the diagnostic's acquisition timeout.
const MIN_INTERVAL_100NS: u32 = 1_000;
const MAX_INTERVAL_100NS: u32 = 50_000_000;
const FPS_30: u32 = 333_333; // UVC intervals are in 100 ns ticks.
const FPS_15: u32 = 666_667;

fn supported(format: u32, width: u32, height: u32) -> bool {
    // Also bounds the diagnostic bitmap to 48 MiB. These checks precede
    // all geometry products, including on the 32-bit emulator.
    if !(1..=4096).contains(&width) || !(1..=3072).contains(&height) {
        return false;
    }
    match format {
        MONO8 | MJPEG => true,
        YUYV => width.is_multiple_of(2) && (width * height * 2) as usize <= MAX_INPUT,
        _ => false,
    }
}

/// Rank only modes actually advertised. Prefer VGA, 15–30 fps, then native
/// mono, YUYV luma and finally compressed JPEG. Break ties toward 15 fps.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_score(format: u32, width: u32, height: u32, interval: u32) -> u64 {
    if !supported(format, width, height)
        || !(MIN_INTERVAL_100NS..=MAX_INTERVAL_100NS).contains(&interval)
    {
        return u64::MAX;
    }
    let distance = width.abs_diff(640) + height.abs_diff(480);
    let outside = !(FPS_30..=FPS_15).contains(&interval);
    (u64::from(distance) << 35)
        | (u64::from(outside) << 34)
        | (u64::from(format) << 32)
        | u64::from(interval.abs_diff(FPS_15))
}

/// Choose an interval from a *range*, without an integer-FPS round trip.
/// An unknown step provides no evidence for intermediate rates.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_interval(min: u32, max: u32, step: u32, default: u32) -> u32 {
    if min == 0 || max < min {
        return 0;
    }
    if min == max {
        return min;
    }
    let valid_default = (min..=max).contains(&default);
    if step == 0 {
        return if valid_default { default } else { 0 };
    }
    if valid_default && (FPS_30..=FPS_15).contains(&default) && (default - min).is_multiple_of(step)
    {
        return default;
    }
    let target = FPS_15.clamp(min, max);
    let lower = target - (target - min) % step;
    if let Some(upper) = lower.checked_add(step)
        && lower < FPS_30
        && upper <= max
        && upper - target < target - lower
    {
        return upper;
    }
    lower
}

/// Prefer near-30 fps descriptors, then resolution and compressed transport
/// to leave bandwidth for the other camera. Never round the negotiated ticks.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_preview_score(format: u32, width: u32, height: u32, interval: u32) -> u64 {
    if uvc_diag_score(format, width, height, interval) == u64::MAX {
        return u64::MAX;
    }
    let distance = interval.abs_diff(FPS_30);
    (u64::from(distance > FPS_30 / 100) << 52)
        | (u64::from(4096 * 3072 - width * height) << 28)
        | (u64::from(if format == MJPEG { 0 } else { format }) << 26)
        | u64::from(distance)
}

/// Continuous interval range. Keep the advertised default for an unknown step.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_preview_interval(min: u32, max: u32, step: u32, default: u32) -> u32 {
    if min == 0 || min >= max || step == 0 {
        return uvc_diag_interval(min, max, step, default);
    }
    let target = FPS_30.clamp(min, max);
    let lower = target - (target - min) % step;
    if let Some(upper) = lower.checked_add(step)
        && upper <= max
        && upper - target < target - lower
    {
        return upper;
    }
    lower
}

// Check baseline JPEG framing and bound the decoder's dimensions before
// handing the payload to Android. The platform still has to decode the image.
fn jpeg_size(data: &[u8], width: u32, height: u32) -> Option<usize> {
    let mut rest = data.strip_prefix(&[0xff, 0xd8])?;
    let mut components = None;
    loop {
        rest = rest.strip_prefix(&[0xff])?;
        while rest.first() == Some(&0xff) {
            rest = &rest[1..];
        }
        let (&marker, segment) = rest.split_first()?;
        let length = usize::from(u16::from_be_bytes(segment.get(..2)?.try_into().ok()?));
        let body = segment.get(2..length)?;
        rest = &segment[length..];
        match marker {
            0xc0 if components.is_none() => {
                let &[8, h0, h1, w0, w1, count @ (1 | 3), ref layout @ ..] = body else {
                    return None;
                };
                if u32::from(u16::from_be_bytes([h0, h1])) != height
                    || u32::from(u16::from_be_bytes([w0, w1])) != width
                    || layout.len() != usize::from(count) * 3
                {
                    return None;
                }
                components = Some(count);
            }
            0xda => {
                let count = components?;
                if body.first() != Some(&count) || body.len() != 4 + usize::from(count) * 2 {
                    return None;
                }
                // The scan can contain byte-stuffed FF and restart markers.
                // Ignore any padding after EOI, but never join two frames.
                let scan_start = data.len() - rest.len();
                for (index, bytes) in rest.windows(2).enumerate() {
                    match bytes {
                        [0xff, 0xd9] if index > 0 => return Some(scan_start + index + 2),
                        [0xff, 0x00 | 0xd0..=0xd7 | 0xff] => (),
                        [0xff, _] => return None,
                        _ => (),
                    }
                }
                return None;
            }
            0xc4 | 0xdb | 0xdd | 0xe0..=0xef | 0xfe => (),
            _ => return None,
        }
    }
}

/// Validate a single borrowed frame. A null output requests only its display size.
///
/// # Safety
/// Non-null pointers must describe disjoint buffers valid for reading `length`
/// or writing `capacity` bytes, respectively, for the duration of this call.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_frame(
    format: u32,
    width: u32,
    height: u32,
    stride: usize,
    data: *const u8,
    length: usize,
    output: *mut u8,
    capacity: usize,
) -> usize {
    // SAFETY: Same buffer requirements as the caller. Diagnostic ARGB is opaque gray.
    unsafe {
        copy_frame::<4>(
            format,
            width,
            height,
            stride,
            (data, length),
            (output, capacity),
        )
    }
}

/// Validate and pack preview pixels. MONO8 and YUYV yield one luma byte per
/// pixel. MJPEG remains a baseline JPEG for the platform decoder.
///
/// # Safety
/// Same borrowed, disjoint buffers and null output sizing as [`uvc_diag_frame`].
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_preview_frame(
    format: u32,
    width: u32,
    height: u32,
    stride: usize,
    data: *const u8,
    length: usize,
    output: *mut u8,
    capacity: usize,
) -> usize {
    // SAFETY: Same buffer requirements as the caller.
    unsafe {
        copy_frame::<1>(
            format,
            width,
            height,
            stride,
            (data, length),
            (output, capacity),
        )
    }
}

unsafe fn copy_frame<const N: usize>(
    format: u32,
    width: u32,
    height: u32,
    stride: usize,
    (data, length): (*const u8, usize),
    (output, capacity): (*mut u8, usize),
) -> usize {
    const { assert!(N == 1 || N == 4) };
    if !supported(format, width, height) || data.is_null() || length == 0 || length > MAX_INPUT {
        return 0;
    }
    // SAFETY: The caller supplies initialized bytes and length is bounded above.
    let bytes = unsafe { slice::from_raw_parts(data, length) };
    if format == MJPEG {
        let Some(size) = jpeg_size(bytes, width, height) else {
            return 0;
        };
        if !output.is_null() {
            if capacity < size {
                return 0;
            }
            // SAFETY: Size was verified and the caller guarantees disjoint buffers.
            unsafe { ptr::copy_nonoverlapping(data, output, size) };
        }
        return size;
    }

    let (w, h) = (width as usize, height as usize);
    let step = if format == YUYV { 2 } else { 1 };
    let row = w * step;
    let stride = if stride == 0 { row } else { stride };
    // Accept omitted final row padding. With no declared stride, extra bytes
    // could be padding between rows and must not silently shift the picture.
    if stride < row
        || stride > MAX_INPUT
        || (h - 1) > (MAX_INPUT - row) / stride
        || !(stride * (h - 1) + row..=stride * h).contains(&length)
    {
        return 0;
    }
    let size = w * h * N;
    if output.is_null() {
        return size;
    }
    if capacity < size {
        return 0;
    }
    // SAFETY: The destination has byte alignment and enough capacity. No
    // initialization by the caller is required, and no padding bytes are read.
    let pixels = unsafe { slice::from_raw_parts_mut(output.cast::<MaybeUninit<[u8; N]>>(), w * h) };
    for (line, dst) in bytes.chunks(stride).zip(pixels.chunks_exact_mut(w)) {
        for (&luma, pixel) in line.iter().step_by(step).zip(dst) {
            let mut gray = [luma; N];
            if N == 4 {
                gray[3] = 255;
            }
            pixel.write(gray);
        }
    }
    size
}

/// Convert studio-range YUYV 4:2:2 into packed RGB24. Each pair shares Cb and Cr.
///
/// # Safety
/// Non-null input and output must be disjoint and cover `len` readable bytes
/// and `capacity` writable bytes, respectively.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_rgb24(
    input: *const u8,
    len: usize,
    width: u32,
    height: u32,
    stride: usize,
    matrix: i32,
    out: *mut u8,
    capacity: usize,
) -> i32 {
    // SAFETY: Size-only validation checks dimensions, stride and the last row.
    let count = unsafe {
        uvc_diag_preview_frame(YUYV, width, height, stride, input, len, ptr::null_mut(), 0)
    };
    if count == 0 || out.is_null() || capacity < count * 3 {
        return 0;
    }
    let width = width as usize;
    let stride = if stride == 0 { width * 2 } else { stride };
    // SAFETY: The validated buffers are disjoint. The output needs no prior initialization.
    let bytes = unsafe { slice::from_raw_parts(input, len) };
    let pixels = unsafe { slice::from_raw_parts_mut(out.cast::<MaybeUninit<[u8; 3]>>(), count) };

    // UVC bMatrixCoefficients. Q16 inverse Y'CbCr, scaled by 255/224 for chroma.
    let (rv, gu, gv, bu) = match matrix {
        1 => (117489, 13975, 34925, 138438), // BT.709
        2 => (104448, 24759, 53109, 132798), // FCC
        5 => (117579, 16907, 35559, 136230), // SMPTE 240M
        _ => (104597, 25675, 53279, 132201), // BT.601 (3, 4 or unspecified)
    };
    let channel = |v: i32| (v >> 16).clamp(0, 255) as u8;
    for (line, dst) in bytes.chunks(stride).zip(pixels.chunks_exact_mut(width)) {
        for (&[y0, u, y1, v], [a, b]) in line
            .as_chunks::<4>()
            .0
            .iter()
            .zip(dst.as_chunks_mut::<2>().0)
        {
            let u = i32::from(u) - 128;
            let v = i32::from(v) - 128;
            let rgb = |y: u8| {
                // Expand 16..235 to 0..255, rounding once after adding chroma.
                let y = 76309 * (i32::from(y) - 16) + 32768;
                [
                    channel(y + rv * v),
                    channel(y - gu * u - gv * v),
                    channel(y + bu * u),
                ]
            };
            a.write(rgb(y0));
            b.write(rgb(y1));
        }
    }
    1
}

/// Pack Android-decoded MJPEG pixels (0xAARRGGBB) in RGB order.
///
/// # Safety
/// For a supported count, non-null pointers must provide `count` readable
/// Android ARGB pixels and `capacity` disjoint writable bytes, respectively.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_argb_rgb24(
    argb: *const u32,
    count: usize,
    out: *mut u8,
    capacity: usize,
) -> i32 {
    if argb.is_null()
        || out.is_null()
        || !(1..=4096 * 3072).contains(&count)
        || capacity < count * 3
    {
        return 0;
    }
    // SAFETY: Both buffers cover count pixels and are disjoint by contract.
    let pixels = unsafe { slice::from_raw_parts(argb, count) };
    let rgb = unsafe { slice::from_raw_parts_mut(out.cast::<MaybeUninit<[u8; 3]>>(), count) };
    for (pixel, dst) in pixels.iter().zip(rgb) {
        let [_, r, g, b] = pixel.to_be_bytes();
        dst.write([r, g, b]);
    }
    1
}

/// Average spacing of accepted frame receipts, independent of sensor timing.
#[unsafe(no_mangle)]
pub extern "C" fn uvc_diag_mean_period_us(first_ns: i64, last_ns: i64, frames: u64) -> i64 {
    if first_ns < 0 || last_ns <= first_ns || frames < 2 {
        return -1;
    }
    ((last_ns - first_ns) as u64 / (frames - 1) / 1_000) as i64
}

#[repr(C)]
#[derive(Default)]
pub struct UvcBrightness {
    mean: f64,
    low: u8,
    high: u8,
}

fn display_luma(pixel: u32) -> u8 {
    let r = (pixel >> 16) & 255;
    let g = (pixel >> 8) & 255;
    let b = pixel & 255;
    ((299 * r + 587 * g + 114 * b + 500) / 1_000) as u8
}

/// Convert Android-decoded MJPEG to the same display luma as diagnostic stills.
///
/// # Safety
/// For a supported count, non-null pointers must provide count readable
/// Android ARGB pixels and count disjoint writable bytes, respectively.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_luma(argb: *const u32, count: usize, out: *mut u8) -> i32 {
    if argb.is_null() || out.is_null() || !(1..=4096 * 3072).contains(&count) {
        return 0;
    }
    // SAFETY: Both buffers cover count elements and are disjoint by contract.
    let pixels = unsafe { slice::from_raw_parts(argb, count) };
    let luma = unsafe { slice::from_raw_parts_mut(out.cast::<MaybeUninit<u8>>(), count) };
    for (&pixel, dst) in pixels.iter().zip(luma) {
        dst.write(display_luma(pixel));
    }
    1
}

/// Display luma of the saved still. The input is already grayscale for
/// YUYV and mono, or Android's decoded sRGB for MJPEG. No radiometric claim.
///
/// # Safety
/// For a supported count, non-null pointers must provide count readable
/// Android ARGB pixels and one disjoint writable result, respectively.
#[unsafe(no_mangle)]
pub unsafe extern "C" fn uvc_diag_brightness(
    argb: *const u32,
    count: usize,
    out: *mut UvcBrightness,
) -> i32 {
    if argb.is_null() || out.is_null() || !(1..=4096 * 3072).contains(&count) {
        return 0;
    }
    let (mut low, mut high, mut total) = (255, 0, 0_u64);
    // SAFETY: The caller supplies the bounded, initialized pixel array.
    for &pixel in unsafe { slice::from_raw_parts(argb, count) } {
        let y = display_luma(pixel);
        low = low.min(y);
        high = high.max(y);
        total += u64::from(y);
    }
    // SAFETY: The result is non-null and writable by contract.
    unsafe {
        out.write(UvcBrightness {
            mean: total as f64 / count as f64,
            low,
            high,
        });
    }
    1
}

#[cfg(test)]
mod tests;
