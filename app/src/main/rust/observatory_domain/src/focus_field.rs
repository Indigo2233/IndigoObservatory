//! Offline evidence from an opt-in autofocus sweep. This module accepts
//! recorded measurements only; it has no mechanism to request a device action.
mod curve;
mod matching;
#[cfg(test)]
mod tests;

use matching::Exposure;
use serde_json::{Value, json};
use std::collections::HashSet;

const VERSION: u64 = 1;
const COUNT: usize = 5;
const AREAS: [usize; COUNT] = [0, 2, 4, 6, 8];
// 17 planned positions, at most 8 extensions and 5 frames per position,
// leaving room for independently labeled baseline and validation exposures.
const MAX_FRAMES: usize = 160;

fn token<'a>(object: &'a Value, key: &str) -> Option<&'a str> {
    object[key].as_str().filter(|s| !s.trim().is_empty())
}

fn compatible_report(current: &Value, other: &Value) -> bool {
    other["version"] == VERSION
        && other["validated"] == true
        && other["fullField"] == true
        && other["simulated"] != true
        && other["interruption"].is_null()
        && other["status"] == "valid"
        && other["plane"]["unit"] == "steps"
        && current["signature"] == other["signature"]
        && current["direction"] == other["direction"]
        && current["method"] == other["method"]
        && current["width"] == other["width"]
        && current["height"] == other["height"]
        && (other.get("fieldCoverage").is_none()
            || full_coverage(other, layout(other).map(|g| (g.0, g.1))))
}

// All four independent signed contrasts are required. Even a significant
// first contrast cannot turn an incomplete historical plane into evidence.
fn different_plane(current: &Value, previous: &Value) -> Option<bool> {
    let mut different = false;
    for (value, sigma) in [
        ("leftRight", "leftRightSigma"),
        ("topBottom", "topBottomSigma"),
        ("cornerCenter", "cornerCenterSigma"),
        ("diagonal", "diagonalSigma"),
    ] {
        let change = (current[value].as_f64()? - previous[value].as_f64()?).abs();
        let a = current[sigma].as_f64()?;
        let b = previous[sigma].as_f64()?;
        let limit = 2.0 * a.hypot(b);
        if a <= 0.0 || b <= 0.0 || !limit.is_finite() || !change.is_finite() {
            return None;
        }
        different |= change > limit;
    }
    Some(different)
}

fn repeatability(current: &Value, previous: &[Value]) -> Value {
    if current["status"] != "valid" || current["fullField"] != true {
        return json!({"status":"unavailable","reason":"invalid_scan","count":0});
    }
    let mut scans = HashSet::new();
    let mut different = false;
    for prior in previous {
        let Some(id) = token(prior, "scanId") else {
            continue;
        };
        if current["scanId"] == id || !compatible_report(current, prior) || scans.contains(id) {
            continue;
        }
        if let Some(changed) = different_plane(&current["plane"], &prior["plane"]) {
            scans.insert(id);
            different |= changed;
        }
    }
    if scans.is_empty() {
        return json!({"status":"unavailable","reason":"insufficient_repeats","count":1});
    }
    json!({"status":if different {"different"} else {"consistent"},
        "reason":different.then_some("outside_uncertainty"),"count":1+scans.len()})
}

fn layout(frame: &Value) -> Option<(usize, usize, &str)> {
    let side = |key: &str| {
        frame[key]
            .as_u64()
            .filter(|v| (4..=65_536).contains(v))
            .map(|v| v as usize)
    };
    let method = token(frame, "method")?;
    if frame["version"] != VERSION || !matches!(method, "mono" | "bayer_bilinear") {
        return None;
    }
    Some((side("width")?, side("height")?, method))
}

// A crop at the sensor origin is still a crop. Use measured output size
// as an independent check, and never let a stale flag override geometry.
fn full_coverage(source: &Value, size: Option<(usize, usize)>) -> bool {
    let Some(geometry) = source.get("fieldCoverage") else {
        return source["fullField"] == true;
    };
    let Some(scale) = geometry["scale"].as_u64().filter(|&v| v > 0) else {
        return false;
    };
    // The ROI is in camera coordinates, before optional software binning.
    // Older summaries omit this factor and describe an unbinned delivered image.
    let software_bin = match geometry.get("softwareBin") {
        None => 1,
        Some(value) => match value.as_u64() {
            Some(bin) if bin > 0 => bin,
            _ => return false,
        },
    };
    let dimension = |roi: &str, output: &str, sensor: &str, actual: Option<usize>| {
        let Some(n) = geometry[roi].as_u64().filter(|v| (4..=65_536).contains(v)) else {
            return false;
        };
        let Some(delivered) = geometry[output].as_u64().filter(|&v| v >= 4) else {
            return false;
        };
        let Some(full) = geometry[sensor]
            .as_u64()
            .filter(|v| (4..=65_536).contains(v))
        else {
            return false;
        };
        // ASISetROIFormat rounds the full hardware-bin readout down to 8x2.
        // Accept only the exact native or driver maximum, never a tolerance.
        let alignment = if roi == "width" { 8 } else { 2 };
        let aligned = geometry["asiAligned"] == true && n == (full / scale / alignment) * alignment;
        // SoftwareBinning drops only the incomplete final bin on each edge.
        delivered == n / software_bin
            && actual.is_none_or(|v| v as u64 == delivered)
            && (aligned || n.checked_mul(scale) == Some(full))
    };
    // QHY reports the ROI relative to the effective area, but CropInfo
    // includes its offset inside the chip (including overscan columns).
    let origin = |active: &str, crop: &str| {
        let offset = geometry.get(active).map_or(Some(0), Value::as_u64);
        offset.is_some_and(|n| n <= 65_536 && geometry[crop].as_u64() == Some(n))
    };
    origin("activeX", "cropX")
        && origin("activeY", "cropY")
        && ["x", "y"]
            .iter()
            .all(|&key| geometry[key].as_u64() == Some(0))
        && dimension("width", "outputWidth", "sensorWidth", size.map(|v| v.0))
        && dimension("height", "outputHeight", "sensorHeight", size.map(|v| v.1))
}

// Keep failures in the same bounded vocabulary for recorded and live scans.
// Failed captures can have no position readback. Only consume measured points
// when the controller explicitly confirmed the requested position.
fn sample_issue(row: &Value) -> Option<&'static str> {
    let status = token(row, "status");
    if matches!(status, Some("valid" | "few_stars")) {
        return (row["positionVerified"] != true).then_some("invalid_position");
    }
    Some(match token(row, "reason").or(status) {
        Some("setup_changed") => "setup_changed",
        Some("timeout") => "timeout",
        Some("time_budget") => "time_budget",
        Some("cancelled") => "cancelled",
        Some("memory_budget") => "memory_budget",
        Some("missing_metadata" | "invalid_metadata") => "missing_metadata",
        Some("invalid_position") => "invalid_position",
        Some("non_monotonic") => "non_monotonic",
        Some("unsupported_format") => "unsupported_format",
        Some("invalid_sample" | "invalid_samples") => "invalid_sample",
        Some("read_error") => "read_error",
        Some("truncated") => "truncated",
        Some("insufficient_stars" | "few_stars" | "no_stars") => "insufficient_stars",
        Some("failed") => "failed",
        _ if row["positionVerified"] == false => "invalid_position",
        _ => "unavailable",
    })
}

pub fn focus_field(input: &Value) -> Result<Value, String> {
    let samples = input["samples"].as_array().ok_or("invalid_samples")?;
    let repeats = input
        .get("framesPerPosition")
        .map_or(Some(1), Value::as_u64)
        .filter(|n| (1..=5).contains(n))
        .ok_or("invalid_repetitions")? as usize;
    let previous = input["previous"].as_array().map_or(&[][..], Vec::as_slice);
    if samples.len() > MAX_FRAMES || previous.len() > 100 {
        return Err("too_many_samples".into());
    }
    let scan = token(input, "scanId");
    let signature = token(input, "signature");
    let direction = token(input, "direction").filter(|d| matches!(*d, "inward" | "outward"));
    let validated = input["validated"] == true;
    let mut issue = if scan.is_none() || signature.is_none() || direction.is_none() {
        Some("missing_metadata")
    } else if !validated {
        Some("validation_failed")
    } else {
        None
    };
    let mut shape = None;
    let mut full_field = true;
    let mut frames = Vec::new();
    let mut series = curve::Series::new();
    let mut seen = HashSet::new();
    for row in samples {
        if row["phase"] != "sweep" {
            continue;
        }
        let Some(position) = row["position"]
            .as_i64()
            .filter(|p| (0..=i64::from(i32::MAX)).contains(p))
        else {
            issue = Some("invalid_position");
            continue;
        };
        if let Some(id) = token(row, "frameId")
            && !seen.insert(id)
        {
            continue;
        }
        let observed = series.entry(position).or_default();
        let geometry = layout(row);
        if row.get("fieldCoverage").is_some() || row.get("fullField").is_some() {
            full_field &= full_coverage(row, geometry.map(|g| (g.0, g.1)));
        }
        if row
            .get("signature")
            .is_some_and(|v| v != &input["signature"])
            || row
                .get("direction")
                .is_some_and(|v| v != &input["direction"])
        {
            issue = Some("setup_changed");
            observed.push([Err("setup_changed"); COUNT]);
            continue;
        }
        if let Some(reason) = sample_issue(row) {
            if reason == "setup_changed" {
                issue = Some(reason);
            }
            observed.push([Err(reason); COUNT]);
            continue;
        }
        let Some(geometry) = geometry else {
            observed.push([Err("missing_metadata"); COUNT]);
            continue;
        };
        if shape.is_some_and(|s| s != geometry) {
            issue = Some("setup_changed");
            observed.push([Err("setup_changed"); COUNT]);
            continue;
        }
        shape = Some(geometry);
        if row["status"] == "few_stars" {
            observed.push([Err("insufficient_stars"); COUNT]);
        } else if let Some(frame) = Exposure::parse(row, position, geometry.0, geometry.1) {
            frames.push(frame);
        } else {
            observed.push([Err("invalid_sample"); COUNT]);
        }
    }
    if let Some(reference) = Exposure::reference(&frames) {
        for frame in &frames {
            series
                .entry(frame.position)
                .or_default()
                .push(frame.match_field(reference));
        }
    }
    let regions: Vec<_> = (0..COUNT)
        .map(|i| curve::regional(&series, i, repeats))
        .collect::<Result<_, _>>()?;
    let valid = regions.iter().filter(|r| r["valid"] == true).count();
    full_field &= full_coverage(input, shape.map(|g| (g.0, g.1)));
    let plane = if issue.is_none() && full_field {
        curve::plane(&regions)
    } else {
        None
    };
    let reason = issue.or_else(|| {
        if valid == 0 {
            curve::primary_reason(regions.iter().filter_map(|r| token(r, "reason")))
                .or(Some("too_few_samples"))
        } else if !full_field {
            Some("incomplete_field")
        } else if valid != COUNT {
            Some("incomplete_regions")
        } else {
            None
        }
    });
    let status = if reason.is_none() {
        "valid"
    } else if valid > 0 {
        "partial"
    } else {
        "unmeasurable"
    };
    let mut result = json!({
        "version":VERSION,"scanId":scan,"signature":signature,"direction":direction,
        "validated":validated,"fullField":full_field,"positions":series.len(),"sampleCount":frames.len(),
        "width":shape.map(|v|v.0),"height":shape.map(|v|v.1),"method":shape.map(|v|v.2),
        "status":status,"reason":reason,"validRegions":valid,"plane":plane,
    });
    result["regions"] = Value::Array(regions);
    result["repeatability"] = repeatability(&result, previous);
    Ok(result)
}
