const MAX_CHANNEL: i32 = 255;

fn reflected(value: i64, size: usize) -> usize {
    if size <= 1 {
        return 0;
    }
    let size = size as i64;
    let reflected = if value < 0 {
        -value
    } else if value >= size {
        2 * size - 2 - value
    } else {
        value
    };
    reflected.clamp(0, size - 1) as usize
}

fn at(src: &[i32], width: usize, height: usize, x: i64, y: i64) -> i32 {
    src[reflected(y, height) * width + reflected(x, width)]
}

fn average2(a: i32, b: i32) -> i32 {
    ((i64::from(a) + i64::from(b)) / 2) as i32
}

fn average4(a: i32, b: i32, c: i32, d: i32) -> i32 {
    ((i64::from(a) + i64::from(b) + i64::from(c) + i64::from(d)) / 4) as i32
}

fn directional(a: i32, b: i32, c: i32, d: i32) -> i32 {
    let first = i64::from(a).abs_diff(i64::from(b));
    let second = i64::from(c).abs_diff(i64::from(d));
    if first < second {
        average2(a, b)
    } else if second < first {
        average2(c, d)
    } else {
        average4(a, b, c, d)
    }
}

fn cross(src: &[i32], width: usize, height: usize, x: i64, y: i64, directional_mode: bool) -> i32 {
    let left = at(src, width, height, x - 1, y);
    let right = at(src, width, height, x + 1, y);
    let up = at(src, width, height, x, y - 1);
    let down = at(src, width, height, x, y + 1);
    if directional_mode {
        directional(left, right, up, down)
    } else {
        average4(left, right, up, down)
    }
}

fn diagonal(
    src: &[i32],
    width: usize,
    height: usize,
    x: i64,
    y: i64,
    directional_mode: bool,
) -> i32 {
    let northwest = at(src, width, height, x - 1, y - 1);
    let northeast = at(src, width, height, x + 1, y - 1);
    let southwest = at(src, width, height, x - 1, y + 1);
    let southeast = at(src, width, height, x + 1, y + 1);
    if directional_mode {
        directional(northwest, southeast, northeast, southwest)
    } else {
        average4(northwest, northeast, southwest, southeast)
    }
}

pub fn demosaic8(
    src: &[i32],
    output: &mut [i32],
    width: usize,
    height: usize,
    pattern: usize,
    directional_mode: bool,
    mut cancelled: impl FnMut() -> bool,
) -> Result<(), String> {
    if width == 0 || height == 0 {
        return Err("Bayer image dimensions must be positive".into());
    }
    if pattern > 3 {
        return Err("Unsupported Bayer pattern".into());
    }
    let pixel_count = width
        .checked_mul(height)
        .ok_or_else(|| "Bayer image dimensions overflow".to_string())?;
    if src.len() < pixel_count {
        return Err("Bayer buffer is smaller than the image".into());
    }
    if output.len() < pixel_count {
        return Err("Bayer output buffer is smaller than the image".into());
    }
    let red_x = pattern & 1;
    let red_y = (pattern >> 1) & 1;
    for y in 0..height {
        if cancelled() {
            return Err("Bayer demosaic cancelled".into());
        }
        for x in 0..width {
            let raw = at(src, width, height, x as i64, y as i64);
            let is_red = x & 1 == red_x && y & 1 == red_y;
            let is_blue = x & 1 != red_x && y & 1 != red_y;
            let (red, green, blue) = if is_red {
                (
                    raw,
                    cross(src, width, height, x as i64, y as i64, directional_mode),
                    diagonal(src, width, height, x as i64, y as i64, directional_mode),
                )
            } else if is_blue {
                (
                    diagonal(src, width, height, x as i64, y as i64, directional_mode),
                    cross(src, width, height, x as i64, y as i64, directional_mode),
                    raw,
                )
            } else {
                let red_horizontal = x & 1 != red_x;
                let red = if red_horizontal {
                    average2(
                        at(src, width, height, x as i64 - 1, y as i64),
                        at(src, width, height, x as i64 + 1, y as i64),
                    )
                } else {
                    average2(
                        at(src, width, height, x as i64, y as i64 - 1),
                        at(src, width, height, x as i64, y as i64 + 1),
                    )
                };
                let blue = if red_horizontal {
                    average2(
                        at(src, width, height, x as i64, y as i64 - 1),
                        at(src, width, height, x as i64, y as i64 + 1),
                    )
                } else {
                    average2(
                        at(src, width, height, x as i64 - 1, y as i64),
                        at(src, width, height, x as i64 + 1, y as i64),
                    )
                };
                (red, raw, blue)
            };
            output[y * width + x] = (0xff_u32 << 24) as i32
                | (red.clamp(0, MAX_CHANNEL) << 16)
                | (green.clamp(0, MAX_CHANNEL) << 8)
                | blue.clamp(0, MAX_CHANNEL);
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::demosaic8;

    #[test]
    fn flat_cfa_preserves_every_pattern() {
        for pattern in 0..4 {
            let red_x = pattern & 1;
            let red_y = (pattern >> 1) & 1;
            let mut source = vec![0_i32; 8 * 8];
            for y in 0..8 {
                for x in 0..8 {
                    source[y * 8 + x] = if x & 1 == red_x && y & 1 == red_y {
                        200
                    } else if x & 1 != red_x && y & 1 != red_y {
                        50
                    } else {
                        100
                    };
                }
            }
            let mut output = vec![0_i32; source.len()];
            demosaic8(&source, &mut output, 8, 8, pattern, true, || false).expect("demosaic");
            assert!(
                output
                    .iter()
                    .all(|pixel| *pixel == 0xff_c8_64_32_u32 as i32)
            );
        }
    }

    #[test]
    fn caller_output_is_fully_written_and_cancellation_is_observed() {
        let source = vec![128_i32; 16];
        let mut output = vec![0_i32; source.len()];
        demosaic8(&source, &mut output, 4, 4, 0, false, || false).expect("demosaic");
        assert!(
            output
                .iter()
                .all(|pixel| *pixel == 0xff_80_80_80_u32 as i32)
        );

        let error =
            demosaic8(&source, &mut output, 4, 4, 0, false, || true).expect_err("cancelled");
        assert_eq!(error, "Bayer demosaic cancelled");
    }
}
