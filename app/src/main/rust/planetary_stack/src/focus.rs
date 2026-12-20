use crate::quality::{measure_quality, QualityRequest};
use jni::objects::{JByteArray, JClass, JDoubleArray, JFloatArray, JIntArray, ReleaseMode};
use jni::sys::{jboolean, jbyteArray, jint, jsize};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::ptr;

const MIN_EDGE: usize = 12;
const MAX_EDGE: usize = 256;
const INVALID_INPUT: jint = -1;
const NATIVE_PANIC: jint = -2;
const ISSUE_NONE: i32 = 0;
const ISSUE_NO_SIGNAL: i32 = 1;
const ISSUE_SATURATED: i32 = 2;

#[derive(Clone, Copy, Debug)]
struct FocusReading {
    detail: Option<f32>,
    brightness: Option<f32>,
    issue: i32,
}

impl FocusReading {
    fn no_signal() -> Self {
        Self {
            detail: None,
            brightness: None,
            issue: ISSUE_NO_SIGNAL,
        }
    }

    fn with_detail(detail: f32, brightness: f32) -> Self {
        Self {
            detail: Some(detail),
            brightness: Some(brightness),
            issue: ISSUE_NONE,
        }
    }
}

#[derive(Clone, Copy)]
struct Region {
    left: usize,
    top: usize,
    width: usize,
    height: usize,
}

impl Region {
    fn right(self) -> usize {
        self.left + self.width
    }

    fn bottom(self) -> usize {
        self.top + self.height
    }
}

#[derive(Clone, Copy)]
struct Source {
    first: usize,
    sky: f32,
    threshold: f32,
}

struct Highlights {
    peak_percent: f32,
    clipped: i32,
    broadly_clipped: bool,
}

impl Highlights {
    fn saturated(self) -> FocusReading {
        FocusReading {
            detail: None,
            brightness: Some(self.peak_percent),
            issue: ISSUE_SATURATED,
        }
    }

    fn unresolved(self) -> FocusReading {
        if self.broadly_clipped {
            self.saturated()
        } else {
            FocusReading::no_signal()
        }
    }
}

fn luminance(
    sensor: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    bayer: bool,
) -> Vec<f32> {
    if !bayer && channels == 1 {
        return sensor.to_vec();
    }
    let mut luma = vec![0.0_f32; width * height];
    if bayer {
        // Sliding complete CFA cells suppress the colour grid and preserve native pixel distance.
        for y in 0..height {
            let row = y.min(height - 2) * width;
            for x in 0..width {
                let i = row + x.min(width - 2);
                luma[y * width + x] =
                    (sensor[i] + sensor[i + 1] + sensor[i + width] + sensor[i + width + 1])
                        * 0.25_f32;
            }
        }
    } else {
        for (index, output) in luma.iter_mut().enumerate() {
            let i = index * 3;
            *output =
                sensor[i] * 0.2126_f32 + sensor[i + 1] * 0.7152_f32 + sensor[i + 2] * 0.0722_f32;
        }
    }
    luma
}

fn is_clipped(sensor: &[f32], pixel: usize, channels: usize) -> bool {
    (0..channels).any(|channel| sensor[pixel * channels + channel] >= 0.999_f32)
}

fn source(image: &[f32], width: usize, height: usize, quantum: f32) -> Option<Source> {
    let n = image.len().min(1024);
    if n == 0 {
        return None;
    }
    let mut sky_samples = vec![0.0_f32; n];
    for (index, sample) in sky_samples.iter_mut().enumerate() {
        *sample = image[index * image.len() / n];
    }
    sky_samples.sort_by(|left, right| left.total_cmp(right));
    let sky = sky_samples[n / 2];
    for sample in &mut sky_samples {
        *sample = (*sample - sky).abs();
    }
    sky_samples.sort_by(|left, right| left.total_cmp(right));
    let noise = sky_samples[n / 2] * 1.4826_f32;
    let threshold = sky + quantum.max(3.0_f32 * noise);
    let mut peak = sky + (2.0_f32 * quantum).max(5.0_f32 * noise);
    let mut first = None;
    if width >= 4 && height >= 4 {
        for y in 2..height - 2 {
            for x in 2..width - 2 {
                let i = y * width + x;
                // Both sides must carry signal; a hot pixel can contaminate four adjacent CFA cells.
                let support = image[i - 2]
                    .min(image[i + 2])
                    .max(image[i - 2 * width].min(image[i + 2 * width]));
                let value = image[i].min(support);
                if value > peak {
                    peak = value;
                    first = Some(i);
                }
            }
        }
    }
    first.map(|first| Source {
        first,
        sky,
        threshold,
    })
}

fn component(image: &[f32], width: usize, height: usize, source: Source) -> Vec<usize> {
    let mut visited = vec![false; image.len()];
    let mut component = vec![source.first];
    visited[source.first] = true;
    let mut next = 0;
    while next < component.len() {
        let seed = component[next];
        next += 1;
        let x = seed % width;
        let y = seed / width;
        for yy in y.saturating_sub(1)..=(y + 1).min(height - 1) {
            for xx in x.saturating_sub(1)..=(x + 1).min(width - 1) {
                let i = yy * width + xx;
                if !visited[i] && image[i] > source.threshold {
                    visited[i] = true;
                    component.push(i);
                }
            }
        }
    }
    component
}

fn highlights(
    image: &[f32],
    sensor: &[f32],
    channels: usize,
    width: usize,
    region: Region,
    bayer: bool,
) -> Highlights {
    let phase_count = if bayer { 4 } else { 1 };
    let mut clipped = vec![0_i32; phase_count];
    let mut counts = vec![0_i32; phase_count];
    let mut peak = 0.0_f32;
    let mut second = 0.0_f32;
    for y in region.top..region.bottom() {
        for x in region.left..region.right() {
            let i = y * width + x;
            let value = image[i];
            if value >= peak {
                second = peak;
                peak = value;
            } else if value > second {
                second = value;
            }
            let phase = if bayer { (y & 1) * 2 + (x & 1) } else { 0 };
            counts[phase] += 1;
            if is_clipped(sensor, i, channels) {
                clipped[phase] += 1;
            }
        }
    }
    let broadly_clipped = clipped
        .iter()
        .zip(&counts)
        .any(|(clipped, count)| *count > 0 && *clipped * 2 >= *count);
    Highlights {
        peak_percent: second * 100.0_f32,
        clipped: clipped.iter().sum(),
        broadly_clipped,
    }
}

fn star(
    image: &[f32],
    sensor: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    quantum: f32,
    bayer: bool,
) -> FocusReading {
    let Some(found) = source(image, width, height, quantum) else {
        return highlights(
            image,
            sensor,
            channels,
            width,
            Region {
                left: 0,
                top: 0,
                width,
                height,
            },
            bayer,
        )
        .unresolved();
    };
    let selected = component(image, width, height, found);
    if selected.len() < 5 {
        return FocusReading::no_signal();
    }
    let mut flux = 0.0_f64;
    let mut mx = 0.0_f64;
    let mut my = 0.0_f64;
    let mut peak = 0.0_f32;
    let mut second = 0.0_f32;
    let mut clipped = 0_i32;
    let mut at_edge = false;
    for &i in &selected {
        let x = i % width;
        let y = i / width;
        let value = image[i];
        if value >= peak {
            second = peak;
            peak = value;
        } else if value > second {
            second = value;
        }
        let weight = f64::from(value - found.sky);
        flux += weight;
        mx += x as f64 * weight;
        my += y as f64 * weight;
        if is_clipped(sensor, i, channels) {
            clipped += 1;
        }
        if x == 0 || x == width - 1 || y == 0 || y == height - 1 {
            at_edge = true;
        }
    }
    let brightness = second * 100.0_f32;
    if clipped > 0 {
        return FocusReading {
            detail: None,
            brightness: Some(brightness),
            issue: ISSUE_SATURATED,
        };
    }
    if at_edge || flux <= 0.0 {
        return FocusReading {
            detail: None,
            brightness: Some(brightness),
            issue: ISSUE_NO_SIGNAL,
        };
    }
    let cx = mx / flux;
    let cy = my / flux;
    let ring_count =
        (f64::from(MAX_EDGE as f32).hypot(f64::from(MAX_EDGE as f32)) * 8.0).ceil() as usize + 2;
    let mut rings = vec![0.0_f64; ring_count];
    for &i in &selected {
        let x = i % width;
        let y = i / width;
        let distance = (x as f64 - cx).hypot(y as f64 - cy);
        let ring = (distance * 8.0) as usize;
        if ring < rings.len() {
            rings[ring] += f64::from(image[i] - found.sky);
        }
    }
    let mut enclosed = 0.0_f64;
    for (ring, light) in rings.iter().enumerate() {
        let light = *light;
        if enclosed + light >= flux * 0.5 {
            if light <= 0.0 {
                return FocusReading::no_signal();
            }
            let radius = (ring as f64 + (flux * 0.5 - enclosed) / light) / 8.0;
            return FocusReading::with_detail((2.0 * radius) as f32, brightness);
        }
        enclosed += light;
    }
    FocusReading::no_signal()
}

fn measure_region_quality(
    image: &[f32],
    width: usize,
    height: usize,
    region: Region,
) -> Result<crate::quality::Quality, String> {
    measure_quality(
        image,
        QualityRequest {
            width,
            height,
            channels: 1,
            left: region.left,
            top: region.top,
            roi_width: region.width,
            roi_height: region.height,
            edges: [false; 4],
        },
        || false,
    )
}

fn planet(
    image: &[f32],
    sensor: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    quantum: f32,
    bayer: bool,
) -> Result<FocusReading, String> {
    let mut region = Region {
        left: 0,
        top: 0,
        width,
        height,
    };
    let mut quality = measure_region_quality(image, width, height, region)?;
    if quality.rejection == 1 || quality.rejection == 4 {
        // A small disk in a wide selection can fall below the stacker's 98th percentile.
        if let Some(found) = source(image, width, height, quantum) {
            let selected = component(image, width, height, found);
            let mut left = width;
            let mut right = 0_usize;
            let mut top = height;
            let mut bottom = 0_usize;
            for &i in &selected {
                let x = i % width;
                let y = i / width;
                left = left.min(x);
                right = right.max(x);
                top = top.min(y);
                bottom = bottom.max(y);
            }
            let x0 = left.saturating_sub(6);
            let y0 = top.saturating_sub(6);
            let roi_width = (right + 7).min(width) - x0;
            let roi_height = (bottom + 7).min(height) - y0;
            if selected.len() >= 8
                && roi_width >= 12
                && roi_height >= 12
                && roi_width * roi_height < image.len()
            {
                region = Region {
                    left: x0,
                    top: y0,
                    width: roi_width,
                    height: roi_height,
                };
                quality = measure_region_quality(image, width, height, region)?;
            }
        }
    }
    let bright = highlights(image, sensor, channels, width, region, bayer);
    if quality.rejection == 2 {
        return Ok(bright.saturated());
    }
    if quality.rejection != 0 {
        return Ok(bright.unresolved());
    }
    // Judge clipping against the disk rather than all of the sky surrounding it.
    let lit_samples = quality.target_fraction * (region.width * region.height) as f64;
    if bright.clipped >= 3 && f64::from(bright.clipped) > 0.10 * lit_samples {
        return Ok(bright.saturated());
    }
    let sharpness = 100.0 * quality.sharpness / quality.contrast;
    Ok(FocusReading::with_detail(
        sharpness as f32,
        bright.peak_percent,
    ))
}

fn measure_samples(
    samples: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    bayer: bool,
    valid_bits: i32,
    target: i32,
) -> Result<FocusReading, String> {
    if width == 0
        || height == 0
        || width > MAX_EDGE
        || height > MAX_EDGE
        || width < MIN_EDGE
        || height < MIN_EDGE
        || (channels != 1 && channels != 3)
        || !(1..=16).contains(&valid_bits)
        || !(0..=1).contains(&target)
        || width
            .checked_mul(height)
            .and_then(|pixels| pixels.checked_mul(channels))
            != Some(samples.len())
        || samples.iter().any(|value| !value.is_finite())
    {
        return Err("invalid focus input".to_string());
    }
    let quantum = 1.0_f32 / (((1_u32 << valid_bits as u32) - 1) as f32);
    let image = luminance(samples, width, height, channels, bayer);
    if target == 0 {
        Ok(star(
            &image, samples, width, height, channels, quantum, bayer,
        ))
    } else {
        planet(&image, samples, width, height, channels, quantum, bayer)
    }
}

fn preview_luma16(argb: &[i32], width: usize, height: usize) -> Result<Vec<i8>, String> {
    let count = width
        .checked_mul(height)
        .ok_or_else(|| "invalid preview dimensions".to_string())?;
    if width == 0 || height == 0 || argb.len() < count {
        return Err("invalid preview dimensions".to_string());
    }
    let mut pixels = vec![0_i8; count * 2];
    for (index, &color) in argb.iter().take(count).enumerate() {
        let value = u32::from_ne_bytes(color.to_ne_bytes());
        let red = ((value >> 16) & 0xff) as i32;
        let green = ((value >> 8) & 0xff) as i32;
        let blue = (value & 0xff) as i32;
        let luma = (77 * red + 150 * green + 29 * blue) >> 8;
        // Cap below 65535 so display-stretched white does not count as sensor clipping.
        let encoded = (luma * 65_000) / 255;
        pixels[index * 2] = (encoded & 0xff) as i8;
        pixels[index * 2 + 1] = ((encoded >> 8) & 0xff) as i8;
    }
    Ok(pixels)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_FocusMeterNative_measure(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    samples_array: JFloatArray<'_>,
    result_array: JDoubleArray<'_>,
    width: jint,
    height: jint,
    channels: jint,
    bayer: jboolean,
    valid_bits: jint,
    target: jint,
) -> jint {
    let Ok(width) = usize::try_from(width) else {
        return INVALID_INPUT;
    };
    let Ok(height) = usize::try_from(height) else {
        return INVALID_INPUT;
    };
    let Ok(channels) = usize::try_from(channels) else {
        return INVALID_INPUT;
    };
    let samples = match unsafe { env.get_array_elements(&samples_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values.iter().copied().collect::<Vec<f32>>(),
        Err(_) => return INVALID_INPUT,
    };
    let reading = catch_unwind(AssertUnwindSafe(|| {
        measure_samples(
            &samples,
            width,
            height,
            channels,
            bayer != 0,
            valid_bits,
            target,
        )
    }));
    let reading = match reading {
        Ok(Ok(reading)) => reading,
        Ok(Err(_)) => return INVALID_INPUT,
        Err(_) => return NATIVE_PANIC,
    };
    let mut result = match unsafe { env.get_array_elements(&result_array, ReleaseMode::CopyBack) } {
        Ok(values) if values.len() >= 4 => values,
        _ => return INVALID_INPUT,
    };
    result[0] = reading.detail.map_or(f64::NAN, f64::from);
    result[1] = reading.brightness.map_or(f64::NAN, f64::from);
    result[2] = f64::from(reading.issue);
    result[3] = 0.0;
    0
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_FocusMeterNative_previewLuma16(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    argb_array: JIntArray<'_>,
    width: jint,
    height: jint,
) -> jbyteArray {
    let Ok(width) = usize::try_from(width) else {
        return ptr::null_mut();
    };
    let Ok(height) = usize::try_from(height) else {
        return ptr::null_mut();
    };
    let argb = match unsafe { env.get_array_elements(&argb_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values.iter().copied().collect::<Vec<i32>>(),
        Err(_) => return ptr::null_mut(),
    };
    let output = match catch_unwind(AssertUnwindSafe(|| preview_luma16(&argb, width, height))) {
        Ok(Ok(output)) => output,
        Ok(Err(message)) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", message);
            return ptr::null_mut();
        }
        Err(_) => {
            let _ = env.throw_new(
                "java/lang/IllegalStateException",
                "preview conversion failed",
            );
            return ptr::null_mut();
        }
    };
    let array: JByteArray<'_> = match env.new_byte_array(output.len() as jsize) {
        Ok(array) => array,
        Err(_) => return ptr::null_mut(),
    };
    if env.set_byte_array_region(&array, 0, &output).is_err() {
        return ptr::null_mut();
    }
    array.into_raw()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn mono8(width: usize, height: usize, value: impl Fn(usize, usize) -> f64) -> Vec<f32> {
        (0..width * height)
            .map(|index| {
                let x = index % width;
                let y = index / width;
                ((value(x, y) + 0.5).floor().clamp(0.0, 255.0) as f32) / 255.0_f32
            })
            .collect()
    }

    #[test]
    fn star_hfd_matches_focus_meter_golden_values() {
        let region = Region {
            left: 48,
            top: 18,
            width: 40,
            height: 50,
        };
        for (sigma, expected_hfd, expected_brightness) in [
            (2.0_f64, 4.770_833_5_f32, 60.000_004_f32),
            (4.0_f64, 9.145_f32, 17.254_902_f32),
        ] {
            let full = mono8(96, 96, |x, y| {
                let flux = 620.0 / (sigma * sigma)
                    * (-((x as f64 - 64.3).powi(2) + (y as f64 - 42.4).powi(2))
                        / (2.0 * sigma * sigma))
                        .exp();
                let other = 248.0
                    * (-((x as f64 - 18.0).powi(2) + (y as f64 - 40.0).powi(2))
                        / (2.0 * 1.9_f64 * 1.9))
                        .exp();
                6.0 + flux + other
            });
            let mut cropped = Vec::with_capacity(region.width * region.height);
            for y in region.top..region.bottom() {
                for x in region.left..region.right() {
                    cropped.push(full[y * 96 + x]);
                }
            }
            let reading = measure_samples(&cropped, region.width, region.height, 1, false, 8, 0)
                .expect("star reading");
            assert_eq!(reading.issue, ISSUE_NONE);
            assert!(
                (reading.detail.expect("hfd") - expected_hfd).abs() < 0.03,
                "hfd {} vs {}",
                reading.detail.expect("hfd"),
                expected_hfd
            );
            assert!(
                (reading.brightness.expect("brightness") - expected_brightness).abs() < 0.05,
                "brightness {} vs {}",
                reading.brightness.expect("brightness"),
                expected_brightness
            );
        }
    }

    #[test]
    fn preview_luma16_preserves_channel_weights_and_clip_cap() {
        let colors = [
            0x0011_2233_i32,
            0x00ff_0000_i32,
            0x0000_ff00_i32,
            0x0000_00ff_i32,
            0x00ff_ffff_i32,
        ];
        let output = preview_luma16(&colors, colors.len(), 1).expect("luma");
        let values: Vec<u16> = output
            .chunks_exact(2)
            .map(|pair| u16::from_le_bytes([pair[0] as u8, pair[1] as u8]))
            .collect();
        // Kotlin: luma = (77 * red + 150 * green + 29 * blue) ushr 8
        let luma = (77 * 0x11 + 150 * 0x22 + 29 * 0x33) >> 8;
        assert_eq!(values[0], ((luma * 65_000) / 255) as u16);
        assert_eq!(values[1], 19_372);
        assert_eq!(values[2], 37_980);
        assert_eq!(values[3], 7_137);
        assert_eq!(values[4], 65_000);
    }
}
