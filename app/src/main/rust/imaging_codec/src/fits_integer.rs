//! Integer FITS transport for the camera renderer and album. No display stretch here.
//! Source bands may end anywhere, including in the middle of a CFA cell.

use jni::JNIEnv;
use jni::objects::{JByteArray, JByteBuffer, JClass, JObject, JShortArray, JString};
use jni::sys::jint;
use std::panic::{AssertUnwindSafe, catch_unwind};

#[derive(Clone, Copy)]
struct Rect {
    x: usize,
    y: usize,
    w: usize,
    h: usize,
}

#[derive(Clone, Copy)]
struct Image {
    source: [usize; 2],
    crop: Rect,
    step: usize,
    // Red parity relative to the crop, not the sensor.
    red: Option<[usize; 2]>,
    camera: bool,
}

impl Image {
    fn channels(self) -> usize {
        if !self.camera && self.red.is_some() {
            3
        } else {
            1
        }
    }

    fn period(self) -> usize {
        if self.camera && self.red.is_some() {
            2
        } else {
            1
        }
    }

    fn row_samples(self) -> usize {
        self.crop.w.div_ceil(self.step) * self.channels()
    }

    fn halo(self) -> usize {
        usize::from(
            self.channels() == 3 && (self.crop.w % self.step == 1 || self.crop.h % self.step == 1),
        )
    }

    // Read adjacent full-width rows together. A narrow ROI only reads its columns.
    fn bands(
        self,
        capacity_pixels: usize,
    ) -> Result<impl Iterator<Item = (Rect, usize, usize)>, String> {
        let d = self.halo();
        let r = self.crop;
        let x = r.x.saturating_sub(d);
        let w = (r.x + r.w + d).min(self.source[0]) - x;
        let available = capacity_pixels / w;
        if available < self.source[1].min(1 + 2 * d) {
            return Err("FITS input band too small".into());
        }
        let rows = available.saturating_sub(2 * d).max(1);
        Ok((0..r.h).step_by(rows).map(move |first| {
            let end = (first + rows).min(r.h);
            let y = (r.y + first).saturating_sub(d);
            let h = (r.y + end + d).min(self.source[1]) - y;
            (Rect { x, y, w, h }, first, end)
        }))
    }
}

#[derive(Clone, Copy, Default)]
struct Mean {
    sum: u64,
    count: u64,
}

impl Mean {
    fn add(&mut self, sum: u64, count: usize) {
        self.sum += sum;
        self.count += count as u64;
    }

    fn rounded(self) -> u16 {
        ((self.sum + self.count / 2) / self.count) as u16
    }
}

#[inline]
fn sample<const N: usize>(data: &[u8]) -> u16 {
    if N == 1 {
        u16::from(data[0])
    } else {
        u16::from_be_bytes([data[0], data[1]]) ^ 0x8000
    }
}

// Sum a horizontal run without division or a per-pixel CFA switch.
#[inline]
fn pair_sums<const N: usize>(src: &[u8]) -> [u64; 2] {
    let mut sums = [0, 0];
    let mut pairs = src.chunks_exact(2 * N);
    for pair in &mut pairs {
        sums[0] += u64::from(sample::<N>(pair));
        sums[1] += u64::from(sample::<N>(&pair[N..]));
    }
    if !pairs.remainder().is_empty() {
        sums[0] += u64::from(sample::<N>(pairs.remainder()));
    }
    sums
}

fn accumulate<const N: usize>(image: Image, y: usize, row: &[u8], sums: &mut [Mean]) {
    let cell = image.step.min(image.crop.w) * image.period() * N;
    // Album pixels are quantized to UInt16 before averaging. Camera values keep their depth.
    let gain = if N == 1 && !image.camera { 257 } else { 1 };
    for (i, run) in row.chunks(cell).enumerate() {
        let n = run.len() / N;
        let [a, b] = pair_sums::<N>(run);
        match image.red {
            None => sums[i].add((a + b) * gain, n),
            Some(_) if image.camera => {
                sums[i * 2].add(a, n.div_ceil(2));
                if i * 2 + 1 < sums.len() {
                    sums[i * 2 + 1].add(b, n / 2);
                }
            }
            Some([rx, ry]) => {
                let x_phase = ((i * image.step) & 1) ^ rx;
                let base = i * 3 + ((y & 1) ^ ry);
                sums[base + x_phase].add(a * gain, n.div_ceil(2));
                sums[base + (1 - x_phase)].add(b * gain, n / 2);
            }
        }
    }
}

// A final one-pixel-wide or one-pixel-high album cell can lack a colour. Only
// those missing components use the reflected 1:1 interpolation at its top left.
fn edge_rgb<const N: usize>(image: Image, rect: Rect, data: &[u8], x: usize, y: usize) -> [i16; 3] {
    let [rx, ry] = image.red.expect("Bayer edge");
    let red_row = y & 1 == ry;
    let red_col = x & 1 == rx;
    let cx = x + image.crop.x;
    let cy = y + image.crop.y;
    let left = if cx == 0 { 1 } else { cx - 1 };
    let right = if cx + 1 == image.source[0] {
        cx - 1
    } else {
        cx + 1
    };
    let up = if cy == 0 { 1 } else { cy - 1 };
    let down = if cy + 1 == image.source[1] {
        cy - 1
    } else {
        cy + 1
    };
    let raw = |sx: usize, sy: usize| {
        let offset = ((sy - rect.y) * rect.w + sx - rect.x) * N;
        f64::from(sample::<N>(&data[offset..]))
    };
    let center = raw(cx, cy);
    let horizontal = (raw(left, cy) + raw(right, cy)) * 0.5;
    let vertical = (raw(cx, up) + raw(cx, down)) * 0.5;
    let diagonal = (raw(left, up) + raw(right, up) + raw(left, down) + raw(right, down)) * 0.25;
    let green = (horizontal + vertical) * 0.5;
    let rgb = match (red_row, red_col) {
        (true, true) => [center, green, diagonal],
        (false, false) => [diagonal, green, center],
        (true, false) => [horizontal, center, vertical],
        (false, true) => [vertical, center, horizontal],
    };
    let span = if N == 1 { 255.0 } else { 65535.0 };
    rgb.map(|v| ((v / span * 65535.0).round() as u16) as i16)
}

enum Output<'a> {
    Camera(&'a [i8]),
    Album(&'a [i16]),
}

struct Scratch {
    sums: Vec<Mean>,
    bytes: Vec<i8>,
    pixels: Vec<i16>,
}

impl Scratch {
    fn new(image: Image, sample_bytes: usize, capacity: usize) -> Result<Self, String> {
        fn allocate<T: Default + Clone>(len: usize) -> Result<Vec<T>, String> {
            let mut buffer = Vec::new();
            buffer
                .try_reserve_exact(len)
                .map_err(|_| "memory_budget".to_owned())?;
            buffer.resize(len, T::default());
            Ok(buffer)
        }
        let n = image.row_samples();
        let (accumulators, bytes, pixels) = if image.step == 1 {
            (0, capacity, 0)
        } else if image.camera {
            (n * image.period(), n * sample_bytes, 0)
        } else {
            (n, 0, n)
        };
        Ok(Self {
            sums: allocate(accumulators)?,
            bytes: allocate(bytes)?,
            pixels: allocate(pixels)?,
        })
    }
}

fn convert_camera<const N: usize>(src: &[u8], dst: &mut [i8]) {
    if N == 1 {
        for (out, v) in dst.iter_mut().zip(src) {
            *out = *v as i8;
        }
    } else {
        for (out, v) in dst.chunks_exact_mut(2).zip(src.chunks_exact(2)) {
            out[0] = v[1] as i8;
            out[1] = (v[0] ^ 0x80) as i8;
        }
    }
}

impl Image {
    fn consume<const N: usize>(
        self,
        scratch: &mut Scratch,
        data: &[u8],
        band: (Rect, usize, usize),
        mut emit: impl FnMut(usize, Output<'_>) -> Result<(), String>,
    ) -> Result<(), String> {
        let (rect, first, end) = band;
        let n = self.row_samples();
        if self.step == 1 {
            let output = &mut scratch.bytes[..data.len()];
            convert_camera::<N>(data, output);
            return emit(first * n * N, Output::Camera(output));
        }
        let period = self.period();
        let cell = self.step * period;
        let height = self.crop.h.div_ceil(self.step);
        for y in first..end {
            let start = ((self.crop.y + y - rect.y) * rect.w + self.crop.x - rect.x) * N;
            let row = &data[start..start + self.crop.w * N];
            let offset = (y % period) * n;
            accumulate::<N>(self, y, row, &mut scratch.sums[offset..offset + n]);

            // Save the fallback before the next band can overwrite its neighbours.
            if self.channels() == 3
                && y.is_multiple_of(cell)
                && (y + 1 == self.crop.h || self.crop.w % cell == 1)
            {
                let x0 = if y + 1 == self.crop.h {
                    0
                } else {
                    self.crop.w - 1
                };
                for x in (x0..self.crop.w).step_by(cell) {
                    let i = (x / cell) * 3;
                    scratch.pixels[i..i + 3]
                        .copy_from_slice(&edge_rgb::<N>(self, rect, data, x, y));
                }
            }
            if !(y + 1).is_multiple_of(cell) && y + 1 != self.crop.h {
                continue;
            }
            for (phase, sums) in scratch.sums.chunks_exact(n).enumerate() {
                let out_y = (y / cell) * period + phase;
                if out_y >= height {
                    break;
                }
                if self.camera {
                    for (dst, mean) in scratch.bytes.chunks_exact_mut(N).zip(sums) {
                        let code = mean.rounded();
                        dst[0] = code as i8;
                        if N == 2 {
                            dst[1] = (code >> 8) as i8;
                        }
                    }
                    emit(out_y * n * N, Output::Camera(&scratch.bytes))?;
                } else {
                    for (dst, mean) in scratch.pixels.iter_mut().zip(sums) {
                        if mean.count != 0 {
                            *dst = mean.rounded() as i16;
                        }
                    }
                    emit(out_y * n, Output::Album(&scratch.pixels))?;
                }
            }
            scratch.sums.fill(Mean::default());
        }
        Ok(())
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_recording_ImagingCodecNative_fitsReadInteger(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    buffer: JByteBuffer<'_>,
    source_width: jint,
    source_height: jint,
    left: jint,
    top: jint,
    width: jint,
    height: jint,
    step: jint,
    bitpix: jint,
    pattern: JString<'_>,
    x_offset: jint,
    y_offset: jint,
    camera: JByteArray<'_>,
    pixels: JShortArray<'_>,
    reader: JObject<'_>,
) {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<(), String> {
        let raw = !camera.is_null();
        if raw != pixels.is_null()
            || reader.is_null()
            || buffer.is_null()
            || width <= 0
            || height <= 0
            || left < 0
            || top < 0
            || source_width < width
            || source_height < height
            || left > source_width - width
            || top > source_height - height
            || step < 1
            || (!raw && step == 1)
            || !matches!(bitpix, 8 | 16)
        {
            return Err("Invalid FITS integer region".into());
        }
        let name: String = env.get_string(&pattern).map_err(|e| e.to_string())?.into();
        let red = super::bayer_pattern_code(&name)?.map(|p| {
            [
                (p ^ left as usize ^ x_offset as usize) & 1,
                ((p >> 1) ^ top as usize ^ y_offset as usize) & 1,
            ]
        });
        if red.is_some() && (source_width < 2 || source_height < 2) {
            return Err("Invalid FITS Bayer dimensions".into());
        }
        let image = Image {
            source: [source_width as usize, source_height as usize],
            crop: Rect {
                x: left as usize,
                y: top as usize,
                w: width as usize,
                h: height as usize,
            },
            step: step as usize,
            red,
            camera: raw,
        };
        let bpp = bitpix as usize / 8;
        let data_size = if raw {
            env.get_array_length(&camera)
        } else {
            env.get_array_length(&pixels)
        }
        .map_err(|e| e.to_string())? as usize;
        if image
            .row_samples()
            .checked_mul(image.crop.h.div_ceil(image.step))
            .and_then(|n| n.checked_mul(if raw { bpp } else { 1 }))
            != Some(data_size)
            || image.crop.w as u64 * image.crop.h as u64 > u64::MAX / 65536
        {
            return Err("Invalid FITS integer output size".into());
        }
        let capacity = env
            .get_direct_buffer_capacity(&buffer)
            .map_err(|e| e.to_string())?;
        let address = env
            .get_direct_buffer_address(&buffer)
            .map_err(|e| e.to_string())?;
        if address.is_null() {
            return Err("Missing FITS integer band".into());
        }
        let bands = image.bands(capacity / bpp)?;
        let mut scratch = Scratch::new(image, bpp, capacity)?;
        for band in bands {
            let (rect, _, _) = band;
            let len = rect.w * rect.h * bpp;
            if len > capacity {
                return Err("Invalid FITS integer band".into());
            }
            env.call_method(
                &reader,
                "read",
                "(IIII)V",
                &[
                    (rect.x as jint).into(),
                    (rect.y as jint).into(),
                    (rect.w as jint).into(),
                    (rect.h as jint).into(),
                ],
            )
            .map_err(|e| e.to_string())?;
            // SAFETY: Kotlin owns this private direct buffer for the entire synchronous
            // call. Only the reader refills it, and this slice expires before the next read.
            let bytes = unsafe { std::slice::from_raw_parts(address, len) };
            let emit = |start: usize, output: Output<'_>| {
                match output {
                    Output::Camera(values) => {
                        env.set_byte_array_region(&camera, start as jint, values)
                    }
                    Output::Album(values) => {
                        env.set_short_array_region(&pixels, start as jint, values)
                    }
                }
                .map_err(|e| e.to_string())
            };
            if bpp == 1 {
                image.consume::<1>(&mut scratch, bytes, band, emit)?;
            } else {
                image.consume::<2>(&mut scratch, bytes, band, emit)?;
            }
        }
        Ok(())
    }))
    .unwrap_or_else(|_| Err("FITS integer decoder panicked".into()));
    // Preserve the original cancellation, I/O or allocation exception from the reader.
    if let Err(error) = result
        && !env.exception_check().unwrap_or(true)
    {
        let _ = env.throw_new("java/lang/IllegalArgumentException", error);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cfa(side: usize, camera: bool) -> Image {
        Image {
            source: [side, side],
            crop: Rect {
                x: 0,
                y: 0,
                w: side,
                h: side,
            },
            step: 2,
            red: Some([0, 0]),
            camera,
        }
    }

    #[test]
    fn raw_cfa_can_split_every_source_row_without_merging_greens() {
        let image = cfa(5, true);
        let mut scratch = Scratch::new(image, 1, 5).unwrap();
        let mut codes = Vec::<i8>::new();
        for band in image.bands(5).unwrap() {
            let row = std::array::from_fn::<_, 5, _>(|x| (band.0.y * 16 + x) as u8);
            image
                .consume::<1>(&mut scratch, &row, band, |start, result| {
                    let Output::Camera(bytes) = result else {
                        panic!("expected raw bytes")
                    };
                    assert_eq!(start, codes.len());
                    codes.extend(bytes);
                    Ok(())
                })
                .unwrap();
        }
        assert_eq!(codes, [17, 18, 20, 33, 34, 36, 65, 66, 68]);
    }

    #[test]
    fn album_edge_fills_only_missing_colours_from_the_reflected_halo() {
        let image = cfa(3, false);
        let src = [1, 2, 3, 4, 5, 6, 7, 8, 9];
        assert!(image.bands(8).is_err());
        let mut scratch = Scratch::new(image, 1, 9).unwrap();
        let mut codes = Vec::<i16>::new();
        for band in image.bands(9).unwrap() {
            let r = band.0;
            let data = &src[r.y * r.w..(r.y + r.h) * r.w];
            image
                .consume::<1>(&mut scratch, data, band, |start, result| {
                    let Output::Album(pixels) = result else {
                        panic!("expected RGB codes")
                    };
                    assert_eq!(start, codes.len());
                    codes.extend(pixels);
                    Ok(())
                })
                .unwrap();
        }
        assert_eq!(codes, [1, 3, 5, 3, 6, 5, 7, 8, 5, 9, 7, 5].map(|v| v * 257));
    }

    #[test]
    fn one_to_one_transport_swaps_bytes_and_shifts_the_fits_sign_bit() {
        let mut output = [0; 8];
        convert_camera::<2>(&[0x80, 0, 0xff, 0xff, 0, 0, 0x7f, 0xff], &mut output);
        assert_eq!(output.map(|v| v as u8), [0, 0, 255, 127, 0, 128, 255, 255]);
    }
}
