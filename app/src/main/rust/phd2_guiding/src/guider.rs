//! Rust port of PHD2's GaussianProcessGuider numerical behavior.

use num_complex::Complex64;
use std::collections::VecDeque;
use std::f64::consts::PI;

const DEFAULT_LEARNING_RATE: f64 = 0.01;
const HYSTERESIS: f64 = 0.1;
const GRID_INTERVAL: f64 = 5.0;
const CIRCULAR_BUFFER_SIZE: usize = 8192;
const REGULAR_BUFFER_SIZE: usize = 2048;
const PERIOD_FFT_SIZE: usize = 4096;

#[derive(Debug, Clone, Copy)]
struct DataPoint {
    timestamp: f64,
    measurement: f64,
    variance: f64,
    control: f64,
}

impl Default for DataPoint {
    fn default() -> Self {
        Self {
            timestamp: 0.0,
            measurement: 0.0,
            variance: 0.0,
            control: 0.0,
        }
    }
}

#[derive(Debug, Clone)]
struct GuideParameters {
    control_gain: f64,
    min_move: f64,
    prediction_gain: f64,
    min_periods_for_inference: f64,
    min_periods_for_period_estimation: f64,
    points_for_approximation: usize,
    compute_period: bool,
    hyperparameters: [f64; 7],
}

impl Default for GuideParameters {
    fn default() -> Self {
        Self {
            control_gain: 0.6,
            min_move: 0.2,
            prediction_gain: 0.5,
            min_periods_for_inference: 2.0,
            min_periods_for_period_estimation: 2.0,
            points_for_approximation: 100,
            compute_period: true,
            hyperparameters: [700.0, 20.0, 10.0, 20.0, 25.0, 10.0, 200.0],
        }
    }
}

#[derive(Debug, Default)]
struct GaussianProcess {
    locations: Vec<f64>,
    outputs: Vec<f64>,
    variances: Vec<f64>,
    cholesky: Vec<f64>,
    alpha: Vec<f64>,
    feature_vectors: Vec<f64>,
    beta: [f64; 2],
}

impl GaussianProcess {
    fn infer(
        &mut self,
        locations: &[f64],
        outputs: &[f64],
        variances: &[f64],
        hyper: &[f64; 7],
    ) -> Result<(), String> {
        let count = locations.len();
        if count == 0 || outputs.len() != count || variances.len() != count {
            return Err("invalid Gaussian-process training data".into());
        }
        let mut covariance = vec![0.0_f64; count * count];
        for row in 0..count {
            for column in 0..count {
                covariance[row * count + column] =
                    covariance_full(locations[row], locations[column], hyper);
            }
            covariance[row * count + row] += variances[row];
        }
        let cholesky = cholesky(&covariance, count)
            .ok_or_else(|| "PHD2 Gaussian-process matrix is not positive definite".to_string())?;
        let alpha = solve_cholesky(&cholesky, outputs, count);

        let mut feature_vectors = vec![0.0_f64; 2 * count];
        for (index, &location) in locations.iter().enumerate() {
            feature_vectors[index] = 1.0;
            feature_vectors[count + index] = location;
        }
        let mut inverse_feature = vec![0.0_f64; count * 2];
        let mut feature_rhs = vec![0.0_f64; count * 2];
        for index in 0..count {
            feature_rhs[index * 2] = 1.0;
            feature_rhs[index * 2 + 1] = locations[index];
        }
        let solution = solve_cholesky_multi(&cholesky, &feature_rhs, count, 2);
        for row in 0..count {
            inverse_feature[row * 2] = solution[row * 2];
            inverse_feature[row * 2 + 1] = solution[row * 2 + 1];
        }
        let mut feature_matrix = vec![0.0_f64; 4];
        for left in 0..2 {
            for right in 0..2 {
                let mut sum = 0.0;
                for index in 0..count {
                    sum +=
                        feature_vectors[left * count + index] * inverse_feature[index * 2 + right];
                }
                feature_matrix[left * 2 + right] = sum;
            }
        }
        let feature_inverse = solve_dense(&mut feature_matrix, &[1.0, 0.0, 0.0, 1.0], 2, 2)
            .ok_or_else(|| "PHD2 trend matrix is singular".to_string())?;
        let phi_alpha = [
            alpha.iter().sum::<f64>(),
            locations
                .iter()
                .zip(&alpha)
                .map(|(location, weight)| location * weight)
                .sum(),
        ];
        let beta = [
            feature_inverse[0] * phi_alpha[0] + feature_inverse[1] * phi_alpha[1],
            feature_inverse[2] * phi_alpha[0] + feature_inverse[3] * phi_alpha[1],
        ];
        self.locations = locations.to_vec();
        self.outputs = outputs.to_vec();
        self.variances = variances.to_vec();
        self.cholesky = cholesky;
        self.alpha = alpha;
        self.feature_vectors = feature_vectors;
        self.beta = beta;
        Ok(())
    }

    fn infer_subset(
        &mut self,
        locations: &[f64],
        outputs: &[f64],
        variances: &[f64],
        limit: usize,
        prediction: f64,
        hyper: &[f64; 7],
    ) -> Result<(), String> {
        let count = locations.len();
        let selected_count = limit.min(count);
        if selected_count >= count {
            return self.infer(locations, outputs, variances, hyper);
        }
        let mut indices: Vec<usize> = (0..count).collect();
        indices.sort_by(|&left, &right| {
            covariance_full(locations[right], prediction, hyper).total_cmp(&covariance_full(
                locations[left],
                prediction,
                hyper,
            ))
        });
        indices.truncate(selected_count);
        let selected_locations: Vec<f64> = indices.iter().map(|&index| locations[index]).collect();
        let selected_outputs: Vec<f64> = indices.iter().map(|&index| outputs[index]).collect();
        let selected_variances: Vec<f64> = indices.iter().map(|&index| variances[index]).collect();
        self.infer(
            &selected_locations,
            &selected_outputs,
            &selected_variances,
            hyper,
        )
    }

    fn predict_projection(&self, locations: &[f64], hyper: &[f64; 7]) -> Result<Vec<f64>, String> {
        if self.locations.is_empty() {
            return Ok(vec![0.0; locations.len()]);
        }
        let training = self.locations.len();
        let mut means = vec![0.0_f64; locations.len()];
        for (test_index, &test_location) in locations.iter().enumerate() {
            let mixed: Vec<f64> = self
                .locations
                .iter()
                .map(|&location| covariance_projection(test_location, location, hyper))
                .collect();
            let mut mean = mixed
                .iter()
                .zip(&self.alpha)
                .map(|(value, weight)| value * weight)
                .sum::<f64>();
            let gamma = solve_cholesky(&self.cholesky, &mixed, training);
            let phi = [1.0, test_location];
            let mut residual = [0.0_f64; 2];
            for trend in 0..2 {
                let projected = self.feature_vectors[trend * training..(trend + 1) * training]
                    .iter()
                    .zip(&gamma)
                    .map(|(feature, weight)| feature * weight)
                    .sum::<f64>();
                residual[trend] = phi[trend] - projected;
            }
            mean += residual[0] * self.beta[0] + residual[1] * self.beta[1];
            means[test_index] = mean;
        }
        Ok(means)
    }
}

pub struct GaussianProcessGuider {
    parameters: GuideParameters,
    data: VecDeque<DataPoint>,
    gp: GaussianProcess,
    supplied_time: f64,
    start_time: f64,
    last_time: f64,
    last_prediction_end: f64,
    control_signal: f64,
    prediction: f64,
    dither_offset: f64,
    learning_rate: f64,
}

impl Default for GaussianProcessGuider {
    fn default() -> Self {
        Self {
            parameters: GuideParameters::default(),
            data: VecDeque::from([DataPoint::default()]),
            gp: GaussianProcess::default(),
            supplied_time: 0.0,
            start_time: 0.0,
            last_time: 0.0,
            last_prediction_end: -1.0,
            control_signal: 0.0,
            prediction: 0.0,
            dither_offset: 0.0,
            learning_rate: DEFAULT_LEARNING_RATE,
        }
    }
}

impl GaussianProcessGuider {
    pub fn configure(&mut self, prediction_gain: f64, period_seconds: f64, estimate: bool) {
        self.parameters.prediction_gain = prediction_gain;
        self.parameters.compute_period = estimate;
        self.parameters.hyperparameters[6] = period_seconds;
    }

    fn set_timestamp(&mut self) -> f64 {
        let current = self.supplied_time;
        let delta = current - self.last_time;
        self.last_time = current;
        let timestamp = current - self.start_time - delta / 2.0 + self.dither_offset;
        if let Some(point) = self.data.back_mut() {
            point.timestamp = timestamp;
        }
        timestamp
    }

    fn handle_guiding(&mut self, input: f64, snr: f64) {
        self.set_timestamp();
        let variance = variance_from_snr(snr);
        if let Some(point) = self.data.back_mut() {
            point.measurement = input;
            point.variance = variance;
            self.last_prediction_end = point.timestamp;
        }
    }

    fn update_gp(&mut self, prediction_point: f64) -> Result<(), String> {
        let count = self.data.len();
        if count < 2 {
            return Ok(());
        }
        let mut timestamps = Vec::with_capacity(count - 1);
        let mut measurements = Vec::with_capacity(count - 1);
        let mut variances = Vec::with_capacity(count - 1);
        let mut controls = Vec::with_capacity(count - 1);
        let mut sum_control = 0.0;
        for point in self.data.iter().take(count - 1) {
            sum_control += point.control;
            timestamps.push(point.timestamp);
            measurements.push(point.measurement);
            variances.push(point.variance);
            controls.push(sum_control);
        }
        let gear_error: Vec<f64> = controls
            .iter()
            .zip(&measurements)
            .map(|(control, measurement)| control + measurement)
            .collect();
        let Some((reg_times, reg_error, reg_variance)) =
            regularize_dataset(&timestamps, &gear_error, &variances)
        else {
            return Ok(());
        };
        if reg_times.len() < 2 {
            return Ok(());
        }
        let detrend = linear_detrend(&reg_times, &reg_error);
        if self.parameters.compute_period
            && self.data.back().is_some_and(|point| {
                point.timestamp
                    > self.parameters.min_periods_for_period_estimation
                        * self.parameters.hyperparameters[6]
            })
            && let Some(period) = estimate_period(&reg_times, &detrend)
        {
            self.parameters.hyperparameters[6] = (1.0 - self.learning_rate)
                * self.parameters.hyperparameters[6]
                + self.learning_rate * period;
        }
        self.gp.infer_subset(
            &reg_times,
            &reg_error,
            &reg_variance,
            self.parameters.points_for_approximation,
            prediction_point,
            &self.parameters.hyperparameters,
        )
    }

    fn predict_gear_error(&mut self, prediction_location: f64) -> Result<f64, String> {
        if self.last_prediction_end < 0.0 {
            self.last_prediction_end = self.supplied_time - self.start_time;
        }
        let locations = [
            self.last_prediction_end,
            prediction_location + self.dither_offset,
        ];
        let prediction = self
            .gp
            .predict_projection(&locations, &self.parameters.hyperparameters)?;
        self.last_prediction_end = locations[1];
        Ok(prediction[1] - prediction[0])
    }

    pub fn result(
        &mut self,
        input: f64,
        snr: f64,
        time_step: f64,
        timestamp: f64,
        control_gain: f64,
        min_move: f64,
    ) -> Result<f64, String> {
        self.parameters.control_gain = control_gain;
        self.parameters.min_move = min_move;
        self.supplied_time = timestamp;
        if self.data.len() == 1 {
            self.start_time = timestamp;
            self.last_time = timestamp;
        }
        self.handle_guiding(input, snr);

        let last_control = if self.data.len() > 1 {
            self.data[self.data.len() - 2].control
        } else {
            0.0
        };
        let mut hysteresis_control =
            ((1.0 - HYSTERESIS) * input + HYSTERESIS * last_control) * control_gain;
        self.control_signal = control_gain * input;
        if input.abs() < min_move {
            self.control_signal = 0.0;
            hysteresis_control = 0.0;
        }

        if self.data.len() > 10 {
            let prediction_point = timestamp - self.start_time;
            self.update_gp(prediction_point + 0.5 * time_step)?;
            self.prediction = self.predict_gear_error(prediction_point + time_step)?;
            self.control_signal += self.parameters.prediction_gain * self.prediction;
            let period = self.parameters.hyperparameters[6];
            if let Some(last) = self.data.back()
                && last.timestamp < self.parameters.min_periods_for_inference * period
            {
                let percentage = (last.timestamp
                    / (self.parameters.min_periods_for_inference * period))
                    .clamp(0.0, 1.0);
                self.control_signal =
                    percentage * self.control_signal + (1.0 - percentage) * hysteresis_control;
            }
        }
        if !self.control_signal.is_finite() {
            self.control_signal = hysteresis_control;
        }
        self.push_point(DataPoint {
            control: self.control_signal,
            ..DataPoint::default()
        });
        Ok(self.control_signal)
    }

    fn push_point(&mut self, point: DataPoint) {
        if self.data.len() == CIRCULAR_BUFFER_SIZE {
            self.data.pop_front();
        }
        self.data.push_back(point);
    }
}

fn variance_from_snr(snr: f64) -> f64 {
    let snr = snr.max(3.4);
    let standard_deviation = 2.1752 / (snr - 3.3) + 0.5;
    standard_deviation * standard_deviation
}

fn covariance_components(
    first: f64,
    second: f64,
    hyper: &[f64; 7],
    projection_only: bool,
) -> (f64, f64, f64) {
    let distance_squared = (first - second).powi(2);
    let distance = distance_squared.sqrt();
    let se0_length = hyper[0].max(1.0);
    let se0_signal = hyper[1].max(1.0e-10).powi(2);
    let periodic_natural_length = hyper[2].max(1.0);
    let periodic_signal = hyper[3].max(1.0e-10).powi(2);
    let se1_length = hyper[4].max(1.0);
    let se1_signal = hyper[5].max(1.0e-10).powi(2);
    let period = hyper[6].max(1.0e-10);
    let periodic_length = (4.0 * (periodic_natural_length * PI / period).sin()).max(1.0e-10);
    let se0 = se0_signal * (-0.5 * distance_squared / se0_length.powi(2)).exp();
    let periodic =
        periodic_signal * (-2.0 * ((PI * distance / period).sin() / periodic_length).powi(2)).exp();
    let se1 = if projection_only {
        0.0
    } else {
        se1_signal * (-0.5 * distance_squared / se1_length.powi(2)).exp()
    };
    (se0, periodic, se1)
}

fn covariance_full(first: f64, second: f64, hyper: &[f64; 7]) -> f64 {
    let (se0, periodic, se1) = covariance_components(first, second, hyper, false);
    se0 + periodic + se1
}

fn covariance_projection(first: f64, second: f64, hyper: &[f64; 7]) -> f64 {
    let (se0, periodic, _) = covariance_components(first, second, hyper, true);
    se0 + periodic
}

fn cholesky(matrix: &[f64], size: usize) -> Option<Vec<f64>> {
    let mut lower = vec![0.0_f64; size * size];
    for row in 0..size {
        for column in 0..=row {
            let mut sum = matrix[row * size + column];
            for inner in 0..column {
                sum -= lower[row * size + inner] * lower[column * size + inner];
            }
            if row == column {
                if !sum.is_finite() || sum <= 1.0e-14 {
                    return None;
                }
                lower[row * size + column] = sum.sqrt();
            } else {
                lower[row * size + column] = sum / lower[column * size + column];
            }
        }
    }
    Some(lower)
}

fn solve_cholesky(lower: &[f64], rhs: &[f64], size: usize) -> Vec<f64> {
    solve_cholesky_multi(lower, rhs, size, 1)
}

fn solve_cholesky_multi(lower: &[f64], rhs: &[f64], size: usize, columns: usize) -> Vec<f64> {
    let mut intermediate = vec![0.0_f64; size * columns];
    for row in 0..size {
        for column in 0..columns {
            let mut sum = rhs[row * columns + column];
            for inner in 0..row {
                sum -= lower[row * size + inner] * intermediate[inner * columns + column];
            }
            intermediate[row * columns + column] = sum / lower[row * size + row];
        }
    }
    let mut result = vec![0.0_f64; size * columns];
    for row in (0..size).rev() {
        for column in 0..columns {
            let mut sum = intermediate[row * columns + column];
            for inner in row + 1..size {
                sum -= lower[inner * size + row] * result[inner * columns + column];
            }
            result[row * columns + column] = sum / lower[row * size + row];
        }
    }
    result
}

fn solve_dense(matrix: &mut [f64], rhs: &[f64], size: usize, columns: usize) -> Option<Vec<f64>> {
    let mut solution = rhs.to_vec();
    for pivot in 0..size {
        let best = (pivot..size).max_by(|&left, &right| {
            matrix[left * size + pivot]
                .abs()
                .total_cmp(&matrix[right * size + pivot].abs())
        })?;
        if matrix[best * size + pivot].abs() < 1.0e-14 {
            return None;
        }
        if best != pivot {
            for column in pivot..size {
                matrix.swap(pivot * size + column, best * size + column);
            }
            for column in 0..columns {
                solution.swap(pivot * columns + column, best * columns + column);
            }
        }
        let diagonal = matrix[pivot * size + pivot];
        for row in pivot + 1..size {
            let factor = matrix[row * size + pivot] / diagonal;
            matrix[row * size + pivot] = 0.0;
            for column in pivot + 1..size {
                matrix[row * size + column] -= factor * matrix[pivot * size + column];
            }
            for column in 0..columns {
                solution[row * columns + column] -= factor * solution[pivot * columns + column];
            }
        }
    }
    for row in (0..size).rev() {
        for column in 0..columns {
            let mut sum = solution[row * columns + column];
            for inner in row + 1..size {
                sum -= matrix[row * size + inner] * solution[inner * columns + column];
            }
            solution[row * columns + column] = sum / matrix[row * size + row];
        }
    }
    Some(solution)
}

fn regularize_dataset(
    timestamps: &[f64],
    gear_error: &[f64],
    variances: &[f64],
) -> Option<(Vec<f64>, Vec<f64>, Vec<f64>)> {
    if timestamps.len() < 2 {
        return None;
    }
    let mut last_cell_end = -GRID_INTERVAL;
    let mut last_timestamp = -GRID_INTERVAL;
    let mut last_gear_error = 0.0;
    let mut last_variance = 0.0;
    let mut gear_error_sum = 0.0;
    let mut variance_sum = 0.0;
    let grid_size = (timestamps[timestamps.len() - 1] / GRID_INTERVAL).ceil() as usize + 1;
    let mut reg_timestamps = Vec::with_capacity(grid_size.min(REGULAR_BUFFER_SIZE));
    let mut reg_error = Vec::with_capacity(grid_size.min(REGULAR_BUFFER_SIZE));
    let mut reg_variance = Vec::with_capacity(grid_size.min(REGULAR_BUFFER_SIZE));
    for index in 0..timestamps.len() {
        if timestamps[index] < last_cell_end + GRID_INTERVAL {
            gear_error_sum +=
                (timestamps[index] - last_timestamp) * 0.5 * (last_gear_error + gear_error[index]);
            variance_sum +=
                (timestamps[index] - last_timestamp) * 0.5 * (last_variance + variances[index]);
            last_timestamp = timestamps[index];
        } else {
            while timestamps[index] >= last_cell_end + GRID_INTERVAL {
                let inter_timestamp = last_cell_end + GRID_INTERVAL;
                let denominator = timestamps[index] - last_timestamp;
                if denominator.abs() < 1.0e-15 {
                    return None;
                }
                let proportion = (inter_timestamp - last_timestamp) / denominator;
                let inter_error =
                    proportion * gear_error[index] + (1.0 - proportion) * last_gear_error;
                let inter_variance =
                    proportion * variances[index] + (1.0 - proportion) * last_variance;
                gear_error_sum +=
                    (inter_timestamp - last_timestamp) * 0.5 * (last_gear_error + inter_error);
                variance_sum +=
                    (inter_timestamp - last_timestamp) * 0.5 * (last_variance + inter_variance);
                if reg_timestamps.len() < REGULAR_BUFFER_SIZE {
                    reg_timestamps.push(last_cell_end + 0.5 * GRID_INTERVAL);
                    reg_error.push(gear_error_sum / GRID_INTERVAL);
                    reg_variance.push(variance_sum / GRID_INTERVAL);
                }
                last_timestamp = inter_timestamp;
                last_gear_error = inter_error;
                last_variance = inter_variance;
                last_cell_end = inter_timestamp;
                gear_error_sum = 0.0;
                variance_sum = 0.0;
            }
        }
    }
    Some((reg_timestamps, reg_error, reg_variance))
}

fn linear_detrend(times: &[f64], values: &[f64]) -> Vec<f64> {
    let count = times.len();
    let mut matrix = [count as f64, 0.0, 0.0, 0.0];
    matrix[1] = times.iter().sum();
    matrix[2] = matrix[1];
    matrix[3] = times.iter().map(|value| value * value).sum();
    matrix[0] += 1.0e-3;
    matrix[3] += 1.0e-3;
    let rhs = [
        values.iter().sum::<f64>(),
        times
            .iter()
            .zip(values)
            .map(|(time, value)| time * value)
            .sum(),
    ];
    let Some(weights) = solve_dense(&mut matrix, &rhs, 2, 1) else {
        return values.to_vec();
    };
    times
        .iter()
        .zip(values)
        .map(|(time, value)| value - (weights[0] + weights[1] * time))
        .collect()
}

fn estimate_period(times: &[f64], values: &[f64]) -> Option<f64> {
    if times.len() < 4 || values.len() != times.len() {
        return None;
    }
    let dt = (times[times.len() - 1] - times[0]) / (times.len() - 1) as f64;
    if !dt.is_finite() || dt <= 0.0 {
        return None;
    }

    // PHD2 windows the regularized data, zero-pads it to 4096 samples, and
    // applies quadratic interpolation around the largest spectral peak.
    let hamming: Vec<f64> = (0..values.len())
        .map(|index| {
            let fraction = index as f64 / (values.len() - 1) as f64;
            0.54 - 0.46 * (2.0 * PI * fraction).cos()
        })
        .collect();
    let windowed: Vec<f64> = values
        .iter()
        .zip(hamming)
        .map(|(value, window)| value * window)
        .collect();
    let (mut amplitudes, frequencies) = period_spectrum(&windowed, dt);
    if amplitudes.is_empty() || frequencies.len() != amplitudes.len() {
        return None;
    }
    for (amplitude, frequency) in amplitudes.iter_mut().zip(&frequencies) {
        if *frequency > 0.0 && 1.0 / *frequency > 1500.0 {
            *amplitude = 0.0;
        }
    }
    let mut max_index = 0;
    for index in 1..amplitudes.len() {
        if amplitudes[index] > amplitudes[max_index] {
            max_index = index;
        }
    }
    let mut max_frequency = frequencies[max_index];
    if max_index > 0 && max_index + 1 < frequencies.len() && amplitudes[max_index] > 0.0 {
        let spread = (frequencies[max_index - 1] - frequencies[max_index + 1]).abs();
        let interp_location = [
            (frequencies[max_index - 1] - max_frequency) / spread,
            (frequencies[max_index] - max_frequency) / spread,
            (frequencies[max_index + 1] - max_frequency) / spread,
        ];
        let interp_data = [
            amplitudes[max_index - 1] / amplitudes[max_index],
            1.0,
            amplitudes[max_index + 1] / amplitudes[max_index],
        ];
        let highest = interp_data
            .iter()
            .copied()
            .fold(f64::NEG_INFINITY, f64::max);
        let lowest = interp_data.iter().copied().fold(f64::INFINITY, f64::min);
        if highest - lowest >= 1.0e-10 {
            let phi = [
                interp_location[0].powi(2),
                interp_location[1].powi(2),
                interp_location[2].powi(2),
                interp_location[0],
                interp_location[1],
                interp_location[2],
                1.0,
                1.0,
                1.0,
            ];
            let mut normal = vec![0.0_f64; 9];
            let mut rhs = vec![0.0_f64; 3];
            for row in 0..3 {
                for column in 0..3 {
                    normal[row * 3 + column] = (0..3)
                        .map(|index| phi[row * 3 + index] * phi[column * 3 + index])
                        .sum();
                }
                rhs[row] = (0..3)
                    .map(|index| phi[row * 3 + index] * interp_data[index])
                    .sum();
            }
            if let Some(weights) = solve_dense(&mut normal, &rhs, 3, 1)
                && weights[0] != 0.0
            {
                max_frequency -= weights[1] / (2.0 * weights[0]) * spread;
            }
        }
    }
    if !max_frequency.is_finite() || max_frequency <= 0.0 {
        None
    } else {
        Some(1.0 / max_frequency)
    }
}

fn period_spectrum(data: &[f64], dt: f64) -> (Vec<f64>, Vec<f64>) {
    let fft_size = PERIOD_FFT_SIZE.max(data.len()).next_power_of_two().max(2);
    let mut buffer = vec![Complex64::new(0.0, 0.0); fft_size];
    for (destination, value) in buffer.iter_mut().zip(data) {
        *destination = Complex64::new(*value, 0.0);
    }
    radix2_fft(&mut buffer);

    let low_index = (fft_size as f64 / data.len() as f64).ceil() as usize;
    let high_index = fft_size / 2;
    let count = high_index.saturating_sub(low_index) + 1;
    let mut amplitudes = Vec::with_capacity(count);
    let mut frequencies = Vec::with_capacity(count);
    let denominator = count.saturating_sub(1).max(1) as f64;
    for index in 0..count {
        let spectrum_index = low_index + index;
        amplitudes.push(buffer[spectrum_index].norm_sqr());
        let low = low_index as f64;
        let high = high_index as f64;
        let frequency = (low + (high - low) * index as f64 / denominator) / fft_size as f64;
        frequencies.push(frequency / dt);
    }
    (amplitudes, frequencies)
}

fn radix2_fft(values: &mut [Complex64]) {
    let size = values.len();
    let bits = size.trailing_zeros() as usize;
    for index in 0..size {
        let reversed = index.reverse_bits() >> (usize::BITS as usize - bits);
        if reversed > index {
            values.swap(index, reversed);
        }
    }
    let mut length = 2;
    while length <= size {
        let root = Complex64::from_polar(1.0, -2.0 * PI / length as f64);
        for start in (0..size).step_by(length) {
            let mut factor = Complex64::new(1.0, 0.0);
            for offset in 0..length / 2 {
                let even = values[start + offset];
                let odd = values[start + offset + length / 2] * factor;
                values[start + offset] = even + odd;
                values[start + offset + length / 2] = even - odd;
                factor *= root;
            }
        }
        length *= 2;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reactive_control_respects_minimum_move() {
        let mut guider = GaussianProcessGuider::default();
        let first = guider.result(1.0, 20.0, 2.0, 0.0, 0.6, 0.2).expect("first");
        assert!((first - 0.6).abs() < 1e-12);
        let second = guider
            .result(0.1, 20.0, 2.0, 2.0, 0.6, 0.2)
            .expect("second");
        assert_eq!(second, 0.0);
    }

    #[test]
    fn cholesky_solves_a_positive_matrix() {
        let matrix = [4.0, 1.0, 1.0, 3.0];
        let lower = cholesky(&matrix, 2).expect("cholesky");
        let result = solve_cholesky(&lower, &[1.0, 2.0], 2);
        assert!((result[0] - 0.090909090909).abs() < 1e-10);
        assert!((result[1] - 0.636363636364).abs() < 1e-10);
    }

    #[test]
    fn dense_two_by_two_inverse_is_not_transposed() {
        let mut matrix = [
            3.238_333_879_868_909,
            2.536_473_535_741_891,
            0.0,
            -0.008_562_215_576_774_852,
        ];
        let inverse = solve_dense(&mut matrix, &[1.0, 0.0, 0.0, 1.0], 2, 2).expect("inverse");
        let expected = [
            1.0 / 3.238_333_879_868_909,
            -2.536_473_535_741_891 / (3.238_333_879_868_909 * -0.008_562_215_576_774_852),
            0.0,
            1.0 / -0.008_562_215_576_774_852,
        ];
        for (actual, expected) in inverse.iter().zip(expected) {
            assert!((actual - expected).abs() < 1e-9, "{inverse:?}");
        }
    }

    #[test]
    fn measurement_history_matches_the_upstream_capacity() {
        let mut guider = GaussianProcessGuider::default();
        for index in 1..=CIRCULAR_BUFFER_SIZE {
            guider.push_point(DataPoint {
                measurement: index as f64,
                ..DataPoint::default()
            });
        }
        assert_eq!(guider.data.len(), CIRCULAR_BUFFER_SIZE);
        assert_eq!(
            guider.data.front().map(|point| point.measurement),
            Some(1.0)
        );
        assert_eq!(
            guider.data.back().map(|point| point.measurement),
            Some(CIRCULAR_BUFFER_SIZE as f64)
        );

        guider.push_point(DataPoint {
            measurement: 9000.0,
            ..DataPoint::default()
        });
        assert_eq!(guider.data.len(), CIRCULAR_BUFFER_SIZE);
        assert_eq!(
            guider.data.front().map(|point| point.measurement),
            Some(2.0)
        );
        assert_eq!(
            guider.data.back().map(|point| point.measurement),
            Some(9000.0)
        );
    }
}
