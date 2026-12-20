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
    use super::compute_fov;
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
}
