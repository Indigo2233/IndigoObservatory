const MAX_GAIN: f32 = 4.0;
const MIN_GAIN: f32 = 0.25;
const SAMPLE_COUNT: usize = 10_000;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BackgroundBalance {
    pub gains: [f32; 3],
    pub high: i32,
    pub fade_end: i32,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ArgbRecipe {
    pub gains: [f32; 3],
    pub background: BackgroundBalance,
}

impl Default for BackgroundBalance {
    fn default() -> Self {
        Self {
            gains: [1.0; 3],
            high: 0,
            fade_end: 32,
        }
    }
}

impl Default for ArgbRecipe {
    fn default() -> Self {
        Self {
            gains: [1.0; 3],
            background: BackgroundBalance::default(),
        }
    }
}

pub fn matrix(red: f32, green: f32, blue: f32) -> [f32; 3] {
    let red = f64::from(red);
    let green = f64::from(green);
    let blue = f64::from(blue);
    [
        (-0.3649013871 * red - 0.7934794639 * green + 2.7793761244 * blue) as f32,
        (0.0713524433 * red + 1.0864368006 * green - 0.2364007716 * blue) as f32,
        (3.1869189013 * red - 1.5490042912 * green - 1.6877848393 * blue) as f32,
    ]
}

pub fn white_balance_gains(red: f32, green: f32, blue: f32) -> [f32; 3] {
    let converted = matrix(red, green, blue);
    let target = converted[1].max(0.001);
    [
        (target / converted[0].max(0.001)).clamp(MIN_GAIN, MAX_GAIN),
        1.0,
        (target / converted[2].max(0.001)).clamp(MIN_GAIN, MAX_GAIN),
    ]
}

pub fn background_white_balance_gains(red: f32, green: f32, blue: f32) -> [f32; 3] {
    let target = ((red + green + blue) / 3.0).max(0.001);
    [
        (target / red.max(0.001)).clamp(0.75, 1.35),
        (target / green.max(0.001)).clamp(0.75, 1.35),
        (target / blue.max(0.001)).clamp(0.75, 1.35),
    ]
}

#[cfg(test)]
pub fn to8bit(red: f32, green: f32, blue: f32) -> [i32; 3] {
    let converted = matrix(red, green, blue);
    converted.map(|value| (value * 255.0).clamp(0.0, 255.0) as i32)
}

#[allow(clippy::excessive_precision)]
pub fn argb(red: f32, green: f32, blue: f32, gains: [f32; 3]) -> i32 {
    let converted_red =
        -0.3649013871_f32 * red - 0.7934794639_f32 * green + 2.7793761244_f32 * blue;
    let converted_green =
        0.0713524433_f32 * red + 1.0864368006_f32 * green - 0.2364007716_f32 * blue;
    let converted_blue =
        3.1869189013_f32 * red - 1.5490042912_f32 * green - 1.6877848393_f32 * blue;
    let out_red = (converted_red * gains[0] * 255.0).clamp(0.0, 255.0) as i32;
    let out_green = (converted_green * gains[1] * 255.0).clamp(0.0, 255.0) as i32;
    let out_blue = (converted_blue * gains[2] * 255.0).clamp(0.0, 255.0) as i32;
    (0xff_u32 << 24) as i32 | (out_red << 16) | (out_green << 8) | out_blue
}

fn background_balance(
    pixels: &[i32],
    mut cancelled: impl FnMut() -> bool,
) -> Result<BackgroundBalance, String> {
    if pixels.is_empty() {
        return Ok(BackgroundBalance::default());
    }
    let mut histogram = [0_u32; 256];
    for (index, pixel) in pixels.iter().copied().enumerate() {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("LP700 background balance cancelled".into());
        }
        let red = (pixel >> 16) & 0xff;
        let green = (pixel >> 8) & 0xff;
        let blue = pixel & 0xff;
        let luma = ((red * 299 + green * 587 + blue * 114) / 1000) as usize;
        histogram[luma] = histogram[luma].saturating_add(1);
    }
    let percentile = |fraction: f64| {
        let target = (pixels.len() as f64 * fraction) as usize;
        let target = target.min(pixels.len() - 1);
        let mut cumulative = 0_usize;
        for (index, count) in histogram.iter().copied().enumerate() {
            cumulative += count as usize;
            if cumulative > target {
                return index as i32;
            }
        }
        255
    };
    let low = percentile(0.10);
    let high = percentile(0.60).max(low);
    let fade_end = (high + 32).min(255);
    let mut red = 0.0_f64;
    let mut green = 0.0_f64;
    let mut blue = 0.0_f64;
    let mut count = 0_usize;
    for (index, pixel) in pixels.iter().copied().enumerate() {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("LP700 background balance cancelled".into());
        }
        let pixel_red = (pixel >> 16) & 0xff;
        let pixel_green = (pixel >> 8) & 0xff;
        let pixel_blue = pixel & 0xff;
        let luma = (pixel_red * 299 + pixel_green * 587 + pixel_blue * 114) / 1000;
        if (low..=high).contains(&luma) {
            red += f64::from(pixel_red) / 255.0;
            green += f64::from(pixel_green) / 255.0;
            blue += f64::from(pixel_blue) / 255.0;
            count += 1;
        }
    }
    if count == 0 {
        return Ok(BackgroundBalance {
            gains: [1.0; 3],
            high,
            fade_end,
        });
    }
    Ok(BackgroundBalance {
        gains: background_white_balance_gains(
            (red / count as f64) as f32,
            (green / count as f64) as f32,
            (blue / count as f64) as f32,
        ),
        high,
        fade_end,
    })
}

pub fn apply_background_white_balance(
    pixels: &mut [i32],
    requested: Option<BackgroundBalance>,
    mut cancelled: impl FnMut() -> bool,
) -> Result<BackgroundBalance, String> {
    let balance = match requested {
        Some(value) => value,
        None => background_balance(pixels, &mut cancelled)?,
    };
    let gains = balance.gains;
    let high = balance.high;
    let fade_end = balance.fade_end;
    for (index, pixel) in pixels.iter_mut().enumerate() {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("LP700 background white balance cancelled".into());
        }
        let value = *pixel;
        let source_red = (value >> 16) & 0xff;
        let source_green = (value >> 8) & 0xff;
        let source_blue = value & 0xff;
        let luma = (source_red * 299 + source_green * 587 + source_blue * 114) / 1000;
        let weight = if luma <= high {
            1.0
        } else if luma >= fade_end {
            0.0
        } else {
            (fade_end - luma) as f32 / (fade_end - high).max(1) as f32
        };
        let mapped_red =
            (source_red as f32 * (1.0 + (gains[0] - 1.0) * weight)).clamp(0.0, 255.0) as i32;
        let mapped_green =
            (source_green as f32 * (1.0 + (gains[1] - 1.0) * weight)).clamp(0.0, 255.0) as i32;
        let mapped_blue =
            (source_blue as f32 * (1.0 + (gains[2] - 1.0) * weight)).clamp(0.0, 255.0) as i32;
        *pixel = (0xff_u32 << 24) as i32 | (mapped_red << 16) | (mapped_green << 8) | mapped_blue;
    }
    Ok(balance)
}

fn average_argb_gains(
    pixels: &[i32],
    mut cancelled: impl FnMut() -> bool,
) -> Result<[f32; 3], String> {
    let step = (pixels.len() / SAMPLE_COUNT).max(1);
    let mut red = 0.0_f32;
    let mut green = 0.0_f32;
    let mut blue = 0.0_f32;
    let mut count = 0_usize;
    for (index, pixel) in pixels.iter().copied().enumerate().step_by(step) {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("LP700 white balance cancelled".into());
        }
        red += ((pixel >> 16) & 0xff) as f32 / 255.0;
        green += ((pixel >> 8) & 0xff) as f32 / 255.0;
        blue += (pixel & 0xff) as f32 / 255.0;
        count += 1;
    }
    Ok(white_balance_gains(
        red / count as f32,
        green / count as f32,
        blue / count as f32,
    ))
}

pub fn apply_to_argb(
    pixels: &mut [i32],
    requested_gains: Option<[f32; 3]>,
    requested_recipe: Option<ArgbRecipe>,
    mut cancelled: impl FnMut() -> bool,
) -> Result<ArgbRecipe, String> {
    if pixels.is_empty() {
        return Ok(requested_recipe.unwrap_or_default());
    }
    let gains = requested_recipe
        .map(|recipe| recipe.gains)
        .or(requested_gains)
        .unwrap_or(average_argb_gains(pixels, &mut cancelled)?);
    for (index, pixel) in pixels.iter_mut().enumerate() {
        if index.is_multiple_of(16_384) && cancelled() {
            return Err("LP700 mapping cancelled".into());
        }
        let value = *pixel;
        *pixel = argb(
            ((value >> 16) & 0xff) as f32 / 255.0,
            ((value >> 8) & 0xff) as f32 / 255.0,
            (value & 0xff) as f32 / 255.0,
            gains,
        );
    }
    let background = apply_background_white_balance(
        pixels,
        requested_recipe.map(|recipe| recipe.background),
        &mut cancelled,
    )?;
    Ok(ArgbRecipe { gains, background })
}

#[allow(clippy::excessive_precision)]
pub fn map_linear_rgb(
    source: &[f32],
    width: usize,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Vec<f32>, String> {
    if !source.len().is_multiple_of(3) {
        return Err("LP700 linear RGB input must be interleaved".into());
    }
    if source.is_empty() {
        return Ok(Vec::new());
    }
    let pixel_count = source.len() / 3;
    let step = (pixel_count / SAMPLE_COUNT).max(1);
    let mut red = 0.0_f64;
    let mut green = 0.0_f64;
    let mut blue = 0.0_f64;
    let mut count = 0_usize;
    for index in (0..pixel_count).step_by(step) {
        red += f64::from(source[index * 3]);
        green += f64::from(source[index * 3 + 1]);
        blue += f64::from(source[index * 3 + 2]);
        count += 1;
    }
    let gains = white_balance_gains(
        (red / count as f64) as f32,
        (green / count as f64) as f32,
        (blue / count as f64) as f32,
    );
    let mut mapped = vec![0.0_f32; source.len()];
    for index in 0..pixel_count {
        if width > 0 && index.is_multiple_of(width) && cancelled() {
            return Err("LP700 linear RGB mapping cancelled".into());
        }
        let offset = index * 3;
        let source_red = source[offset];
        let source_green = source[offset + 1];
        let source_blue = source[offset + 2];
        mapped[offset] = ((-0.3649013871_f32 * source_red - 0.7934794639_f32 * source_green
            + 2.7793761244_f32 * source_blue)
            * gains[0])
            .clamp(0.0, 1.0);
        mapped[offset + 1] = ((0.0713524433_f32 * source_red + 1.0864368006_f32 * source_green
            - 0.2364007716_f32 * source_blue)
            * gains[1])
            .clamp(0.0, 1.0);
        mapped[offset + 2] = ((3.1869189013_f32 * source_red
            - 1.5490042912_f32 * source_green
            - 1.6877848393_f32 * source_blue)
            * gains[2])
            .clamp(0.0, 1.0);
    }
    Ok(mapped)
}

#[cfg(test)]
mod tests {
    use super::{
        apply_to_argb, background_white_balance_gains, map_linear_rgb, matrix, to8bit,
        white_balance_gains,
    };

    #[test]
    fn scalar_transform_matches_fixed_reference_values() {
        assert_eq!(matrix(1.0, 1.0, 1.0).len(), 3);
        assert_eq!(to8bit(1.0, 1.0, 1.0), [255, 234, 0]);
        assert_eq!(to8bit(1.0, 0.0, 0.0), [0, 18, 255]);
        let gains = white_balance_gains(0.25, 0.5, 0.75);
        assert!(gains.iter().all(|value| value.is_finite()));
        let background = background_white_balance_gains(0.30, 0.32, 0.33);
        assert!(background.iter().all(|value| (0.75..=1.35).contains(value)));
    }

    #[test]
    fn crop_reuses_full_image_recipe() {
        let width = 96;
        let source = (0..width * 64)
            .map(|index| {
                let x = (index % width) as i32;
                let y = (index / width) as i32;
                (0xff_u32 << 24) as i32 | ((30 + x * 2) << 16) | ((20 + y * 3) << 8) | (15 + x + y)
            })
            .collect::<Vec<_>>();
        let mut full = source.clone();
        let recipe = apply_to_argb(&mut full, None, None, || false).expect("full");
        let mut crop = (0..24 * 16)
            .map(|index| source[(index / 24 + 21) * width + index % 24 + 31])
            .collect::<Vec<_>>();
        apply_to_argb(&mut crop, None, Some(recipe), || false).expect("crop");
        for index in 0..crop.len() {
            assert_eq!(
                crop[index],
                full[(index / 24 + 21) * width + index % 24 + 31]
            );
        }
    }

    #[test]
    fn linear_mapping_is_bounded_and_cancellable() {
        let source = vec![0.25_f32, 0.5, 0.75, 0.1, 0.2, 0.3];
        let mapped = map_linear_rgb(&source, 2, || false).expect("map");
        assert!(mapped.iter().all(|value| (0.0..=1.0).contains(value)));
        assert_eq!(
            map_linear_rgb(&source, 2, || true).expect_err("cancel"),
            "LP700 linear RGB mapping cancelled"
        );
    }
}
