use crate::guide_math::{Calibration, match_shift, project_error};
use crate::guide_stars::Star;

pub const ADVISORY_TOO_FEW_STEPS: i32 = 0;
pub const ADVISORY_FIT_RESIDUAL: i32 = 1;
pub const ADVISORY_RA_RETURN_OFFSET: i32 = 2;
pub const ADVISORY_DEC_RETURN_OFFSET: i32 = 3;
pub const ADVISORY_REVERSE_RESPONSE: i32 = 4;
pub const ADVISORY_AXIS_ANGLE: i32 = 5;
pub const ADVISORY_BACKLASH_UNCERTAIN: i32 = 6;

const PHASE_WEST: i32 = 0;
const PHASE_EAST: i32 = 1;
const PHASE_CLEAR_NORTH: i32 = 2;
const PHASE_NORTH: i32 = 3;
const PHASE_SOUTH: i32 = 4;
const PHASE_NUDGE_SOUTH: i32 = 5;

const DIRECTION_NORTH: i32 = 0;
const DIRECTION_SOUTH: i32 = 1;
const DIRECTION_EAST: i32 = 2;
const DIRECTION_WEST: i32 = 3;

const MAX_AXIS_STEPS: i32 = 60;
const MAX_CLEAR_STEPS: usize = 80;
const MAX_CLEARING_MS: i32 = 20_000;

#[derive(Clone, Copy, Debug)]
pub struct CalibrationConfig {
    pub steps: i32,
    pub distance_px: f32,
    pub initial_pulse_ms: i32,
    pub arcsec_per_pixel: Option<f32>,
    pub guide_rate_sidereal: f32,
    pub declination_deg: f32,
}

impl Default for CalibrationConfig {
    fn default() -> Self {
        Self {
            steps: 12,
            distance_px: 25.0,
            initial_pulse_ms: 1200,
            arcsec_per_pixel: None,
            guide_rate_sidereal: 0.5,
            declination_deg: 0.0,
        }
    }
}

impl CalibrationConfig {
    pub fn pulse_ms(self) -> Result<i32, String> {
        if !(5..=20).contains(&self.steps)
            || !(10.0..=50.0).contains(&self.distance_px)
            || !(50..=5000).contains(&self.initial_pulse_ms)
            || !self.guide_rate_sidereal.is_finite()
            || !(0.1..=1.0).contains(&self.guide_rate_sidereal)
            || !self.declination_deg.is_finite()
            || !(-90.0..=90.0).contains(&self.declination_deg)
            || self
                .arcsec_per_pixel
                .is_some_and(|value| !value.is_finite() || value <= 0.0)
        {
            return Err("Invalid calibration configuration".into());
        }
        let Some(scale) = self.arcsec_per_pixel else {
            return Ok(self.initial_pulse_ms);
        };
        let total_ms = 1000.0 * f64::from(self.distance_px) * f64::from(scale)
            / (15.0 * f64::from(self.guide_rate_sidereal));
        let projection =
            (f64::from(self.declination_deg.clamp(-60.0, 60.0)) * std::f64::consts::PI / 180.0)
                .cos();
        Ok(
            ((((total_ms / f64::from(self.steps) / projection).min(total_ms / 4.0)) / 50.0).ceil()
                * 50.0)
                .clamp(50.0, 5000.0) as i32,
        )
    }
}

#[derive(Clone, Copy, Debug)]
pub struct CalibrationProgress {
    pub phase: i32,
    pub step: i32,
    pub distance_px: f32,
    pub x_px: f32,
    pub y_px: f32,
    pub pulse_ms: i32,
}

#[derive(Clone, Debug)]
pub struct CalibrationOutcome {
    pub calibration: Calibration,
    pub pulse_ms: i32,
    pub east_steps: i32,
    pub north_steps: i32,
    pub east_travel_px: f32,
    pub north_travel_px: f32,
    pub ra_return_residual_px: f32,
    pub dec_return_residual_px: f32,
    pub fit_residual_px: f32,
    pub advisories: Vec<i32>,
}

#[derive(Clone, Debug)]
pub enum CalibrationAction {
    Pulse {
        direction: i32,
        pulse_ms: i32,
        progress: Option<CalibrationProgress>,
    },
    Complete {
        outcome: CalibrationOutcome,
        progress: CalibrationProgress,
    },
}

#[derive(Clone, Copy)]
struct Sample {
    time_ms: i32,
    x: f32,
    y: f32,
}

#[derive(Clone, Copy)]
struct Axis {
    x_per_ms: f32,
    y_per_ms: f32,
    steps: i32,
    travel_px: f32,
    backlash_ms: i32,
    residual_px: f32,
    return_residual_px: f32,
}

struct AxisWork {
    ra: bool,
    x: f32,
    y: f32,
    total_ms: i32,
    count: i32,
    samples: Vec<Sample>,
    position_x: f32,
    position_y: f32,
    clearing_distance_px: f32,
    step_ms: i32,
    rate_px_per_ms: f32,
    unit_x: f32,
    unit_y: f32,
    north_unit_x: f32,
    north_unit_y: f32,
    travel_px: f32,
    residual_px: f32,
    remaining_ms: i32,
    return_step: i32,
    return_x: f32,
    return_y: f32,
    returned_px: f32,
    commanded_ms: i32,
    backlash_ms: i32,
    return_rates: Vec<f32>,
    max_return_ms: i32,
}

impl AxisWork {
    fn new(
        ra: bool,
        step_ms: i32,
        position_x: f32,
        position_y: f32,
        clearing_distance_px: f32,
    ) -> Self {
        Self {
            ra,
            x: 0.0,
            y: 0.0,
            total_ms: 0,
            count: 0,
            samples: vec![Sample {
                time_ms: 0,
                x: 0.0,
                y: 0.0,
            }],
            position_x,
            position_y,
            clearing_distance_px,
            step_ms,
            rate_px_per_ms: 0.0,
            unit_x: 0.0,
            unit_y: 0.0,
            north_unit_x: 0.0,
            north_unit_y: 0.0,
            travel_px: 0.0,
            residual_px: 0.0,
            remaining_ms: 0,
            return_step: 0,
            return_x: 0.0,
            return_y: 0.0,
            returned_px: 0.0,
            commanded_ms: 0,
            backlash_ms: 0,
            return_rates: Vec::new(),
            max_return_ms: 1,
        }
    }

    fn outward_shift(&mut self, distance: f32, shift: (f32, f32)) -> Result<bool, String> {
        self.x += shift.0;
        self.y += shift.1;
        self.total_ms += self.step_ms;
        self.count += 1;
        self.position_x += shift.0;
        self.position_y += shift.1;
        self.samples.push(Sample {
            time_ms: self.total_ms,
            x: self.x,
            y: self.y,
        });
        if self.x.hypot(self.y) < distance && self.count < MAX_AXIS_STEPS {
            return Ok(false);
        }
        let travel = self.x.hypot(self.y);
        if travel < distance {
            return Err("Insufficient calibration travel".into());
        }
        self.finish_outward(travel)?;
        Ok(true)
    }

    fn finish_outward(&mut self, travel: f32) -> Result<(), String> {
        let fit = &self.samples[1..];
        let mean_t = fit
            .iter()
            .map(|sample| f64::from(sample.time_ms))
            .sum::<f64>()
            / fit.len() as f64;
        let mean_x = fit.iter().map(|sample| f64::from(sample.x)).sum::<f64>() / fit.len() as f64;
        let mean_y = fit.iter().map(|sample| f64::from(sample.y)).sum::<f64>() / fit.len() as f64;
        let variance = fit
            .iter()
            .map(|sample| (f64::from(sample.time_ms) - mean_t).powi(2))
            .sum::<f64>();
        let vx = self.x / self.total_ms as f32;
        let vy = self.y / self.total_ms as f32;
        let fit_vx = if variance > 0.0 {
            (fit.iter()
                .map(|sample| (f64::from(sample.time_ms) - mean_t) * (f64::from(sample.x) - mean_x))
                .sum::<f64>()
                / variance) as f32
        } else {
            vx
        };
        let fit_vy = if variance > 0.0 {
            (fit.iter()
                .map(|sample| (f64::from(sample.time_ms) - mean_t) * (f64::from(sample.y) - mean_y))
                .sum::<f64>()
                / variance) as f32
        } else {
            vy
        };
        let residual = (fit
            .iter()
            .map(|sample| {
                let time_offset = f64::from(sample.time_ms) - mean_t;
                let x_residual = f64::from(sample.x) - mean_x - f64::from(fit_vx) * time_offset;
                let y_residual = f64::from(sample.y) - mean_y - f64::from(fit_vy) * time_offset;
                x_residual * x_residual + y_residual * y_residual
            })
            .sum::<f64>()
            / fit.len() as f64)
            .sqrt() as f32;
        let rate = vx.hypot(vy);
        if rate <= 0.0 || !rate.is_finite() {
            return Err("Invalid calibration rate".into());
        }
        self.rate_px_per_ms = rate;
        self.unit_x = vx / rate;
        self.unit_y = vy / rate;
        self.north_unit_x = if self.position_x.hypot(self.position_y) > 0.0 {
            self.position_x / self.position_x.hypot(self.position_y)
        } else {
            self.unit_x
        };
        self.north_unit_y = if self.position_x.hypot(self.position_y) > 0.0 {
            self.position_y / self.position_x.hypot(self.position_y)
        } else {
            self.unit_y
        };
        self.travel_px = travel;
        self.residual_px = residual;
        self.remaining_ms = self.total_ms;
        self.return_step = 0;
        self.max_return_ms = ((if self.ra { 20.0_f32 } else { 16.0_f32 }) / rate)
            .floor()
            .clamp(1.0, 5000.0) as i32;
        Ok(())
    }

    fn return_shift(&mut self, pulse_ms: i32, shift: (f32, f32)) -> (f32, f32, f32) {
        self.position_x += shift.0;
        self.position_y += shift.1;
        self.return_x += shift.0;
        self.return_y += shift.1;
        self.commanded_ms += pulse_ms;
        let projected = -(shift.0 * self.unit_x + shift.1 * self.unit_y);
        self.returned_px += projected;
        if projected >= self.rate_px_per_ms * pulse_ms as f32 * 0.65 {
            self.return_rates.push(projected / pulse_ms as f32);
            if self.return_rates.len() <= 3 {
                self.backlash_ms = round_positive(
                    self.commanded_ms as f32 - self.returned_px / self.rate_px_per_ms,
                )
                .max(0);
            }
        }
        self.remaining_ms -= pulse_ms;
        (
            self.position_x,
            self.position_y,
            self.position_x.hypot(self.position_y),
        )
    }

    fn finish_axis(&self, return_residual: f32, backlash_uncertain: bool) -> Axis {
        let mut backlash = if self.ra { 0 } else { self.backlash_ms };
        if !self.ra && backlash_uncertain {
            backlash = 0;
        }
        Axis {
            x_per_ms: self.x / self.total_ms as f32,
            y_per_ms: self.y / self.total_ms as f32,
            steps: self.count,
            travel_px: self.travel_px,
            backlash_ms: backlash,
            residual_px: self.residual_px,
            return_residual_px: return_residual,
        }
    }
}

struct ClearWork {
    pulse_ms: i32,
    commanded_ms: i32,
    total_x: f32,
    total_y: f32,
    block_x: f32,
    block_y: f32,
    block_ms: i32,
    previous: Option<(f32, f32)>,
    accepted: i32,
    index: usize,
    travel_limit: f32,
}

impl ClearWork {
    fn new(config: CalibrationConfig) -> Result<Self, String> {
        Ok(Self {
            pulse_ms: config.pulse_ms()?.min(100),
            commanded_ms: 0,
            total_x: 0.0,
            total_y: 0.0,
            block_x: 0.0,
            block_y: 0.0,
            block_ms: 0,
            previous: None,
            accepted: 0,
            index: 0,
            travel_limit: 3.0_f32.max(config.distance_px / 2.0),
        })
    }
}

enum SessionState {
    NotStarted,
    RaOutward,
    RaReturn,
    DecClear,
    DecOutward,
    DecReturn,
    DecNudge { next_index: i32 },
    Complete,
}

pub struct CalibrationSession {
    config: CalibrationConfig,
    stars: Vec<Star>,
    state: SessionState,
    work: Option<AxisWork>,
    clear: Option<ClearWork>,
    ra_axis: Option<Axis>,
    advisories: Vec<i32>,
}

impl CalibrationSession {
    pub fn new(config: CalibrationConfig) -> Result<Self, String> {
        config.pulse_ms()?;
        Ok(Self {
            config,
            stars: Vec::new(),
            state: SessionState::NotStarted,
            work: None,
            clear: None,
            ra_axis: None,
            advisories: Vec::new(),
        })
    }

    pub fn start(&mut self, stars: Vec<Star>) -> Result<CalibrationAction, String> {
        if !matches!(self.state, SessionState::NotStarted) {
            return Err("Calibration session has already started".into());
        }
        if stars.is_empty() {
            return Err("No usable calibration stars".into());
        }
        self.stars = stars;
        let work = AxisWork::new(true, self.config.pulse_ms()?, 0.0, 0.0, 0.0);
        self.work = Some(work);
        self.state = SessionState::RaOutward;
        Ok(CalibrationAction::Pulse {
            direction: DIRECTION_WEST,
            pulse_ms: self.config.pulse_ms()?,
            progress: None,
        })
    }

    pub fn advance(&mut self, next_stars: Vec<Star>) -> Result<CalibrationAction, String> {
        let shift = match_shift(&self.stars, &next_stars, None)
            .ok_or_else(|| "Calibration star lost".to_string())?;
        self.stars = next_stars;
        match std::mem::replace(&mut self.state, SessionState::Complete) {
            SessionState::RaOutward => self.outward(shift, true),
            SessionState::RaReturn => self.return_shift(shift, true),
            SessionState::DecClear => self.clear_shift(shift),
            SessionState::DecOutward => self.outward(shift, false),
            SessionState::DecReturn => self.return_shift(shift, false),
            SessionState::DecNudge { next_index } => self.nudge_shift(shift, next_index),
            SessionState::Complete => Err("Calibration is already complete".into()),
            SessionState::NotStarted => Err("Calibration session has not started".into()),
        }
    }

    fn outward(&mut self, shift: (f32, f32), ra: bool) -> Result<CalibrationAction, String> {
        let work = self.work.as_mut().expect("axis work exists");
        let step = work.count + 1;
        let finished = work.outward_shift(self.config.distance_px, shift)?;
        let progress = CalibrationProgress {
            phase: if ra { PHASE_WEST } else { PHASE_NORTH },
            step,
            distance_px: work.position_x.hypot(work.position_y),
            x_px: work.position_x,
            y_px: work.position_y,
            pulse_ms: work.step_ms,
        };
        let count = work.count;
        let residual = work.residual_px;
        let travel = work.travel_px;
        let next_pulse = work.remaining_ms.min(work.max_return_ms);
        if !finished {
            self.state = if ra {
                SessionState::RaOutward
            } else {
                SessionState::DecOutward
            };
            return Ok(CalibrationAction::Pulse {
                direction: if ra { DIRECTION_WEST } else { DIRECTION_NORTH },
                pulse_ms: work.step_ms,
                progress: Some(progress),
            });
        }
        if count < 4 {
            self.add_advisory(ADVISORY_TOO_FEW_STEPS);
        }
        if residual > 0.75_f32.max(travel * 0.1) {
            self.add_advisory(ADVISORY_FIT_RESIDUAL);
        }
        self.state = if ra {
            SessionState::RaReturn
        } else {
            SessionState::DecReturn
        };
        Ok(CalibrationAction::Pulse {
            direction: if ra { DIRECTION_EAST } else { DIRECTION_SOUTH },
            pulse_ms: next_pulse,
            progress: Some(progress),
        })
    }

    fn return_shift(&mut self, shift: (f32, f32), ra: bool) -> Result<CalibrationAction, String> {
        let work = self.work.as_mut().expect("axis work exists");
        let pulse_ms = work.remaining_ms.min(work.max_return_ms);
        let (position_x, position_y, distance) = work.return_shift(pulse_ms, shift);
        let progress = CalibrationProgress {
            phase: if ra { PHASE_EAST } else { PHASE_SOUTH },
            step: work.return_step + 1,
            distance_px: distance,
            x_px: position_x,
            y_px: position_y,
            pulse_ms,
        };
        work.return_step += 1;
        let should_continue =
            work.returned_px < work.travel_px + work.clearing_distance_px && work.remaining_ms > 0;
        let next_pulse = work.remaining_ms.min(work.max_return_ms);
        if should_continue {
            self.state = if ra {
                SessionState::RaReturn
            } else {
                SessionState::DecReturn
            };
            return Ok(CalibrationAction::Pulse {
                direction: if ra { DIRECTION_EAST } else { DIRECTION_SOUTH },
                pulse_ms: next_pulse,
                progress: Some(progress),
            });
        }
        self.finish_return(progress, ra)
    }

    fn finish_return(
        &mut self,
        progress: CalibrationProgress,
        ra: bool,
    ) -> Result<CalibrationAction, String> {
        if ra {
            let work = self.work.as_mut().expect("axis work exists");
            let reverse_distance = work.return_x.hypot(work.return_y);
            let reverse_cosine = if reverse_distance > 0.0 {
                -(work.return_x * work.unit_x + work.return_y * work.unit_y) / reverse_distance
            } else {
                0.0
            };
            let return_residual = work.position_x.hypot(work.position_y);
            let reverse_response = work.returned_px < work.travel_px * 0.25
                || reverse_cosine < 30.0_f32.to_radians().cos();
            let return_offset = return_residual > 2.0;
            let axis = work.finish_axis(return_residual, false);
            if reverse_response {
                self.add_advisory(ADVISORY_REVERSE_RESPONSE);
            }
            if return_offset {
                self.add_advisory(ADVISORY_RA_RETURN_OFFSET);
            }
            self.ra_axis = Some(axis);
            self.work = None;
            self.begin_clear()?;
            return Ok(CalibrationAction::Pulse {
                direction: DIRECTION_NORTH,
                pulse_ms: self.clear.as_ref().expect("clear work exists").pulse_ms,
                progress: Some(progress),
            });
        }
        self.state = SessionState::DecNudge { next_index: 1 };
        self.next_nudge(progress)
    }

    fn begin_clear(&mut self) -> Result<(), String> {
        self.clear = Some(ClearWork::new(self.config)?);
        self.state = SessionState::DecClear;
        Ok(())
    }

    fn clear_shift(&mut self, shift: (f32, f32)) -> Result<CalibrationAction, String> {
        let clear = self.clear.as_mut().expect("clear work exists");
        let duration = clear
            .pulse_ms
            .min(MAX_CLEARING_MS.saturating_sub(clear.commanded_ms));
        clear.commanded_ms += duration;
        clear.total_x += shift.0;
        clear.total_y += shift.1;
        clear.index += 1;
        let travel = clear.total_x.hypot(clear.total_y);
        let progress = CalibrationProgress {
            phase: PHASE_CLEAR_NORTH,
            step: clear.index as i32,
            distance_px: travel,
            x_px: clear.total_x,
            y_px: clear.total_y,
            pulse_ms: duration,
        };
        if travel > clear.travel_limit {
            return Err(format!(
                "Backlash clearing moved too far: {travel} px (limit {} px)",
                clear.travel_limit
            ));
        }
        clear.block_x += shift.0;
        clear.block_y += shift.1;
        clear.block_ms += duration;
        let block_length = clear.block_x.hypot(clear.block_y);
        if block_length >= 0.5 {
            let aligned = clear.previous.is_none_or(|(previous_x, previous_y)| {
                clear.block_x * previous_x + clear.block_y * previous_y
                    >= 0.8 * block_length * previous_x.hypot(previous_y)
            });
            clear.accepted = if aligned { clear.accepted + 1 } else { 1 };
            if clear.accepted >= 3 {
                let total_x = clear.total_x;
                let total_y = clear.total_y;
                self.clear = None;
                self.work = Some(AxisWork::new(
                    false,
                    self.config.pulse_ms()?,
                    total_x,
                    total_y,
                    total_x.hypot(total_y),
                ));
                self.state = SessionState::DecOutward;
                return Ok(CalibrationAction::Pulse {
                    direction: DIRECTION_NORTH,
                    pulse_ms: self.config.pulse_ms()?,
                    progress: Some(progress),
                });
            }
            let probe_rate = (block_length / clear.block_ms as f32)
                .max(shift.0.hypot(shift.1) / duration as f32);
            clear.pulse_ms = (1.0 / probe_rate).ceil().clamp(50.0, 500.0) as i32;
            clear.previous = Some((clear.block_x, clear.block_y));
            clear.block_x = 0.0;
            clear.block_y = 0.0;
            clear.block_ms = 0;
        } else {
            clear.pulse_ms = (clear.pulse_ms * 2).min(500);
        }
        if clear.commanded_ms >= MAX_CLEARING_MS || clear.index >= MAX_CLEAR_STEPS {
            return Err("No consistent motion while clearing backlash".into());
        }
        self.state = SessionState::DecClear;
        Ok(CalibrationAction::Pulse {
            direction: DIRECTION_NORTH,
            pulse_ms: clear
                .pulse_ms
                .min(MAX_CLEARING_MS.saturating_sub(clear.commanded_ms)),
            progress: Some(progress),
        })
    }

    fn next_nudge(&mut self, progress: CalibrationProgress) -> Result<CalibrationAction, String> {
        let SessionState::DecNudge { next_index } = self.state else {
            return Err("Calibration nudge state is invalid".into());
        };
        if next_index > 4 {
            return self.finish_dec(progress);
        }
        let work = self.work.as_ref().expect("axis work exists");
        let distance = work.position_x.hypot(work.position_y);
        let cos_north = if distance > 0.0 {
            (work.position_x * work.north_unit_x + work.position_y * work.north_unit_y) / distance
        } else {
            0.0
        };
        let west = self.ra_axis.expect("RA axis exists");
        let cross = west.x_per_ms * work.unit_y - west.y_per_ms * work.unit_x;
        let dec_distance = if cross.abs() > 1.0e-9 {
            (west.x_per_ms * work.position_y - west.y_per_ms * work.position_x) / cross
        } else {
            0.0
        };
        if distance <= 2.0
            || distance >= work.travel_px + work.clearing_distance_px
            || cos_north <= 40.0_f32.to_radians().cos()
            || dec_distance <= 0.0
            || work.returned_px <= 0.0
        {
            return self.finish_dec(progress);
        }
        let pulse_ms = (dec_distance.min(20.0) / work.rate_px_per_ms)
            .floor()
            .min(work.step_ms as f32) as i32;
        if pulse_ms <= 0 {
            return self.finish_dec(progress);
        }
        Ok(CalibrationAction::Pulse {
            direction: DIRECTION_SOUTH,
            pulse_ms,
            progress: Some(progress),
        })
    }

    fn nudge_shift(
        &mut self,
        shift: (f32, f32),
        current_index: i32,
    ) -> Result<CalibrationAction, String> {
        let work = self.work.as_mut().expect("axis work exists");
        let pulse_ms = {
            // The nudge action's duration is the minimum of the computed nudge and the
            // formal axis step. Recompute it from the state used to issue the action.
            let distance = work.position_x.hypot(work.position_y);
            let west = self.ra_axis.expect("RA axis exists");
            let cross = west.x_per_ms * work.unit_y - west.y_per_ms * work.unit_x;
            let dec_distance = if cross.abs() > 1.0e-9 {
                (west.x_per_ms * work.position_y - west.y_per_ms * work.position_x) / cross
            } else {
                0.0
            };
            let _ = distance;
            (dec_distance.min(20.0) / work.rate_px_per_ms)
                .floor()
                .min(work.step_ms as f32) as i32
        };
        let (position_x, position_y, distance) = work.return_shift(pulse_ms, shift);
        let progress = CalibrationProgress {
            phase: PHASE_NUDGE_SOUTH,
            step: current_index,
            distance_px: distance,
            x_px: position_x,
            y_px: position_y,
            pulse_ms,
        };
        self.state = SessionState::DecNudge {
            next_index: current_index + 1,
        };
        self.next_nudge(progress)
    }

    fn finish_dec(&mut self, progress: CalibrationProgress) -> Result<CalibrationAction, String> {
        let work = self.work.as_ref().expect("axis work exists");
        let reverse_distance = work.return_x.hypot(work.return_y);
        let reverse_cosine = if reverse_distance > 0.0 {
            -(work.return_x * work.unit_x + work.return_y * work.unit_y) / reverse_distance
        } else {
            0.0
        };
        let return_residual = work.position_x.hypot(work.position_y);
        let reverse_rate_ratio = if work.return_rates.is_empty() {
            0.0
        } else {
            let mut rates = work.return_rates.clone();
            rates.sort_by(|left, right| left.total_cmp(right));
            rates[rates.len() / 2] / work.rate_px_per_ms
        };
        let uncertain = self.advisories.contains(&ADVISORY_BACKLASH_UNCERTAIN)
            || work.return_rates.is_empty()
            || !(0.8..=1.25).contains(&reverse_rate_ratio)
            || reverse_cosine < 0.95;
        let reverse_response = work.returned_px < work.travel_px * 0.25
            || reverse_cosine < 30.0_f32.to_radians().cos();
        let return_offset = return_residual > 2.0;
        let north = work.finish_axis(return_residual, uncertain);
        if reverse_response {
            self.add_advisory(ADVISORY_REVERSE_RESPONSE);
        }
        if return_offset {
            self.add_advisory(ADVISORY_DEC_RETURN_OFFSET);
        }
        if uncertain {
            self.add_advisory(ADVISORY_BACKLASH_UNCERTAIN);
        }
        let west = self.ra_axis.expect("RA axis exists");
        let east_rate = west.x_per_ms.hypot(west.y_per_ms);
        let north_rate = north.x_per_ms.hypot(north.y_per_ms);
        if east_rate <= 0.0
            || north_rate <= 0.0
            || !east_rate.is_finite()
            || !north_rate.is_finite()
        {
            return Err("Calibration axes are degenerate".into());
        }
        let calibration = Calibration {
            east_x_per_ms: -west.x_per_ms,
            east_y_per_ms: -west.y_per_ms,
            north_x_per_ms: north.x_per_ms,
            north_y_per_ms: north.y_per_ms,
            dec_backlash_ms: north.backlash_ms,
        };
        if project_error(calibration, 0.0, 0.0).is_none() {
            return Err("Calibration axes are degenerate".into());
        }
        let cosine = (west.x_per_ms * north.x_per_ms + west.y_per_ms * north.y_per_ms).abs()
            / (east_rate * north_rate);
        if cosine > 12.5_f32.to_radians().sin() {
            self.add_advisory(ADVISORY_AXIS_ANGLE);
        }
        self.state = SessionState::Complete;
        Ok(CalibrationAction::Complete {
            outcome: CalibrationOutcome {
                calibration,
                pulse_ms: self.config.pulse_ms()?,
                east_steps: west.steps,
                north_steps: north.steps,
                east_travel_px: west.travel_px,
                north_travel_px: north.travel_px,
                ra_return_residual_px: west.return_residual_px,
                dec_return_residual_px: north.return_residual_px,
                fit_residual_px: west.residual_px.max(north.residual_px),
                advisories: self.advisories.clone(),
            },
            progress,
        })
    }

    fn add_advisory(&mut self, advisory: i32) {
        if !self.advisories.contains(&advisory) {
            self.advisories.push(advisory);
        }
    }
}

fn round_positive(value: f32) -> i32 {
    (value + 0.5).floor() as i32
}

#[allow(dead_code)]
fn _direction_codes() -> [i32; 4] {
    [
        DIRECTION_NORTH,
        DIRECTION_SOUTH,
        DIRECTION_EAST,
        DIRECTION_WEST,
    ]
}
