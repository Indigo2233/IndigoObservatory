//! Measure un-stretched raw stellar profiles. All centroids and widths in
//! returned tuples refer to original sensor pixels, including on Bayer cameras.
use jni::{
    JNIEnv,
    objects::{JByteArray, JClass, JDoubleArray, ReleaseMode},
    sys::{jboolean, jdoubleArray},
};
use std::panic::{AssertUnwindSafe, catch_unwind};

struct Sensor<'a> {
    bytes: &'a [i8],
    width: usize,
    height: usize,
    bpp: usize,
    big_endian: bool,
    step: usize,
}

impl Sensor<'_> {
    #[inline]
    fn value(&self, x: usize, y: usize) -> f64 {
        let mut sum = 0u32;
        for row in y * self.step..(y + 1) * self.step {
            for column in x * self.step..(x + 1) * self.step {
                let i = (row * self.width + column) * self.bpp;
                let first = self.bytes[i] as u8;
                let raw = if self.bpp == 1 {
                    u16::from(first)
                } else {
                    let bytes = [first, self.bytes[i + 1] as u8];
                    if self.big_endian {
                        u16::from_be_bytes(bytes)
                    } else {
                        u16::from_le_bytes(bytes)
                    }
                };
                sum += u32::from(raw);
            }
        }
        sum as f64 / (self.step * self.step) as f64
    }

    fn sample(&self, centers: Option<&[f64]>) -> Option<Vec<[f64; 6]>> {
        if !matches!(self.bpp, 1 | 2)
            || self.width.checked_mul(self.height)?.checked_mul(self.bpp)? > self.bytes.len()
        {
            return None;
        }
        let (width, height) = (self.width / self.step, self.height / self.step);
        if width < 32 || height < 32 {
            return None;
        }
        let step = self.step as f64;
        let (mut total, mut squares, mut count) = (0.0, 0.0, 0.0);
        for y in (0..height).step_by(7) {
            for x in (0..width).step_by(7) {
                let v = self.value(x, y);
                total += v;
                squares += v * v;
                count += 1.0;
            }
        }
        let mean = total / count;
        let noise = (squares / count - mean * mean).max(0.0).sqrt().max(1.0);
        let threshold = mean + noise * 5.0;
        let mut peaks = Vec::new();
        if let Some(points) = centers {
            for pair in points.chunks_exact(2) {
                if !pair[0].is_finite() || !pair[1].is_finite() {
                    return None;
                }
                let x = (pair[0] / step).round() as usize;
                let y = (pair[1] / step).round() as usize;
                if (7..width - 7).contains(&x) && (7..height - 7).contains(&y) {
                    let v = self.value(x, y);
                    if v > threshold {
                        peaks.push((x, y, v));
                    }
                }
            }
        } else {
            for y in 7..height - 7 {
                for x in 7..width - 7 {
                    let v = self.value(x, y);
                    if v > threshold
                        && v > self.value(x - 1, y)
                        && v >= self.value(x + 1, y)
                        && v > self.value(x, y - 1)
                        && v >= self.value(x, y + 1)
                    {
                        peaks.push((x, y, v));
                    }
                }
            }
        }
        // Preserve row order for equal peaks and use measured centroids for deblending.
        peaks.sort_by(|a, b| b.2.total_cmp(&a.2));
        let mut stars: Vec<[f64; 6]> = Vec::with_capacity(24);
        for (px, py, peak) in peaks {
            if stars.len() == 24 {
                break;
            }
            if stars
                .iter()
                .any(|s| (s[0] / step - px as f64).hypot(s[1] / step - py as f64) < 14.0)
            {
                continue;
            }
            let mut weights = [0.0; 169];
            let (mut flux, mut sx, mut sy) = (0.0, 0.0, 0.0);
            for (i, w) in weights.iter_mut().enumerate() {
                let x = px - 6 + i % 13;
                let y = py - 6 + i / 13;
                *w = (self.value(x, y) - mean - noise * 2.0).max(0.0);
                flux += *w;
                sx += *w * x as f64;
                sy += *w * y as f64;
            }
            if flux <= 0.0 {
                continue;
            }
            let (cx, cy) = (sx / flux, sy / flux);
            let (mut xx, mut yy, mut xy) = (0.0, 0.0, 0.0);
            for (i, w) in weights.iter().enumerate() {
                let x = (px - 6 + i % 13) as f64 - cx;
                let y = (py - 6 + i / 13) as f64 - cy;
                xx += w * (x * x);
                yy += w * (y * y);
                xy += w * x * y;
            }
            xx /= flux;
            yy /= flux;
            xy /= flux;
            let split = (xx - yy).hypot(2.0 * xy);
            let major = ((xx + yy + split) / 2.0).max(0.25).sqrt() * step;
            let minor = ((xx + yy - split) / 2.0).max(0.25).sqrt() * step;
            if major > 3.5 * step || (cx - px as f64).abs() > 2.0 || (cy - py as f64).abs() > 2.0 {
                continue;
            }
            stars.push([
                (cx + 0.5) * step - 0.5,
                (cy + 0.5) * step - 0.5,
                major,
                minor,
                (peak - mean) / noise,
                flux,
            ]);
        }
        Some(stars)
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_sampleOpticalPsf(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    width: i32,
    height: i32,
    bpp: i32,
    bayer: jboolean,
    big_endian: jboolean,
    centers: JDoubleArray<'_>,
) -> jdoubleArray {
    catch_unwind(AssertUnwindSafe(|| {
        let seeds = if centers.is_null() {
            None
        } else {
            let n = env.get_array_length(&centers).ok()? as usize;
            if !n.is_multiple_of(2) {
                return None;
            }
            let mut values = vec![0.0; n];
            if n > 0 {
                env.get_double_array_region(&centers, 0, &mut values).ok()?;
            }
            Some(values)
        };
        let results = {
            // SAFETY: the immutable science frame is held by the calling
            // session. Only a shared slice is read and no changes are copied back.
            let bytes = unsafe { env.get_array_elements(&data, ReleaseMode::NoCopyBack) }.ok()?;
            Sensor {
                bytes: &bytes,
                width: width.try_into().ok()?,
                height: height.try_into().ok()?,
                bpp: bpp.try_into().ok()?,
                big_endian: big_endian != 0,
                step: if bayer != 0 { 2 } else { 1 },
            }
            .sample(seeds.as_deref())?
        };
        super::optics_wcs::doubles(&env, results.as_flattened())
    }))
    .ok()
    .flatten()
    .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn mono_peaks_are_seedable_and_truncation_fails_closed() {
        let mut frame = [0_i8; 64 * 64];
        frame[24 * 64 + 24] = -1;
        frame[44 * 64 + 44] = -2;
        let mut input = Sensor {
            bytes: &frame,
            width: 64,
            height: 64,
            bpp: 1,
            big_endian: false,
            step: 1,
        };
        assert_eq!(input.sample(None).unwrap().len(), 2);
        assert_eq!(input.sample(Some(&[])).unwrap().len(), 0);
        let star = input.sample(Some(&[24.0, 24.0, 24.1, 24.1])).unwrap();
        assert_eq!(star, [[24.0, 24.0, 0.5, 0.5, 255.0, 253.0]]);
        input.bpp = 2;
        assert!(input.sample(None).is_none());
    }
}
