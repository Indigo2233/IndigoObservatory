use crate::config::{DrizzleConfig, PwsConfig};
use crate::drizzle::{DropProjector, MIN_FRAME_COVERAGE, OutputTile, SimilarityCanvasPlan};
use crate::error::{BackendError, BackendResult};
use crate::frame::Frame;
use crate::geometry::SimilarityTransform;
use crate::pws::{FrameMetrics, derive_pws_weights};
use crate::rfield::{RFieldConfig, RFieldMode, build_drizzle_r_field};

const MIN_FRAME_COVERAGE_F32: f32 = MIN_FRAME_COVERAGE as f32;
const WEIGHT_LUT_STEPS: usize = 256;

#[derive(Debug, Clone, Copy)]
pub struct StreamingMetrics {
    pub noise: f32,
    pub fwhm: f32,
    pub flux: Option<f32>,
}

/// Causal PWS and Drizzle accumulator for one fixed reference canvas.
///
/// PWS weights are normalized against the selected reference frame and the current frame.
/// This keeps the weighting stable during live acquisition while retaining the relative
/// clarity, noise, and flux terms from the DWT pipeline.
#[derive(Debug)]
pub struct StreamingDrizzle {
    width: usize,
    height: usize,
    channels: usize,
    reference_metrics: StreamingMetrics,
    region_scores: Vec<f32>,
    mean: Vec<f32>,
    m2: Vec<f32>,
    weight_sum: Vec<f64>,
    coverage: Vec<u16>,
    frame_values: Vec<f32>,
    frame_numerator: Vec<f64>,
    frame_denominator: Vec<f64>,
    config: DrizzleConfig,
    accepted_frames: u32,
    rejected_pixels: u64,
}

impl StreamingDrizzle {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        width: usize,
        height: usize,
        channels: usize,
        reference: &[f32],
        reference_metrics: StreamingMetrics,
        pixfrac: f32,
    ) -> BackendResult<Self> {
        if width == 0 || height == 0 {
            return Err(BackendError::InvalidDimensions { width, height });
        }
        if channels != 1 && channels != 3 {
            return Err(BackendError::Message(
                "streaming Drizzle supports one or three channels".into(),
            ));
        }
        validate_metric("reference noise", reference_metrics.noise)?;
        validate_metric("reference fwhm", reference_metrics.fwhm)?;
        if let Some(flux) = reference_metrics.flux {
            validate_metric("reference flux", flux)?;
        }
        let pixels = width
            .checked_mul(height)
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        let samples = pixels
            .checked_mul(channels)
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        if reference.len() != samples {
            return Err(BackendError::BufferLengthMismatch {
                name: "reference pixels",
                expected: samples,
                actual: reference.len(),
            });
        }

        let luminance = luminance_plane(reference, pixels, channels);
        let region_scores = build_region_scores(
            width,
            height,
            luminance,
            reference_metrics.noise,
            reference_metrics.fwhm,
        )?
        .pixels()
        .to_vec();
        let config = DrizzleConfig {
            scale: 1.0,
            pixfrac,
            margin: 0.0,
        };
        config.validate()?;

        Ok(Self {
            width,
            height,
            channels,
            reference_metrics,
            region_scores,
            mean: vec![0.0; samples],
            m2: vec![0.0; samples],
            weight_sum: vec![0.0; pixels],
            coverage: vec![0; pixels],
            frame_values: vec![0.0; samples],
            frame_numerator: vec![0.0; pixels],
            frame_denominator: vec![0.0; pixels],
            config,
            accepted_frames: 0,
            rejected_pixels: 0,
        })
    }

    pub fn width(&self) -> usize {
        self.width
    }

    pub fn height(&self) -> usize {
        self.height
    }

    pub fn channels(&self) -> usize {
        self.channels
    }

    pub fn accepted_frames(&self) -> u32 {
        self.accepted_frames
    }

    pub fn rejected_pixels(&self) -> u64 {
        self.rejected_pixels
    }

    pub fn retained_bytes(&self) -> usize {
        self.region_scores
            .len()
            .saturating_mul(4)
            .saturating_add(self.mean.len().saturating_mul(4))
            .saturating_add(self.m2.len().saturating_mul(4))
            .saturating_add(self.weight_sum.len().saturating_mul(8))
            .saturating_add(self.coverage.len().saturating_mul(2))
            .saturating_add(self.frame_values.len().saturating_mul(4))
            .saturating_add(self.frame_numerator.len().saturating_mul(8))
            .saturating_add(self.frame_denominator.len().saturating_mul(8))
    }

    #[allow(clippy::too_many_arguments)]
    pub fn add_frame(
        &mut self,
        pixels: &[f32],
        width: usize,
        height: usize,
        channels: usize,
        transform: SimilarityTransform,
        metrics: StreamingMetrics,
        sigma_threshold: f32,
        warmup_samples: u32,
        mut cancelled: impl FnMut() -> bool,
    ) -> BackendResult<u64> {
        if width != self.width || height != self.height || channels != self.channels {
            return Err(BackendError::FrameShapeMismatch {
                frame_index: self.accepted_frames as usize,
                expected_width: self.width,
                expected_height: self.height,
                actual_width: width,
                actual_height: height,
            });
        }
        let expected = self
            .width
            .checked_mul(self.height)
            .and_then(|value| value.checked_mul(self.channels))
            .ok_or(BackendError::InvalidDimensions { width, height })?;
        if pixels.len() != expected {
            return Err(BackendError::BufferLengthMismatch {
                name: "frame pixels",
                expected,
                actual: pixels.len(),
            });
        }
        validate_metric("frame noise", metrics.noise)?;
        validate_metric("frame fwhm", metrics.fwhm)?;
        if let Some(flux) = metrics.flux {
            validate_metric("frame flux", flux)?;
        }
        if !sigma_threshold.is_finite() || sigma_threshold < 0.0 {
            return Err(BackendError::InvalidValue {
                name: "sigma threshold",
                value: sigma_threshold,
            });
        }
        if cancelled() {
            return Err(BackendError::Message("drizzle cancelled".into()));
        }

        let weights = derive_pws_weights(
            &[
                frame_metrics(self.reference_metrics),
                frame_metrics(metrics),
            ],
            PwsConfig::default(),
        )?;
        let mut weight_lut = [1.0_f64; WEIGHT_LUT_STEPS + 1];
        for (index, weight) in weight_lut.iter_mut().enumerate() {
            *weight = weights.weight_at(1, index as f32 / WEIGHT_LUT_STEPS as f32)?;
        }

        let plan = SimilarityCanvasPlan {
            width: self.width,
            height: self.height,
            output_scale: 1.0,
            offset_x: 0.0,
            offset_y: 0.0,
        };
        let projector = DropProjector::new(plan, self.config, transform, None)?;
        let tile = OutputTile {
            x: 0,
            y: 0,
            width: self.width,
            height: self.height,
        };
        let pixels_count = self.width * self.height;
        let mut rejected = 0_u64;

        for channel in 0..self.channels {
            if cancelled() {
                return Err(BackendError::Message("drizzle cancelled".into()));
            }
            self.frame_numerator.fill(0.0);
            self.frame_denominator.fill(0.0);
            let plane = deinterleave_channel(pixels, self.channels, channel);
            projector.scatter_plane(
                &plane,
                self.width,
                self.height,
                tile,
                &mut self.frame_numerator,
                &mut self.frame_denominator,
                &mut cancelled,
            )?;
            for pixel in 0..pixels_count {
                let denominator = self.frame_denominator[pixel];
                self.frame_values[pixel * self.channels + channel] = if denominator > 0.0 {
                    (self.frame_numerator[pixel] / denominator) as f32
                } else {
                    f32::NAN
                };
            }
        }

        for y in 0..self.height {
            if y % 128 == 0 && cancelled() {
                return Err(BackendError::Message("drizzle cancelled".into()));
            }
            for x in 0..self.width {
                let pixel = y * self.width + x;
                let area = self.frame_denominator[pixel];
                if area <= MIN_FRAME_COVERAGE {
                    continue;
                }
                let coverage = self.coverage[pixel];
                if coverage == u16::MAX {
                    return Err(BackendError::Message("coverage limit".into()));
                }
                let mut reject_pixel = false;
                if coverage >= warmup_samples.max(1) as u16 && sigma_threshold > 0.0 {
                    for channel in 0..self.channels {
                        let sample = self.frame_values[pixel * self.channels + channel];
                        let mean = self.mean[(pixel * self.channels) + channel];
                        let center = f64::from(mean);
                        let (low, high) = local_mean_range(
                            &self.mean,
                            self.width,
                            self.height,
                            self.channels,
                            x,
                            y,
                            channel,
                        );
                        let gradient_allowance = (high - low) * 0.35;
                        let variance = if coverage > 1 {
                            f64::from(self.m2[(pixel * self.channels) + channel])
                                / f64::from(coverage - 1)
                        } else {
                            0.0
                        };
                        let sigma = f64::from(metrics.noise.max(variance.max(0.0).sqrt() as f32));
                        if (f64::from(sample) - center).abs()
                            > f64::from(sigma_threshold) * sigma + gradient_allowance + 1e-5
                        {
                            reject_pixel = true;
                            break;
                        }
                    }
                }
                if reject_pixel {
                    rejected += 1;
                    continue;
                }

                let region = self.region_scores[pixel].clamp(0.0, 1.0);
                let weight = weight_lut[(region * WEIGHT_LUT_STEPS as f32).round() as usize];
                let previous_weight = self.weight_sum[pixel];
                let next_weight = previous_weight + weight;
                if !next_weight.is_finite() || next_weight <= 0.0 {
                    return Err(BackendError::InvalidValue {
                        name: "streaming weight",
                        value: next_weight as f32,
                    });
                }
                for channel in 0..self.channels {
                    let index = pixel * self.channels + channel;
                    let sample = self.frame_values[index];
                    if !sample.is_finite() {
                        continue;
                    }
                    let previous = self.mean[index];
                    let delta = sample - previous;
                    let updated = previous + (f64::from(delta) * weight / next_weight) as f32;
                    self.mean[index] = updated;
                    self.m2[index] += delta * (sample - updated) * weight as f32;
                }
                self.weight_sum[pixel] = next_weight;
                self.coverage[pixel] += 1;
            }
        }
        self.accepted_frames = self.accepted_frames.saturating_add(1);
        self.rejected_pixels = self.rejected_pixels.saturating_add(rejected);
        Ok(rejected)
    }

    pub fn read_rows(
        &self,
        first_row: usize,
        row_count: usize,
        mean: &mut [f32],
        m2: Option<&mut [f32]>,
        coverage: &mut [u16],
    ) -> BackendResult<()> {
        if row_count == 0 {
            return Err(BackendError::Message("row count must be positive".into()));
        }
        let end = first_row
            .checked_add(row_count)
            .ok_or(BackendError::InvalidDimensions {
                width: self.width,
                height: self.height,
            })?;
        if end > self.height {
            return Err(BackendError::Message("row range is outside image".into()));
        }
        let samples = self
            .width
            .checked_mul(row_count)
            .and_then(|value| value.checked_mul(self.channels))
            .ok_or(BackendError::InvalidDimensions {
                width: self.width,
                height: self.height,
            })?;
        let pixels = self.width * row_count;
        if mean.len() < samples || coverage.len() < pixels {
            return Err(BackendError::Message(
                "row output buffers are too short".into(),
            ));
        }
        let sample_offset = first_row * self.width * self.channels;
        mean[..samples].copy_from_slice(&self.mean[sample_offset..sample_offset + samples]);
        if let Some(values) = m2 {
            if values.len() < samples {
                return Err(BackendError::Message(
                    "row M2 output buffer is too short".into(),
                ));
            }
            values[..samples].copy_from_slice(&self.m2[sample_offset..sample_offset + samples]);
        }
        let pixel_offset = first_row * self.width;
        coverage[..pixels].copy_from_slice(&self.coverage[pixel_offset..pixel_offset + pixels]);
        Ok(())
    }

    pub fn release_m2(&mut self) {
        self.m2 = Vec::new();
    }
}

pub fn metrics_from_stars(
    radii: &[f64],
    fluxes: &[f64],
    noise: f32,
) -> BackendResult<StreamingMetrics> {
    validate_metric("noise", noise)?;
    let mut radii: Vec<f64> = radii
        .iter()
        .copied()
        .filter(|value| value.is_finite() && *value > 0.0)
        .collect();
    if radii.is_empty() {
        return Err(BackendError::Message(
            "at least one finite star radius is required".into(),
        ));
    }
    let radius = select_median_f64(&mut radii).ok_or(BackendError::EmptyPixels)?;
    let fwhm = (radius * 2.354_820_045_5).max(0.25) as f32;
    let mut fluxes: Vec<f64> = fluxes
        .iter()
        .copied()
        .filter(|value| value.is_finite() && *value > 0.0)
        .collect();
    let flux = select_median_f64(&mut fluxes).map(|value| value as f32);
    Ok(StreamingMetrics { noise, fwhm, flux })
}

pub(crate) fn validate_metric(name: &'static str, value: f32) -> BackendResult<()> {
    if value.is_finite() && value > 0.0 {
        Ok(())
    } else {
        Err(BackendError::InvalidValue { name, value })
    }
}

pub(crate) fn frame_metrics(value: StreamingMetrics) -> FrameMetrics {
    FrameMetrics {
        noise: value.noise,
        fwhm: value.fwhm,
        flux: value.flux,
    }
}

pub(crate) fn luminance_plane(pixels: &[f32], pixel_count: usize, channels: usize) -> Vec<f32> {
    if channels == 1 {
        return pixels[..pixel_count].to_vec();
    }
    (0..pixel_count)
        .map(|pixel| {
            let offset = pixel * 3;
            pixels[offset] * 0.2126 + pixels[offset + 1] * 0.7152 + pixels[offset + 2] * 0.0722
        })
        .collect()
}

pub(crate) fn build_region_scores(
    width: usize,
    height: usize,
    luminance: Vec<f32>,
    noise: f32,
    fwhm: f32,
) -> BackendResult<Frame> {
    let reference = Frame::new(width, height, luminance)?;
    build_drizzle_r_field(
        &reference,
        RFieldConfig {
            sigma_psf: (fwhm / 2.354_82).max(0.5),
            window_multiplier: 2.0,
            noise_epsilon: noise.max(1.0e-6),
            shape_power: 1.0,
            floor: 0.0,
        },
        RFieldMode::Max,
        0.0,
        3.0,
        0.0,
        0.0,
    )
}

fn deinterleave_channel(pixels: &[f32], channels: usize, channel: usize) -> Vec<f32> {
    if channels == 1 {
        return pixels.to_vec();
    }
    pixels
        .chunks_exact(channels)
        .map(|pixel| pixel[channel])
        .collect()
}

fn local_mean_range(
    mean: &[f32],
    width: usize,
    height: usize,
    channels: usize,
    x: usize,
    y: usize,
    channel: usize,
) -> (f64, f64) {
    let left = x.saturating_sub(1);
    let right = (x + 1).min(width - 1);
    let top = y.saturating_sub(1);
    let bottom = (y + 1).min(height - 1);
    let mut low = f64::INFINITY;
    let mut high = f64::NEG_INFINITY;
    for row in top..=bottom {
        for column in left..=right {
            let value = f64::from(mean[(row * width + column) * channels + channel]);
            low = low.min(value);
            high = high.max(value);
        }
    }
    (low, high)
}

fn select_median_f64(values: &mut [f64]) -> Option<f64> {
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

#[cfg(test)]
mod tests {
    use super::*;

    fn metrics(noise: f32) -> StreamingMetrics {
        StreamingMetrics {
            noise,
            fwhm: 2.5,
            flux: Some(10.0),
        }
    }

    #[test]
    fn identity_frames_accumulate_and_track_coverage() -> BackendResult<()> {
        let reference = vec![0.1_f32; 8 * 8];
        let mut stack = StreamingDrizzle::new(8, 8, 1, &reference, metrics(0.01), 1.0)?;
        let frame = vec![0.1_f32; 8 * 8];
        stack.add_frame(
            &frame,
            8,
            8,
            1,
            SimilarityTransform::identity(),
            metrics(0.01),
            5.0,
            0,
            || false,
        )?;
        let mut output = vec![0.0_f32; 64];
        let mut coverage = vec![0_u16; 64];
        stack.read_rows(0, 8, &mut output, None, &mut coverage)?;
        assert!(
            output.iter().all(|value| (*value - 0.1).abs() < 1e-6),
            "output={output:?} coverage={coverage:?} denominator={:?} numerator={:?}",
            &stack.frame_denominator[..8],
            &stack.frame_numerator[..8]
        );
        assert!(coverage.iter().all(|value| *value == 1));
        Ok(())
    }

    #[test]
    fn transient_outlier_is_rejected_after_warmup() -> BackendResult<()> {
        let reference = vec![0.1_f32; 8 * 8];
        let mut stack = StreamingDrizzle::new(8, 8, 1, &reference, metrics(0.001), 1.0)?;
        let good = vec![0.1_f32; 64];
        for _ in 0..3 {
            stack.add_frame(
                &good,
                8,
                8,
                1,
                SimilarityTransform::identity(),
                metrics(0.001),
                5.0,
                2,
                || false,
            )?;
        }
        let mut outlier = good.clone();
        outlier[27] = 100.0;
        let rejected = stack.add_frame(
            &outlier,
            8,
            8,
            1,
            SimilarityTransform::identity(),
            metrics(0.001),
            5.0,
            2,
            || false,
        )?;
        assert_eq!(rejected, 1);
        let mut output = vec![0.0_f32; 64];
        let mut coverage = vec![0_u16; 64];
        stack.read_rows(0, 8, &mut output, None, &mut coverage)?;
        assert!((output[27] - 0.1).abs() < 1e-6);
        assert_eq!(coverage[27], 3);
        Ok(())
    }

    #[test]
    fn cancellation_is_reported() {
        let reference = vec![0.1_f32; 8 * 8];
        let mut stack =
            StreamingDrizzle::new(8, 8, 1, &reference, metrics(0.01), 1.0).expect("stack");
        let error = stack
            .add_frame(
                &reference,
                8,
                8,
                1,
                SimilarityTransform::identity(),
                metrics(0.01),
                5.0,
                0,
                || true,
            )
            .expect_err("cancelled");
        assert!(error.to_string().contains("cancelled"));
    }
}
