pub const NORTH: i32 = 0;
pub const SOUTH: i32 = 1;

#[derive(Default)]
pub struct BacklashCompensation {
    last_direction: Option<i32>,
}

impl BacklashCompensation {
    pub fn reset(&mut self) {
        self.last_direction = None;
    }

    pub fn accepted(&mut self, direction: i32) -> Result<(), String> {
        if direction != NORTH && direction != SOUTH {
            return Err("Guide backlash direction must be DEC".into());
        }
        self.last_direction = Some(direction);
        Ok(())
    }

    pub fn pulse(
        &self,
        base_ms: i32,
        direction: Option<i32>,
        backlash_ms: i32,
        enabled: bool,
    ) -> i32 {
        let Some(direction) = direction else {
            return 0;
        };
        if base_ms <= 0 {
            return 0;
        }
        let extra =
            if enabled && self.last_direction.is_some() && self.last_direction != Some(direction) {
                backlash_ms.clamp(0, 2000)
            } else {
                0
            };
        base_ms.clamp(0, 5000).saturating_add(extra).min(5000)
    }
}

#[cfg(test)]
mod tests {
    use super::{BacklashCompensation, NORTH, SOUTH};

    #[test]
    fn reversal_adds_backlash_until_the_mount_accepts_the_new_direction() {
        let mut backlash = BacklashCompensation::default();
        backlash.accepted(SOUTH).unwrap();
        assert_eq!(1600, backlash.pulse(100, Some(NORTH), 1500, true));
        assert_eq!(1600, backlash.pulse(100, Some(NORTH), 1500, true));
        backlash.accepted(NORTH).unwrap();
        assert_eq!(100, backlash.pulse(100, Some(NORTH), 1500, true));
        assert_eq!(1600, backlash.pulse(100, Some(SOUTH), 1500, true));
    }
}
