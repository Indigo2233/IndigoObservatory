//! Optional bounded elliptical fits. All samples and model coordinates are
//! linear detector pixels. No fitting work runs during a normal quick scan.
use super::distribution::{self, Point};
use super::layout::Orientation;
use super::source::{Candidate, Frame};
use super::{Budget, Measurement, ZONES, metric, profile};
use serde_json::{Value, json};

const LIMIT: usize = 32;
const PARAMS: usize = 7;
type Parameters = [f64; PARAMS];
type Matrix = [Parameters; PARAMS];

#[derive(Clone, Copy)]
pub(super) enum Model {
    Gaussian,
    Moffat4,
}

impl Model {
    pub fn requested(input: &Value) -> Measurement<Option<Self>> {
        match input.get("precise") {
            None | Some(Value::Bool(false)) => return Ok(None),
            Some(Value::Bool(true)) => (),
            _ => return Err("unsupported_method"),
        }
        match input.get("model").map(Value::as_str) {
            None | Some(Some("moffat4")) => Ok(Some(Self::Moffat4)),
            Some(Some("gaussian")) => Ok(Some(Self::Gaussian)),
            _ => Err("unsupported_method"),
        }
    }

    fn name(self) -> &'static str {
        match self {
            Self::Gaussian => "gaussian",
            Self::Moffat4 => "moffat4",
        }
    }

    // Normalized profile and derivative with respect to the quadratic form.
    fn evaluate(self, q: f64) -> (f64, f64) {
        match self {
            Self::Gaussian => {
                let value = (-0.5 * q).exp();
                (value, -0.5 * value)
            }
            Self::Moffat4 => {
                let inverse = 1.0 / (1.0 + q);
                let value = inverse.powi(4);
                (value, -4.0 * value * inverse)
            }
        }
    }

    fn half_height_factor(self) -> f64 {
        match self {
            Self::Gaussian => 2.0 * std::f64::consts::LN_2,
            Self::Moffat4 => 2.0_f64.powf(0.25) - 1.0,
        }
    }
}

pub(super) struct Samples<'a> {
    pub pixels: &'a [f64],
    pub indices: &'a [usize],
    pub side: usize,
    pub center: (f64, f64),
    pub axes: Option<(f64, f64)>,
    pub peak: f64,
    pub noise: f64,
}

pub(super) struct Estimate {
    point: Point,
    source: (f64, f64),
    major: Option<f64>,
    minor: Option<f64>,
    reason: Option<&'static str>,
    attempted: bool,
}

impl Estimate {
    pub(super) fn rejected(source: Point, reason: &'static str) -> Self {
        Self::failed(source, reason, false)
    }

    fn failed(source: Point, reason: &'static str, attempted: bool) -> Self {
        Self {
            point: Point {
                x: source.x,
                y: source.y,
                region: source.region,
                ..Point::default()
            },
            source: (source.x, source.y),
            major: None,
            minor: None,
            reason: Some(reason),
            attempted,
        }
    }

    fn as_json(&self) -> Value {
        let p = self.point;
        json!({
            "x":p.x,"y":p.y,"sourceX":self.source.0,"sourceY":self.source.1,"region":p.region,
            "status": if self.reason.is_none() {"valid"} else if self.attempted {"failed"} else {"rejected"},
            "reason":self.reason,"fwhmMajor":self.major,"fwhmMinor":self.minor,
            "fwhm":p.fwhm,"eccentricity":p.eccentricity,"angleDeg":p.angle,"residual":p.residual,
        })
    }
}

pub(super) struct Fits {
    model: Model,
    entries: Vec<Estimate>,
    timed_out: bool,
}

impl Fits {
    pub fn measure(
        frame: &Frame,
        candidates: &[Vec<Candidate>; ZONES],
        model: Model,
        budget: &Budget,
        workspace: &mut profile::Workspace,
    ) -> Measurement<Self> {
        let mut entries: Vec<Estimate> = Vec::new();
        let mut counts = [0; ZONES];
        for candidate in candidates.iter().flatten() {
            match budget.check() {
                Ok(()) => (),
                Err("timeout") => {
                    return Ok(Self {
                        model,
                        entries: Vec::new(),
                        timed_out: true,
                    });
                }
                Err(reason) => return Err(reason),
            }
            let (star, fit) = profile::measure(frame, candidate, Some(model), workspace);
            let source = star.point();
            let mut record = fit
                .unwrap_or_else(|| Estimate::rejected(source, star.reason.unwrap_or("aperture")));
            if record.attempted
                && entries.iter().any(|earlier| {
                    earlier.attempted
                        && (earlier.source.0 - source.x).hypot(earlier.source.1 - source.y) < 1.5
                })
            {
                continue;
            }
            let p = &mut record.point;
            p.region = frame.zone(p.x, p.y);
            if counts[p.region] < LIMIT {
                counts[p.region] += 1;
                entries.push(record);
            }
        }
        match budget.check() {
            Ok(()) => Ok(Self {
                model,
                entries,
                timed_out: false,
            }),
            Err("timeout") => Ok(Self {
                model,
                entries: Vec::new(),
                timed_out: true,
            }),
            Err(reason) => Err(reason),
        }
    }

    fn summary(&self, points: &[Point], region: Option<usize>) -> Value {
        let mut sampled = 0;
        let mut attempted = 0;
        let mut rejected = json!({});
        for entry in self
            .entries
            .iter()
            .filter(|s| region.is_none_or(|i| s.point.region == i))
        {
            sampled += 1;
            attempted += usize::from(entry.attempted);
            if let Some(reason) = entry.reason {
                rejected[reason] = json!(rejected[reason].as_u64().unwrap_or(0) + 1);
            }
        }
        let width = metric(points, region, |s| s.fwhm);
        let shape = metric(points, region, |s| s.eccentricity);
        let residual = metric(points, region, |s| s.residual);
        let (status, reason) = if self.timed_out {
            ("timeout", Some("timeout"))
        } else if attempted == 0 && rejected["undersampled"].is_number() {
            ("unmeasurable", Some("undersampled"))
        } else if attempted == 0 {
            ("few_stars", Some("no_stars"))
        } else if width.count == 0 {
            ("unmeasurable", Some("fit_failed"))
        } else if width.count < 3 {
            ("few_stars", Some("insufficient_stars"))
        } else if width.center.is_none() {
            ("few_stars", Some("insufficient_coverage"))
        } else {
            ("valid", None)
        };
        json!({
            "model":self.model.name(),"status":status,"reason":reason,"sampled":sampled,
            "attempted":attempted,"validStars":width.count,"coverage":width.coverage,"rejected":rejected,
            "fwhm":width.center,"fwhmMad":width.mad,"fwhmCount":width.count,
            "eccentricity":shape.center,"eccentricityMad":shape.mad,"eccentricityCount":shape.count,
            "residual":residual.center,"residualMad":residual.mad,
        })
    }

    pub fn as_json(
        &self,
        details: bool,
        size: (usize, usize),
        scales: &Value,
        orientation: Orientation,
    ) -> Value {
        let points: Vec<_> = self.entries.iter().map(|e| e.point).collect();
        let mut value = self.summary(&points, None);
        if details {
            value["perRegionLimit"] = json!(LIMIT);
            value["stars"] = Value::Array(self.entries.iter().map(Estimate::as_json).collect());
            value["regions"] = Value::Array(
                (0..ZONES)
                    .map(|i| {
                        let mut region = self.summary(&points, Some(i));
                        region["index"] = json!(i);
                        region
                    })
                    .collect(),
            );
            distribution::attach(&mut value, &points, size, scales, orientation, true);
        }
        value
    }
}

// The seven parameters are offset, amplitude, center dx/dy and a positive
// definite symmetric inverse shape matrix (xx, xy, yy). This avoids the
// singular angle parameter of a circular star. Coordinates are relative to
// the measured centroid and values are normalized by the measured peak.
struct Pixel {
    x: f64,
    y: f64,
    value: f64,
}

fn model_jacobian(model: Model, p: &Parameters, s: &Pixel) -> (f64, Parameters) {
    let [sky, peak, cx, cy, a, b, c] = *p;
    let (x, y) = (s.x - cx, s.y - cy);
    let (u, v) = (a * x + b * y, b * x + c * y);
    let (profile, slope) = model.evaluate(x * u + y * v);
    let gradient = peak * slope;
    (
        sky + peak * profile,
        [
            1.0,
            profile,
            -2.0 * u * gradient,
            -2.0 * v * gradient,
            x * x * gradient,
            2.0 * x * y * gradient,
            y * y * gradient,
        ],
    )
}

fn normal_equations(model: Model, p: &Parameters, samples: &[Pixel]) -> (f64, Matrix, Parameters) {
    let mut matrix = [[0.0; PARAMS]; PARAMS];
    let mut rhs = [0.0; PARAMS];
    let mut sum = 0.0;
    for s in samples {
        let (value, jac) = model_jacobian(model, p, s);
        let diff = s.value - value;
        sum += diff * diff;
        for (i, &d) in jac.iter().enumerate() {
            rhs[i] += diff * d;
            for (col, &other) in matrix[i].iter_mut().zip(&jac[..=i]) {
                *col += d * other;
            }
        }
    }
    (sum, matrix, rhs)
}

// Cholesky solve of a damped symmetric normal matrix. Only the lower half
// is stored. The damping term is scaled independently for each parameter.
fn step(mut a: Matrix, mut b: Parameters, damping: f64) -> Option<Parameters> {
    for i in 0..PARAMS {
        a[i][i] *= 1.0 + damping;
        for j in 0..=i {
            let sum: f64 = a[i][..j].iter().zip(&a[j][..j]).map(|(u, v)| u * v).sum();
            let pivot = a[i][j] - sum;
            if i == j {
                if pivot <= 1e-16 || !pivot.is_finite() {
                    return None;
                }
                a[i][i] = pivot.sqrt();
            } else {
                a[i][j] = pivot / a[j][j];
            }
        }
        let previous: f64 = a[i][..i].iter().zip(&b[..i]).map(|(u, v)| u * v).sum();
        b[i] = (b[i] - previous) / a[i][i];
    }
    for i in (0..PARAMS).rev() {
        let next: f64 = ((i + 1)..PARAMS).map(|j| a[j][i] * b[j]).sum();
        b[i] = (b[i] - next) / a[i][i];
    }
    Some(b)
}

fn feasible(p: &Parameters) -> bool {
    p.iter().all(|n| n.is_finite())
        && p[0].abs() < 0.5
        && (0.25..=4.0).contains(&p[1])
        && p[2].hypot(p[3]) < 3.0
        && p[4] > 0.0
        && p[6] > 0.0
        && p[4] * p[6] > p[5] * p[5]
}

fn optimize(model: Model, mut p: Parameters, samples: &[Pixel]) -> Measurement<(Parameters, f64)> {
    let (mut cost, mut matrix, mut rhs) = normal_equations(model, &p, samples);
    let mut damping = 1e-3;
    for _ in 0..24 {
        let delta = step(matrix, rhs, damping).ok_or("singular")?;
        // Large damping can force tiny steps even if no useful solution
        // exists. Only a small, weakly damped step is convergence evidence.
        if damping <= 1.0 && delta.iter().all(|v| v.abs() < 1e-7) {
            return Ok((p, cost));
        }
        let next = std::array::from_fn(|i| p[i] + delta[i]);
        if feasible(&next) {
            let (new_cost, new_matrix, new_rhs) = normal_equations(model, &next, samples);
            if new_cost < cost {
                let improvement = cost - new_cost;
                (p, cost, matrix, rhs) = (next, new_cost, new_matrix, new_rhs);
                if damping <= 1.0 && improvement < (cost * 1e-6).max(1e-11) {
                    return Ok((p, cost));
                }
                damping = (damping * 0.3).max(1e-8);
                continue;
            }
        }
        damping *= 10.0;
        if damping > 1e7 {
            break;
        }
    }
    Err("not_converged")
}

pub(super) fn fit(model: Model, source: Point, data: Samples<'_>) -> Estimate {
    let failed = |reason| Estimate::failed(source, reason, true);
    let Some((major, minor)) = data.axes else {
        return failed("invalid_moments");
    };
    if data.indices.len() < 20 || minor < 0.55 {
        return failed("undersampled");
    }
    if data.peak < 8.0 * data.noise {
        return failed("low_snr");
    }
    let samples: Vec<_> = data
        .indices
        .iter()
        .map(|&i| Pixel {
            x: (i % data.side) as f64 - data.center.0,
            y: (i / data.side) as f64 - data.center.1,
            value: data.pixels[i] / data.peak,
        })
        .collect();
    // For beta=4 the infinite-aperture second moment is alpha^2 / 4.
    let factor = match model {
        Model::Gaussian => 1.0,
        Model::Moffat4 => 0.25,
    };
    let (lo, hi) = (factor / major.powi(2), factor / minor.powi(2));
    let (s, c) = source.angle.unwrap_or(0.0).to_radians().sin_cos();
    let start = [
        0.0,
        1.0,
        0.0,
        0.0,
        lo * c * c + hi * s * s,
        (lo - hi) * c * s,
        lo * s * s + hi * c * c,
    ];
    let (p, cost) = match optimize(model, start, &samples) {
        Ok(out) => out,
        Err(reason) => return failed(reason),
    };
    let [sky, _, dx, dy, a, b, d] = p;
    let split = (a - d).hypot(2.0 * b);
    let (lo, hi) = (0.5 * (a + d - split), 0.5 * (a + d + split));
    if lo <= 0.0 || !hi.is_finite() {
        return failed("singular");
    }
    let major = 2.0 * (model.half_height_factor() / lo).sqrt();
    let minor = 2.0 * (model.half_height_factor() / hi).sqrt();
    if minor < 2.0 {
        return failed("undersampled");
    }
    if major > (samples.len() as f64 / std::f64::consts::PI).sqrt() * 1.5 {
        return failed("aperture");
    }
    // Relative L2 residual is dimensionless. Failed fits never supply widths
    // or directions to the measurement tables.
    let norm: f64 = samples.iter().map(|s| (s.value - sky).powi(2)).sum();
    let residual = (cost / norm).sqrt();
    if !residual.is_finite() || residual > 0.18 {
        return failed("high_residual");
    }
    let e = (1.0 - lo / hi).max(0.0).sqrt();
    Estimate {
        point: Point {
            x: source.x + dx,
            y: source.y + dy,
            region: source.region,
            fwhm: Some((major * minor).sqrt()),
            eccentricity: Some(e),
            angle: (e >= 0.2)
                .then(|| (0.5 * (-2.0 * b).atan2(d - a).to_degrees()).rem_euclid(180.0) % 180.0),
            residual: Some(residual),
            hfr: None,
        },
        source: (source.x, source.y),
        major: Some(major),
        minor: Some(minor),
        reason: None,
        attempted: true,
    }
}
