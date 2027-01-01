use serde_json::{Value, json};
use std::collections::BTreeMap;

const MIN_SAMPLES: usize = 5;
const MIN_SIDE_SAMPLES: usize = 2;
const MIN_UNCERTAINTY: f64 = 0.08;
const MAX_UNCERTAINTY: f64 = 2.0;
const MIN_R_SQUARED: f64 = 0.70;
const MIN_PREDICTED_RATIO: f64 = 0.70;
const MIN_RISE_ABS: f64 = 0.12;
const MIN_RISE_REL: f64 = 0.08;
const OUTLIER_MAD_SIGMA: f64 = 3.0;
const OUTLIER_MIN_ABS_HFR: f64 = 0.35;
const MAX_OUTLIER_REJECTIONS: usize = 2;

#[derive(Clone, Copy, Debug)]
struct FocusPoint {
    position: f64,
    hfr: f64,
    weight: f64,
}

#[derive(Clone, Copy, Debug)]
struct NormalizedPoint {
    u: f64,
    y: f64,
    w: f64,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct HyperbolicFit {
    pub best_position: f64,
    pub min_hfr: f64,
    pub scale_b: f64,
    pub r_squared: f64,
    pub slope: f64,
    pub left_count: usize,
    pub right_count: usize,
}

#[derive(Clone, Debug)]
struct OutlierAwareFit {
    fit: HyperbolicFit,
    rejected_positions: Vec<i64>,
}

impl HyperbolicFit {
    fn value_at(self, position: f64) -> f64 {
        let dx = position - self.best_position;
        (self.min_hfr / self.scale_b) * dx.hypot(self.scale_b)
    }
}

fn required_hfr_rise(minimum: f64) -> f64 {
    MIN_RISE_ABS.max(minimum * MIN_RISE_REL)
}

fn eval_hyperbola(u: f64, u0: f64, a: f64, b: f64) -> f64 {
    let d = (u - u0) / b;
    a * d.hypot(1.0)
}

fn weighted_sse(points: &[NormalizedPoint], u0: f64, a: f64, b: f64) -> f64 {
    points
        .iter()
        .map(|p| {
            let err = eval_hyperbola(p.u, u0, a, b) - p.y;
            p.w * err * err
        })
        .sum()
}

pub(super) fn solve_3x3(mut matrix: [[f64; 4]; 3]) -> Option<[f64; 3]> {
    for col in 0..3 {
        let mut pivot = col;
        let mut max_val = matrix[col][col].abs();
        for (row_idx, row) in matrix.iter().enumerate().skip(col + 1) {
            let val = row[col].abs();
            if val > max_val {
                max_val = val;
                pivot = row_idx;
            }
        }
        if !max_val.is_finite() || max_val < 1e-12 {
            return None;
        }
        matrix.swap(col, pivot);
        let diag = matrix[col][col];
        for cell in &mut matrix[col][col..4] {
            *cell /= diag;
        }
        let pivot_row = matrix[col];
        for (row_idx, row) in matrix.iter_mut().enumerate() {
            if row_idx == col {
                continue;
            }
            let factor = row[col];
            for j in col..4 {
                row[j] -= factor * pivot_row[j];
            }
        }
    }
    let out = [matrix[0][3], matrix[1][3], matrix[2][3]];
    out.iter().all(|v| v.is_finite()).then_some(out)
}

fn weighted_linear_fit(points: &[NormalizedPoint]) -> Option<(f64, f64)> {
    if points.len() < 2 {
        return None;
    }
    let mut s_w = 0.0;
    let mut s_x = 0.0;
    let mut s_y = 0.0;
    let mut s_xx = 0.0;
    let mut s_xy = 0.0;
    for p in points {
        s_w += p.w;
        s_x += p.w * p.u;
        s_y += p.w * p.y;
        s_xx += p.w * p.u * p.u;
        s_xy += p.w * p.u * p.y;
    }
    let denom = s_w * s_xx - s_x * s_x;
    if !denom.is_finite() || denom.abs() < 1e-12 {
        return None;
    }
    let slope = (s_w * s_xy - s_x * s_y) / denom;
    let intercept = (s_y - slope * s_x) / s_w;
    (slope.is_finite() && intercept.is_finite()).then_some((slope, intercept))
}

fn trendline_seed(points: &[NormalizedPoint]) -> Option<(f64, f64, f64)> {
    let min_idx = points
        .iter()
        .enumerate()
        .min_by(|(_, a), (_, b)| a.y.total_cmp(&b.y))?
        .0;
    if min_idx < 1 || min_idx + 1 >= points.len() {
        return None;
    }
    // Include the minimum point on both wings when a wing only has one other point,
    // matching N.I.N.A. trendline bracketing behavior.
    let left_slice = if min_idx >= 2 {
        &points[..min_idx]
    } else {
        &points[..=min_idx]
    };
    let right_slice = if points.len() - 1 - min_idx >= 2 {
        &points[(min_idx + 1)..]
    } else {
        &points[min_idx..]
    };
    let (m_left, c_left) = weighted_linear_fit(left_slice)?;
    let (m_right, c_right) = weighted_linear_fit(right_slice)?;
    if m_left >= -1e-6 || m_right <= 1e-6 {
        return None;
    }
    let u0 = ((c_right - c_left) / (m_left - m_right)).clamp(-1.0, 1.0);
    let min_y = points[min_idx].y.max(0.2);
    let avg_slope = 0.5 * ((-m_left) + m_right);
    let b = (min_y / avg_slope.max(1e-3)).clamp(0.05, 5.0);
    Some((u0, min_y, b))
}

fn quadratic_seed(points: &[NormalizedPoint]) -> Option<(f64, f64, f64)> {
    let mut matrix = [[0.0_f64; 4]; 3];
    for p in points {
        let basis = [p.u * p.u, p.u, 1.0];
        for r in 0..3 {
            for c in 0..3 {
                matrix[r][c] += p.w * basis[r] * basis[c];
            }
            matrix[r][3] += p.w * basis[r] * p.y;
        }
    }
    let [q_a, q_b, q_c] = solve_3x3(matrix)?;
    if q_a <= 1e-6 {
        return None;
    }
    let u0 = (-q_b / (2.0 * q_a)).clamp(-1.0, 1.0);
    let vertex_y = (q_a * u0 * u0 + q_b * u0 + q_c).max(0.2);
    // Match curvature at vertex: y''(u0) = a / b^2 = 2 * q_a -> b = sqrt(a / (2 * q_a)).
    let b = (vertex_y / (2.0 * q_a)).sqrt().clamp(0.05, 5.0);
    Some((u0, vertex_y, b))
}

fn fallback_seed(points: &[NormalizedPoint]) -> (f64, f64, f64) {
    let min_point = points
        .iter()
        .min_by(|a, b| a.y.total_cmp(&b.y))
        .copied()
        .unwrap_or(NormalizedPoint {
            u: 0.0,
            y: 2.0,
            w: 1.0,
        });
    let first = points.first().copied().unwrap_or(min_point);
    let last = points.last().copied().unwrap_or(min_point);
    let left_rise = (first.y - min_point.y).max(0.1);
    let right_rise = (last.y - min_point.y).max(0.1);
    let avg_rise = 0.5 * (left_rise + right_rise);
    let a = min_point.y.max(0.2);
    let b = (a / avg_rise.max(0.1)).clamp(0.1, 3.0);
    (min_point.u, a, b)
}

fn refine_hyperbola_lm(
    points: &[NormalizedPoint],
    seed: (f64, f64, f64),
) -> Option<(f64, f64, f64, f64)> {
    let (mut u0, mut a, mut b) = seed;
    if !u0.is_finite() || !a.is_finite() || !b.is_finite() || a <= 0.0 || b <= 0.0 {
        return None;
    }
    let mut sse = weighted_sse(points, u0, a, b);
    if !sse.is_finite() {
        return None;
    }
    let mut lambda = 1e-3_f64;

    for _ in 0..80 {
        let mut jt_w_j = [[0.0_f64; 3]; 3];
        let mut jt_w_r = [0.0_f64; 3];
        for p in points {
            let d = (p.u - u0) / b;
            let r = d.hypot(1.0);
            let pred = a * r;
            let residual = p.y - pred;
            let j_u0 = -a * d / (b * r);
            let j_a = r;
            let j_b = -a * d * d / (b * r);
            let jac = [j_u0, j_a, j_b];
            for row in 0..3 {
                for col in 0..3 {
                    jt_w_j[row][col] += p.w * jac[row] * jac[col];
                }
                jt_w_r[row] += p.w * jac[row] * residual;
            }
        }

        let mut accepted = false;
        for _ in 0..12 {
            let mut aug = [[0.0_f64; 4]; 3];
            for row in 0..3 {
                for col in 0..3 {
                    aug[row][col] = jt_w_j[row][col];
                }
                let diag_scale = jt_w_j[row][row].max(1e-6);
                aug[row][row] += lambda * diag_scale;
                aug[row][3] = jt_w_r[row];
            }
            let Some([du0, da, db]) = solve_3x3(aug) else {
                lambda *= 10.0;
                continue;
            };
            let next_u0 = u0 + du0;
            let next_a = a + da;
            let next_b = b + db;
            if next_a <= 1e-4
                || next_b <= 1e-4
                || next_b > 100.0
                || next_u0.abs() > 2.0
                || !next_u0.is_finite()
                || !next_a.is_finite()
                || !next_b.is_finite()
            {
                lambda *= 10.0;
                continue;
            }
            let next_sse = weighted_sse(points, next_u0, next_a, next_b);
            if next_sse.is_finite() && next_sse <= sse {
                let improvement = sse - next_sse;
                u0 = next_u0;
                a = next_a;
                b = next_b;
                sse = next_sse;
                lambda = (lambda * 0.3).max(1e-9);
                accepted = true;
                if improvement <= 1e-12 * (1.0 + sse)
                    && du0.abs() < 1e-7
                    && da.abs() < 1e-7
                    && db.abs() < 1e-7
                {
                    return Some((u0, a, b, sse));
                }
                break;
            }
            lambda = (lambda * 10.0).min(1e12);
        }
        if !accepted {
            break;
        }
    }

    (u0.is_finite() && a > 0.0 && b > 0.0 && sse.is_finite()).then_some((u0, a, b, sse))
}

fn median_f64(values: &[f64]) -> f64 {
    if values.is_empty() {
        return 0.0;
    }
    let mut sorted = values.to_vec();
    sorted.sort_by(f64::total_cmp);
    let mid = sorted.len() / 2;
    if sorted.len().is_multiple_of(2) {
        (sorted[mid - 1] + sorted[mid]) * 0.5
    } else {
        sorted[mid]
    }
}

fn fit_unvalidated(raw: &[FocusPoint]) -> Option<(f64, f64, f64)> {
    if raw.len() < MIN_SAMPLES {
        return None;
    }
    let low = raw.first()?.position;
    let high = raw.last()?.position;
    let half_span = (high - low) / 2.0;
    if !half_span.is_finite() || half_span <= 0.0 {
        return None;
    }
    let mid = (low + high) / 2.0;
    let normalized: Vec<NormalizedPoint> = raw
        .iter()
        .map(|p| NormalizedPoint {
            u: (p.position - mid) / half_span,
            y: p.hfr,
            w: p.weight,
        })
        .collect();

    let mut seeds = Vec::with_capacity(3);
    if let Some(seed) = trendline_seed(&normalized) {
        seeds.push(seed);
    }
    if let Some(seed) = quadratic_seed(&normalized) {
        seeds.push(seed);
    }
    seeds.push(fallback_seed(&normalized));

    let mut best: Option<(f64, f64, f64, f64)> = None;
    for seed in seeds {
        if let Some(candidate) = refine_hyperbola_lm(&normalized, seed)
            && best.is_none_or(|current| candidate.3 < current.3)
        {
            best = Some(candidate);
        }
    }
    let (mut u0, mut a, mut b, _) = best?;
    // One Huber-reweighted pass prevents a single gross outlier from pulling the initial seed.
    let residuals: Vec<f64> = normalized
        .iter()
        .map(|p| (eval_hyperbola(p.u, u0, a, b) - p.y).abs())
        .collect();
    let mad = (1.4826 * median_f64(&residuals)).max(0.15);
    let reweighted: Vec<NormalizedPoint> = normalized
        .iter()
        .zip(residuals.iter())
        .map(|(p, &res)| {
            let huber = if res <= mad { 1.0 } else { mad / res };
            NormalizedPoint {
                u: p.u,
                y: p.y,
                w: p.w * huber,
            }
        })
        .collect();
    if let Some((ru0, ra, rb, _)) = refine_hyperbola_lm(&reweighted, (u0, a, b)) {
        u0 = ru0;
        a = ra;
        b = rb;
    }
    let best_position = mid + half_span * u0;
    let scale_b = half_span * b;
    (best_position.is_finite() && a.is_finite() && scale_b.is_finite() && a > 0.0 && scale_b > 0.0)
        .then_some((best_position, a, scale_b))
}

fn fit_points_with_outlier_rejection(raw: &[FocusPoint]) -> Result<OutlierAwareFit, &'static str> {
    if raw.len() < MIN_SAMPLES {
        return Err("too_few_samples");
    }
    let mut active = raw.to_vec();
    let mut rejected_positions: Vec<i64> = Vec::new();
    let mut best_valid: Option<(HyperbolicFit, Vec<i64>)> =
        fit_points(&active).ok().map(|fit| (fit, Vec::new()));
    let max_drops = active
        .len()
        .saturating_sub(MIN_SAMPLES)
        .min(MAX_OUTLIER_REJECTIONS);

    for _ in 0..max_drops {
        let Some((best_pos, min_hfr, scale_b)) = fit_unvalidated(&active) else {
            break;
        };
        let probe = HyperbolicFit {
            best_position: best_pos,
            min_hfr,
            scale_b,
            r_squared: 0.0,
            slope: min_hfr / scale_b,
            left_count: 0,
            right_count: 0,
        };
        let residuals: Vec<f64> = active
            .iter()
            .map(|p| (probe.value_at(p.position) - p.hfr).abs())
            .collect();
        let scale = (1.4826 * median_f64(&residuals)).max(0.12);
        let threshold = (OUTLIER_MAD_SIGMA * scale).max(OUTLIER_MIN_ABS_HFR);
        let Some((worst_idx, &worst_res)) = residuals
            .iter()
            .enumerate()
            .max_by(|(_, a), (_, b)| a.total_cmp(b))
        else {
            break;
        };
        let currently_valid = fit_points(&active).is_ok();
        if worst_res <= threshold && (currently_valid || worst_res <= OUTLIER_MIN_ABS_HFR) {
            break;
        }
        let removed = active.remove(worst_idx);
        rejected_positions.push(removed.position.round() as i64);
        if let Ok(fit) = fit_points(&active) {
            best_valid = Some((fit, rejected_positions.clone()));
        }
    }

    if let Some((fit, mut rejected)) = best_valid {
        rejected.sort_unstable();
        return Ok(OutlierAwareFit {
            fit,
            rejected_positions: rejected,
        });
    }
    let fit = fit_points(&active)?;
    rejected_positions.sort_unstable();
    Ok(OutlierAwareFit {
        fit,
        rejected_positions,
    })
}

fn fit_points(raw: &[FocusPoint]) -> Result<HyperbolicFit, &'static str> {
    if raw.len() < MIN_SAMPLES {
        return Err("too_few_samples");
    }
    let low = raw.first().ok_or("too_few_samples")?.position;
    let high = raw.last().ok_or("too_few_samples")?.position;
    let half_span = (high - low) / 2.0;
    if !half_span.is_finite() || half_span <= 0.0 {
        return Err("degenerate_positions");
    }
    let mid = (low + high) / 2.0;
    let normalized: Vec<NormalizedPoint> = raw
        .iter()
        .map(|p| NormalizedPoint {
            u: (p.position - mid) / half_span,
            y: p.hfr,
            w: p.weight,
        })
        .collect();

    let mut seeds = Vec::with_capacity(3);
    if let Some(seed) = trendline_seed(&normalized) {
        seeds.push(seed);
    }
    if let Some(seed) = quadratic_seed(&normalized) {
        seeds.push(seed);
    }
    seeds.push(fallback_seed(&normalized));

    let mut best: Option<(f64, f64, f64, f64)> = None;
    for seed in seeds {
        if let Some(candidate) = refine_hyperbola_lm(&normalized, seed)
            && best.is_none_or(|current| candidate.3 < current.3)
        {
            best = Some(candidate);
        }
    }
    let (u0, a, b, _) = best.ok_or("fit_did_not_converge")?;
    let best_position = mid + half_span * u0;
    let scale_b = half_span * b;
    if !best_position.is_finite()
        || !a.is_finite()
        || !scale_b.is_finite()
        || a <= 0.0
        || scale_b <= 0.0
    {
        return Err("invalid_parameters");
    }

    let min_observed = raw.iter().map(|p| p.hfr).fold(f64::INFINITY, f64::min);
    if a < min_observed * MIN_PREDICTED_RATIO {
        return Err("predicted_minimum_too_low");
    }

    let left_count = raw.iter().filter(|p| p.position < best_position).count();
    let right_count = raw.iter().filter(|p| p.position > best_position).count();
    if left_count < MIN_SIDE_SAMPLES || right_count < MIN_SIDE_SAMPLES {
        return Err("minimum_not_bracketed");
    }

    let candidate = HyperbolicFit {
        best_position,
        min_hfr: a,
        scale_b,
        r_squared: 0.0,
        slope: a / scale_b,
        left_count,
        right_count,
    };

    let rise = required_hfr_rise(a);
    if candidate.value_at(low) - a < rise || candidate.value_at(high) - a < rise {
        return Err("insufficient_hfr_rise");
    }

    let mean_hfr = raw.iter().map(|p| p.hfr).sum::<f64>() / raw.len() as f64;
    let ss_tot: f64 = raw
        .iter()
        .map(|p| {
            let d = p.hfr - mean_hfr;
            d * d
        })
        .sum();
    if !ss_tot.is_finite() || ss_tot <= 0.0 {
        return Err("zero_variance");
    }
    let ss_res: f64 = raw
        .iter()
        .map(|p| {
            let d = candidate.value_at(p.position) - p.hfr;
            d * d
        })
        .sum();
    let r_squared = 1.0 - (ss_res / ss_tot);
    if !r_squared.is_finite() || r_squared < MIN_R_SQUARED {
        return Err("r_squared_below_threshold");
    }

    Ok(HyperbolicFit {
        r_squared,
        ..candidate
    })
}

pub(crate) fn fit_curve(input: &Value) -> Result<Value, String> {
    let items = input
        .get("samples")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing samples array".to_string())?;

    let mut dedup: BTreeMap<i64, FocusPoint> = BTreeMap::new();
    for item in items {
        let Some(pos) = item.get("position").and_then(Value::as_i64) else {
            return Ok(json!({ "valid": false, "reason": "invalid_sample" }));
        };
        let Some(hfr) = item.get("hfr").and_then(Value::as_f64) else {
            return Ok(json!({ "valid": false, "reason": "invalid_sample" }));
        };
        let Some(uncertainty) = item.get("uncertainty").and_then(Value::as_f64) else {
            return Ok(json!({ "valid": false, "reason": "invalid_sample" }));
        };
        if !hfr.is_finite() || hfr <= 0.0 || !uncertainty.is_finite() {
            return Ok(json!({ "valid": false, "reason": "invalid_sample" }));
        }
        let sigma = uncertainty.clamp(MIN_UNCERTAINTY, MAX_UNCERTAINTY);
        dedup.entry(pos).or_insert(FocusPoint {
            position: pos as f64,
            hfr,
            weight: 1.0 / (sigma * sigma),
        });
    }

    let points: Vec<FocusPoint> = dedup.into_values().collect();
    match fit_points_with_outlier_rejection(&points) {
        Ok(outcome) => Ok(json!({
            "valid": true,
            "model": "hyperbolic",
            "bestPosition": outcome.fit.best_position,
            "minHfr": outcome.fit.min_hfr,
            "scaleB": outcome.fit.scale_b,
            "rSquared": outcome.fit.r_squared,
            "slope": outcome.fit.slope,
            "leftCount": outcome.fit.left_count,
            "rightCount": outcome.fit.right_count,
            "rejectedPositions": outcome.rejected_positions
        })),
        Err(reason) => Ok(json!({
            "valid": false,
            "reason": reason
        })),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn sample(position: i64, hfr: f64, uncertainty: f64) -> Value {
        json!({
            "position": position,
            "hfr": hfr,
            "uncertainty": uncertainty,
            "stars": 12
        })
    }

    fn hyperbola_hfr(position: f64, x0: f64, min_hfr: f64, scale_b: f64) -> f64 {
        (min_hfr / scale_b) * (position - x0).hypot(scale_b)
    }

    #[test]
    fn fits_ideal_hyperbolic_curve_to_substep_accuracy() {
        let true_x0 = 1232.4;
        let true_a = 1.85;
        let true_b = 140.0;
        let positions = [1000, 1050, 1100, 1150, 1200, 1250, 1300, 1350, 1400];
        let samples: Vec<Value> = positions
            .iter()
            .map(|&p| sample(p, hyperbola_hfr(p as f64, true_x0, true_a, true_b), 0.1))
            .collect();
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve ok");
        assert_eq!(out["valid"], true);
        assert_eq!(out["model"], "hyperbolic");
        assert!((out["bestPosition"].as_f64().unwrap() - true_x0).abs() < 0.2);
        assert!((out["minHfr"].as_f64().unwrap() - true_a).abs() < 0.01);
        assert!((out["scaleB"].as_f64().unwrap() - true_b).abs() < 1.0);
        assert!(out["rSquared"].as_f64().unwrap() > 0.9999);
    }

    #[test]
    fn fits_wide_wing_asymmetric_hyperbola_accurately() {
        let true_x0 = 25180.0;
        let true_a = 2.1;
        let true_b = 90.0;
        let positions = [
            24700, 24800, 24900, 25000, 25100, 25200, 25300, 25400, 25500, 25600, 25800,
        ];
        let samples: Vec<Value> = positions
            .iter()
            .map(|&p| sample(p, hyperbola_hfr(p as f64, true_x0, true_a, true_b), 0.12))
            .collect();
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve ok");
        assert_eq!(out["valid"], true);
        assert!((out["bestPosition"].as_f64().unwrap() - true_x0).abs() < 0.5);
        assert!(out["rSquared"].as_f64().unwrap() > 0.999);
    }

    #[test]
    fn fits_quadratic_synthetic_curve_cleanly() {
        let true_x0 = 1232.0;
        let positions = [1000, 1050, 1100, 1150, 1200, 1250, 1300, 1350, 1400];
        let samples: Vec<Value> = positions
            .iter()
            .map(|&p| {
                let x = (p as f64 - true_x0) / 100.0;
                sample(p, 2.0 + 0.4 * x * x, 0.1)
            })
            .collect();
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve ok");
        assert_eq!(out["valid"], true);
        assert!((out["bestPosition"].as_f64().unwrap() - true_x0).abs() < 6.0);
        assert!(out["rSquared"].as_f64().unwrap() > 0.95);
    }

    #[test]
    fn uncertainty_weights_suppress_noisy_wing_outlier() {
        let true_x0 = 5000.0;
        let true_a = 2.0;
        let true_b = 120.0;
        let positions = [4700, 4800, 4900, 5000, 5100, 5200, 5300];
        let samples: Vec<Value> = positions
            .iter()
            .map(|&p| {
                let base = hyperbola_hfr(p as f64, true_x0, true_a, true_b);
                if p == 4700 {
                    sample(p, base + 1.5, 1.8)
                } else {
                    sample(p, base, 0.08)
                }
            })
            .collect();
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve ok");
        assert_eq!(out["valid"], true);
        assert!((out["bestPosition"].as_f64().unwrap() - true_x0).abs() < 5.0);
    }

    #[test]
    fn rejects_monotonic_flat_inverted_oscillating_and_unbracketed_curves() {
        let bad_sets: &[&[(i64, f64)]] = &[
            &[(100, 1.0), (200, 1.3), (300, 1.6), (400, 1.9), (500, 2.2)],
            &[(100, 2.0), (200, 2.0), (300, 2.0), (400, 2.0), (500, 2.0)],
            &[(100, 1.5), (200, 2.4), (300, 3.0), (400, 2.4), (500, 1.5)],
            &[(100, 3.0), (200, 1.0), (300, 3.0), (400, 1.0), (500, 3.0)],
            &[(100, 1.9), (200, 1.8), (300, 2.5), (400, 3.4), (500, 4.4)],
            &[(100, 3.0), (200, 2.0), (300, 2.1), (400, 3.1)],
        ];
        for series in bad_sets {
            let samples: Vec<Value> = series.iter().map(|&(p, hfr)| sample(p, hfr, 0.1)).collect();
            let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve ok");
            assert_eq!(
                out["valid"], false,
                "expected rejection for {series:?}, got {out}"
            );
        }
    }

    #[test]
    fn rejects_gross_sweep_outlier_hocus_focus_style() {
        let true_best = 20000.0;
        let a = 2.0;
        let b = 120.0;
        let mut samples = Vec::new();
        for offset in -4..=4 {
            let pos = true_best + (offset as f64) * 50.0;
            let mut hfr = (a / b) * (pos - true_best).hypot(b);
            if offset == 2 {
                hfr += 4.2;
            }
            samples.push(sample(pos as i64, hfr, 0.10));
        }
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve");
        assert_eq!(out["valid"], Value::Bool(true));
        let best = out["bestPosition"].as_f64().unwrap();
        let r2 = out["rSquared"].as_f64().unwrap();
        let rejected: Vec<i64> = out["rejectedPositions"]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_i64().unwrap())
            .collect();
        assert_eq!(rejected, vec![20100]);
        assert!((best - true_best).abs() < 1.0, "best={best}");
        assert!(r2 > 0.999, "r2={r2}");
    }

    #[test]
    fn rejects_two_hocus_focus_outliers_in_one_sweep() {
        let true_best = 20000.0;
        let a = 2.0;
        let b = 120.0;
        let mut samples = Vec::new();
        for offset in -5..=5 {
            let pos = true_best + (offset as f64) * 40.0;
            let mut hfr = (a / b) * (pos - true_best).hypot(b);
            if offset == -3 {
                hfr += 5.5;
            } else if offset == 2 {
                hfr += 6.0;
            }
            samples.push(sample(pos as i64, hfr, 0.10));
        }
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve");
        assert_eq!(out["valid"], Value::Bool(true));
        let best = out["bestPosition"].as_f64().unwrap();
        let r2 = out["rSquared"].as_f64().unwrap();
        let rejected: Vec<i64> = out["rejectedPositions"]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_i64().unwrap())
            .collect();
        assert_eq!(rejected, vec![19880, 20080]);
        assert!((best - true_best).abs() < 2.0, "best={best}");
        assert!(r2 > 0.999, "r2={r2}");
    }

    #[test]
    fn rejects_two_symmetric_outliers_in_default_nine_point_sweep() {
        let true_best = 20000.0;
        let a = 2.0;
        let b = 120.0;
        let mut samples = Vec::new();
        for offset in -4..=4 {
            let pos = true_best + (offset as f64) * 50.0;
            let mut hfr = (a / b) * (pos - true_best).hypot(b);
            if offset == -2 || offset == 2 {
                hfr += 4.2;
            }
            samples.push(sample(pos as i64, hfr, 0.10));
        }
        let out = fit_curve(&json!({ "samples": samples })).expect("fit_curve");
        assert_eq!(out["valid"], Value::Bool(true));
        let best = out["bestPosition"].as_f64().unwrap();
        let r2 = out["rSquared"].as_f64().unwrap();
        let rejected: Vec<i64> = out["rejectedPositions"]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v.as_i64().unwrap())
            .collect();
        assert_eq!(rejected, vec![19900, 20100]);
        assert!((best - true_best).abs() < 2.0, "best={best}");
        assert!(r2 > 0.999, "r2={r2}");
    }
}
