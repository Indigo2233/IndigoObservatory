use crate::bayer8;
use crate::display::{self, DISPLAY_GAMMA, DisplayWindow};
use crate::lp700;

#[derive(Clone, Copy)]
pub struct DecodeParameters {
    pub source_width: usize,
    pub source_height: usize,
    pub bitpix: i32,
    pub channels: usize,
    pub bscale: f64,
    pub bzero: f64,
    pub bayer_pattern: Option<usize>,
    pub maximum_bayer_side: usize,
}

pub struct Preview {
    pub width: usize,
    pub height: usize,
    pub base_pixels: Vec<i32>,
    pub lp700_gains: Option<[f32; 3]>,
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

fn read_sample(
    data: &[u8],
    sample_index: u64,
    bytes_per_sample: usize,
    bitpix: i32,
    bscale: f64,
    bzero: f64,
) -> Result<i32, String> {
    let byte_offset = sample_index
        .checked_mul(bytes_per_sample as u64)
        .ok_or_else(|| "FITS sample offset overflow".to_string())?;
    let offset = usize::try_from(byte_offset)
        .map_err(|_| "FITS sample offset exceeds addressable memory".to_string())?;
    let raw = match bitpix {
        8 => i32::from(
            *data
                .get(offset)
                .ok_or_else(|| "Truncated FITS image data".to_string())?,
        ),
        16 => {
            let bytes = data
                .get(offset..offset + 2)
                .ok_or_else(|| "Truncated FITS image data".to_string())?;
            i32::from(i16::from_be_bytes([bytes[0], bytes[1]]))
        }
        32 => {
            let bytes = data
                .get(offset..offset + 4)
                .ok_or_else(|| "Truncated FITS image data".to_string())?;
            i32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]])
        }
        -32 => {
            let bytes = data
                .get(offset..offset + 4)
                .ok_or_else(|| "Truncated FITS image data".to_string())?;
            f32::from_be_bytes([bytes[0], bytes[1], bytes[2], bytes[3]]) as i32
        }
        other => return Err(format!("Unsupported FITS BITPIX={other}")),
    };
    Ok(java_round(f64::from(raw) * bscale + bzero))
}

fn first_with_parity(start: usize, parity_source: usize) -> usize {
    if start & 1 == parity_source & 1 {
        start
    } else {
        start + 1
    }
}

fn window_to8(window: DisplayWindow, value: i32) -> i32 {
    window.to8(value)
}

fn rgb_window_to8(window: DisplayWindow, value: i32) -> i32 {
    (window.normalize(value) * 255.0) as i32
}

fn average_normalized(values: &[i32], window: DisplayWindow) -> f32 {
    if values.is_empty() {
        return 0.0;
    }
    let step = (values.len() / 10_000).max(1);
    let mut sum = 0.0_f64;
    let mut count = 0_usize;
    for index in (0..values.len()).step_by(step) {
        sum += f64::from(window.normalize(values[index]));
        count += 1;
    }
    if count == 0 {
        0.0
    } else {
        (sum / count as f64) as f32
    }
}

fn bayer_white_balance(
    raw: &[i32],
    width: usize,
    height: usize,
    bayer_pattern: usize,
    window: DisplayWindow,
) -> [f32; 3] {
    let red_x = bayer_pattern & 1;
    let red_y = (bayer_pattern >> 1) & 1;
    let mut sum_red = 0.0_f64;
    let mut sum_green = 0.0_f64;
    let mut sum_blue = 0.0_f64;
    let mut count = 0_usize;
    for y in (0..height.saturating_sub(1)).step_by(8) {
        for x in (0..width.saturating_sub(1)).step_by(8) {
            let first = raw[y * width + x];
            let second = raw[y * width + x + 1];
            let third = raw[(y + 1) * width + x];
            let fourth = raw[(y + 1) * width + x + 1];
            let (red, green_first, green_second, blue) = match (red_x, red_y) {
                (0, 0) => (first, second, third, fourth),
                (1, 0) => (second, first, fourth, third),
                (0, 1) => (third, first, fourth, second),
                _ => (fourth, third, second, first),
            };
            sum_red += f64::from(red);
            sum_green += (f64::from(green_first) + f64::from(green_second)) * 0.5;
            sum_blue += f64::from(blue);
            count += 1;
        }
    }
    if count == 0 {
        return [1.0; 3];
    }
    let range = window.range() as f64;
    lp700::white_balance_gains(
        ((sum_red / count as f64 - f64::from(window.black)) / range) as f32,
        ((sum_green / count as f64 - f64::from(window.black)) / range) as f32,
        ((sum_blue / count as f64 - f64::from(window.black)) / range) as f32,
    )
}

pub fn decode(
    data: &[u8],
    parameters: DecodeParameters,
    mut cancelled: impl FnMut() -> bool,
) -> Result<Preview, String> {
    if parameters.source_width == 0 || parameters.source_height == 0 {
        return Err(format!(
            "Invalid FITS: {}x{}",
            parameters.source_width, parameters.source_height
        ));
    }
    if !matches!(parameters.bitpix, 8 | 16 | 32 | -32) {
        return Err(format!("Unsupported FITS BITPIX={}", parameters.bitpix));
    }
    if parameters.channels == 0 {
        return Err("Unsupported FITS channel count".into());
    }
    let bytes_per_sample = match parameters.bitpix {
        8 => 1,
        16 => 2,
        32 | -32 => 4,
        _ => unreachable!(),
    };
    let source_pixels = parameters
        .source_width
        .checked_mul(parameters.source_height)
        .ok_or_else(|| "FITS preview dimensions overflow".to_string())?;
    let required_samples = source_pixels
        .checked_mul(parameters.channels)
        .ok_or_else(|| "FITS preview sample count overflow".to_string())?;
    let required_bytes = required_samples
        .checked_mul(bytes_per_sample)
        .ok_or_else(|| "FITS preview data length overflow".to_string())?;
    if data.len() < required_bytes {
        return Err("Truncated FITS image data".into());
    }

    let scale = if parameters.bayer_pattern.is_some() {
        let maximum_side = parameters.maximum_bayer_side;
        if maximum_side == 0 {
            return Err("Invalid FITS maximum preview side".into());
        }
        let mut initial = parameters
            .source_width
            .max(parameters.source_height)
            .div_ceil(maximum_side);
        if initial > 1 && !initial.is_multiple_of(2) {
            initial += 1;
        }
        initial
    } else {
        1
    };
    let width = if scale > 1 {
        (parameters.source_width / scale).max(2)
    } else {
        parameters.source_width
    };
    let height = if scale > 1 {
        (parameters.source_height / scale).max(2)
    } else {
        parameters.source_height
    };
    let pixel_count = width
        .checked_mul(height)
        .ok_or_else(|| "FITS preview dimensions overflow".to_string())?;

    let mut base_pixels = vec![0_i32; pixel_count];
    let lp700_gains;
    if parameters.channels == 1 {
        let mut raw_values = vec![0_i32; pixel_count];
        if scale == 1 {
            for y in 0..height {
                if cancelled() {
                    return Err("FITS preview cancelled".into());
                }
                let row_offset = (y * parameters.source_width) as u64;
                for x in 0..width {
                    raw_values[y * width + x] = read_sample(
                        data,
                        row_offset + x as u64,
                        bytes_per_sample,
                        parameters.bitpix,
                        parameters.bscale,
                        parameters.bzero,
                    )?;
                }
            }
        } else {
            for y in 0..height {
                if cancelled() {
                    return Err("FITS preview cancelled".into());
                }
                let source_y_start = y * scale;
                let source_y_end = (source_y_start + scale).min(parameters.source_height);
                let first_source_y = first_with_parity(source_y_start, y);
                for x in 0..width {
                    let source_x_start = x * scale;
                    let source_x_end = (source_x_start + scale).min(parameters.source_width);
                    let first_source_x = first_with_parity(source_x_start, x);
                    let mut sum = 0_i64;
                    let mut count = 0_i64;
                    let mut source_y = first_source_y;
                    while source_y < source_y_end {
                        let row_offset = (source_y * parameters.source_width) as u64;
                        let mut source_x = first_source_x;
                        while source_x < source_x_end {
                            sum += i64::from(read_sample(
                                data,
                                row_offset + source_x as u64,
                                bytes_per_sample,
                                parameters.bitpix,
                                parameters.bscale,
                                parameters.bzero,
                            )?);
                            count += 1;
                            source_x += 2;
                        }
                        source_y += 2;
                    }
                    raw_values[y * width + x] = if count == 0 { 0 } else { (sum / count) as i32 };
                }
            }
        }
        let window = display::fits_window(&raw_values, 0.002, 0.998)?;
        if let Some(pattern) = parameters.bayer_pattern {
            lp700_gains = Some(bayer_white_balance(
                &raw_values,
                width,
                height,
                pattern,
                window,
            ));
            let raw8 = raw_values
                .iter()
                .map(|value| window_to8(window, *value))
                .collect::<Vec<_>>();
            bayer8::demosaic8(
                &raw8,
                &mut base_pixels,
                width,
                height,
                pattern,
                true,
                &mut cancelled,
            )?;
        } else {
            lp700_gains = None;
            for index in 0..pixel_count {
                let gray = window_to8(window, raw_values[index]);
                base_pixels[index] = (0xff_u32 << 24) as i32 | (gray << 16) | (gray << 8) | gray;
            }
        }
    } else {
        let mut planes = vec![vec![0_i32; pixel_count]; 3];
        for (channel, plane) in planes
            .iter_mut()
            .enumerate()
            .take(parameters.channels.min(3))
        {
            let channel_offset = (channel * source_pixels) as u64;
            for y in 0..height {
                if cancelled() {
                    return Err("FITS preview cancelled".into());
                }
                let row_offset = channel_offset + (y * parameters.source_width) as u64;
                for x in 0..width {
                    plane[y * width + x] = read_sample(
                        data,
                        row_offset + x as u64,
                        bytes_per_sample,
                        parameters.bitpix,
                        parameters.bscale,
                        parameters.bzero,
                    )?;
                }
            }
        }
        let active_planes = &planes[..parameters.channels.min(3)];
        let window = display::fits_window_planes(active_planes, 0.002, 0.998)?;
        lp700_gains = Some(lp700::white_balance_gains(
            average_normalized(&planes[0], window),
            average_normalized(&planes[1], window),
            average_normalized(&planes[2], window),
        ));
        for index in 0..pixel_count {
            let red = rgb_window_to8(window, planes[0][index]);
            let green = rgb_window_to8(window, planes[1][index]);
            let blue = rgb_window_to8(window, planes[2][index]);
            base_pixels[index] = (0xff_u32 << 24) as i32 | (red << 16) | (green << 8) | blue;
        }
    }
    Ok(Preview {
        width,
        height,
        base_pixels,
        lp700_gains,
    })
}

pub fn render_into(
    base_pixels: &[i32],
    pixels: &mut [i32],
    width: usize,
    height: usize,
    apply_lp700: bool,
    gains: Option<[f32; 3]>,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    let expected = width
        .checked_mul(height)
        .ok_or_else(|| "FITS preview dimensions overflow".to_string())?;
    if base_pixels.len() < expected || pixels.len() < expected {
        return Err("FITS preview source is truncated".into());
    }
    pixels[..expected].copy_from_slice(&base_pixels[..expected]);
    if apply_lp700 && let Some(gains) = gains {
        lp700::apply_to_argb(&mut pixels[..expected], Some(gains), None, &mut cancelled)?;
    }
    display::apply_display_tone_curve(&mut pixels[..expected], DISPLAY_GAMMA, &mut cancelled)
}

#[cfg(test)]
mod tests {
    use super::{DecodeParameters, decode, render_into};

    fn fits16(samples: &[i32]) -> Vec<u8> {
        samples
            .iter()
            .flat_map(|value| i16::try_from(*value - 32768).expect("signed").to_be_bytes())
            .collect()
    }

    #[test]
    fn phase_preserving_downsample_and_demosaic_are_deterministic() {
        let source_width = 3204;
        let source_height = 8;
        let physical = (0..source_width * source_height)
            .map(|index| {
                let x = index % source_width;
                let y = index / source_width;
                1000 + x as i32 * 3 + y as i32 * 101
            })
            .collect::<Vec<_>>();
        let data = fits16(&physical);
        let preview = decode(
            &data,
            DecodeParameters {
                source_width,
                source_height,
                bitpix: 16,
                channels: 1,
                bscale: 1.0,
                bzero: 32768.0,
                bayer_pattern: Some(0),
                maximum_bayer_side: 1600,
            },
            || false,
        )
        .expect("decode");
        assert_eq!((preview.width, preview.height), (801, 2));
        let mut rendered = vec![0_i32; preview.width * preview.height];
        render_into(
            &preview.base_pixels,
            &mut rendered,
            preview.width,
            preview.height,
            false,
            None,
            || false,
        )
        .expect("render");
        assert_eq!(rendered.len(), 801 * 2);
        assert!(rendered.iter().all(|pixel| pixel >> 24 == -1));
    }

    #[test]
    fn rgb_preview_populates_lp700_recipe_and_cancels() {
        let data = vec![0_u8; 4 * 4 * 3 * 2];
        let preview = decode(
            &data,
            DecodeParameters {
                source_width: 4,
                source_height: 4,
                bitpix: 16,
                channels: 3,
                bscale: 1.0,
                bzero: 32768.0,
                bayer_pattern: None,
                maximum_bayer_side: 1600,
            },
            || false,
        )
        .expect("decode");
        assert!(preview.lp700_gains.is_some());
        let mut output = vec![0_i32; preview.width * preview.height];
        assert_eq!(
            render_into(
                &preview.base_pixels,
                &mut output,
                preview.width,
                preview.height,
                true,
                preview.lp700_gains,
                || true,
            )
            .expect_err("cancelled"),
            "LP700 white balance cancelled"
        );
    }
}
