use crate::guide_stars::{FrameInfo, Star, raw_value};

pub const HEADER_LENGTH: usize = 14;

#[derive(Clone, Copy, Debug)]
struct OrderedFlux {
    radius: f32,
    flux: f32,
    index: usize,
}

pub fn measure_profile(
    data: &[u8],
    info: FrameInfo,
    star: Star,
    saturation_level: Option<i32>,
) -> Result<Option<Vec<f64>>, String> {
    if !star.x.is_finite()
        || !star.y.is_finite()
        || star.x < 0.0
        || star.y < 0.0
        || star.x >= info.width as f32
        || star.y >= info.height as f32
    {
        return Ok(None);
    }
    let required = info
        .width
        .checked_mul(info.height)
        .and_then(|value| value.checked_mul(info.bytes_per_pixel))
        .ok_or_else(|| "Guide frame dimensions overflow".to_string())?;
    if data.len() < required {
        return Ok(None);
    }
    let radius = 12_i32;
    let center_x = round_f32(star.x);
    let center_y = round_f32(star.y);
    let x0 = (center_x - radius).max(0);
    let y0 = (center_y - radius).max(0);
    let x1 = (center_x + radius).min(info.width as i32 - 1);
    let y1 = (center_y + radius).min(info.height as i32 - 1);
    let width = usize::try_from(x1 - x0 + 1).map_err(|_| "Invalid guide profile width")?;
    let height = usize::try_from(y1 - y0 + 1).map_err(|_| "Invalid guide profile height")?;
    let capacity = width
        .checked_mul(height)
        .ok_or_else(|| "Guide profile dimensions overflow".to_string())?;
    let phase_count = if info.bayer { 4 } else { 1 };
    let border_capacity = if info.bayer {
        width.div_ceil(2) * height.div_ceil(2)
    } else {
        capacity
    };
    let mut border = vec![vec![0.0_f32; border_capacity]; phase_count];
    let mut border_counts = vec![0_usize; phase_count];
    let mut pixels = vec![0.0_f32; capacity];
    let mut peak = 0.0_f32;
    for y in y0..=y1 {
        for x in x0..=x1 {
            let value = raw_value(data, info, x, y) as f32;
            pixels[(y - y0) as usize * width + (x - x0) as usize] = value;
            peak = peak.max(value);
            if (x as f32 - star.x).hypot(y as f32 - star.y) >= 10.0 {
                let index = phase(x, y, info.bayer);
                border[index][border_counts[index]] = value;
                border_counts[index] += 1;
            }
        }
    }
    if border_counts.contains(&0) {
        return Ok(None);
    }
    let mut backgrounds = vec![0.0_f32; phase_count];
    for index in 0..phase_count {
        let values = &mut border[index][..border_counts[index]];
        values.sort_by(|left, right| left.total_cmp(right));
        let median = values[values.len() / 2];
        let mut deviations: Vec<f32> = values.iter().map(|value| (value - median).abs()).collect();
        deviations.sort_by(|left, right| left.total_cmp(right));
        let tolerance = 1.0_f32.max(deviations[deviations.len() / 2] * 1.4826 * 3.0);
        let mut sum = 0.0_f64;
        let mut kept = 0_usize;
        for value in values.iter() {
            if (value - median).abs() <= tolerance {
                sum += f64::from(*value);
                kept += 1;
            }
        }
        backgrounds[index] = (sum / kept as f64) as f32;
    }
    let background = backgrounds.iter().sum::<f32>() / phase_count as f32;
    let mut radial = vec![0.0_f32; radius as usize + 1];
    let mut counts = vec![0_i32; radius as usize + 1];
    let mut ordered = Vec::with_capacity(capacity);
    let mut energy_bins = vec![0.0_f64; radius as usize + 1];
    let mut total_flux = 0.0_f64;
    for y in y0..=y1 {
        for x in x0..=x1 {
            let r = (x as f32 - star.x).hypot(y as f32 - star.y);
            if r > radius as f32 {
                continue;
            }
            let flux = pixels[(y - y0) as usize * width + (x - x0) as usize]
                - backgrounds[phase(x, y, info.bayer)];
            let index = ordered.len();
            ordered.push(OrderedFlux {
                radius: r,
                flux,
                index,
            });
            total_flux += f64::from(flux);
            energy_bins[r.ceil() as usize] += f64::from(flux);
            let bin = r as usize;
            radial[bin] += flux;
            counts[bin] += 1;
        }
    }
    let total = total_flux as f32;
    if total <= 0.0 {
        return Ok(None);
    }
    ordered.sort_by(|left, right| {
        left.radius
            .to_bits()
            .cmp(&right.radius.to_bits())
            .then_with(|| left.index.cmp(&right.index))
    });
    let mut sum = 0.0_f32;
    let mut hfr = 0.0_f32;
    let mut previous_radius = 0.0_f32;
    for sample in &ordered {
        if sample.flux > 0.0 && sum + sample.flux >= total / 2.0 {
            hfr = previous_radius
                + (sample.radius - previous_radius) * (total / 2.0 - sum) / sample.flux;
            break;
        }
        sum += sample.flux;
        previous_radius = sample.radius;
    }
    let mut enclosed = 0.0_f64;
    let mut energies = Vec::with_capacity(radius as usize + 1);
    let mut energy = 0.0_f32;
    for value in energy_bins {
        enclosed += value;
        energy = energy.max((enclosed as f32 / total).clamp(0.0, 1.0));
        energies.push(energy);
    }
    if let Some(last) = energies.last_mut() {
        *last = 1.0;
    }
    let nominal = (1_i32 << info.native_bits) - 1;
    let maximum = saturation_level.unwrap_or(if peak > nominal as f32 {
        65535
    } else {
        nominal
    });
    let row = round_f32(star.y).clamp(y0, y1);
    let column = round_f32(star.x).clamp(x0, x1);
    let radial_intensity: Vec<f32> = radial
        .iter()
        .zip(&counts)
        .map(|(value, count)| value / (*count).max(1) as f32)
        .collect();
    let horizontal_offsets: Vec<f32> = (x0..=x1).map(|x| x as f32 - star.x).collect();
    let horizontal_intensity: Vec<f32> = (x0..=x1)
        .map(|x| pixels[(row - y0) as usize * width + (x - x0) as usize])
        .collect();
    let vertical_offsets: Vec<f32> = (y0..=y1).map(|y| y as f32 - star.y).collect();
    let vertical_intensity: Vec<f32> = (y0..=y1)
        .map(|y| pixels[(y - y0) as usize * width + (column - x0) as usize])
        .collect();
    let saturated = star.saturated || peak >= maximum as f32 - 1.0_f32.max(maximum as f32 / 1000.0);

    let mut result = Vec::with_capacity(
        HEADER_LENGTH
            + pixels.len()
            + radial_intensity.len()
            + energies.len()
            + horizontal_offsets.len()
            + horizontal_intensity.len()
            + vertical_offsets.len()
            + vertical_intensity.len(),
    );
    result.extend_from_slice(&[
        width as f64,
        height as f64,
        f64::from(hfr),
        f64::from(total),
        f64::from(peak),
        f64::from(background),
        f64::from(maximum),
        if saturated { 1.0 } else { 0.0 },
        if info.bayer { 1.0 } else { 0.0 },
        pixels.len() as f64,
        radial_intensity.len() as f64,
        energies.len() as f64,
        horizontal_offsets.len() as f64,
        vertical_offsets.len() as f64,
    ]);
    result.extend(pixels.iter().map(|value| f64::from(*value)));
    result.extend(radial_intensity.iter().map(|value| f64::from(*value)));
    result.extend(energies.iter().map(|value| f64::from(*value)));
    result.extend(horizontal_offsets.iter().map(|value| f64::from(*value)));
    result.extend(horizontal_intensity.iter().map(|value| f64::from(*value)));
    result.extend(vertical_offsets.iter().map(|value| f64::from(*value)));
    result.extend(vertical_intensity.iter().map(|value| f64::from(*value)));
    Ok(Some(result))
}

fn phase(x: i32, y: i32, bayer: bool) -> usize {
    if bayer {
        ((y & 1) * 2 + (x & 1)) as usize
    } else {
        0
    }
}

fn round_f32(value: f32) -> i32 {
    (value + 0.5).floor() as i32
}

pub fn render_star_view(
    width: usize,
    height: usize,
    pixels: &[f32],
    bayer: bool,
    raw: bool,
    scale: i32,
) -> Result<(Vec<f32>, usize, usize), String> {
    if width == 0 || height == 0 {
        return Ok((Vec::new(), 0, 0));
    }
    let count = width
        .checked_mul(height)
        .ok_or_else(|| "Guide profile dimensions overflow".to_string())?;
    if pixels.len() < count {
        return Err("Guide profile data is truncated".into());
    }
    let source = if bayer {
        let columns = width.min(2);
        let rows = height.min(2);
        let mut values = vec![0.0_f32; count];
        for (index, result) in values.iter_mut().enumerate() {
            let x = (index % width / 2 * 2).min(width - columns);
            let y = (index / width / 2 * 2).min(height - rows);
            let mut sum = 0.0_f32;
            for dy in 0..rows {
                for dx in 0..columns {
                    sum += pixels[(y + dy) * width + x + dx];
                }
            }
            *result = sum / (columns * rows) as f32;
        }
        values
    } else {
        pixels[..count].to_vec()
    };
    let factor = scale.max(1) as usize;
    let out_width = width
        .checked_mul(factor)
        .ok_or_else(|| "Guide view dimensions overflow".to_string())?;
    let out_height = height
        .checked_mul(factor)
        .ok_or_else(|| "Guide view dimensions overflow".to_string())?;
    let mut output = vec![0.0_f32; out_width * out_height];
    if raw {
        for y in 0..out_height {
            for x in 0..out_width {
                output[y * out_width + x] = source[(y / factor) * width + x / factor];
            }
        }
        return Ok((output, out_width, out_height));
    }
    for y in 0..out_height {
        let source_y =
            (((y as f32 + 0.5) / factor as f32) - 0.5).clamp(0.0, height.saturating_sub(1) as f32);
        let y0 = (source_y.floor() as usize).min(height - 1);
        let y1 = (y0 + 1).min(height - 1);
        let fy = source_y - y0 as f32;
        for x in 0..out_width {
            let source_x = (((x as f32 + 0.5) / factor as f32) - 0.5)
                .clamp(0.0, width.saturating_sub(1) as f32);
            let x0 = (source_x.floor() as usize).min(width - 1);
            let x1 = (x0 + 1).min(width - 1);
            let fx = source_x - x0 as f32;
            let top = source[y0 * width + x0] * (1.0 - fx) + source[y0 * width + x1] * fx;
            let bottom = source[y1 * width + x0] * (1.0 - fx) + source[y1 * width + x1] * fx;
            output[y * out_width + x] = top * (1.0 - fy) + bottom * fy;
        }
    }
    Ok((output, out_width, out_height))
}

#[cfg(test)]
mod tests {
    use super::measure_profile;
    use crate::guide_stars::{FrameInfo, SampleLayout, Star};

    #[test]
    fn gaussian_profile_is_measured_from_the_raw_support() {
        let size = 64;
        let data: Vec<u8> = (0..size * size)
            .map(|index| {
                let x = (index % size) as i32 - 32;
                let y = (index / size) as i32 - 32;
                (10.0 + 180.0 * (-((x * x + y * y) as f64) / 8.0).exp()) as u8
            })
            .collect();
        let info = FrameInfo {
            width: size,
            height: size,
            bytes_per_pixel: 1,
            native_bits: 8,
            bayer: false,
            layout: SampleLayout::Mono8,
        };
        let star = Star {
            x: 32.0,
            y: 32.0,
            snr: 20.0,
            flux: 100.0,
            radius: 2.0,
            saturated: false,
            hfd: 3.0,
            peak_fraction: 0.7,
        };
        let profile = measure_profile(&data, info, star, None)
            .unwrap()
            .expect("profile");
        assert!((profile[2] - 2.35).abs() < 0.3);
        assert!((profile[4] - 190.0).abs() < 0.01);
    }
}
