use serde_json::{Value, json};

fn input_string<'a>(input: &'a Value, key: &str) -> Result<&'a str, String> {
    input
        .get(key)
        .and_then(Value::as_str)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn parse_component(value: &str, original: &str, label: &str) -> Result<f64, String> {
    value
        .trim()
        .parse::<f64>()
        .ok()
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("Invalid {label} response: {original}"))
}

fn wrapped_degrees(value: f64) -> f64 {
    value.rem_euclid(24.0)
}

fn parse_ra_hours(value: &str) -> Result<f64, String> {
    let cleaned = value.trim().trim_end_matches('#');
    let parts = cleaned.split(':').collect::<Vec<_>>();
    if parts.len() < 2 {
        return Err(format!("Invalid RA response: {value}"));
    }
    let hours = parse_component(parts[0], value, "RA")?;
    let minutes = parse_component(parts[1], value, "RA")?;
    let seconds = parts
        .get(2)
        .filter(|part| !part.trim().is_empty())
        .map_or(Ok(0.0), |part| parse_component(part, value, "RA"))?;
    if !(0.0..60.0).contains(&minutes) || !(0.0..60.0).contains(&seconds) {
        return Err(format!("Invalid RA response: {value}"));
    }
    Ok(wrapped_degrees(hours + minutes / 60.0 + seconds / 3600.0))
}

pub fn parse_dms_degrees(input: &Value) -> Result<Value, String> {
    let value = input_string(input, "value")?;
    Ok(Value::from(parse_dms(value)?))
}

fn parse_dms(value: &str) -> Result<f64, String> {
    let cleaned = value
        .trim()
        .trim_end_matches('#')
        .replace(['\u{00b0}', '\u{00ba}', 'd'], "*");
    let sign = if cleaned.starts_with('-') { -1.0 } else { 1.0 };
    let unsigned = cleaned.trim_start_matches(['+', '-']);
    let parts = unsigned.split(['*', ':']).collect::<Vec<_>>();
    if parts.len() < 2 {
        return Err(format!("Invalid degree response: {value}"));
    }
    let degrees = parse_component(parts[0], value, "degree")?;
    let minutes = parse_component(parts[1], value, "degree")?;
    let seconds = parts
        .get(2)
        .filter(|part| !part.trim().is_empty())
        .map_or(Ok(0.0), |part| parse_component(part, value, "degree"))?;
    if !(0.0..60.0).contains(&minutes) || !(0.0..60.0).contains(&seconds) {
        return Err(format!("Invalid degree response: {value}"));
    }
    Ok(sign * (degrees + minutes / 60.0 + seconds / 3600.0))
}

pub fn parse_lx200(input: &Value) -> Result<Value, String> {
    let ra = parse_ra_hours(input_string(input, "raResponse")?)?;
    let dec = parse_dms(input_string(input, "decResponse")?)?;
    Ok(json!({"raHours": ra, "decDeg": dec}))
}

pub fn parse_ioptron(input: &Value) -> Result<Value, String> {
    let response = input_string(input, "response")?;
    if !response.is_ascii() || response.len() != 20 {
        return Err(format!("Invalid iOptron coordinate response: {response}"));
    }
    let dec = response[..9]
        .parse::<i32>()
        .map_err(|_| format!("Invalid iOptron DEC response: {response}"))?;
    let ra = response[9..18]
        .parse::<i64>()
        .map_err(|_| format!("Invalid iOptron RA response: {response}"))?;
    Ok(json!({
        "raHours": wrapped_degrees(ra as f64 / 5_400_000.0),
        "decDeg": f64::from(dec) / 360_000.0
    }))
}

fn round_nonnegative(value: f64) -> i64 {
    (value + 0.5).floor() as i64
}

fn format_ra(ra_hours: f64) -> String {
    let total_seconds = round_nonnegative(wrapped_degrees(ra_hours) * 3600.0).rem_euclid(24 * 3600);
    format!(
        "{:02}:{:02}:{:02}",
        total_seconds / 3600,
        total_seconds % 3600 / 60,
        total_seconds % 60
    )
}

fn format_declination(dec_deg: f64) -> String {
    let sign = if dec_deg < 0.0 { '-' } else { '+' };
    let total_arcseconds = round_nonnegative(dec_deg.abs() * 3600.0);
    format!(
        "{sign}{:02}*{:02}:{:02}",
        total_arcseconds / 3600,
        total_arcseconds % 3600 / 60,
        total_arcseconds % 60
    )
}

pub fn encode_lx200_goto(input: &Value) -> Result<Value, String> {
    let ra_hours = input
        .get("raHours")
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| "Target RA is invalid.".to_string())?;
    let dec_deg = input
        .get("decDeg")
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite() && (-90.0..=90.0).contains(value))
        .ok_or_else(|| "Target Dec is invalid.".to_string())?;
    Ok(json!({
        "ra": format!(":Sr{}#", format_ra(ra_hours)),
        "dec": format!(":Sd{}#", format_declination(dec_deg))
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parses_lx200_common_separators() {
        let coordinates = parse_lx200(&json!({
            "raResponse": "23:59:30#",
            "decResponse": "-12\u{00b0}34:56#"
        }))
        .unwrap();
        assert!((coordinates["raHours"].as_f64().unwrap() - 23.991_666_666_7).abs() < 1e-6);
        assert!((coordinates["decDeg"].as_f64().unwrap() + 12.582_222_222_2).abs() < 1e-6);
    }

    #[test]
    fn encodes_lx200_goto_with_wrapped_ra() {
        assert_eq!(
            encode_lx200_goto(&json!({"raHours": 25.5, "decDeg": -8.25})).unwrap(),
            json!({"ra": ":Sr01:30:00#", "dec": ":Sd-08*15:00#"})
        );
    }

    #[test]
    fn parses_ioptron_fixed_width() {
        assert_eq!(
            parse_ioptron(&json!({"response": "+0324000009720000000"})).unwrap(),
            json!({"raHours": 18.0, "decDeg": 9.0})
        );
    }

    #[test]
    fn rejects_invalid_minutes_and_response_length() {
        assert!(
            parse_lx200(&json!({
                "raResponse": "not-ra",
                "decResponse": "+10*00:00"
            }))
            .is_err()
        );
        assert!(
            parse_lx200(&json!({
                "raResponse": "10:60:00",
                "decResponse": "+10*00:00"
            }))
            .is_err()
        );
        assert!(parse_ioptron(&json!({"response": "short"})).is_err());
    }
}
