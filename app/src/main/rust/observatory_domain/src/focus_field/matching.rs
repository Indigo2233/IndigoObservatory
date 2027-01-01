//! Track the same field across focus positions with a small common shift.
//! The shift only establishes identity. It never resamples a science image.
use super::{AREAS, COUNT};
use crate::star_quality::{image_zone, median};
use serde_json::Value;

const MATCH_RADIUS: f64 = 2.5;

#[derive(Clone, Copy)]
struct Sample {
    x: f64,
    y: f64,
    hfr: f64,
    flux: f64,
}

pub(super) struct Exposure {
    pub position: i64,
    field: [Vec<Sample>; COUNT],
    max_shift: f64,
    median_hfr: f64,
}

#[derive(Clone, Copy)]
pub(super) struct Reading {
    pub hfr: f64,
    pub sigma: f64,
    pub stars: usize,
    pub fraction: f64,
}

pub(super) type Observation = Result<Reading, &'static str>;

impl Exposure {
    pub fn parse(data: &Value, position: i64, width: usize, height: usize) -> Option<Self> {
        let areas = data["regions"].as_array()?;
        if areas.len() > 9 {
            return None;
        }
        let mut field: [Vec<Sample>; COUNT] = std::array::from_fn(|_| Vec::new());
        let mut seen = [false; COUNT];
        let mut hfrs = Vec::new();
        for region in areas {
            let index = usize::try_from(region["index"].as_u64()?).ok()?;
            let Some(area) = AREAS.iter().position(|&i| i == index) else {
                continue;
            };
            let points = region["stars"].as_array()?;
            if points.len() > 8 || seen[area] {
                return None;
            }
            seen[area] = true;
            for p in points {
                let (x, y, hfr, flux) = (
                    p[0].as_f64()?,
                    p[1].as_f64()?,
                    p[2].as_f64()?,
                    p[3].as_f64()?,
                );
                if !(0.0..width as f64).contains(&x)
                    || !(0.0..height as f64).contains(&y)
                    || !(0.0..=64.0).contains(&hfr)
                    || hfr == 0.0
                    || flux <= 0.0
                    || image_zone(width, height, x, y) != index
                    || field[area].iter().any(|s| (s.x - x).hypot(s.y - y) < 1.5)
                {
                    return None;
                }
                field[area].push(Sample { x, y, hfr, flux });
                hfrs.push(hfr);
            }
        }
        if hfrs.is_empty() {
            return None;
        }
        Some(Self {
            position,
            field,
            max_shift: (0.05 * width.min(height) as f64).clamp(3.0, 32.0),
            median_hfr: median(&mut hfrs),
        })
    }

    pub fn reference(exposures: &[Self]) -> Option<&Self> {
        let quality = |frame: &Self| {
            let coverage = frame.field.iter().filter(|s| s.len() >= 3).count();
            let total: usize = frame.field.iter().map(Vec::len).sum();
            (coverage, total)
        };
        exposures.iter().max_by(|a, b| {
            quality(a)
                .cmp(&quality(b))
                .then_with(|| b.median_hfr.total_cmp(&a.median_hfr))
        })
    }

    fn translation(&self, reference: &Self) -> (f64, f64) {
        let mut shifts = vec![(0.0, 0.0)];
        for (area, base) in self.field.iter().zip(&reference.field) {
            for point in area {
                for anchor in base {
                    let (dx, dy) = (point.x - anchor.x, point.y - anchor.y);
                    if dx.hypot(dy) <= self.max_shift && plausible(*point, *anchor) {
                        shifts.push((dx, dy));
                    }
                }
            }
        }
        let mut best = (0, 0.0, 0.0);
        for &(dx, dy) in &shifts {
            let count = shifts
                .iter()
                .filter(|&&(u, v)| (u - dx).powi(2) + (v - dy).powi(2) <= MATCH_RADIUS.powi(2))
                .count();
            if count > best.0 {
                best = (count, dx, dy);
            }
        }
        let mut x = Vec::new();
        let mut y = Vec::new();
        for (dx, dy) in shifts {
            if (dx - best.1).hypot(dy - best.2) <= MATCH_RADIUS {
                x.push(dx);
                y.push(dy);
            }
        }
        (median(&mut x), median(&mut y))
    }

    pub fn match_field(&self, reference: &Self) -> [Observation; COUNT] {
        let (dx, dy) = self.translation(reference);
        std::array::from_fn(|area| {
            let base = &reference.field[area];
            let field = &self.field[area];
            if field.len() < 3 || base.len() < 3 {
                return Err("insufficient_stars");
            }
            let mut hfrs = Vec::new();
            for (index, &anchor) in base.iter().enumerate() {
                let Some(found) = nearest(field, anchor, dx, dy) else {
                    continue;
                };
                if nearest(base, field[found], -dx, -dy) == Some(index) {
                    hfrs.push(field[found].hfr);
                }
            }
            let stars = hfrs.len();
            let fraction = stars as f64 / base.len().min(field.len()) as f64;
            if stars < 3 || fraction < 0.5 {
                return Err("star_mismatch");
            }
            let hfr = median(&mut hfrs);
            for value in &mut hfrs {
                *value = (*value - hfr).abs();
            }
            let sigma = (1.4826 * median(&mut hfrs) / (stars as f64).sqrt()).max(0.08);
            Ok(Reading {
                hfr,
                sigma,
                stars,
                fraction,
            })
        })
    }
}

fn plausible(a: Sample, b: Sample) -> bool {
    (0.25..=4.0).contains(&(a.flux / b.flux))
}

fn nearest(points: &[Sample], center: Sample, dx: f64, dy: f64) -> Option<usize> {
    points
        .iter()
        .enumerate()
        .filter(|(_, point)| plausible(**point, center))
        .map(|(i, point)| {
            (
                i,
                (point.x - center.x - dx).powi(2) + (point.y - center.y - dy).powi(2),
            )
        })
        .filter(|(_, d)| *d <= MATCH_RADIUS.powi(2))
        .min_by(|a, b| a.1.total_cmp(&b.1))
        .map(|p| p.0)
}
