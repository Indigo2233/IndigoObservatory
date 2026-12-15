pub const DISPLAY_GAMMA: f32 = 1.55;
const HISTOGRAM_BINS: usize = 65_536;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DisplayWindow {
    pub black: i32,
    pub white: i32,
}

impl DisplayWindow {
    pub fn range(self) -> i32 {
        (self.white - self.black).max(1)
    }

    pub fn normalize(self, value: i32) -> f32 {
        ((i64::from(value) - i64::from(self.black)) as f32 / self.range() as f32).clamp(0.0, 1.0)
    }

    pub fn to8(self, value: i32) -> i32 {
        (self.normalize(value) * 255.0) as i32
    }
}

fn java_round(value: f64) -> i32 {
    if value.is_nan() {
        return 0;
    }
    let rounded = (value + 0.5).floor();
    if rounded <= i32::MIN as f64 {
        i32::MIN
    } else if rounded >= i32::MAX as f64 {
        i32::MAX
    } else {
        rounded as i32
    }
}

pub fn fits_window(
    values: &[i32],
    low_fraction: f64,
    high_fraction: f64,
) -> Result<DisplayWindow, String> {
    if values.is_empty() {
        return Err("FITS sample buffer is empty".into());
    }
    let mut minimum = i32::MAX;
    let mut maximum = i32::MIN;
    for value in values {
        minimum = minimum.min(*value);
        maximum = maximum.max(*value);
    }
    if maximum <= minimum {
        return Ok(DisplayWindow {
            black: minimum,
            white: minimum.saturating_add(1),
        });
    }
    window_from_histogram(
        values.iter().copied(),
        values.len(),
        minimum,
        maximum,
        low_fraction,
        high_fraction,
    )
}

pub fn fits_window_planes(
    planes: &[Vec<i32>],
    low_fraction: f64,
    high_fraction: f64,
) -> Result<DisplayWindow, String> {
    if planes.is_empty() || planes.iter().any(Vec::is_empty) {
        return Err("FITS sample buffers are empty".into());
    }
    let mut minimum = i32::MAX;
    let mut maximum = i32::MIN;
    let mut count = 0_usize;
    for plane in planes {
        count = count
            .checked_add(plane.len())
            .ok_or_else(|| "FITS sample count overflow".to_string())?;
        for value in plane {
            minimum = minimum.min(*value);
            maximum = maximum.max(*value);
        }
    }
    if maximum <= minimum {
        return Ok(DisplayWindow {
            black: minimum,
            white: minimum.saturating_add(1),
        });
    }
    window_from_histogram(
        planes.iter().flat_map(|plane| plane.iter().copied()),
        count,
        minimum,
        maximum,
        low_fraction,
        high_fraction,
    )
}

fn window_from_histogram(
    values: impl Iterator<Item = i32>,
    count: usize,
    minimum: i32,
    maximum: i32,
    low_fraction: f64,
    high_fraction: f64,
) -> Result<DisplayWindow, String> {
    let mut bins = vec![0_u32; HISTOGRAM_BINS];
    let span = i64::from(maximum) - i64::from(minimum);
    for value in values {
        let bin = ((i64::from(value) - i64::from(minimum)) * (HISTOGRAM_BINS as i64 - 1) / span)
            .clamp(0, HISTOGRAM_BINS as i64 - 1) as usize;
        bins[bin] = bins[bin]
            .checked_add(1)
            .ok_or_else(|| "FITS histogram overflow".to_string())?;
    }
    let percentile = |fraction: f64| {
        let target = (count as f64 * fraction.clamp(0.0, 1.0)) as usize;
        let target = target.min(count - 1);
        let mut cumulative = 0_usize;
        for (bin, amount) in bins.iter().copied().enumerate() {
            cumulative += amount as usize;
            if cumulative > target {
                return (i64::from(minimum) + span * bin as i64 / (HISTOGRAM_BINS as i64 - 1))
                    as i32;
            }
        }
        maximum
    };
    let black = percentile(low_fraction);
    let white = percentile(high_fraction).max(black.saturating_add(1));
    Ok(DisplayWindow { black, white })
}

pub fn apply_display_tone_curve(
    pixels: &mut [i32],
    gamma: f32,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    if pixels.is_empty() || gamma <= 0.0 {
        return Ok(());
    }
    let mut lookup = [0_i32; 256];
    for (value, destination) in lookup.iter_mut().enumerate() {
        let normalized = value as f64 / 255.0;
        *destination = java_round(normalized.powf(f64::from(gamma)) * 255.0).clamp(0, 255);
    }
    for (index, pixel) in pixels.iter_mut().enumerate() {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("FITS display tone curve cancelled".into());
        }
        let value = *pixel;
        let source_red = (value >> 16) & 0xff;
        let source_green = (value >> 8) & 0xff;
        let source_blue = value & 0xff;
        let luma = (source_red * 299 + source_green * 587 + source_blue * 114) / 1000;
        if luma == 0 {
            continue;
        }
        let scale = lookup[luma as usize] as f32 / luma as f32;
        let red = java_round(f64::from(source_red as f32 * scale)).clamp(0, 255);
        let green = java_round(f64::from(source_green as f32 * scale)).clamp(0, 255);
        let blue = java_round(f64::from(source_blue as f32 * scale)).clamp(0, 255);
        *pixel = (0xff_u32 << 24) as i32 | (red << 16) | (green << 8) | blue;
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::{DisplayWindow, apply_display_tone_curve, fits_window};

    #[test]
    fn percentile_window_rejects_sparse_outliers() {
        let mut values = (0..10_000)
            .map(|index| 100 + index % 101)
            .collect::<Vec<_>>();
        values[0] = -20_000;
        values[1] = 40_000;
        let window = fits_window(&values, 0.01, 0.99).expect("window");
        assert!((100..=102).contains(&window.black));
        assert!((198..=201).contains(&window.white));
    }

    #[test]
    fn tone_curve_preserves_endpoints_and_lowers_midtones() {
        let window = DisplayWindow {
            black: 100,
            white: 200,
        };
        assert_eq!(window.normalize(50), 0.0);
        assert!((window.normalize(150) - 0.5).abs() < 0.001);
        assert_eq!(window.normalize(250), 1.0);
        assert_eq!(window.to8(50), 0);
        assert_eq!(window.to8(150), 127);
        assert_eq!(window.to8(250), 255);

        let mut pixels = [0xff00_0000_u32 as i32, 0xff80_8080_u32 as i32];
        apply_display_tone_curve(&mut pixels, 1.55, || false).expect("tone curve");
        assert_eq!(pixels[0], 0xff00_0000_u32 as i32);
        assert!((84..=96).contains(&((pixels[1] >> 8) & 0xff)));
    }
}
