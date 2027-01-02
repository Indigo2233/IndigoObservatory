use serde_json::{Value, json};

use crate::{bytes, json_bytes};

const REPORT_LENGTH: usize = 16;
const OUTPUT_REPORT_ID: u8 = 3;
const INPUT_REPORT_ID: u8 = 1;
const SELECTOR_STATUS: u8 = 0x03;
const SELECTOR_IDENTITY: u8 = 0x04;
const SELECTOR_SERIAL: u8 = 0x0C;
const MAX_TRAVEL: i32 = 600_000;

fn report(input: &Value, key: &str) -> Result<Vec<u8>, String> {
    bytes(
        input
            .get(key)
            .ok_or_else(|| format!("missing {key} report"))?,
    )
}

fn integer(input: &Value, key: &str) -> Result<i32, String> {
    input
        .get(key)
        .and_then(Value::as_i64)
        .and_then(|value| i32::try_from(value).ok())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn optional_bool(input: &Value, key: &str, fallback: bool) -> Result<bool, String> {
    match input.get(key) {
        None => Ok(fallback),
        Some(value) => value.as_bool().ok_or_else(|| format!("invalid {key}")),
    }
}

fn is_reply(report: &[u8], selector: u8) -> bool {
    report.len() >= REPORT_LENGTH
        && report[0] == INPUT_REPORT_ID
        && report[1] == 0x7E
        && report[2] == 0x5A
        && report[3] == selector
}

pub fn is_reply_operation(input: &Value) -> Result<Value, String> {
    let report = report(input, "report")?;
    let selector = integer(input, "selector")?;
    let selector =
        u8::try_from(selector).map_err(|_| "ZWO EAF selector must be 0..255".to_string())?;
    Ok(Value::Bool(is_reply(&report, selector)))
}

fn u24(high: u8, middle: u8, low: u8) -> i32 {
    (i32::from(high) << 16) | (i32::from(middle) << 8) | i32::from(low)
}

fn put_u24(target: &mut [u8], offset: usize, value: i32) {
    target[offset] = (value >> 16) as u8;
    target[offset + 1] = (value >> 8) as u8;
    target[offset + 2] = value as u8;
}

pub fn query(input: &Value) -> Result<Value, String> {
    let selector = integer(input, "selector")?;
    let selector =
        u8::try_from(selector).map_err(|_| "ZWO EAF selector must be 0..255".to_string())?;
    let mut report = [0_u8; REPORT_LENGTH];
    report[..5].copy_from_slice(&[OUTPUT_REPORT_ID, 0x7E, 0x5A, 0x02, selector]);
    Ok(json_bytes(&report))
}

pub fn parse_identity(input: &Value) -> Result<Value, String> {
    let identity_report = report(input, "identityReport")?;
    if !is_reply(&identity_report, SELECTOR_IDENTITY) {
        return Ok(Value::Null);
    }
    let serial = match input.get("serialReport") {
        None | Some(Value::Null) => String::new(),
        Some(raw) => {
            let serial_report = bytes(raw)?;
            if !is_reply(&serial_report, SELECTOR_SERIAL) {
                return Ok(Value::Null);
            }
            if serial_report[4..12].iter().all(|byte| *byte == 0) {
                String::new()
            } else {
                serial_report[4..12]
                    .iter()
                    .map(|byte| format!("{byte:02x}"))
                    .collect::<String>()
            }
        }
    };
    let model_bytes = identity_report[8..16]
        .iter()
        .copied()
        .take_while(|byte| *byte != 0)
        .collect::<Vec<_>>();
    let model = String::from_utf8_lossy(&model_bytes).trim().to_string();
    if model.is_empty() {
        return Ok(Value::Null);
    }
    Ok(json!({
        "model": model,
        "firmwareMajor": identity_report[4],
        "firmwareMinor": identity_report[5],
        "firmwarePatch": identity_report[6],
        "serial": serial
    }))
}

fn identity_field<'a>(identity: &'a Value, key: &str) -> Result<&'a Value, String> {
    identity
        .get(key)
        .ok_or_else(|| format!("missing ZWO EAF identity field {key}"))
}

pub fn supports_verified_protocol(input: &Value) -> Result<Value, String> {
    let identity = input
        .get("identity")
        .ok_or_else(|| "missing ZWO EAF identity".to_string())?;
    let model = identity_field(identity, "model")?
        .as_str()
        .ok_or_else(|| "invalid ZWO EAF model".to_string())?;
    let firmware_number = |key| -> Result<i32, String> {
        identity_field(identity, key)?
            .as_i64()
            .and_then(|value| i32::try_from(value).ok())
            .ok_or_else(|| format!("invalid ZWO EAF firmware field {key}"))
    };
    let major = firmware_number("firmwareMajor")?;
    let minor = firmware_number("firmwareMinor")?;
    let patch = firmware_number("firmwarePatch")?;
    let number = major
        .checked_mul(10_000)
        .and_then(|value| {
            minor
                .checked_mul(100)
                .and_then(|minor| value.checked_add(minor))
        })
        .and_then(|value| value.checked_add(patch))
        .ok_or_else(|| "invalid ZWO EAF firmware number".to_string())?;
    // Firmware 3.3.6+ uses the 24-bit position 16-byte HID layout across EAF variants
    // (for example EAFN and classic EAF-0-0). Reject older firmware and non-EAF models.
    let supported_model = model.starts_with("EAF")
        && model
            .bytes()
            .all(|byte| byte.is_ascii_graphic() || byte == b' ');
    Ok(Value::Bool(supported_model && number >= 30_306))
}

pub fn parse_status(input: &Value) -> Result<Value, String> {
    let report = report(input, "report")?;
    if !is_reply(&report, SELECTOR_STATUS) {
        return Ok(Value::Null);
    }
    let position = u24(report[7], report[8], report[9]);
    let max_step =
        (i32::from(report[6]) << 16) | (i32::from(report[14]) << 8) | i32::from(report[15]);
    if !(0..=MAX_TRAVEL).contains(&position) || !(1..=MAX_TRAVEL).contains(&max_step) {
        return Ok(Value::Null);
    }
    let flags = report[13];
    let hand_controller_active = flags & 0x04 != 0;
    let raw_temperature = (u16::from(report[11]) << 8) | u16::from(report[12]);
    let temperature = f64::from(raw_temperature) / 100.0 - 300.0;
    let temperature = (temperature > -273.0 && !hand_controller_active).then_some(temperature);
    Ok(json!({
        "position": position,
        "moving": report[4] == 1,
        "maxStep": max_step,
        "backlash": report[5],
        "beep": flags & 0x01 != 0,
        "reverse": flags & 0x02 != 0,
        "handControllerActive": hand_controller_active,
        "temperatureC": temperature,
        "errorCode": if report[4] > 1 { report[4] } else { flags >> 4 }
    }))
}

fn status_field<'a>(status: &'a Value, key: &str) -> Result<&'a Value, String> {
    status
        .get(key)
        .ok_or_else(|| format!("missing ZWO EAF status field {key}"))
}

fn status_integer(status: &Value, key: &str) -> Result<i32, String> {
    status_field(status, key)?
        .as_i64()
        .and_then(|value| i32::try_from(value).ok())
        .ok_or_else(|| format!("invalid ZWO EAF status field {key}"))
}

fn status_boolean(status: &Value, key: &str) -> Result<bool, String> {
    status_field(status, key)?
        .as_bool()
        .ok_or_else(|| format!("invalid ZWO EAF status field {key}"))
}

fn ensure_state_change_allowed(status: &Value) -> Result<(), String> {
    if status_boolean(status, "moving")? {
        return Err("ZWO EAF is moving".to_string());
    }
    if status_boolean(status, "handControllerActive")? {
        return Err("ZWO EAF hand controller is active".to_string());
    }
    if status_integer(status, "errorCode")? != 0 {
        return Err("ZWO EAF reports an error".to_string());
    }
    Ok(())
}

fn state_command(status: &Value) -> Result<[u8; REPORT_LENGTH], String> {
    let backlash = status_integer(status, "backlash")?;
    let max_step = status_integer(status, "maxStep")?;
    let position = status_integer(status, "position")?;
    if !(0..=0xFF).contains(&backlash) {
        return Err("ZWO EAF backlash must be 0..255".to_string());
    }
    if !(1..=MAX_TRAVEL).contains(&max_step) {
        return Err("ZWO EAF max step is out of range".to_string());
    }
    if !(0..=MAX_TRAVEL).contains(&position) {
        return Err("ZWO EAF position is out of range".to_string());
    }
    let mut command = [0_u8; REPORT_LENGTH];
    command[..4].copy_from_slice(&[OUTPUT_REPORT_ID, 0x7E, 0x5A, SELECTOR_STATUS]);
    command[5] = backlash as u8;
    command[6] = (max_step >> 16) as u8;
    put_u24(&mut command, 7, position);
    let beep = status_boolean(status, "beep")?;
    let reverse = status_boolean(status, "reverse")?;
    command[13] = u8::from(beep) | (u8::from(reverse) << 1);
    command[14] = (max_step >> 8) as u8;
    command[15] = max_step as u8;
    Ok(command)
}

pub fn move_command(input: &Value) -> Result<Value, String> {
    let status = input
        .get("status")
        .ok_or_else(|| "missing ZWO EAF status".to_string())?;
    ensure_state_change_allowed(status)?;
    let max_step = status_integer(status, "maxStep")?;
    let target = integer(input, "target")?;
    if !(0..=max_step).contains(&target) {
        return Err("ZWO EAF target is out of range".to_string());
    }
    let mut command = state_command(status)?;
    command[4] = 1;
    put_u24(&mut command, 7, target);
    Ok(json_bytes(&command))
}

pub fn stop_command(input: &Value) -> Result<Value, String> {
    let status = input
        .get("status")
        .ok_or_else(|| "missing ZWO EAF status".to_string())?;
    Ok(json_bytes(&state_command(status)?))
}

pub fn reset_position_command(input: &Value) -> Result<Value, String> {
    let status = input
        .get("status")
        .ok_or_else(|| "missing ZWO EAF status".to_string())?;
    ensure_state_change_allowed(status)?;
    let position = integer(input, "position")?;
    let max_step = status_integer(status, "maxStep")?;
    if !(0..=max_step).contains(&position) {
        return Err("ZWO EAF reset position is out of range".to_string());
    }
    let mut reset_status = status.clone();
    reset_status["position"] = Value::from(position);
    let mut command = state_command(&reset_status)?;
    command[10] = 1;
    Ok(json_bytes(&command))
}

pub fn settings_command(input: &Value) -> Result<Value, String> {
    let status = input
        .get("status")
        .ok_or_else(|| "missing ZWO EAF status".to_string())?;
    ensure_state_change_allowed(status)?;
    let reverse = optional_bool(input, "reverse", status_boolean(status, "reverse")?)?;
    let backlash = match input.get("backlash") {
        Some(_) => integer(input, "backlash")?,
        None => status_integer(status, "backlash")?,
    };
    let max_step = match input.get("maxStep") {
        Some(_) => integer(input, "maxStep")?,
        None => status_integer(status, "maxStep")?,
    };
    if !(0..=0xFF).contains(&backlash) {
        return Err("ZWO EAF backlash must be 0..255".to_string());
    }
    let position = status_integer(status, "position")?;
    if !(1..=MAX_TRAVEL).contains(&max_step) || max_step < position {
        return Err("ZWO EAF max step is out of range".to_string());
    }
    let mut updated = status.clone();
    updated["reverse"] = Value::Bool(reverse);
    updated["backlash"] = Value::from(backlash);
    updated["maxStep"] = Value::from(max_step);
    let mut command = state_command(&updated)?;
    if max_step != status_integer(status, "maxStep")? {
        command[10] = 2;
    }
    Ok(json_bytes(&command))
}

#[cfg(test)]
mod tests {
    use super::*;

    const STATUS: [u8; 16] = [1, 126, 90, 3, 0, 0, 0, 0, 155, 149, 0, 128, 82, 1, 234, 96];

    #[test]
    fn query_and_captured_status_match_device_packets() {
        assert_eq!(
            query(&json!({"selector": 3})).unwrap(),
            json!([3, 126, 90, 2, 3, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0])
        );
        let status = parse_status(&json!({"report": STATUS})).unwrap();
        assert_eq!(status["position"], 39_829);
        assert_eq!(status["maxStep"], 60_000);
        assert_eq!(status["temperatureC"], 28.5);
        assert_eq!(status["errorCode"], 0);
    }

    #[test]
    fn move_preserves_settings_and_stop_clears_motion() {
        let status = parse_status(&json!({"report": STATUS})).unwrap();
        let command = move_command(&json!({"status": status.clone(), "target": 39_879})).unwrap();
        assert_eq!(
            command,
            json!([3, 126, 90, 3, 1, 0, 0, 0, 155, 199, 0, 0, 0, 1, 234, 96])
        );
        assert_eq!(stop_command(&json!({"status": status})).unwrap()[4], 0);
    }

    #[test]
    fn identity_and_firmware_gate_match_capture() {
        let identity = parse_identity(&json!({
            "identityReport": [1,126,90,4,3,3,6,0,69,65,70,78,0,0,0,0],
            "serialReport": [1,126,90,12,1,2,3,4,5,6,7,8,0,0,0,0]
        }))
        .unwrap();
        assert_eq!(identity["model"], "EAFN");
        assert_eq!(identity["serial"], "0102030405060708");
        assert_eq!(
            supports_verified_protocol(&json!({"identity": identity})).unwrap(),
            true
        );
    }

    #[test]
    fn identity_accepts_classic_eaf_without_serial_and_rejects_old_firmware() {
        let classic = parse_identity(&json!({
            "identityReport": [1,126,90,4,3,3,8,65,69,65,70,45,48,45,48,0],
            "serialReport": [1,126,90,12,0,0,0,0,0,0,0,0,0,0,0,0]
        }))
        .unwrap();
        assert_eq!(classic["model"], "EAF-0-0");
        assert_eq!(classic["firmwareMajor"], 3);
        assert_eq!(classic["firmwareMinor"], 3);
        assert_eq!(classic["firmwarePatch"], 8);
        assert_eq!(classic["serial"], "");
        assert_eq!(
            supports_verified_protocol(&json!({"identity": classic})).unwrap(),
            true
        );

        let missing_serial = parse_identity(&json!({
            "identityReport": [1,126,90,4,3,3,8,65,69,65,70,45,48,45,48,0],
            "serialReport": null
        }))
        .unwrap();
        assert_eq!(missing_serial["model"], "EAF-0-0");
        assert_eq!(missing_serial["serial"], "");

        let malformed_serial = parse_identity(&json!({
            "identityReport": [1,126,90,4,3,3,8,65,69,65,70,45,48,45,48,0],
            "serialReport": [1,126,90,3,0,0,0,0,0,0,0,0,0,0,0,0]
        }))
        .unwrap();
        assert_eq!(malformed_serial, Value::Null);

        let legacy_fw = json!({
            "model": "EAF-0-0",
            "firmwareMajor": 3,
            "firmwareMinor": 3,
            "firmwarePatch": 5,
            "serial": ""
        });
        assert_eq!(
            supports_verified_protocol(&json!({"identity": legacy_fw})).unwrap(),
            false
        );

        let non_eaf = json!({
            "model": "EFW",
            "firmwareMajor": 3,
            "firmwareMinor": 3,
            "firmwarePatch": 8,
            "serial": "0102030405060708"
        });
        assert_eq!(
            supports_verified_protocol(&json!({"identity": non_eaf})).unwrap(),
            false
        );
    }
}
