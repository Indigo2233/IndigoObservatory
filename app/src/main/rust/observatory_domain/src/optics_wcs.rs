//! Strict undistorted J2000 TAN WCS, using FITS one-based pixel centres.
use jni::{
    JNIEnv,
    objects::{JClass, JDoubleArray},
    sys::jdoubleArray,
};
use serde_json::{Value, json};
use std::panic::{AssertUnwindSafe, catch_unwind};

type Coefficients = [f64; 8];
type Vec3 = [f64; 3];

pub(crate) fn parse(input: &Value) -> Result<Value, String> {
    let header = input.as_object().ok_or("expected FITS header")?;
    let field = |key: &str| header.get(key).and_then(Value::as_str);
    let number = |key: &str| {
        field(key)
            .and_then(|s| s.trim().replace(['D', 'd'], "E").parse::<f64>().ok())
            .filter(|n| n.is_finite())
            .ok_or_else(|| format!("invalid WCS {key}"))
    };

    // ASTAP .ini omits CTYPE but sets PLTSOLVD=T. Never accept an explicit
    // conflicting projection, distortion model or epoch.
    if field("PLTSOLVD") == Some("F")
        || [("CTYPE1", "RA---TAN"), ("CTYPE2", "DEC--TAN")]
            .iter()
            .any(|(key, value)| field(key).map_or(field("PLTSOLVD") != Some("T"), |s| s != *value))
        || header.keys().any(|k| {
            k.starts_with("PV1_")
                || k.starts_with("PV2_")
                || matches!(k.as_str(), "A_ORDER" | "B_ORDER")
        })
        || (header.contains_key("EQUINOX") && (number("EQUINOX")? - 2000.0).abs() >= 0.001)
        || !matches!(field("RADESYS"), None | Some("ICRS" | "FK5"))
        || ["CUNIT1", "CUNIT2"].iter().any(|k| {
            field(k).is_some_and(|s| {
                !matches!(
                    s.to_ascii_lowercase().as_str(),
                    "deg" | "degree" | "degrees"
                )
            })
        })
    {
        return Err("Unsupported WCS projection, distortion or epoch".into());
    }
    let ra = number("CRVAL1")?;
    let dec = number("CRVAL2")?;
    let (a, b, c, d) = (
        number("CD1_1")?,
        number("CD1_2")?,
        number("CD2_1")?,
        number("CD2_2")?,
    );
    let det = a * d - b * c;
    let scale = a.hypot(c).max(b.hypot(d));
    if !(-90.0..=90.0).contains(&dec)
        || !det.is_finite()
        || det.abs() <= 1e-16
        || !scale.is_finite()
    {
        return Err("Invalid WCS declination or singular CD matrix".into());
    }
    let coefficients: Coefficients = [
        ra.to_radians(),
        dec.to_radians(),
        number("CRPIX1")?,
        number("CRPIX2")?,
        a,
        b,
        c,
        d,
    ];
    Ok(json!({"coefficients":coefficients, "mirrored":det>0.0, "scale":scale}))
}

fn direction([ra, dec, px, py, a, b, c, d]: Coefficients, x: f64, y: f64) -> [f64; 2] {
    let (dx, dy) = (x - px, y - py);
    let xi = (a * dx + b * dy).to_radians();
    let eta = (c * dx + d * dy).to_radians();
    let (s, t) = dec.sin_cos();
    let denominator = t - eta * s;
    [
        (ra + xi.atan2(denominator)).to_degrees().rem_euclid(360.0),
        (s + eta * t).atan2(denominator.hypot(xi)).to_degrees(),
    ]
}

fn pixel([ra0, dec0, x, y, a, b, c, d]: Coefficients, ra: f64, dec: f64) -> Option<[f64; 2]> {
    let (s0, c0) = dec0.sin_cos();
    let (s1, c1) = dec.to_radians().sin_cos();
    let (sr, cr) = (ra.to_radians() - ra0).sin_cos();
    let denominator = s0 * s1 + c0 * c1 * cr;
    if denominator <= 1e-12 || !denominator.is_finite() {
        return None;
    }
    let xi = (c1 * sr / denominator).to_degrees();
    let eta = ((c0 * s1 - s0 * c1 * cr) / denominator).to_degrees();
    let det = a * d - b * c;
    let result = [x + (d * xi - b * eta) / det, y + (a * eta - c * xi) / det];
    result.iter().all(|v| v.is_finite()).then_some(result)
}

fn ray([ra, dec]: [f64; 2]) -> Vec3 {
    let (sr, cr) = ra.to_radians().sin_cos();
    let (sd, cd) = dec.to_radians().sin_cos();
    [cd * cr, cd * sr, sd]
}

fn unit(v: Vec3) -> Option<Vec3> {
    let norm = v.iter().map(|x| x * x).sum::<f64>().sqrt();
    (norm.is_finite() && norm > 1e-12).then(|| v.map(|x| x / norm))
}

fn pose(params: Coefficients, x: f64, y: f64) -> Option<[Vec3; 3]> {
    let center = ray(direction(params, x, y));
    // Our FITS writer preserves sensor order. Image-up is decreasing raw Y.
    let top = ray(direction(params, x, y - 1.0));
    let dot = top.iter().zip(center).map(|(a, b)| a * b).sum::<f64>();
    let up = unit(std::array::from_fn(|i| top[i] - center[i] * dot))?;
    let [a, b, c] = up;
    let [d, e, f] = center;
    Some([
        unit([b * f - c * e, c * d - a * f, a * e - b * d])?,
        up,
        center,
    ])
}

pub(super) fn doubles(env: &JNIEnv, values: &[f64]) -> Option<jdoubleArray> {
    let array = env.new_double_array(values.len().try_into().ok()?).ok()?;
    if !values.is_empty() {
        env.set_double_array_region(&array, 0, values).ok()?;
    }
    Some(array.into_raw())
}

// No JSON or per-point header parsing on the image-overlay path.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_projectWcs(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    input: JDoubleArray<'_>,
    operation: i32,
    x: f64,
    y: f64,
) -> jdoubleArray {
    catch_unwind(AssertUnwindSafe(|| {
        let mut params: Coefficients = [0.0; 8];
        if !x.is_finite() || !y.is_finite() || env.get_array_length(&input).ok()? != 8 {
            return None;
        }
        env.get_double_array_region(&input, 0, &mut params).ok()?;
        match operation {
            0 => doubles(&env, &direction(params, x, y)),
            1 => doubles(&env, &pixel(params, x, y)?),
            2 => doubles(&env, pose(params, x, y)?.as_flattened()),
            _ => None,
        }
    }))
    .ok()
    .flatten()
    .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn tan_wrap_parity_off_axis_and_back_face() {
        for a in [-0.01, 0.01] {
            let p = [359.9f64.to_radians(), 0.0, 100.5, 50.5, a, 0.0, 0.0, 0.01];
            let [ra, dec] = direction(p, 80.5, 50.5);
            if a < 0.0 {
                assert!((ra - 0.0999991877).abs() < 1e-8);
            }
            let [x, y] = pixel(p, ra, dec).unwrap();
            assert!((x - 80.5).abs() < 1e-9 && (y - 50.5).abs() < 1e-9);
            assert!(pixel(p, 180.0, 0.0).is_none());
            let [right, up, _] = pose(p, 100.5, 50.5).unwrap();
            assert!(up[2] < -0.999999 && right[1] < -0.999);
        }
    }
}
