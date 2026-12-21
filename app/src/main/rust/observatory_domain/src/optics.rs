use serde_json::{Value, json};

fn positive_number(input: &Value, key: &str) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite() && *value > 0.0)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn positive_u64(input: &Value, key: &str) -> Result<u64, String> {
    input
        .get(key)
        .and_then(Value::as_u64)
        .filter(|value| *value > 0)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn finite_number(input: &Value, key: &str) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn optional_finite_number(input: &Value, key: &str) -> Result<Option<f64>, String> {
    match input.get(key) {
        None | Some(Value::Null) => Ok(None),
        Some(value) => value
            .as_f64()
            .filter(|number| number.is_finite())
            .map(Some)
            .ok_or_else(|| format!("invalid {key}")),
    }
}

fn required_bool(input: &Value, key: &str) -> Result<bool, String> {
    input
        .get(key)
        .and_then(Value::as_bool)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn normalize_degrees(degrees: f64) -> f64 {
    ((degrees % 360.0) + 360.0) % 360.0
}

fn target_mechanical_angle(sky_position_angle_deg: f64, offset_deg: f64, reversed: bool) -> f64 {
    let relative = normalize_degrees(sky_position_angle_deg - offset_deg);
    if reversed {
        normalize_degrees(-relative)
    } else {
        relative
    }
}

fn sky_position_angle(mechanical_angle_deg: f64, offset_deg: f64, reversed: bool) -> f64 {
    let signed = if reversed {
        -mechanical_angle_deg
    } else {
        mechanical_angle_deg
    };
    normalize_degrees(signed + offset_deg)
}

fn angular_error(first_deg: f64, second_deg: f64) -> f64 {
    let delta = (normalize_degrees(first_deg) - normalize_degrees(second_deg)).abs();
    delta.min(360.0 - delta)
}

fn calibrated_offset(
    solved_sky_position_angle_deg: f64,
    mechanical_angle_deg: f64,
    reversed: bool,
) -> f64 {
    let signed = if reversed {
        -mechanical_angle_deg
    } else {
        mechanical_angle_deg
    };
    normalize_degrees(solved_sky_position_angle_deg - signed)
}

/// Computes rotator sensor-angle mappings and calibration through the Rust domain boundary.
pub(crate) fn compute_sensor_angle(input: &Value) -> Result<Value, String> {
    let action = input
        .get("action")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing or invalid sensor angle action".to_string())?;
    match action {
        "evaluate" => evaluate_sensor_angle(input),
        "adjust" => {
            let sky = finite_number(input, "skyPositionAngleDeg")?;
            let delta = finite_number(input, "deltaDeg")?;
            Ok(json!({
                "operation": "sensorAngle",
                "action": "adjust",
                "normalizedSkyPositionAngleDeg": normalize_degrees(sky + delta)
            }))
        }
        "normalize" => {
            let angle = finite_number(input, "angleDeg")?;
            Ok(json!({
                "operation": "sensorAngle",
                "action": "normalize",
                "normalizedAngleDeg": normalize_degrees(angle)
            }))
        }
        "angularError" => {
            let first = finite_number(input, "firstDeg")?;
            let second = finite_number(input, "secondDeg")?;
            Ok(json!({
                "operation": "sensorAngle",
                "action": "angularError",
                "angularErrorDeg": angular_error(first, second)
            }))
        }
        "calibrate" => {
            let solved = finite_number(input, "solvedSkyPositionAngleDeg")?;
            let mechanical = finite_number(input, "mechanicalAngleDeg")?;
            let reversed = required_bool(input, "reversed")?;
            Ok(json!({
                "operation": "sensorAngle",
                "action": "calibrate",
                "normalizedSolvedSkyPositionAngleDeg": normalize_degrees(solved),
                "calibratedOffsetDeg": calibrated_offset(solved, mechanical, reversed)
            }))
        }
        "skyFromMechanical" => {
            let mechanical = finite_number(input, "mechanicalAngleDeg")?;
            let offset = finite_number(input, "offsetDeg")?;
            let reversed = required_bool(input, "reversed")?;
            Ok(json!({
                "operation": "sensorAngle",
                "action": "skyFromMechanical",
                "skyPositionAngleDeg": sky_position_angle(mechanical, offset, reversed)
            }))
        }
        _ => Err(format!("unknown sensor angle action: {action}")),
    }
}

fn evaluate_sensor_angle(input: &Value) -> Result<Value, String> {
    let sky = finite_number(input, "skyPositionAngleDeg")?;
    let offset = finite_number(input, "offsetDeg")?;
    let reversed = required_bool(input, "reversed")?;
    let mechanical = optional_finite_number(input, "mechanicalAngleDeg")?;
    let solved = optional_finite_number(input, "solvedSkyPositionAngleDeg")?;
    let normalized_sky = normalize_degrees(sky);
    let target_mechanical = target_mechanical_angle(sky, offset, reversed);
    let mapped_sky = mechanical.map(|value| sky_position_angle(value, offset, reversed));
    let normalized_solved = solved.map(normalize_degrees);
    let error = solved.map(|value| angular_error(sky, value));
    let calibrated = match (solved, mechanical) {
        (Some(solved_angle), Some(mechanical_angle)) => {
            Some(calibrated_offset(solved_angle, mechanical_angle, reversed))
        }
        _ => None,
    };
    Ok(json!({
        "operation": "sensorAngle",
        "action": "evaluate",
        "normalizedSkyPositionAngleDeg": normalized_sky,
        "targetMechanicalAngleDeg": target_mechanical,
        "skyPositionAngleDeg": mapped_sky,
        "normalizedSolvedSkyPositionAngleDeg": normalized_solved,
        "angularErrorDeg": error,
        "calibratedOffsetDeg": calibrated
    }))
}

pub(crate) fn compute_fov(input: &Value) -> Result<Value, String> {
    let mode = input
        .get("mode")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing or invalid mode".to_string())?;
    let focal_length_mm = positive_number(input, "focalLengthMm")?;
    match mode {
        "EYEPIECE" => {
            let eyepiece = input
                .get("eyepiece")
                .ok_or_else(|| "missing eyepiece".to_string())?;
            let eyepiece_focal_length_mm = positive_number(eyepiece, "focalLengthMm")?;
            let apparent_fov_deg = positive_number(eyepiece, "apparentFovDeg")?;
            let circle_deg = apparent_fov_deg * eyepiece_focal_length_mm / focal_length_mm;
            Ok(json!({
                "mode": "EYEPIECE",
                "circleDeg": circle_deg,
                "magnification": focal_length_mm / eyepiece_focal_length_mm
            }))
        }
        "SENSOR" => {
            let sensor = input
                .get("sensor")
                .ok_or_else(|| "missing sensor".to_string())?;
            let pixel_size_um = positive_number(sensor, "pixelSizeUm")?;
            let width_px = positive_u64(sensor, "widthPx")? as f64;
            let height_px = positive_u64(sensor, "heightPx")? as f64;
            let binning = input
                .get("binning")
                .and_then(Value::as_u64)
                .filter(|value| *value > 0)
                .unwrap_or(1) as f64;
            let arcsec_per_pixel = 206.265 * pixel_size_um * binning / focal_length_mm;
            Ok(json!({
                "mode": "SENSOR",
                "rectWidthDeg": arcsec_per_pixel * width_px / 3600.0,
                "rectHeightDeg": arcsec_per_pixel * height_px / 3600.0
            }))
        }
        _ => Err(format!("unknown FOV mode: {mode}")),
    }
}

#[cfg(test)]
mod tests {
    use super::{compute_fov, compute_sensor_angle};
    use serde_json::json;

    #[test]
    fn computes_eyepiece_true_field_and_magnification() {
        let result = compute_fov(&json!({
            "mode": "EYEPIECE",
            "focalLengthMm": 500.0,
            "eyepiece": {
                "focalLengthMm": 25.0,
                "apparentFovDeg": 50.0
            }
        }))
        .unwrap();
        assert_eq!(result["mode"], "EYEPIECE");
        assert!((result["circleDeg"].as_f64().unwrap() - 2.5).abs() < 1e-12);
        assert!((result["magnification"].as_f64().unwrap() - 20.0).abs() < 1e-12);
    }

    #[test]
    fn computes_sensor_rectangle_with_binning() {
        let result = compute_fov(&json!({
            "mode": "SENSOR",
            "focalLengthMm": 500.0,
            "binning": 2,
            "sensor": {
                "pixelSizeUm": 3.75,
                "widthPx": 1920,
                "heightPx": 1080
            }
        }))
        .unwrap();
        let width = result["rectWidthDeg"].as_f64().unwrap();
        let height = result["rectHeightDeg"].as_f64().unwrap();
        let scale = 206.265 * 3.75 * 2.0 / 500.0;
        assert!((width - scale * 1920.0 / 3600.0).abs() < 1e-12);
        assert!((height - scale * 1080.0 / 3600.0).abs() < 1e-12);
    }

    #[test]
    fn rejects_invalid_geometry() {
        assert!(
            compute_fov(&json!({
                "mode": "SENSOR",
                "focalLengthMm": 500.0,
                "sensor": {
                    "pixelSizeUm": 0.0,
                    "widthPx": 1920,
                    "heightPx": 1080
                }
            }))
            .is_err()
        );
    }

    #[test]
    fn sensor_angle_evaluates_direct_mapping_error_and_calibration() {
        let result = compute_sensor_angle(&json!({
            "action": "evaluate",
            "skyPositionAngleDeg": 87.0,
            "offsetDeg": 0.0,
            "reversed": false,
            "mechanicalAngleDeg": 12.0,
            "solvedSkyPositionAngleDeg": 87.0
        }))
        .unwrap();
        assert_eq!(result["operation"], "sensorAngle");
        assert_eq!(result["action"], "evaluate");
        assert!((result["normalizedSkyPositionAngleDeg"].as_f64().unwrap() - 87.0).abs() < 1e-12);
        assert!((result["targetMechanicalAngleDeg"].as_f64().unwrap() - 87.0).abs() < 1e-12);
        assert!((result["skyPositionAngleDeg"].as_f64().unwrap() - 12.0).abs() < 1e-12);
        assert!(
            (result["normalizedSolvedSkyPositionAngleDeg"]
                .as_f64()
                .unwrap()
                - 87.0)
                .abs()
                < 1e-12
        );
        assert!((result["angularErrorDeg"].as_f64().unwrap()).abs() < 1e-12);
        assert!((result["calibratedOffsetDeg"].as_f64().unwrap() - 75.0).abs() < 1e-12);
    }

    #[test]
    fn sensor_angle_preserves_reversed_mapping_and_wraparound_semantics() {
        let calibration = compute_sensor_angle(&json!({
            "action": "calibrate",
            "solvedSkyPositionAngleDeg": 7.0,
            "mechanicalAngleDeg": 12.0,
            "reversed": true
        }))
        .unwrap();
        assert!((calibration["calibratedOffsetDeg"].as_f64().unwrap() - 19.0).abs() < 1e-12);
        assert!(
            (calibration["normalizedSolvedSkyPositionAngleDeg"]
                .as_f64()
                .unwrap()
                - 7.0)
                .abs()
                < 1e-12
        );

        let evaluation = compute_sensor_angle(&json!({
            "action": "evaluate",
            "skyPositionAngleDeg": 7.0,
            "offsetDeg": 19.0,
            "reversed": true,
            "mechanicalAngleDeg": 12.0,
            "solvedSkyPositionAngleDeg": 7.0
        }))
        .unwrap();
        assert!((evaluation["targetMechanicalAngleDeg"].as_f64().unwrap() - 12.0).abs() < 1e-12);
        assert!((evaluation["skyPositionAngleDeg"].as_f64().unwrap() - 7.0).abs() < 1e-12);

        let error = compute_sensor_angle(&json!({
            "action": "angularError",
            "firstDeg": 359.0,
            "secondDeg": 1.0
        }))
        .unwrap();
        assert!((error["angularErrorDeg"].as_f64().unwrap() - 2.0).abs() < 1e-12);

        let adjusted = compute_sensor_angle(&json!({
            "action": "adjust",
            "skyPositionAngleDeg": 359.0,
            "deltaDeg": 2.0
        }))
        .unwrap();
        assert!((adjusted["normalizedSkyPositionAngleDeg"].as_f64().unwrap() - 1.0).abs() < 1e-12);
    }

    #[test]
    fn sensor_angle_rejects_invalid_requests() {
        assert!(
            compute_sensor_angle(&json!({
                "action": "evaluate",
                "skyPositionAngleDeg": 10.0,
                "offsetDeg": 0.0,
                "reversed": "false"
            }))
            .is_err()
        );
        assert!(
            compute_sensor_angle(&json!({
                "action": "unknown",
                "skyPositionAngleDeg": 10.0
            }))
            .is_err()
        );
    }
}
