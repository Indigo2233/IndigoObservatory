pub const REASON_APPLIED_MANUAL: u32 = 0;
pub const REASON_APPLIED_AUTO: u32 = 1;
pub const REASON_DISABLED: u32 = 2;
pub const REASON_INVALID_POINTS: u32 = 3;
pub const REASON_DUPLICATE_POINTS: u32 = 4;
pub const REASON_INSUFFICIENT_BACKGROUND_POINTS: u32 = 5;
pub const REASON_UNBALANCED_COVERAGE: u32 = 6;
pub const REASON_INSUFFICIENT_UNMASKED_BACKGROUND: u32 = 7;
pub const REASON_SINGULAR_MODEL: u32 = 8;
pub const REASON_EXTENDED_OR_POOR: u32 = 9;
pub const REASON_IRREGULAR_MODEL: u32 = 10;
pub const REASON_UNSAFE_EXTRAPOLATION: u32 = 11;
pub const REASON_CRUSH_SHADOWS: u32 = 12;

#[derive(Debug, Clone, Copy)]
struct Mask {
    left: f64,
    top: f64,
    right: f64,
    bottom: f64,
}

impl Mask {
    fn contains(self, x: f64, y: f64) -> bool {
        x >= self.left && x <= self.right && y >= self.top && y <= self.bottom
    }
}

#[derive(Debug, Clone, Copy)]
struct SamplePoint {
    x: f64,
    y: f64,
}

#[derive(Debug, Clone, Copy)]
struct StarMask {
    x: f64,
    y: f64,
    radius: f64,
}

#[derive(Debug, Clone)]
struct Sample {
    x: f64,
    y: f64,
    values: Vec<f64>,
}

#[derive(Debug, Clone, Copy, Default)]
pub struct Statistics {
    pub median: f64,
    pub spread: f64,
    pub noise: f64,
}

#[derive(Debug, Clone)]
pub struct Estimate {
    pub channels: usize,
    pub applied: bool,
    pub reason: u32,
    pub grid_size: usize,
    pub accepted_samples: usize,
    pub before: Statistics,
    pub after: Statistics,
    pub coefficients: Vec<[f64; 6]>,
    pub anchors: Vec<f64>,
    pub manual: bool,
}

#[derive(Debug, Clone, Copy)]
pub struct Parameters {
    pub enabled: bool,
    pub strength: f64,
    pub grid_size: i32,
    pub manual: bool,
    pub sample_radius: f64,
}

#[allow(clippy::too_many_arguments)]
pub fn estimate(
    pixels: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    parameters: Parameters,
    masks: &[f64],
    points: &[f64],
    stars: &[f64],
    mut cancelled: impl FnMut() -> bool,
) -> Result<Estimate, String> {
    validate_image(pixels, width, height, channels)?;
    if !parameters.strength.is_finite() || !(0.0..=1.0).contains(&parameters.strength) {
        return Err("background strength is outside 0..1".into());
    }
    let grid = parameters.grid_size.clamp(6, 24) as usize;
    let masks = decode_masks(masks)?;
    let points = decode_points(points)?;
    let stars = decode_stars(stars)?;
    let invalid_points = if parameters.manual {
        validate_points(width, height, parameters.sample_radius, &points)
    } else {
        None
    };
    let mut samples = Vec::new();
    let mut differences = Vec::new();

    if parameters.manual && invalid_points.is_none() {
        let radius = 2.0_f64.max(width.min(height) as f64 * parameters.sample_radius);
        for point in &points {
            if cancelled() {
                return Err("background sample cancelled".into());
            }
            let cx = point.x * width as f64 - 0.5;
            let cy = point.y * height as f64 - 0.5;
            let x0 = (cx - radius).floor().max(0.0) as usize;
            let x1 = (cx + radius).ceil().min(width.saturating_sub(1) as f64) as usize;
            let y0 = (cy - radius).floor().max(0.0) as usize;
            let y1 = (cy + radius).ceil().min(height.saturating_sub(1) as f64) as usize;
            let stride = (((x1 - x0 + 1) as f64 * (y1 - y0 + 1) as f64 / 256.0)
                .sqrt()
                .ceil() as usize)
                .max(1);
            let mut values = vec![Vec::new(); channels];
            let mut total = 0_usize;
            let mut sum_x = 0.0;
            let mut sum_y = 0.0;
            for y in (y0..=y1).step_by(stride) {
                for x in (x0..=x1).step_by(stride) {
                    if (x as f64 - cx).powi(2) + (y as f64 - cy).powi(2) > radius * radius {
                        continue;
                    }
                    total += 1;
                    let nx = (x as f64 + 0.5) / width as f64;
                    let ny = (y as f64 + 0.5) / height as f64;
                    if masks.iter().any(|mask| mask.contains(nx, ny))
                        || stars.iter().any(|star| {
                            (x as f64 - star.x).powi(2) + (y as f64 - star.y).powi(2)
                                < (4.0_f64.max(star.radius * 3.0)).powi(2)
                        })
                    {
                        continue;
                    }
                    let pixel = y * width + x;
                    if !pixel_is_finite(pixels, pixel, channels) {
                        continue;
                    }
                    for (channel, values) in values.iter_mut().enumerate() {
                        values.push(f64::from(pixels[pixel * channels + channel]));
                    }
                    sum_x += 2.0 * nx - 1.0;
                    sum_y += 2.0 * ny - 1.0;
                    if x + 1 < width {
                        let difference = (luminance(pixels, pixel, channels)
                            - luminance(pixels, pixel + 1, channels))
                        .abs();
                        if difference.is_finite() {
                            differences.push(difference);
                        }
                    }
                }
            }
            let used = values.first().map_or(0, Vec::len);
            if used >= 8.max(total / 2) {
                samples.push(Sample {
                    x: sum_x / used as f64,
                    y: sum_y / used as f64,
                    values: values
                        .iter_mut()
                        .map(|values| median(values).unwrap_or(0.0))
                        .collect(),
                });
            }
        }
    }

    if !parameters.manual {
        for gy in 0..grid {
            if cancelled() {
                return Err("background model cancelled".into());
            }
            let y0 = gy * height / grid;
            let y1 = (gy + 1) * height / grid;
            let bounds: Vec<usize> = (0..=grid).map(|index| index * width / grid).collect();
            let strides: Vec<usize> = (0..grid)
                .map(|gx| {
                    ((((bounds[gx + 1] - bounds[gx]) as f64 * (y1 - y0) as f64) / 256.0).sqrt()
                        as usize)
                        .max(1)
                })
                .collect();
            let mut values = (0..grid)
                .map(|_| (0..channels).map(|_| Vec::new()).collect::<Vec<_>>())
                .collect::<Vec<_>>();
            let mut totals = vec![0_usize; grid];
            let mut next_rows = vec![y0; grid];
            let mut y = y0;
            while y < y1 {
                let mut next = y1;
                for gx in 0..grid {
                    if next_rows[gx] == y {
                        let stride = strides[gx];
                        next_rows[gx] += stride;
                        for x in (bounds[gx]..bounds[gx + 1]).step_by(stride) {
                            totals[gx] += 1;
                            if masks.iter().any(|mask| {
                                mask.contains(x as f64 / width as f64, y as f64 / height as f64)
                            }) || stars.iter().any(|star| {
                                (x as f64 - star.x).powi(2) + (y as f64 - star.y).powi(2)
                                    < (4.0_f64.max(star.radius * 3.0)).powi(2)
                            }) {
                                continue;
                            }
                            let pixel = y * width + x;
                            for channel in 0..channels {
                                values[gx][channel]
                                    .push(f64::from(pixels[pixel * channels + channel]));
                            }
                            if x + 1 < width {
                                differences.push(
                                    (luminance(pixels, pixel, channels)
                                        - luminance(pixels, pixel + 1, channels))
                                    .abs(),
                                );
                            }
                        }
                    }
                    next = next.min(next_rows[gx]);
                }
                y = next;
            }
            for gx in 0..grid {
                if values[gx][0].len() >= 8.max(totals[gx] / 3) {
                    samples.push(Sample {
                        x: ((bounds[gx] + bounds[gx + 1]) as f64 / width as f64) - 1.0,
                        y: ((y0 + y1) as f64 / height as f64) - 1.0,
                        values: values[gx]
                            .iter_mut()
                            .map(|values| percentile20(values).unwrap_or(0.0))
                            .collect(),
                    });
                }
            }
        }
    }

    let before = summary(&samples, &mut differences);
    let manual = parameters.manual;
    let unchanged = |reason: u32, coefficients: Vec<[f64; 6]>, anchors: Vec<f64>| -> Estimate {
        Estimate {
            channels,
            applied: false,
            reason,
            grid_size: grid,
            accepted_samples: samples.len(),
            before,
            after: before,
            coefficients,
            anchors,
            manual,
        }
    };
    if !parameters.enabled || parameters.strength == 0.0 {
        return Ok(unchanged(REASON_DISABLED, Vec::new(), Vec::new()));
    }
    if let Some(reason) = invalid_points {
        return Ok(unchanged(reason, Vec::new(), Vec::new()));
    }
    if samples.len() < if manual { 12 } else { 24.max(grid * grid / 3) } {
        return Ok(unchanged(
            if manual {
                REASON_INSUFFICIENT_BACKGROUND_POINTS
            } else {
                REASON_INSUFFICIENT_UNMASKED_BACKGROUND
            },
            Vec::new(),
            Vec::new(),
        ));
    }
    if manual && !manual_coverage(&samples) {
        return Ok(unchanged(
            REASON_UNBALANCED_COVERAGE,
            Vec::new(),
            Vec::new(),
        ));
    }

    let mut selected = samples.clone();
    let minimum_pivot = if manual { 1.0e-5 } else { 0.0 };
    for _ in 0..4 {
        let coefficients = match solve_channels(&selected, channels, minimum_pivot) {
            Some(coefficients) => coefficients,
            None => {
                return Ok(unchanged(REASON_SINGULAR_MODEL, Vec::new(), Vec::new()));
            }
        };
        let residuals: Vec<f64> = selected
            .iter()
            .map(|sample| residual(sample, &coefficients))
            .collect();
        let center = signed_median(residuals.clone()).unwrap_or(0.0);
        let mut deviations: Vec<f64> = residuals
            .iter()
            .map(|value| (value - center).abs())
            .collect();
        let mad = median(&mut deviations).unwrap_or(0.0) * 1.4826;
        let gate = (before.noise * 0.7).max(0.00005_f64.max(mad * 2.5));
        selected = selected
            .iter()
            .zip(&residuals)
            .filter(|(_, residual)| **residual < center + gate && **residual > center - gate * 2.0)
            .map(|(sample, _)| sample.clone())
            .collect();
        if selected.len() < if manual { 12 } else { 18.max(grid * grid / 4) } {
            return Ok(unchanged(REASON_EXTENDED_OR_POOR, coefficients, Vec::new()));
        }
    }
    if manual {
        if !manual_coverage(&selected) {
            return Ok(unchanged(
                REASON_UNBALANCED_COVERAGE,
                Vec::new(),
                Vec::new(),
            ));
        }
    } else {
        for qy in 0..=1 {
            for qx in 0..=1 {
                if selected
                    .iter()
                    .filter(|sample| {
                        (sample.x >= 0.0) == (qx == 1) && (sample.y >= 0.0) == (qy == 1)
                    })
                    .count()
                    < 3
                {
                    return Ok(unchanged(
                        REASON_UNBALANCED_COVERAGE,
                        Vec::new(),
                        Vec::new(),
                    ));
                }
            }
        }
    }

    let coefficients = match solve_channels(&selected, channels, minimum_pivot) {
        Some(coefficients) => coefficients,
        None => {
            return Ok(unchanged(REASON_SINGULAR_MODEL, Vec::new(), Vec::new()));
        }
    };
    let residuals: Vec<f64> = selected
        .iter()
        .map(|sample| residual(sample, &coefficients))
        .collect();
    let fit_error =
        (residuals.iter().map(|value| value * value).sum::<f64>() / residuals.len() as f64).sqrt();
    let anchors = coefficients
        .iter()
        .map(|coefficient| {
            let mut values: Vec<f64> = selected
                .iter()
                .map(|sample| evaluate(*coefficient, sample.x, sample.y))
                .collect();
            median(&mut values).unwrap_or(0.0)
        })
        .collect::<Vec<_>>();
    if !fit_error.is_finite()
        || fit_error > 0.003_f64.max(before.noise * 3.0 + before.spread * 0.18)
    {
        return Ok(unchanged(REASON_IRREGULAR_MODEL, coefficients, anchors));
    }
    let mut low = f64::INFINITY;
    let mut high = f64::NEG_INFINITY;
    for coefficient in &coefficients {
        for y in -2..=2 {
            for x in -2..=2 {
                let value = evaluate(*coefficient, x as f64 / 2.0, y as f64 / 2.0);
                low = low.min(value);
                high = high.max(value);
            }
        }
    }
    if !low.is_finite() || !high.is_finite() || high - low > 0.25_f64.max(before.spread * 3.5) {
        return Ok(unchanged(
            REASON_UNSAFE_EXTRAPOLATION,
            coefficients,
            anchors,
        ));
    }

    let mut below_zero = 0_u64;
    for y in 0..height {
        if cancelled() {
            return Err("background correction cancelled".into());
        }
        let ny = 2.0 * (y as f64 + 0.5) / height as f64 - 1.0;
        for x in 0..width {
            let nx = 2.0 * (x as f64 + 0.5) / width as f64 - 1.0;
            let pixel = y * width + x;
            for channel in 0..channels {
                if corrected_pixel(
                    pixels,
                    pixel,
                    channel,
                    channels,
                    nx,
                    ny,
                    parameters.strength,
                    &coefficients,
                    &anchors,
                ) < -3.0 * before.noise
                {
                    below_zero += 1;
                }
            }
        }
    }
    if below_zero > (width * height * channels) as u64 / 50 {
        return Ok(unchanged(REASON_CRUSH_SHADOWS, coefficients, anchors));
    }

    let corrected_samples = samples
        .iter()
        .map(|sample| Sample {
            x: sample.x,
            y: sample.y,
            values: (0..channels)
                .map(|channel| {
                    sample.values[channel]
                        - parameters.strength
                            * (evaluate(coefficients[channel], sample.x, sample.y)
                                - anchors[channel])
                })
                .collect(),
        })
        .collect::<Vec<_>>();
    differences.clear();
    let noise_stride = (((width * height) as f64 / 12_000.0).sqrt() as usize).max(1);
    for y in (0..height).step_by(noise_stride) {
        for x in (0..width.saturating_sub(1)).step_by(noise_stride) {
            if masks
                .iter()
                .any(|mask| mask.contains(x as f64 / width as f64, y as f64 / height as f64))
            {
                continue;
            }
            let pixel = y * width + x;
            differences.push(
                (corrected_luminance(
                    pixels,
                    width,
                    height,
                    channels,
                    pixel,
                    parameters.strength,
                    &coefficients,
                    &anchors,
                ) - corrected_luminance(
                    pixels,
                    width,
                    height,
                    channels,
                    pixel + 1,
                    parameters.strength,
                    &coefficients,
                    &anchors,
                ))
                .abs(),
            );
        }
    }
    Ok(Estimate {
        channels,
        applied: true,
        reason: if manual {
            REASON_APPLIED_MANUAL
        } else {
            REASON_APPLIED_AUTO
        },
        grid_size: grid,
        accepted_samples: selected.len(),
        before,
        after: summary(&corrected_samples, &mut differences),
        coefficients,
        anchors,
        manual,
    })
}

#[allow(clippy::too_many_arguments)]
pub fn apply(
    source: &[f32],
    output: &mut [f32],
    width: usize,
    height: usize,
    channels: usize,
    coefficients: &[[f64; 6]],
    anchors: &[f64],
    strength: f64,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    validate_image(source, width, height, channels)?;
    if output.len() < source.len() {
        return Err("background output is too short".into());
    }
    if coefficients.len() != channels || anchors.len() != channels {
        return Err("background model channel count is invalid".into());
    }
    for y in 0..height {
        if y % 128 == 0 && cancelled() {
            return Err("background correction cancelled".into());
        }
        let ny = 2.0 * (y as f64 + 0.5) / height as f64 - 1.0;
        for x in 0..width {
            let nx = 2.0 * (x as f64 + 0.5) / width as f64 - 1.0;
            let pixel = y * width + x;
            for channel in 0..channels {
                output[pixel * channels + channel] = corrected_pixel(
                    source,
                    pixel,
                    channel,
                    channels,
                    nx,
                    ny,
                    strength,
                    coefficients,
                    anchors,
                ) as f32;
            }
        }
    }
    Ok(())
}

fn validate_image(
    pixels: &[f32],
    width: usize,
    height: usize,
    channels: usize,
) -> Result<(), String> {
    if width == 0 || height == 0 || !matches!(channels, 1 | 3) {
        return Err("invalid background image geometry".into());
    }
    let expected = width
        .checked_mul(height)
        .and_then(|value| value.checked_mul(channels))
        .ok_or_else(|| "background image is too large".to_string())?;
    if pixels.len() < expected {
        return Err("background pixel buffer is too short".into());
    }
    Ok(())
}

fn decode_masks(values: &[f64]) -> Result<Vec<Mask>, String> {
    if !values.len().is_multiple_of(4) {
        return Err("background mask payload is invalid".into());
    }
    values
        .chunks_exact(4)
        .map(|value| {
            if value.iter().any(|component| !component.is_finite()) {
                return Err("background mask contains a non-finite value".into());
            }
            Ok(Mask {
                left: value[0],
                top: value[1],
                right: value[2],
                bottom: value[3],
            })
        })
        .collect()
}

fn decode_points(values: &[f64]) -> Result<Vec<SamplePoint>, String> {
    if !values.len().is_multiple_of(2) {
        return Err("background point payload is invalid".into());
    }
    Ok(values
        .chunks_exact(2)
        .map(|value| SamplePoint {
            x: value[0],
            y: value[1],
        })
        .collect())
}

fn decode_stars(values: &[f64]) -> Result<Vec<StarMask>, String> {
    if !values.len().is_multiple_of(3) {
        return Err("background star payload is invalid".into());
    }
    Ok(values
        .chunks_exact(3)
        .map(|value| StarMask {
            x: value[0],
            y: value[1],
            radius: value[2],
        })
        .collect())
}

fn validate_points(
    width: usize,
    height: usize,
    radius: f64,
    points: &[SamplePoint],
) -> Option<u32> {
    if !radius.is_finite()
        || !(0.005..=0.10).contains(&radius)
        || points.len() > 128
        || points.iter().any(|point| {
            !point.x.is_finite()
                || !point.y.is_finite()
                || !(0.0..=1.0).contains(&point.x)
                || !(0.0..=1.0).contains(&point.y)
        })
    {
        return Some(REASON_INVALID_POINTS);
    }
    let separation = 1.5_f64.max(width.min(height) as f64 * radius * 0.25);
    for i in 0..points.len() {
        for j in 0..i {
            let a = points[i];
            let b = points[j];
            if ((a.x - b.x) * width as f64).powi(2) + ((a.y - b.y) * height as f64).powi(2)
                < separation * separation
            {
                return Some(REASON_DUPLICATE_POINTS);
            }
        }
    }
    if points.len() < 12 {
        return Some(REASON_INSUFFICIENT_BACKGROUND_POINTS);
    }
    let samples: Vec<Sample> = points
        .iter()
        .map(|point| Sample {
            x: 2.0 * point.x - 1.0,
            y: 2.0 * point.y - 1.0,
            values: Vec::new(),
        })
        .collect();
    (!manual_coverage(&samples)).then_some(REASON_UNBALANCED_COVERAGE)
}

fn manual_coverage(samples: &[Sample]) -> bool {
    if samples.len() < 12 {
        return false;
    }
    let min_x = samples
        .iter()
        .map(|sample| sample.x)
        .fold(f64::INFINITY, f64::min);
    let max_x = samples
        .iter()
        .map(|sample| sample.x)
        .fold(f64::NEG_INFINITY, f64::max);
    let min_y = samples
        .iter()
        .map(|sample| sample.y)
        .fold(f64::INFINITY, f64::min);
    let max_y = samples
        .iter()
        .map(|sample| sample.y)
        .fold(f64::NEG_INFINITY, f64::max);
    if min_x > -0.5 || max_x < 0.5 || min_y > -0.5 || max_y < 0.5 {
        return false;
    }
    for qy in 0..=1 {
        for qx in 0..=1 {
            if samples
                .iter()
                .filter(|sample| (sample.x >= 0.0) == (qx == 1) && (sample.y >= 0.0) == (qy == 1))
                .count()
                < 2
            {
                return false;
            }
        }
    }
    true
}

fn summary(samples: &[Sample], differences: &mut [f64]) -> Statistics {
    let mut values: Vec<f64> = samples
        .iter()
        .map(|sample| sample.values.iter().sum::<f64>() / sample.values.len() as f64)
        .collect();
    values.sort_by(f64::total_cmp);
    let mut sorted = values.clone();
    let median_value = median(&mut sorted).unwrap_or(0.0);
    let spread = if values.is_empty() {
        0.0
    } else {
        values[(values.len() as f64 * 0.90) as usize]
            - values[(values.len() as f64 * 0.10) as usize]
    };
    Statistics {
        median: median_value,
        spread,
        noise: median(differences).unwrap_or(0.0) / 0.953_872_6,
    }
}

fn residual(sample: &Sample, coefficients: &[[f64; 6]]) -> f64 {
    sample.values.iter().sum::<f64>() / sample.values.len() as f64
        - coefficients
            .iter()
            .map(|coefficient| evaluate(*coefficient, sample.x, sample.y))
            .sum::<f64>()
            / coefficients.len() as f64
}

fn solve_channels(
    samples: &[Sample],
    channels: usize,
    minimum_relative_pivot: f64,
) -> Option<Vec<[f64; 6]>> {
    (0..channels)
        .map(|channel| solve(samples, channel, minimum_relative_pivot))
        .collect()
}

fn solve(samples: &[Sample], channel: usize, minimum_relative_pivot: f64) -> Option<[f64; 6]> {
    let mut matrix = [[0.0_f64; 7]; 6];
    for sample in samples {
        let basis = basis(sample.x, sample.y);
        for i in 0..6 {
            for j in 0..6 {
                matrix[i][j] += basis[i] * basis[j];
            }
            matrix[i][6] += basis[i] * sample.values[channel];
        }
    }
    let scale = (0..6).map(|i| matrix[i][i].abs()).fold(0.0, f64::max);
    for i in 0..6 {
        let pivot = (i..6)
            .max_by(|left, right| matrix[*left][i].abs().total_cmp(&matrix[*right][i].abs()))?;
        if matrix[pivot][i].abs() < 1.0e-8_f64.max(scale * minimum_relative_pivot) {
            return None;
        }
        matrix.swap(i, pivot);
        let divisor = matrix[i][i];
        for value in &mut matrix[i][i..=6] {
            *value /= divisor;
        }
        for row in 0..6 {
            if row == i {
                continue;
            }
            let factor = matrix[row][i];
            let pivot_row = matrix[i];
            for (column, value) in matrix[row].iter_mut().enumerate().skip(i) {
                *value -= factor * pivot_row[column];
            }
        }
    }
    Some([
        matrix[0][6],
        matrix[1][6],
        matrix[2][6],
        matrix[3][6],
        matrix[4][6],
        matrix[5][6],
    ])
}

fn basis(x: f64, y: f64) -> [f64; 6] {
    [1.0, x, y, x * x, x * y, y * y]
}

fn evaluate(coefficient: [f64; 6], x: f64, y: f64) -> f64 {
    coefficient[0]
        + coefficient[1] * x
        + coefficient[2] * y
        + coefficient[3] * x * x
        + coefficient[4] * x * y
        + coefficient[5] * y * y
}

#[allow(clippy::too_many_arguments)]
fn corrected_pixel(
    pixels: &[f32],
    pixel: usize,
    channel: usize,
    channels: usize,
    x: f64,
    y: f64,
    strength: f64,
    coefficients: &[[f64; 6]],
    anchors: &[f64],
) -> f64 {
    f64::from(pixels[pixel * channels + channel])
        - strength * (evaluate(coefficients[channel], x, y) - anchors[channel])
}

#[allow(clippy::too_many_arguments)]
fn corrected_luminance(
    pixels: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    pixel: usize,
    strength: f64,
    coefficients: &[[f64; 6]],
    anchors: &[f64],
) -> f64 {
    let x = 2.0 * ((pixel % width) as f64 + 0.5) / width as f64 - 1.0;
    let y = 2.0 * ((pixel / width) as f64 + 0.5) / height as f64 - 1.0;
    if channels == 1 {
        corrected_pixel(pixels, pixel, 0, 1, x, y, strength, coefficients, anchors)
    } else {
        let red =
            corrected_pixel(pixels, pixel, 0, 3, x, y, strength, coefficients, anchors) as f32;
        let green =
            corrected_pixel(pixels, pixel, 1, 3, x, y, strength, coefficients, anchors) as f32;
        let blue =
            corrected_pixel(pixels, pixel, 2, 3, x, y, strength, coefficients, anchors) as f32;
        f64::from(red) * 0.2126 + f64::from(green) * 0.7152 + f64::from(blue) * 0.0722
    }
}

fn pixel_is_finite(pixels: &[f32], pixel: usize, channels: usize) -> bool {
    (0..channels).all(|channel| pixels[pixel * channels + channel].is_finite())
}

fn luminance(pixels: &[f32], pixel: usize, channels: usize) -> f64 {
    if channels == 1 {
        f64::from(pixels[pixel])
    } else {
        f64::from(pixels[pixel * 3]) * 0.2126
            + f64::from(pixels[pixel * 3 + 1]) * 0.7152
            + f64::from(pixels[pixel * 3 + 2]) * 0.0722
    }
}

fn median(values: &mut [f64]) -> Option<f64> {
    if values.is_empty() {
        return None;
    }
    values.sort_by(f64::total_cmp);
    let middle = values.len() / 2;
    if values.len() % 2 == 1 {
        values.get(middle).copied()
    } else {
        let left = values.get(middle - 1)?;
        let right = values.get(middle)?;
        Some((left + right) * 0.5)
    }
}

fn signed_median(mut values: Vec<f64>) -> Option<f64> {
    median(&mut values)
}

fn percentile20(values: &mut [f64]) -> Option<f64> {
    if values.is_empty() {
        return None;
    }
    values.sort_by(f64::total_cmp);
    values.get((values.len() as f64 * 0.20) as usize).copied()
}

pub fn encode(estimate: &Estimate) -> Vec<f64> {
    let model_channels =
        if estimate.applied && estimate.anchors.len() == estimate.coefficients.len() {
            estimate.coefficients.len()
        } else {
            0
        };
    let mut values = vec![
        if estimate.applied { 1.0 } else { 0.0 },
        f64::from(estimate.reason),
        estimate.grid_size as f64,
        estimate.accepted_samples as f64,
        estimate.before.median,
        estimate.before.spread,
        estimate.before.noise,
        estimate.after.median,
        estimate.after.spread,
        estimate.after.noise,
        estimate.channels as f64,
        if estimate.manual { 1.0 } else { 0.0 },
        model_channels as f64,
    ];
    for coefficient in estimate.coefficients.iter().take(model_channels) {
        values.extend_from_slice(coefficient);
    }
    values.extend_from_slice(&estimate.anchors[..model_channels]);
    values
}

pub fn decode_coefficients(values: &[f64]) -> Result<Vec<[f64; 6]>, String> {
    if !values.len().is_multiple_of(6) {
        return Err("background coefficients are invalid".into());
    }
    Ok(values
        .chunks_exact(6)
        .map(|value| [value[0], value[1], value[2], value[3], value[4], value[5]])
        .collect())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn flat_background_is_applied_without_extrapolation() {
        let pixels = vec![0.1_f32; 32 * 32];
        let estimate = estimate(
            &pixels,
            32,
            32,
            1,
            Parameters {
                enabled: true,
                strength: 0.8,
                grid_size: 6,
                manual: false,
                sample_radius: 0.025,
            },
            &[],
            &[],
            &[],
            || false,
        )
        .expect("estimate");
        assert!(estimate.applied);
        assert!((estimate.before.median - 0.1).abs() < 2e-9);
    }

    #[test]
    fn cancellation_is_reported() {
        let pixels = vec![0.1_f32; 32 * 32];
        let error = estimate(
            &pixels,
            32,
            32,
            1,
            Parameters {
                enabled: true,
                strength: 0.8,
                grid_size: 6,
                manual: false,
                sample_radius: 0.025,
            },
            &[],
            &[],
            &[],
            || true,
        )
        .expect_err("cancelled");
        assert!(error.contains("cancelled"));
    }

    #[test]
    fn inactive_estimate_never_encodes_a_partial_model() {
        let estimate = Estimate {
            channels: 1,
            applied: false,
            reason: REASON_EXTENDED_OR_POOR,
            grid_size: 8,
            accepted_samples: 10,
            before: Statistics::default(),
            after: Statistics::default(),
            coefficients: vec![[0.1; 6]],
            anchors: Vec::new(),
            manual: false,
        };
        let encoded = encode(&estimate);
        assert_eq!(encoded.len(), 13);
        assert_eq!(encoded[12], 0.0);
    }
}
