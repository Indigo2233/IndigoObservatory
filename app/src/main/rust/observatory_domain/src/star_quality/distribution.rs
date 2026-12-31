//! Direction is axial (modulo 180 degrees). Sparse zones remain missing and
//! each metric has its own coverage, scale and support for comparisons.
use super::layout::Orientation;
use super::{ZONES, median, metric};
use serde_json::{Value, json};

#[derive(Default, Clone, Copy)]
pub(super) struct Point {
    pub x: f64,
    pub y: f64,
    pub region: usize,
    pub hfr: Option<f64>,
    pub fwhm: Option<f64>,
    pub eccentricity: Option<f64>,
    pub angle: Option<f64>,
    pub residual: Option<f64>,
}

type Select = fn(&Point) -> Option<f64>;

fn direction(points: &[Point], zone: Option<usize>) -> Value {
    let (mut x, mut y) = (0.0, 0.0);
    let mut count = 0;
    let mut zones = [false; ZONES];
    for p in points {
        if zone.is_some_and(|i| i != p.region) {
            continue;
        }
        let Some(degrees) = p.angle else {
            continue;
        };
        let (s, c) = (2.0 * degrees.to_radians()).sin_cos();
        x += c;
        y += s;
        count += 1;
        zones[p.region] = true;
    }
    let coverage = zones.iter().filter(|&&b| b).count();
    let concentration = if count > 0 {
        x.hypot(y) / count as f64
    } else {
        0.0
    };
    let reason = if count < 3 {
        Some("insufficient_stars")
    } else if zone.is_none() && coverage < 2 {
        Some("insufficient_coverage")
    } else if concentration < 0.65 {
        Some("dispersed")
    } else {
        None
    };
    let angle = reason
        .is_none()
        .then(|| (0.5 * y.atan2(x).to_degrees()).rem_euclid(180.0) % 180.0);
    json!({"angleDeg":angle,"count":count,"coverage":coverage,"reason":reason,
        "concentration": (count>0).then_some(concentration.min(1.0))})
}

fn supported_grid(points: &[Point], size: (usize, usize), select: Select) -> bool {
    let mut quadrants = [0_u8; ZONES];
    let mut counts = [0; ZONES];
    for p in points.iter().filter(|p| select(p).is_some()) {
        let cx = (p.region % 3) as f64 + 0.5;
        let cy = (p.region / 3) as f64 + 0.5;
        let right = (p.x + 0.5) * 3.0 >= cx * size.0 as f64;
        let lower = (p.y + 0.5) * 3.0 >= cy * size.1 as f64;
        quadrants[p.region] |= 1 << (usize::from(right) + 2 * usize::from(lower));
        counts[p.region] += 1;
    }
    // The regular quick budget is eight stars. It cannot produce a smooth
    // field. A precision run may qualify, separately for each metric.
    (0..ZONES).all(|i| counts[i] >= 12 && quadrants[i].count_ones() >= 3)
}

// Return a 7x7 bilinear trend on the convex hull of the nine zone centers.
// The outer sixth of the image is never extrapolated.
fn interior_grid(values: [f64; ZONES]) -> Value {
    let mut grid = Vec::with_capacity(49);
    for y in 0..7 {
        for x in 0..7 {
            let (u, v) = ((x / 3).min(1), (y / 3).min(1));
            let dx = (x - u * 3) as f64 / 3.0;
            let dy = (y - v * 3) as f64 / 3.0;
            let blend = |i: usize| values[i] * (1.0 - dx) + values[i + 1] * dx;
            let first = 3 * v + u;
            grid.push(blend(first) * (1.0 - dy) + blend(first + 3) * dy);
        }
    }
    json!({"side":7,"values":grid,"start":1.0/6.0,"end":5.0/6.0})
}

fn scale_limits(scale: &Value, values: &[Option<f64>; ZONES]) -> Option<(f64, f64)> {
    if let (Some(lo), Some(hi)) = (scale["min"].as_f64(), scale["max"].as_f64())
        && lo.is_finite()
        && hi.is_finite()
        && hi > lo
        && (hi - lo).is_finite()
    {
        return Some((lo, hi));
    }
    let mut available = values.iter().flatten().copied();
    let first = available.next()?;
    Some(available.fold((first, first), |(lo, hi), v| (lo.min(v), hi.max(v))))
}

fn compare(values: &[Option<f64>; ZONES], low: &[usize], high: &[usize]) -> Option<f64> {
    let group = |indices: &[usize]| {
        let mut valid = indices
            .iter()
            .map(|&i| values[i])
            .collect::<Option<Vec<f64>>>()?;
        Some(median(&mut valid))
    };
    Some(group(high)? - group(low)?)
}

fn distribution(
    points: &[Point],
    size: (usize, usize),
    select: Select,
    scale: &Value,
    unit: &str,
    orientation: Orientation,
) -> Value {
    let metrics: [_; ZONES] = std::array::from_fn(|i| metric(points, Some(i), select));
    let values = metrics.each_ref().map(|m| m.center);
    let mut deviations: Vec<_> = metrics.iter().filter_map(|m| m.mad).collect();
    let valid = deviations.len();
    let scatter = if valid > 0 {
        Some(median(&mut deviations))
    } else {
        None
    };
    let limits = scale_limits(scale, &values);
    let normalize = |v: f64| {
        let (lo, hi) = limits?;
        Some(if hi > lo {
            ((v - lo) / (hi - lo)).clamp(0.0, 1.0)
        } else {
            0.5
        })
    };
    let cells = values.map(|v| v.and_then(normalize));
    // Signed differences and their advice use the displayed sides. Keep star
    // positions, directions, map values and trends in source space for rendering.
    let mut displayed = [None; ZONES];
    for (index, &value) in values.iter().enumerate() {
        displayed[orientation.slot(index)] = value;
    }
    let lr = compare(&displayed, &[0, 3, 6], &[2, 5, 8]);
    let tb = compare(&displayed, &[0, 1, 2], &[6, 7, 8]);
    let cc = compare(&values, &[4], &[0, 2, 6, 8]);
    let ratio = cc
        .zip(values[4])
        .filter(|&(_, base)| base > 0.0)
        .map(|(d, base)| 1.0 + d / base);
    let threshold = 2.0
        * scatter
            .unwrap_or_default()
            .max(if unit == "px" { 0.05 } else { 0.02 });
    let strongest = [
        ("compare_left_right", lr),
        ("compare_top_bottom", tb),
        ("compare_corners", cc),
    ]
    .into_iter()
    .filter_map(|(name, d)| d.map(|v| (name, v.abs())))
    .max_by(|a, b| a.1.total_cmp(&b.1));
    let (reason, advice) = match strongest {
        None => (Some("insufficient_coverage"), "collect_more_stars"),
        Some((_, delta)) if delta <= threshold => (Some("within_scatter"), "repeat_same_setup"),
        Some((hint, _)) => (None, hint),
    };
    let trend = if valid == ZONES
        && supported_grid(points, size, select)
        && metrics.iter().all(|m| {
            m.mad.unwrap_or_default()
                <= if unit == "px" {
                    0.3 * m.center.unwrap_or_default()
                } else {
                    0.1
                }
        }) {
        interior_grid(values.map(Option::unwrap))
    } else {
        Value::Null
    };
    json!({"min":limits.map(|p|p.0),"max":limits.map(|p|p.1),"unit":unit,
        "validRegions":valid,"values":values,"cells":cells,"trend":trend,
        "leftRight":lr,"topBottom":tb,"cornerCenter":cc,"cornerCenterRatio":ratio,
        "scatter":scatter,"reason":reason,"advice":advice})
}

pub(super) fn attach(
    report: &mut Value,
    points: &[Point],
    size: (usize, usize),
    scales: &Value,
    orientation: Orientation,
    precise: bool,
) {
    report["direction"] = direction(points, None);
    for i in 0..ZONES {
        report["regions"][i]["direction"] = direction(points, Some(i));
    }
    let map = |select: Select, name: &str, unit: &str| {
        distribution(points, size, select, &scales[name], unit, orientation)
    };
    if !precise {
        report["distribution"]["hfr"] = map(|p| p.hfr, "hfr", "px");
    }
    report["distribution"]["fwhm"] = map(|p| p.fwhm, "fwhm", "px");
    report["distribution"]["eccentricity"] =
        map(|p| p.eccentricity, "eccentricity", "dimensionless");
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn opposing_axial_angles_agree_and_incoherent_axes_stay_hidden() {
        let field = |angles: [f64; 4]| {
            angles
                .into_iter()
                .enumerate()
                .map(|(i, a)| Point {
                    angle: Some(a),
                    region: i / 2,
                    ..Point::default()
                })
                .collect::<Vec<_>>()
        };
        let horizontal = field([1.0, 179.0, 1.0, 179.0]);
        let result = direction(&horizontal, None);
        let angle = result["angleDeg"].as_f64().unwrap();
        assert!(angle.min(180.0 - angle) < 0.0001);
        assert!(result["concentration"].as_f64().unwrap() > 0.99);
        let mixed = direction(&field([0.0, 90.0, 45.0, 135.0]), None);
        assert!(mixed["angleDeg"].is_null());
        assert_eq!(mixed["reason"], "dispersed");
        assert!(direction(&horizontal, Some(0))["angleDeg"].is_null());
    }

    #[test]
    fn concentrated_or_missing_regions_never_fill_a_grid() {
        let mut points = Vec::new();
        for i in 0..9 {
            for k in 0..12 {
                points.push(Point {
                    region: i,
                    x: (i % 3) as f64 * 100.0 + 15.0 + k as f64,
                    y: (i / 3) as f64 * 100.0 + 30.0,
                    fwhm: Some(3.0),
                    ..Point::default()
                });
            }
        }
        let show = |data: &[Point]| {
            distribution(
                data,
                (300, 300),
                |p| p.fwhm,
                &Value::Null,
                "px",
                Orientation::default(),
            )
        };
        let field = show(&points);
        assert!(field["trend"].is_null());
        assert_eq!(field["reason"], "within_scatter");
        assert_eq!(field["cells"][0], 0.5);
        points.retain(|p| p.region != 4);
        let missing = show(&points);
        assert!(missing["cells"][4].is_null());
        assert!(missing["cornerCenter"].is_null());
        assert!(missing["cornerCenterRatio"].is_null());
        assert_eq!(missing["validRegions"], 8);
    }

    #[test]
    fn scale_limits_are_stable_and_differences_within_scatter_are_not_warnings() {
        let mut points = Vec::new();
        for region in 0..9 {
            for d in [-0.6, 0.0, 0.6] {
                points.push(Point {
                    region,
                    fwhm: Some(2.0 + (region % 3) as f64 * 0.2 + d),
                    ..Point::default()
                });
            }
        }
        let fixed = json!({"min":1.0,"max":5.0});
        let field = distribution(
            &points,
            (300, 300),
            |p| p.fwhm,
            &fixed,
            "px",
            Orientation::default(),
        );
        assert_eq!(field["cells"][0], 0.25);
        assert_eq!(field["advice"], "repeat_same_setup");
        assert_eq!(field["reason"], "within_scatter");
        assert!((field["leftRight"].as_f64().unwrap() - 0.4).abs() < 1e-12);
    }
}
