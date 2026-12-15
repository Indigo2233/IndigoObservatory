use std::cmp::Ordering;

#[derive(Clone, Copy, Debug)]
pub struct Parameters {
    pub preset: u32,
    pub black_point: f64,
    pub white_point: f64,
    pub midtone: f64,
    pub curve: f64,
    pub brightness: f64,
    pub local_contrast: f64,
    pub highlight_compression: f64,
    pub sharpening: f64,
    pub auto_white_balance: bool,
    pub red_balance: f64,
    pub blue_balance: f64,
    pub saturation: f64,
    pub stretch_enabled: bool,
    pub white_balance_enabled: bool,
    pub saturation_enabled: bool,
    pub display_version: u32,
}

impl Parameters {
    pub fn validate(self) -> Result<(), String> {
        if !(0..=2).contains(&self.preset)
            || !self.white_point.is_finite()
            || !self.black_point.is_finite()
            || self.white_point <= self.black_point
            || !(0.01..=0.99).contains(&self.midtone)
            || !(0.0..=200.0).contains(&self.curve)
            || !(0.05..=8.0).contains(&self.brightness)
            || !(0.0..=2.0).contains(&self.sharpening)
            || !(0.0..=1.0).contains(&self.local_contrast)
            || !(0.0..=1.0).contains(&self.highlight_compression)
            || !(0.25..=4.0).contains(&self.red_balance)
            || !(0.25..=4.0).contains(&self.blue_balance)
            || !(0.0..=2.0).contains(&self.saturation)
            || !(1..=3).contains(&self.display_version)
        {
            return Err("Invalid stack display parameters".into());
        }
        Ok(())
    }
}

#[derive(Default)]
pub struct BackgroundCorrection {
    pub coefficients: Vec<[f64; 6]>,
    pub anchors: Vec<f64>,
    pub strength: f64,
}

impl BackgroundCorrection {
    pub fn validate(&self, channels: usize) -> Result<(), String> {
        if self.coefficients.is_empty() && self.anchors.is_empty() {
            return Ok(());
        }
        if self.coefficients.len() != channels || self.anchors.len() != channels {
            return Err("Invalid background correction channel count".into());
        }
        if !self.strength.is_finite()
            || self
                .coefficients
                .iter()
                .flatten()
                .chain(self.anchors.iter())
                .any(|value| !value.is_finite())
        {
            return Err("Invalid background correction values".into());
        }
        Ok(())
    }

    fn has_correction(&self) -> bool {
        !self.coefficients.is_empty()
    }
}

#[derive(Clone, Copy)]
struct Pixel {
    values: [f32; 3],
}

fn corrected_pixel(
    source: &[f32],
    pixel: usize,
    width: usize,
    height: usize,
    channels: usize,
    background: &BackgroundCorrection,
) -> Pixel {
    let has_correction = background.has_correction();
    let x = pixel % width;
    let y = pixel / width;
    let background_x = if has_correction {
        2.0 * (x as f64 + 0.5) / width as f64 - 1.0
    } else {
        0.0
    };
    let background_y = if has_correction {
        2.0 * (y as f64 + 0.5) / height as f64 - 1.0
    } else {
        0.0
    };
    let mut values = [0.0_f32; 3];
    for channel in 0..channels {
        let source_value = source[pixel * channels + channel];
        values[channel] = if has_correction {
            let coefficient = background.coefficients[channel];
            let model = coefficient[0]
                + coefficient[1] * background_x
                + coefficient[2] * background_y
                + coefficient[3] * background_x * background_x
                + coefficient[4] * background_x * background_y
                + coefficient[5] * background_y * background_y;
            (f64::from(source_value) - background.strength * (model - background.anchors[channel]))
                as f32
        } else {
            source_value
        };
    }
    Pixel { values }
}

fn balanced_luminance(pixel: Pixel, channels: usize, gains: [f64; 3]) -> f64 {
    if channels == 1 {
        f64::from(pixel.values[0])
    } else {
        f64::from(pixel.values[0]) * gains[0] * 0.2126
            + f64::from(pixel.values[1]) * gains[1] * 0.7152
            + f64::from(pixel.values[2]) * gains[2] * 0.0722
    }
}

fn compare_java_f64(left: f64, right: f64) -> Ordering {
    if left < right {
        Ordering::Less
    } else if left > right {
        Ordering::Greater
    } else {
        match (left.is_nan(), right.is_nan()) {
            (true, true) => Ordering::Equal,
            (true, false) => Ordering::Greater,
            (false, true) => Ordering::Less,
            (false, false) => (left.to_bits() as i64).cmp(&(right.to_bits() as i64)),
        }
    }
}

fn compare_java_f32(left: f32, right: f32) -> Ordering {
    if left < right {
        Ordering::Less
    } else if left > right {
        Ordering::Greater
    } else {
        match (left.is_nan(), right.is_nan()) {
            (true, true) => Ordering::Equal,
            (true, false) => Ordering::Greater,
            (false, true) => Ordering::Less,
            (false, false) => (left.to_bits() as i32).cmp(&(right.to_bits() as i32)),
        }
    }
}

fn java_max_f64(left: f64, right: f64) -> f64 {
    if left.is_nan() || right.is_nan() {
        f64::NAN
    } else if left < right {
        right
    } else if left > right {
        left
    } else if left == 0.0 && right == 0.0 {
        if left.is_sign_negative() && right.is_sign_negative() {
            -0.0
        } else {
            0.0
        }
    } else {
        left
    }
}

fn java_min_f64(left: f64, right: f64) -> f64 {
    if left.is_nan() || right.is_nan() {
        f64::NAN
    } else if left > right {
        right
    } else if left < right {
        left
    } else if left == 0.0 && right == 0.0 {
        if left.is_sign_negative() || right.is_sign_negative() {
            -0.0
        } else {
            0.0
        }
    } else {
        left
    }
}

fn coerce_at_least_zero(value: f64) -> f64 {
    if value < 0.0 { 0.0 } else { value }
}

fn coerce_at_most_one(value: f64) -> f64 {
    if value > 1.0 { 1.0 } else { value }
}

fn median(mut values: Vec<f64>) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    values.sort_by(|left, right| compare_java_f64(*left, *right));
    if values.len().is_multiple_of(2) {
        (values[values.len() / 2 - 1] + values[values.len() / 2]) / 2.0
    } else {
        values[values.len() / 2]
    }
}

fn coerce_in_java(value: f64, minimum: f64, maximum: f64) -> f64 {
    let lower = if value < minimum { minimum } else { value };
    if lower > maximum { maximum } else { lower }
}

fn median_f32(values: &mut [f32]) -> f32 {
    values.sort_by(|left, right| compare_java_f32(*left, *right));
    if values.len().is_multiple_of(2) {
        ((f64::from(values[values.len() / 2 - 1]) + f64::from(values[values.len() / 2])) * 0.5)
            as f32
    } else {
        values[values.len() / 2]
    }
}

fn white_balance(
    source: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    parameters: Parameters,
    background: &BackgroundCorrection,
    mut cancelled: impl FnMut() -> bool,
) -> Result<[f64; 3], String> {
    if !parameters.white_balance_enabled {
        return Ok([1.0; 3]);
    }
    let mut gains = [parameters.red_balance, 1.0, parameters.blue_balance];
    if !parameters.auto_white_balance || channels != 3 {
        return Ok(gains);
    }
    let count = width
        .checked_mul(height)
        .ok_or_else(|| "Stack image dimensions overflow".to_string())?;
    let stride = (count / 20_000).max(1);
    let mut levels = Vec::with_capacity(count / stride + 1);
    for pixel in (0..count).step_by(stride) {
        if pixel / stride % 1024 == 0 && cancelled() {
            return Err("White balance cancelled".into());
        }
        let corrected = corrected_pixel(source, pixel, width, height, channels, background);
        let level = balanced_luminance(corrected, channels, [1.0; 3]);
        if parameters.display_version == 1 || level.is_finite() && level > 0.0 {
            levels.push(level);
        }
    }
    if levels.len() < 16 {
        return Ok(gains);
    }
    levels.sort_by(|left, right| compare_java_f64(*left, *right));
    let low = levels[(levels.len() as f64 * 0.30) as usize];
    let high_fraction = if parameters.display_version == 1 {
        0.95
    } else {
        0.70
    };
    let high = levels[(levels.len() as f64 * high_fraction) as usize];
    let mut red_ratios = Vec::new();
    let mut blue_ratios = Vec::new();
    for pixel in (0..count).step_by(stride) {
        if pixel / stride % 1024 == 0 && cancelled() {
            return Err("White balance cancelled".into());
        }
        let corrected = corrected_pixel(source, pixel, width, height, channels, background);
        let red = f64::from(corrected.values[0]);
        let green = f64::from(corrected.values[1]);
        let blue = f64::from(corrected.values[2]);
        let level = red * 0.2126 + green * 0.7152 + blue * 0.0722;
        let floor: f64 = if parameters.display_version == 1 {
            0.0001
        } else {
            1e-8
        };
        let above_low = if parameters.display_version == 1 {
            level > java_max_f64(floor, low)
        } else {
            level >= java_max_f64(floor, low)
        };
        if above_low
            && level <= high
            && red.is_finite()
            && green.is_finite()
            && blue.is_finite()
            && java_max_f64(java_max_f64(red, green), blue) < 0.95
            && java_min_f64(java_min_f64(red, green), blue) > floor
        {
            red_ratios.push(green / red);
            blue_ratios.push(green / blue);
        }
    }
    if red_ratios.len() >= 16 {
        gains[0] *= median(red_ratios).clamp(0.5, 2.0);
        gains[2] *= median(blue_ratios).clamp(0.5, 2.0);
    }
    Ok(gains)
}

fn blur(
    input: &[f32],
    width: usize,
    height: usize,
    radius: usize,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Vec<f32>, String> {
    let mut horizontal = vec![0.0_f32; input.len()];
    let mut output = vec![0.0_f32; input.len()];
    let divisor = (radius * 2 + 1) as f64;
    for y in 0..height {
        if cancelled() {
            return Err("Detail filter cancelled".into());
        }
        let row = y * width;
        let mut sum = 0.0_f64;
        for offset in 0..=radius * 2 {
            sum += f64::from(input[row + offset.saturating_sub(radius).min(width - 1)]);
        }
        for x in 0..width {
            horizontal[row + x] = (sum / divisor) as f32;
            let remove = x.saturating_sub(radius).min(width - 1);
            let add = (x + radius + 1).min(width - 1);
            sum -= f64::from(input[row + remove]);
            sum += f64::from(input[row + add]);
        }
    }
    let mut vertical_sums = vec![0.0_f64; width];
    for offset in 0..=radius * 2 {
        let y = offset.saturating_sub(radius).min(height - 1);
        for x in 0..width {
            vertical_sums[x] += f64::from(horizontal[y * width + x]);
        }
    }
    for y in 0..height {
        if y % 32 == 0 && cancelled() {
            return Err("Detail filter cancelled".into());
        }
        for x in 0..width {
            output[y * width + x] = (vertical_sums[x] / divisor) as f32;
        }
        let remove = y.saturating_sub(radius).min(height - 1);
        let add = (y + radius + 1).min(height - 1);
        for x in 0..width {
            vertical_sums[x] -= f64::from(horizontal[remove * width + x]);
            vertical_sums[x] += f64::from(horizontal[add * width + x]);
        }
    }
    Ok(output)
}

struct Multiscale {
    width: usize,
    height: usize,
    background: Vec<f32>,
    structure: Vec<f32>,
    noise: f64,
}

impl Multiscale {
    fn sample(plane: &[f32], width: usize, height: usize, x: f64, y: f64) -> f64 {
        let grid_x = (x * (width - 1) as f64).clamp(0.0, (width - 1) as f64);
        let grid_y = (y * (height - 1) as f64).clamp(0.0, (height - 1) as f64);
        let x0 = grid_x as usize;
        let y0 = grid_y as usize;
        let x1 = (x0 + 1).min(width - 1);
        let y1 = (y0 + 1).min(height - 1);
        let fraction_x = grid_x - x0 as f64;
        let fraction_y = grid_y - y0 as f64;
        let top = f64::from(plane[y0 * width + x0])
            + (f64::from(plane[y0 * width + x1]) - f64::from(plane[y0 * width + x0])) * fraction_x;
        let bottom = f64::from(plane[y1 * width + x0])
            + (f64::from(plane[y1 * width + x1]) - f64::from(plane[y1 * width + x0])) * fraction_x;
        top + (bottom - top) * fraction_y
    }
}

fn build_multiscale(
    source: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    gains: [f64; 3],
    background: &BackgroundCorrection,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Option<Multiscale>, String> {
    let longest = width.max(height);
    let grid_width = 24.max(width * 320 / longest);
    let grid_height = 24.max(height * 320 / longest);
    let count = grid_width * grid_height;
    let mut luminance = vec![0.0_f32; count];
    let mut valid = vec![false; count];
    for grid_y in 0..grid_height {
        if grid_y % 16 == 0 && cancelled() {
            return Err("Multiscale stretch cancelled".into());
        }
        for grid_x in 0..grid_width {
            let source_x = (((grid_x as f64 + 0.5) * width as f64 / grid_width as f64) as usize)
                .min(width - 1);
            let source_y = (((grid_y as f64 + 0.5) * height as f64 / grid_height as f64) as usize)
                .min(height - 1);
            let pixel = source_y * width + source_x;
            let corrected = corrected_pixel(source, pixel, width, height, channels, background);
            let value = balanced_luminance(corrected, channels, gains);
            if value.is_finite() {
                luminance[grid_y * grid_width + grid_x] = value as f32;
                valid[grid_y * grid_width + grid_x] = true;
            }
        }
    }
    if valid.iter().filter(|value| **value).count() < 16.max(count / 2) {
        return Ok(None);
    }
    let radius = 3_usize;
    let mut background_plane = vec![0.0_f32; count];
    let mut scratch = vec![0.0_f32; (radius * 2 + 1) * (radius * 2 + 1)];
    for grid_y in 0..grid_height {
        for grid_x in 0..grid_width {
            if grid_x == 0 && cancelled() {
                return Err("Multiscale stretch cancelled".into());
            }
            let mut used = 0;
            for offset_y in -(radius as isize)..=radius as isize {
                for offset_x in -(radius as isize)..=radius as isize {
                    let x = (grid_x as isize + offset_x).clamp(0, grid_width as isize - 1) as usize;
                    let y =
                        (grid_y as isize + offset_y).clamp(0, grid_height as isize - 1) as usize;
                    if valid[y * grid_width + x] {
                        scratch[used] = luminance[y * grid_width + x];
                        used += 1;
                    }
                }
            }
            background_plane[grid_y * grid_width + grid_x] = if used == 0 {
                0.0
            } else {
                median_f32(&mut scratch[..used])
            };
        }
    }
    let mut structure = vec![0.0_f32; count];
    for grid_y in 0..grid_height {
        for grid_x in 0..grid_width {
            let mut used = 0;
            for offset_y in -1_isize..=1 {
                for offset_x in -1_isize..=1 {
                    let x = (grid_x as isize + offset_x).clamp(0, grid_width as isize - 1) as usize;
                    let y =
                        (grid_y as isize + offset_y).clamp(0, grid_height as isize - 1) as usize;
                    scratch[used] = background_plane[y * grid_width + x];
                    used += 1;
                }
            }
            let index = grid_y * grid_width + grid_x;
            structure[index] = background_plane[index] - median_f32(&mut scratch[..used]);
        }
    }
    let mut samples = Vec::with_capacity(count / 4);
    for grid_y in (1..grid_height.saturating_sub(1)).step_by(2) {
        for grid_x in (1..grid_width.saturating_sub(1)).step_by(2) {
            let index = grid_y * grid_width + grid_x;
            let center = f64::from(luminance[index]);
            let left = f64::from(luminance[index - 1]);
            let right = f64::from(luminance[index + 1]);
            let up = f64::from(luminance[index - grid_width]);
            let down = f64::from(luminance[index + grid_width]);
            samples.push(
                ((center - left).abs()
                    + (center - right).abs()
                    + (center - up).abs()
                    + (center - down).abs())
                    / 4.0,
            );
        }
    }
    Ok(Some(Multiscale {
        width: grid_width,
        height: grid_height,
        background: background_plane,
        structure,
        noise: median(samples) / 0.9538726,
    }))
}

fn compress_highlights(value: f64, strength: f64) -> f64 {
    if strength <= 0.0 {
        return value.clamp(0.0, 1.0);
    }
    let knee = 1.0 - strength;
    if value <= knee {
        return coerce_at_least_zero(value);
    }
    knee + strength * (value - knee) / (value - knee + strength)
}

fn map_normalized_tone(normalized: f64, parameters: Parameters, curve_norm: f64) -> f64 {
    let mut mapped = if parameters.curve > 0.0 {
        (parameters.curve * normalized).asinh() / curve_norm
    } else {
        normalized
    };
    let display_shoulder = if parameters.display_version >= 3 {
        java_max_f64(parameters.highlight_compression, 0.58)
    } else {
        parameters.highlight_compression
    };
    if parameters.display_version == 2 {
        mapped = compress_highlights(mapped, display_shoulder);
    }
    let midtone = parameters.midtone;
    if mapped > 0.0 && mapped < 1.0 {
        mapped = ((midtone - 1.0) * mapped) / ((2.0 * midtone - 1.0) * mapped - midtone);
    }
    if mapped > 0.0 && mapped < 1.0 {
        let complement = 1.0 - mapped;
        mapped = 1.0
            - if parameters.brightness == 1.0 {
                complement
            } else {
                complement.powf(parameters.brightness)
            };
    }
    if parameters.display_version >= 3 {
        return compress_highlights(mapped, display_shoulder);
    }
    if parameters.display_version == 2 {
        return mapped;
    }
    let shoulder = parameters.highlight_compression;
    (1.0 - shoulder) * mapped + shoulder * (1.0 - (-2.0 * mapped).exp()) / (1.0 - (-2.0_f64).exp())
}

fn map_tone(value: f64, parameters: Parameters, curve_norm: f64) -> f64 {
    let mut mapped = value.clamp(0.0, 1.0);
    if parameters.stretch_enabled {
        mapped =
            (value - parameters.black_point) / (parameters.white_point - parameters.black_point);
        mapped = coerce_at_least_zero(mapped);
        if parameters.display_version == 1 {
            mapped = coerce_at_most_one(mapped);
        }
        mapped = map_normalized_tone(mapped, parameters, curve_norm);
    }
    mapped.clamp(0.0, 1.0)
}

fn multiscale_remap(
    value: f64,
    x: f64,
    y: f64,
    model: &Multiscale,
    parameters: Parameters,
    range: f64,
) -> f64 {
    let background = Multiscale::sample(&model.background, model.width, model.height, x, y);
    let midscale = Multiscale::sample(&model.structure, model.width, model.height, x, y);
    let coarse = background - midscale;
    let fine = value - background;
    let gate = java_max_f64(model.noise * 3.5, range * 0.001);
    let excess = java_max_f64(fine.abs() - gate, 0.0);
    let gated_fine = fine.signum() * excess * excess / (excess + gate);
    let (mid_gain, fine_gain) = if parameters.preset == 1 {
        (1.25, 0.55)
    } else {
        (1.65, 0.85)
    };
    coarse + midscale * mid_gain + gated_fine * fine_gain
}

#[allow(clippy::too_many_arguments)]
pub fn process(
    source: &[f32],
    output: &mut [f32],
    width: usize,
    height: usize,
    channels: usize,
    parameters: Parameters,
    background: &BackgroundCorrection,
    mut cancelled: impl FnMut() -> bool,
) -> Result<[f64; 3], String> {
    if width == 0 || height == 0 || !matches!(channels, 1 | 3) {
        return Err("Invalid stack image geometry".into());
    }
    parameters.validate()?;
    background.validate(channels)?;
    let pixel_count = width
        .checked_mul(height)
        .ok_or_else(|| "Stack image dimensions overflow".to_string())?;
    let sample_count = pixel_count
        .checked_mul(channels)
        .ok_or_else(|| "Stack image sample count overflow".to_string())?;
    if source.len() < sample_count || output.len() < sample_count {
        return Err("Stack image buffer is truncated".into());
    }
    if cancelled() {
        return Err("Processing cancelled".into());
    }
    let gains = white_balance(
        source,
        width,
        height,
        channels,
        parameters,
        background,
        &mut cancelled,
    )?;
    let filters =
        parameters.preset != 0 && (parameters.sharpening > 0.0 || parameters.local_contrast > 0.0);
    let luma = if filters {
        let mut values = vec![0.0_f32; pixel_count];
        for (pixel, destination) in values.iter_mut().enumerate().take(pixel_count) {
            if pixel % 32_768 == 0 && cancelled() {
                return Err("Stretch cancelled".into());
            }
            let corrected = corrected_pixel(source, pixel, width, height, channels, background);
            *destination = balanced_luminance(corrected, channels, gains) as f32;
        }
        Some(values)
    } else {
        None
    };
    let detail_blur = if filters && parameters.sharpening > 0.0 {
        Some(blur(
            luma.as_ref().expect("filter luminance"),
            width,
            height,
            1,
            &mut cancelled,
        )?)
    } else {
        None
    };
    let contrast_radius = (width.min(height) / 80).clamp(2, 16);
    let contrast_blur = if filters && parameters.local_contrast > 0.0 {
        Some(blur(
            luma.as_ref().expect("filter luminance"),
            width,
            height,
            contrast_radius,
            &mut cancelled,
        )?)
    } else {
        None
    };
    let noise = if filters {
        let luma_values = luma.as_ref().expect("filter luminance");
        let stride = (pixel_count / 12_000).max(1);
        let mut differences = Vec::new();
        for pixel in (0..pixel_count.saturating_sub(1)).step_by(stride) {
            if pixel % width != width - 1 {
                differences.push((luma_values[pixel + 1] - luma_values[pixel]).abs() as f64);
            }
        }
        median(differences) / 0.9538726
    } else {
        0.0
    };
    let multiscale = if parameters.display_version >= 3 && parameters.stretch_enabled {
        build_multiscale(
            source,
            width,
            height,
            channels,
            gains,
            background,
            &mut cancelled,
        )?
    } else {
        None
    };
    let range = parameters.white_point - parameters.black_point;
    let curve_norm = if parameters.curve > 0.0 {
        parameters.curve.asinh()
    } else {
        1.0
    };
    let saturation = if parameters.saturation_enabled {
        parameters.saturation
    } else {
        1.0
    };
    let multiscale_x = multiscale.as_ref().map(|_| {
        (0..width)
            .map(|x| x as f64 / (width - 1).max(1) as f64)
            .collect::<Vec<_>>()
    });
    let multiscale_y = multiscale.as_ref().map(|_| {
        (0..height)
            .map(|y| y as f64 / (height - 1).max(1) as f64)
            .collect::<Vec<_>>()
    });
    for y in 0..height {
        if cancelled() {
            return Err("Postprocessing cancelled".into());
        }
        for x in 0..width {
            let pixel_index = y * width + x;
            let corrected =
                corrected_pixel(source, pixel_index, width, height, channels, background);
            let output_index = pixel_index * channels;
            if parameters.preset == 0 {
                output[output_index..output_index + channels]
                    .copy_from_slice(&corrected.values[..channels]);
                continue;
            }
            let original = if let Some(luma_values) = &luma {
                f64::from(luma_values[pixel_index])
            } else {
                balanced_luminance(corrected, channels, gains) as f32 as f64
            };
            let mut value = original;
            if let Some(blur) = &detail_blur {
                let detail = original - f64::from(blur[pixel_index]);
                let gated = detail.signum() * java_max_f64(detail.abs() - noise * 1.5, 0.0);
                let luma_values = luma.as_ref().expect("filter luminance");
                let mut low = original;
                let mut high = original;
                for offset_y in -1_isize..=1 {
                    for offset_x in -1_isize..=1 {
                        let neighbor_x =
                            (x as isize + offset_x).clamp(0, width as isize - 1) as usize;
                        let neighbor_y =
                            (y as isize + offset_y).clamp(0, height as isize - 1) as usize;
                        let neighbor = f64::from(luma_values[neighbor_y * width + neighbor_x]);
                        low = java_min_f64(low, neighbor);
                        high = java_max_f64(high, neighbor);
                    }
                }
                value = coerce_in_java(value + parameters.sharpening * gated, low, high);
            }
            if let Some(blur) = &contrast_blur {
                let detail = value - f64::from(blur[pixel_index]);
                value += detail.signum()
                    * java_max_f64(detail.abs() - noise * 1.5, 0.0)
                    * parameters.local_contrast
                    / (1.0 + 8.0 * java_max_f64(value, 0.0));
            }
            let display_value = if let Some(model) = &multiscale {
                if parameters.display_version >= 3 {
                    multiscale_remap(
                        value,
                        multiscale_x.as_ref().expect("multiscale x positions")[x],
                        multiscale_y.as_ref().expect("multiscale y positions")[y],
                        model,
                        parameters,
                        range,
                    )
                } else {
                    value
                }
            } else {
                value
            };
            let mapped = map_tone(display_value, parameters, curve_norm);
            if channels == 1 {
                output[output_index] = mapped as f32;
            } else {
                let color_scale = if original > 1e-10 {
                    mapped / original
                } else {
                    0.0
                };
                let mut chroma = 1.0_f64;
                for (channel, gain) in gains.iter().copied().enumerate() {
                    let sample = f64::from(corrected.values[channel]);
                    let delta = (sample * gain * color_scale - mapped) * saturation;
                    if delta > 0.0 {
                        chroma = java_min_f64(chroma, (1.0 - mapped) / delta);
                    }
                    if delta < 0.0 {
                        chroma = java_min_f64(chroma, -mapped / delta);
                    }
                }
                let chroma = chroma.clamp(0.0, 1.0);
                for (channel, gain) in gains.iter().copied().enumerate() {
                    let sample = f64::from(corrected.values[channel]);
                    output[output_index + channel] =
                        (mapped + (sample * gain * color_scale - mapped) * saturation * chroma)
                            .clamp(0.0, 1.0) as f32;
                }
            }
        }
    }
    Ok(gains)
}

#[cfg(test)]
mod tests {
    use super::{
        BackgroundCorrection, Parameters, coerce_at_least_zero, compare_java_f32, compare_java_f64,
        java_max_f64, java_min_f64, median, median_f32, process,
    };
    use std::cmp::Ordering;

    fn params() -> Parameters {
        Parameters {
            preset: 1,
            black_point: 0.0,
            white_point: 1.0,
            midtone: 0.5,
            curve: 4.0,
            brightness: 1.0,
            local_contrast: 0.0,
            highlight_compression: 0.3,
            sharpening: 0.0,
            auto_white_balance: false,
            red_balance: 1.0,
            blue_balance: 1.0,
            saturation: 1.0,
            stretch_enabled: true,
            white_balance_enabled: true,
            saturation_enabled: true,
            display_version: 3,
        }
    }

    #[test]
    fn neutral_mono_output_is_bounded_and_reproducible() {
        let source = (0..64 * 32)
            .map(|index| (index as f32 / (64.0 * 32.0 - 1.0)).clamp(0.0, 1.0))
            .collect::<Vec<_>>();
        let mut first = vec![0.0_f32; source.len()];
        let mut second = vec![0.0_f32; source.len()];
        let background = BackgroundCorrection::default();
        let gains = process(
            &source,
            &mut first,
            64,
            32,
            1,
            params(),
            &background,
            || false,
        )
        .expect("process");
        process(
            &source,
            &mut second,
            64,
            32,
            1,
            params(),
            &background,
            || false,
        )
        .expect("process");
        assert_eq!(&first[..], &second[..]);
        assert!(first.iter().all(|value| (0.0..=1.0).contains(value)));
        assert_eq!(gains, [1.0; 3]);
    }

    #[test]
    fn cancellation_is_observed_before_output_publication() {
        let source = vec![0.1_f32; 32 * 32];
        let mut output = vec![0.0_f32; source.len()];
        let error = process(
            &source,
            &mut output,
            32,
            32,
            1,
            params(),
            &BackgroundCorrection::default(),
            || true,
        )
        .expect_err("cancelled");
        assert_eq!(error, "Processing cancelled");
        assert!(output.iter().all(|value| *value == 0.0));
    }

    #[test]
    fn invalid_preset_is_rejected() {
        let source = vec![0.1_f32; 16];
        let mut output = vec![0.0_f32; source.len()];
        let error = process(
            &source,
            &mut output,
            4,
            4,
            1,
            Parameters {
                preset: 3,
                ..params()
            },
            &BackgroundCorrection::default(),
            || false,
        )
        .expect_err("invalid preset");
        assert_eq!(error, "Invalid stack display parameters");
    }

    #[test]
    fn version_one_white_balance_sorts_nan_like_kotlin() {
        let mut source = vec![0.1_f32; 32 * 32 * 3];
        source[0] = f32::NAN;
        let mut output = vec![0.0_f32; source.len()];
        let gains = process(
            &source,
            &mut output,
            32,
            32,
            3,
            Parameters {
                display_version: 1,
                auto_white_balance: true,
                ..params()
            },
            &BackgroundCorrection::default(),
            || false,
        )
        .expect("non-finite white-balance sample");
        assert!(gains.iter().all(|gain| gain.is_finite()));
    }

    #[test]
    fn sharpening_with_nan_neighborhood_does_not_panic() {
        let mut source = vec![0.1_f32; 16 * 16];
        source[5] = f32::NAN;
        let mut output = vec![0.0_f32; source.len()];
        process(
            &source,
            &mut output,
            16,
            16,
            1,
            Parameters {
                sharpening: 1.0,
                auto_white_balance: false,
                ..params()
            },
            &BackgroundCorrection::default(),
            || false,
        )
        .expect("non-finite sharpening neighborhood");
    }

    #[test]
    fn median_sorting_matches_java_float_and_double_order() {
        assert_eq!(compare_java_f64(-0.0, 0.0), Ordering::Less);
        assert_eq!(compare_java_f64(0.0, -0.0), Ordering::Greater);
        assert_eq!(compare_java_f64(f64::NAN, f64::INFINITY), Ordering::Greater);
        assert_eq!(compare_java_f64(-f64::NAN, f64::NAN), Ordering::Equal);
        assert!(java_max_f64(f64::NAN, 1.0).is_nan());
        assert!(java_min_f64(1.0, f64::NAN).is_nan());
        assert_eq!(java_max_f64(-0.0, 0.0).to_bits(), 0.0_f64.to_bits());
        assert_eq!(java_min_f64(-0.0, 0.0).to_bits(), (-0.0_f64).to_bits());
        assert_eq!(coerce_at_least_zero(-0.0).to_bits(), (-0.0_f64).to_bits());
        assert_eq!(
            median(vec![0.0, -0.0, f64::NAN]).to_bits(),
            0.0_f64.to_bits()
        );
        assert!(median(vec![0.0, -0.0, f64::NAN, f64::NAN]).is_nan());

        assert_eq!(compare_java_f32(-0.0, 0.0), Ordering::Less);
        assert_eq!(compare_java_f32(0.0, -0.0), Ordering::Greater);
        assert_eq!(compare_java_f32(f32::NAN, f32::INFINITY), Ordering::Greater);
        let mut changed = [0.0, -0.0, f32::NAN, f32::NAN];
        assert!(median_f32(&mut changed).is_nan());
    }
}
