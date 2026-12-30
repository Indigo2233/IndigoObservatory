use crate::astro::normalize_signed_degrees;
use serde_json::{Value, json};
use std::ops::RangeBounds;

// AuxiliaryPushToScreen and VerificationPolicy use these bounds for new optical evidence.
const MAX_MOTION_DEG: f64 = 0.02;
const MAX_CLOCK_MS: u64 = 15_000;
const SKY_MOTION_DEG_PER_SEC: f64 = 0.0042;
// Offset-only corrections stay local. A larger move requires a new explicit slew.
const MAX_CORRECTION_DEG: f64 = 5.0;

fn number(input: &Value, key: &str, range: impl RangeBounds<f64>) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|n| n.is_finite() && range.contains(n))
        .ok_or_else(|| format!("missing or invalid {key}"))
}

#[derive(Clone, Copy)]
struct Direction {
    ra_hours: f64,
    dec_deg: f64,
}

impl Direction {
    fn read(input: &Value) -> Result<Self, String> {
        Ok(Self {
            ra_hours: number(input, "raHours", 0.0..24.0)?,
            dec_deg: number(input, "decDeg", -90.0..=90.0)?,
        })
    }

    fn delta_ra_deg(self, to: Self) -> f64 {
        normalize_signed_degrees((to.ra_hours - self.ra_hours) * 15.0)
    }

    // Great-circle distance stays well-conditioned for small residuals and polar fields.
    fn separation_deg(self, to: Self) -> f64 {
        let (a_sin, a_cos) = self.dec_deg.to_radians().sin_cos();
        let (b_sin, b_cos) = to.dec_deg.to_radians().sin_cos();
        let (sin_ra, cos_ra) = self.delta_ra_deg(to).to_radians().sin_cos();
        let east = b_cos * sin_ra;
        let north = a_cos * b_sin - a_sin * b_cos * cos_ra;
        let dot = a_sin * b_sin + a_cos * b_cos * cos_ra;
        east.hypot(north).atan2(dot).to_degrees()
    }
}

fn acceptance_arcmin(input: &Value) -> Result<f64, String> {
    match (input.get("toleranceArcmin"), input.get("eyepieceFovDeg")) {
        (Some(_), None) => number(input, "toleranceArcmin", 1.0..=30.0),
        (None, Some(_)) => {
            // VerificationField.contains uses the inner quarter of the diameter for a
            // fresh fix. Its wider hysteresis band only maintains a prior verification.
            let diameter = number(input, "eyepieceFovDeg", f64::MIN_POSITIVE..180.0)?;
            Ok(diameter * 0.25 * 60.0)
        }
        _ => Err("expected exactly one centering goal".into()),
    }
}

fn uncertainty_deg(input: &Value) -> Result<f64, String> {
    // The projected estimate already includes calibration, remount and absolute WCS.
    let estimate = number(input, "estimateErrorDeg", f64::MIN_POSITIVE..=180.0)?;
    let stability = number(input, "stabilityErrorDeg", 0.0..=MAX_MOTION_DEG)?;
    let ephemeris = number(input, "ephemerisErrorDeg", 0.0..=180.0)?;
    let clock_ms = input
        .get("clockUncertaintyMs")
        .and_then(Value::as_u64)
        .filter(|&ms| ms <= MAX_CLOCK_MS)
        .ok_or_else(|| "missing or invalid clockUncertaintyMs".to_string())?;
    // Raw stability subtracts the expected sky drift of a stationary camera.
    // Include subsequent solve/readback delay when comparing an untracked axis.
    let age_ms = input
        .get("untrackedAgeMs")
        .and_then(Value::as_u64)
        .filter(|&ms| ms <= 10_000)
        .ok_or_else(|| "missing or invalid untrackedAgeMs".to_string())?;
    Ok(estimate
        + stability
        + ephemeris
        + (clock_ms + age_ms) as f64 * SKY_MOTION_DEG_PER_SEC / 1000.0)
}

fn corrective_command(
    axis: Direction,
    mount: Direction,
    slew_target: Direction,
    uncertainty_deg: f64,
) -> Option<Direction> {
    let delta_ra_deg = axis.delta_ra_deg(slew_target);
    let delta_dec_deg = slew_target.dec_deg - axis.dec_deg;
    let ra_hours = (mount.ra_hours + delta_ra_deg / 15.0).rem_euclid(24.0);
    let command = Direction {
        // A negative sub-ulp remainder can round to the divisor.
        ra_hours: if ra_hours == 24.0 { 0.0 } else { ra_hours },
        dec_deg: mount.dec_deg + delta_dec_deg,
    };
    // A short sky arc can still demand a large RA-axis move. Never clamp through a
    // pole or use an RA offset when the error region includes a pole.
    if [axis, mount, slew_target, command]
        .iter()
        .any(|p| p.dec_deg.abs() + uncertainty_deg >= 90.0)
        // Near a pole, nearby sky positions can have opposite declination directions.
        || axis.delta_ra_deg(mount).abs() > MAX_CORRECTION_DEG
        || delta_ra_deg.abs() > MAX_CORRECTION_DEG
        || delta_dec_deg.abs() > MAX_CORRECTION_DEG
        || axis.separation_deg(slew_target) > MAX_CORRECTION_DEG
        || mount.separation_deg(command) > MAX_CORRECTION_DEG
    {
        return None;
    }
    Some(command)
}

pub(crate) fn assess_auxiliary_centering(input: &Value) -> Result<Value, String> {
    let axis = Direction::read(&input["projectedAxis"])?;
    let target = Direction::read(&input["target"])?;
    let mount = Direction::read(&input["mount"])?;
    let slew_target = Direction::read(&input["slewTarget"])?;
    let limit = acceptance_arcmin(input)?;
    let uncertainty = uncertainty_deg(input)?;
    let uncertainty_arcmin = uncertainty * 60.0;
    let residual_deg = axis.separation_deg(target);
    let residual_arcmin = residual_deg * 60.0;
    let upper = residual_arcmin + uncertainty_arcmin;

    let previous_upper = match input.get("previousResidualArcmin") {
        Some(_) => {
            let previous = number(input, "previousResidualArcmin", 0.0..=10_800.0)?;
            let error = match input.get("previousUncertaintyArcmin") {
                Some(_) => number(input, "previousUncertaintyArcmin", 0.0..=10_800.0)?,
                None => uncertainty_arcmin,
            };
            Some(previous + error)
        }
        None if input.get("previousUncertaintyArcmin").is_some() => {
            return Err("missing previousResidualArcmin".into());
        }
        None => None,
    };

    let (decision, command) = if mount.separation_deg(axis) > MAX_CORRECTION_DEG
        || target.separation_deg(slew_target) > MAX_CORRECTION_DEG
    {
        ("UNSAFE", None)
    } else if upper <= limit {
        ("SUCCESS", None)
    } else if uncertainty_arcmin >= limit {
        ("INSUFFICIENT", None)
    } else if previous_upper.is_some_and(|prior| residual_arcmin - uncertainty_arcmin > prior) {
        // Stop when even the closest plausible new position is worse than the old bound.
        ("DIVERGED", None)
    } else if residual_deg <= MAX_CORRECTION_DEG
        && let Some(command) = corrective_command(axis, mount, slew_target, uncertainty)
    {
        (
            "CORRECT",
            Some(json!({"raHours": command.ra_hours, "decDeg": command.dec_deg})),
        )
    } else {
        ("UNSAFE", None)
    };

    Ok(json!({
        "decision": decision,
        "residualArcmin": residual_arcmin,
        "uncertaintyArcmin": uncertainty_arcmin,
        "upperBoundArcmin": upper,
        "command": command
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn coords(ra_hours: f64, dec_deg: f64) -> Value {
        json!({"raHours": ra_hours, "decDeg": dec_deg})
    }

    fn sample() -> Value {
        // A guide image centered on the target, with the calibrated main axis 30' south.
        // The four independent error contributions add up to 0.1° (6').
        json!({
            "target": coords(8.0, 0.0),
            "slewTarget": coords(8.0, 0.0),
            "projectedAxis": coords(8.0, -0.5),
            "mount": coords(8.02, 0.1),
            "estimateErrorDeg": 0.08,
            "stabilityErrorDeg": 0.01,
            "ephemerisErrorDeg": 0.0058,
            "clockUncertaintyMs": 1000,
            "untrackedAgeMs": 0,
            "eyepieceFovDeg": 1.0
        })
    }

    fn assess(request: &Value, decision: &str) -> Value {
        let result = crate::dispatch("pointing.assessAuxiliaryCentering", request).unwrap();
        assert_eq!(result["decision"], decision, "{result}");
        assert_eq!(result["command"].is_object(), decision == "CORRECT");
        result
    }

    fn close(actual: &Value, expected: f64) {
        assert!(
            (actual.as_f64().unwrap() - expected).abs() < 1e-9,
            "expected {expected}, got {actual}"
        );
    }

    #[test]
    fn corrects_projected_axis_relative_to_readback_and_stops_on_fresh_aligned_axis() {
        let mut input = sample();
        let first = assess(&input, "CORRECT");
        close(&first["residualArcmin"], 30.0);
        close(&first["command"]["raHours"], 8.02);
        close(&first["command"]["decDeg"], 0.6);

        input["previousResidualArcmin"] = first["residualArcmin"].clone();
        input["previousUncertaintyArcmin"] = first["uncertaintyArcmin"].clone();
        input["mount"] = coords(8.02, 0.6);
        input["projectedAxis"] = coords(8.0, 0.0);
        let second = assess(&input, "SUCCESS");
        close(&second["residualArcmin"], 0.0);
    }

    #[test]
    fn eyepiece_containment_and_precision_use_distinct_limits_and_the_full_budget() {
        let mut input = sample();
        input["projectedAxis"] = coords(8.0, -2.0 / 60.0);
        let result = assess(&input, "SUCCESS");
        close(&result["residualArcmin"], 2.0);
        close(&result["uncertaintyArcmin"], 6.0);
        close(&result["upperBoundArcmin"], 8.0);

        // 30' field diameter permits only 7.5' on a fresh verification.
        input["eyepieceFovDeg"] = json!(0.5);
        assess(&input, "CORRECT");
        input.as_object_mut().unwrap().remove("eyepieceFovDeg");
        input["toleranceArcmin"] = json!(1.0);
        assess(&input, "INSUFFICIENT");
        input["toleranceArcmin"] = json!(7.0);
        assess(&input, "CORRECT");
        input["toleranceArcmin"] = json!(30.0);
        assess(&input, "SUCCESS");
    }

    #[test]
    fn untracked_readback_delay_can_invalidate_both_arrival_and_correction() {
        let mut input = sample();
        input.as_object_mut().unwrap().remove("eyepieceFovDeg");
        input["toleranceArcmin"] = json!(7.0);
        input["untrackedAgeMs"] = json!(6000);
        let result = assess(&input, "INSUFFICIENT");
        close(&result["uncertaintyArcmin"], 7.512);
        input["projectedAxis"] = coords(8.0, 0.0);
        assess(&input, "INSUFFICIENT");
        input["untrackedAgeMs"] = json!(1000);
        close(&assess(&input, "SUCCESS")["uncertaintyArcmin"], 6.252);
    }

    #[test]
    fn accepts_the_exact_requested_bound_without_relaxing_it() {
        let mut input = sample();
        input["projectedAxis"] = coords(8.0, 0.0);
        input.as_object_mut().unwrap().remove("eyepieceFovDeg");
        input["toleranceArcmin"] = json!(6.0);
        assess(&input, "SUCCESS");
        input["clockUncertaintyMs"] = json!(1001);
        assess(&input, "INSUFFICIENT");
    }

    #[test]
    fn crosses_zero_hours_in_both_directions_and_updates_only_the_slew_target() {
        for (from, to, readback, now, expected) in [
            (23.99, 0.01, 23.995, 0.011, 0.016),
            (0.01, 23.99, 0.005, 23.989, 23.984),
        ] {
            let mut input = sample();
            input["target"] = coords(to, 0.0);
            input["projectedAxis"] = coords(from, 0.0);
            input["mount"] = coords(readback, 0.0);
            input["slewTarget"] = coords(now, -0.01);
            let result = assess(&input, "CORRECT");
            close(&result["residualArcmin"], 18.0);
            close(&result["command"]["raHours"], expected);
            close(&result["command"]["decDeg"], -0.01);
        }
    }

    #[test]
    fn distinguishes_worsening_from_overlapping_error_intervals() {
        let mut input = sample();
        input["previousResidualArcmin"] = json!(20.0);
        input["previousUncertaintyArcmin"] = json!(5.0);
        assess(&input, "CORRECT");
        input["previousUncertaintyArcmin"] = json!(3.0);
        assess(&input, "DIVERGED");
    }

    #[test]
    fn polar_distance_is_a_sky_arc_but_long_axis_slews_and_pole_crossings_are_rejected() {
        let mut input = sample();
        for sign in [-1.0, 1.0] {
            input["mount"] = coords(8.0, sign * 89.9);
            input["projectedAxis"] = coords(8.0, sign * 89.9);
            input["target"] = coords(20.0, sign * 89.9);
            input["slewTarget"] = input["target"].clone();
            input["eyepieceFovDeg"] = json!(1.0);
            let result = assess(&input, "UNSAFE");
            close(&result["residualArcmin"], 12.0);
            input["eyepieceFovDeg"] = json!(2.0);
            assess(&input, "SUCCESS");

            input["projectedAxis"] = coords(8.0, sign * 87.0);
            input["target"] = coords(8.0, sign * 88.0);
            input["slewTarget"] = input["target"].clone();
            input["mount"] = coords(8.0, sign * 89.5);
            assess(&input, "UNSAFE");
        }
    }

    #[test]
    fn nearby_polar_readback_must_not_reverse_the_declination_correction() {
        let mut input = sample();
        input["projectedAxis"] = coords(8.0, 89.0);
        input["target"] = coords(8.0, 88.5);
        input["slewTarget"] = input["target"].clone();
        // Two degrees on the sky, but the mount's local north points the other way.
        input["mount"] = coords(20.0, 89.0);
        assess(&input, "UNSAFE");
        input["mount"] = coords(8.0, 89.0);
        let result = assess(&input, "CORRECT");
        close(&result["command"]["decDeg"], 88.5);
    }

    #[test]
    fn rejects_inconsistent_readback_unbounded_slew_or_stale_target() {
        for (key, bad) in [
            ("mount", coords(15.0, 0.0)),
            ("slewTarget", coords(8.0, -6.0)),
            ("projectedAxis", coords(8.0, -7.0)),
        ] {
            let mut input = sample();
            input[key] = bad;
            assess(&input, "UNSAFE");
        }
    }

    #[test]
    fn rejects_missing_or_invalid_evidence_and_ambiguous_goals() {
        let mut input = sample();
        for key in ["target", "projectedAxis", "mount", "slewTarget"] {
            for invalid in [coords(24.0, 0.0), coords(-1.0, 0.0), coords(0.0, 90.1)] {
                let mut invalid_input = input.clone();
                invalid_input[key] = invalid;
                assert!(assess_auxiliary_centering(&invalid_input).is_err(), "{key}");
            }
        }
        for (key, bad) in [
            ("estimateErrorDeg", json!(0.0)),
            ("stabilityErrorDeg", json!(-0.01)),
            ("stabilityErrorDeg", json!(0.0201)),
            ("ephemerisErrorDeg", json!(-0.1)),
            ("ephemerisErrorDeg", Value::Null),
            ("clockUncertaintyMs", json!(-1)),
            ("clockUncertaintyMs", json!(15_001)),
            ("untrackedAgeMs", json!(-1)),
            ("untrackedAgeMs", json!(10_001)),
            ("untrackedAgeMs", Value::Null),
            ("previousResidualArcmin", json!(-1.0)),
            ("previousUncertaintyArcmin", json!(1.0)),
            ("toleranceArcmin", json!(1.0)),
            ("eyepieceFovDeg", json!(0.0)),
            ("eyepieceFovDeg", json!(180.0)),
        ] {
            let mut invalid_input = input.clone();
            invalid_input[key] = bad;
            assert!(assess_auxiliary_centering(&invalid_input).is_err(), "{key}");
        }
        input.as_object_mut().unwrap().remove("eyepieceFovDeg");
        assert!(assess_auxiliary_centering(&input).is_err());
        for invalid in [0.5, 30.01] {
            input["toleranceArcmin"] = json!(invalid);
            assert!(assess_auxiliary_centering(&input).is_err());
        }
    }
}
