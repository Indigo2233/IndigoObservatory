use serde_json::Value;

use crate::json_bytes;

const STATUS_ACTIVE_MASK: i64 = 0x010;
const STATUS_NOT_INITIALIZED: i64 = 0x100;
const STATUS_SPEED_MODE_MASK: i64 = 0x100;
const STATUS_HIGH_SPEED_MASK: i64 = 0x400;

fn input_i64(input: &Value, key: &str) -> Result<i64, String> {
    input
        .get(key)
        .and_then(Value::as_i64)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn axis_id(input: &Value) -> Result<u8, String> {
    let axis = input_i64(input, "axis")?;
    match axis {
        1 | 2 => Ok(axis as u8),
        _ => Err("Invalid Sky-Watcher axis.".to_string()),
    }
}

fn single_char(input: &Value, key: &str) -> Result<char, String> {
    let value = input
        .get(key)
        .and_then(Value::as_str)
        .ok_or_else(|| format!("missing or invalid {key}"))?;
    let mut characters = value.chars();
    let character = characters
        .next()
        .ok_or_else(|| format!("missing or invalid {key}"))?;
    if characters.next().is_some() || !character.is_ascii() {
        return Err(format!("invalid {key}"));
    }
    Ok(character)
}

fn ascii_frame(value: String) -> Result<Value, String> {
    if !value.is_ascii() {
        return Err("Sky-Watcher command must contain ASCII characters only.".to_string());
    }
    Ok(json_bytes(value.as_bytes()))
}

pub fn instant_stop(input: &Value) -> Result<Value, String> {
    let axis = axis_id(input)?;
    ascii_frame(format!(":L{axis}\r"))
}

pub fn command(input: &Value) -> Result<Value, String> {
    let command = single_char(input, "command")?;
    let axis = axis_id(input)?;
    let data = match input.get("data") {
        None | Some(Value::Null) => None,
        Some(_) => Some(input_i64(input, "data")?),
    };
    let digits = match input.get("digits") {
        None => 6,
        Some(_) => input_i64(input, "digits")?,
    };
    let payload = data
        .map(|value| encode_hex(value, digits))
        .transpose()?
        .unwrap_or_default();
    ascii_frame(format!(":{command}{axis}{payload}\r"))
}

pub fn axis_command(input: &Value) -> Result<Value, String> {
    let command = single_char(input, "command")?;
    let axis = axis_id(input)?;
    let mode = single_char(input, "mode")?;
    let direction = single_char(input, "directionDigit")?;
    ascii_frame(format!(":{command}{axis}{mode}{direction}\r"))
}

fn ascii_text(raw: &[u8]) -> String {
    raw.iter()
        .map(|byte| {
            if byte.is_ascii() {
                char::from(*byte)
            } else {
                '\u{FFFD}'
            }
        })
        .collect()
}

fn motor_error(code: i32) -> Option<&'static str> {
    match code {
        0 => Some("Unknown command"),
        1 => Some("Command length error"),
        2 => Some("Motor not stopped"),
        3 => Some("Invalid character"),
        4 => Some("Motor not initialized"),
        5 => Some("Motor driver sleeping"),
        7 => Some("PEC training is running"),
        8 => Some("No valid PEC data"),
        _ => None,
    }
}

pub fn parse_reply(input: &Value) -> Result<Value, String> {
    let raw = input
        .get("raw")
        .ok_or_else(|| "missing Sky-Watcher motor response".to_string())
        .and_then(crate::bytes)?;
    let text = ascii_text(&raw)
        .trim_end_matches(['\r', '\n', '\0'])
        .to_string();
    if text.is_empty() {
        return Err("Empty Sky-Watcher motor response.".to_string());
    }
    match text.chars().next().unwrap() {
        '=' => Ok(Value::String(text[1..].to_string())),
        '!' => {
            let code = hex_to_int_value(&text[1..])
                .ok()
                .and_then(|value| i32::try_from(value).ok())
                .unwrap_or(-1);
            Err(motor_error(code)
                .map_or_else(|| format!("Sky-Watcher motor error {text}"), str::to_string))
        }
        _ => Err(format!("Unexpected Sky-Watcher motor response: {text}")),
    }
}

pub fn is_motor_reply(input: &Value) -> Result<Value, String> {
    let raw = input
        .get("raw")
        .ok_or_else(|| "missing Sky-Watcher motor response".to_string())
        .and_then(crate::bytes)?;
    let text = ascii_text(&raw).trim_start().to_string();
    Ok(Value::Bool(text.starts_with('=') || text.starts_with('!')))
}

pub fn int_to_hex(input: &Value) -> Result<Value, String> {
    Ok(Value::String(encode_hex(
        input_i64(input, "data")?,
        input_i64(input, "digits")?,
    )?))
}

fn encode_hex(data: i64, digits: i64) -> Result<String, String> {
    if !matches!(digits, 0 | 1 | 2 | 4 | 6) {
        return Err(format!("Unsupported SynScan hex width {digits}."));
    }
    if digits == 0 {
        return Ok(String::new());
    }
    let digits = usize::try_from(digits).unwrap();
    let hex = format!("{data:X}");
    let padded = format!("{hex:0>digits$}");
    let bytes = padded.as_bytes();
    let mut pairs = bytes.chunks(2).collect::<Vec<_>>();
    pairs.reverse();
    Ok(pairs
        .into_iter()
        .map(|pair| String::from_utf8_lossy(pair))
        .collect())
}

pub fn hex_to_int(input: &Value) -> Result<Value, String> {
    let data = input
        .get("data")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing or invalid SynScan value".to_string())?;
    Ok(Value::from(hex_to_int_value(data)?))
}

fn hex_to_int_value(data: &str) -> Result<i64, String> {
    let cleaned = data.trim();
    if cleaned.is_empty() {
        return Ok(0);
    }
    if cleaned.chars().count() == 3 {
        return i64::from_str_radix(cleaned, 16)
            .map_err(|error| format!("Invalid SynScan hex value {cleaned}: {error}"));
    }
    if cleaned.len() > 6 {
        return Err(format!("SynScan value too long: {cleaned}"));
    }
    let hex = if cleaned.len().is_multiple_of(2) {
        let bytes = cleaned.as_bytes();
        let mut pairs = bytes.chunks(2).collect::<Vec<_>>();
        pairs.reverse();
        pairs
            .into_iter()
            .map(|pair| String::from_utf8_lossy(pair))
            .collect::<String>()
    } else {
        cleaned.to_string()
    };
    i64::from_str_radix(&hex, 16)
        .map_err(|error| format!("Invalid SynScan hex value {cleaned}: {error}"))
}

pub fn is_axis_active(input: &Value) -> Result<Value, String> {
    let status = input_i64(input, "status")?;
    Ok(Value::Bool(status & STATUS_ACTIVE_MASK != 0))
}

pub fn is_low_speed_continuous(input: &Value) -> Result<Value, String> {
    let status = input_i64(input, "status")?;
    Ok(Value::Bool(
        status & (STATUS_SPEED_MODE_MASK | STATUS_HIGH_SPEED_MASK) == STATUS_SPEED_MODE_MASK,
    ))
}

pub fn needs_initialize(input: &Value) -> Result<Value, String> {
    let status = input_i64(input, "status")?;
    Ok(Value::Bool(status == 0 || status == STATUS_NOT_INITIALIZED))
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    const POSITION_OFFSET: i64 = 0x80_0000;

    #[test]
    fn byte_pair_hex_round_trip_matches_synscan() {
        assert_eq!(encode_hex(0x12_3456, 6).unwrap(), "563412");
        assert_eq!(encode_hex(0x1234, 4).unwrap(), "3412");
        assert_eq!(hex_to_int_value("563412").unwrap(), 0x12_3456);
        assert_eq!(hex_to_int_value("3412").unwrap(), 0x1234);
        assert_eq!(hex_to_int_value("101").unwrap(), 0x101);
    }

    #[test]
    fn command_frames_axis_data_and_terminator() {
        assert_eq!(
            command(&json!({"command": "e", "axis": 1})).unwrap(),
            json!([58, 101, 49, 13])
        );
        assert_eq!(
            command(&json!({"command": "E", "axis": 2, "data": POSITION_OFFSET})).unwrap(),
            json!([58, 69, 50, 48, 48, 48, 48, 56, 48, 13])
        );
    }

    #[test]
    fn reply_maps_known_motor_errors() {
        assert_eq!(
            parse_reply(&json!({"raw": [61, 49, 48, 49, 13]})).unwrap(),
            "101"
        );
        assert!(
            parse_reply(&json!({"raw": [33, 50, 13]}))
                .unwrap_err()
                .contains("Motor not stopped")
        );
        assert_eq!(is_motor_reply(&json!({"raw": [32, 61, 13]})).unwrap(), true);
    }

    #[test]
    fn status_predicates_use_protocol_masks() {
        assert_eq!(is_axis_active(&json!({"status": 0x010})).unwrap(), true);
        assert_eq!(
            is_low_speed_continuous(&json!({"status": 0x100})).unwrap(),
            true
        );
        assert_eq!(
            is_low_speed_continuous(&json!({"status": 0x500})).unwrap(),
            false
        );
        assert_eq!(needs_initialize(&json!({"status": 0x100})).unwrap(), true);
        assert_eq!(needs_initialize(&json!({"status": 0x101})).unwrap(), false);
    }
}
