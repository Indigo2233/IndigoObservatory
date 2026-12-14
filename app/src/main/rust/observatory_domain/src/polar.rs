use serde_json::{Value, json};
use std::f64::consts::PI;

use crate::astro::{self, RefractionParameters};

#[derive(Clone, Copy, Debug, PartialEq)]
struct Vector {
    x: f64,
    y: f64,
    z: f64,
}

impl Vector {
    fn length(self) -> f64 {
        (self.x * self.x + self.y * self.y + self.z * self.z).sqrt()
    }

    fn unit(self) -> Self {
        let length = self.length();
        if length == 0.0 {
            self
        } else {
            self * (1.0 / length)
        }
    }

    fn cross(self, other: Self) -> Self {
        Self {
            x: self.y * other.z - self.z * other.y,
            y: self.z * other.x - self.x * other.z,
            z: self.x * other.y - self.y * other.x,
        }
    }

    fn dot(self, other: Self) -> f64 {
        self.x * other.x + self.y * other.y + self.z * other.z
    }

    fn topocentric(self) -> (f64, f64) {
        let horizontal = (self.x * self.x + self.y * self.y).sqrt();
        if horizontal == 0.0 && self.z == 0.0 {
            return (0.0, 0.0);
        }
        (
            self.z.atan2(horizontal) * 180.0 / PI,
            normalize_degrees((-self.y).atan2(self.x) * 180.0 / PI),
        )
    }
}

impl std::ops::Add for Vector {
    type Output = Self;

    fn add(self, other: Self) -> Self {
        Self {
            x: self.x + other.x,
            y: self.y + other.y,
            z: self.z + other.z,
        }
    }
}

impl std::ops::Sub for Vector {
    type Output = Self;

    fn sub(self, other: Self) -> Self {
        Self {
            x: self.x - other.x,
            y: self.y - other.y,
            z: self.z - other.z,
        }
    }
}

impl std::ops::Mul<f64> for Vector {
    type Output = Self;

    fn mul(self, scalar: f64) -> Self {
        Self {
            x: self.x * scalar,
            y: self.y * scalar,
            z: self.z * scalar,
        }
    }
}

impl std::ops::Neg for Vector {
    type Output = Self;

    fn neg(self) -> Self {
        Self {
            x: -self.x,
            y: -self.y,
            z: -self.z,
        }
    }
}

fn normalize_degrees(value: f64) -> f64 {
    let result = value % 360.0;
    if result < 0.0 { result + 360.0 } else { result }
}

fn number(input: &Value, key: &str) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn vector(input: &Value, key: &str) -> Result<Vector, String> {
    let value = input
        .get(key)
        .ok_or_else(|| format!("missing {key} vector"))?;
    Ok(Vector {
        x: number(value, "x")?,
        y: number(value, "y")?,
        z: number(value, "z")?,
    })
}

fn vector_json(value: Vector) -> Value {
    json!({"x": value.x, "y": value.y, "z": value.z})
}

fn refraction(input: &Value) -> Result<RefractionParameters, String> {
    let value = input
        .get("refraction")
        .ok_or_else(|| "missing polar-alignment refraction parameters".to_string())?;
    Ok(RefractionParameters {
        pressure_hpa: number(value, "pressureHPa")?,
        temperature_c: number(value, "temperatureC")?,
        relative_humidity: number(value, "relativeHumidity")?,
        wavelength_micron: number(value, "wavelengthMicron")?,
    })
}

fn pole_altitude(
    latitude_deg: f64,
    refraction: RefractionParameters,
    correct_for_refraction: bool,
) -> f64 {
    let geometric = latitude_deg.abs();
    if correct_for_refraction {
        return geometric;
    }
    let refracted = astro::refracted_altitude_for_parameters(geometric, refraction);
    if refracted.is_finite() {
        refracted
    } else {
        geometric
    }
}

fn alignment_result(northern: bool, pole_altitude: f64, altitude: f64, azimuth: f64) -> Value {
    let altitude_error = if northern {
        altitude - pole_altitude
    } else {
        pole_altitude - altitude
    };
    let azimuth_error = if northern {
        astro::normalize_signed_degrees(azimuth)
    } else {
        astro::normalize_signed_degrees(azimuth + 180.0)
    };
    json!({
        "axisAzimuthDeg": azimuth,
        "axisAltitudeDeg": altitude,
        "altitudeErrorDeg": altitude_error,
        "azimuthErrorDeg": azimuth_error,
        "totalErrorDeg": altitude_error.hypot(azimuth_error)
    })
}

pub fn determine_axis(input: &Value) -> Result<Value, String> {
    let first = vector(input, "first")?;
    let second = vector(input, "second")?;
    let third = vector(input, "third")?;
    let latitude_deg = number(input, "latitudeDeg")?;
    let northern = latitude_deg > 0.0;
    let refraction = refraction(input)?;
    let correct_for_refraction = input
        .get("correctForRefraction")
        .and_then(Value::as_bool)
        .ok_or_else(|| "missing correctForRefraction flag".to_string())?;
    let mut axis = (second - first).cross(third - second).unit();
    if (northern && axis.x < 0.0) || (!northern && axis.x > 0.0) {
        axis = -axis;
    }
    let (axis_altitude, axis_azimuth) = axis.topocentric();
    let pole_altitude = pole_altitude(latitude_deg, refraction, correct_for_refraction);
    Ok(json!({
        "axis": vector_json(axis),
        "axisAltitudeDeg": axis_altitude,
        "axisAzimuthDeg": axis_azimuth,
        "poleAltitudeDeg": pole_altitude,
        "northern": northern,
        "initial": alignment_result(northern, pole_altitude, axis_altitude, axis_azimuth)
    }))
}

fn common_alignment_input(
    input: &Value,
) -> Result<(bool, f64, f64, f64, RefractionParameters), String> {
    let latitude_deg = number(input, "latitudeDeg")?;
    Ok((
        latitude_deg > 0.0,
        latitude_deg,
        number(input, "poleAltitudeDeg")?,
        number(input, "axisAltitudeDeg")?,
        refraction(input)?,
    ))
}

pub fn error_for(input: &Value) -> Result<Value, String> {
    let (northern, latitude_deg, _, axis_altitude, refraction) = common_alignment_input(input)?;
    let correct_for_refraction = input
        .get("correctForRefraction")
        .and_then(Value::as_bool)
        .ok_or_else(|| "missing correctForRefraction flag".to_string())?;
    let pole = pole_altitude(latitude_deg, refraction, correct_for_refraction);
    Ok(alignment_result(
        northern,
        pole,
        axis_altitude,
        number(input, "axisAzimuthDeg")?,
    ))
}

pub fn result_for_residual(input: &Value) -> Result<Value, String> {
    let (northern, _, pole, _, _) = common_alignment_input(input)?;
    let azimuth_error = number(input, "azimuthErrorDeg")?;
    let altitude_error = number(input, "altitudeErrorDeg")?;
    let axis_altitude = if northern {
        pole + altitude_error
    } else {
        pole - altitude_error
    };
    let axis_azimuth = if northern {
        azimuth_error
    } else {
        azimuth_error - 180.0
    };
    Ok(json!({
        "axisAzimuthDeg": normalize_degrees(axis_azimuth),
        "axisAltitudeDeg": axis_altitude,
        "altitudeErrorDeg": altitude_error,
        "azimuthErrorDeg": azimuth_error,
        "totalErrorDeg": altitude_error.hypot(azimuth_error)
    }))
}

pub fn correction_field_info(input: &Value) -> Result<Value, String> {
    let azimuth = number(input, "azimuthDeg")?;
    let altitude = number(input, "altitudeDeg")?;
    let distance_to_east = astro::normalize_signed_degrees(azimuth - 90.0).abs();
    let distance_to_west = astro::normalize_signed_degrees(azimuth - 270.0).abs();
    Ok(json!({
        "azimuthDeg": azimuth,
        "altitudeDeg": altitude,
        "distanceToEastWestDeg": distance_to_east.min(distance_to_west)
    }))
}

fn rotate_by_rodrigues(vector: Vector, axis: Vector, degrees: f64) -> Vector {
    let radians = degrees * PI / 180.0;
    vector * radians.cos()
        + axis.cross(vector) * radians.sin()
        + axis * axis.dot(vector) * (1.0 - radians.cos())
}

pub fn rotate_for_residual(input: &Value) -> Result<Value, String> {
    let vector = vector(input, "vector")?;
    let initial_azimuth = number(input, "initialAzimuthErrorDeg")?;
    let initial_altitude = number(input, "initialAltitudeErrorDeg")?;
    let residual_azimuth = number(input, "residualAzimuthErrorDeg")?;
    let residual_altitude = number(input, "residualAltitudeErrorDeg")?;
    let inverse = input
        .get("inverse")
        .and_then(Value::as_bool)
        .unwrap_or(false);
    let zenith = Vector {
        x: 0.0,
        y: 0.0,
        z: 1.0,
    };
    let west = Vector {
        x: 0.0,
        y: 1.0,
        z: 0.0,
    };
    let result = if inverse {
        let meridian = rotate_by_rodrigues(vector, zenith, residual_azimuth);
        let altitude = rotate_by_rodrigues(meridian, west, residual_altitude - initial_altitude);
        rotate_by_rodrigues(altitude, zenith, -initial_azimuth)
    } else {
        let meridian = rotate_by_rodrigues(vector, zenith, initial_azimuth);
        let altitude = rotate_by_rodrigues(meridian, west, initial_altitude - residual_altitude);
        rotate_by_rodrigues(altitude, zenith, -residual_azimuth)
    };
    let (altitude_deg, azimuth_deg) = result.topocentric();
    Ok(json!({
        "vector": vector_json(result),
        "altitudeDeg": altitude_deg,
        "azimuthDeg": azimuth_deg
    }))
}

pub fn declination_spread_arcsec(input: &Value) -> Result<Value, String> {
    let values = input
        .get("declinations")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing declination list".to_string())?;
    if values.len() < 3 {
        return Ok(Value::from(0.0));
    }
    let minimum = values
        .iter()
        .map(|value| {
            value
                .as_f64()
                .ok_or_else(|| "invalid declination".to_string())
        })
        .collect::<Result<Vec<_>, _>>()?
        .into_iter()
        .fold(f64::INFINITY, f64::min);
    let maximum = values
        .iter()
        .filter_map(Value::as_f64)
        .fold(f64::NEG_INFINITY, f64::max);
    Ok(Value::from((maximum - minimum) * 3600.0))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn aligned_axis_reports_zero_error() {
        let axis = Vector {
            x: (40.0_f64 * PI / 180.0).cos(),
            y: 0.0,
            z: (40.0_f64 * PI / 180.0).sin(),
        };
        let field = Vector {
            x: 0.0,
            y: 1.0,
            z: 0.0,
        };
        let result = determine_axis(&json!({
            "first": vector_json(field),
            "second": vector_json(rotate_by_rodrigues(field, axis, 30.0)),
            "third": vector_json(rotate_by_rodrigues(field, axis, 60.0)),
            "latitudeDeg": 40.0,
            "refraction": {
                "pressureHPa": 1013.25,
                "temperatureC": 15.0,
                "relativeHumidity": 0.0,
                "wavelengthMicron": 0.55
            },
            "correctForRefraction": true
        }))
        .unwrap();
        assert!((result["axisAltitudeDeg"].as_f64().unwrap() - 40.0).abs() < 1e-12);
        assert!((result["initial"]["totalErrorDeg"].as_f64().unwrap()).abs() < 1e-12);
    }
}
