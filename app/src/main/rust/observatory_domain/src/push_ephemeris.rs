//! Astrometric ICRF directions for moving push-to targets. Keep the site
//! optional for the chart. A malformed site may never fall back to geocentric.
use astroeph::{Body, Correction, Engine, Place, Time};
use serde_json::{Value, json};
use std::sync::OnceLock;

static ENGINE: OnceLock<Result<Engine, String>> = OnceLock::new();

pub(crate) fn position(input: &Value) -> Result<Value, String> {
    let body = match input["body"].as_str() {
        Some("Moon") => Body::Moon,
        Some("Mercury") => Body::Mercury,
        Some("Venus") => Body::Venus,
        Some("Mars") => Body::Mars,
        Some("Jupiter") => Body::Jupiter,
        Some("Saturn") => Body::Saturn,
        Some("Uranus") => Body::Uranus,
        Some("Neptune") => Body::Neptune,
        Some("Pluto") => Body::Pluto,
        _ => return Err("Unrecognized push-to body".into()),
    };
    let date = |key: &str| {
        input[key]
            .as_u64()
            .and_then(|n| u32::try_from(n).ok())
            .ok_or("Invalid UTC timestamp")
    };
    let year = date("year")?;
    if !(1600..=2599).contains(&year) {
        return Err("Push-to ephemeris covers 1600–2599".into());
    }
    let nanos = date("nano")?;
    if nanos >= 1_000_000_000 {
        return Err("Invalid UTC timestamp".into());
    }
    // Offset zero retains the civil UTC clock, with UT1 before 1961.
    let time = Time::from_local(
        year as i32,
        date("month")?,
        date("day")?,
        date("hour")?,
        date("minute")?,
        f64::from(date("second")?) + f64::from(nanos) * 1.0e-9,
        0.0,
    )
    .map_err(|e| e.to_string())?;
    let eph = ENGINE
        .get_or_init(|| Engine::load_built_in().map_err(|e| e.to_string()))
        .as_ref()
        .map_err(Clone::clone)?;
    // Use light time only. CoordinateTransform applies aberration and
    // precession later. RA/Dec of date here would apply both corrections twice.
    let state = if let Some(site) = input.get("site") {
        let read = |key: &str| {
            site[key]
                .as_f64()
                .filter(|n| n.is_finite())
                .ok_or("Invalid observing site")
        };
        let place = Place::new(
            read("latitudeDeg")?,
            read("longitudeDeg")?,
            read("elevationMeters")?,
        )
        .map_err(|e| e.to_string())?;
        eph.observe_at(body, &place, time, Correction::LightTime)
    } else {
        eph.observe(body, Body::Earth, time, Correction::LightTime)
    }
    .map_err(|e| e.to_string())?;
    let coords = state.ra_dec();
    let (ra, dec) = (coords.right_ascension_deg, coords.declination_deg);
    if !ra.is_finite() || !(-90.0..=90.0).contains(&dec) {
        return Err("Invalid ephemeris result".into());
    }
    Ok(json!({"raDeg":ra,"decDeg":dec}))
}

#[cfg(test)]
mod tests {
    use super::*;
    fn request() -> Value {
        json!({"body":"Moon","year":2026,"month":12,"day":3,"hour":6,"minute":0,
        "second":0,"nano":0,"site":{"latitudeDeg":1.35,"longitudeDeg":103.82,"elevationMeters":15.0}})
    }
    #[test]
    fn moon_near_horizon_matches_jpl_astrometric_positions() {
        let mut input = request();
        for (ra, dec) in [(182.30750, -5.09207), (183.24789, -5.05935)] {
            let state = position(&input).unwrap();
            assert!(
                (state["raDeg"].as_f64().unwrap() - ra).abs() < 1.0 / 60.0,
                "{state}"
            );
            assert!(
                (state["decDeg"].as_f64().unwrap() - dec).abs() < 1.0 / 60.0,
                "{state}"
            );
            input.as_object_mut().unwrap().remove("site");
        }
    }
    #[test]
    fn first_and_last_utc_instants_in_the_embedded_range_are_supported() {
        for (year, month, day, hour, minute, second, nano) in [
            (1600, 1, 1, 0, 0, 0, 0),
            (2599, 12, 31, 23, 59, 59, 999_999_999),
        ] {
            let input = json!({"body":"Pluto","year":year,"month":month,"day":day,"hour":hour,
                "minute":minute,"second":second,"nano":nano});
            let state = position(&input).unwrap();
            assert!((0.0..360.0).contains(&state["raDeg"].as_f64().unwrap()));
        }
    }
    #[test]
    fn invalid_or_out_of_coverage_requests_do_not_synthesize_coordinates() {
        for (key, value) in [
            ("body", json!("Sun")),
            ("site", Value::Null),
            ("year", json!(1599)),
            ("year", json!(2600)),
            ("day", json!(32)),
            ("nano", json!(1_000_000_000)),
        ] {
            let mut input = request();
            input[key] = value;
            assert!(position(&input).is_err(), "{key}");
        }
        let mut input = request();
        input["site"]["latitudeDeg"] = json!(-91.0);
        assert!(position(&input).is_err());
    }
}
