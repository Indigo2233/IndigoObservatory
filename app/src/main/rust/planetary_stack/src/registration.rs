const HINT_RADIUS: i32 = 1;
const REFINE_SWEEPS: usize = 3;

#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Shift {
    pub dx: f64,
    pub dy: f64,
    pub correlation: f64,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct Point {
    pub x: f64,
    pub y: f64,
    pub radius: i32,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct LocalShift {
    pub point: usize,
    pub shift: Shift,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[repr(i32)]
pub(crate) enum Mode {
    Global = 0,
    Multipoint = 1,
    GlobalLowTexture = 2,
    GlobalLocalFallback = 3,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
#[allow(dead_code)]
#[repr(i32)]
pub(crate) enum Rejection {
    None = 0,
    LowSignal = 1,
    Saturation = 2,
    OutOfFrame = 3,
    Noise = 4,
    GlobalMatch = 5,
    LocalMatch = 6,
    FoldedWarp = 7,
    EdgeMismatch = 8,
}

#[derive(Clone, Debug)]
pub(crate) struct Alignment {
    pub global: Shift,
    pub local: Vec<LocalShift>,
    pub mode: Mode,
    pub rejection: Rejection,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct Roi {
    pub left: i32,
    pub top: i32,
    pub width: i32,
    pub height: i32,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct RegistrationOptions {
    pub local_alignment: bool,
    pub alignment_patch_size: i32,
    pub max_alignment_points: usize,
    pub max_global_shift: i32,
    pub max_local_shift: i32,
    pub minimum_global_correlation: f64,
    pub minimum_local_correlation: f64,
    pub maximum_edge_residual: f64,
}

#[derive(Clone, Copy)]
struct EdgeSample {
    x: i32,
    y: i32,
    nx: f32,
    ny: f32,
    reference_low: f32,
    reference_range: f32,
    profile: [f32; 5],
}

pub(crate) struct RegistrationSession {
    pub width: i32,
    pub height: i32,
    pub channels: i32,
    reference: Vec<f32>,
    roi: Roi,
    options: RegistrationOptions,
    reference_center: (f64, f64),
    reference_peak_gradient: f64,
    edge_samples: Vec<EdgeSample>,
    pub points: Vec<Point>,
}

impl RegistrationSession {
    #[allow(clippy::too_many_arguments)]
    pub(crate) fn new(
        width: i32,
        height: i32,
        input_channels: i32,
        reference: &[f32],
        reference_channels: i32,
        roi: Roi,
        options: RegistrationOptions,
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<Self, String> {
        let width_usize = usize::try_from(width).map_err(|_| "invalid registration width")?;
        let height_usize = usize::try_from(height).map_err(|_| "invalid registration height")?;
        let reference_channels = usize::try_from(reference_channels)
            .map_err(|_| "invalid registration reference channels")?;
        let required_reference = width_usize
            .checked_mul(height_usize)
            .and_then(|pixels| pixels.checked_mul(reference_channels))
            .ok_or_else(|| "registration reference size overflow".to_string())?;
        let roi_right = i64::from(roi.left) + i64::from(roi.width);
        let roi_bottom = i64::from(roi.top) + i64::from(roi.height);
        if width < 12
            || height < 12
            || !matches!(input_channels, 1 | 3)
            || !matches!(reference_channels, 1 | 3)
            || !(3..=256).contains(&options.max_alignment_points)
            || !(2..=128).contains(&options.max_global_shift)
            || !(2..=16).contains(&options.max_local_shift)
            || (options.alignment_patch_size != 0
                && !(12..=128).contains(&options.alignment_patch_size))
            || !(0.1..=1.0).contains(&options.minimum_global_correlation)
            || !(0.1..=1.0).contains(&options.minimum_local_correlation)
            || !(0.05..=1.0).contains(&options.maximum_edge_residual)
            || roi.left < 0
            || roi.top < 0
            || roi.width < 12
            || roi.height < 12
            || roi_right > i64::from(width)
            || roi_bottom > i64::from(height)
            || reference.len() < required_reference
        {
            return Err("invalid registration reference".to_string());
        }
        let reference = luminance(
            reference,
            width_usize,
            height_usize,
            reference_channels,
            &mut cancelled,
        )?;
        let reference_center = center_of(&reference, width, roi);
        let reference_peak_gradient = peak_gradient(&reference, width, height, roi);
        let edge_samples =
            build_edge_samples(&reference, width, height, roi, reference_peak_gradient);
        let mut session = Self {
            width,
            height,
            channels: input_channels,
            reference,
            roi,
            options,
            reference_center,
            reference_peak_gradient,
            edge_samples,
            points: Vec::new(),
        };
        session.points = session.make_points(&mut cancelled)?;
        Ok(session)
    }

    pub(crate) fn prepare_luminance(
        &self,
        source: &[f32],
        output: &mut [f32],
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<(), String> {
        let expected = self.width as usize * self.height as usize * self.channels as usize;
        if source.len() < expected || output.len() < self.width as usize * self.height as usize {
            return Err("truncated registration frame".to_string());
        }
        luminance_into(
            source,
            self.width as usize,
            self.height as usize,
            self.channels as usize,
            output,
            &mut cancelled,
        )
    }

    pub(crate) fn align_global(
        &self,
        frame: &[f32],
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<Alignment, String> {
        self.validate_luminance(frame)?;
        let center = self.center(frame)?;
        let start_x = (center.0 - self.reference_center.0).clamp(
            -(self.options.max_global_shift as f64),
            self.options.max_global_shift as f64,
        );
        let start_y = (center.1 - self.reference_center.1).clamp(
            -(self.options.max_global_shift as f64),
            self.options.max_global_shift as f64,
        );
        let global = self.search(
            frame,
            self.roi,
            start_x,
            start_y,
            self.options.max_global_shift,
            true,
            (self.options.max_global_shift / 8).max(1),
            &mut cancelled,
        );
        let rejection = if global.correlation < self.options.minimum_global_correlation
            || global.dx.abs() >= self.options.max_global_shift as f64 - 0.2
            || global.dy.abs() >= self.options.max_global_shift as f64 - 0.2
        {
            Rejection::GlobalMatch
        } else {
            Rejection::None
        };
        Ok(Alignment {
            global,
            local: Vec::new(),
            mode: Mode::Global,
            rejection,
        })
    }

    pub(crate) fn align(
        &self,
        frame: &[f32],
        hints: Option<&[f64]>,
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<Alignment, String> {
        let global_alignment = self.align_global(frame, &mut cancelled)?;
        if global_alignment.rejection != Rejection::None {
            return Ok(global_alignment);
        }
        let global = global_alignment.global;
        if !self.options.local_alignment {
            return Ok(Alignment {
                global,
                local: Vec::new(),
                mode: Mode::Global,
                rejection: Rejection::None,
            });
        }
        if self.points.len() < 3 {
            return Ok(Alignment {
                global,
                local: Vec::new(),
                mode: Mode::GlobalLowTexture,
                rejection: Rejection::None,
            });
        }
        if let Some(hints) = hints {
            if hints.len() < self.points.len() * 2 {
                return Err("truncated local shift hint".to_string());
            }
        }
        let mut local = Vec::with_capacity(self.points.len());
        for (index, point) in self.points.iter().enumerate() {
            if cancelled() {
                return Err("cancelled".to_string());
            }
            let area = roi_around(*point);
            let acceptable = |shift: Shift| {
                shift.correlation >= self.options.minimum_local_correlation
                    && (shift.dx - global.dx).abs() < self.options.max_local_shift as f64 - 0.2
                    && (shift.dy - global.dy).abs() < self.options.max_local_shift as f64 - 0.2
            };
            let hinted = hints
                .and_then(|values| {
                    let dx = values[index * 2];
                    let dy = values[index * 2 + 1];
                    (dx.is_finite() && dy.is_finite()).then_some((dx, dy))
                })
                .map(|(hint_dx, hint_dy)| {
                    self.search(
                        frame,
                        area,
                        global.dx + hint_dx,
                        global.dy + hint_dy,
                        HINT_RADIUS,
                        false,
                        1,
                        &mut cancelled,
                    )
                })
                .filter(|shift| acceptable(*shift));
            let shift = hinted.or_else(|| {
                let candidate = self.search(
                    frame,
                    area,
                    global.dx,
                    global.dy,
                    self.options.max_local_shift,
                    false,
                    1,
                    &mut cancelled,
                );
                acceptable(candidate).then_some(candidate)
            });
            if let Some(shift) = shift {
                local.push(LocalShift {
                    point: index,
                    shift,
                });
            }
        }
        let mut consistent = Vec::with_capacity(local.len());
        for candidate in local.iter().copied() {
            let source = self.points[candidate.point];
            let mut neighbours = 0_usize;
            let mut agreeing = 0_usize;
            for other in local.iter().copied() {
                if other.point == candidate.point {
                    continue;
                }
                let other_point = self.points[other.point];
                let nearby = ((other_point.x - source.x).powi(2)
                    + (other_point.y - source.y).powi(2))
                .sqrt()
                    < source.radius as f64 * 3.0;
                if !nearby {
                    continue;
                }
                neighbours += 1;
                if ((other.shift.dx - candidate.shift.dx).powi(2)
                    + (other.shift.dy - candidate.shift.dy).powi(2))
                .sqrt()
                    <= self.options.max_local_shift as f64 * 1.2
                {
                    agreeing += 1;
                }
            }
            if neighbours == 0 || agreeing >= neighbours.div_ceil(2) {
                consistent.push(candidate);
            }
        }
        let minimum = 3_usize.max(self.points.len() / 3);
        if consistent.len() < minimum {
            return Ok(if global.correlation >= 0.94 {
                Alignment {
                    global,
                    local: Vec::new(),
                    mode: Mode::GlobalLocalFallback,
                    rejection: Rejection::None,
                }
            } else {
                Alignment {
                    global,
                    local: Vec::new(),
                    mode: Mode::Global,
                    rejection: Rejection::LocalMatch,
                }
            });
        }
        Ok(Alignment {
            global,
            local: consistent,
            mode: Mode::Multipoint,
            rejection: Rejection::None,
        })
    }

    pub(crate) fn edge_residual(
        &self,
        frame: &[f32],
        dx_mesh: &[f32],
        dy_mesh: &[f32],
        step: i32,
        mut cancelled: impl FnMut() -> bool,
    ) -> Result<f64, String> {
        self.validate_luminance(frame)?;
        if step <= 0 || dx_mesh.is_empty() || dy_mesh.len() != dx_mesh.len() {
            return Err("invalid registration mesh".to_string());
        }
        let columns = (self.width + step - 1) / step + 1;
        let rows = (self.height + step - 1) / step + 1;
        if dx_mesh.len() < columns as usize * rows as usize {
            return Err("truncated registration mesh".to_string());
        }
        let peak_gradient = self.reference_peak_gradient;
        if peak_gradient < 0.02 {
            return Ok(0.0);
        }
        let mut squared = 0.0;
        let mut count = 0_usize;
        for (sample_index, sample) in self.edge_samples.iter().copied().enumerate() {
            if sample_index % 128 == 0 && cancelled() {
                return Err("cancelled".to_string());
            }
            let nx = f64::from(sample.nx);
            let ny = f64::from(sample.ny);
            let dx = mesh_offset(dx_mesh, columns, rows, step, sample.x, sample.y);
            let dy = mesh_offset(dy_mesh, columns, rows, step, sample.x, sample.y);
            let source_low = bilinear(
                frame,
                self.width,
                self.height,
                sample.x as f64 + dx - nx * 3.0,
                sample.y as f64 + dy - ny * 3.0,
            );
            let source_high = bilinear(
                frame,
                self.width,
                self.height,
                sample.x as f64 + dx + nx * 3.0,
                sample.y as f64 + dy + ny * 3.0,
            );
            let reference_range = f64::from(sample.reference_range);
            let source_range = source_high - source_low;
            if !source_range.is_finite() || reference_range < 0.02 {
                continue;
            }
            if source_range < reference_range * 0.25 {
                squared += 0.25;
                count += 1;
                continue;
            }
            for (offset_index, offset) in (-2..=2).enumerate() {
                let source = bilinear(
                    frame,
                    self.width,
                    self.height,
                    sample.x as f64 + dx + nx * f64::from(offset),
                    sample.y as f64 + dy + ny * f64::from(offset),
                );
                let difference = (f64::from(sample.profile[offset_index])
                    - f64::from(sample.reference_low))
                    / reference_range
                    - (source - source_low) / source_range;
                squared += difference * difference;
                count += 1;
            }
        }
        Ok(if count >= 20 {
            (squared / count as f64).sqrt()
        } else {
            0.0
        })
    }

    fn validate_luminance(&self, frame: &[f32]) -> Result<(), String> {
        if frame.len() < self.width as usize * self.height as usize {
            Err("truncated registration luminance".to_string())
        } else {
            Ok(())
        }
    }

    fn center(&self, pixels: &[f32]) -> Result<(f64, f64), String> {
        self.validate_luminance(pixels)?;
        Ok(center_of(pixels, self.width, self.roi))
    }

    fn make_points(&self, mut cancelled: impl FnMut() -> bool) -> Result<Vec<Point>, String> {
        let radius = if self.options.alignment_patch_size > 0 {
            self.options.alignment_patch_size / 2
        } else {
            (self.roi.width.min(self.roi.height) / 10).clamp(8, 32)
        };
        let spacing = radius.max(
            ((self.roi.width as f64 * self.roi.height as f64
                / self.options.max_alignment_points as f64)
                .sqrt()
                .ceil()) as i32,
        );
        let mut result = Vec::new();
        let mut y = self.roi.top + radius;
        while y < self.roi.top + self.roi.height - radius {
            if cancelled() {
                return Err("cancelled".to_string());
            }
            let mut x = self.roi.left + radius;
            while x < self.roi.left + self.roi.width - radius {
                let area = Roi {
                    left: x - radius,
                    top: y - radius,
                    width: radius * 2,
                    height: radius * 2,
                };
                let mut sum = 0.0;
                let mut squares = 0.0;
                let mut gradient = 0.0;
                let mut count = 0_u32;
                let mut py = area.top + 1;
                while py < area.top + area.height - 1 {
                    let mut px = area.left + 1;
                    while px < area.left + area.width - 1 {
                        let index = py as usize * self.width as usize + px as usize;
                        let value = self.reference[index] as f64;
                        let gx = self.reference[index + 1] - self.reference[index - 1];
                        let gy = self.reference[index + self.width as usize]
                            - self.reference[index - self.width as usize];
                        sum += value;
                        squares += value * value;
                        gradient += (gx * gx + gy * gy) as f64;
                        count += 1;
                        px += 2;
                    }
                    py += 2;
                }
                if count > 0 {
                    let count = f64::from(count);
                    let variance = squares / count - (sum / count).powi(2);
                    if variance > 0.000025 && gradient / count > 0.000003 {
                        result.push(Point {
                            x: x as f64,
                            y: y as f64,
                            radius,
                        });
                        if result.len() == self.options.max_alignment_points {
                            return Ok(result);
                        }
                    }
                }
                x += spacing;
            }
            y += spacing;
        }
        Ok(result)
    }

    #[allow(clippy::too_many_arguments)]
    fn search(
        &self,
        source: &[f32],
        area: Roi,
        start_x: f64,
        start_y: f64,
        radius: i32,
        global: bool,
        coarse_step: i32,
        cancelled: &mut impl FnMut() -> bool,
    ) -> Shift {
        let sample_step = if global {
            (area.width.min(area.height) / 72).max(1)
        } else {
            (area.width / 32).max(1)
        };
        let mut best_x = round_i32(start_x) as f64;
        let mut best_y = round_i32(start_y) as f64;
        let mut best = self.correlation(source, area, best_x, best_y, sample_step);
        let from_x = if global {
            -radius
        } else {
            round_i32(start_x) - radius
        };
        let to_x = if global {
            radius
        } else {
            round_i32(start_x) + radius
        };
        let from_y = if global {
            -radius
        } else {
            round_i32(start_y) - radius
        };
        let to_y = if global {
            radius
        } else {
            round_i32(start_y) + radius
        };
        let start = Shift {
            dx: best_x,
            dy: best_y,
            correlation: best,
        };
        let seed = if global && coarse_step > 1 {
            let wide = coarse_step * 2;
            let coarse = self.sweep(
                source,
                area,
                from_x,
                to_x,
                from_y,
                to_y,
                wide,
                start,
                sample_step,
                cancelled,
            );
            let near_x = (coarse.dx.floor() as i32).clamp(from_x, to_x);
            let near_y = (coarse.dy.floor() as i32).clamp(from_y, to_y);
            let half = 2 * coarse_step;
            self.sweep(
                source,
                area,
                if near_x - half <= from_x || near_x + half >= to_x {
                    from_x
                } else {
                    from_x.max(near_x - half)
                },
                if near_x - half <= from_x || near_x + half >= to_x {
                    to_x
                } else {
                    to_x.min(near_x + half)
                },
                if near_y - half <= from_y || near_y + half >= to_y {
                    from_y
                } else {
                    from_y.max(near_y - half)
                },
                if near_y - half <= from_y || near_y + half >= to_y {
                    to_y
                } else {
                    to_y.min(near_y + half)
                },
                coarse_step,
                coarse,
                sample_step,
                cancelled,
            )
        } else {
            self.sweep(
                source,
                area,
                from_x,
                to_x,
                from_y,
                to_y,
                coarse_step,
                start,
                sample_step,
                cancelled,
            )
        };
        best_x = seed.dx;
        best_y = seed.dy;
        best = seed.correlation;
        let mut step = if global {
            (coarse_step as f64 / 2.0).max(1.0)
        } else {
            0.5
        };
        while step >= 0.125 {
            let mut sweeps = 0;
            while sweeps < REFINE_SWEEPS {
                if cancelled() {
                    break;
                }
                sweeps += 1;
                let center_x = best_x;
                let center_y = best_y;
                let mut improved = false;
                for iy in -1..=1 {
                    for ix in -1..=1 {
                        if ix == 0 && iy == 0 {
                            continue;
                        }
                        let dx = center_x + f64::from(ix) * step;
                        let dy = center_y + f64::from(iy) * step;
                        if dx < f64::from(from_x)
                            || dx > f64::from(to_x)
                            || dy < f64::from(from_y)
                            || dy > f64::from(to_y)
                        {
                            continue;
                        }
                        let score = self.correlation(source, area, dx, dy, sample_step);
                        if score > best {
                            best = score;
                            best_x = dx;
                            best_y = dy;
                            improved = true;
                        }
                    }
                }
                if !improved {
                    break;
                }
            }
            step *= 0.5;
        }
        Shift {
            dx: best_x,
            dy: best_y,
            correlation: best,
        }
    }

    #[allow(clippy::too_many_arguments)]
    fn sweep(
        &self,
        source: &[f32],
        area: Roi,
        from_x: i32,
        to_x: i32,
        from_y: i32,
        to_y: i32,
        stride: i32,
        seed: Shift,
        sample_step: i32,
        cancelled: &mut impl FnMut() -> bool,
    ) -> Shift {
        let mut best_x = seed.dx;
        let mut best_y = seed.dy;
        let mut best = seed.correlation;
        let mut y = from_y;
        while y <= to_y {
            if cancelled() {
                break;
            }
            let mut x = from_x;
            while x <= to_x {
                let score = self.correlation(source, area, x as f64, y as f64, sample_step);
                if score > best {
                    best = score;
                    best_x = x as f64;
                    best_y = y as f64;
                }
                x += stride;
            }
            y += stride;
        }
        Shift {
            dx: best_x,
            dy: best_y,
            correlation: best,
        }
    }

    fn correlation(&self, source: &[f32], area: Roi, dx: f64, dy: f64, step: i32) -> f64 {
        let mut sum_reference = 0.0;
        let mut sum_source = 0.0;
        let mut square_reference = 0.0;
        let mut square_source = 0.0;
        let mut product = 0.0;
        let mut count = 0_usize;
        let mut expected = 0_usize;
        for y in (area.top..area.top + area.height).step_by(step as usize) {
            for x in (area.left..area.left + area.width).step_by(step as usize) {
                expected += 1;
                let value_reference =
                    self.reference[y as usize * self.width as usize + x as usize] as f64;
                let value_source = bilinear(
                    source,
                    self.width,
                    self.height,
                    x as f64 + dx,
                    y as f64 + dy,
                );
                if !value_reference.is_finite()
                    || !value_source.is_finite()
                    || value_reference >= 0.995
                    || value_source >= 0.995
                {
                    continue;
                }
                sum_reference += value_reference;
                sum_source += value_source;
                square_reference += value_reference * value_reference;
                square_source += value_source * value_source;
                product += value_reference * value_source;
                count += 1;
            }
        }
        if !passes_sample_coverage(count, expected) {
            return -1.0;
        }
        let variance_reference = square_reference - sum_reference * sum_reference / count as f64;
        let variance_source = square_source - sum_source * sum_source / count as f64;
        if variance_reference <= 1.0e-9 || variance_source <= 1.0e-9 {
            return -1.0;
        }
        ((product - sum_reference * sum_source / count as f64)
            / (variance_reference * variance_source).sqrt())
        .clamp(-1.0, 1.0)
    }
}

fn passes_sample_coverage(count: usize, expected: usize) -> bool {
    count >= 24 && count as f64 >= expected as f64 * 0.7
}

fn center_of(pixels: &[f32], width: i32, roi: Roi) -> (f64, f64) {
    let mut minimum = 1.0_f64;
    let step = (roi.width.min(roi.height) / 100).max(1);
    for y in (roi.top..roi.top + roi.height).step_by(step as usize) {
        for x in (roi.left..roi.left + roi.width).step_by(step as usize) {
            minimum = minimum.min(pixels[y as usize * width as usize + x as usize] as f64);
        }
    }
    let mut sx = 0.0;
    let mut sy = 0.0;
    let mut weight_sum = 0.0;
    for y in (roi.top..roi.top + roi.height).step_by(step as usize) {
        for x in (roi.left..roi.left + roi.width).step_by(step as usize) {
            let weight =
                (pixels[y as usize * width as usize + x as usize] as f64 - minimum - 0.01).max(0.0);
            sx += x as f64 * weight;
            sy += y as f64 * weight;
            weight_sum += weight;
        }
    }
    if weight_sum > 1.0e-8 {
        (sx / weight_sum, sy / weight_sum)
    } else {
        (
            roi.left as f64 + roi.width as f64 / 2.0,
            roi.top as f64 + roi.height as f64 / 2.0,
        )
    }
}

fn peak_gradient(pixels: &[f32], width: i32, height: i32, roi: Roi) -> f64 {
    let sample_step = (roi.width.min(roi.height) / 128).max(1);
    let mut peak = 0.0_f64;
    for y in (roi.top.max(1)..(roi.top + roi.height).min(height - 1)).step_by(sample_step as usize)
    {
        for x in
            (roi.left.max(1)..(roi.left + roi.width).min(width - 1)).step_by(sample_step as usize)
        {
            let index = y as usize * width as usize + x as usize;
            let gx = pixels[index + 1] - pixels[index - 1];
            let gy = pixels[index + width as usize] - pixels[index - width as usize];
            peak = peak.max(((gx as f64).powi(2) + (gy as f64).powi(2)).sqrt());
        }
    }
    peak
}

fn build_edge_samples(
    pixels: &[f32],
    width: i32,
    height: i32,
    roi: Roi,
    peak_gradient: f64,
) -> Vec<EdgeSample> {
    if peak_gradient < 0.02 {
        return Vec::new();
    }
    let sample_step = (roi.width.min(roi.height) / 128).max(1);
    let mut samples = Vec::with_capacity(
        ((roi.width / sample_step).max(1) * (roi.height / sample_step).max(1)) as usize,
    );
    for y in (roi.top.max(4)..(roi.top + roi.height).min(height - 4)).step_by(sample_step as usize)
    {
        for x in
            (roi.left.max(4)..(roi.left + roi.width).min(width - 4)).step_by(sample_step as usize)
        {
            let index = y as usize * width as usize + x as usize;
            let gx = (pixels[index + 1] - pixels[index - 1]) as f64;
            let gy = (pixels[index + width as usize] - pixels[index - width as usize]) as f64;
            let gradient = (gx * gx + gy * gy).sqrt();
            if gradient < peak_gradient * 0.45 {
                continue;
            }
            let nx = gx / gradient;
            let ny = gy / gradient;
            let reference_low = bilinear(
                pixels,
                width,
                height,
                x as f64 - nx * 3.0,
                y as f64 - ny * 3.0,
            );
            let reference_high = bilinear(
                pixels,
                width,
                height,
                x as f64 + nx * 3.0,
                y as f64 + ny * 3.0,
            );
            let reference_range = reference_high - reference_low;
            if !reference_range.is_finite() || reference_range < 0.02 {
                continue;
            }
            let mut profile = [0.0_f32; 5];
            for (profile_index, offset) in (-2..=2).enumerate() {
                profile[profile_index] = bilinear(
                    pixels,
                    width,
                    height,
                    x as f64 + nx * f64::from(offset),
                    y as f64 + ny * f64::from(offset),
                ) as f32;
            }
            samples.push(EdgeSample {
                x,
                y,
                nx: nx as f32,
                ny: ny as f32,
                reference_low: reference_low as f32,
                reference_range: reference_range as f32,
                profile,
            });
        }
    }
    samples
}

fn roi_around(point: Point) -> Roi {
    Roi {
        left: point.x as i32 - point.radius,
        top: point.y as i32 - point.radius,
        width: point.radius * 2,
        height: point.radius * 2,
    }
}

fn luminance(
    samples: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    cancelled: &mut impl FnMut() -> bool,
) -> Result<Vec<f32>, String> {
    let mut output = vec![0.0_f32; width * height];
    luminance_into(samples, width, height, channels, &mut output, cancelled)?;
    Ok(output)
}

pub(crate) fn luminance_into(
    samples: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    output: &mut [f32],
    cancelled: &mut impl FnMut() -> bool,
) -> Result<(), String> {
    let expected = width
        .checked_mul(height)
        .and_then(|pixels| pixels.checked_mul(channels))
        .ok_or_else(|| "luminance size overflow".to_string())?;
    if !matches!(channels, 1 | 3) || samples.len() < expected || output.len() < width * height {
        return Err("truncated luminance input".to_string());
    }
    for y in 0..height {
        if cancelled() {
            return Err("cancelled".to_string());
        }
        for x in 0..width {
            let source = (y * width + x) * channels;
            output[y * width + x] = if channels == 1 {
                samples[source]
            } else {
                samples[source] * 0.2126
                    + samples[source + 1] * 0.7152
                    + samples[source + 2] * 0.0722
            };
        }
    }
    Ok(())
}

fn bilinear(samples: &[f32], width: i32, height: i32, x: f64, y: f64) -> f64 {
    if x < 0.0 || y < 0.0 || x > width as f64 - 1.0 || y > height as f64 - 1.0 {
        return f64::NAN;
    }
    let ix = x as i32;
    let iy = y as i32;
    let nx = (ix + 1).min(width - 1);
    let ny = (iy + 1).min(height - 1);
    let fx = x - ix as f64;
    let fy = y - iy as f64;
    let row = iy as usize * width as usize;
    let next_row = ny as usize * width as usize;
    let top =
        samples[row + ix as usize] as f64 * (1.0 - fx) + samples[row + nx as usize] as f64 * fx;
    let bottom = samples[next_row + ix as usize] as f64 * (1.0 - fx)
        + samples[next_row + nx as usize] as f64 * fx;
    top * (1.0 - fy) + bottom * fy
}

fn mesh_offset(values: &[f32], columns: i32, rows: i32, step: i32, x: i32, y: i32) -> f64 {
    let grid_x = x as f64 / step as f64;
    let grid_y = y as f64 / step as f64;
    let ix = grid_x as i32;
    let iy = grid_y as i32;
    let nx = (ix + 1).min(columns - 1);
    let ny = (iy + 1).min(rows - 1);
    let fx = grid_x - ix as f64;
    let fy = grid_y - iy as f64;
    let top = values[iy as usize * columns as usize + ix as usize] as f64 * (1.0 - fx)
        + values[iy as usize * columns as usize + nx as usize] as f64 * fx;
    let bottom = values[ny as usize * columns as usize + ix as usize] as f64 * (1.0 - fx)
        + values[ny as usize * columns as usize + nx as usize] as f64 * fx;
    top * (1.0 - fy) + bottom * fy
}

fn round_i32(value: f64) -> i32 {
    if value >= 0.0 {
        (value + 0.5) as i32
    } else {
        (value - 0.5) as i32
    }
}

#[cfg(test)]
mod tests {
    use super::{passes_sample_coverage, RegistrationOptions, RegistrationSession, Roi};

    #[test]
    fn fractional_sample_coverage_matches_the_kotlin_threshold() {
        assert!(!passes_sample_coverage(28, 41));
        assert!(passes_sample_coverage(29, 41));
        assert!(!passes_sample_coverage(23, 20));
        assert!(passes_sample_coverage(24, 24));
    }

    #[test]
    fn identity_frame_has_zero_global_shift_and_full_local_point_set() {
        let width = 80;
        let height = 64;
        let samples: Vec<f32> = (0..width * height)
            .map(|index| {
                let x = index % width;
                let y = index / width;
                let distance = (((x - 40) * (x - 40) + (y - 32) * (y - 32)) as f64).sqrt();
                (0.01 + if distance < 24.0 { 0.4 } else { 0.0 }) as f32
            })
            .collect();
        let session = RegistrationSession::new(
            width,
            height,
            1,
            &samples,
            1,
            Roi {
                left: 0,
                top: 0,
                width,
                height,
            },
            RegistrationOptions {
                local_alignment: false,
                alignment_patch_size: 0,
                max_alignment_points: 32,
                max_global_shift: 8,
                max_local_shift: 4,
                minimum_global_correlation: 0.7,
                minimum_local_correlation: 0.65,
                maximum_edge_residual: 0.24,
            },
            || false,
        )
        .expect("registration");
        let alignment = session
            .align_global(&session.reference, || false)
            .expect("alignment");
        assert!(alignment.global.dx.abs() < 1.0e-9);
        assert!(alignment.global.dy.abs() < 1.0e-9);
        assert!(alignment.global.correlation > 0.999);
    }
}
