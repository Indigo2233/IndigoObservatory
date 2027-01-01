//! Quick measurements of an immutable, linear science frame. Android owns the
//! file lease, header parsing and frame identity. Only metadata and bounded
//! results cross JNI; the image never becomes a JVM float array.
mod distribution;
mod focus_sample;
mod layout;
mod psf;
pub use layout::layout;
pub(crate) use layout::zone as image_zone;
mod profile;
mod source;
#[cfg(test)]
mod tests;

use serde_json::{Value, json};
use std::collections::HashMap;
use std::sync::{
    Arc, LazyLock, Mutex,
    atomic::{AtomicBool, Ordering},
};
use std::time::{Duration, Instant};

use distribution::Point;
use profile::Star;
use source::Frame;

const VERSION: u32 = 1;
const ZONES: usize = 9;
const PER_ZONE: usize = 8;
const INVALID: &str = "invalid_metadata";
const UNSUPPORTED: &str = "unsupported_format";
type Measurement<T> = Result<T, &'static str>;

// Register only active requests. A cancellation never outlives the request
// and a stale token cannot cancel the next exposure.
static ACTIVE: LazyLock<Mutex<HashMap<u64, Arc<AtomicBool>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

struct Budget {
    deadline: Instant,
    ticket: Option<(u64, Arc<AtomicBool>)>,
}

impl Budget {
    fn new(input: &Value) -> Measurement<Self> {
        let milliseconds = optional_u64(input, "timeoutMs", 5_000)?.min(60_000);
        let deadline = Instant::now() + Duration::from_millis(milliseconds);
        let ticket = if input.get("cancelToken").is_some() {
            let id = token(input).ok_or(INVALID)?;
            let flag = Arc::new(AtomicBool::new(false));
            let mut active = ACTIVE.lock().map_err(|_| "unavailable")?;
            if active.contains_key(&id) {
                return Err("duplicate_token");
            }
            active.insert(id, flag.clone());
            Some((id, flag))
        } else {
            None
        };
        Ok(Self { deadline, ticket })
    }

    fn check(&self) -> Measurement<()> {
        if self
            .ticket
            .as_ref()
            .is_some_and(|(_, flag)| flag.load(Ordering::Relaxed))
        {
            Err("cancelled")
        } else if Instant::now() >= self.deadline {
            Err("timeout")
        } else {
            Ok(())
        }
    }
}

impl Drop for Budget {
    fn drop(&mut self) {
        if let Some((id, _)) = self.ticket.as_ref()
            && let Ok(mut active) = ACTIVE.lock()
        {
            active.remove(id);
        }
    }
}

fn token(input: &Value) -> Option<u64> {
    input["cancelToken"].as_u64().filter(|id| *id != 0)
}

pub fn cancel(input: &Value) -> Result<Value, String> {
    let id = token(input).ok_or(INVALID)?;
    let active = ACTIVE.lock().map_err(|_| "unavailable")?;
    Ok(Value::Bool(active.get(&id).is_some_and(|flag| {
        flag.store(true, Ordering::Relaxed);
        true
    })))
}

fn optional_u64(input: &Value, key: &str, default: u64) -> Measurement<u64> {
    input
        .get(key)
        .map_or(Ok(default), |value| value.as_u64().ok_or(INVALID))
}

pub fn measure_fits(input: &Value) -> Result<Value, String> {
    let details = input["details"].as_bool().unwrap_or(false);
    let report = run(input).unwrap_or_else(|reason| Report {
        error: Some(reason),
        bayer: matches!(
            input["cfa"].as_str(),
            Some("RGGB" | "BGGR" | "GRBG" | "GBRG")
        ),
        ..Report::default()
    });
    Ok(report.as_json(details, input))
}

#[derive(Default)]
struct Report {
    detected: [usize; ZONES],
    valid: [usize; ZONES],
    stars: Vec<Star>,
    error: Option<&'static str>,
    bayer: bool,
    frame_size: (usize, usize),
    precise: Option<psf::Fits>,
    orientation: layout::Orientation,
}

fn run(input: &Value) -> Measurement<Report> {
    let model = psf::Model::requested(input)?;
    let orientation = layout::Orientation::parse(input)?;
    let budget = Budget::new(input)?;
    budget.check()?;
    let mut file = source::FileSource::open(input)?;
    let mut report = analyze(&file.frame, &budget, model, |bytes| {
        use std::io::Read;
        file.reader.read_exact(bytes).map_err(|_| "read_error")
    })?;
    file.verify()?;
    report.orientation = orientation;
    Ok(report)
}

fn analyze(
    frame: &Frame,
    budget: &Budget,
    model: Option<psf::Model>,
    read: impl FnMut(&mut [u8]) -> Measurement<()>,
) -> Measurement<Report> {
    let mut report = Report {
        bayer: frame.is_bayer(),
        frame_size: (frame.width, frame.height),
        ..Report::default()
    };
    let candidates = frame.detect(budget, &mut report.detected, read)?;
    let mut workspace = profile::Workspace::default();
    for (zone, peaks) in candidates.iter().enumerate() {
        for candidate in peaks {
            if report.valid[zone] == PER_ZONE {
                break;
            }
            budget.check()?;
            let (star, _) = profile::measure(frame, candidate, None, &mut workspace);
            // A broad star can have several weak search peaks in the noise,
            // yet all stamps converge on the same full-resolution centroid.
            if star.hfr.is_some() && report.stars.iter().any(|old| old.same_source(&star)) {
                report.detected[zone] -= 1;
                continue;
            }
            // The measured centroid, rather than a coarse search cell, owns
            // membership. Also move the detection when it straddles a border.
            if report.valid[star.region] == PER_ZONE {
                continue;
            }
            if star.region != zone {
                report.detected[zone] -= 1;
                report.detected[star.region] += 1;
            }
            if star.hfr.is_some() {
                report.valid[star.region] += 1;
            }
            report.stars.push(star);
        }
    }
    budget.check()?;
    if let Some(model) = model {
        // A fit uses the retained science stamps, never a second file read.
        // A failed or timed-out fit leaves the completed quick report intact.
        report.precise = Some(psf::Fits::measure(
            frame,
            &candidates,
            model,
            budget,
            &mut workspace,
        )?);
    }
    Ok(report)
}

pub(super) fn median(values: &mut [f64]) -> f64 {
    let middle = values.len() / 2;
    let even = values.len().is_multiple_of(2);
    let (lower, value, _) = values.select_nth_unstable_by(middle, f64::total_cmp);
    if even {
        (*value + lower.iter().copied().fold(f64::NEG_INFINITY, f64::max)) * 0.5
    } else {
        *value
    }
}

#[derive(Default)]
struct Metric {
    count: usize,
    coverage: usize,
    center: Option<f64>,
    mad: Option<f64>,
}

fn metric(stars: &[Point], zone: Option<usize>, select: fn(&Point) -> Option<f64>) -> Metric {
    let mut samples = Vec::new();
    let mut occupied = [false; ZONES];
    for star in stars {
        if zone.is_none_or(|index| star.region == index)
            && let Some(number) = select(star)
        {
            occupied[star.region] = true;
            samples.push(number);
        }
    }
    let mut result = Metric {
        count: samples.len(),
        coverage: occupied.iter().filter(|&&present| present).count(),
        ..Metric::default()
    };
    if samples.len() >= 3 && (zone.is_some() || result.coverage >= 2) {
        let center = median(&mut samples);
        samples.iter_mut().for_each(|s| *s = (*s - center).abs());
        result.center = Some(center);
        result.mad = Some(median(&mut samples));
    }
    result
}

impl Report {
    fn statistics(&self, points: &[Point], zone: Option<usize>) -> Value {
        let detected = zone.map_or_else(|| self.detected.iter().sum(), |i| self.detected[i]);
        let sampled = zone.map_or_else(
            || self.stars.len(),
            |i| self.stars.iter().filter(|s| s.region == i).count(),
        );
        let hfr = metric(points, zone, |s| s.hfr);
        let width = metric(points, zone, |s| s.fwhm);
        let shape = metric(points, zone, |s| s.eccentricity);
        let (status, reason) = match self.error {
            Some(reason @ ("timeout" | "cancelled")) => (reason, Some(reason)),
            Some(reason) => ("unmeasurable", Some(reason)),
            None if detected == 0 => ("few_stars", Some("no_stars")),
            None if hfr.count < 3 => ("few_stars", Some("insufficient_stars")),
            None if hfr.center.is_none() => ("few_stars", Some("insufficient_coverage")),
            None => ("valid", None),
        };
        json!({
            "status": status, "reason": reason,
            "detected": detected, "sampled": sampled, "coverage": hfr.coverage,
            "validStars": hfr.count, "hfr": hfr.center, "hfrMad": hfr.mad,
            "fwhmCount": width.count, "fwhm": width.center, "fwhmMad": width.mad,
            "fwhmCoverage": width.coverage,
            "eccentricityCount": shape.count, "eccentricity": shape.center,
            "eccentricityMad": shape.mad, "eccentricityCoverage": shape.coverage,
        })
    }

    fn as_json(&self, details: bool, input: &Value) -> Value {
        let points: Vec<_> = self.stars.iter().map(Star::point).collect();
        let mut value = self.statistics(&points, None);
        value["version"] = json!(VERSION);
        value["method"] = json!(if self.bayer { "bayer_bilinear" } else { "mono" });
        value["scope"] = json!("full_frame");
        for reason in [
            "hot_pixel",
            "saturated",
            "edge",
            "blended",
            "low_snr",
            "aperture",
        ] {
            value["rejected"][reason] = json!(
                self.stars
                    .iter()
                    .filter(|s| s.reason == Some(reason))
                    .count()
            );
        }
        if details {
            value["perRegionLimit"] = json!(PER_ZONE);
            value["stars"] = Value::Array(self.stars.iter().map(Star::as_json).collect());
            value["regions"] = Value::Array(
                (0..ZONES)
                    .map(|i| {
                        let mut region = self.statistics(&points, Some(i));
                        region["index"] = json!(i);
                        region
                    })
                    .collect(),
            );
            if self.error.is_none() {
                distribution::attach(
                    &mut value,
                    &points,
                    self.frame_size,
                    &input["scales"],
                    self.orientation,
                    false,
                );
            }
        }
        if let Some(fits) = &self.precise {
            value["psf"] = fits.as_json(
                details,
                self.frame_size,
                &input["psfScales"],
                self.orientation,
            );
        }
        value
    }
}
