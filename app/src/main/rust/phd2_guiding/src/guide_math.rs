use crate::guide_stars::Star;
use std::collections::HashSet;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Calibration {
    pub east_x_per_ms: f32,
    pub east_y_per_ms: f32,
    pub north_x_per_ms: f32,
    pub north_y_per_ms: f32,
    pub dec_backlash_ms: i32,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct GuideRms {
    pub ra_px: f32,
    pub dec_px: f32,
    pub total_px: f32,
}

#[derive(Clone, Copy, Debug)]
struct Shift {
    dx: f32,
    dy: f32,
    weight: f64,
}

pub fn is_usable_star(star: &Star, allow_saturated: bool) -> bool {
    star.x.is_finite()
        && star.y.is_finite()
        && star.snr.is_finite()
        && star.snr >= 3.0
        && star.flux.is_finite()
        && star.flux > 0.0
        && (allow_saturated || !star.saturated)
        && (star.radius.is_nan() || (0.6..=8.0).contains(&star.radius))
        && (star.hfd.is_nan() || (1.5..=20.0).contains(&star.hfd))
}

pub fn centroid_score(star: &Star) -> f32 {
    star.snr
        / if star.radius.is_finite() {
            star.radius.max(1.0)
        } else {
            1.0
        }
}

pub fn usable_stars(stars: &[Star], allow_saturated: bool) -> Vec<Star> {
    let mut result: Vec<Star> = stars
        .iter()
        .copied()
        .filter(|star| is_usable_star(star, allow_saturated))
        .collect();
    result.sort_by(|left, right| centroid_score(right).total_cmp(&centroid_score(left)));
    result
}

pub fn auto_select_star(stars: &[Star]) -> Option<Star> {
    let eligible: Vec<Star> = usable_stars(stars, false)
        .into_iter()
        .filter(|star| star.snr >= 6.0)
        .collect();
    let best = *eligible.first()?;
    eligible
        .iter()
        .copied()
        .find(|star| {
            (star.peak_fraction.is_nan() || star.peak_fraction < 0.9)
                && centroid_score(star) >= centroid_score(&best) * 0.8
        })
        .or(Some(best))
}

pub fn match_star(reference: &Star, current: &[Star], search_radius_px: f32) -> Option<Star> {
    if !reference.flux.is_finite()
        || reference.flux <= 0.0
        || !search_radius_px.is_finite()
        || search_radius_px <= 0.0
    {
        return None;
    }
    current
        .iter()
        .copied()
        .filter(|star| {
            let ratio = star.flux / reference.flux;
            (0.2..=5.0).contains(&ratio)
                && (star.x - reference.x).hypot(star.y - reference.y) <= search_radius_px
        })
        .min_by(|left, right| {
            (left.x - reference.x)
                .hypot(left.y - reference.y)
                .total_cmp(&(right.x - reference.x).hypot(right.y - reference.y))
        })
}

pub fn reference_stars(primary: Star, stars: &[Star], multi_star: bool) -> Vec<Star> {
    if !multi_star {
        return vec![primary];
    }
    let mut result = Vec::with_capacity(12);
    result.push(primary);
    result.extend(
        usable_stars(stars, false)
            .into_iter()
            .filter(|star| star != &primary)
            .take(11),
    );
    result
}

pub fn match_shift(
    reference: &[Star],
    current: &[Star],
    primary: Option<Star>,
) -> Option<(f32, f32)> {
    if reference.is_empty() || current.is_empty() {
        return None;
    }
    if primary.is_some_and(|star| !current.contains(&star)) {
        return None;
    }
    let primary_shift = primary.map(|star| (star.x - reference[0].x, star.y - reference[0].y));
    let mut shifts = Vec::new();
    let mut used = HashSet::new();
    for (reference_index, reference_star) in reference.iter().enumerate() {
        let mut best_index = None;
        let mut best_distance = f32::MAX;
        let (expected_x, expected_y) = primary_shift
            .map_or((reference_star.x, reference_star.y), |(dx, dy)| {
                (reference_star.x + dx, reference_star.y + dy)
            });
        for (index, star) in current.iter().enumerate() {
            if used.contains(&index)
                || !star.flux.is_finite()
                || reference_star.flux <= 0.0
                || (primary_shift.is_none()
                    && !(0.2..=5.0).contains(&(star.flux / reference_star.flux)))
                || primary.is_some_and(|primary_star| {
                    if reference_index == 0 {
                        star != &primary_star
                    } else {
                        star.saturated
                    }
                })
            {
                continue;
            }
            let distance = (star.x - expected_x).hypot(star.y - expected_y);
            if distance < best_distance {
                best_distance = distance;
                best_index = Some(index);
            }
        }
        if let Some(index) = best_index
            && best_distance <= if primary_shift.is_none() { 60.0 } else { 5.0 }
        {
            used.insert(index);
            let star = current[index];
            shifts.push(Shift {
                dx: star.x - reference_star.x,
                dy: star.y - reference_star.y,
                weight: f64::from(reference_star.flux.max(1.0)),
            });
        }
    }
    if shifts.is_empty() {
        return None;
    }
    let x = median(shifts.iter().map(|shift| shift.dx).collect());
    let y = median(shifts.iter().map(|shift| shift.dy).collect());
    let inliers: Vec<Shift> = shifts
        .iter()
        .copied()
        .filter(|shift| (shift.dx - x).hypot(shift.dy - y) <= 2.5)
        .collect();
    if inliers.is_empty() || inliers.len() * 2 < shifts.len() {
        return None;
    }
    let weight = inliers.iter().map(|shift| shift.weight).sum::<f64>();
    Some((
        (inliers
            .iter()
            .map(|shift| f64::from(shift.dx) * shift.weight)
            .sum::<f64>()
            / weight) as f32,
        (inliers
            .iter()
            .map(|shift| f64::from(shift.dy) * shift.weight)
            .sum::<f64>()
            / weight) as f32,
    ))
}

fn median(mut values: Vec<f32>) -> f32 {
    values.sort_by(|left, right| left.total_cmp(right));
    if values.len().is_multiple_of(2) {
        (values[values.len() / 2 - 1] + values[values.len() / 2]) * 0.5
    } else {
        values[values.len() / 2]
    }
}

pub fn project_error(calibration: Calibration, dx: f32, dy: f32) -> Option<(f32, f32)> {
    let determinant = calibration.east_x_per_ms * calibration.north_y_per_ms
        - calibration.north_x_per_ms * calibration.east_y_per_ms;
    let east = calibration.east_x_per_ms.hypot(calibration.east_y_per_ms);
    let north = calibration.north_x_per_ms.hypot(calibration.north_y_per_ms);
    if !determinant.is_finite()
        || !east.is_finite()
        || !north.is_finite()
        || east <= 0.0
        || north <= 0.0
        || (f64::from(determinant).abs() / (f64::from(east) * f64::from(north))).abs() < 0.2
        || !dx.is_finite()
        || !dy.is_finite()
    {
        return None;
    }
    let target_x = -dx;
    let target_y = -dy;
    Some((
        (target_x * calibration.north_y_per_ms - calibration.north_x_per_ms * target_y)
            / determinant,
        (calibration.east_x_per_ms * target_y - target_x * calibration.east_y_per_ms) / determinant,
    ))
}

pub fn rms(ra_values: &[f32], dec_values: &[f32]) -> GuideRms {
    if ra_values.is_empty() || ra_values.len() != dec_values.len() {
        return GuideRms {
            ra_px: 0.0,
            dec_px: 0.0,
            total_px: 0.0,
        };
    }
    let mut ra_mean = 0.0_f64;
    let mut dec_mean = 0.0_f64;
    let mut ra_m2 = 0.0_f64;
    let mut dec_m2 = 0.0_f64;
    for (index, (&ra_value, &dec_value)) in ra_values.iter().zip(dec_values).enumerate() {
        let count = index + 1;
        let ra = f64::from(ra_value);
        let dec = f64::from(dec_value);
        let ra_delta = ra - ra_mean;
        let dec_delta = dec - dec_mean;
        ra_mean += ra_delta / count as f64;
        dec_mean += dec_delta / count as f64;
        ra_m2 += ra_delta * (ra - ra_mean);
        dec_m2 += dec_delta * (dec - dec_mean);
    }
    let count = ra_values.len() as f64;
    let ra = (ra_m2 / count).max(0.0).sqrt();
    let dec = (dec_m2 / count).max(0.0).sqrt();
    GuideRms {
        ra_px: ra as f32,
        dec_px: dec as f32,
        total_px: ra.hypot(dec) as f32,
    }
}

#[allow(clippy::too_many_arguments)]
pub fn dither_has_settled(
    timestamps_ms: &[i64],
    ra_errors: &[f32],
    dec_errors: &[f32],
    ra_corrections: &[f32],
    dec_corrections: &[f32],
    started_ms: i64,
    ra_min_move_px: f32,
    dec_min_move_px: f32,
) -> bool {
    let count = timestamps_ms.len();
    if count != ra_errors.len()
        || count != dec_errors.len()
        || count != ra_corrections.len()
        || count != dec_corrections.len()
        || count < 3
    {
        return false;
    }
    (count - 3..count).all(|index| {
        timestamps_ms[index] > started_ms
            && ra_errors[index].abs() < ra_min_move_px
            && dec_errors[index].abs() < dec_min_move_px
            && ra_corrections[index].abs() < ra_min_move_px
            && dec_corrections[index].abs() < dec_min_move_px
    })
}

#[cfg(test)]
mod tests {
    use super::{
        GuideRms, auto_select_star, centroid_score, match_shift, project_error, rms, usable_stars,
    };
    use crate::guide_stars::Star;

    fn star(x: f32, y: f32, snr: f32, flux: f32) -> Star {
        Star {
            x,
            y,
            snr,
            flux,
            radius: 2.0,
            saturated: false,
            hfd: 3.0,
            peak_fraction: 0.5,
        }
    }

    #[test]
    fn weighted_shift_rejects_a_single_outlier() {
        let reference = vec![
            star(10.0, 12.0, 10.0, 100.0),
            star(40.0, 30.0, 10.0, 50.0),
            star(80.0, 80.0, 10.0, 20.0),
        ];
        let current = vec![
            star(13.0, 10.0, 10.0, 100.0),
            star(43.0, 28.0, 10.0, 50.0),
            star(120.0, 75.0, 10.0, 20.0),
        ];
        assert_eq!(Some((3.0, -2.0)), match_shift(&reference, &current, None));
    }

    #[test]
    fn compact_star_outranks_a_bright_diffuse_star() {
        let mut diffuse = star(100.0, 100.0, 5.2, 10_000.0);
        diffuse.radius = 7.5;
        let mut compact = star(200.0, 100.0, 20.0, 1_000.0);
        compact.radius = 1.5;
        assert_eq!(compact, usable_stars(&[diffuse, compact], false)[0]);
        assert!(centroid_score(&compact) > centroid_score(&diffuse));
    }

    #[test]
    fn automatic_selection_keeps_clipping_headroom() {
        let mut near_clip = star(20.0, 20.0, 30.0, 400.0);
        near_clip.peak_fraction = 0.95;
        let healthy = star(50.0, 20.0, 30.0, 200.0);
        assert_eq!(Some(healthy), auto_select_star(&[near_clip, healthy]));
    }

    #[test]
    fn matrix_projection_rejects_a_skewed_basis() {
        let calibration = super::Calibration {
            east_x_per_ms: 0.01,
            east_y_per_ms: 0.0,
            north_x_per_ms: 0.01,
            north_y_per_ms: 0.00001,
            dec_backlash_ms: 0,
        };
        assert_eq!(None, project_error(calibration, 1.0, 1.0));
    }

    #[test]
    fn population_rms_centers_each_axis() {
        assert_eq!(
            GuideRms {
                ra_px: 1.0,
                dec_px: 2.0,
                total_px: 5.0_f32.sqrt(),
            },
            rms(&[4.0, 6.0], &[-8.0, -4.0])
        );
    }
}
