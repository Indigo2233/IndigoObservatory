use regex::Regex;
use serde_json::{Value, json};
use std::sync::OnceLock;

fn compact_regex() -> &'static Regex {
    static REGEX: OnceLock<Regex> = OnceLock::new();
    REGEX.get_or_init(|| {
        Regex::new(
            r"^([012]{4,32})A(\d{1,3})B(\d{1,3})S([+-]?\d+(?:\.\d+)?)T\s*([+-]?\d+(?:\.\d+)?)H\s*(\d+(?:\.\d+)?)$",
        )
        .expect("compact Gemini regex")
    })
}

fn frame(input: &Value) -> Result<&str, String> {
    input
        .get("frame")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing Gemini frame".to_string())
}

fn normalized_payload<'a>(frame: &'a str, prefix: &str) -> Option<&'a str> {
    let normalized = frame.trim().trim_end_matches('#').trim_end();
    normalized.strip_prefix(prefix)
}

pub fn parse_identity(input: &Value) -> Result<Value, String> {
    let value =
        normalized_payload(frame(input)?, "*H").filter(|value| value.starts_with("GeminiPowerBox"));
    Ok(value.map_or(Value::Null, |value| Value::String(value.to_string())))
}

pub fn parse_firmware(input: &Value) -> Result<Value, String> {
    let value = normalized_payload(frame(input)?, "*V").and_then(|value| {
        let digits: String = value.chars().take_while(char::is_ascii_digit).collect();
        digits.parse::<i32>().ok()
    });
    Ok(value.map_or(Value::Null, Value::from))
}

fn parse_bits(value: &str) -> Option<Vec<bool>> {
    if value.is_empty()
        || value.len() > 32
        || !value.bytes().all(|byte| matches!(byte, b'0' | b'1'))
    {
        return None;
    }
    Some(value.bytes().map(|byte| byte == b'1').collect())
}

fn parse_boolean(value: &str) -> Option<bool> {
    match value {
        "0" => Some(false),
        "1" => Some(true),
        _ => None,
    }
}

fn finite(value: &str) -> Option<f64> {
    value.parse::<f64>().ok().filter(|value| value.is_finite())
}

fn parse_mode(value: &str) -> Option<&'static str> {
    match value.parse::<u8>().ok()? {
        0 => Some("AUTOMATIC"),
        1 => Some("MANUAL_PWM"),
        2 => Some("BINARY_SWITCH"),
        _ => None,
    }
}

fn heater(enabled: &str, mode: &str, output: &str, maximum: f64) -> Option<Value> {
    let enabled = parse_boolean(enabled)?;
    let mode = parse_mode(mode)?;
    let output = finite(output).filter(|value| (0.0..=maximum).contains(value))?;
    Some(json!({"enabled": enabled, "mode": mode, "outputValue": output}))
}

fn compact_heater(enabled: char, mode: char, output: f64) -> Option<Value> {
    let enabled = match enabled {
        '0' => false,
        '1' => true,
        _ => return None,
    };
    let mode = parse_mode(&mode.to_string())?;
    Some(json!({"enabled": enabled, "mode": mode, "outputValue": output}))
}

fn parse_compact_device_temperature(value: &str) -> Option<f64> {
    let parsed = finite(value)?;
    Some(if value.contains('.') {
        parsed
    } else {
        parsed / 10.0
    })
}

fn dew_point(temperature_c: f64, humidity_percent: f64) -> Option<f64> {
    if humidity_percent <= 0.0 {
        return None;
    }
    let a = 17.62;
    let b = 243.12;
    let gamma = (humidity_percent / 100.0).ln() + a * temperature_c / (b + temperature_c);
    Some(b * gamma / (a - gamma))
}

fn parse_compact(payload: &str) -> Option<Value> {
    let captures = compact_regex().captures(payload)?;
    let output_field = captures.get(1)?.as_str();
    let compact_tail_length = 5;
    if output_field.len() < 4 + 1 + compact_tail_length {
        return None;
    }
    let dew_offset = output_field.len() - compact_tail_length;
    let dc = parse_bits(&output_field[..4])?;
    let usb = parse_bits(&output_field[4..dew_offset])?;
    let usb_master = if usb.len() == 1 { Some(usb[0]) } else { None };
    let usb_outputs = if usb_master.is_some() {
        Vec::new()
    } else {
        usb
    };
    let dew_a = finite(captures.get(2)?.as_str()).filter(|value| (0.0..=255.0).contains(value))?;
    let dew_b = finite(captures.get(3)?.as_str()).filter(|value| (0.0..=255.0).contains(value))?;
    let chars: Vec<char> = output_field.chars().collect();
    let heater_a = compact_heater(
        chars.get(dew_offset).copied()?,
        chars.get(dew_offset + 1).copied()?,
        dew_a,
    )?;
    let heater_b = compact_heater(
        chars.get(dew_offset + 2).copied()?,
        chars.get(dew_offset + 3).copied()?,
        dew_b,
    )?;
    let probe_attached = parse_boolean(&chars.get(dew_offset + 4)?.to_string())?;
    let device_temperature = parse_compact_device_temperature(captures.get(4)?.as_str())?;
    let ambient_temperature = finite(captures.get(5)?.as_str())?;
    let humidity =
        finite(captures.get(6)?.as_str()).filter(|value| (0.0..=100.0).contains(value))?;
    let device_attached = probe_attached && device_temperature > -126.5;
    Some(json!({
        "statusFormat": "COMPACT",
        "dcOutputs": dc,
        "usbMasterEnabled": usb_master,
        "usbOutputs": usb_outputs,
        "usbControlCount": usb_outputs.len(),
        "dewHeaters": [heater_a, heater_b],
        "ambientSensorAttached": true,
        "deviceTemperatureSensorAttached": device_attached,
        "deviceTemperatureC": if device_attached { Value::from(device_temperature) } else { Value::Null },
        "ambientTemperatureC": ambient_temperature,
        "humidityPercent": humidity,
        "dewPointC": dew_point(ambient_temperature, humidity),
        "inputVoltageV": Value::Null,
        "outputCurrentA": Value::Null,
        "outputPowerW": Value::Null
    }))
}

pub fn parse_status(input: &Value) -> Result<Value, String> {
    let Some(payload) = normalized_payload(frame(input)?, "*G") else {
        return Ok(json!({
            "telemetry": Value::Null,
            "error": "frame does not start with *G"
        }));
    };
    if let Some(value) = parse_compact(payload) {
        return Ok(json!({"telemetry": value, "error": Value::Null}));
    }
    let leading_bits = payload
        .chars()
        .take_while(|character| matches!(character, '0' | '1'))
        .count();
    if leading_bits >= 4 && payload.chars().nth(leading_bits) == Some('A') {
        return Ok(
            json!({"telemetry": Value::Null, "error": "invalid compact Gemini status fields"}),
        );
    }

    let terminators = [
        'D', 'U', 'A', 'T', 'A', 'M', 'B', 'M', 'C', 'C', 'S', 'T', 'H', 'D', 'V', 'C', 'P',
    ];
    let mut fields = Vec::with_capacity(terminators.len());
    let mut position = 0;
    for (index, terminator) in terminators.into_iter().enumerate() {
        let Some(relative_end) = payload[position..].find(terminator) else {
            return Ok(json!({
                "telemetry": Value::Null,
                "error": format!("missing field terminator {terminator} at index {index}")
            }));
        };
        let end = position + relative_end;
        fields.push(&payload[position..end]);
        position = end + terminator.len_utf8();
    }
    if position != payload.len() {
        return Ok(json!({"telemetry": Value::Null, "error": "trailing data after final P"}));
    }
    let error = |message: String| Ok(json!({"telemetry": Value::Null, "error": message}));
    let Some(dc) = parse_bits(fields[0]) else {
        return error(format!("invalid DC bits '{}'", fields[0]));
    };
    let Some(usb) = parse_bits(fields[1]) else {
        return error(format!("invalid USB bits '{}'", fields[1]));
    };
    let Some(ambient_attached) = parse_boolean(fields[2]) else {
        return error(format!("invalid AHT20 flag '{}'", fields[2]));
    };
    let Some(device_attached) = parse_boolean(fields[3]) else {
        return error(format!("invalid DS18B20 flag '{}'", fields[3]));
    };
    let Some(heater_a) = heater(fields[4], fields[5], fields[8], 100.0) else {
        return error(format!(
            "invalid dew channel 1 fields '{},{},{}'",
            fields[4], fields[5], fields[8]
        ));
    };
    let Some(heater_b) = heater(fields[6], fields[7], fields[9], 100.0) else {
        return error(format!(
            "invalid dew channel 2 fields '{},{},{}'",
            fields[6], fields[7], fields[9]
        ));
    };
    let required = |field: &str, label: &str| {
        finite(field).ok_or_else(|| format!("invalid {label} '{field}'"))
    };
    let device_temperature = match required(fields[10], "device temperature") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    let ambient_temperature = match required(fields[11], "ambient temperature") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    let Some(humidity) = finite(fields[12]).filter(|value| (0.0..=100.0).contains(value)) else {
        return error(format!("invalid humidity '{}'", fields[12]));
    };
    let dew_point = match required(fields[13], "dew point") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    let voltage = match required(fields[14], "voltage") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    let current = match required(fields[15], "current") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    let power = match required(fields[16], "power") {
        Ok(value) => value,
        Err(error) => return Ok(json!({"telemetry": Value::Null, "error": error})),
    };
    Ok(json!({
        "telemetry": {
            "statusFormat": "EXTENDED",
            "dcOutputs": dc,
            "usbMasterEnabled": Value::Null,
            "usbOutputs": usb,
            "usbControlCount": usb.len(),
            "dewHeaters": [heater_a, heater_b],
            "ambientSensorAttached": ambient_attached,
            "deviceTemperatureSensorAttached": device_attached,
            "deviceTemperatureC": device_temperature,
            "ambientTemperatureC": ambient_temperature,
            "humidityPercent": humidity,
            "dewPointC": dew_point,
            "inputVoltageV": voltage,
            "outputCurrentA": current,
            "outputPowerW": power
        },
        "error": Value::Null
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compact_status_rejects_out_of_range_dew_and_humidity() {
        assert!(
            parse_status(&json!({
                "frame": "*G0010112121A256B0S142T 28.90H 81.20#"
            }))
            .unwrap()["telemetry"]
                .is_null()
        );
        assert!(
            parse_status(&json!({
                "frame": "*G0010112121A0B0S142T 28.90H 101.00#"
            }))
            .unwrap()["telemetry"]
                .is_null()
        );
    }

    #[test]
    fn compact_hardware_fixture_maps_usb_and_heaters() {
        let result = parse_status(&json!({
            "frame": "*G1111101011A10B2S117T 26.60H\n69.50#"
        }))
        .unwrap();
        assert_eq!(result["telemetry"]["usbMasterEnabled"], true);
        assert_eq!(result["telemetry"]["deviceTemperatureC"], 11.7);
        assert_eq!(result["telemetry"]["dewHeaters"][0]["outputValue"], 10.0);
    }

    #[test]
    fn non_status_frame_returns_structured_parse_error() {
        let result = parse_status(&json!({"frame": "*V308#"})).unwrap();
        assert!(result["telemetry"].is_null());
        assert_eq!(result["error"], "frame does not start with *G");
    }
}
