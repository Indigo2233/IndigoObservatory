use crate::guider::GaussianProcessGuider;
use crate::zfilter::z_filter_coefficients;

pub const IDENTITY: i32 = 0;
pub const HYSTERESIS: i32 = 1;
pub const LOW_PASS: i32 = 2;
pub const LOW_PASS_2: i32 = 3;
pub const Z_FILTER: i32 = 4;
pub const RESIST_SWITCH: i32 = 5;
pub const PREDICTIVE_RA: i32 = 6;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct FilterParameters {
    pub hysteresis: f64,
    pub slope_weight: f64,
    pub fast_switch: bool,
    pub prediction_gain: f64,
    pub period_seconds: f64,
    pub estimate_period: bool,
    pub exposure_factor: f64,
}

impl Default for FilterParameters {
    fn default() -> Self {
        Self {
            hysteresis: 0.1,
            slope_weight: 5.0,
            fast_switch: true,
            prediction_gain: 0.5,
            period_seconds: 200.0,
            estimate_period: true,
            exposure_factor: 2.0,
        }
    }
}

pub struct GuideFilter {
    ra: bool,
    selected: Option<i32>,
    last_move: f64,
    current_side: i32,
    rejects: i32,
    history: Vec<f64>,
    predictive: Option<GaussianProcessGuider>,
    predictive_parameters: Option<FilterParameters>,
    z_factor: f64,
    coefficients: Vec<f64>,
    z_x: Vec<f64>,
    z_y: Vec<f64>,
    sum_corrections: f64,
}

impl GuideFilter {
    pub fn new(ra: bool) -> Self {
        Self {
            ra,
            selected: None,
            last_move: 0.0,
            current_side: 0,
            rejects: 0,
            history: Vec::with_capacity(11),
            predictive: None,
            predictive_parameters: None,
            z_factor: f64::NAN,
            coefficients: Vec::new(),
            z_x: Vec::new(),
            z_y: Vec::new(),
            sum_corrections: 0.0,
        }
    }

    pub fn reset(&mut self) {
        self.selected = None;
        self.last_move = 0.0;
        self.current_side = 0;
        self.rejects = 0;
        self.history.clear();
        self.predictive = None;
        self.predictive_parameters = None;
        self.z_factor = f64::NAN;
        self.coefficients.clear();
        self.z_x.clear();
        self.z_y.clear();
        self.sum_corrections = 0.0;
    }

    #[allow(clippy::too_many_arguments)]
    pub fn result(
        &mut self,
        input: f64,
        algorithm: i32,
        aggression: f64,
        min_move: f64,
        parameters: FilterParameters,
        snr: f64,
        exposure_seconds: f64,
        timestamp_seconds: f64,
    ) -> Result<f64, String> {
        let effective = if !self.ra && algorithm == PREDICTIVE_RA {
            RESIST_SWITCH
        } else {
            algorithm
        };
        if self.selected != Some(effective) {
            self.reset();
            self.selected = Some(effective);
            if effective == LOW_PASS || effective == RESIST_SWITCH {
                self.history.resize(10, 0.0);
            }
        }
        match effective {
            IDENTITY => Ok(input),
            HYSTERESIS => {
                let output = if input.abs() < min_move {
                    0.0
                } else {
                    ((1.0 - parameters.hysteresis) * input + parameters.hysteresis * self.last_move)
                        * aggression
                };
                self.last_move = output;
                Ok(output)
            }
            LOW_PASS => {
                self.history.push(input);
                let mut sorted = self.history.clone();
                sorted.sort_by(|left, right| left.total_cmp(right));
                let median = sorted[5];
                self.history.remove(0);
                let mut output = median + parameters.slope_weight * slope(&self.history);
                if output.abs() > input.abs() {
                    output = input;
                }
                Ok(if input.abs() < min_move { 0.0 } else { output })
            }
            LOW_PASS_2 => {
                self.history.push(input);
                if self.history.len() > 10 {
                    self.history.remove(0);
                }
                let mut output = if self.history.len() < 4 {
                    input * aggression
                } else if input.abs() > 4.0 * min_move {
                    self.history.clear();
                    self.rejects = 0;
                    input * aggression
                } else {
                    let candidate = slope(&self.history) * self.history.len() as f64 * aggression;
                    if input * candidate < 0.0 {
                        0.0
                    } else {
                        candidate
                    }
                };
                if output.abs() > input.abs() {
                    output = input * aggression;
                    self.rejects += 1;
                    if self.rejects > 3 {
                        self.history.clear();
                        self.rejects = 0;
                    }
                } else {
                    self.rejects = 0;
                }
                Ok(if input.abs() < min_move { 0.0 } else { output })
            }
            RESIST_SWITCH => {
                self.history.push(input);
                self.history.remove(0);
                if input.abs() < min_move {
                    return Ok(0.0);
                }
                if parameters.fast_switch
                    && sign(input) != self.current_side
                    && input.abs() > 3.0 * min_move
                {
                    self.current_side = 0;
                    for (index, value) in self.history.iter_mut().enumerate() {
                        *value = if index < 7 { 0.0 } else { input };
                    }
                }
                let direction = self
                    .history
                    .iter()
                    .filter(|value| value.abs() > min_move)
                    .map(|value| sign(*value))
                    .sum::<i32>();
                if self.current_side == 0
                    || sign(f64::from(self.current_side)) == -sign(f64::from(direction))
                {
                    let first = self.history.iter().take(3).sum::<f64>().abs();
                    let last = self.history.iter().rev().take(3).sum::<f64>().abs();
                    if direction.abs() < 3 || last <= first {
                        return Ok(0.0);
                    }
                    self.current_side = sign(f64::from(direction));
                }
                Ok(if self.current_side != sign(input) {
                    0.0
                } else {
                    input * aggression
                })
            }
            PREDICTIVE_RA => {
                if self.predictive.is_none() {
                    self.predictive = Some(GaussianProcessGuider::default());
                    self.predictive_parameters = None;
                }
                if self.predictive_parameters != Some(parameters) {
                    self.predictive
                        .as_mut()
                        .expect("predictive model exists")
                        .configure(
                            parameters.prediction_gain,
                            parameters.period_seconds,
                            parameters.estimate_period,
                        );
                    self.predictive_parameters = Some(parameters);
                }
                self.predictive
                    .as_mut()
                    .expect("predictive model exists")
                    .result(
                        input,
                        snr,
                        exposure_seconds,
                        timestamp_seconds,
                        aggression,
                        min_move,
                    )
            }
            Z_FILTER => {
                if self.z_factor != parameters.exposure_factor {
                    self.coefficients = z_filter_coefficients(parameters.exposure_factor);
                    if self.coefficients.len() < 3 {
                        return Err("Invalid PHD2 Z-filter coefficient payload".into());
                    }
                    let size = (self.coefficients.len() - 1) / 2;
                    self.z_x = vec![0.0; size];
                    self.z_y = vec![0.0; size];
                    self.sum_corrections = 0.0;
                    self.z_factor = parameters.exposure_factor;
                }
                if self.z_x.is_empty() || self.z_y.len() != self.z_x.len() {
                    return Err("PHD2 Z-filter history is invalid".into());
                }
                if self.z_x.len() > 1 {
                    for index in (1..self.z_x.len()).rev() {
                        self.z_x[index] = self.z_x[index - 1];
                        self.z_y[index] = self.z_y[index - 1];
                    }
                }
                self.z_x[0] = (input + self.sum_corrections) / self.coefficients[0];
                let mut y0 = 0.0;
                for index in 0..self.z_x.len() {
                    y0 += self.z_x[index] * self.coefficients[1 + index];
                }
                for index in 1..self.z_y.len() {
                    y0 += self.z_y[index] * self.coefficients[1 + self.z_x.len() + index];
                }
                self.z_y[0] = y0;
                let output = self.z_y[0] - self.sum_corrections;
                let output = if output.abs() < min_move { 0.0 } else { output };
                self.sum_corrections += output;
                Ok(output)
            }
            _ => Err("Unknown PHD2 guide algorithm".into()),
        }
    }
}

fn sign(value: f64) -> i32 {
    if value > 0.0 {
        1
    } else if value < 0.0 {
        -1
    } else {
        0
    }
}

fn slope(values: &[f64]) -> f64 {
    let center = (values.len() - 1) as f64 / 2.0;
    let mean = values.iter().sum::<f64>() / values.len() as f64;
    let variance = values
        .iter()
        .enumerate()
        .map(|(index, _)| {
            let delta = index as f64 - center;
            delta * delta
        })
        .sum::<f64>();
    if variance == 0.0 {
        return 0.0;
    }
    values
        .iter()
        .enumerate()
        .map(|(index, value)| (index as f64 - center) * (value - mean))
        .sum::<f64>()
        / variance
}

#[cfg(test)]
mod tests {
    use super::{FilterParameters, GuideFilter, HYSTERESIS, RESIST_SWITCH};

    #[test]
    fn hysteresis_retains_a_small_fraction_of_the_previous_move() {
        let mut filter = GuideFilter::new(true);
        let parameters = FilterParameters::default();
        assert_eq!(
            90.0,
            filter
                .result(100.0, HYSTERESIS, 1.0, 0.0, parameters, 20.0, 2.0, 0.0)
                .unwrap()
        );
        assert_eq!(
            9.0,
            filter
                .result(0.0, HYSTERESIS, 1.0, 0.0, parameters, 20.0, 2.0, 2.0)
                .unwrap()
        );
    }

    #[test]
    fn resist_switch_waits_for_three_samples_in_one_direction() {
        let mut filter = GuideFilter::new(true);
        let parameters = FilterParameters::default();
        assert_eq!(
            1.0,
            filter
                .result(1.0, RESIST_SWITCH, 1.0, 0.0, parameters, 20.0, 2.0, 0.0)
                .unwrap()
        );
    }
}
