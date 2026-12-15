use std::io::{Read, Seek, SeekFrom, Write};

fn checked_product(values: &[usize]) -> Result<usize, String> {
    values.iter().try_fold(1_usize, |product, value| {
        product
            .checked_mul(*value)
            .ok_or_else(|| "ASTAP input size overflow".to_string())
    })
}

fn checked_bytes(value_lengths: &[usize], width: usize, height: usize) -> Result<usize, String> {
    checked_product(&[width, height, value_lengths.iter().sum::<usize>()])
}

fn padding_size(bytes: usize) -> usize {
    (2880 - bytes % 2880) % 2880
}

fn read_row(
    source: &mut impl Read,
    target: &mut [i32],
    bytes: &mut [u8],
    width: usize,
    bytes_per_pixel: usize,
    bzero: f64,
) -> Result<(), String> {
    source
        .read_exact(bytes)
        .map_err(|error| error.to_string())?;
    if bytes_per_pixel == 1 {
        for x in 0..width {
            target[x + 1] = ((i32::from(bytes[x])) as f64 + bzero) as i32;
        }
    } else {
        for x in 0..width {
            let physical = (u16::from(bytes[x * 2]) << 8) | u16::from(bytes[x * 2 + 1]);
            let signed = physical as i16;
            target[x + 1] = (i32::from(signed) as f64 + bzero).clamp(0.0, 65_535.0) as i32;
        }
    }
    if bytes_per_pixel == 1 {
        for x in 0..width {
            target[x + 1] = target[x + 1].clamp(0, 65_535);
        }
    }
    target[0] = target[2];
    target[width + 1] = target[width - 1];
    Ok(())
}

fn cross(previous: &[i32], current: &[i32], next: &[i32], point: usize) -> i32 {
    (current[point - 1] + current[point + 1] + previous[point] + next[point] + 2) / 4
}

fn diagonal(previous: &[i32], next: &[i32], point: usize) -> i32 {
    (previous[point - 1] + previous[point + 1] + next[point - 1] + next[point + 1] + 2) / 4
}

#[allow(clippy::too_many_arguments)]
fn gray_row(
    output: &mut [u8],
    previous: &[i32],
    current: &[i32],
    next: &[i32],
    width: usize,
    y: usize,
    pattern: usize,
    bytes_per_pixel: usize,
) {
    let red_x = pattern & 1;
    let red_y = (pattern >> 1) & 1;
    for x in 0..width {
        let point = x + 1;
        let raw = current[point];
        let is_red = x & 1 == red_x && y & 1 == red_y;
        let is_blue = x & 1 != red_x && y & 1 != red_y;
        let (red, green, blue) = if is_red {
            (
                raw,
                cross(previous, current, next, point),
                diagonal(previous, next, point),
            )
        } else if is_blue {
            (
                diagonal(previous, next, point),
                cross(previous, current, next, point),
                raw,
            )
        } else if x & 1 != red_x {
            (
                (current[point - 1] + current[point + 1] + 1) / 2,
                raw,
                (previous[point] + next[point] + 1) / 2,
            )
        } else {
            (
                (previous[point] + next[point] + 1) / 2,
                raw,
                (current[point - 1] + current[point + 1] + 1) / 2,
            )
        };
        let luminance = (((77 * red + 150 * green + 29 * blue + 128) >> 8)
            * if bytes_per_pixel == 1 { 257 } else { 1 })
        .clamp(0, 65_535);
        let signed = luminance - 32_768;
        output[x * 2..x * 2 + 2].copy_from_slice(&(signed as i16).to_be_bytes());
    }
}

#[allow(clippy::too_many_arguments)]
pub fn write_gray_pixels(
    source: &mut (impl Read + Seek),
    output: &mut impl Write,
    data_offset: u64,
    width: usize,
    height: usize,
    bytes_per_pixel: usize,
    bzero: f64,
    pattern: usize,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    if width < 2 || height < 2 {
        return Err("ASTAP grayscale dimensions must be at least 2x2".into());
    }
    if !matches!(bytes_per_pixel, 1 | 2) {
        return Err("ASTAP grayscale supports only 8-bit and 16-bit input".into());
    }
    if pattern > 3 {
        return Err("Unsupported ASTAP grayscale Bayer pattern".into());
    }
    source
        .seek(SeekFrom::Start(data_offset))
        .map_err(|error| error.to_string())?;
    let padded_width = width + 2;
    let mut previous = vec![0_i32; padded_width];
    let mut current = vec![0_i32; padded_width];
    let mut next = vec![0_i32; padded_width];
    let mut source_row = vec![0_u8; width * bytes_per_pixel];
    let mut output_row = vec![0_u8; width * 2];
    read_row(
        source,
        &mut current,
        &mut source_row,
        width,
        bytes_per_pixel,
        bzero,
    )?;
    if height > 1 {
        read_row(
            source,
            &mut next,
            &mut source_row,
            width,
            bytes_per_pixel,
            bzero,
        )?;
        previous.copy_from_slice(&current);
    } else {
        next.copy_from_slice(&current);
        previous.copy_from_slice(&current);
    }
    for y in 0..height {
        if cancelled() {
            return Err("ASTAP grayscale cancelled".into());
        }
        gray_row(
            &mut output_row,
            &previous,
            &current,
            &next,
            width,
            y,
            pattern,
            bytes_per_pixel,
        );
        output
            .write_all(&output_row)
            .map_err(|error| error.to_string())?;
        if y + 1 < height {
            std::mem::swap(&mut previous, &mut current);
            std::mem::swap(&mut current, &mut next);
            if y + 2 < height {
                read_row(
                    source,
                    &mut next,
                    &mut source_row,
                    width,
                    bytes_per_pixel,
                    bzero,
                )?;
            } else {
                next.copy_from_slice(&current);
            }
        }
    }
    let payload_bytes = checked_product(&[width, height, 2])?;
    output
        .write_all(&vec![0_u8; padding_size(payload_bytes)])
        .map_err(|error| error.to_string())
}

fn source_value(row: &[u8], x: usize, bytes_per_pixel: usize) -> i32 {
    if bytes_per_pixel == 1 {
        i32::from(row[x])
    } else {
        let unsigned = (u16::from(row[x * 2]) << 8) | u16::from(row[x * 2 + 1]);
        i32::from(unsigned as i16) + 32_768
    }
}

#[allow(clippy::too_many_arguments)]
pub fn write_sum2_pixels(
    source: &mut (impl Read + Seek),
    output: &mut impl Write,
    data_offset: u64,
    width: usize,
    height: usize,
    source_bytes_per_pixel: usize,
    output_bitpix: i32,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    if width < 2 || height < 2 || !width.is_multiple_of(2) || !height.is_multiple_of(2) {
        return Err("ASTAP sum2 requires positive even dimensions".into());
    }
    if !matches!(source_bytes_per_pixel, 1 | 2) {
        return Err("ASTAP sum2 supports only 8-bit and 16-bit input".into());
    }
    if !matches!(output_bitpix, 16 | 32) {
        return Err("ASTAP sum2 supports only 16-bit and 32-bit output".into());
    }
    source
        .seek(SeekFrom::Start(data_offset))
        .map_err(|error| error.to_string())?;
    let row_bytes = width * source_bytes_per_pixel;
    let mut first = vec![0_u8; row_bytes];
    let mut second = vec![0_u8; row_bytes];
    for _ in 0..height / 2 {
        if cancelled() {
            return Err("ASTAP sum2 cancelled".into());
        }
        source
            .read_exact(&mut first)
            .map_err(|error| error.to_string())?;
        source
            .read_exact(&mut second)
            .map_err(|error| error.to_string())?;
        for x in (0..width).step_by(2) {
            let sum = source_value(&first, x, source_bytes_per_pixel)
                + source_value(&first, x + 1, source_bytes_per_pixel)
                + source_value(&second, x, source_bytes_per_pixel)
                + source_value(&second, x + 1, source_bytes_per_pixel);
            if output_bitpix == 32 {
                output
                    .write_all(&sum.to_be_bytes())
                    .map_err(|error| error.to_string())?;
            } else {
                output
                    .write_all(&((sum - 32_768) as i16).to_be_bytes())
                    .map_err(|error| error.to_string())?;
            }
        }
    }
    if cancelled() {
        return Err("ASTAP sum2 cancelled".into());
    }
    let payload_bytes = checked_bytes(&[output_bitpix as usize / 8], width / 2, height / 2)?;
    output
        .write_all(&vec![0_u8; padding_size(payload_bytes)])
        .map_err(|error| error.to_string())
}

#[cfg(test)]
mod tests {
    use super::{write_gray_pixels, write_sum2_pixels};
    use std::io::Cursor;

    #[test]
    fn flat_rggb_uses_source_width_luminance() {
        let width = 8;
        let height = 6;
        let mut source = Cursor::new(vec![0_u8; width * height * 2]);
        let start = source.position() as usize;
        for y in 0..height {
            for x in 0..width {
                let value = if x & 1 == 0 && y & 1 == 0 {
                    200
                } else if x & 1 == 1 && y & 1 == 1 {
                    50
                } else {
                    100
                };
                let offset = start + (y * width + x) * 2;
                source.get_mut()[offset..offset + 2]
                    .copy_from_slice(&((value - 32_768) as i16).to_be_bytes());
            }
        }
        let mut output = Vec::new();
        write_gray_pixels(
            &mut source,
            &mut output,
            0,
            width,
            height,
            2,
            32_768.0,
            0,
            || false,
        )
        .expect("gray");
        for y in 1..height - 1 {
            for x in 1..width - 1 {
                let index = (y * width + x) * 2;
                let signed = i16::from_be_bytes([output[index], output[index + 1]]);
                assert_eq!(i32::from(signed) + 32_768, 124);
            }
        }
    }

    #[test]
    fn sum2_preserves_fractional_averages_and_unsigned_range() {
        let source = vec![
            1, 2, 10, 20, 3, 4, 30, 40, 100, 101, 200, 201, 102, 103, 202, 203,
        ];
        let mut input = Cursor::new(source);
        let mut output = Vec::new();
        write_sum2_pixels(&mut input, &mut output, 0, 4, 4, 1, 16, || false).expect("sum");
        let values = output
            .chunks_exact(2)
            .take(4)
            .map(|bytes| i32::from(i16::from_be_bytes([bytes[0], bytes[1]])) + 32_768)
            .collect::<Vec<_>>();
        assert_eq!(values, vec![10, 100, 406, 806]);
    }

    #[test]
    fn cancellation_stops_before_completion() {
        let mut input = Cursor::new(vec![1_u8; 4 * 4]);
        let mut output = Vec::new();
        assert_eq!(
            write_sum2_pixels(&mut input, &mut output, 0, 4, 4, 1, 16, || true)
                .expect_err("cancelled"),
            "ASTAP sum2 cancelled"
        );
    }
}
