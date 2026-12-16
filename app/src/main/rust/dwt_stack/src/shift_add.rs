//! Low-memory PWS-weighted shift-and-add for Android capture stacks.

use crate::config::PwsConfig;
use crate::error::{BackendError, BackendResult};
use crate::geometry::SimilarityTransform;
use crate::pws::derive_pws_weights;
use crate::streaming::{
    StreamingMetrics, build_region_scores, frame_metrics, luminance_plane, validate_metric,
};

const WEIGHT_LUT_STEPS: usize = 256;

#[derive(Debug)]
pub struct StreamingPwsShiftAdd {
    width: usize,
    height: usize,
    channels: usize,
    reference_metrics: StreamingMetrics,
    region_scores: Vec<f32>,
    mean: Vec<f32>,
    m2: Vec<f32>,
    weight_sum: Vec<f32>,
    coverage: Vec<u16>,
    accepted_frames: u32,
    rejected_pixels: u64,
}

impl StreamingPwsShiftAdd {
    pub fn new(
        width: usize,
        height: usize,
        channels: usize,
        reference: &[f32],
        reference_metrics: StreamingMetrics,
    ) -> BackendResult<Self> {
        if width == 0 || height == 0 {
            return Err(BackendError::InvalidDimensions { width, height });
        }
        if channels != 1 && channels != 3 {
            return Err(BackendError::Message(
                "PWS shift-and-add supports one or three channels".into(),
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

        Ok(Self {
            width,
            height,
            channels,
            reference_metrics,
            region_scores,
            mean: zeroed_f32(samples)?,
            m2: zeroed_f32(samples)?,
            weight_sum: zeroed_f32(pixels)?,
            coverage: zeroed_u16(pixels)?,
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
            .saturating_mul(std::mem::size_of::<f32>())
            .saturating_add(self.mean.len().saturating_mul(std::mem::size_of::<f32>()))
            .saturating_add(self.m2.len().saturating_mul(std::mem::size_of::<f32>()))
            .saturating_add(
                self.weight_sum
                    .len()
                    .saturating_mul(std::mem::size_of::<f32>()),
            )
            .saturating_add(
                self.coverage
                    .len()
                    .saturating_mul(std::mem::size_of::<u16>()),
            )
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
            return Err(BackendError::Message("shift-and-add cancelled".into()));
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

        let (sin, cos) = transform.theta.sin_cos();
        let inverse_scale = 1.0 / transform.scale;
        let max_x = self.width.saturating_sub(1) as f64;
        let max_y = self.height.saturating_sub(1) as f64;
        let mut rejected = 0_u64;
        let mut samples = [0.0_f32; 3];

        for y in 0..self.height {
            if y % 128 == 0 && cancelled() {
                return Err(BackendError::Message("shift-and-add cancelled".into()));
            }
            for x in 0..self.width {
                let shifted_x = x as f64 - transform.tx;
                let shifted_y = y as f64 - transform.ty;
                let source_x = (cos * shifted_x + sin * shifted_y) * inverse_scale;
                let source_y = (-sin * shifted_x + cos * shifted_y) * inverse_scale;
                if source_x < -1.0e-7
                    || source_y < -1.0e-7
                    || source_x > max_x + 1.0e-7
                    || source_y > max_y + 1.0e-7
                {
                    continue;
                }

                let clamped_x = source_x.clamp(0.0, max_x);
                let clamped_y = source_y.clamp(0.0, max_y);
                let x0 = clamped_x as usize;
                let y0 = clamped_y as usize;
                let x1 = (x0 + 1).min(self.width - 1);
                let y1 = (y0 + 1).min(self.height - 1);
                let ax = clamped_x - x0 as f64;
                let ay = clamped_y - y0 as f64;
                let pixel = y * self.width + x;
                let coverage = self.coverage[pixel];
                let previous_weight = f64::from(self.weight_sum[pixel]);
                let mut finite_channels = 0_usize;
                let mut reject_pixel = false;

                for (channel, sample_slot) in samples.iter_mut().take(self.channels).enumerate() {
                    let a = (y0 * self.width + x0) * self.channels + channel;
                    let b = (y0 * self.width + x1) * self.channels + channel;
                    let c = (y1 * self.width + x0) * self.channels + channel;
                    let d = (y1 * self.width + x1) * self.channels + channel;
                    let top = f64::from(pixels[a]) * (1.0 - ax) + f64::from(pixels[b]) * ax;
                    let bottom = f64::from(pixels[c]) * (1.0 - ax) + f64::from(pixels[d]) * ax;
                    let sample = top * (1.0 - ay) + bottom * ay;
                    *sample_slot = sample as f32;
                    if !sample.is_finite() {
                        continue;
                    }
                    finite_channels += 1;
                    if coverage >= warmup_samples.max(1) as u16
                        && sigma_threshold > 0.0
                        && previous_weight > 0.0
                    {
                        let index = pixel * self.channels + channel;
                        let center = f64::from(self.mean[index]);
                        let (low, high) = local_mean_range(
                            &self.mean,
                            self.width,
                            self.height,
                            self.channels,
                            x,
                            y,
                            channel,
                        );
                        let variance = (f64::from(self.m2[index]) / previous_weight)
                            .max(0.0)
                            .sqrt();
                        let sigma = f64::from(metrics.noise.max(variance as f32));
                        if (sample - center).abs()
                            > f64::from(sigma_threshold) * sigma + (high - low) * 0.35 + 1.0e-5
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
                if finite_channels == 0 {
                    continue;
                }
                let region = self.region_scores[pixel].clamp(0.0, 1.0);
                let weight = weight_lut[(region * WEIGHT_LUT_STEPS as f32).round() as usize];
                let next_weight = previous_weight + weight;
                if !next_weight.is_finite() || next_weight <= 0.0 {
                    return Err(BackendError::InvalidValue {
                        name: "shift-and-add weight",
                        value: next_weight as f32,
                    });
                }
                for (channel, &sample) in samples.iter().take(self.channels).enumerate() {
                    if !sample.is_finite() {
                        continue;
                    }
                    let index = pixel * self.channels + channel;
                    let previous = self.mean[index];
                    let delta = f64::from(sample) - f64::from(previous);
                    let updated = (f64::from(previous) + delta * weight / next_weight) as f32;
                    self.mean[index] = updated;
                    self.m2[index] +=
                        (weight * delta * (f64::from(sample) - f64::from(updated))) as f32;
                }
                self.weight_sum[pixel] = next_weight as f32;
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

fn zeroed_f32(length: usize) -> BackendResult<Vec<f32>> {
    let mut values = Vec::new();
    values
        .try_reserve_exact(length)
        .map_err(|_| BackendError::Message("PWS shift-and-add native memory".into()))?;
    values.resize(length, 0.0);
    Ok(values)
}

fn zeroed_u16(length: usize) -> BackendResult<Vec<u16>> {
    let mut values = Vec::new();
    values
        .try_reserve_exact(length)
        .map_err(|_| BackendError::Message("PWS shift-and-add native memory".into()))?;
    values.resize(length, 0);
    Ok(values)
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
    fn identity_frames_accumulate_with_managed_memory_shape() -> BackendResult<()> {
        let reference = vec![0.1_f32; 8 * 8];
        let mut stack = StreamingPwsShiftAdd::new(8, 8, 1, &reference, metrics(0.01))?;
        stack.add_frame(
            &reference,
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
        assert!(output.iter().all(|value| (*value - 0.1).abs() < 1e-6));
        assert!(coverage.iter().all(|value| *value == 1));
        assert_eq!(
            stack.retained_bytes(),
            stack.region_scores.len() * 4
                + stack.mean.len() * 4
                + stack.m2.len() * 4
                + stack.weight_sum.len() * 4
                + stack.coverage.len() * 2
        );
        Ok(())
    }

    #[test]
    fn transient_outlier_is_rejected_after_warmup() -> BackendResult<()> {
        let reference = vec![0.1_f32; 8 * 8];
        let mut stack = StreamingPwsShiftAdd::new(8, 8, 1, &reference, metrics(0.001))?;
        for _ in 0..3 {
            stack.add_frame(
                &reference,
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
        let mut outlier = reference.clone();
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
            StreamingPwsShiftAdd::new(8, 8, 1, &reference, metrics(0.01)).expect("stack");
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
