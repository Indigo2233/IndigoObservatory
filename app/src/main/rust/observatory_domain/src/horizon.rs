use crate::astro::{self, Site};
use serde_json::{Value, json};
use std::cmp::Ordering;

pub(crate) const MIN_ALTITUDE_DEG: f64 = -15.0;
pub(crate) const MAX_ALTITUDE_DEG: f64 = 89.0;
const RIDGE_SAMPLE_COUNT: usize = 32;
const SIGNATURE_BINS: usize = 64;
const DUPLICATE_AZIMUTH_EPS_DEG: f64 = 1e-4;
const MAX_VISIBILITY_DURATION_MINUTES: i64 = 10_080;

#[derive(Clone, Copy, Debug, PartialEq)]
struct HorizonPoint {
    azimuth_deg: f64,
    altitude_deg: f64,
}

#[derive(Clone, Copy, Debug)]
struct HorizonQuadrants {
    north_deg: f64,
    east_deg: f64,
    south_deg: f64,
    west_deg: f64,
}

#[derive(Clone, Copy, Debug)]
struct HorizonSummary {
    min_altitude_deg: f64,
    max_altitude_deg: f64,
    mean_altitude_deg: f64,
    sky_clear_fraction: f64,
    max_obstruction_azimuth_deg: f64,
    quadrants: HorizonQuadrants,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct RidgeExtractionInput {
    pub(crate) width: usize,
    pub(crate) height: usize,
    pub(crate) pitch_deg: f64,
    pub(crate) roll_deg: f64,
    pub(crate) relative_azimuth_deg: f64,
    pub(crate) hfov_deg: f64,
    pub(crate) vfov_deg: f64,
}

#[derive(Clone, Copy, Debug)]
struct ScanSample {
    relative_azimuth_deg: f64,
    altitude_deg: f64,
    confidence: f64,
    manual: bool,
}

#[derive(Clone, Copy, Debug)]
struct ClearWindow {
    start_epoch_millis: i64,
    end_epoch_millis: i64,
    duration_minutes: i64,
    start_azimuth_deg: f64,
    end_azimuth_deg: f64,
    peak_altitude_deg: f64,
}

fn normalize_azimuth(degrees: f64) -> f64 {
    let wrapped = degrees.rem_euclid(360.0);
    if wrapped >= 360.0 || wrapped == 0.0 {
        0.0
    } else {
        wrapped
    }
}

fn normalize_signed_deg(degrees: f64) -> f64 {
    let mut wrapped = degrees.rem_euclid(360.0);
    if wrapped > 180.0 {
        wrapped -= 360.0;
    }
    if wrapped == 0.0 { 0.0 } else { wrapped }
}

fn clamp_altitude(altitude_deg: f64) -> f64 {
    altitude_deg.clamp(MIN_ALTITUDE_DEG, MAX_ALTITUDE_DEG)
}

fn required_f64(input: &Value, key: &str) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn optional_f64(input: &Value, key: &str) -> Result<Option<f64>, String> {
    let Some(value) = input.get(key) else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    value
        .as_f64()
        .filter(|v| v.is_finite())
        .map(Some)
        .ok_or_else(|| format!("invalid {key}"))
}

fn required_i64(input: &Value, key: &str) -> Result<i64, String> {
    input
        .get(key)
        .and_then(Value::as_i64)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn optional_i64(input: &Value, key: &str) -> Result<Option<i64>, String> {
    let Some(value) = input.get(key) else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    value
        .as_i64()
        .map(Some)
        .ok_or_else(|| format!("invalid {key}"))
}

fn optional_usize(input: &Value, key: &str) -> Result<Option<usize>, String> {
    let Some(value) = input.get(key) else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    let raw = value.as_u64().ok_or_else(|| format!("invalid {key}"))?;
    usize::try_from(raw)
        .map(Some)
        .map_err(|_| format!("invalid {key}"))
}

fn optional_bool(input: &Value, key: &str) -> Result<Option<bool>, String> {
    let Some(value) = input.get(key) else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    value
        .as_bool()
        .map(Some)
        .ok_or_else(|| format!("invalid {key}"))
}

fn parse_site(input: &Value) -> Result<Site, String> {
    let site = input
        .get("site")
        .filter(|value| value.is_object())
        .ok_or_else(|| "missing observer site".to_string())?;
    let latitude_deg = required_f64(site, "latitudeDeg")?;
    if !(-90.0..=90.0).contains(&latitude_deg) {
        return Err("site latitudeDeg out of range [-90, 90]".to_string());
    }
    let longitude_deg = required_f64(site, "longitudeDeg")?;
    let elevation_meters = optional_f64(site, "elevationMeters")?.unwrap_or(0.0);
    Ok(Site {
        latitude_deg,
        longitude_deg,
        elevation_meters,
    })
}

fn parse_points_array(input: &Value, key: &str) -> Result<Vec<HorizonPoint>, String> {
    let array = input
        .get(key)
        .and_then(Value::as_array)
        .ok_or_else(|| format!("missing or invalid {key}"))?;
    let mut points = Vec::with_capacity(array.len());
    for item in array {
        let azimuth_deg = required_f64(item, "azimuthDeg")?;
        let altitude_deg = required_f64(item, "altitudeDeg")?;
        points.push(HorizonPoint {
            azimuth_deg,
            altitude_deg,
        });
    }
    Ok(canonicalize_points(&points))
}

fn canonicalize_points(raw: &[HorizonPoint]) -> Vec<HorizonPoint> {
    let mut normalized: Vec<HorizonPoint> = raw
        .iter()
        .filter(|point| point.azimuth_deg.is_finite() && point.altitude_deg.is_finite())
        .map(|point| HorizonPoint {
            azimuth_deg: normalize_azimuth(point.azimuth_deg),
            altitude_deg: clamp_altitude(point.altitude_deg),
        })
        .collect();
    normalized.sort_by(|a, b| a.azimuth_deg.total_cmp(&b.azimuth_deg));

    let mut merged: Vec<(f64, f64, usize)> = Vec::with_capacity(normalized.len());
    for point in normalized {
        if let Some(last) = merged.last_mut()
            && (point.azimuth_deg - last.0).abs() <= DUPLICATE_AZIMUTH_EPS_DEG
        {
            last.1 += point.altitude_deg;
            last.2 += 1;
            continue;
        }
        merged.push((point.azimuth_deg, point.altitude_deg, 1));
    }

    if merged.len() >= 2 {
        let first_az = merged[0].0;
        let last_az = merged[merged.len() - 1].0;
        if (360.0 - last_az + first_az) <= DUPLICATE_AZIMUTH_EPS_DEG {
            let (_, last_sum, last_count) = merged.pop().expect("non-empty");
            merged[0].1 += last_sum;
            merged[0].2 += last_count;
        }
    }

    merged
        .into_iter()
        .map(|(azimuth_deg, alt_sum, count)| HorizonPoint {
            azimuth_deg,
            altitude_deg: clamp_altitude(alt_sum / count as f64),
        })
        .collect()
}

fn point_to_json(point: HorizonPoint) -> Value {
    json!({
        "azimuthDeg": point.azimuth_deg,
        "altitudeDeg": point.altitude_deg,
    })
}

fn points_to_json(points: &[HorizonPoint]) -> Value {
    Value::Array(points.iter().copied().map(point_to_json).collect())
}

fn summary_to_json(summary: HorizonSummary) -> Value {
    json!({
        "minAltitudeDeg": summary.min_altitude_deg,
        "maxAltitudeDeg": summary.max_altitude_deg,
        "meanAltitudeDeg": summary.mean_altitude_deg,
        "skyClearFraction": summary.sky_clear_fraction,
        "maxObstructionAzimuthDeg": summary.max_obstruction_azimuth_deg,
        "quadrants": {
            "northDeg": summary.quadrants.north_deg,
            "eastDeg": summary.quadrants.east_deg,
            "southDeg": summary.quadrants.south_deg,
            "westDeg": summary.quadrants.west_deg,
        }
    })
}

fn interpolate_horizon(points: &[HorizonPoint], azimuth_deg: f64) -> f64 {
    if points.is_empty() {
        return 0.0;
    }
    if points.len() == 1 {
        return points[0].altitude_deg;
    }
    let az = normalize_azimuth(azimuth_deg);
    let idx = points.partition_point(|point| point.azimuth_deg < az);
    if idx < points.len() && (points[idx].azimuth_deg - az).abs() <= 1e-9 {
        return points[idx].altitude_deg;
    }
    let (prev, next, span, offset) = if idx == 0 {
        let prev = points[points.len() - 1];
        let next = points[0];
        let span = (next.azimuth_deg + 360.0) - prev.azimuth_deg;
        let offset = (az + 360.0) - prev.azimuth_deg;
        (prev, next, span, offset)
    } else if idx == points.len() {
        let prev = points[points.len() - 1];
        let next = points[0];
        let span = (next.azimuth_deg + 360.0) - prev.azimuth_deg;
        let offset = az - prev.azimuth_deg;
        (prev, next, span, offset)
    } else {
        let prev = points[idx - 1];
        let next = points[idx];
        let span = next.azimuth_deg - prev.azimuth_deg;
        let offset = az - prev.azimuth_deg;
        (prev, next, span, offset)
    };
    let t = if span > 1e-12 {
        (offset / span).clamp(0.0, 1.0)
    } else {
        0.0
    };
    prev.altitude_deg + t * (next.altitude_deg - prev.altitude_deg)
}

fn compute_summary(points: &[HorizonPoint]) -> HorizonSummary {
    if points.is_empty() {
        return HorizonSummary {
            min_altitude_deg: 0.0,
            max_altitude_deg: 0.0,
            mean_altitude_deg: 0.0,
            sky_clear_fraction: 1.0,
            max_obstruction_azimuth_deg: 0.0,
            quadrants: HorizonQuadrants {
                north_deg: 0.0,
                east_deg: 0.0,
                south_deg: 0.0,
                west_deg: 0.0,
            },
        };
    }

    let mut min_alt = f64::INFINITY;
    let mut max_alt = f64::NEG_INFINITY;
    let mut max_az = 0.0;
    for point in points {
        if point.altitude_deg < min_alt {
            min_alt = point.altitude_deg;
        }
        if point.altitude_deg > max_alt {
            max_alt = point.altitude_deg;
            max_az = point.azimuth_deg;
        }
    }

    let mut alt_sum = 0.0;
    let mut clear_sum = 0.0;
    let mut north_sum = 0.0;
    let mut east_sum = 0.0;
    let mut south_sum = 0.0;
    let mut west_sum = 0.0;

    for deg in 0..360 {
        let az = deg as f64 + 0.5;
        let alt = interpolate_horizon(points, az);
        alt_sum += alt;
        let clamped_rad = alt.clamp(0.0, 90.0).to_radians();
        clear_sum += 1.0 - clamped_rad.sin();
        if !(45.0..315.0).contains(&az) {
            north_sum += alt;
        } else if az < 135.0 {
            east_sum += alt;
        } else if az < 225.0 {
            south_sum += alt;
        } else {
            west_sum += alt;
        }
    }

    HorizonSummary {
        min_altitude_deg: min_alt,
        max_altitude_deg: max_alt,
        mean_altitude_deg: alt_sum / 360.0,
        sky_clear_fraction: (clear_sum / 360.0).clamp(0.0, 1.0),
        max_obstruction_azimuth_deg: max_az,
        quadrants: HorizonQuadrants {
            north_deg: north_sum / 90.0,
            east_deg: east_sum / 90.0,
            south_deg: south_sum / 90.0,
            west_deg: west_sum / 90.0,
        },
    }
}

fn extract_name_metadata(comment_body: &str) -> Option<String> {
    let trimmed = comment_body.trim();
    let lower = trimmed.to_ascii_lowercase();
    let rest = if lower.starts_with("name:") || lower.starts_with("name=") {
        &trimmed[5..]
    } else {
        return None;
    };
    let candidate = rest.trim();
    if candidate.is_empty() {
        None
    } else {
        Some(candidate.to_string())
    }
}

fn extract_north_calibrated_metadata(comment_body: &str) -> Option<bool> {
    let lower = comment_body.trim().to_ascii_lowercase();
    let rest = [
        "northcalibrated",
        "north calibrated",
        "north_calibrated",
        "north-calibrated",
    ]
    .iter()
    .find_map(|prefix| lower.strip_prefix(*prefix))?
    .trim_start();
    let value = rest
        .strip_prefix(':')
        .or_else(|| rest.strip_prefix('='))?
        .trim();
    match value {
        "true" | "yes" | "1" => Some(true),
        "false" | "no" | "0" => Some(false),
        _ => None,
    }
}

fn strip_inline_comments(line: &str) -> &str {
    let mut cutoff = line.len();
    if let Some(pos) = line.find('#') {
        cutoff = cutoff.min(pos);
    }
    if let Some(pos) = line.find("//") {
        cutoff = cutoff.min(pos);
    }
    let slice = &line[..cutoff];
    if let Some(first_semi) = slice.find(';') {
        let before = &slice[..first_semi];
        let tokens_before = before
            .split(|c: char| c.is_whitespace() || c == ',')
            .filter(|t| !t.is_empty())
            .count();
        if tokens_before >= 2 {
            return before;
        }
        let after = &slice[first_semi + 1..];
        if let Some(second_semi) = after.find(';') {
            return &slice[..first_semi + 1 + second_semi];
        }
    }
    slice
}

pub fn parse_hrz(input: &Value) -> Result<Value, String> {
    let text = input
        .get("text")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing or invalid text".to_string())?;
    let text = text.strip_prefix('\u{FEFF}').unwrap_or(text);

    let mut raw_points = Vec::new();
    let mut name_hint: Option<String> = None;
    let mut north_calibrated: Option<bool> = None;
    let mut warnings = Vec::new();

    for (idx, raw_line) in text.lines().enumerate() {
        let line_no = idx + 1;
        let trimmed = raw_line.trim();
        if trimmed.is_empty() {
            continue;
        }
        if let Some(comment) = trimmed
            .strip_prefix('#')
            .or_else(|| trimmed.strip_prefix(';'))
            .or_else(|| trimmed.strip_prefix("//"))
        {
            if name_hint.is_none() {
                name_hint = extract_name_metadata(comment);
            }
            if north_calibrated.is_none() {
                north_calibrated = extract_north_calibrated_metadata(comment);
            }
            continue;
        }

        let cleaned = strip_inline_comments(trimmed).trim();
        if cleaned.is_empty() {
            continue;
        }

        let tokens: Vec<&str> = cleaned
            .split(|c: char| c.is_whitespace() || c == ',' || c == ';')
            .filter(|t| !t.is_empty())
            .collect();
        if tokens.len() < 2 {
            warnings.push(format!(
                "Line {line_no}: expected azimuth and altitude values"
            ));
            continue;
        }

        let az_str = tokens[0].trim_end_matches('°');
        let alt_str = tokens[1].trim_end_matches('°');
        let (Ok(az), Ok(alt)) = (az_str.parse::<f64>(), alt_str.parse::<f64>()) else {
            warnings.push(format!(
                "Line {line_no}: could not parse azimuth/altitude pair"
            ));
            continue;
        };
        if !az.is_finite() || !alt.is_finite() {
            warnings.push(format!(
                "Line {line_no}: non-finite azimuth or altitude value"
            ));
            continue;
        }
        if tokens.len() > 2 {
            warnings.push(format!(
                "Line {line_no}: ignored {} extra token(s)",
                tokens.len() - 2
            ));
        }
        if !(MIN_ALTITUDE_DEG..=MAX_ALTITUDE_DEG).contains(&alt) {
            warnings.push(format!(
                "Line {line_no}: clamped altitude {alt:.1} deg to [{MIN_ALTITUDE_DEG:.0}, {MAX_ALTITUDE_DEG:.0}]"
            ));
        }

        raw_points.push(HorizonPoint {
            azimuth_deg: az,
            altitude_deg: alt,
        });
    }

    let points = canonicalize_points(&raw_points);
    if points.is_empty() {
        return Err("horizon profile contains no valid azimuth/altitude points".to_string());
    }

    Ok(json!({
        "points": points_to_json(&points),
        "nameHint": name_hint,
        "northCalibrated": north_calibrated,
        "warnings": warnings,
    }))
}

pub fn format_hrz(input: &Value) -> Result<Value, String> {
    let name = input
        .get("name")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing or invalid name".to_string())?;
    let points = parse_points_array(input, "points")?;
    let latitude_deg = optional_f64(input, "latitudeDeg")?;
    let longitude_deg = optional_f64(input, "longitudeDeg")?;
    let source = input
        .get("source")
        .and_then(Value::as_str)
        .map(str::trim)
        .filter(|value| !value.is_empty());
    let north_calibrated = optional_bool(input, "northCalibrated")?;

    let clean_name = name.replace(['\r', '\n'], " ").trim().to_string();
    let mut out = String::new();
    out.push_str("# Indigo Observatory Horizon Profile\n");
    if !clean_name.is_empty() {
        out.push_str(&format!("# Name: {clean_name}\n"));
    }
    if let Some(src) = source {
        let clean_src = src.replace(['\r', '\n'], " ");
        out.push_str(&format!("# Source: {clean_src}\n"));
    }
    if let Some(calibrated) = north_calibrated {
        out.push_str(&format!("# NorthCalibrated: {calibrated}\n"));
    }
    if let (Some(lat), Some(lon)) = (latitude_deg, longitude_deg) {
        out.push_str(&format!("# Location: {lat:.5}, {lon:.5}\n"));
    }
    out.push_str("# Azimuth(deg) Altitude(deg)\n");
    for point in &points {
        out.push_str(&format!(
            "{:.2} {:.2}\n",
            point.azimuth_deg, point.altitude_deg
        ));
    }

    Ok(json!({ "text": out }))
}

pub fn sample_profile(input: &Value) -> Result<Value, String> {
    let points = parse_points_array(input, "points")?;
    let samples = if let Some(azimuths_val) = input.get("azimuthsDeg").filter(|v| !v.is_null()) {
        let array = azimuths_val
            .as_array()
            .ok_or_else(|| "invalid azimuthsDeg".to_string())?;
        let mut out = Vec::with_capacity(array.len());
        for value in array {
            let az = value
                .as_f64()
                .filter(|v| v.is_finite())
                .ok_or_else(|| "invalid azimuth value in azimuthsDeg".to_string())?;
            let norm_az = normalize_azimuth(az);
            out.push(HorizonPoint {
                azimuth_deg: norm_az,
                altitude_deg: interpolate_horizon(&points, norm_az),
            });
        }
        out
    } else {
        let step_deg = optional_f64(input, "stepDeg")?.unwrap_or(2.0);
        if !(step_deg > 0.0 && step_deg <= 360.0) {
            return Err("stepDeg must be in (0, 360]".to_string());
        }
        let mut out = Vec::new();
        let mut k = 0usize;
        loop {
            let az = k as f64 * step_deg;
            if az >= 360.0 - 1e-9 {
                break;
            }
            out.push(HorizonPoint {
                azimuth_deg: az,
                altitude_deg: interpolate_horizon(&points, az),
            });
            k += 1;
        }
        out
    };

    Ok(json!({ "samples": points_to_json(&samples) }))
}

pub fn summarize_profile(input: &Value) -> Result<Value, String> {
    let points = parse_points_array(input, "points")?;
    Ok(summary_to_json(compute_summary(&points)))
}

#[derive(Clone, Copy)]
struct Vec3 {
    x: f64,
    y: f64,
    z: f64,
}

impl Vec3 {
    fn dot(self, other: Self) -> f64 {
        self.x * other.x + self.y * other.y + self.z * other.z
    }

    fn cross(self, other: Self) -> Self {
        Self {
            x: self.y * other.z - self.z * other.y,
            y: self.z * other.x - self.x * other.z,
            z: self.x * other.y - self.y * other.x,
        }
    }

    fn norm(self) -> f64 {
        self.dot(self).sqrt()
    }

    fn normalized(self) -> Option<Self> {
        let n = self.norm();
        if n > 1e-12 {
            Some(Self {
                x: self.x / n,
                y: self.y / n,
                z: self.z / n,
            })
        } else {
            None
        }
    }
}

pub fn imu_attitude(input: &Value) -> Result<Value, String> {
    let qx = required_f64(input, "qx")?;
    let qy = required_f64(input, "qy")?;
    let qz = required_f64(input, "qz")?;
    let qw = required_f64(input, "qw")?;
    let rotation_raw = required_i64(input, "displayRotationDeg")?;
    let display_rotation = rotation_raw.rem_euclid(360);
    let display_up_device = match display_rotation {
        0 => Vec3 {
            x: 0.0,
            y: 1.0,
            z: 0.0,
        },
        90 => Vec3 {
            x: 1.0,
            y: 0.0,
            z: 0.0,
        },
        180 => Vec3 {
            x: 0.0,
            y: -1.0,
            z: 0.0,
        },
        270 => Vec3 {
            x: -1.0,
            y: 0.0,
            z: 0.0,
        },
        _ => {
            return Err("displayRotationDeg must be one of 0, 90, 180, 270".to_string());
        }
    };

    let q_norm = (qx * qx + qy * qy + qz * qz + qw * qw).sqrt();
    if q_norm < 1e-9 {
        return Err("quaternion magnitude must be positive".to_string());
    }
    let x = qx / q_norm;
    let y = qy / q_norm;
    let z = qz / q_norm;
    let w = qw / q_norm;

    // Device-to-world rotation matrix R (columns = rotated device basis vectors in world ENU).
    let r = [
        [
            1.0 - 2.0 * (y * y + z * z),
            2.0 * (x * y - z * w),
            2.0 * (x * z + y * w),
        ],
        [
            2.0 * (x * y + z * w),
            1.0 - 2.0 * (x * x + z * z),
            2.0 * (y * z - x * w),
        ],
        [
            2.0 * (x * z - y * w),
            2.0 * (y * z + x * w),
            1.0 - 2.0 * (x * x + y * y),
        ],
    ];

    // Rear camera optical axis is device (0, 0, -1).
    let look = Vec3 {
        x: -r[0][2],
        y: -r[1][2],
        z: -r[2][2],
    };
    let pitch_deg = look.z.clamp(-1.0, 1.0).asin().to_degrees();

    let horiz_sq = look.x * look.x + look.y * look.y;
    let (raw_yaw_deg, roll_deg) = if horiz_sq < 1e-10 {
        (0.0, 0.0)
    } else {
        let raw_yaw_deg = normalize_azimuth(look.x.atan2(look.y).to_degrees());
        let world_up = Vec3 {
            x: 0.0,
            y: 0.0,
            z: 1.0,
        };
        let display_up_world = Vec3 {
            x: r[0][0] * display_up_device.x
                + r[0][1] * display_up_device.y
                + r[0][2] * display_up_device.z,
            y: r[1][0] * display_up_device.x
                + r[1][1] * display_up_device.y
                + r[1][2] * display_up_device.z,
            z: r[2][0] * display_up_device.x
                + r[2][1] * display_up_device.y
                + r[2][2] * display_up_device.z,
        };
        let right0 = look.cross(world_up).normalized().unwrap_or(Vec3 {
            x: 1.0,
            y: 0.0,
            z: 0.0,
        });
        let up0 = right0.cross(look).normalized().unwrap_or(world_up);
        let cos_r = display_up_world.dot(up0);
        let sin_r = display_up_world.dot(right0);
        let roll_deg = sin_r.atan2(cos_r).to_degrees();
        (raw_yaw_deg, roll_deg)
    };

    Ok(json!({
        "rawYawDeg": raw_yaw_deg,
        "pitchDeg": pitch_deg,
        "rollDeg": roll_deg,
    }))
}

fn project_camera_ray(x_norm: f64, y_norm: f64, input: RidgeExtractionInput) -> (f64, f64) {
    let half_hfov_tan = (input.hfov_deg.to_radians() * 0.5).tan();
    let half_vfov_tan = (input.vfov_deg.to_radians() * 0.5).tan();
    let cx = (x_norm - 0.5) * 2.0 * half_hfov_tan;
    let cy = (0.5 - y_norm) * 2.0 * half_vfov_tan;

    let roll_rad = input.roll_deg.to_radians();
    let cos_r = roll_rad.cos();
    let sin_r = roll_rad.sin();
    let rx = cx * cos_r + cy * sin_r;
    let ry = -cx * sin_r + cy * cos_r;

    let pitch_rad = input.pitch_deg.to_radians();
    let cos_p = pitch_rad.cos();
    let sin_p = pitch_rad.sin();

    // Local ENU where camera center looks along azimuth 0 (+Y north, +X east, +Z up).
    let east = rx;
    let north = cos_p - ry * sin_p;
    let up = sin_p + ry * cos_p;
    let norm = (east * east + north * north + up * up).sqrt().max(1e-12);
    let altitude_deg = clamp_altitude((up / norm).clamp(-1.0, 1.0).asin().to_degrees());
    let delta_az_deg = east.atan2(north).to_degrees();
    (input.relative_azimuth_deg + delta_az_deg, altitude_deg)
}

fn downsample_plane(src: &[u8], width: usize, height: usize, gw: usize, gh: usize) -> Vec<f64> {
    let mut out = vec![0.0; gw * gh];
    if gw == width && gh == height {
        for (dst, &val) in out.iter_mut().zip(src.iter()) {
            *dst = f64::from(val);
        }
        return out;
    }
    for gy in 0..gh {
        let y0 = gy * height / gh;
        let y1 = ((gy + 1) * height / gh).max(y0 + 1).min(height);
        for gx in 0..gw {
            let x0 = gx * width / gw;
            let x1 = ((gx + 1) * width / gw).max(x0 + 1).min(width);
            let mut sum = 0.0;
            let mut count = 0usize;
            for y in y0..y1 {
                let row = y * width;
                for x in x0..x1 {
                    sum += f64::from(src[row + x]);
                    count += 1;
                }
            }
            out[gy * gw + gx] = sum / count.max(1) as f64;
        }
    }
    out
}

fn normalize_descriptor(raw: &[f64; SIGNATURE_BINS]) -> Vec<f64> {
    let mean = raw.iter().sum::<f64>() / SIGNATURE_BINS as f64;
    let centered: Vec<f64> = raw.iter().map(|value| value - mean).collect();
    let norm = centered
        .iter()
        .map(|value| value * value)
        .sum::<f64>()
        .sqrt();
    if norm < 1e-9 {
        vec![0.0; SIGNATURE_BINS]
    } else {
        centered.into_iter().map(|value| value / norm).collect()
    }
}

pub(crate) fn extract_horizon_ridge(
    luma: &[u8],
    blue_chroma: Option<&[u8]>,
    input: RidgeExtractionInput,
) -> Result<Value, String> {
    if input.width < 4 || input.height < 4 {
        return Err("image dimensions must be at least 4x4".to_string());
    }
    let expected = input
        .width
        .checked_mul(input.height)
        .ok_or_else(|| "image dimensions overflow".to_string())?;
    if luma.len() < expected {
        return Err("luma buffer is smaller than width * height".to_string());
    }
    if let Some(cb) = blue_chroma
        && cb.len() < expected
    {
        return Err("blue chroma buffer is smaller than width * height".to_string());
    }
    if !input.pitch_deg.is_finite()
        || !input.roll_deg.is_finite()
        || !input.relative_azimuth_deg.is_finite()
        || !input.hfov_deg.is_finite()
        || !input.vfov_deg.is_finite()
    {
        return Err("non-finite camera attitude or FOV parameter".to_string());
    }
    if !(1.0..=170.0).contains(&input.hfov_deg) || !(1.0..=170.0).contains(&input.vfov_deg) {
        return Err("camera FOV must be within [1, 170] degrees".to_string());
    }

    let gw = input.width.min(160);
    let gh = input.height.min(120);
    let luma_grid = downsample_plane(luma, input.width, input.height, gw, gh);
    let cb_grid = blue_chroma.map(|cb| downsample_plane(cb, input.width, input.height, gw, gh));

    let mut luma_norm = vec![0.0; gw * gh];
    let mut skyness = vec![0.0; gw * gh];
    for idx in 0..(gw * gh) {
        let l = (luma_grid[idx] / 255.0).clamp(0.0, 1.0);
        luma_norm[idx] = l;
        skyness[idx] = if let Some(ref cb) = cb_grid {
            let blue_boost = ((cb[idx] - 128.0).max(0.0) / 127.0).clamp(0.0, 1.0);
            ((l + 0.55 * blue_boost) / 1.25).clamp(0.0, 1.0)
        } else {
            l
        };
    }

    // Estimate sky vs ground reference skyness using top/bottom 20% pixels ordered along world-up.
    let roll_rad = input.roll_deg.to_radians();
    let sin_r = roll_rad.sin();
    let cos_r = roll_rad.cos();
    let half_hfov_tan = (input.hfov_deg.to_radians() * 0.5).tan();
    let half_vfov_tan = (input.vfov_deg.to_radians() * 0.5).tan();
    let mut elev_order: Vec<(f64, usize)> = Vec::with_capacity(gw * gh);
    for gy in 0..gh {
        let cy = (0.5 - (gy as f64 + 0.5) / gh as f64) * 2.0 * half_vfov_tan;
        for gx in 0..gw {
            let cx = ((gx as f64 + 0.5) / gw as f64 - 0.5) * 2.0 * half_hfov_tan;
            let up_proj = -cx * sin_r + cy * cos_r;
            elev_order.push((up_proj, gy * gw + gx));
        }
    }
    elev_order.sort_by(|a, b| a.0.total_cmp(&b.0));
    let ref_count = (elev_order.len() / 5).max(1);
    let ground_mean = elev_order[..ref_count]
        .iter()
        .map(|&(_, idx)| skyness[idx])
        .sum::<f64>()
        / ref_count as f64;
    let sky_mean = elev_order[elev_order.len() - ref_count..]
        .iter()
        .map(|&(_, idx)| skyness[idx])
        .sum::<f64>()
        / ref_count as f64;

    let sep = (sky_mean - ground_mean).max(0.0);
    let mid = ground_mean + 0.42 * sep;
    let denom = sep.max(0.05);

    // Viterbi DP over boundary states y in 0..=gh (rows 0..y are sky, rows y..gh are ground).
    let states = gh + 1;
    let lambda_per_px = 0.045 * (120.0 / gh as f64);
    let cliff_cap = 0.38;
    let edge_band = (gh / 40).clamp(1, 3);

    let mut prev_dp = vec![0.0_f64; states];
    let mut curr_dp = vec![0.0_f64; states];
    let mut fwd_cost = vec![0.0_f64; states];
    let mut fwd_arg = vec![0usize; states];
    let mut bwd_cost = vec![0.0_f64; states];
    let mut bwd_arg = vec![0usize; states];
    let mut backptr = vec![0_u16; gw * states];
    let mut prefix_ev = vec![0.0_f64; states];
    let mut prefix_sky = vec![0.0_f64; states];

    for x in 0..gw {
        prefix_ev[0] = 0.0;
        prefix_sky[0] = 0.0;
        for y in 0..gh {
            let s = skyness[y * gw + x];
            let ev = ((s - mid) / denom).clamp(-1.5, 1.5);
            prefix_ev[y + 1] = prefix_ev[y] + ev;
            prefix_sky[y + 1] = prefix_sky[y] + s;
        }
        let total_ev = prefix_ev[gh];

        if x == 0 {
            for y in 0..states {
                let region_score = (2.0 * prefix_ev[y] - total_ev) / gh as f64;
                let edge_drop = if y == 0 || y == gh {
                    0.0
                } else {
                    let above_start = y.saturating_sub(edge_band);
                    let below_end = (y + edge_band).min(gh);
                    let above_avg =
                        (prefix_sky[y] - prefix_sky[above_start]) / (y - above_start) as f64;
                    let below_avg =
                        (prefix_sky[below_end] - prefix_sky[y]) / (below_end - y) as f64;
                    ((above_avg - below_avg) / denom).clamp(-0.5, 2.0)
                };
                let center_tie = 1e-4 * (y as f64 / gh as f64 - 0.5).abs();
                prev_dp[y] = -(0.65 * region_score + 0.35 * edge_drop) + center_tie;
            }
            continue;
        }

        // O(H) exact cliff-capped L1 distance transform on prev_dp.
        let mut global_min_cost = f64::INFINITY;
        let mut global_min_y = 0usize;
        for (y, &cost) in prev_dp.iter().enumerate() {
            if cost < global_min_cost {
                global_min_cost = cost;
                global_min_y = y;
            }
        }

        fwd_cost[0] = prev_dp[0];
        fwd_arg[0] = 0;
        for y in 1..states {
            let step = fwd_cost[y - 1] + lambda_per_px;
            if step < prev_dp[y] {
                fwd_cost[y] = step;
                fwd_arg[y] = fwd_arg[y - 1];
            } else {
                fwd_cost[y] = prev_dp[y];
                fwd_arg[y] = y;
            }
        }

        bwd_cost[states - 1] = prev_dp[states - 1];
        bwd_arg[states - 1] = states - 1;
        for y in (0..(states - 1)).rev() {
            let step = bwd_cost[y + 1] + lambda_per_px;
            if step < prev_dp[y] {
                bwd_cost[y] = step;
                bwd_arg[y] = bwd_arg[y + 1];
            } else {
                bwd_cost[y] = prev_dp[y];
                bwd_arg[y] = y;
            }
        }

        let cliff_cost = global_min_cost + cliff_cap;
        let bp_row = x * states;
        for y in 0..states {
            let (mut best_trans, mut best_prev) = if fwd_cost[y] <= bwd_cost[y] {
                (fwd_cost[y], fwd_arg[y])
            } else {
                (bwd_cost[y], bwd_arg[y])
            };
            if cliff_cost < best_trans {
                best_trans = cliff_cost;
                best_prev = global_min_y;
            }

            let region_score = (2.0 * prefix_ev[y] - total_ev) / gh as f64;
            let edge_drop = if y == 0 || y == gh {
                0.0
            } else {
                let above_start = y.saturating_sub(edge_band);
                let below_end = (y + edge_band).min(gh);
                let above_avg =
                    (prefix_sky[y] - prefix_sky[above_start]) / (y - above_start) as f64;
                let below_avg = (prefix_sky[below_end] - prefix_sky[y]) / (below_end - y) as f64;
                ((above_avg - below_avg) / denom).clamp(-0.5, 2.0)
            };
            let center_tie = 1e-4 * (y as f64 / gh as f64 - 0.5).abs();
            curr_dp[y] = -(0.65 * region_score + 0.35 * edge_drop) + center_tie + best_trans;
            backptr[bp_row + y] = best_prev as u16;
        }
        std::mem::swap(&mut prev_dp, &mut curr_dp);
    }

    // Backtrack optimal skyline path across columns.
    let mut best_end_y = 0usize;
    let mut best_end_cost = f64::INFINITY;
    for (y, &cost) in prev_dp.iter().enumerate() {
        if cost < best_end_cost {
            best_end_cost = cost;
            best_end_y = y;
        }
    }
    let mut ridge_y = vec![0usize; gw];
    let mut cur_y = best_end_y;
    for x in (0..gw).rev() {
        ridge_y[x] = cur_y;
        if x > 0 {
            cur_y = usize::from(backptr[x * states + cur_y]);
        }
    }

    // Evaluate global contrast quality and low-light indicator along the extracted ridge.
    let mut above_sky_sum = 0.0;
    let mut above_luma_sum = 0.0;
    let mut above_count = 0usize;
    let mut below_sky_sum = 0.0;
    let mut below_luma_sum = 0.0;
    let mut below_count = 0usize;
    let mut edge_sum = 0.0;
    let mut edge_count = 0usize;
    let mut col_local_edge = vec![0.0_f64; gw];

    for (x, &ry) in ridge_y.iter().enumerate() {
        for y in 0..ry {
            let idx = y * gw + x;
            above_sky_sum += skyness[idx];
            above_luma_sum += luma_norm[idx];
            above_count += 1;
        }
        for y in ry..gh {
            let idx = y * gw + x;
            below_sky_sum += skyness[idx];
            below_luma_sum += luma_norm[idx];
            below_count += 1;
        }
        if ry > 0 && ry < gh {
            let above_start = ry.saturating_sub(edge_band);
            let below_end = (ry + edge_band).min(gh);
            let above_band: f64 = (above_start..ry).map(|y| skyness[y * gw + x]).sum::<f64>()
                / (ry - above_start) as f64;
            let below_band: f64 =
                (ry..below_end).map(|y| skyness[y * gw + x]).sum::<f64>() / (below_end - ry) as f64;
            let drop = (above_band - below_band).max(0.0);
            col_local_edge[x] = drop;
            edge_sum += drop;
            edge_count += 1;
        }
    }

    let above_sky_mean = if above_count > 0 {
        above_sky_sum / above_count as f64
    } else {
        sky_mean
    };
    let below_sky_mean = if below_count > 0 {
        below_sky_sum / below_count as f64
    } else {
        ground_mean
    };
    let above_luma_mean = if above_count > 0 {
        above_luma_sum / above_count as f64
    } else {
        elev_order[elev_order.len() - ref_count..]
            .iter()
            .map(|&(_, idx)| luma_norm[idx])
            .sum::<f64>()
            / ref_count as f64
    };
    let below_luma_mean = if below_count > 0 {
        below_luma_sum / below_count as f64
    } else {
        elev_order[..ref_count]
            .iter()
            .map(|&(_, idx)| luma_norm[idx])
            .sum::<f64>()
            / ref_count as f64
    };

    let separation = (above_sky_mean - below_sky_mean).max(0.0);
    let mean_edge_drop = if edge_count > 0 {
        edge_sum / edge_count as f64
    } else {
        0.0
    };
    let contrast_quality = (0.55 * (separation / 0.45).clamp(0.0, 1.0)
        + 0.45 * (mean_edge_drop / 0.35).clamp(0.0, 1.0))
    .clamp(0.0, 1.0);
    let low_light = above_luma_mean < 0.14
        || (above_luma_mean < 0.24 && (above_luma_mean - below_luma_mean) < 0.08)
        || contrast_quality < 0.18;

    // Project 32 sampled ridge columns across [0.08, 0.92] into normalized & 3D sky samples.
    let mut ridge_normalized = Vec::with_capacity(RIDGE_SAMPLE_COUNT);
    let mut samples = Vec::with_capacity(RIDGE_SAMPLE_COUNT);
    for i in 0..RIDGE_SAMPLE_COUNT {
        let x_norm = 0.08 + (i as f64 / (RIDGE_SAMPLE_COUNT - 1) as f64) * 0.84;
        let gx = ((x_norm * (gw - 1) as f64).round() as usize).min(gw - 1);
        let ry = ridge_y[gx];
        let y_norm = (ry as f64 / gh as f64).clamp(0.0, 1.0);
        let (rel_az, alt_deg) = project_camera_ray(x_norm, y_norm, input);

        let local_edge_score = (col_local_edge[gx] / 0.35).clamp(0.0, 1.0);
        let mut confidence = if ry == 0 || ry == gh {
            (0.25 * contrast_quality).clamp(0.0, 1.0)
        } else {
            (0.55 * contrast_quality + 0.45 * local_edge_score).clamp(0.0, 1.0)
        };
        if low_light {
            confidence *= 0.5;
        }

        ridge_normalized.push(json!({
            "x": x_norm,
            "y": y_norm,
        }));
        samples.push(json!({
            "relativeAzimuthDeg": rel_az,
            "altitudeDeg": alt_deg,
            "confidence": confidence,
        }));
    }

    let center_gx = gw / 2;
    let center_y_norm = (ridge_y[center_gx] as f64 / gh as f64).clamp(0.0, 1.0);
    let (_, center_altitude_deg) = project_camera_ray(0.5, center_y_norm, input);

    // Build 64-bin angular-uniform 1D descriptors for sub-degree visual loop closure.
    let mut raw_luma_sig = [0.0_f64; SIGNATURE_BINS];
    let mut raw_ridge_sig = [0.0_f64; SIGNATURE_BINS];
    let band_y0 = (gh / 10).min(gh.saturating_sub(1));
    let band_y1 = (gh * 9 / 10).max(band_y0 + 1).min(gh);
    for b in 0..SIGNATURE_BINS {
        let angle_rad =
            (((b as f64 + 0.5) / SIGNATURE_BINS as f64) - 0.5) * input.hfov_deg.to_radians();
        let x_norm = (0.5 + angle_rad.tan() / (2.0 * half_hfov_tan)).clamp(0.0, 1.0);
        let gx = ((x_norm * (gw - 1) as f64).round() as usize).min(gw - 1);
        let y_norm = (ridge_y[gx] as f64 / gh as f64).clamp(0.0, 1.0);
        let (_, alt_deg) = project_camera_ray(x_norm, y_norm, input);
        raw_ridge_sig[b] = alt_deg;

        let band_mean = (band_y0..band_y1)
            .map(|y| luma_norm[y * gw + gx])
            .sum::<f64>()
            / (band_y1 - band_y0).max(1) as f64;
        raw_luma_sig[b] = band_mean;
    }
    let signature = normalize_descriptor(&raw_luma_sig);
    let ridge_signature = normalize_descriptor(&raw_ridge_sig);

    Ok(json!({
        "ridgeNormalized": ridge_normalized,
        "samples": samples,
        "centerAltitudeDeg": center_altitude_deg,
        "contrastQuality": contrast_quality,
        "lowLight": low_light,
        "signature": signature,
        "ridgeSignature": ridge_signature,
    }))
}

fn parse_f64_vec(input: &Value, key: &str) -> Result<Vec<f64>, String> {
    let array = input
        .get(key)
        .and_then(Value::as_array)
        .ok_or_else(|| format!("missing or invalid {key}"))?;
    let mut out = Vec::with_capacity(array.len());
    for value in array {
        let num = value
            .as_f64()
            .filter(|v| v.is_finite())
            .ok_or_else(|| format!("invalid numeric entry in {key}"))?;
        out.push(num);
    }
    Ok(out)
}

fn ncc_at_lag(start: &[f64], current: &[f64], lag: isize) -> Option<f64> {
    let n = start.len() as isize;
    let i_start = (-lag).max(0) as usize;
    let i_end = (n - lag).min(n) as usize;
    let count = i_end.saturating_sub(i_start);
    if count < 8 {
        return None;
    }
    let mut sum_a = 0.0;
    let mut sum_b = 0.0;
    for i in i_start..i_end {
        let a = start[(i as isize + lag) as usize];
        let b = current[i];
        sum_a += a;
        sum_b += b;
    }
    let mean_a = sum_a / count as f64;
    let mean_b = sum_b / count as f64;
    let mut num = 0.0;
    let mut den_a = 0.0;
    let mut den_b = 0.0;
    for i in i_start..i_end {
        let da = start[(i as isize + lag) as usize] - mean_a;
        let db = current[i] - mean_b;
        num += da * db;
        den_a += da * da;
        den_b += db * db;
    }
    let denom = (den_a * den_b).sqrt();
    if denom < 1e-12 {
        None
    } else {
        Some((num / denom).clamp(-1.0, 1.0))
    }
}

pub fn match_loop_closure(input: &Value) -> Result<Value, String> {
    let start_sig = parse_f64_vec(input, "startSignature")?;
    let start_ridge = parse_f64_vec(input, "startRidgeSignature")?;
    let current_sig = parse_f64_vec(input, "currentSignature")?;
    let current_ridge = parse_f64_vec(input, "currentRidgeSignature")?;
    let accumulated_yaw_deg = required_f64(input, "accumulatedYawDeg")?;
    let hfov_deg = required_f64(input, "hfovDeg")?;

    let n = start_sig.len();
    if n < 16 || start_ridge.len() != n || current_sig.len() != n || current_ridge.len() != n {
        return Err("all signature vectors must have identical length >= 16".to_string());
    }
    if !(1.0..=170.0).contains(&hfov_deg) {
        return Err("hfovDeg must be within [1, 170] degrees".to_string());
    }

    let max_lag = 24_isize.min((n as isize) / 2 - 4).max(1);
    let lag_count = (2 * max_lag + 1) as usize;
    let mut scores = vec![0.0_f64; lag_count];
    let mut best_idx = max_lag as usize;
    let mut best_score = f64::NEG_INFINITY;

    for (idx, lag) in (-max_lag..=max_lag).enumerate() {
        let sig_ncc = ncc_at_lag(&start_sig, &current_sig, lag);
        let ridge_ncc = ncc_at_lag(&start_ridge, &current_ridge, lag);
        let combined = match (sig_ncc, ridge_ncc) {
            (Some(s), Some(r)) => 0.65 * s + 0.35 * r,
            (Some(s), None) => s,
            (None, Some(r)) => r,
            (None, None) => 0.0,
        };
        scores[idx] = combined;
        if combined > best_score {
            best_score = combined;
            best_idx = idx;
        }
    }

    let best_lag_int = best_idx as isize - max_lag;
    let mut refined_lag = best_lag_int as f64;
    let mut correlation = best_score.clamp(-1.0, 1.0);
    if best_idx > 0 && best_idx + 1 < lag_count {
        let y_m = scores[best_idx - 1];
        let y_0 = scores[best_idx];
        let y_p = scores[best_idx + 1];
        let denom = y_m - 2.0 * y_0 + y_p;
        if denom < -1e-12 {
            let delta = (0.5 * (y_m - y_p) / denom).clamp(-0.5, 0.5);
            refined_lag += delta;
            correlation = (y_0 - 0.25 * (y_m - y_p) * delta).clamp(-1.0, 1.0);
        }
    }

    let shift_deg = refined_lag * (hfov_deg / n as f64);
    let measured_loop_deg = accumulated_yaw_deg - shift_deg;
    let matched = correlation >= 0.62 && (325.0..=395.0).contains(&measured_loop_deg);
    let scale_factor = if (200.0..=520.0).contains(&measured_loop_deg) {
        360.0 / measured_loop_deg
    } else {
        1.0
    };

    Ok(json!({
        "matched": matched,
        "correlation": correlation,
        "shiftDeg": shift_deg,
        "measuredLoopDeg": measured_loop_deg,
        "scaleFactor": scale_factor,
    }))
}

fn weighted_median(entries: &mut [(f64, f64)]) -> f64 {
    entries.sort_by(|a, b| a.0.total_cmp(&b.0));
    let total_weight: f64 = entries.iter().map(|&(_, w)| w).sum();
    if total_weight <= 0.0 {
        return entries[entries.len() / 2].0;
    }
    let half = 0.5 * total_weight;
    let mut acc = 0.0;
    for &(val, w) in entries.iter() {
        acc += w;
        if acc >= half {
            return val;
        }
    }
    entries[entries.len() - 1].0
}

pub fn finalize_scan(input: &Value) -> Result<Value, String> {
    let raw_samples = input
        .get("samples")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing or invalid samples".to_string())?;
    if raw_samples.is_empty() {
        return Err("cannot finalize scan with zero samples".to_string());
    }

    let mut samples = Vec::with_capacity(raw_samples.len());
    for item in raw_samples {
        let relative_azimuth_deg = required_f64(item, "relativeAzimuthDeg")?;
        let altitude_deg = clamp_altitude(required_f64(item, "altitudeDeg")?);
        let confidence = required_f64(item, "confidence")?.clamp(0.0, 1.0);
        let manual = optional_bool(item, "manual")?.unwrap_or(false);
        samples.push(ScanSample {
            relative_azimuth_deg,
            altitude_deg,
            confidence,
            manual,
        });
    }

    let measured_loop_deg = optional_f64(input, "measuredLoopDeg")?;
    let (scale_factor, loop_drift_deg) = match measured_loop_deg {
        Some(loop_deg) if (320.0..=400.0).contains(&loop_deg) => {
            (360.0 / loop_deg, loop_deg - 360.0)
        }
        Some(loop_deg) => (1.0, loop_deg - 360.0),
        None => (1.0, 0.0),
    };

    let north_offset_deg = required_f64(input, "northOffsetDeg")?;
    let bin_step_deg = optional_f64(input, "binStepDeg")?.unwrap_or(2.0);
    if !(0.25..=30.0).contains(&bin_step_deg) {
        return Err("binStepDeg must be within [0.25, 30.0]".to_string());
    }
    let smooth_window_bins = optional_usize(input, "smoothWindowBins")?.unwrap_or(3);

    let num_bins = (360.0 / bin_step_deg).round().max(12.0) as usize;
    let step = 360.0 / num_bins as f64;

    let mut manual_bins: Vec<Vec<(f64, f64)>> = vec![Vec::new(); num_bins];
    let mut auto_bins: Vec<Vec<(f64, f64)>> = vec![Vec::new(); num_bins];
    for sample in samples {
        let az = normalize_azimuth(sample.relative_azimuth_deg * scale_factor + north_offset_deg);
        let bin = ((az / step).round() as usize) % num_bins;
        if sample.manual {
            manual_bins[bin].push((sample.altitude_deg, sample.confidence.max(0.5) * 10.0));
        } else {
            auto_bins[bin].push((sample.altitude_deg, sample.confidence.max(0.05)));
        }
    }

    let mut bin_alt: Vec<Option<f64>> = vec![None; num_bins];
    let mut bin_is_manual = vec![false; num_bins];
    let mut covered_indices = Vec::new();
    for i in 0..num_bins {
        if !manual_bins[i].is_empty() {
            let mut sum_w = 0.0;
            let mut sum_v = 0.0;
            for &(alt, w) in &manual_bins[i] {
                sum_v += alt * w;
                sum_w += w;
            }
            bin_alt[i] = Some(sum_v / sum_w.max(1e-9));
            bin_is_manual[i] = true;
            covered_indices.push(i);
        } else if !auto_bins[i].is_empty() {
            bin_alt[i] = Some(weighted_median(&mut auto_bins[i]));
            covered_indices.push(i);
        }
    }

    let coverage_fraction = covered_indices.len() as f64 / num_bins as f64;
    let mut filled = vec![0.0_f64; num_bins];
    if covered_indices.len() == 1 {
        let value = bin_alt[covered_indices[0]].unwrap_or(0.0);
        filled.fill(value);
    } else {
        for &idx in &covered_indices {
            filled[idx] = bin_alt[idx].unwrap_or(0.0);
        }
        let count = covered_indices.len();
        for c in 0..count {
            let a = covered_indices[c];
            let b = covered_indices[(c + 1) % count];
            let dist = if b > a { b - a } else { num_bins - a + b };
            if dist <= 1 {
                continue;
            }
            let va = filled[a];
            let vb = filled[b];
            for step_idx in 1..dist {
                let t = step_idx as f64 / dist as f64;
                filled[(a + step_idx) % num_bins] = va + t * (vb - va);
            }
        }
    }

    // Edge-preserving circular median + bilateral smoothing.
    let smoothed = if smooth_window_bins >= 3 && num_bins >= 5 {
        let radius = (smooth_window_bins / 2).clamp(1, 5);
        let mut median_pass = vec![0.0_f64; num_bins];
        let mut window_buf = Vec::with_capacity(2 * radius + 1);
        for i in 0..num_bins {
            if bin_is_manual[i] {
                median_pass[i] = filled[i];
                continue;
            }
            window_buf.clear();
            for d in -(radius as isize)..=(radius as isize) {
                let j = (i as isize + d).rem_euclid(num_bins as isize) as usize;
                window_buf.push(filled[j]);
            }
            window_buf.sort_by(f64::total_cmp);
            median_pass[i] = window_buf[window_buf.len() / 2];
        }

        let sigma_s = (radius as f64).max(1.0);
        let sigma_r = 4.0;
        let mut bilateral = vec![0.0_f64; num_bins];
        for i in 0..num_bins {
            if bin_is_manual[i] {
                bilateral[i] = median_pass[i];
                continue;
            }
            let center = median_pass[i];
            let mut w_sum = 0.0;
            let mut v_sum = 0.0;
            for d in -(radius as isize)..=(radius as isize) {
                let j = (i as isize + d).rem_euclid(num_bins as isize) as usize;
                let val = median_pass[j];
                let diff = val - center;
                let ws = (-0.5 * (d as f64 / sigma_s).powi(2)).exp();
                let wr = (-0.5 * (diff / sigma_r).powi(2)).exp();
                let w = ws * wr;
                v_sum += val * w;
                w_sum += w;
            }
            bilateral[i] = if w_sum > 1e-12 { v_sum / w_sum } else { center };
        }
        bilateral
    } else {
        filled
    };

    let points: Vec<HorizonPoint> = (0..num_bins)
        .map(|i| HorizonPoint {
            azimuth_deg: i as f64 * step,
            altitude_deg: clamp_altitude(smoothed[i]),
        })
        .collect();
    let summary = compute_summary(&points);

    Ok(json!({
        "points": points_to_json(&points),
        "coverageFraction": coverage_fraction,
        "scaleFactor": scale_factor,
        "loopDriftDeg": loop_drift_deg,
        "summary": summary_to_json(summary),
    }))
}

pub fn calibrate_north(input: &Value) -> Result<Value, String> {
    let points = parse_points_array(input, "points")?;
    let anchor_current = required_f64(input, "anchorCurrentAzimuthDeg")?;
    let anchor_true = required_f64(input, "anchorTrueAzimuthDeg")?;
    let delta_deg = normalize_signed_deg(anchor_true - anchor_current);

    let rotated_raw: Vec<HorizonPoint> = points
        .into_iter()
        .map(|point| HorizonPoint {
            azimuth_deg: normalize_azimuth(point.azimuth_deg + delta_deg),
            altitude_deg: point.altitude_deg,
        })
        .collect();
    let rotated = canonicalize_points(&rotated_raw);

    Ok(json!({
        "deltaDeg": delta_deg,
        "points": points_to_json(&rotated),
    }))
}

#[derive(Clone, Copy)]
struct VisibilitySpec<'a> {
    ra_deg: f64,
    dec_deg: f64,
    site: Site,
    min_altitude_deg: f64,
    margin_deg: f64,
    points: &'a [HorizonPoint],
}

#[derive(Clone, Copy)]
struct EpochEval {
    altitude_deg: f64,
    azimuth_deg: f64,
    horizon_deg: f64,
    clearance_deg: f64,
    visible: bool,
    obstructed: bool,
}

struct SweepOutcome {
    current: EpochEval,
    peak_altitude_deg: f64,
    peak_epoch_millis: i64,
    peak_clearance_deg: f64,
    windows: Vec<ClearWindow>,
}

impl VisibilitySpec<'_> {
    fn evaluate_with_ctx(self, ctx: astro::ReductionContext) -> EpochEval {
        let (altitude_deg, azimuth_deg) =
            astro::observed_position(self.ra_deg, self.dec_deg, self.site, None, ctx);
        let horizon_deg = interpolate_horizon(self.points, azimuth_deg);
        let horizon_floor = horizon_deg + self.margin_deg;
        let effective_floor = self.min_altitude_deg.max(horizon_floor);
        let clearance_deg = altitude_deg - horizon_floor;
        let visible = altitude_deg >= effective_floor;
        let obstructed = altitude_deg >= self.min_altitude_deg && altitude_deg < horizon_floor;
        EpochEval {
            altitude_deg,
            azimuth_deg,
            horizon_deg,
            clearance_deg,
            visible,
            obstructed,
        }
    }

    fn evaluate_at(self, epoch_millis: i64) -> EpochEval {
        let ctx = astro::reduction_context(epoch_millis, self.site);
        self.evaluate_with_ctx(ctx)
    }

    fn bisect_transition(self, mut t_lo: i64, clear_lo: bool, mut t_hi: i64) -> i64 {
        while t_hi - t_lo > 30_000 {
            let mid = t_lo + (t_hi - t_lo) / 2;
            let clear_mid = self.evaluate_at(mid).visible;
            if clear_mid == clear_lo {
                t_lo = mid;
            } else {
                t_hi = mid;
            }
        }
        if clear_lo { t_lo } else { t_hi }
    }
}

fn build_epoch_grid(start_epoch_millis: i64, duration_minutes: i64, step_minutes: i64) -> Vec<i64> {
    let end_epoch = start_epoch_millis + duration_minutes * 60_000;
    if duration_minutes == 0 {
        return vec![start_epoch_millis];
    }
    let step_ms = step_minutes * 60_000;
    let mut epochs = Vec::with_capacity((duration_minutes / step_minutes + 2) as usize);
    let mut cursor = start_epoch_millis;
    while cursor < end_epoch {
        epochs.push(cursor);
        cursor = cursor.saturating_add(step_ms);
    }
    epochs.push(end_epoch);
    epochs
}

fn sweep_windows(
    spec: VisibilitySpec<'_>,
    epochs: &[i64],
    contexts: &[astro::ReductionContext],
) -> SweepOutcome {
    let first = spec.evaluate_with_ctx(contexts[0]);
    let mut peak_altitude_deg = first.altitude_deg;
    let mut peak_epoch_millis = epochs[0];
    let mut peak_clearance_deg = first.clearance_deg;

    if epochs.len() == 1 {
        return SweepOutcome {
            current: first,
            peak_altitude_deg,
            peak_epoch_millis,
            peak_clearance_deg,
            windows: Vec::new(),
        };
    }

    let mut windows = Vec::new();
    let mut in_window = first.visible;
    let mut win_start = epochs[0];
    let mut win_start_az = first.azimuth_deg;
    let mut win_peak_alt = first.altitude_deg;

    let mut prev_t = epochs[0];
    let mut prev_clear = first.visible;

    for idx in 1..epochs.len() {
        let t = epochs[idx];
        let eval = spec.evaluate_with_ctx(contexts[idx]);
        if eval.altitude_deg > peak_altitude_deg {
            peak_altitude_deg = eval.altitude_deg;
            peak_epoch_millis = t;
        }
        if eval.clearance_deg > peak_clearance_deg {
            peak_clearance_deg = eval.clearance_deg;
        }

        if !prev_clear && eval.visible {
            let boundary = spec.bisect_transition(prev_t, false, t);
            let b_eval = spec.evaluate_at(boundary);
            in_window = true;
            win_start = boundary;
            win_start_az = b_eval.azimuth_deg;
            win_peak_alt = b_eval.altitude_deg.max(eval.altitude_deg);
        } else if prev_clear && !eval.visible {
            let boundary = spec.bisect_transition(prev_t, true, t);
            let b_eval = spec.evaluate_at(boundary);
            win_peak_alt = win_peak_alt.max(b_eval.altitude_deg);
            let duration_minutes = ((boundary - win_start).max(0) + 30_000) / 60_000;
            windows.push(ClearWindow {
                start_epoch_millis: win_start,
                end_epoch_millis: boundary,
                duration_minutes,
                start_azimuth_deg: win_start_az,
                end_azimuth_deg: b_eval.azimuth_deg,
                peak_altitude_deg: win_peak_alt,
            });
            in_window = false;
        } else if in_window {
            win_peak_alt = win_peak_alt.max(eval.altitude_deg);
        }

        prev_t = t;
        prev_clear = eval.visible;
    }

    if in_window {
        let end_t = *epochs.last().expect("non-empty epochs");
        let end_eval = spec.evaluate_with_ctx(*contexts.last().expect("non-empty contexts"));
        win_peak_alt = win_peak_alt.max(end_eval.altitude_deg);
        let duration_minutes = ((end_t - win_start).max(0) + 30_000) / 60_000;
        windows.push(ClearWindow {
            start_epoch_millis: win_start,
            end_epoch_millis: end_t,
            duration_minutes,
            start_azimuth_deg: win_start_az,
            end_azimuth_deg: end_eval.azimuth_deg,
            peak_altitude_deg: win_peak_alt,
        });
    }

    SweepOutcome {
        current: first,
        peak_altitude_deg,
        peak_epoch_millis,
        peak_clearance_deg,
        windows,
    }
}

pub fn target_visibility(input: &Value) -> Result<Value, String> {
    let ra_deg = required_f64(input, "raDeg")?;
    let dec_deg = required_f64(input, "decDeg")?;
    if !(-90.0..=90.0).contains(&dec_deg) {
        return Err("decDeg out of range [-90, 90]".to_string());
    }
    let site = parse_site(input)?;
    let start_epoch_millis = required_i64(input, "startEpochMillis")?;
    let duration_minutes = optional_i64(input, "durationMinutes")?.unwrap_or(720);
    if !(0..=MAX_VISIBILITY_DURATION_MINUTES).contains(&duration_minutes) {
        return Err(format!(
            "durationMinutes must be in [0, {MAX_VISIBILITY_DURATION_MINUTES}]"
        ));
    }
    let step_minutes = optional_i64(input, "stepMinutes")?.unwrap_or(5);
    if !(1..=60).contains(&step_minutes) {
        return Err("stepMinutes must be in [1, 60]".to_string());
    }
    let min_altitude_deg = optional_f64(input, "minAltitudeDeg")?.unwrap_or(15.0);
    let margin_deg = optional_f64(input, "marginDeg")?.unwrap_or(0.0);
    let points = parse_points_array(input, "points")?;

    let epochs = build_epoch_grid(start_epoch_millis, duration_minutes, step_minutes);
    let contexts: Vec<astro::ReductionContext> = epochs
        .iter()
        .map(|&epoch| astro::reduction_context(epoch, site))
        .collect();

    let spec = VisibilitySpec {
        ra_deg,
        dec_deg,
        site,
        min_altitude_deg,
        margin_deg,
        points: &points,
    };
    let outcome = sweep_windows(spec, &epochs, &contexts);
    let total_visible_minutes: i64 = outcome.windows.iter().map(|w| w.duration_minutes).sum();

    let windows_json: Vec<Value> = outcome
        .windows
        .iter()
        .map(|w| {
            json!({
                "startEpochMillis": w.start_epoch_millis,
                "endEpochMillis": w.end_epoch_millis,
                "durationMinutes": w.duration_minutes,
                "startAzimuthDeg": w.start_azimuth_deg,
                "endAzimuthDeg": w.end_azimuth_deg,
                "peakAltitudeDeg": w.peak_altitude_deg,
            })
        })
        .collect();

    Ok(json!({
        "currentAltitudeDeg": outcome.current.altitude_deg,
        "currentAzimuthDeg": outcome.current.azimuth_deg,
        "currentHorizonDeg": outcome.current.horizon_deg,
        "currentClearanceDeg": outcome.current.clearance_deg,
        "isVisibleNow": outcome.current.visible,
        "isObstructedNow": outcome.current.obstructed,
        "peakAltitudeDeg": outcome.peak_altitude_deg,
        "peakEpochMillis": outcome.peak_epoch_millis,
        "peakClearanceDeg": outcome.peak_clearance_deg,
        "totalVisibleMinutes": total_visible_minutes,
        "windows": windows_json,
    }))
}

struct RankedTargetRow {
    id: String,
    altitude_deg: f64,
    azimuth_deg: f64,
    horizon_altitude_deg: f64,
    clearance_deg: f64,
    is_visible_now: bool,
    is_obstructed_now: bool,
    next_window_start_millis: Option<i64>,
    next_window_end_millis: Option<i64>,
    total_visible_minutes: i64,
    magnitude: Option<f64>,
}

impl RankedTargetRow {
    fn visible_score(&self) -> f64 {
        let mag = self.magnitude.unwrap_or(12.0).clamp(-5.0, 20.0);
        self.clearance_deg.min(60.0) + self.altitude_deg.min(75.0) * 0.4 - mag * 1.5
    }

    fn rank_tier(&self) -> u8 {
        if self.is_visible_now {
            0
        } else if self.next_window_start_millis.is_some() {
            1
        } else {
            2
        }
    }
}

fn compare_ranked_targets(a: &RankedTargetRow, b: &RankedTargetRow) -> Ordering {
    let tier_ord = a.rank_tier().cmp(&b.rank_tier());
    if tier_ord != Ordering::Equal {
        return tier_ord;
    }
    match a.rank_tier() {
        0 => b
            .visible_score()
            .total_cmp(&a.visible_score())
            .then_with(|| b.clearance_deg.total_cmp(&a.clearance_deg))
            .then_with(|| b.altitude_deg.total_cmp(&a.altitude_deg))
            .then_with(|| b.total_visible_minutes.cmp(&a.total_visible_minutes))
            .then_with(|| a.id.cmp(&b.id)),
        1 => a
            .next_window_start_millis
            .cmp(&b.next_window_start_millis)
            .then_with(|| b.total_visible_minutes.cmp(&a.total_visible_minutes))
            .then_with(|| b.clearance_deg.total_cmp(&a.clearance_deg))
            .then_with(|| {
                a.magnitude
                    .unwrap_or(99.0)
                    .total_cmp(&b.magnitude.unwrap_or(99.0))
            })
            .then_with(|| a.id.cmp(&b.id)),
        _ => b
            .clearance_deg
            .total_cmp(&a.clearance_deg)
            .then_with(|| b.altitude_deg.total_cmp(&a.altitude_deg))
            .then_with(|| a.id.cmp(&b.id)),
    }
}

pub fn rank_targets(input: &Value) -> Result<Value, String> {
    let site = parse_site(input)?;
    let epoch_millis = required_i64(input, "epochMillis")?;
    let window_minutes = optional_i64(input, "windowMinutes")?.unwrap_or(480);
    if !(0..=MAX_VISIBILITY_DURATION_MINUTES).contains(&window_minutes) {
        return Err(format!(
            "windowMinutes must be in [0, {MAX_VISIBILITY_DURATION_MINUTES}]"
        ));
    }
    let step_minutes = optional_i64(input, "stepMinutes")?.unwrap_or(15);
    if !(1..=60).contains(&step_minutes) {
        return Err("stepMinutes must be in [1, 60]".to_string());
    }
    let min_altitude_deg = optional_f64(input, "minAltitudeDeg")?.unwrap_or(15.0);
    let margin_deg = optional_f64(input, "marginDeg")?.unwrap_or(0.0);
    let include_all = optional_bool(input, "includeAll")?.unwrap_or(false);
    let limit = match optional_usize(input, "limit")? {
        Some(value) => Some(value),
        None if include_all => None,
        None => Some(12),
    };
    let points = parse_points_array(input, "points")?;
    let targets = input
        .get("targets")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing or invalid targets".to_string())?;

    let epochs = build_epoch_grid(epoch_millis, window_minutes, step_minutes);
    let contexts: Vec<astro::ReductionContext> = epochs
        .iter()
        .map(|&epoch| astro::reduction_context(epoch, site))
        .collect();

    let mut ranked = Vec::with_capacity(targets.len());
    for target in targets {
        let id = target
            .get("id")
            .and_then(Value::as_str)
            .ok_or_else(|| "target missing id".to_string())?
            .to_string();
        let ra_deg = required_f64(target, "raDeg")?;
        let dec_deg = required_f64(target, "decDeg")?;
        if !(-90.0..=90.0).contains(&dec_deg) {
            return Err(format!("target {id} decDeg out of range [-90, 90]"));
        }
        let magnitude = optional_f64(target, "magnitude")?;

        let spec = VisibilitySpec {
            ra_deg,
            dec_deg,
            site,
            min_altitude_deg,
            margin_deg,
            points: &points,
        };
        let outcome = sweep_windows(spec, &epochs, &contexts);
        let total_visible_minutes: i64 = outcome.windows.iter().map(|w| w.duration_minutes).sum();
        let first_window = outcome.windows.first().copied();

        if !include_all && !outcome.current.visible && first_window.is_none() {
            continue;
        }

        ranked.push(RankedTargetRow {
            id,
            altitude_deg: outcome.current.altitude_deg,
            azimuth_deg: outcome.current.azimuth_deg,
            horizon_altitude_deg: outcome.current.horizon_deg,
            clearance_deg: outcome.current.clearance_deg,
            is_visible_now: outcome.current.visible,
            is_obstructed_now: outcome.current.obstructed,
            next_window_start_millis: first_window.map(|w| w.start_epoch_millis),
            next_window_end_millis: first_window.map(|w| w.end_epoch_millis),
            total_visible_minutes,
            magnitude,
        });
    }

    ranked.sort_by(compare_ranked_targets);
    if let Some(lim) = limit {
        ranked.truncate(lim);
    }

    let results: Vec<Value> = ranked
        .into_iter()
        .map(|row| {
            json!({
                "id": row.id,
                "altitudeDeg": row.altitude_deg,
                "azimuthDeg": row.azimuth_deg,
                "horizonAltitudeDeg": row.horizon_altitude_deg,
                "clearanceDeg": row.clearance_deg,
                "isVisibleNow": row.is_visible_now,
                "isObstructedNow": row.is_obstructed_now,
                "nextWindowStartMillis": row.next_window_start_millis,
                "nextWindowEndMillis": row.next_window_end_millis,
                "totalVisibleMinutes": row.total_visible_minutes,
            })
        })
        .collect();

    Ok(json!({ "results": results }))
}

pub fn project_touch_samples(input: &Value) -> Result<Value, String> {
    let raw_points = input
        .get("points")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing or invalid points".to_string())?;
    let pitch_deg = required_f64(input, "pitchDeg")?;
    let roll_deg = required_f64(input, "rollDeg")?;
    let relative_azimuth_deg = required_f64(input, "relativeAzimuthDeg")?;
    let hfov_deg = required_f64(input, "hfovDeg")?.clamp(10.0, 160.0);
    let vfov_deg = required_f64(input, "vfovDeg")?.clamp(10.0, 160.0);

    let ray_input = RidgeExtractionInput {
        width: 1,
        height: 1,
        pitch_deg,
        roll_deg,
        relative_azimuth_deg,
        hfov_deg,
        vfov_deg,
    };

    let mut samples = Vec::with_capacity(raw_points.len());
    for item in raw_points {
        let x_norm = required_f64(item, "xNorm")?.clamp(0.0, 1.0);
        let y_norm = required_f64(item, "yNorm")?.clamp(0.0, 1.0);
        let (rel_az, alt) = project_camera_ray(x_norm, y_norm, ray_input);
        samples.push(json!({
            "relativeAzimuthDeg": rel_az,
            "altitudeDeg": alt,
            "confidence": 1.0,
            "manual": true,
        }));
    }

    Ok(json!({ "samples": samples }))
}

pub fn apply_edit_segment(input: &Value) -> Result<Value, String> {
    let raw_points = input
        .get("points")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing or invalid points".to_string())?;
    if raw_points.is_empty() {
        return Ok(json!({ "points": [] }));
    }
    let mut points = Vec::with_capacity(raw_points.len());
    for item in raw_points {
        points.push(HorizonPoint {
            azimuth_deg: normalize_azimuth(required_f64(item, "azimuthDeg")?),
            altitude_deg: clamp_altitude(required_f64(item, "altitudeDeg")?),
        });
    }

    let az_start = normalize_azimuth(required_f64(input, "azStartDeg")?);
    let alt_start = clamp_altitude(required_f64(input, "altStartDeg")?);
    let az_end = normalize_azimuth(required_f64(input, "azEndDeg")?);
    let alt_end = clamp_altitude(required_f64(input, "altEndDeg")?);

    let n = points.len();
    let step = 360.0 / n as f64;
    let last_idx = (n - 1) as isize;
    let i0 = ((az_start / step).round() as isize).clamp(0, last_idx) as usize;
    let i1 = ((az_end / step).round() as isize).clamp(0, last_idx) as usize;
    let span = i0.abs_diff(i1);
    if span == 0 {
        points[i0].altitude_deg = alt_end;
    } else {
        let step_dir: isize = if i1 >= i0 { 1 } else { -1 };
        for k in 0..=span {
            let idx = (i0 as isize + (k as isize) * step_dir) as usize;
            let t = k as f64 / span as f64;
            points[idx].altitude_deg = clamp_altitude(alt_start + (alt_end - alt_start) * t);
        }
    }

    Ok(json!({ "points": points_to_json(&points) }))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn quat_mul(a: [f64; 4], b: [f64; 4]) -> [f64; 4] {
        // [x, y, z, w]
        [
            a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
            a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
            a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
            a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
        ]
    }

    fn quat_axis_angle(ax: f64, ay: f64, az: f64, deg: f64) -> [f64; 4] {
        let half = deg.to_radians() * 0.5;
        let s = half.sin();
        let c = half.cos();
        [ax * s, ay * s, az * s, c]
    }

    /// Renders a synthetic grayscale + blue-chroma camera frame of a world horizon function `h(az)`
    /// plus optional facade brightness `facade_luma(az)`.
    fn render_synthetic_frame<F, G>(
        input: RidgeExtractionInput,
        horizon_alt_fn: F,
        facade_luma_fn: G,
        sky_luma: u8,
        sky_cb: u8,
        ground_cb: u8,
    ) -> (Vec<u8>, Vec<u8>)
    where
        F: Fn(f64) -> f64,
        G: Fn(f64) -> u8,
    {
        let mut luma = vec![0_u8; input.width * input.height];
        let mut cb = vec![128_u8; input.width * input.height];
        for y in 0..input.height {
            let y_norm = (y as f64 + 0.5) / input.height as f64;
            for x in 0..input.width {
                let x_norm = (x as f64 + 0.5) / input.width as f64;
                let (az, alt) = project_camera_ray(x_norm, y_norm, input);
                let h = horizon_alt_fn(normalize_azimuth(az));
                let idx = y * input.width + x;
                if alt >= h {
                    luma[idx] = sky_luma;
                    cb[idx] = sky_cb;
                } else {
                    luma[idx] = facade_luma_fn(normalize_azimuth(az));
                    cb[idx] = ground_cb;
                }
            }
        }
        (luma, cb)
    }

    #[test]
    fn parse_and_format_hrz_handles_comments_delimiters_clamping_and_roundtrip() {
        let text = "\u{FEFF}# Name: Backyard Rooftop\n\
                    ; semicolon comment\n\
                    // slash comment\n\
                    0 12.0 # north\n\
                    360 14.0 // wraps onto 0 deg -> avg 13.0\n\
                    90, 25.5 ; east tree\n\
                    180; 95.0\n\
                    -90° -20°\n\
                    malformed line\n\
                    45\n";
        let parsed = parse_hrz(&json!({ "text": text })).expect("parse valid hrz");
        assert_eq!(parsed["nameHint"], "Backyard Rooftop");
        let warnings = parsed["warnings"].as_array().expect("warnings array");
        assert!(warnings.len() >= 4);
        let points = parsed["points"].as_array().expect("points array");
        assert_eq!(points.len(), 4);
        assert!((points[0]["azimuthDeg"].as_f64().unwrap() - 0.0).abs() < 1e-6);
        assert!((points[0]["altitudeDeg"].as_f64().unwrap() - 13.0).abs() < 1e-6);
        assert!((points[1]["azimuthDeg"].as_f64().unwrap() - 90.0).abs() < 1e-6);
        assert!((points[1]["altitudeDeg"].as_f64().unwrap() - 25.5).abs() < 1e-6);
        assert!((points[2]["azimuthDeg"].as_f64().unwrap() - 180.0).abs() < 1e-6);
        assert!((points[2]["altitudeDeg"].as_f64().unwrap() - 89.0).abs() < 1e-6);
        assert!((points[3]["azimuthDeg"].as_f64().unwrap() - 270.0).abs() < 1e-6);
        assert!((points[3]["altitudeDeg"].as_f64().unwrap() - (-15.0)).abs() < 1e-6);

        let formatted = format_hrz(&json!({
            "name": "Backyard Rooftop",
            "points": parsed["points"],
            "latitudeDeg": 39.9042,
            "longitudeDeg": 116.4074,
            "source": "ar_scan",
        }))
        .expect("format hrz");
        let hrz_text = formatted["text"].as_str().expect("text");
        assert!(hrz_text.contains("# Name: Backyard Rooftop"));
        assert!(hrz_text.contains("# Source: ar_scan"));
        let reparsed = parse_hrz(&json!({ "text": hrz_text })).expect("roundtrip parse");
        assert_eq!(reparsed["nameHint"], "Backyard Rooftop");
        assert!(reparsed["warnings"].as_array().unwrap().is_empty());
        assert_eq!(reparsed["points"].as_array().unwrap().len(), 4);

        let empty_err = parse_hrz(&json!({ "text": "# only comments\n\n; nothing\n" }));
        assert!(empty_err.is_err());
    }

    #[test]
    fn hrz_roundtrip_preserves_north_calibration_marker_and_legacy_default() {
        let points = json!([{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }]);
        for calibrated in [false, true] {
            let formatted = format_hrz(&json!({
                "name": "North Marker",
                "points": points.clone(),
                "northCalibrated": calibrated,
            }))
            .expect("format hrz with north marker");
            let text = formatted["text"].as_str().expect("text");
            let marker = format!("# NorthCalibrated: {calibrated}");
            assert!(text.contains(&marker), "missing {marker} in {text}");
            let reparsed = parse_hrz(&json!({ "text": text })).expect("parse hrz marker");
            assert_eq!(reparsed["northCalibrated"].as_bool(), Some(calibrated));
        }

        let legacy = parse_hrz(&json!({
            "text": "# Name: Legacy\n0 10\n180 20\n"
        }))
        .expect("parse legacy hrz");
        assert!(legacy["northCalibrated"].is_null());

        let spaced = parse_hrz(&json!({
            "text": "# north calibrated = no\n0 10\n180 20\n"
        }))
        .expect("parse spaced marker");
        assert_eq!(spaced["northCalibrated"].as_bool(), Some(false));

        let omitted = format_hrz(&json!({
            "name": "No Marker",
            "points": points,
        }))
        .expect("format without marker");
        assert!(
            !omitted["text"]
                .as_str()
                .unwrap()
                .contains("NorthCalibrated")
        );
    }

    #[test]
    fn circular_interpolation_and_summary_across_north_seam() {
        let points = json!([
            { "azimuthDeg": 359.0, "altitudeDeg": 10.0 },
            { "azimuthDeg": 1.0, "altitudeDeg": 20.0 }
        ]);
        let sampled = sample_profile(&json!({
            "points": points,
            "azimuthsDeg": [359.5, 0.0, 0.5, -0.5]
        }))
        .expect("sample across wrap");
        let arr = sampled["samples"].as_array().unwrap();
        assert!((arr[0]["altitudeDeg"].as_f64().unwrap() - 12.5).abs() < 1e-6);
        assert!((arr[1]["altitudeDeg"].as_f64().unwrap() - 15.0).abs() < 1e-6);
        assert!((arr[2]["altitudeDeg"].as_f64().unwrap() - 17.5).abs() < 1e-6);
        assert!((arr[3]["azimuthDeg"].as_f64().unwrap() - 359.5).abs() < 1e-6);
        assert!((arr[3]["altitudeDeg"].as_f64().unwrap() - 12.5).abs() < 1e-6);

        let uniform = sample_profile(&json!({ "points": points })).expect("default step 2");
        assert_eq!(uniform["samples"].as_array().unwrap().len(), 180);

        let flat_30 = summarize_profile(&json!({
            "points": [
                { "azimuthDeg": 0.0, "altitudeDeg": 30.0 },
                { "azimuthDeg": 180.0, "altitudeDeg": 30.0 }
            ]
        }))
        .expect("summarize flat 30");
        assert!((flat_30["skyClearFraction"].as_f64().unwrap() - 0.5).abs() < 1e-6);
        assert!((flat_30["meanAltitudeDeg"].as_f64().unwrap() - 30.0).abs() < 1e-6);
        assert!((flat_30["quadrants"]["northDeg"].as_f64().unwrap() - 30.0).abs() < 1e-6);
        assert!((flat_30["quadrants"]["southDeg"].as_f64().unwrap() - 30.0).abs() < 1e-6);
    }

    #[test]
    fn imu_attitude_matches_cardinals_pitch_roll_and_display_rotations() {
        // Upright portrait facing North: +90 deg around +X maps device +Y -> +Z (up), -Z -> +Y (north).
        let q_north = quat_axis_angle(1.0, 0.0, 0.0, 90.0);
        let att_n = imu_attitude(&json!({
            "qx": q_north[0], "qy": q_north[1], "qz": q_north[2], "qw": q_north[3],
            "displayRotationDeg": 0
        }))
        .expect("north upright");
        assert!(att_n["rawYawDeg"].as_f64().unwrap().abs() < 1e-6);
        assert!(att_n["pitchDeg"].as_f64().unwrap().abs() < 1e-6);
        assert!(att_n["rollDeg"].as_f64().unwrap().abs() < 1e-6);

        // Turn 90 deg clockwise around world +Z (i.e. -90 deg around +Z) -> facing East (+90 deg).
        let q_east = quat_mul(quat_axis_angle(0.0, 0.0, 1.0, -90.0), q_north);
        let att_e = imu_attitude(&json!({
            "qx": q_east[0], "qy": q_east[1], "qz": q_east[2], "qw": q_east[3],
            "displayRotationDeg": 0
        }))
        .expect("east upright");
        assert!((att_e["rawYawDeg"].as_f64().unwrap() - 90.0).abs() < 1e-6);
        assert!(att_e["pitchDeg"].as_f64().unwrap().abs() < 1e-6);
        assert!(att_e["rollDeg"].as_f64().unwrap().abs() < 1e-6);

        // Landscape-left (device rotated +90 deg CCW around device +Z): displayRotationDeg=90 -> roll=0.
        let q_land90 = quat_mul(q_north, quat_axis_angle(0.0, 0.0, 1.0, 90.0));
        let att_90 = imu_attitude(&json!({
            "qx": q_land90[0], "qy": q_land90[1], "qz": q_land90[2], "qw": q_land90[3],
            "displayRotationDeg": 90
        }))
        .expect("landscape 90");
        assert!(att_90["rawYawDeg"].as_f64().unwrap().abs() < 1e-6);
        assert!(att_90["rollDeg"].as_f64().unwrap().abs() < 1e-6);

        // Landscape-right (device rotated -90 deg CW around device +Z): displayRotationDeg=270 -> roll=0.
        let q_land270 = quat_mul(q_north, quat_axis_angle(0.0, 0.0, 1.0, -90.0));
        let att_270 = imu_attitude(&json!({
            "qx": q_land270[0], "qy": q_land270[1], "qz": q_land270[2], "qw": q_land270[3],
            "displayRotationDeg": 270
        }))
        .expect("landscape 270");
        assert!(att_270["rawYawDeg"].as_f64().unwrap().abs() < 1e-6);
        assert!(att_270["rollDeg"].as_f64().unwrap().abs() < 1e-6);

        // Portrait pitched +25 deg up and rolled +15 deg clockwise (top tilted right toward East).
        let q_pitch = quat_axis_angle(1.0, 0.0, 0.0, 90.0 + 25.0);
        let q_rolled = quat_mul(q_pitch, quat_axis_angle(0.0, 0.0, 1.0, -15.0));
        let att_roll = imu_attitude(&json!({
            "qx": q_rolled[0], "qy": q_rolled[1], "qz": q_rolled[2], "qw": q_rolled[3],
            "displayRotationDeg": 0
        }))
        .expect("pitched and rolled");
        assert!((att_roll["pitchDeg"].as_f64().unwrap() - 25.0).abs() < 1e-5);
        assert!((att_roll["rollDeg"].as_f64().unwrap() - 15.0).abs() < 1e-5);
    }

    #[test]
    fn viterbi_ridge_tracks_daylight_blue_sky_windows_building_step_roll_and_low_light() {
        // 1. Daylight building step + bright lit window trap inside dark wall.
        let width = 160usize;
        let height = 120usize;
        let mut luma = vec![0_u8; width * height];
        let mut cb = vec![128_u8; width * height];
        for y in 0..height {
            for x in 0..width {
                let ridge = if x < 80 { 72 } else { 36 };
                let idx = y * width + x;
                if y < ridge {
                    luma[idx] = 215;
                    cb[idx] = 172;
                } else {
                    luma[idx] = 42;
                    cb[idx] = 122;
                    // Bright reflective windows deep inside the tall right building.
                    if (95..145).contains(&x) && (68..80).contains(&y) {
                        luma[idx] = 235;
                        cb[idx] = 132;
                    }
                }
            }
        }
        let res = extract_horizon_ridge(
            &luma,
            Some(&cb),
            RidgeExtractionInput {
                width,
                height,
                pitch_deg: 10.0,
                roll_deg: 0.0,
                relative_azimuth_deg: 45.0,
                hfov_deg: 60.0,
                vfov_deg: 45.0,
            },
        )
        .expect("daylight building step");
        assert_eq!(res["ridgeNormalized"].as_array().unwrap().len(), 32);
        assert_eq!(res["samples"].as_array().unwrap().len(), 32);
        assert_eq!(res["signature"].as_array().unwrap().len(), 64);
        assert_eq!(res["ridgeSignature"].as_array().unwrap().len(), 64);
        assert_eq!(res["lowLight"], false);
        assert!(res["contrastQuality"].as_f64().unwrap() > 0.75);
        let ridge_pts = res["ridgeNormalized"].as_array().unwrap();
        // Left side (x < 0.45) should stay near 72/120 = 0.60; right side (x > 0.55) near 36/120 = 0.30.
        let left_y = ridge_pts[4]["y"].as_f64().unwrap();
        let right_y = ridge_pts[24]["y"].as_f64().unwrap();
        assert!((left_y - 0.60).abs() < 0.025, "left_y={left_y}");
        assert!((right_y - 0.30).abs() < 0.025, "right_y={right_y}");

        // 2. Rolled frame (+18 deg roll) looking at flat 12 deg horizon -> every sample projects back to ~12 deg!
        let rolled_input = RidgeExtractionInput {
            width: 160,
            height: 120,
            pitch_deg: 10.0,
            roll_deg: 18.0,
            relative_azimuth_deg: 90.0,
            hfov_deg: 60.0,
            vfov_deg: 45.0,
        };
        let (rolled_luma, rolled_cb) =
            render_synthetic_frame(rolled_input, |_| 12.0, |_| 40, 210, 170, 120);
        let rolled_res = extract_horizon_ridge(&rolled_luma, Some(&rolled_cb), rolled_input)
            .expect("rolled extraction");
        for sample in rolled_res["samples"].as_array().unwrap() {
            let alt = sample["altitudeDeg"].as_f64().unwrap();
            assert!(
                (alt - 12.0).abs() < 0.8,
                "roll compensation failed: got alt={alt}"
            );
        }

        // 3. Low-light night frame with null blue chroma.
        let mut dark_luma = vec![10_u8; width * height];
        for y in 0..60 {
            for x in 0..width {
                dark_luma[y * width + x] = 20;
            }
        }
        let dark_res = extract_horizon_ridge(
            &dark_luma,
            None,
            RidgeExtractionInput {
                width,
                height,
                pitch_deg: 0.0,
                roll_deg: 0.0,
                relative_azimuth_deg: 0.0,
                hfov_deg: 60.0,
                vfov_deg: 45.0,
            },
        )
        .expect("low light extraction");
        assert_eq!(dark_res["lowLight"], true);
        assert!(dark_res["contrastQuality"].as_f64().unwrap() < 0.25);
    }

    #[test]
    fn loop_closure_sign_consistency_and_drifted_scan_rescaling_under_one_degree() {
        // Rich asymmetric synthetic 360 deg skyline + building brightness panorama.
        let true_horizon = |az: f64| -> f64 {
            let a = normalize_azimuth(az);
            if (10.0..28.0).contains(&a) {
                26.0
            } else if (350.0..358.0).contains(&a) {
                20.0
            } else if (95.0..135.0).contains(&a) {
                34.0
            } else if (210.0..255.0).contains(&a) {
                18.0 + 10.0 * ((a - 210.0) / 45.0 * std::f64::consts::PI).sin()
            } else {
                8.0 + 3.0 * (a.to_radians() * 3.0).sin()
            }
        };
        let facade_luma = |az: f64| -> u8 {
            let a = normalize_azimuth(az);
            let wave =
                55.0 + 25.0 * (a.to_radians() * 5.0).sin() + 15.0 * (a.to_radians() * 11.0).cos();
            wave.clamp(20.0, 110.0) as u8
        };

        let frame_at = |true_az: f64| -> Value {
            let cfg = RidgeExtractionInput {
                width: 160,
                height: 120,
                pitch_deg: 15.0,
                roll_deg: 0.0,
                relative_azimuth_deg: true_az,
                hfov_deg: 64.0,
                vfov_deg: 48.0,
            };
            let (luma, cb) = render_synthetic_frame(cfg, true_horizon, facade_luma, 220, 170, 120);
            extract_horizon_ridge(&luma, Some(&cb), cfg).expect("frame extraction")
        };

        let start = frame_at(0.0);

        // Sign test A: camera overshot start by +6 deg (at true 366 deg, zero drift -> accumulated=366).
        let past = frame_at(6.0);
        let m_past = match_loop_closure(&json!({
            "startSignature": start["signature"],
            "startRidgeSignature": start["ridgeSignature"],
            "currentSignature": past["signature"],
            "currentRidgeSignature": past["ridgeSignature"],
            "accumulatedYawDeg": 366.0,
            "hfovDeg": 64.0,
        }))
        .expect("overshoot loop closure");
        assert_eq!(m_past["matched"], true);
        assert!(
            (m_past["shiftDeg"].as_f64().unwrap() - 6.0).abs() < 0.8,
            "shiftDeg={}",
            m_past["shiftDeg"]
        );
        assert!(
            (m_past["measuredLoopDeg"].as_f64().unwrap() - 360.0).abs() < 0.8,
            "measuredLoopDeg={}",
            m_past["measuredLoopDeg"]
        );

        // Sign test B: camera is 6 deg SHORT of start (at true 354 deg, zero drift -> accumulated=354).
        let short = frame_at(354.0);
        let m_short = match_loop_closure(&json!({
            "startSignature": start["signature"],
            "startRidgeSignature": start["ridgeSignature"],
            "currentSignature": short["signature"],
            "currentRidgeSignature": short["ridgeSignature"],
            "accumulatedYawDeg": 354.0,
            "hfovDeg": 64.0,
        }))
        .expect("undershoot loop closure");
        assert_eq!(m_short["matched"], true);
        assert!(
            (m_short["shiftDeg"].as_f64().unwrap() - (-6.0)).abs() < 0.8,
            "shiftDeg={}",
            m_short["shiftDeg"]
        );
        assert!(
            (m_short["measuredLoopDeg"].as_f64().unwrap() - 360.0).abs() < 0.8,
            "measuredLoopDeg={}",
            m_short["measuredLoopDeg"]
        );

        // Early scan guard: identical frame at accumulatedYawDeg = 4 deg MUST NOT trigger loop closure.
        let early = match_loop_closure(&json!({
            "startSignature": start["signature"],
            "startRidgeSignature": start["ridgeSignature"],
            "currentSignature": start["signature"],
            "currentRidgeSignature": start["ridgeSignature"],
            "accumulatedYawDeg": 4.0,
            "hfovDeg": 64.0,
        }))
        .expect("early scan guard");
        assert_eq!(early["matched"], false);

        // End-to-end +5% gyro drift test: gyro reads 1.05 * true_az -> true loop = 378 deg.
        let drift = 1.05;
        let end_true_az = 364.0;
        let end_frame = frame_at(end_true_az);
        let closure = match_loop_closure(&json!({
            "startSignature": start["signature"],
            "startRidgeSignature": start["ridgeSignature"],
            "currentSignature": end_frame["signature"],
            "currentRidgeSignature": end_frame["ridgeSignature"],
            "accumulatedYawDeg": end_true_az * drift,
            "hfovDeg": 64.0,
        }))
        .expect("drifted loop closure");
        assert_eq!(closure["matched"], true);
        let measured_loop = closure["measuredLoopDeg"].as_f64().unwrap();
        assert!(
            (measured_loop - 378.0).abs() < 0.9,
            "expected ~378 deg, got {measured_loop}"
        );

        // Collect drifted auto samples across 0..360 (leaving a small gap at 356..4 deg) + 1 manual override at 180 deg.
        let mut scan_samples = Vec::new();
        for step in 4..356 {
            let true_az = step as f64;
            scan_samples.push(json!({
                "relativeAzimuthDeg": true_az * drift,
                "altitudeDeg": true_horizon(true_az),
                "confidence": 0.85,
                "manual": false,
            }));
        }
        // Manual override at true 180 deg (drifted rel_az = 180 * 1.05) overrides auto ~8 deg to 42 deg.
        scan_samples.push(json!({
            "relativeAzimuthDeg": 180.0 * drift,
            "altitudeDeg": 42.0,
            "confidence": 0.9,
            "manual": true,
        }));

        let finalized = finalize_scan(&json!({
            "samples": scan_samples,
            "measuredLoopDeg": measured_loop,
            "northOffsetDeg": 0.0,
            "binStepDeg": 2.0,
            "smoothWindowBins": 3,
        }))
        .expect("finalize drifted scan");
        let pts = finalized["points"].as_array().unwrap();
        assert_eq!(pts.len(), 180);
        assert!(finalized["coverageFraction"].as_f64().unwrap() > 0.95);
        assert!((finalized["loopDriftDeg"].as_f64().unwrap() - 18.0).abs() < 1.0);

        // Check center of tall eastern building (true 115 deg -> 34 deg) recovered within < 1 deg.
        let alt_114 = pts[57]["altitudeDeg"].as_f64().unwrap();
        assert!((alt_114 - 34.0).abs() < 1.0, "alt_114={alt_114}");
        // Check manual override at 180 deg (bin 90) was respected.
        let alt_180 = pts[90]["altitudeDeg"].as_f64().unwrap();
        assert!((alt_180 - 42.0).abs() < 0.5, "alt_180={alt_180}");
    }

    #[test]
    fn calibrate_north_wraps_delta_and_sorts_rotated_points() {
        let res = calibrate_north(&json!({
            "points": [
                { "azimuthDeg": 0.0, "altitudeDeg": 10.0 },
                { "azimuthDeg": 90.0, "altitudeDeg": 25.0 },
                { "azimuthDeg": 355.0, "altitudeDeg": 40.0 }
            ],
            "anchorCurrentAzimuthDeg": 355.0,
            "anchorTrueAzimuthDeg": 5.0,
        }))
        .expect("calibrate north across wrap");
        assert!((res["deltaDeg"].as_f64().unwrap() - 10.0).abs() < 1e-9);
        let pts = res["points"].as_array().unwrap();
        assert!((pts[0]["azimuthDeg"].as_f64().unwrap() - 5.0).abs() < 1e-6);
        assert!((pts[0]["altitudeDeg"].as_f64().unwrap() - 40.0).abs() < 1e-6);
        assert!((pts[1]["azimuthDeg"].as_f64().unwrap() - 10.0).abs() < 1e-6);
        assert!((pts[2]["azimuthDeg"].as_f64().unwrap() - 100.0).abs() < 1e-6);
    }

    #[test]
    fn target_visibility_splits_windows_around_south_building_cutout_and_ranks_targets() {
        let site = json!({
            "latitudeDeg": 40.0,
            "longitudeDeg": 0.0,
            "elevationMeters": 100.0
        });
        let start_epoch_millis: i64 = 1_774_051_200_000;
        let ctx_transit = astro::reduction_context(
            start_epoch_millis + 5 * 3_600_000,
            Site {
                latitude_deg: 40.0,
                longitude_deg: 0.0,
                elevation_meters: 100.0,
            },
        );
        let mut transit_ra = 0.0;
        let mut best_alt = -90.0;
        for ra in 0..360 {
            let (alt, _) = astro::observed_position(
                ra as f64,
                0.0,
                Site {
                    latitude_deg: 40.0,
                    longitude_deg: 0.0,
                    elevation_meters: 100.0,
                },
                None,
                ctx_transit,
            );
            if alt > best_alt {
                best_alt = alt;
                transit_ra = ra as f64;
            }
        }
        assert!(best_alt > 49.0);

        let building_profile = json!([
            { "azimuthDeg": 0.0, "altitudeDeg": 5.0 },
            { "azimuthDeg": 164.0, "altitudeDeg": 5.0 },
            { "azimuthDeg": 165.0, "altitudeDeg": 65.0 },
            { "azimuthDeg": 195.0, "altitudeDeg": 65.0 },
            { "azimuthDeg": 196.0, "altitudeDeg": 5.0 },
            { "azimuthDeg": 359.0, "altitudeDeg": 5.0 }
        ]);

        let vis = target_visibility(&json!({
            "raDeg": transit_ra,
            "decDeg": 0.0,
            "site": site,
            "startEpochMillis": start_epoch_millis,
            "durationMinutes": 600,
            "stepMinutes": 5,
            "minAltitudeDeg": 15.0,
            "marginDeg": 0.0,
            "points": building_profile,
        }))
        .expect("target visibility with building cutout");
        let windows = vis["windows"].as_array().unwrap();
        assert_eq!(
            windows.len(),
            2,
            "expected 2 windows split by southern building, got {windows:?}"
        );
        let sum_dur: i64 = windows
            .iter()
            .map(|w| w["durationMinutes"].as_i64().unwrap())
            .sum();
        assert_eq!(vis["totalVisibleMinutes"].as_i64().unwrap(), sum_dur);
        assert!(sum_dur > 120);

        let at_transit = target_visibility(&json!({
            "raDeg": transit_ra,
            "decDeg": 0.0,
            "site": site,
            "startEpochMillis": start_epoch_millis + 5 * 3_600_000,
            "durationMinutes": 60,
            "points": building_profile,
        }))
        .expect("visibility at transit behind building");
        assert_eq!(at_transit["isVisibleNow"], false);
        assert_eq!(at_transit["isObstructedNow"], true);
        assert!(at_transit["currentClearanceDeg"].as_f64().unwrap() < -10.0);

        let ranked_filtered = rank_targets(&json!({
            "site": site,
            "epochMillis": start_epoch_millis + 5 * 3_600_000,
            "windowMinutes": 360,
            "stepMinutes": 15,
            "minAltitudeDeg": 15.0,
            "marginDeg": 0.0,
            "limit": 10,
            "includeAll": false,
            "points": building_profile,
            "targets": [
                { "id": "never_rises", "raDeg": transit_ra, "decDeg": -80.0, "magnitude": 1.0 },
                { "id": "blocked_now", "raDeg": transit_ra, "decDeg": 0.0, "magnitude": 2.0 },
                { "id": "zenith_faint", "raDeg": transit_ra, "decDeg": 40.0, "magnitude": 11.0 },
                { "id": "zenith_bright", "raDeg": transit_ra, "decDeg": 40.0, "magnitude": 3.0 }
            ]
        }))
        .expect("rank targets filtered");
        let results = ranked_filtered["results"].as_array().unwrap();
        assert_eq!(results.len(), 3);
        assert_eq!(results[0]["id"], "zenith_bright");
        assert_eq!(results[0]["isVisibleNow"], true);
        assert_eq!(results[1]["id"], "zenith_faint");
        assert_eq!(results[1]["isVisibleNow"], true);
        assert_eq!(results[2]["id"], "blocked_now");
        assert_eq!(results[2]["isVisibleNow"], false);
        assert_eq!(results[2]["isObstructedNow"], true);
        assert!(results[2]["nextWindowStartMillis"].as_i64().is_some());

        let ranked_all = rank_targets(&json!({
            "site": site,
            "epochMillis": start_epoch_millis + 5 * 3_600_000,
            "windowMinutes": 360,
            "includeAll": true,
            "points": building_profile,
            "targets": [
                { "id": "never_rises", "raDeg": transit_ra, "decDeg": -80.0, "magnitude": 1.0 },
                { "id": "zenith_bright", "raDeg": transit_ra, "decDeg": 40.0, "magnitude": 3.0 }
            ]
        }))
        .expect("rank targets includeAll");
        let all_results = ranked_all["results"].as_array().unwrap();
        assert_eq!(all_results.len(), 2);
        assert_eq!(all_results[0]["id"], "zenith_bright");
        assert_eq!(all_results[1]["id"], "never_rises");
        assert_eq!(all_results[1]["nextWindowStartMillis"], Value::Null);
    }

    #[test]
    fn all_ten_horizon_operations_are_registered_in_dispatch() {
        let ops = [
            ("horizon.parseHrz", json!({ "text": "0 10\n180 20\n" })),
            (
                "horizon.formatHrz",
                json!({ "name": "Test", "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }] }),
            ),
            (
                "horizon.sampleProfile",
                json!({ "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }] }),
            ),
            (
                "horizon.summarizeProfile",
                json!({ "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }] }),
            ),
            (
                "horizon.imuAttitude",
                json!({
                    "qx": std::f64::consts::FRAC_1_SQRT_2,
                    "qy": 0.0,
                    "qz": 0.0,
                    "qw": std::f64::consts::FRAC_1_SQRT_2,
                    "displayRotationDeg": 0
                }),
            ),
            (
                "horizon.matchLoopClosure",
                json!({
                    "startSignature": vec![0.0; 64],
                    "startRidgeSignature": vec![0.0; 64],
                    "currentSignature": vec![0.0; 64],
                    "currentRidgeSignature": vec![0.0; 64],
                    "accumulatedYawDeg": 360.0,
                    "hfovDeg": 60.0
                }),
            ),
            (
                "horizon.finalizeScan",
                json!({
                    "samples": [{ "relativeAzimuthDeg": 0.0, "altitudeDeg": 15.0, "confidence": 0.8, "manual": false }],
                    "northOffsetDeg": 0.0
                }),
            ),
            (
                "horizon.calibrateNorth",
                json!({
                    "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 15.0 }],
                    "anchorCurrentAzimuthDeg": 10.0,
                    "anchorTrueAzimuthDeg": 0.0
                }),
            ),
            (
                "horizon.targetVisibility",
                json!({
                    "raDeg": 180.0,
                    "decDeg": 20.0,
                    "site": { "latitudeDeg": 40.0, "longitudeDeg": 0.0, "elevationMeters": 0.0 },
                    "startEpochMillis": 1_774_051_200_000_i64,
                    "durationMinutes": 60,
                    "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }]
                }),
            ),
            (
                "horizon.rankTargets",
                json!({
                    "site": { "latitudeDeg": 40.0, "longitudeDeg": 0.0, "elevationMeters": 0.0 },
                    "epochMillis": 1_774_051_200_000_i64,
                    "windowMinutes": 60,
                    "points": [{ "azimuthDeg": 0.0, "altitudeDeg": 10.0 }],
                    "targets": [{ "id": "t1", "raDeg": 180.0, "decDeg": 20.0 }]
                }),
            ),
            (
                "horizon.projectTouchSamples",
                json!({
                    "points": [{ "xNorm": 0.5, "yNorm": 0.75 }],
                    "pitchDeg": 0.0,
                    "rollDeg": 0.0,
                    "relativeAzimuthDeg": 90.0,
                    "hfovDeg": 60.0,
                    "vfovDeg": 45.0
                }),
            ),
            (
                "horizon.applyEditSegment",
                json!({
                    "points": [
                        { "azimuthDeg": 0.0, "altitudeDeg": 10.0 },
                        { "azimuthDeg": 120.0, "altitudeDeg": 10.0 },
                        { "azimuthDeg": 240.0, "altitudeDeg": 10.0 }
                    ],
                    "azStartDeg": 0.0,
                    "altStartDeg": -5.0,
                    "azEndDeg": 120.0,
                    "altEndDeg": 25.0
                }),
            ),
        ];
        for (op, payload) in ops {
            let res = crate::dispatch(op, &payload);
            assert!(res.is_ok(), "dispatch({op}) failed: {res:?}");
        }
    }

    #[test]
    fn project_touch_samples_and_apply_edit_segment_preserve_negative_altitudes() {
        let projected = project_touch_samples(&json!({
            "points": [
                { "xNorm": 0.5, "yNorm": 0.75 },
                { "xNorm": 0.5, "yNorm": 0.25 }
            ],
            "pitchDeg": 0.0,
            "rollDeg": 0.0,
            "relativeAzimuthDeg": 100.0,
            "hfovDeg": 60.0,
            "vfovDeg": 45.0
        }))
        .expect("project_touch_samples");
        let samples = projected["samples"].as_array().expect("samples array");
        assert_eq!(samples.len(), 2);
        let low_alt = samples[0]["altitudeDeg"].as_f64().unwrap();
        let high_alt = samples[1]["altitudeDeg"].as_f64().unwrap();
        assert!(
            (MIN_ALTITUDE_DEG..-5.0).contains(&low_alt),
            "expected negative altitude below horizontal, got {low_alt}"
        );
        assert!(high_alt > 5.0);
        assert_eq!(samples[0]["manual"].as_bool(), Some(true));

        let edited = apply_edit_segment(&json!({
            "points": [
                { "azimuthDeg": 0.0, "altitudeDeg": 5.0 },
                { "azimuthDeg": 90.0, "altitudeDeg": 5.0 },
                { "azimuthDeg": 180.0, "altitudeDeg": 5.0 },
                { "azimuthDeg": 270.0, "altitudeDeg": 5.0 }
            ],
            "azStartDeg": 0.0,
            "altStartDeg": -10.0,
            "azEndDeg": 180.0,
            "altEndDeg": 30.0
        }))
        .expect("apply_edit_segment");
        let pts = edited["points"].as_array().expect("points array");
        assert!((pts[0]["altitudeDeg"].as_f64().unwrap() - (-10.0)).abs() < 1e-6);
        assert!((pts[1]["altitudeDeg"].as_f64().unwrap() - 10.0).abs() < 1e-6);
        assert!((pts[2]["altitudeDeg"].as_f64().unwrap() - 30.0).abs() < 1e-6);
        assert!((pts[3]["altitudeDeg"].as_f64().unwrap() - 5.0).abs() < 1e-6);
    }

    #[test]
    fn imu_attitude_and_project_camera_ray_match_direct_3d_quaternion_projection() {
        // Arbitrary 3D orientation: yaw 137 deg, pitch +22 deg, roll -19 deg, tested across all 4 display rotations.
        let q_base = quat_mul(
            quat_axis_angle(0.0, 0.0, 1.0, -137.0),
            quat_mul(
                quat_axis_angle(1.0, 0.0, 0.0, 90.0 + 22.0),
                quat_axis_angle(0.0, 0.0, 1.0, 19.0),
            ),
        );
        let rot_mat = |q: [f64; 4]| -> [[f64; 3]; 3] {
            let [x, y, z, w] = q;
            [
                [
                    1.0 - 2.0 * (y * y + z * z),
                    2.0 * (x * y - z * w),
                    2.0 * (x * z + y * w),
                ],
                [
                    2.0 * (x * y + z * w),
                    1.0 - 2.0 * (x * x + z * z),
                    2.0 * (y * z - x * w),
                ],
                [
                    2.0 * (x * z - y * w),
                    2.0 * (y * z + x * w),
                    1.0 - 2.0 * (x * x + y * y),
                ],
            ]
        };
        let hfov = 64.0_f64;
        let vfov = 48.0_f64;
        let hx = (hfov.to_radians() * 0.5).tan();
        let hy = (vfov.to_radians() * 0.5).tan();
        let r = rot_mat(q_base);

        for &(rot_deg, up_dev, right_dev) in &[
            (0_i64, [0.0, 1.0, 0.0], [1.0, 0.0, 0.0]),
            (90_i64, [1.0, 0.0, 0.0], [0.0, -1.0, 0.0]),
            (180_i64, [0.0, -1.0, 0.0], [-1.0, 0.0, 0.0]),
            (270_i64, [-1.0, 0.0, 0.0], [0.0, 1.0, 0.0]),
        ] {
            let att = imu_attitude(&json!({
                "qx": q_base[0], "qy": q_base[1], "qz": q_base[2], "qw": q_base[3],
                "displayRotationDeg": rot_deg,
            }))
            .expect("imu attitude");
            let cfg = RidgeExtractionInput {
                width: 160,
                height: 120,
                pitch_deg: att["pitchDeg"].as_f64().unwrap(),
                roll_deg: att["rollDeg"].as_f64().unwrap(),
                relative_azimuth_deg: att["rawYawDeg"].as_f64().unwrap(),
                hfov_deg: hfov,
                vfov_deg: vfov,
            };
            for &(xn, yn) in &[(0.15, 0.25), (0.5, 0.5), (0.85, 0.35), (0.25, 0.78)] {
                let cx = (xn - 0.5) * 2.0 * hx;
                let cy = (0.5 - yn) * 2.0 * hy;
                let ray_dev = [
                    cx * right_dev[0] + cy * up_dev[0],
                    cx * right_dev[1] + cy * up_dev[1],
                    -1.0 + cx * right_dev[2] + cy * up_dev[2],
                ];
                let ew = r[0][0] * ray_dev[0] + r[0][1] * ray_dev[1] + r[0][2] * ray_dev[2];
                let nw = r[1][0] * ray_dev[0] + r[1][1] * ray_dev[1] + r[1][2] * ray_dev[2];
                let uw = r[2][0] * ray_dev[0] + r[2][1] * ray_dev[1] + r[2][2] * ray_dev[2];
                let norm = (ew * ew + nw * nw + uw * uw).sqrt();
                let expected_az = normalize_azimuth(ew.atan2(nw).to_degrees());
                let expected_alt = (uw / norm).clamp(-1.0, 1.0).asin().to_degrees();

                let (proj_az, proj_alt) = project_camera_ray(xn, yn, cfg);
                let az_err = normalize_signed_deg(proj_az - expected_az).abs();
                let alt_err = (proj_alt - expected_alt).abs();
                assert!(
                    az_err < 1e-8 && alt_err < 1e-8,
                    "rot={rot_deg} ({xn},{yn}): az_err={az_err} alt_err={alt_err}"
                );
            }
        }
    }

    #[test]
    fn blue_chroma_rescues_dimmer_sky_over_brighter_gray_wall_and_downsamples_large_frames() {
        let width = 320usize;
        let height = 240usize;
        let mut luma = vec![0_u8; width * height];
        let mut cb = vec![128_u8; width * height];
        // Blue sky is dimmer in luma (178) than pale concrete wall (192), separated via blue chroma (185 vs 120).
        for y in 0..height {
            for x in 0..width {
                let idx = y * width + x;
                if y < 96 {
                    luma[idx] = 178;
                    cb[idx] = 185;
                } else {
                    luma[idx] = 192;
                    cb[idx] = 120;
                }
            }
        }
        let res = extract_horizon_ridge(
            &luma,
            Some(&cb),
            RidgeExtractionInput {
                width,
                height,
                pitch_deg: 5.0,
                roll_deg: 0.0,
                relative_azimuth_deg: 0.0,
                hfov_deg: 60.0,
                vfov_deg: 45.0,
            },
        )
        .expect("blue chroma separation on 320x240");
        let ridge = res["ridgeNormalized"].as_array().unwrap();
        for pt in ridge {
            let y = pt["y"].as_f64().unwrap();
            assert!(
                (y - 0.40).abs() < 0.025,
                "expected ridge near y=0.40, got {y}"
            );
        }
    }

    #[test]
    fn visibility_window_boundaries_bisect_to_one_minute_accuracy() {
        let site = Site {
            latitude_deg: 40.0,
            longitude_deg: 0.0,
            elevation_meters: 0.0,
        };
        let start = 1_774_051_200_000_i64;
        let points = vec![
            HorizonPoint {
                azimuth_deg: 0.0,
                altitude_deg: 10.0,
            },
            HorizonPoint {
                azimuth_deg: 180.0,
                altitude_deg: 10.0,
            },
        ];
        let vis = target_visibility(&json!({
            "raDeg": 240.0,
            "decDeg": 5.0,
            "site": { "latitudeDeg": 40.0, "longitudeDeg": 0.0, "elevationMeters": 0.0 },
            "startEpochMillis": start,
            "durationMinutes": 720,
            "stepMinutes": 10,
            "minAltitudeDeg": 20.0,
            "marginDeg": 2.0,
            "points": points_to_json(&points),
        }))
        .expect("visibility bisection");
        let windows = vis["windows"].as_array().unwrap();
        assert!(!windows.is_empty());
        let spec = VisibilitySpec {
            ra_deg: 240.0,
            dec_deg: 5.0,
            site,
            min_altitude_deg: 20.0,
            margin_deg: 2.0,
            points: &points,
        };
        let end = start + 720 * 60_000;
        for w in windows {
            let ws = w["startEpochMillis"].as_i64().unwrap();
            let we = w["endEpochMillis"].as_i64().unwrap();
            assert!(spec.evaluate_at(ws).visible);
            if ws > start + 60_000 {
                assert!(!spec.evaluate_at(ws - 60_000).visible);
            }
            assert!(spec.evaluate_at(we).visible);
            if we + 60_000 < end {
                assert!(!spec.evaluate_at(we + 60_000).visible);
            }
        }
    }
}
