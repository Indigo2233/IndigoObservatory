use serde_json::{Value, json};

use crate::{bytes, json_bytes};

const REPORT_LENGTH: usize = 65;
const MAX_PAYLOAD_LENGTH: usize = REPORT_LENGTH - 3;

fn input_bytes(input: &Value, key: &str) -> Result<Vec<u8>, String> {
    bytes(
        input
            .get(key)
            .ok_or_else(|| format!("missing {key} byte array"))?,
    )
}

fn input_usize(input: &Value, key: &str) -> Result<usize, String> {
    input
        .get(key)
        .and_then(Value::as_u64)
        .and_then(|value| usize::try_from(value).ok())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn input_i32(input: &Value, key: &str) -> Result<i32, String> {
    input
        .get(key)
        .and_then(Value::as_i64)
        .and_then(|value| i32::try_from(value).ok())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn int32_bytes(value: i32) -> [u8; 4] {
    value.to_be_bytes()
}

fn read_i32(payload: &[u8], offset: usize) -> Option<i32> {
    let end = offset.checked_add(4)?;
    let bytes = payload.get(offset..end)?;
    Some(i32::from_be_bytes(bytes.try_into().ok()?))
}

fn read_u8(payload: &[u8], offset: usize) -> Option<u8> {
    payload.get(offset).copied()
}

fn ntc_temperature(raw: i32) -> Option<f64> {
    if !(1..=0xFFE).contains(&raw) {
        return None;
    }
    let resistance = (0xFFF - raw) as f64 / raw as f64;
    let kelvin = 1.0 / (resistance.ln() / 3950.0 + 1.0 / 298.15);
    Some(kelvin - 273.15)
}

pub fn encode(input: &Value) -> Result<Value, String> {
    let command = input
        .get("command")
        .and_then(Value::as_u64)
        .and_then(|value| u8::try_from(value).ok())
        .ok_or_else(|| "missing or invalid Oasis command".to_string())?;
    let payload = input
        .get("payload")
        .map(bytes)
        .transpose()?
        .unwrap_or_default();
    if payload.len() > MAX_PAYLOAD_LENGTH {
        return Err(format!(
            "Oasis HID payload exceeds {MAX_PAYLOAD_LENGTH} bytes"
        ));
    }
    let mut report = vec![0; REPORT_LENGTH];
    report[1] = command;
    report[2] = payload.len() as u8;
    report[3..3 + payload.len()].copy_from_slice(&payload);
    Ok(json_bytes(&report))
}

pub fn int32_encode(input: &Value) -> Result<Value, String> {
    Ok(json_bytes(&int32_bytes(input_i32(input, "value")?)))
}

pub fn int32_decode(input: &Value) -> Result<Value, String> {
    let payload = input_bytes(input, "payload")?;
    let offset = input_usize(input, "offset")?;
    Ok(read_i32(&payload, offset).map_or(Value::Null, Value::from))
}

pub fn endpoint_report(input: &Value) -> Result<Value, String> {
    let report = input_bytes(input, "report")?;
    let max_packet_size = input_usize(input, "maxPacketSize")?;
    let endpoint_report =
        if report.len() == max_packet_size.saturating_add(1) && report.first() == Some(&0) {
            &report[1..]
        } else {
            report.as_slice()
        };
    Ok(json_bytes(endpoint_report))
}

pub fn decode(input: &Value) -> Result<Value, String> {
    let report = input_bytes(input, "report")?;
    let length = input
        .get("length")
        .map(|_| input_usize(input, "length"))
        .transpose()?
        .unwrap_or(report.len());
    let length = length.min(report.len());
    if length < 2 {
        return Ok(Value::Null);
    }
    let header_offset = usize::from(report[0] == 0);
    if length < header_offset + 2 {
        return Ok(Value::Null);
    }
    let command = report[header_offset];
    let payload_length = usize::from(report[header_offset + 1]);
    if payload_length > length - header_offset - 2 {
        return Ok(Value::Null);
    }
    let payload = &report[header_offset + 2..header_offset + 2 + payload_length];
    Ok(json!({"command": command, "payload": json_bytes(payload)}))
}

pub fn focuser_status(input: &Value) -> Result<Value, String> {
    let payload = input_bytes(input, "payload")?;
    if payload.len() < 14 {
        return Ok(Value::Null);
    }
    let Some(position) = read_i32(&payload, 10) else {
        return Ok(Value::Null);
    };
    let moving = read_u8(&payload, 8).is_some_and(|value| value != 0);
    let external_temperature = read_i32(&payload, 4)
        .filter(|value| *value != i32::MIN)
        .map(|value| f64::from(value as u16 as i16) / 100.0);
    let temperature =
        external_temperature.or_else(|| read_i32(&payload, 0).and_then(ntc_temperature));
    Ok(json!({
        "position": position,
        "moving": moving,
        "temperatureC": temperature
    }))
}

fn config_from_payload(payload: &[u8]) -> Option<Value> {
    if payload.len() < 18 {
        return None;
    }
    Some(json!({
        "maxStep": read_i32(payload, 4)?,
        "backlash": read_i32(payload, 8)?,
        "speed": read_u8(payload, 12)?,
        "reverseDirection": read_u8(payload, 13)?,
        "backlashDirection": read_u8(payload, 14)?,
        "beepOnMove": read_u8(payload, 15)?,
        "beepOnStartup": read_u8(payload, 16)?,
        "bluetoothOn": read_u8(payload, 17)?
    }))
}

pub fn focuser_config(input: &Value) -> Result<Value, String> {
    let payload = input_bytes(input, "payload")?;
    Ok(config_from_payload(&payload).unwrap_or(Value::Null))
}

fn generation_length(input: &Value, first: usize, rose: usize) -> Result<usize, String> {
    match input.get("generation").and_then(Value::as_str) {
        Some("FIRST") => Ok(first),
        Some("ROSE") => Ok(rose),
        _ => Err("invalid Oasis focuser generation".to_string()),
    }
}

pub fn focuser_config_payload(input: &Value) -> Result<Value, String> {
    let length = generation_length(input, 18, 40)?;
    let config = input
        .get("config")
        .ok_or_else(|| "missing Oasis focuser config".to_string())?;
    let mut payload = vec![0; length];
    payload[0..4].copy_from_slice(&int32_bytes(input_i32(input, "mask")?));
    payload[4..8].copy_from_slice(&int32_bytes(input_i32(config, "maxStep")?));
    payload[8..12].copy_from_slice(&int32_bytes(input_i32(config, "backlash")?));
    payload[12] = input_i32(config, "speed")?.to_le_bytes()[0];
    payload[13] = input_i32(config, "reverseDirection")?.to_le_bytes()[0];
    payload[14] = input_i32(config, "backlashDirection")?.to_le_bytes()[0];
    payload[15] = input_i32(config, "beepOnMove")?.to_le_bytes()[0];
    payload[16] = input_i32(config, "beepOnStartup")?.to_le_bytes()[0];
    payload[17] = input_i32(config, "bluetoothOn")?.to_le_bytes()[0];
    Ok(json_bytes(&payload))
}

pub fn relative_move_payload(input: &Value) -> Result<Value, String> {
    let steps = input_i32(input, "steps")?;
    let direction = i32::from(steps >= 0);
    let magnitude = steps
        .checked_abs()
        .ok_or_else(|| "Oasis relative focuser movement cannot encode Int.MIN_VALUE".to_string())?;
    let mut payload = Vec::with_capacity(5);
    payload.push(direction as u8);
    payload.extend_from_slice(&int32_bytes(magnitude));
    Ok(json_bytes(&payload))
}

pub fn filter_wheel_status(input: &Value) -> Result<Value, String> {
    let payload = input_bytes(input, "payload")?;
    if payload.len() < 6 {
        return Ok(Value::Null);
    }
    Ok(json!({
        "state": read_u8(&payload, 4).unwrap(),
        "position": read_u8(&payload, 5).unwrap(),
        "temperatureC": read_i32(&payload, 0).and_then(ntc_temperature)
    }))
}

pub fn slot_name_payload(input: &Value) -> Result<Value, String> {
    let slot = input
        .get("slot")
        .and_then(Value::as_u64)
        .and_then(|value| u8::try_from(value).ok())
        .filter(|value| *value != 0)
        .ok_or_else(|| "invalid Oasis filter-wheel slot".to_string())?;
    let name = input
        .get("name")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing Oasis filter-wheel slot name".to_string())?;
    let mut payload = vec![0; 17];
    payload[0] = slot;
    let encoded = name.as_bytes();
    let count = encoded.len().min(16);
    payload[1..1 + count].copy_from_slice(&encoded[..count]);
    Ok(json_bytes(&payload))
}

pub fn slot_name_query_payload(input: &Value) -> Result<Value, String> {
    let slot = input
        .get("slot")
        .and_then(Value::as_u64)
        .and_then(|value| u8::try_from(value).ok())
        .filter(|value| *value != 0)
        .ok_or_else(|| "invalid Oasis filter-wheel slot".to_string())?;
    let mut payload = vec![0; 17];
    payload[0] = slot;
    Ok(json_bytes(&payload))
}

pub fn parse_slot_name(input: &Value) -> Result<Value, String> {
    let payload = input_bytes(input, "payload")?;
    if payload.len() < 17 {
        return Ok(Value::Null);
    }
    let end = payload[1..]
        .iter()
        .position(|byte| *byte == 0)
        .map_or(payload.len(), |index| index + 1);
    let name = String::from_utf8_lossy(&payload[1..end]).trim().to_string();
    Ok(Value::String(name))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hid_report_and_endpoint_conversion_match_protocol() {
        let encoded =
            encode(&json!({"command": 0x36, "payload": int32_bytes(0x12345678)})).expect("encode");
        let report = bytes(&encoded).expect("bytes");
        assert_eq!(report.len(), 65);
        assert_eq!(&report[..7], &[0, 0x36, 4, 0x12, 0x34, 0x56, 0x78]);

        let endpoint = endpoint_report(&json!({"report": encoded, "maxPacketSize": 64}))
            .expect("endpoint conversion");
        let endpoint = bytes(&endpoint).expect("bytes");
        assert_eq!(endpoint.len(), 64);
        assert_eq!(endpoint[0], 0x36);
    }

    #[test]
    fn decode_accepts_report_id_and_rejects_short_payload() {
        let report = json!([0, 0x50, 1, 7]);
        let decoded = decode(&json!({"report": report})).expect("decode");
        assert_eq!(decoded["command"], 0x50);
        assert_eq!(decoded["payload"], json!([7]));
        assert!(
            decode(&json!({"report": [0, 0x50, 2, 7]}))
                .unwrap()
                .is_null()
        );
    }

    #[test]
    fn focuser_status_and_move_payload_match_capture() {
        let mut payload = vec![0; 40];
        payload[4..8].copy_from_slice(&int32_bytes(2_500));
        payload[8] = 1;
        payload[10..14].copy_from_slice(&int32_bytes(123_456));
        let status = focuser_status(&json!({"payload": json_bytes(&payload)})).unwrap();
        assert_eq!(status["position"], 123_456);
        assert_eq!(status["moving"], true);
        assert_eq!(status["temperatureC"], 25.0);
        assert_eq!(
            relative_move_payload(&json!({"steps": 50})).unwrap(),
            json!([1, 0, 0, 0, 50])
        );
        assert_eq!(
            relative_move_payload(&json!({"steps": -10})).unwrap(),
            json!([0, 0, 0, 0, 10])
        );
    }

    #[test]
    fn filter_wheel_status_and_slot_name_round_trip() {
        let mut payload = vec![0; 17];
        payload[0] = 1;
        payload[1..8].copy_from_slice(b"H-alpha");
        let name = parse_slot_name(&json!({"payload": json_bytes(&payload)})).unwrap();
        assert_eq!(name, "H-alpha");
        let encoded = slot_name_payload(&json!({"slot": 7, "name": "OIII"})).unwrap();
        let encoded = bytes(&encoded).unwrap();
        assert_eq!(encoded.len(), 17);
        assert_eq!(&encoded[..5], &[7, b'O', b'I', b'I', b'I']);
    }
}
