//! Single-frame phone evidence for differential centering. Attitude is a veto only.
//! Absolute direction always comes from the solved image and the verified optical axis.
pub(crate) mod hand_eye;
use super::{Mat3, ReductionContext, Site, Vec3, observed_position, reduction_context};
use serde_json::{Value, json};
use std::ops::RangeBounds;

fn scalar(value: &Value, range: impl RangeBounds<f64>) -> Result<f64, String> {
    value
        .as_f64()
        .filter(|n| n.is_finite() && range.contains(n))
        .ok_or_else(|| "Invalid phone measurement".to_string())
}

fn dot(a: Vec3, b: Vec3) -> f64 {
    a.x * b.x + a.y * b.y + a.z * b.z
}

fn cross(a: Vec3, b: Vec3) -> Vec3 {
    Vec3 {
        x: a.y * b.z - a.z * b.y,
        y: a.z * b.x - a.x * b.z,
        z: a.x * b.y - a.y * b.x,
    }
}

fn vector(v: &Value) -> Result<Vec3, String> {
    let unit = Vec3 {
        x: scalar(&v[0], -1.00001..=1.00001)?,
        y: scalar(&v[1], -1.00001..=1.00001)?,
        z: scalar(&v[2], -1.00001..=1.00001)?,
    };
    if (unit.length() - 1.0).abs() > 1e-5 {
        return Err("Invalid unit vector".into());
    }
    Ok(unit)
}

fn basis(right: Vec3, up: Vec3, forward: Vec3) -> Mat3 {
    Mat3([
        [right.x, up.x, forward.x],
        [right.y, up.y, forward.y],
        [right.z, up.z, forward.z],
    ])
}

fn pose(v: &Value) -> Result<Mat3, String> {
    let right = vector(&v[0])?;
    let up = vector(&v[1])?;
    let forward = vector(&v[2])?;
    if dot(right, up).abs() > 1e-5 || (cross(right, up) - forward).length() > 1e-5 {
        return Err("Invalid optical parity or rotation".into());
    }
    Ok(basis(right, up, forward))
}

// ENU tangent basis at this exposure. The nonlinear apparent-place reduction of
// the up direction cannot be treated as a linear rotation of three sky vectors.
fn local_optical(sample: &Value, site: Site) -> Result<Mat3, String> {
    convert_frame(sample, site, false)
}

fn convert_frame(sample: &Value, site: Site, inverse: bool) -> Result<Mat3, String> {
    let utc = sample["utcMs"]
        .as_i64()
        .filter(|v| *v > 0)
        .ok_or("Missing epoch")?;
    let context: ReductionContext = reduction_context(utc, site);
    let transform = |axis: Vec3| {
        if inverse {
            return super::horizontal_icrs(
                axis.latitude_rad().to_degrees(),
                axis.x.atan2(axis.y).to_degrees(),
                site,
                context,
            )
            .unit();
        }
        let (alt, az) = observed_position(
            axis.longitude_rad().to_degrees(),
            axis.latitude_rad().to_degrees(),
            site,
            None,
            context,
        );
        let (sa, ca) = alt.to_radians().sin_cos();
        let (sz, cz) = az.to_radians().sin_cos();
        Vec3 {
            x: sz * ca,
            y: cz * ca,
            z: sa,
        }
    };
    let v = &sample["optical"];
    let f = vector(&v[2])?;
    let u = vector(&v[1])?;
    let forward = transform(f).unit();
    let tangent = transform((f + u * 1e-5).unit()) - transform((f - u * 1e-5).unit());
    let up = (tangent - forward * dot(tangent, forward)).unit();
    let right = cross(up, forward);
    if !(0.99999..=1.00001).contains(&right.length()) {
        return Err("Invalid tangent".into());
    }
    Ok(basis(right, up, forward))
}

// A fresh plate determines the rotation of the local sensor world to true ENU.
// After a slew both yaw and image roll must still agree with that original transform.
fn world_from_sensor(sample: &Value, site: Site, mirror: Option<Mat3>) -> Result<Mat3, String> {
    let imu = pose(&sample["sensor"])?;
    let source = mirror.map_or(imu, |x| imu.multiply_matrix(x));
    Ok(local_optical(sample, site)?.multiply_matrix(source.transpose()))
}

// A rate threshold alone misses slow continuous slips while ASTAP or the mount is busy.
// Compare absolute rotations as well. The gyro can veto a plate, never steer the telescope.
const HOLD_LIMIT_DEG: f64 = 0.02;

fn rotation_delta_deg(a: Mat3, b: Mat3) -> f64 {
    let delta = a.transpose().multiply_matrix(b).0;
    ((delta[0][0] + delta[1][1] + delta[2][2] - 1.0) / 2.0)
        .clamp(-1.0, 1.0)
        .acos()
        .to_degrees()
}

pub(crate) fn hold(input: &Value) -> Result<Value, String> {
    let shot = &input["shot"];
    let elapsed = input["elapsedMs"]
        .as_i64()
        .filter(|ms| (0..=10_000).contains(ms))
        .ok_or("Invalid IMU interval")?;
    let sensor = pose(&input["sensor"])?;
    let site = read_site(input)?;
    // ASCOM DriveRate nominal arcseconds per second. Evaluate the ENU rotation
    // at the equivalent sidereal interval, keeping the actual exposure timestamp
    // and the conservative non-sidereal uncertainty in measure() unchanged.
    let speed = match input["rate"].as_str() {
        Some("SIDEREAL") => 15.041,
        Some("LUNAR") => 14.685,
        Some("SOLAR") => 15.0,
        Some("OFF") => 0.0,
        _ => return Err("Invalid tracking rate".into()),
    };
    let delta = if speed > 0.0 {
        let elapsed = (elapsed as f64 * speed / 15.041).round() as i64;
        // The same celestial pose rotates in ENU when tracking. A fixed camera-to-IMU
        // rotation cancels when comparing two poses, including a locked diagonal mirror.
        let at = shot["utcMs"]
            .as_i64()
            .and_then(|v| v.checked_add(elapsed))
            .ok_or("Missing epoch")?;
        let mirror = input.get("handEye").map(pose).transpose()?;
        let later = json!({"utcMs":at,"optical":shot["optical"],"sensor":input["sensor"]});
        rotation_delta_deg(
            world_from_sensor(shot, site, mirror)?,
            world_from_sensor(&later, site, mirror)?,
        )
    } else {
        rotation_delta_deg(pose(&shot["sensor"])?, sensor)
    };
    Ok(json!(delta <= HOLD_LIMIT_DEG))
}

fn read_site(input: &Value) -> Result<Site, String> {
    Ok(Site {
        latitude_deg: scalar(&input["latitude"], -90.0..=90.0)?,
        longitude_deg: scalar(&input["longitude"], -180.0..=180.0)?,
        elevation_meters: scalar(&input["elevation"], -500.0..=10_000.0)?,
    })
}

pub(crate) fn measure(input: &Value) -> Result<Value, String> {
    let site = read_site(input)?;
    let mirror = match input["mirrored"].as_bool() {
        Some(true) => Some(pose(&input["handEye"])?),
        Some(false) if input.get("handEye").is_none() => None,
        _ => return Err("Missing mirror calibration".into()),
    };
    let hand_eye_bound = if mirror.is_some() {
        scalar(&input["handEyeBound"], f64::MIN_POSITIVE..=0.5)?
    } else {
        0.0
    };
    let shot = &input["shot"];
    let solved = pose(&shot["optical"])?;
    let target = solved.multiply(vector(&input["axis"])?).unit();
    let now = world_from_sensor(shot, site, mirror)?;
    let drift = if let Some(first) = input.get("anchor") {
        pose(&first["optical"])?;
        let initial = world_from_sensor(first, site, mirror)?;
        rotation_delta_deg(initial, now)
    } else {
        0.0
    };

    // Retain the calibration and remount error even if the new image has zero residual.
    // The fitted uncertainty includes validation flexure. Motion during the exposure
    // is already included by the phone solver. Do not add either term twice.
    let residual = scalar(&input["validationResidual"], 0.0..=0.5)?;
    let calibration = scalar(&input["calibrationBound"], f64::MIN_POSITIVE..=0.5)?;
    let remount = scalar(&input["remountBound"], 0.0..=0.5)?;
    let motion = scalar(&input["exposureMotion"], 0.0..=0.02)?;
    let frame = scalar(&input["frameBound"], f64::MIN_POSITIVE..=0.5)?;
    if residual > calibration || motion > frame || !drift.is_finite() || drift > 0.5 {
        return Err("Inconsistent mechanical or pointing evidence".into());
    }
    // The shared runner accepts optical samples for up to ten seconds. Account for
    // this entire interval when sidereal tracking is absent or unknown.
    let untracked = if input["tracking"] == true {
        0.0
    } else {
        0.0042 * 10.0
    };
    Ok(json!({
        "raDeg":target.longitude_rad().to_degrees(),
        "decDeg":target.latitude_rad().to_degrees(),
        "uncertaintyDeg":calibration + remount + frame + drift + hand_eye_bound + untracked + HOLD_LIMIT_DEG
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn example() -> Value {
        let pose = json!([[0, 1, 0], [0, 0, 1], [1, 0, 0]]);
        let shot = json!({"optical":pose,"sensor":pose,"utcMs":1700000000000i64});
        json!({
            "latitude":30,"longitude":10,"elevation":0,"mirrored":false,
            "shot":shot,"anchor":shot,"tracking":true,
            "axis":[0.0,0.5,3.0f64.sqrt()/2.0],"validationResidual":0.02,
            "calibrationBound":0.05,"remountBound":0.02,"frameBound":0.01,
            "exposureMotion":0.004
        })
    }
    fn measure_axis(input: &Value) -> Value {
        crate::dispatch("pointing.measurePhoneAxis", input).unwrap()
    }
    #[test]
    fn tracked_solar_and_lunar_holds_accept_the_drive_but_reject_a_stalled_mount() {
        let mut input = example();
        let site = read_site(&input).unwrap();
        let pose = local_optical(&input["shot"], site).unwrap();
        input["shot"]["sensor"] = json!(pose.transpose().0);
        input["elapsedMs"] = json!(6000);
        for (rate, delta_ms) in [("SOLAR", 5984), ("LUNAR", 5858), ("SIDEREAL", 6000)] {
            input["rate"] = json!(rate);
            input["sensor"] = input["shot"]["sensor"].clone();
            assert_eq!(hold(&input).unwrap(), false);
            let mut shot = input["shot"].clone();
            shot["utcMs"] = json!(1_700_000_000_000_i64 + delta_ms);
            input["sensor"] = json!(local_optical(&shot, site).unwrap().transpose().0);
            assert_eq!(hold(&input).unwrap(), true);
            input["rate"] = json!("OFF");
            assert_eq!(hold(&input).unwrap(), false);
        }
        for elevation in [-501, 10001] {
            input["elevation"] = json!(elevation);
            assert!(hold(&input).is_err() && measure(&input).is_err());
        }
    }

    #[test]
    fn slow_slip_after_exposure_vetoes_the_slew_even_below_gyro_rate_threshold() {
        let mut input = example();
        input["sensor"] = input["shot"]["sensor"].clone();
        input["elapsedMs"] = json!(6000);
        input["rate"] = json!("OFF");
        assert_eq!(hold(&input).unwrap(), true);
        let (s, c) = 0.06_f64.to_radians().sin_cos();
        input["sensor"] = json!([[-s, c, 0], [0, 0, 1], [c, s, 0]]);
        assert_eq!(hold(&input).unwrap(), false);
        input["rate"] = json!("SIDEREAL");
        assert_eq!(hold(&input).unwrap(), false);
        input["elapsedMs"] = json!(10001);
        assert!(hold(&input).is_err());
    }
    #[test]
    fn projected_axis_uses_the_camera_not_the_stabilizer_or_readback() {
        let mut input = example();
        let m = measure_axis(&input);
        assert!(m["raDeg"].as_f64().unwrap().abs() < 1e-8);
        assert!((m["decDeg"].as_f64().unwrap() - 30.0).abs() < 1e-8);
        assert!((m["uncertaintyDeg"].as_f64().unwrap() - 0.10).abs() < 1e-5);
        input["tracking"] = json!(false);
        assert!((measure_axis(&input)["uncertaintyDeg"].as_f64().unwrap() - 0.142).abs() < 1e-5);
    }
    #[test]
    fn repeatable_installation_across_different_sky_fields_keeps_optical_error_bounds() {
        let site = Site {
            latitude_deg: 30.0,
            longitude_deg: 10.0,
            elevation_meters: 0.0,
        };
        let mut input = example();
        for (index, sky) in [
            json!([[0, 1, 0], [0, 0, 1], [1, 0, 0]]),
            json!([[-1, 0, 0], [0, 0, 1], [0, 1, 0]]),
            json!([[1, 0, 0], [0, 0.6, 0.8], [0, -0.8, 0.6]]),
        ]
        .into_iter()
        .enumerate()
        {
            let mut sample =
                json!({"optical": sky,"utcMs":1_700_000_000_000_i64 + index as i64 * 60_000});
            // Straight-through lens locked in the phone body. Sensor reports true ENU here.
            let local = local_optical(&sample, site).unwrap();
            sample["sensor"] = json!(local.transpose().0);
            if index == 0 {
                input["anchor"] = sample.clone();
            }
            input["shot"] = sample;
            let measured = measure_axis(&input);
            assert!((measured["uncertaintyDeg"].as_f64().unwrap() - 0.10).abs() < 1e-5);
        }
    }
    #[test]
    fn missing_hand_eye_excessive_flexure_motion_or_unexplained_roll_is_rejected() {
        let mut input = example();
        input["mirrored"] = json!(true);
        assert!(measure(&input).is_err());
        input["handEye"] = json!([[1, 0, 0], [0, 0, 1], [0, -1, 0]]);
        assert!(measure(&input).is_err());
        input["handEyeBound"] = json!(0.15);
        assert!((measure_axis(&input)["uncertaintyDeg"].as_f64().unwrap() - 0.25).abs() < 1e-5);
        input["shot"]["sensor"] = json!([[0, 0, 1], [0, -1, 0], [1, 0, 0]]);
        assert!(measure(&input).is_err());
        for (key, value) in [
            ("frameBound", 0.003),
            ("remountBound", 0.51),
            ("validationResidual", 0.051),
            ("exposureMotion", 0.021),
        ] {
            let mut bad = example();
            bad[key] = json!(value);
            assert!(measure(&bad).is_err());
        }
    }
}
