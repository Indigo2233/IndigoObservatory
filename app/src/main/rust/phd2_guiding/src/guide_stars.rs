#[derive(Clone, Copy)]
pub enum SampleLayout {
    Mono8,
    U16,
    Rgb24,
    Rgb48,
}

#[derive(Clone, Copy)]
pub struct FrameInfo {
    pub width: usize,
    pub height: usize,
    pub bytes_per_pixel: usize,
    pub native_bits: u32,
    pub bayer: bool,
    pub layout: SampleLayout,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FindResult {
    Ok,
    Saturated,
    LowSnr,
    LowMass,
    LowHfd,
    HighHfd,
    #[allow(dead_code)]
    TooNearEdge,
    #[allow(dead_code)]
    MassChange,
    Error,
}

impl FindResult {
    pub fn code(self) -> i32 {
        match self {
            Self::Ok => 0,
            Self::Saturated => 1,
            Self::LowSnr => 2,
            Self::LowMass => 3,
            Self::LowHfd => 4,
            Self::HighHfd => 5,
            Self::TooNearEdge => 6,
            Self::MassChange => 7,
            Self::Error => 8,
        }
    }

    fn found(self) -> bool {
        matches!(self, Self::Ok | Self::Saturated)
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Measurement {
    pub x: f64,
    pub y: f64,
    pub mass: f64,
    pub snr: f64,
    pub hfd: f64,
    pub peak: i32,
    pub radius: f64,
    pub result: FindResult,
}

#[derive(Clone, Copy, Debug)]
pub struct Star {
    pub x: f32,
    pub y: f32,
    pub snr: f32,
    pub flux: f32,
    pub radius: f32,
    pub saturated: bool,
    pub hfd: f32,
    pub peak_fraction: f32,
}

impl PartialEq for Star {
    fn eq(&self, other: &Self) -> bool {
        self.x.total_cmp(&other.x).is_eq()
            && self.y.total_cmp(&other.y).is_eq()
            && self.snr.total_cmp(&other.snr).is_eq()
            && self.flux.total_cmp(&other.flux).is_eq()
            && self.radius.total_cmp(&other.radius).is_eq()
            && self.saturated == other.saturated
            && self.hfd.total_cmp(&other.hfd).is_eq()
            && self.peak_fraction.total_cmp(&other.peak_fraction).is_eq()
    }
}

#[derive(Clone, Copy)]
struct Flux {
    x: i32,
    y: i32,
    mass: f64,
    r2: f64,
}

struct GuideImage<'a> {
    data: &'a [u8],
    info: FrameInfo,
    patch: Vec<i32>,
    patch_x: usize,
    patch_y: usize,
    patch_width: usize,
    patch_height: usize,
}

impl<'a> GuideImage<'a> {
    fn new(data: &'a [u8], info: FrameInfo) -> Result<Self, String> {
        if info.width < 2
            || info.height < 2
            || !(1..=6).contains(&info.bytes_per_pixel)
            || !(1..=16).contains(&info.native_bits)
        {
            return Err("Invalid guide frame geometry".into());
        }
        let required = info
            .width
            .checked_mul(info.height)
            .and_then(|value| value.checked_mul(info.bytes_per_pixel))
            .ok_or_else(|| "Guide frame dimensions overflow".to_string())?;
        if data.len() < required {
            return Err("Guide frame data is truncated".into());
        }
        Ok(Self {
            data,
            info,
            patch: Vec::new(),
            patch_x: 0,
            patch_y: 0,
            patch_width: 0,
            patch_height: 0,
        })
    }

    fn sensor_offset(&self) -> f64 {
        if self.info.bayer { 0.5 } else { 0.0 }
    }

    fn begin_measurement(&mut self, base_x: i32, base_y: i32, search: usize) {
        self.patch_width = 0;
        if !self.info.bayer {
            return;
        }
        let radius = search.saturating_add(12);
        let width = self.info.width as isize;
        let height = self.info.height as isize;
        let patch_x = (base_x as isize - radius as isize).max(0) as usize;
        let patch_y = (base_y as isize - radius as isize).max(0) as usize;
        let end_x = (base_x as isize + radius as isize).min(width - 1);
        let end_y = (base_y as isize + radius as isize).min(height - 1);
        if end_x < patch_x as isize || end_y < patch_y as isize {
            return;
        }
        let columns = end_x as usize - patch_x + 1;
        let rows = end_y as usize - patch_y + 1;
        let area = match columns.checked_mul(rows) {
            Some(area) if area <= 4096 => area,
            _ => return,
        };
        if self.patch.len() < area {
            self.patch.resize(area, -1);
        }
        self.patch[..area].fill(-1);
        self.patch_x = patch_x;
        self.patch_y = patch_y;
        self.patch_width = columns;
        self.patch_height = rows;
    }

    fn value(&mut self, x: i32, y: i32) -> i32 {
        if !self.info.bayer {
            return raw_value(self.data, self.info, x, y);
        }
        if x < 0 || y < 0 {
            return self.reconstruct(x, y);
        }
        let x = x as usize;
        let y = y as usize;
        if x < self.patch_x
            || y < self.patch_y
            || x >= self.patch_x + self.patch_width
            || y >= self.patch_y + self.patch_height
        {
            return self.reconstruct(x as i32, y as i32);
        }
        let index = (y - self.patch_y) * self.patch_width + x - self.patch_x;
        if self.patch[index] >= 0 {
            return self.patch[index];
        }
        let value = self.reconstruct(x as i32, y as i32);
        self.patch[index] = value;
        value
    }

    fn reconstruct(&self, x: i32, y: i32) -> i32 {
        let x = x.max(0) as usize;
        let y = y.max(0) as usize;
        let offset = (y * self.info.width + x) * self.info.bytes_per_pixel;
        let mut sum = self.scalar(offset);
        let mut count = 1_u32;
        if x + 1 < self.info.width {
            sum += self.scalar(offset + self.info.bytes_per_pixel);
            count += 1;
        }
        if y + 1 < self.info.height {
            let next_row = offset + self.info.width * self.info.bytes_per_pixel;
            sum += self.scalar(next_row);
            count += 1;
            if x + 1 < self.info.width {
                sum += self.scalar(next_row + self.info.bytes_per_pixel);
                count += 1;
            }
        }
        sum / count as i32
    }

    fn scalar(&self, offset: usize) -> i32 {
        match self.info.layout {
            SampleLayout::Mono8 | SampleLayout::Rgb24 => i32::from(self.data[offset]),
            SampleLayout::U16 | SampleLayout::Rgb48 => {
                i32::from(self.data[offset]) | (i32::from(self.data[offset + 1]) << 8)
            }
        }
    }
}

pub(crate) fn raw_value(data: &[u8], info: FrameInfo, x: i32, y: i32) -> i32 {
    if x < 0 || y < 0 || x >= info.width as i32 || y >= info.height as i32 {
        return 0;
    }
    let index = y as usize * info.width + x as usize;
    match info.layout {
        SampleLayout::Mono8 => i32::from(data[index]),
        SampleLayout::U16 => {
            let offset = index * info.bytes_per_pixel;
            i32::from(data[offset]) | (i32::from(data[offset + 1]) << 8)
        }
        SampleLayout::Rgb24 => {
            let offset = index * 3;
            let red = i32::from(data[offset]);
            let green = i32::from(data[offset + 1]);
            let blue = i32::from(data[offset + 2]);
            (red * 299 + green * 587 + blue * 114) / 1000
        }
        SampleLayout::Rgb48 => {
            let offset = index * 6;
            let red = i32::from(data[offset]) | (i32::from(data[offset + 1]) << 8);
            let green = i32::from(data[offset + 2]) | (i32::from(data[offset + 3]) << 8);
            let blue = i32::from(data[offset + 4]) | (i32::from(data[offset + 5]) << 8);
            (red * 299 + green * 587 + blue * 114) / 1000
        }
    }
}

fn peak_value(data: &[u8], info: FrameInfo, x: i32, y: i32) -> i32 {
    if x < 0 || y < 0 || x >= info.width as i32 || y >= info.height as i32 {
        return 0;
    }
    let index = y as usize * info.width + x as usize;
    match info.layout {
        SampleLayout::Rgb24 => {
            let offset = index * 3;
            [
                i32::from(data[offset]),
                i32::from(data[offset + 1]),
                i32::from(data[offset + 2]),
            ]
            .into_iter()
            .max()
            .unwrap_or(0)
        }
        SampleLayout::Rgb48 => {
            let offset = index * 6;
            [
                i32::from(data[offset]) | (i32::from(data[offset + 1]) << 8),
                i32::from(data[offset + 2]) | (i32::from(data[offset + 3]) << 8),
                i32::from(data[offset + 4]) | (i32::from(data[offset + 5]) << 8),
            ]
            .into_iter()
            .max()
            .unwrap_or(0)
        }
        _ => raw_value(data, info, x, y),
    }
}

#[allow(clippy::too_many_arguments)]
pub fn find_star(
    data: &[u8],
    info: FrameInfo,
    base_x: i32,
    base_y: i32,
    search: usize,
    max_adu: i32,
    min_hfd: f64,
    max_hfd: f64,
) -> Result<Measurement, String> {
    if base_x < 0 || base_y < 0 || base_x >= info.width as i32 || base_y >= info.height as i32 {
        return Ok(Measurement {
            x: f64::from(base_x),
            y: f64::from(base_y),
            mass: 0.0,
            snr: 0.0,
            hfd: 0.0,
            peak: 0,
            radius: 0.0,
            result: FindResult::Error,
        });
    }
    let mut image = GuideImage::new(data, info)?;
    image.begin_measurement(base_x, base_y, search);
    let sx = (base_x as isize - search as isize).max(0) as i32;
    let ex = (base_x as isize + search as isize).min(info.width as isize - 1) as i32;
    let sy = (base_y as isize - search as isize).max(0) as i32;
    let ey = (base_y as isize + search as isize).min(info.height as isize - 1) as i32;
    if ex <= sx || ey <= sy {
        return Ok(Measurement {
            x: f64::from(base_x),
            y: f64::from(base_y),
            mass: 0.0,
            snr: 0.0,
            hfd: 0.0,
            peak: 0,
            radius: 0.0,
            result: FindResult::Error,
        });
    }

    let mut peak_x = 0;
    let mut peak_y = 0;
    let mut smooth_peak = 0_i32;
    let mut top = [0_i32; 3];
    for y in sy + 1..ey {
        for x in sx + 1..ex {
            let mut value = image.value(x, y);
            let smooth = 4 * value
                + image.value(x - 1, y - 1)
                + image.value(x + 1, y - 1)
                + image.value(x - 1, y + 1)
                + image.value(x + 1, y + 1)
                + 2 * (image.value(x, y - 1)
                    + image.value(x - 1, y)
                    + image.value(x + 1, y)
                    + image.value(x, y + 1));
            if smooth > smooth_peak {
                smooth_peak = smooth;
                peak_x = x;
                peak_y = y;
            }
            for item in &mut top {
                if value > *item {
                    std::mem::swap(item, &mut value);
                }
            }
        }
    }
    smooth_peak /= 16;

    let mut background = 0.0_f64;
    let mut variance = 0.0_f64;
    let mut sigma = 0.0_f64;
    let mut background_count = 0_usize;
    for iteration in 0..9 {
        let mut sum = 0.0_f64;
        let mut mean = 0.0_f64;
        let mut q = 0.0_f64;
        background_count = 0;
        let start_y = (peak_y - 12).max(0);
        let end_y = (peak_y + 12).min(info.height as i32 - 1);
        let start_x = (peak_x - 12).max(0);
        let end_x = (peak_x + 12).min(info.width as i32 - 1);
        for y in start_y..=end_y {
            let dy = y - peak_y;
            for x in start_x..=end_x {
                let dx = x - peak_x;
                let r2 = dx * dx + dy * dy;
                if r2 <= 49 || r2 > 144 {
                    continue;
                }
                let value = f64::from(image.value(x, y));
                if iteration > 0
                    && (value < background - 2.0 * sigma || value > background + 2.0 * sigma)
                {
                    continue;
                }
                sum += value;
                background_count += 1;
                let old_mean = mean;
                mean += (value - mean) / background_count as f64;
                q += (value - old_mean) * (value - mean);
            }
        }
        if background_count < 10 {
            break;
        }
        let previous = background;
        background = sum / background_count as f64;
        variance = q / (background_count - 1) as f64;
        sigma = variance.sqrt();
        if iteration > 0 && (background - previous).abs() < 0.5 {
            break;
        }
    }
    let threshold = (background + 3.0 * sigma + 0.5) as i32;
    let threshold = threshold.clamp(0, 65535);
    let mut cx = 0.0_f64;
    let mut cy = 0.0_f64;
    let mut mass = 0.0_f64;
    let mut flux = Vec::with_capacity(149);
    let start_y = (peak_y - 7).max(0);
    let end_y = (peak_y + 7).min(info.height as i32 - 1);
    let start_x = (peak_x - 7).max(0);
    let end_x = (peak_x + 7).min(info.width as i32 - 1);
    for y in start_y..=end_y {
        let dy = y - peak_y;
        for x in start_x..=end_x {
            let dx = x - peak_x;
            if dx * dx + dy * dy > 49 {
                continue;
            }
            let value = image.value(x, y);
            if value < threshold {
                continue;
            }
            let weight = f64::from(value) - background;
            cx += f64::from(dx) * weight;
            cy += f64::from(dy) * weight;
            mass += weight;
            flux.push(Flux {
                x,
                y,
                mass: weight,
                r2: 0.0,
            });
        }
    }
    let mut snr = if flux.is_empty() {
        0.0
    } else {
        mass / (mass / 0.5 + variance * flux.len() as f64 * (1.0 + 1.0 / background_count as f64))
            .sqrt()
    };
    if smooth_peak <= threshold && snr >= 3.0 {
        snr = 2.9;
    }
    if mass < 10.0 {
        return Ok(Measurement {
            x: f64::from(base_x),
            y: f64::from(base_y),
            mass,
            snr,
            hfd: 0.0,
            peak: top[0],
            radius: 0.0,
            result: FindResult::LowMass,
        });
    }
    if snr < 3.0 {
        return Ok(Measurement {
            x: f64::from(base_x),
            y: f64::from(base_y),
            mass,
            snr,
            hfd: 0.0,
            peak: top[0],
            radius: 0.0,
            result: FindResult::LowSnr,
        });
    }
    let x = f64::from(peak_x) + cx / mass;
    let y = f64::from(peak_y) + cy / mass;
    let mut moment = 0.0_f64;
    for sample in &mut flux {
        sample.r2 = (f64::from(sample.x) - x).powi(2) + (f64::from(sample.y) - y).powi(2);
        moment += sample.mass * sample.r2;
    }
    let hfd = if flux.len() == 1 {
        0.5
    } else {
        flux.sort_by(|left, right| left.r2.total_cmp(&right.r2));
        let mut previous_radius2 = 0.0_f64;
        let mut radius2 = 0.0_f64;
        let mut previous_mass = 0.0_f64;
        let mut sum = 0.0_f64;
        for sample in &flux {
            previous_radius2 = radius2;
            previous_mass = sum;
            radius2 = sample.r2;
            sum += sample.mass;
            if sum > 0.5 * mass {
                break;
            }
        }
        2.0 * if sum > previous_mass {
            previous_radius2.sqrt()
                + (radius2.sqrt() - previous_radius2.sqrt()) / (sum - previous_mass)
                    * (0.5 * mass - previous_mass)
        } else {
            0.25
        }
    };
    let saturated = (max_adu > 0 && top[0] >= max_adu)
        || (max_adu <= 0
            && (if info.native_bits < 12 {
                i64::from(top[0] - top[2]) * 191 < i64::from(top[0])
            } else {
                i64::from(top[0] - top[2]) * 65535 < 32_i64 * i64::from(top[0])
            }));
    let result = if hfd < min_hfd {
        FindResult::LowHfd
    } else if hfd > max_hfd {
        FindResult::HighHfd
    } else if saturated {
        FindResult::Saturated
    } else {
        FindResult::Ok
    };
    Ok(Measurement {
        x,
        y,
        mass,
        snr,
        hfd,
        peak: top[0],
        radius: (moment / mass).max(0.0).sqrt(),
        result,
    })
}

struct CandidateMask<'a> {
    data: &'a [u8],
    info: FrameInfo,
    limits: [i32; 4],
    top: Vec<bool>,
    bottom: Vec<bool>,
    row: Option<usize>,
}

impl<'a> CandidateMask<'a> {
    fn new(data: &'a [u8], info: FrameInfo, phase_means: [f64; 4], threshold: f64) -> Self {
        let phase_levels = phase_means.map(|value| value.floor() as i32);
        let phase_average = phase_levels.iter().sum::<i32>().div_euclid(4);
        let limit = threshold.floor() as i32;
        Self {
            data,
            info,
            limits: phase_levels.map(|level| level + limit - phase_average),
            top: vec![false; info.width],
            bottom: vec![false; info.width],
            row: None,
        }
    }

    fn prepare_row(&mut self, y: usize) {
        if self.row == y.checked_sub(1) {
            std::mem::swap(&mut self.top, &mut self.bottom);
        } else {
            self.fill_top(y);
        }
        self.fill_bottom(y + 1);
        self.row = Some(y);
    }

    fn fill_top(&mut self, y: usize) {
        let phase_row = (y & 1) * 2;
        for x in 0..self.info.width {
            let value = raw_value(self.data, self.info, x as i32, y as i32);
            self.top[x] = value > self.limits[phase_row + (x & 1)];
        }
    }

    fn fill_bottom(&mut self, y: usize) {
        let phase_row = (y & 1) * 2;
        for x in 0..self.info.width {
            let value = raw_value(self.data, self.info, x as i32, y as i32);
            self.bottom[x] = value > self.limits[phase_row + (x & 1)];
        }
    }

    fn may_contain_signal(&self, x: usize) -> bool {
        self.top[x] || self.top[x + 1] || self.bottom[x] || self.bottom[x + 1]
    }
}

#[derive(Clone, Copy, Debug)]
struct Candidate {
    x: i32,
    y: i32,
    value: f64,
}

fn usable(star: Star, allow_saturated: bool) -> bool {
    star.x.is_finite()
        && star.y.is_finite()
        && star.snr.is_finite()
        && star.snr >= 3.0
        && star.flux.is_finite()
        && star.flux > 0.0
        && (allow_saturated || !star.saturated)
        && (star.radius.is_nan() || (0.6..=8.0).contains(&star.radius))
        && (star.hfd.is_nan() || (1.5..=20.0).contains(&star.hfd))
}

fn round_positive(value: f32) -> i32 {
    (value + 0.5).floor() as i32
}

pub fn detect_stars(
    data: &[u8],
    info: FrameInfo,
    max_stars: usize,
    saturation_level: Option<i32>,
    preferred: Option<(f32, f32)>,
    include_rejected: bool,
) -> Result<Vec<Star>, String> {
    if info.width < 16 || info.height < 16 {
        return Ok(Vec::new());
    }
    let mut image = GuideImage::new(data, info)?;
    let mut sum = 0.0_f64;
    let mut square = 0.0_f64;
    let mut count = 0_usize;
    let mut phase_sums = [0.0_f64; 4];
    let mut phase_count = 0_usize;
    for y in (0..info.height).step_by(8) {
        for x in (0..info.width).step_by(8) {
            let value = f64::from(image.value(x as i32, y as i32));
            sum += value;
            square += value * value;
            count += 1;
            if info.bayer && x + 1 < info.width && y + 1 < info.height {
                for dy in 0..=1 {
                    for dx in 0..=1 {
                        phase_sums[dy * 2 + dx] +=
                            f64::from(raw_value(data, info, (x + dx) as i32, (y + dy) as i32));
                    }
                }
                phase_count += 1;
            }
        }
    }
    if count == 0 {
        return Ok(Vec::new());
    }
    let mean = sum / count as f64;
    let threshold = mean + 4.0 * (square / count as f64 - mean * mean).max(0.0).sqrt();
    let mut signal = if info.bayer {
        Some(CandidateMask::new(
            data,
            info,
            phase_sums.map(|value| value / phase_count as f64),
            threshold,
        ))
    } else {
        None
    };
    let mut candidates = Vec::new();
    let mut neighborhood = [0_i32; 9];
    for y in 2..info.height - 2 {
        if let Some(mask) = &mut signal {
            mask.prepare_row(y);
        }
        for x in 2..info.width - 2 {
            if let Some(mask) = &signal
                && !mask.may_contain_signal(x)
            {
                continue;
            }
            let value = image.value(x as i32, y as i32);
            if f64::from(value) <= threshold {
                continue;
            }
            if value >= image.value(x as i32 - 1, y as i32)
                && value >= image.value(x as i32 + 1, y as i32)
                && value >= image.value(x as i32, y as i32 - 1)
                && value >= image.value(x as i32, y as i32 + 1)
            {
                let mut index = 0;
                for dy in -1..=1 {
                    for dx in -1..=1 {
                        neighborhood[index] = image.value(x as i32 + dx, y as i32 + dy);
                        index += 1;
                    }
                }
                neighborhood.sort_unstable();
                let median_peak = f64::from(neighborhood[4]);
                if median_peak > mean + (threshold - mean) * 0.5 {
                    candidates.push(Candidate {
                        x: x as i32,
                        y: y as i32,
                        value: median_peak,
                    });
                }
            }
        }
    }
    let sensor_offset = image.sensor_offset();
    if let Some((preferred_x, preferred_y)) = preferred
        && preferred_x.is_finite()
        && preferred_y.is_finite()
    {
        let x = round_positive(preferred_x - sensor_offset as f32);
        let y = round_positive(preferred_y - sensor_offset as f32);
        if x >= 12 && x < info.width as i32 - 12 && y >= 12 && y < info.height as i32 - 12 {
            candidates.push(Candidate {
                x,
                y,
                value: f64::from(image.value(x, y)),
            });
        }
    }
    if let Some((preferred_x, preferred_y)) = preferred {
        candidates.sort_by(|left, right| {
            let left_distance = (f64::from(left.x) + sensor_offset - f64::from(preferred_x))
                .hypot(f64::from(left.y) + sensor_offset - f64::from(preferred_y));
            let right_distance = (f64::from(right.x) + sensor_offset - f64::from(preferred_x))
                .hypot(f64::from(right.y) + sensor_offset - f64::from(preferred_y));
            let left_key = if left_distance <= 24.0 {
                left_distance
            } else {
                f64::MAX
            };
            let right_key = if right_distance <= 24.0 {
                right_distance
            } else {
                f64::MAX
            };
            left_key
                .total_cmp(&right_key)
                .then_with(|| right.value.total_cmp(&left.value))
        });
    } else {
        candidates.sort_by(|left, right| right.value.total_cmp(&left.value));
    }

    let mut stars = Vec::new();
    let mut rejected = Vec::new();
    for candidate in candidates {
        if stars.len() >= max_stars {
            break;
        }
        if candidate.x < 12
            || candidate.y < 12
            || candidate.x >= info.width as i32 - 12
            || candidate.y >= info.height as i32 - 12
        {
            continue;
        }
        if stars.iter().any(|star: &Star| {
            (star.x - candidate.x as f32).hypot(star.y - candidate.y as f32) < 24.0
        }) {
            continue;
        }
        let nominal = (1_i32 << info.native_bits) - 1;
        let mut aperture_peak = 0;
        for y in candidate.y - 2..=candidate.y + 2 {
            for x in candidate.x - 2..=candidate.x + 2 {
                aperture_peak = aperture_peak.max(peak_value(data, info, x, y));
            }
        }
        let maximum = saturation_level.unwrap_or({
            if aperture_peak > nominal {
                65535
            } else {
                nominal
            }
        });
        let measured = find_star(data, info, candidate.x, candidate.y, 3, maximum, 1.5, 20.0)?;
        if measured.mass <= 0.0 || !measured.x.is_finite() || !measured.y.is_finite() {
            continue;
        }
        let center_x = (measured.x + sensor_offset) as f32;
        let center_y = (measured.y + sensor_offset) as f32;
        let rounded_x = round_positive(center_x);
        let rounded_y = round_positive(center_y);
        if rounded_x < 12
            || rounded_x > info.width as i32 - 13
            || rounded_y < 12
            || rounded_y > info.height as i32 - 13
        {
            continue;
        }
        if stars
            .iter()
            .any(|star: &Star| (star.x - center_x).hypot(star.y - center_y) < 24.0)
            || rejected
                .iter()
                .any(|star: &Star| (star.x - center_x).hypot(star.y - center_y) < 1.0)
        {
            continue;
        }
        aperture_peak = 0;
        for y in rounded_y - 2..=rounded_y + 2 {
            for x in rounded_x - 2..=rounded_x + 2 {
                aperture_peak = aperture_peak.max(peak_value(data, info, x, y));
            }
        }
        let star = Star {
            x: center_x,
            y: center_y,
            snr: measured.snr as f32,
            flux: measured.mass as f32,
            radius: measured.radius as f32,
            saturated: measured.result == FindResult::Saturated
                || aperture_peak >= maximum - (maximum / 1000).max(1),
            hfd: measured.hfd as f32,
            peak_fraction: aperture_peak as f32 / maximum as f32,
        };
        if measured.result.found() && usable(star, false) {
            stars.push(star);
        } else if rejected.len() < max_stars {
            rejected.push(star);
        }
    }
    let mut result = if include_rejected {
        stars.extend(rejected);
        stars
    } else if stars.is_empty() {
        rejected
    } else {
        stars
    };
    result.sort_by(|left, right| right.flux.total_cmp(&left.flux));
    Ok(result)
}

pub fn flatten_stars(stars: &[Star]) -> Vec<f32> {
    let mut result = Vec::with_capacity(stars.len() * 8);
    for star in stars {
        result.extend_from_slice(&[
            star.x,
            star.y,
            star.snr,
            star.flux,
            star.radius,
            if star.saturated { 1.0 } else { 0.0 },
            star.hfd,
            star.peak_fraction,
        ]);
    }
    result
}

#[cfg(test)]
mod tests {
    use super::{FindResult, FrameInfo, SampleLayout, detect_stars, find_star, flatten_stars};

    fn mono_frame(width: usize, height: usize) -> Vec<u8> {
        let mut data = vec![0_u8; width * height * 2];
        for y in 0..height {
            for x in 0..width {
                let dx = x as f64 - width as f64 * 0.5;
                let dy = y as f64 - height as f64 * 0.5;
                let value = 1000.0 + 5000.0 * (-((dx * dx + dy * dy) / 8.0)).exp();
                let sample = value as u16;
                let offset = (y * width + x) * 2;
                data[offset..offset + 2].copy_from_slice(&sample.to_le_bytes());
            }
        }
        data
    }

    fn info(width: usize, height: usize) -> FrameInfo {
        FrameInfo {
            width,
            height,
            bytes_per_pixel: 2,
            native_bits: 16,
            bayer: false,
            layout: SampleLayout::U16,
        }
    }

    #[test]
    fn centered_mono_star_is_measured_and_detected() {
        let width = 64;
        let height = 64;
        let data = mono_frame(width, height);
        let measurement =
            find_star(&data, info(width, height), 32, 32, 3, 65535, 1.5, 20.0).unwrap();
        assert_eq!(FindResult::Ok, measurement.result);
        assert!((measurement.x - 32.0).abs() < 1e-10);
        assert!((measurement.y - 32.0).abs() < 1e-10);
        let stars = detect_stars(&data, info(width, height), 16, None, None, false).unwrap();
        assert_eq!(1, stars.len());
        assert_eq!(8, flatten_stars(&stars).len());
    }

    #[test]
    fn truncated_frame_is_rejected() {
        let error = detect_stars(&[0; 10], info(64, 64), 16, None, None, false)
            .expect_err("truncated frame");
        assert_eq!("Guide frame data is truncated", error);
    }

    #[test]
    fn detection_is_deterministic() {
        let width = 64;
        let height = 64;
        let data = mono_frame(width, height);
        let first = detect_stars(&data, info(width, height), 16, None, None, true).unwrap();
        let second = detect_stars(&data, info(width, height), 16, None, None, true).unwrap();
        assert_eq!(flatten_stars(&first), flatten_stars(&second));
    }
}
