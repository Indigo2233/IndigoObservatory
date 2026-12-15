use std::collections::VecDeque;

pub struct MassChecker {
    samples: VecDeque<(i64, f64)>,
    high: f64,
    low: f64,
    exposure: i32,
    automatic: bool,
}

impl Default for MassChecker {
    fn default() -> Self {
        Self {
            samples: VecDeque::with_capacity(64),
            high: 0.0,
            low: 9.0e99,
            exposure: 0,
            automatic: false,
        }
    }
}

impl MassChecker {
    pub fn reset(&mut self) {
        self.samples.clear();
        self.high = 0.0;
        self.low = 9.0e99;
    }

    pub fn set_exposure(&mut self, milliseconds: i32, auto_exposure: bool) -> Result<(), String> {
        if milliseconds <= 0 {
            return Err("Invalid guide exposure duration".into());
        }
        if auto_exposure != self.automatic {
            self.automatic = auto_exposure;
            self.exposure = milliseconds;
            self.reset();
        } else if milliseconds != self.exposure {
            self.exposure = milliseconds;
            if !self.automatic {
                self.reset();
            }
        }
        Ok(())
    }

    pub fn append(&mut self, mass: f64, now_ms: i64) {
        let oldest = now_ms.saturating_sub(45_000);
        while self
            .samples
            .front()
            .is_some_and(|(timestamp, _)| *timestamp < oldest)
        {
            self.samples.pop_front();
        }
        self.samples.push_back((now_ms, self.adjusted(mass)));
    }

    pub fn check_mass(&mut self, mass: f64, threshold: f64) -> (bool, [f64; 4]) {
        let mut limits = [f64::NAN; 4];
        if self.samples.len() < 5 {
            return (false, limits);
        }
        let mut values: Vec<f64> = self.samples.iter().map(|(_, mass)| *mass).collect();
        values.sort_by(|left, right| left.total_cmp(right));
        let median = values[values.len() / 2];
        if median > self.high {
            self.high = median;
        }
        if median < self.low {
            self.low = median;
        }
        self.low += 0.05 * (median - self.low);
        limits[0] = self.low * (1.0 - threshold);
        limits[1] = median;
        limits[2] = self.high * (1.0 + threshold);
        limits[3] = median * (1.0 + 2.0 * threshold);
        let value = self.adjusted(mass);
        let reject = value < limits[0] || value > limits[2] || value > limits[3];
        if reject && self.automatic {
            for limit in &mut limits {
                *limit *= f64::from(self.exposure);
            }
        }
        (reject, limits)
    }

    fn adjusted(&self, mass: f64) -> f64 {
        if self.automatic {
            mass / f64::from(self.exposure)
        } else {
            mass
        }
    }
}

#[cfg(test)]
mod tests {
    use super::MassChecker;

    #[test]
    fn a_sustained_cloud_drop_can_enter_history_after_a_rejection() {
        let mut checker = MassChecker::default();
        checker.set_exposure(1000, false).unwrap();
        for index in 0..6 {
            let (rejected, _) = checker.check_mass(100.0, 0.5);
            assert!(!rejected);
            checker.append(100.0, index * 1000);
        }
        assert!(checker.check_mass(20.0, 0.5).0);
    }

    #[test]
    fn automatic_exposure_scales_reported_limits() {
        let mut checker = MassChecker::default();
        checker.set_exposure(1000, true).unwrap();
        for index in 0..6 {
            checker.append(100.0 * 1000.0, index * 1000);
        }
        let (rejected, limits) = checker.check_mass(50_000.0, 0.5);
        assert!(!rejected);
        assert!(limits.iter().all(|value| value.is_finite()));
    }
}
