//! Bounded, read-only access to a previously authorized science file.
use super::profile::HALF;
use super::{Budget, INVALID, Measurement, UNSUPPORTED, ZONES, optional_u64};
use serde_json::Value;
use std::fs::File;
use std::io::{Seek, SeekFrom};

use std::path::Path;
use std::time::SystemTime;

const READ_ERROR: &str = "read_error";
const SHORTLIST: usize = 32;
const CELL: usize = 64;
const MAX_SIDE: usize = 65_536;

struct ScanPlan {
    cols: usize,
    rows: usize,
    strips: usize,
    bytes: usize,
    sums: usize,
}

impl ScanPlan {
    fn new(width: usize, height: usize, bpp: usize) -> Self {
        let cols = width.div_ceil(2);
        let rows = height.div_ceil(2);
        // Adjust strip height to bound storage on wide sensors. Distribute
        // rows evenly so the last strip also has a representative sky sample.
        let strips = rows.div_ceil((262_144 / width).clamp(8, CELL));
        let strip = rows.div_ceil(strips);
        Self {
            cols,
            rows,
            strips,
            bytes: width * bpp * ((strip + HALF) * 2 + 1),
            sums: cols * (strip + 2),
        }
    }
}

#[cfg(test)]
pub(super) fn peak_scan_buffers(width: usize, height: usize, bpp: usize) -> usize {
    let plan = ScanPlan::new(width, height, bpp);
    let stamp_bytes = size_of::<u16>() * (2 * HALF + 1).pow(2);
    plan.bytes
        + plan.sums * size_of::<u32>()
        + ZONES * SHORTLIST * (size_of::<Candidate>() + stamp_bytes)
}

#[derive(Clone, Copy)]
enum Encoding {
    U8,
    SignedBe,
    UnsignedLe,
    UnsignedBe,
}

impl Encoding {
    // Right-aligned unsigned samples have no bits set above the declared
    // ADC depth. OR-reduction lets the compiler validate an entire band
    // without a data-dependent branch per sample. Signed physical zero may
    // instead put the white level between powers of two.
    fn out_of_range(self, bytes: &[u8], white: u16) -> bool {
        let samples = bytes.as_chunks::<2>().0;
        if !(u32::from(white) + 1).is_power_of_two() {
            return samples.iter().any(|p| self.sample(p, 0) > white);
        }
        let bias = if matches!(self, Self::SignedBe) {
            0x8000_u16.to_be()
        } else {
            0
        };
        let used = samples
            .iter()
            .fold(0_u16, |bits, &p| bits | (u16::from_ne_bytes(p) ^ bias));
        let limit = if matches!(self, Self::UnsignedLe) {
            white.to_le()
        } else {
            white.to_be()
        };
        used & !limit != 0
    }

    fn copy_stamp_row(self, row: &[u8], x: usize, target: &mut [u16]) {
        // Decode one contiguous row at a time after the candidate short list
        // is final, keeping the endian branch outside the inner pixel loop.
        if matches!(self, Self::U8) {
            for (dst, &byte) in target.iter_mut().zip(&row[x..]) {
                *dst = u16::from(byte);
            }
        } else {
            let words = &row.as_chunks::<2>().0[x..];
            let bias = if matches!(self, Self::SignedBe) {
                0x8000
            } else {
                0
            };
            if matches!(self, Self::UnsignedLe) {
                for (dst, &bytes) in target.iter_mut().zip(words) {
                    *dst = u16::from_le_bytes(bytes);
                }
            } else {
                for (dst, &bytes) in target.iter_mut().zip(words) {
                    *dst = u16::from_be_bytes(bytes) ^ bias;
                }
            }
        }
    }

    #[inline]
    fn sample(self, row: &[u8], x: usize) -> u16 {
        match self {
            Self::U8 => u16::from(row[x]),
            Self::SignedBe => u16::from_be_bytes([row[2 * x] ^ 0x80, row[2 * x + 1]]),
            Self::UnsignedBe => u16::from_be_bytes([row[2 * x], row[2 * x + 1]]),
            Self::UnsignedLe => u16::from_le_bytes([row[2 * x], row[2 * x + 1]]),
        }
    }
}

pub(super) struct Candidate {
    pub x: usize,
    pub y: usize,
    score: u32,
    suspect: bool,
    pub pixels: Vec<u16>,
}

pub(super) struct Frame {
    pub width: usize,
    pub height: usize,
    pub white: u16,
    pub red: Option<(usize, usize)>,
    pub scale: f64,
    zero: f64,
    offset: u64,
    bpp: usize,
    encoding: Encoding,
}

fn number(input: &Value, key: &str, default: f64) -> Measurement<f64> {
    input.get(key).map_or(Ok(default), |v| {
        v.as_f64().filter(|n| n.is_finite()).ok_or(INVALID)
    })
}

fn dimension(input: &Value, key: &str) -> Measurement<usize> {
    input[key]
        .as_u64()
        .and_then(|n| usize::try_from(n).ok())
        .filter(|n| (4..=MAX_SIDE).contains(n))
        .ok_or(INVALID)
}

pub(super) struct FileSource {
    pub frame: Frame,
    pub reader: File,
    length: u64,
    modified: Option<SystemTime>,
}

impl FileSource {
    pub fn open(input: &Value) -> Measurement<Self> {
        let path = Path::new(input["path"].as_str().ok_or(INVALID)?);
        if !path.is_absolute() {
            return Err(INVALID);
        }
        let frame = Frame::parse(input)?;
        if !path.is_file() {
            return Err(READ_ERROR);
        }
        let mut reader = File::open(path).map_err(|_| READ_ERROR)?;
        let metadata = reader.metadata().map_err(|_| READ_ERROR)?;
        if !metadata.is_file() || metadata.len() < frame.end()? {
            return Err("truncated");
        }
        reader
            .seek(SeekFrom::Start(frame.offset))
            .map_err(|_| READ_ERROR)?;
        Ok(Self {
            frame,
            reader,
            length: metadata.len(),
            modified: metadata.modified().ok(),
        })
    }

    pub fn verify(&self) -> Measurement<()> {
        let metadata = self.reader.metadata().map_err(|_| READ_ERROR)?;
        if metadata.len() != self.length || metadata.modified().ok() != self.modified {
            return Err("source_changed");
        }
        Ok(())
    }
}

impl Frame {
    pub fn end(&self) -> Measurement<u64> {
        let bytes = self.width as u64 * self.height as u64 * self.bpp as u64;
        self.offset.checked_add(bytes).ok_or(INVALID)
    }

    pub fn parse(input: &Value) -> Measurement<Self> {
        let width = dimension(input, "width")?;
        let height = dimension(input, "height")?;
        let offset = input["dataOffset"].as_u64().ok_or(INVALID)?;
        let bits = input["bitpix"].as_i64().ok_or(INVALID)?;
        let valid = input["validBits"].as_i64().ok_or(INVALID)?;
        if !matches!(bits, 8 | 16)
            || !(8..=bits).contains(&valid)
            || optional_u64(input, "channels", 1)? != 1
            || input.get("alignment").is_some_and(|a| a != "right")
        {
            return Err(UNSUPPORTED);
        }
        let format = input
            .get("encoding")
            .map_or(Ok("fits"), |v| v.as_str().ok_or(INVALID))?;
        if format == "fits" && (offset == 0 || !offset.is_multiple_of(2880)) {
            return Err(INVALID);
        }
        let encoding = match (format, bits) {
            ("fits" | "raw_be" | "raw_le", 8) => Encoding::U8,
            ("fits", 16) => Encoding::SignedBe,
            ("raw_be", 16) => Encoding::UnsignedBe,
            ("raw_le", 16) => Encoding::UnsignedLe,
            _ => return Err(UNSUPPORTED),
        };
        let bpp = bits as usize / 8;
        let scale = number(input, "bscale", 1.0)?;
        let bzero = number(input, "bzero", 0.0)?;
        if scale <= 0.0
            || !(scale * 1e12 + bzero.abs()).is_finite()
            || (format != "fits" && (bzero != 0.0 || scale != 1.0))
        {
            return Err(UNSUPPORTED);
        }
        // The internal code is always nonnegative. The physical sample is
        // code * scale + zero. Constant offsets cancel in background subtraction.
        let signed = matches!(encoding, Encoding::SignedBe);
        let zero = if signed {
            bzero - 32768.0 * scale
        } else {
            bzero
        };
        // Sub-container ADC depths require an unambiguous right-aligned zero.
        let white = if valid == bits || !signed || zero == 0.0 {
            (1_u32 << valid) - 1
        } else if bzero == 0.0 {
            32768 + (1_u32 << valid) - 1
        } else {
            return Err(UNSUPPORTED);
        } as u16;
        // Bayer offsets can be negative. Only their parity affects this frame.
        let phase = |key: &str| {
            input.get(key).map_or(Ok(0), |v| {
                v.as_i64().map(|n| (n & 1) as usize).ok_or(INVALID)
            })
        };
        let phase_x = phase("xPhase")?;
        let phase_y = phase("yPhase")?;
        let red = match input["cfa"].as_str().ok_or(INVALID)? {
            "MONO" => None,
            "RGGB" => Some((0, 0)),
            "GRBG" => Some((1, 0)),
            "GBRG" => Some((0, 1)),
            "BGGR" => Some((1, 1)),
            _ => return Err(UNSUPPORTED),
        }
        .map(|(x, y)| (x ^ phase_x, y ^ phase_y));

        Ok(Self {
            width,
            height,
            offset,
            bpp,
            encoding,
            scale,
            zero,
            white,
            red,
        })
    }

    pub fn is_bayer(&self) -> bool {
        self.red.is_some()
    }

    pub fn physical(&self, code: u16) -> f64 {
        self.scale * f64::from(code) + self.zero
    }

    // Match ADC rails in detector codes, before BSCALE. Signed FITS with
    // BZERO=0 gained a 32768 bias when converted to the internal u16 plane.
    // Don't guess the origin for non-standard physical offsets.
    pub fn at_adc_rail(&self, code: u16) -> bool {
        let adc = if self.zero == 0.0 {
            code
        } else if matches!(self.encoding, Encoding::SignedBe) && self.zero == -32768.0 * self.scale
        {
            code.saturating_sub(32768)
        } else {
            return false;
        };
        matches!(adc, 1023 | 4095 | 16383 | 65472 | 65520 | 65532)
    }

    pub fn zone(&self, x: f64, y: f64) -> usize {
        super::layout::zone(self.width, self.height, x, y)
    }

    pub fn stamp(&self, x: usize, y: usize) -> (usize, usize, usize) {
        let half = HALF.min((self.width.min(self.height) - 1) / 2);
        let side = 2 * half + 1;
        let left = x.saturating_sub(half).min(self.width - side);
        let top = y.saturating_sub(half).min(self.height - side);
        (left, top, side)
    }

    // Search on complete 2x2 sums (one sample of each Bayer phase).
    // A one-cell halo lets each output row own its peaks exactly once.
    pub fn detect(
        &self,
        budget: &Budget,
        detected: &mut [usize; ZONES],
        mut read: impl FnMut(&mut [u8]) -> Measurement<()>,
    ) -> Measurement<[Vec<Candidate>; ZONES]> {
        let plan = ScanPlan::new(self.width, self.height, self.bpp);
        let (cols, rows, num_bands) = (plan.cols, plan.rows, plan.strips);
        let stride = self.width * self.bpp;
        let mut bytes = vec![0; plan.bytes];
        let mut sums = vec![0; plan.sums];
        let mut candidates = std::array::from_fn(|_| Vec::with_capacity(SHORTLIST));
        let mut previous = 0..0;
        let (_, _, side) = self.stamp(0, 0);
        for i in 0..num_bands {
            budget.check()?;
            let start = rows * i / num_bands;
            let end = rows * (i + 1) / num_bands;
            let top = start.saturating_sub(1);
            let bottom = rows.min(end + 1);
            // Keep enough original rows on both sides to copy a full stamp
            // while its pixels are resident. Only new rows are read from disk.
            let first_row = (2 * start).saturating_sub(HALF).min(self.height - side);
            let last_row = (2 * end + HALF).max(side).min(self.height);
            bytes.copy_within(
                (first_row - previous.start) * stride..(previous.end - previous.start) * stride,
                0,
            );
            let kept = (previous.end - first_row) * stride;
            let length = (last_row - first_row) * stride;
            if kept < length {
                read(&mut bytes[kept..length])?;
            }
            // A value above the declared white level indicates inconsistent
            // metadata or alignment. Never silently re-scale a dim exposure.
            if self.bpp == 2
                && self.white < u16::MAX
                && self.encoding.out_of_range(&bytes[kept..length], self.white)
            {
                return Err("invalid_samples");
            }
            previous = first_row..last_row;
            let cells = &mut sums[..cols * (bottom - top)];
            for (dy, line) in cells.chunks_exact_mut(cols).enumerate() {
                let first = ((2 * (dy + top) - first_row) * stride).min(length - 2 * stride);
                let a = &bytes[first..first + stride];
                let b = &bytes[first + stride..first + 2 * stride];
                full_cells(a, b, line, self.encoding);
                if !self.width.is_multiple_of(2) {
                    let x = self.width - 2;
                    let at = |row: &[u8], x| u32::from(self.encoding.sample(row, x));
                    line[cols - 1] = at(a, x) + at(a, x + 1) + at(b, x) + at(b, x + 1);
                }
            }
            let bounds = (start - top)..(end - top);
            let blocks = cols.div_ceil(CELL);
            for block in 0..blocks {
                let left = cols * block / blocks;
                let right = cols * (block + 1) / blocks;
                let (sky, threshold) = local_threshold(cells, cols, left..right, bounds.clone());
                for y in bounds.clone() {
                    let line = &cells[y * cols + left..y * cols + right];
                    above_threshold(line, threshold, |offset, sum| {
                        let x = left + offset;
                        if !is_peak(cells, cols, x, y) {
                            return;
                        }
                        let px = (2 * x).min(self.width - 2);
                        let py = (2 * (top + y)).min(self.height - 2);
                        let zone = self.zone(px as f64 + 0.5, py as f64 + 0.5);
                        detected[zone] += 1;
                        let offset = (py - first_row) * stride;
                        let max = [offset, offset + stride]
                            .into_iter()
                            .map(|row| {
                                let line = &bytes[row..row + stride];
                                self.encoding
                                    .sample(line, px)
                                    .max(self.encoding.sample(line, px + 1))
                            })
                            .max()
                            .unwrap();
                        // Prefer un-clipped sources with support outside an isolated spike.
                        let suspect = max >= self.white
                            || sum.saturating_sub(u32::from(max)) <= 3 * sky / 4 + (sum - sky) / 32;
                        shortlist(
                            &mut candidates[zone],
                            Candidate {
                                x: px + 1,
                                y: py + 1,
                                score: 4 * u32::from(max) - sky,
                                suspect,
                                pixels: Vec::new(),
                            },
                        );
                    });
                }
            }
            // Copy only the short list that survived this strip. This avoids
            // thousands of small random reads on Android storage providers.
            for peak in candidates
                .iter_mut()
                .flatten()
                .filter(|p| p.pixels.is_empty())
            {
                let (x, y, n) = self.stamp(peak.x, peak.y);
                peak.pixels.resize(n * n, 0);
                for (dy, line) in peak.pixels.chunks_exact_mut(n).enumerate() {
                    let row = (y + dy - first_row) * stride;
                    self.encoding
                        .copy_stamp_row(&bytes[row..row + stride], x, line);
                }
            }
        }
        Ok(candidates)
    }
}

fn local_threshold(
    cells: &[u32],
    cols: usize,
    xs: std::ops::Range<usize>,
    ys: std::ops::Range<usize>,
) -> (u32, u32) {
    let mut sample = [0_u32; 256];
    let mut count = 0;
    let x_step = xs.len().div_ceil(16);
    let y_step = ys.len().div_ceil(16);
    for y in ys.step_by(y_step) {
        for x in xs.clone().step_by(x_step) {
            sample[count] = cells[y * cols + x];
            count += 1;
        }
    }
    let sample = &mut sample[..count];
    let (sky, mad) = compact_sky(sample).unwrap_or_else(|| {
        let sky = *sample.select_nth_unstable(count / 2).1;
        for s in &mut *sample {
            *s = s.abs_diff(sky);
        }
        let mad = *sample.select_nth_unstable(count / 2).1;
        (sky, mad)
    });
    // MAD * 1.4826 * 5 sigma with a floor for quantized backgrounds.
    (sky, sky + (mad * 741 / 100).max(8))
}

// A local sky often occupies a small range of integer sums. Use the two
// end bins as overflow only. Return exact upper medians when both ranks
// are strictly inside the histogram, otherwise use full selection.
fn compact_sky(sample: &[u32]) -> Option<(u32, u32)> {
    const CENTER: u32 = 64;
    const LAST: usize = 127;
    let mut bins = [0u16; LAST + 1];
    let anchor = sample[sample.len() / 2];
    for &v in sample {
        let index = (v + CENTER).saturating_sub(anchor).min(LAST as u32);
        bins[index as usize] += 1;
    }
    let rank = (sample.len() / 2) as u16;
    let mut count = 0u16;
    let mid = bins.iter().position(|n| {
        count += *n;
        count > rank
    })?;
    if mid == 0 || mid == LAST {
        return None;
    }
    let sky = anchor + mid as u32 - CENTER;
    let mut within = bins[mid];
    if within > rank {
        return Some((sky, 0));
    }
    for radius in 1..mid.min(LAST - mid) {
        within += bins[mid - radius] + bins[mid + radius];
        if within > rank {
            return Some((sky, radius as u32));
        }
    }
    None
}

// Most sky blocks contain no detections. With sums and thresholds below
// 2^31 the sign bit of threshold - value is set exactly for a candidate.
// This reduction vectorizes on SSE2 and NEON; visit possible groups in
// original pixel order to keep tie breaking deterministic.
#[inline(always)]
fn above_threshold(line: &[u32], threshold: u32, mut visit: impl FnMut(usize, u32)) {
    const N: usize = 8;
    let (groups, tail) = line.as_chunks::<N>();
    for (i, group) in groups.iter().enumerate() {
        let flags = group
            .iter()
            .fold(0, |bits, &v| bits | threshold.wrapping_sub(v));
        if flags >> 31 == 0 {
            continue;
        }
        for (j, &v) in group.iter().enumerate() {
            if v > threshold {
                visit(i * N + j, v);
            }
        }
    }
    for (j, &v) in tail.iter().enumerate() {
        if v > threshold {
            visit(groups.len() * N + j, v);
        }
    }
}

fn is_peak(cells: &[u32], cols: usize, x: usize, y: usize) -> bool {
    let i = y * cols + x;
    for sy in y.saturating_sub(1)..=(y + 1).min(cells.len() / cols - 1) {
        for sx in x.saturating_sub(1)..=(x + 1).min(cols - 1) {
            let j = sy * cols + sx;
            if cells[j] > cells[i] || (j < i && cells[j] == cells[i]) {
                return false;
            }
        }
    }
    true
}

fn shortlist(peaks: &mut Vec<Candidate>, peak: Candidate) {
    let rank = |p: &Candidate| (!p.suspect, p.score);
    let pos = peaks.partition_point(|old| rank(old) >= rank(&peak));
    if pos < SHORTLIST {
        if peaks.len() == SHORTLIST {
            peaks.pop();
        }
        peaks.insert(pos, peak);
    }
}

// Keep byte order and odd-edge handling out of the hot loop. Exact chunks
// expose the fixed 2x2 input footprint for auto-vectorization.
fn full_cells(a: &[u8], b: &[u8], line: &mut [u32], encoding: Encoding) {
    fn pairs<const N: usize>(a: &[u8], b: &[u8], line: &mut [u32], pair: impl Fn(&[u8; N]) -> u32) {
        for ((one, two), value) in a
            .as_chunks::<N>()
            .0
            .iter()
            .zip(b.as_chunks::<N>().0)
            .zip(line)
        {
            *value = pair(one) + pair(two);
        }
    }
    match encoding {
        Encoding::U8 => pairs::<2>(a, b, line, |p| u32::from(p[0]) + u32::from(p[1])),
        Encoding::SignedBe | Encoding::UnsignedBe => {
            let bias = if matches!(encoding, Encoding::SignedBe) {
                0x0080_0080
            } else {
                0
            };
            pairs::<4>(a, b, line, |p| {
                // Swap both 16-bit lanes together and unbias signed FITS codes.
                let word = u32::from_le_bytes(*p) ^ bias;
                let lanes = ((word & 0x00ff_00ff) << 8) | ((word >> 8) & 0x00ff_00ff);
                (lanes & 0xffff) + (lanes >> 16)
            })
        }
        Encoding::UnsignedLe => pairs::<4>(a, b, line, |p| {
            u32::from(u16::from_le_bytes([p[0], p[1]]))
                + u32::from(u16::from_le_bytes([p[2], p[3]]))
        }),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn random(seed: &mut u32) -> u32 {
        *seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
        *seed
    }

    fn encode(code: u16, encoding: Encoding) -> [u8; 2] {
        match encoding {
            Encoding::U8 => [code as u8, 0],
            Encoding::UnsignedLe => code.to_le_bytes(),
            Encoding::UnsignedBe => code.to_be_bytes(),
            Encoding::SignedBe => (code ^ 0x8000).to_be_bytes(),
        }
    }

    #[test]
    fn packed_cell_and_patch_decoding_preserve_each_sensor_code() {
        let mut seed = 541;
        for encoding in [
            Encoding::U8,
            Encoding::UnsignedLe,
            Encoding::UnsignedBe,
            Encoding::SignedBe,
        ] {
            let bpp = if matches!(encoding, Encoding::U8) {
                1
            } else {
                2
            };
            for n in 1..=131 {
                let mut a = vec![0; 2 * n * bpp];
                let mut b = vec![0; 2 * n * bpp];
                for byte in a.iter_mut().chain(&mut b) {
                    *byte = (random(&mut seed) >> 24) as u8;
                }
                let mut sums = vec![0; n];
                full_cells(&a, &b, &mut sums, encoding);
                for (x, &sum) in sums.iter().enumerate() {
                    let expected = [&a, &b]
                        .into_iter()
                        .map(|r| {
                            u32::from(encoding.sample(r, 2 * x))
                                + u32::from(encoding.sample(r, 2 * x + 1))
                        })
                        .sum::<u32>();
                    assert_eq!(sum, expected);
                }
                let mut line = vec![0u16; n];
                encoding.copy_stamp_row(&a, 1, &mut line);
                for (i, &value) in line.iter().enumerate() {
                    assert_eq!(value, encoding.sample(&a, i + 1));
                }
            }
        }
    }

    #[test]
    fn upper_bits_are_checked_across_all_lanes_and_adc_depths() {
        for encoding in [
            Encoding::UnsignedLe,
            Encoding::UnsignedBe,
            Encoding::SignedBe,
        ] {
            for bits in 8..=15 {
                let white = (1u16 << bits) - 1;
                let mut bytes = Vec::new();
                for code in [0, 1, white / 2, white - 1, white]
                    .into_iter()
                    .cycle()
                    .take(67)
                {
                    bytes.extend_from_slice(&encode(code, encoding));
                }
                assert!(!encoding.out_of_range(&bytes, white));
                for i in 0..67 {
                    let mut bad = bytes.clone();
                    bad[2 * i..2 * i + 2].copy_from_slice(&encode(white + 1, encoding));
                    assert!(encoding.out_of_range(&bad, white));
                }
            }
        }
        // Signed BZERO=0 has a different valid interval. Below-zero codes
        // remain legal and a positive value above the limit must be rejected.
        for code in [0, 0x7fff, 0x8000, 0x8fff, 0x9000, u16::MAX] {
            let word = encode(code, Encoding::SignedBe);
            assert_eq!(
                Encoding::SignedBe.out_of_range(&word, 0x8fff),
                code > 0x8fff
            );
        }
    }

    #[test]
    fn threshold_blocks_preserve_scalar_scan_order_including_ties_and_tails() {
        let mut seed = 541;
        for n in 1..=129 {
            let row: Vec<_> = (0..n)
                .map(|_| random(&mut seed) % (4 * 65535 + 1))
                .collect();
            for threshold in [0, row[0], row[n / 2], row[n - 1], 4 * 65535, 2_500_000] {
                let expected: Vec<_> = row
                    .iter()
                    .copied()
                    .enumerate()
                    .filter(|&(_, s)| s > threshold)
                    .collect();
                let mut found = Vec::new();
                above_threshold(&row, threshold, |x, s| found.push((x, s)));
                assert_eq!(found, expected);
            }
        }
    }

    #[test]
    fn compact_histograms_match_full_rank_selection_even_near_overflow_bins() {
        let mut seed = 404;
        let mut selected = 0;
        let mut fallback = 0;
        for n in 1..=256 {
            for span in [1, 2, 33, 64, 65, 126, 127, 128, 192, 1024, 262141] {
                for base in [0, 4 * 65535 + 1 - span] {
                    let mut sample: Vec<_> =
                        (0..n).map(|_| base + random(&mut seed) % span).collect();
                    for outlier in [None, Some(0), Some(4 * 65535)] {
                        if let Some(code) = outlier {
                            sample[0] = code;
                        }
                        let Some((median, mad)) = compact_sky(&sample) else {
                            fallback += 1;
                            continue;
                        };
                        selected += 1;
                        let mut sorted = sample.clone();
                        sorted.sort_unstable();
                        assert_eq!(median, sorted[n / 2]);
                        for value in &mut sorted {
                            *value = value.abs_diff(median);
                        }
                        sorted.sort_unstable();
                        assert_eq!(mad, sorted[n / 2]);
                    }
                }
            }
        }
        assert!(selected > 1000 && fallback > 1000);
    }
}
