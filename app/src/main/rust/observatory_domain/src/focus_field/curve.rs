//! Regional curves reuse the exact production autofocus validation and
//! outlier checks. Repeated exposures are combined before the position fit.
use super::matching::{Observation, Reading};
use super::{AREAS, COUNT};
use crate::autofocus::{fit_curve, solve_3x3};
use crate::star_quality::median;
use serde_json::{Value, json};
use std::collections::BTreeMap;

pub(super) type Series = BTreeMap<i64, Vec<[Observation; COUNT]>>;

fn aggregate(position: i64, readings: &[Reading]) -> Value {
    let mut values: Vec<_> = readings.iter().map(|r| r.hfr).collect();
    let hfr = median(&mut values);
    for sample in &mut values {
        *sample = (*sample - hfr).abs();
    }
    let scatter = 1.4826 * median(&mut values);
    let sigma = median(&mut readings.iter().map(|r| r.sigma).collect::<Vec<_>>());
    let stars = readings.iter().map(|r| r.stars).min().unwrap_or(0);
    let fraction = readings.iter().map(|r| r.fraction).fold(1.0, f64::min);
    json!({"position":position,"hfr":hfr,"uncertainty":sigma.max(scatter).clamp(0.08,2.0),
        "stars":stars,"matchFraction":fraction,"frames":readings.len()})
}

// First-order covariance of the validated, retained hyperbola samples.
// Inflate for excess scatter. A perfect synthetic curve still carries the
// measurement noise floor, so identical positions cannot claim zero error.
fn uncertainty(fit: &Value, samples: &[Value]) -> Option<f64> {
    let origin = fit["bestPosition"].as_f64()?;
    let a = fit["minHfr"].as_f64()?;
    let b = fit["scaleB"].as_f64()?;
    let rejected = fit["rejectedPositions"].as_array()?;
    let mut matrix = [[0.0; 4]; 3];
    let mut count = 0;
    let mut chi_squared = 0.0;
    for s in samples {
        if rejected.contains(&s["position"]) {
            continue;
        }
        let x = (s["position"].as_f64()? - origin) / b;
        let r = x.hypot(1.0);
        // Solve for local offsets in units of the fitted width. Otherwise a
        // finer stepper alone can make the normal matrix appear singular.
        let jac = [-a * x / r, r, -a * x * x / r];
        let weight = 1.0 / s["uncertainty"].as_f64()?.powi(2);
        for i in 0..3 {
            for j in 0..3 {
                matrix[i][j] += weight * jac[i] * jac[j];
            }
        }
        chi_squared += weight * (s["hfr"].as_f64()? - a * r).powi(2);
        count += 1;
    }
    if count < 5 {
        return None;
    }
    matrix[0][3] = 1.0;
    let variance = solve_3x3(matrix)?[0] * (chi_squared / f64::from(count - 3)).max(1.0);
    let sigma_steps = variance.sqrt() * b;
    (sigma_steps.is_finite() && sigma_steps > 0.0).then_some(sigma_steps)
}

// Prefer an explicit capture or metadata failure when the same position
// also lacks usable stars. Keep this order independent of frame timing.
pub(super) fn primary_reason<'a>(reasons: impl Iterator<Item = &'a str>) -> Option<&'a str> {
    reasons.max_by_key(|&code| match code {
        "setup_changed" => 14,
        "cancelled" => 13,
        "time_budget" => 12,
        "timeout" => 11,
        "memory_budget" => 10,
        "invalid_position" | "non_monotonic" => 9,
        "missing_metadata" => 8,
        "unsupported_format" => 7,
        "truncated" => 6,
        "read_error" => 5,
        "invalid_sample" => 4,
        "failed" => 3,
        "unavailable" => 2,
        "star_mismatch" => 1,
        _ => 0,
    })
}

pub(super) fn regional(series: &Series, index: usize, repeats: usize) -> Result<Value, String> {
    let mut points = Vec::new();
    let mut omitted = Vec::new();
    for (&position, frames) in series {
        let readings: Vec<_> = frames.iter().filter_map(|f| f[index].ok()).collect();
        if readings.len() <= frames.len().max(repeats) / 2 {
            let reason = primary_reason(frames.iter().filter_map(|f| f[index].err()))
                .unwrap_or("too_few_samples");
            omitted.push(json!({"position":position,"reason":reason}));
            continue;
        }
        points.push(aggregate(position, &readings));
    }
    let mut result = if points.len() < 5 {
        let reason = primary_reason(omitted.iter().filter_map(|entry| entry["reason"].as_str()))
            .unwrap_or("too_few_samples");
        json!({"valid":false,"reason":reason})
    } else {
        fit_curve(&json!({"samples":points}))?
    };
    if result["valid"] == true {
        if let Some(sigma) = uncertainty(&result, &points) {
            result["uncertainty"] = json!(sigma);
        } else {
            result = json!({"valid":false,"reason":"uncertain_minimum"});
        }
    }
    if result["valid"] == false {
        for k in [
            "bestPosition",
            "uncertainty",
            "minHfr",
            "scaleB",
            "rSquared",
        ] {
            result[k] = Value::Null;
        }
        result["rejectedPositions"] = json!([]);
        result["leftCount"] = json!(0);
        result["rightCount"] = json!(0);
    } else {
        result["reason"] = Value::Null;
    }
    result["index"] = json!(AREAS[index]);
    result["samples"] = Value::Array(points);
    result["omitted"] = Value::Array(omitted);
    Ok(result)
}

// Least squares on the four normalized corner zones (x,y = +/-1).
// Center is an independent observation and cannot tilt the fitted plane.
pub(super) fn plane(regions: &[Value]) -> Option<Value> {
    let z = |i: usize| regions[i]["bestPosition"].as_f64();
    let var = |i: usize| regions[i]["uncertainty"].as_f64().map(|s| s * s);
    let (nw, ne, sw, se) = (z(0)?, z(1)?, z(3)?, z(4)?);
    let center = (nw + ne + sw + se) * 0.25;
    let left_right = 0.5 * (ne + se - nw - sw);
    let top_bottom = 0.5 * (sw + se - nw - ne);
    let diagonal = 0.5 * (nw + se - ne - sw);
    let residual = 0.5 * diagonal.abs();
    let sum_variance = var(0)? + var(1)? + var(3)? + var(4)?;
    let side_sigma = sum_variance.sqrt() * 0.5;
    let center_sigma = var(2).map(|v| (sum_variance / 16.0 + v).sqrt());
    Some(
        json!({"center":center,"leftRight":left_right,"topBottom":top_bottom,
        "cornerCenter":z(2).map(|v|center-v),"residual":residual,
        "leftRightSigma":side_sigma,"topBottomSigma":side_sigma,
        "diagonal":diagonal,"diagonalSigma":side_sigma,
        "cornerCenterSigma":center_sigma,"unit":"steps"}),
    )
}
