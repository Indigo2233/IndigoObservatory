//! Deterministic star-field detection used by deep-sky registration.

use crate::error::{BackendError, BackendResult};

const MAX_PIXELS: usize = 16_777_216;

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct DetectedStar {
    pub x: f64,
    pub y: f64,
    pub flux: f64,
    pub radius: f64,
    pub elongation: f64,
}

#[derive(Debug, Clone, PartialEq)]
pub struct StarField {
    pub stars: Vec<DetectedStar>,
    pub background: f64,
    pub noise: f64,
    pub median_elongation: f64,
}

#[derive(Default)]
pub struct DetectorWorkspace {
    samples: Vec<f64>,
    differences: Vec<f64>,
}

impl DetectorWorkspace {
    pub fn retained_bytes(&self) -> usize {
        self.samples
            .capacity()
            .saturating_add(self.differences.capacity())
            .saturating_mul(std::mem::size_of::<f64>())
    }

    pub fn release(&mut self) {
        self.samples = Vec::new();
        self.differences = Vec::new();
    }

    pub fn detect(
        &mut self,
        samples: &[f32],
        width: usize,
        height: usize,
        channels: usize,
        maximum_stars: usize,
        cancelled: &mut dyn FnMut() -> bool,
    ) -> BackendResult<StarField> {
        let pixels = width
            .checked_mul(height)
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        if pixels > MAX_PIXELS {
            return Err(BackendError::Message(
                "star detection exceeds the 16 MP image budget".into(),
            ));
        }
        if channels != 1 && channels != 3 {
            return Err(BackendError::Message(
                "star detection supports one or three channels".into(),
            ));
        }
        let required = pixels
            .checked_mul(channels)
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        if samples.len() < required {
            return Err(BackendError::BufferLengthMismatch {
                name: "samples",
                expected: required,
                actual: samples.len(),
            });
        }
        if width < 16 || height < 16 {
            return Ok(StarField {
                stars: Vec::new(),
                background: 0.0,
                noise: 0.0,
                median_elongation: 1.0,
            });
        }

        let luminance = |pixel: usize| -> f64 {
            if channels == 1 {
                f64::from(samples[pixel])
            } else {
                let index = pixel * 3;
                f64::from(samples[index]) * 0.2126
                    + f64::from(samples[index + 1]) * 0.7152
                    + f64::from(samples[index + 2]) * 0.0722
            }
        };

        self.samples.clear();
        self.differences.clear();
        let stride = ((pixels as f64 / 12_000.0).sqrt() as usize).max(1);
        let mut y = 1;
        while y < height - 1 {
            let mut x = 1;
            while x < width - 1 {
                let value = luminance(y * width + x);
                self.samples.push(value);
                self.differences
                    .push((value - luminance(y * width + x + 1)).abs());
                x += stride;
            }
            y += stride;
        }
        if cancelled() {
            return Err(cancelled_error());
        }
        let background = median(&mut self.samples);
        let noise = (median(&mut self.differences) / 0.953_872_6).max(1.0 / 65_535.0);

        const CELL: usize = 48;
        let grid_width = width.div_ceil(CELL);
        let grid_height = height.div_ceil(CELL);
        let mut local_background = vec![0.0_f64; grid_width * grid_height];
        let batch_size = grid_width.clamp(1, 96);
        let mut cell_samples: Vec<Vec<f64>> = (0..batch_size)
            .map(|_| Vec::with_capacity(CELL * CELL / 9))
            .collect();
        for gy in 0..grid_height {
            let mut first = 0;
            while first < grid_width {
                if cancelled() {
                    return Err(cancelled_error());
                }
                let cells_in_batch = batch_size.min(grid_width - first);
                for cell in &mut cell_samples[..cells_in_batch] {
                    cell.clear();
                }
                let y_end = height.min((gy + 1) * CELL);
                let mut sy = gy * CELL;
                while sy < y_end {
                    for (offset, cell) in cell_samples[..cells_in_batch].iter_mut().enumerate() {
                        let x0 = (first + offset) * CELL;
                        let x_end = width.min(x0 + CELL);
                        let mut sx = x0;
                        while sx < x_end {
                            cell.push(luminance(sy * width + sx));
                            sx += 3;
                        }
                    }
                    sy += 3;
                }
                for (offset, cell) in cell_samples[..cells_in_batch].iter_mut().enumerate() {
                    local_background[gy * grid_width + first + offset] = median(cell);
                }
                first += batch_size;
            }
        }

        let mut candidates = Vec::new();
        let mut y = 6;
        while y < height - 6 {
            if cancelled() {
                return Err(cancelled_error());
            }
            let mut x = 6;
            while x < width - 6 {
                let peak = luminance(y * width + x);
                if peak < local_background[(y / CELL) * grid_width + x / CELL] + noise * 5.0 {
                    x += 1;
                    continue;
                }
                let mut maximum = true;
                'neighbours: for oy in -1_isize..=1 {
                    for ox in -1_isize..=1 {
                        if ox == 0 && oy == 0 {
                            continue;
                        }
                        let nx = x as isize + ox;
                        let ny = y as isize + oy;
                        let neighbour = luminance(ny as usize * width + nx as usize);
                        let neighbour_position = (nx as usize, ny as usize);
                        if neighbour > peak || (neighbour == peak && neighbour_position < (x, y)) {
                            maximum = false;
                            break 'neighbours;
                        }
                    }
                }
                if !maximum {
                    x += 1;
                    continue;
                }

                self.samples.clear();
                for oy in -6_i32..=6 {
                    for ox in -6_i32..=6 {
                        if ox.abs() == 6 || oy.abs() == 6 {
                            self.samples.push(luminance(
                                (y as i32 + oy) as usize * width + (x as i32 + ox) as usize,
                            ));
                        }
                    }
                }
                let base = median(&mut self.samples);
                let mut flux = 0.0_f64;
                let mut moment_x = 0.0_f64;
                let mut moment_y = 0.0_f64;
                let mut neighbour_maximum: f64 = 0.0;
                for oy in -3_i32..=3 {
                    for ox in -3_i32..=3 {
                        let sample =
                            luminance((y as i32 + oy) as usize * width + (x as i32 + ox) as usize);
                        let signal = (sample - base - noise).max(0.0);
                        if ox != 0 || oy != 0 {
                            neighbour_maximum = neighbour_maximum.max(signal);
                        }
                        flux += signal;
                        moment_x += f64::from(ox) * signal;
                        moment_y += f64::from(oy) * signal;
                    }
                }
                if flux < noise * 20.0 || peak - base > neighbour_maximum * 4.5 + noise * 5.0 {
                    x += 1;
                    continue;
                }
                let center_x = moment_x / flux;
                let center_y = moment_y / flux;
                let mut xx = 0.0_f64;
                let mut xy = 0.0_f64;
                let mut yy = 0.0_f64;
                let mut shape_flux = 0.0_f64;
                for oy in -5_i32..=5 {
                    for ox in -5_i32..=5 {
                        let sample =
                            luminance((y as i32 + oy) as usize * width + (x as i32 + ox) as usize);
                        let signal = (sample - base - 2.0 * noise).max(0.0);
                        shape_flux += signal;
                        xx += (f64::from(ox) - center_x).powi(2) * signal;
                        yy += (f64::from(oy) - center_y).powi(2) * signal;
                        xy += (f64::from(ox) - center_x) * (f64::from(oy) - center_y) * signal;
                    }
                }
                if shape_flux <= 0.0 {
                    x += 1;
                    continue;
                }
                xx /= shape_flux;
                yy /= shape_flux;
                xy /= shape_flux;
                let delta = ((xx - yy).powi(2) + 4.0 * xy * xy).sqrt();
                let major = (xx + yy + delta) / 2.0;
                let minor = (xx + yy - delta) / 2.0;
                if minor < 0.12 || center_x.abs() > 1.5 || center_y.abs() > 1.5 {
                    x += 1;
                    continue;
                }
                candidates.push(DetectedStar {
                    x: x as f64 + center_x,
                    y: y as f64 + center_y,
                    flux,
                    radius: (xx + yy).sqrt(),
                    elongation: (major / minor.max(0.01)).sqrt(),
                });
                x += 1;
            }
            y += 1;
        }
        candidates.sort_by(|left, right| {
            right
                .flux
                .total_cmp(&left.flux)
                .then_with(|| left.y.total_cmp(&right.y))
                .then_with(|| left.x.total_cmp(&right.x))
        });
        let mut chosen = Vec::with_capacity(maximum_stars.min(candidates.len()));
        for star in candidates {
            if chosen
                .iter()
                .any(|other: &DetectedStar| (other.x - star.x).hypot(other.y - star.y) < 7.0)
            {
                continue;
            }
            chosen.push(star);
            if chosen.len() >= maximum_stars {
                break;
            }
        }
        let mut elongations: Vec<f64> = chosen.iter().map(|star| star.elongation).collect();
        let median_elongation = median(&mut elongations);
        Ok(StarField {
            stars: chosen,
            background,
            noise,
            median_elongation,
        })
    }
}

fn median(values: &mut [f64]) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    values.sort_by(f64::total_cmp);
    let middle = values.len() / 2;
    if values.len() % 2 == 1 {
        values[middle]
    } else {
        (values[middle - 1] + values[middle]) / 2.0
    }
}

fn cancelled_error() -> BackendError {
    BackendError::Message("Star registration cancelled".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn field(width: usize, height: usize, shift: f64) -> Vec<f32> {
        let mut pixels = vec![0.04_f32; width * height];
        for (cx, cy) in [
            (30.25 + shift, 28.5),
            (72.75 + shift, 38.25),
            (112.5 + shift, 55.75),
            (48.5 + shift, 84.25),
            (96.25 + shift, 103.5),
            (145.0 + shift, 77.0),
        ] {
            for y in (cy as isize - 8)..=(cy as isize + 8) {
                for x in (cx as isize - 8)..=(cx as isize + 8) {
                    if x < 0 || y < 0 || x >= width as isize || y >= height as isize {
                        continue;
                    }
                    let dx = x as f64 - cx;
                    let dy = y as f64 - cy;
                    pixels[y as usize * width + x as usize] +=
                        (0.8 * (-(dx * dx + dy * dy) / 2.88).exp()) as f32;
                }
            }
        }
        pixels
    }

    #[test]
    fn detects_and_uses_workspace_again() {
        let mut workspace = DetectorWorkspace::default();
        let pixels = field(180, 140, 0.0);
        let first = workspace
            .detect(&pixels, 180, 140, 1, 20, &mut || false)
            .expect("detect");
        assert!(
            first.stars.len() >= 6,
            "detected {} stars",
            first.stars.len()
        );
        let second = workspace
            .detect(&pixels, 180, 140, 1, 20, &mut || false)
            .expect("detect again");
        assert_eq!(first, second);
        assert!(workspace.retained_bytes() > 0);
    }

    #[test]
    fn cancellation_is_observed() {
        let mut workspace = DetectorWorkspace::default();
        let pixels = field(180, 140, 0.0);
        let error = workspace
            .detect(&pixels, 180, 140, 1, 20, &mut || true)
            .expect_err("cancelled");
        assert!(error.to_string().contains("cancelled"));
    }
}
