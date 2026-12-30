//! Per-device motion gates. State buffers belong to the caller; no global sensor state.
use crate::astro;
use jni::{
    JNIEnv,
    objects::{JClass, JDoubleArray},
};
use serde_json::{Value, json};
use std::panic::{AssertUnwindSafe, catch_unwind};

const STILL: f64 = 0.0;
const MOVING: f64 = 1.0;
const SETTLING: f64 = 2.0;

// Operations mirror MotionGate.kt. Deadline -1 means that no quiet sample has arrived.
fn gate(state: &mut [f64; 12], op: i32, now: f64, rate: f64, flag: bool) -> i32 {
    let [
        move_on,
        still_below,
        settle,
        min_push,
        noise,
        phase,
        moved,
        due,
        epoch,
        last,
        deadline,
        accum,
    ] = state;
    match op {
        0 => {
            if now < *last {
                return 0;
            }
            let dt = (now - *last) / 1000.0;
            let speed = rate.abs();
            if *last >= 0.0 && (0.001..=1.0).contains(&dt) && speed >= *noise {
                *accum += speed * dt;
                if *accum >= *min_push {
                    *moved = 1.0;
                }
            }
            *last = now;
            let moving = flag || speed >= *move_on || (*moved != 0.0 && speed >= *noise);
            if moving {
                if *phase != MOVING {
                    *epoch += 1.0;
                    *moved = 1.0;
                    *due = 0.0;
                }
                *phase = MOVING;
                *deadline = -1.0;
            } else if speed < *still_below && *phase != STILL {
                if *deadline < 0.0 {
                    *phase = SETTLING;
                    *deadline = now + *settle;
                } else if now >= *deadline {
                    *phase = STILL;
                    *deadline = -1.0;
                    if *moved != 0.0 {
                        *due = 1.0;
                    }
                }
            }
        }
        1 => {
            if *phase == SETTLING && *deadline >= 0.0 && now >= *deadline {
                *phase = STILL;
                *deadline = -1.0;
                if *moved != 0.0 {
                    *due = 1.0;
                }
            }
        }
        2 => {
            *epoch += 1.0;
            *moved = 1.0;
            *due = 0.0;
            *phase = SETTLING;
            *deadline = -1.0;
            *last = -1.0;
            *accum = 0.0;
        }
        3 => {
            if *phase == STILL && *due != 0.0 {
                *due = 0.0;
                return 1;
            }
        }
        4 => {
            if now == *epoch {
                *moved = 0.0;
                *accum = 0.0;
                *due = if flag { 0.0 } else { 1.0 };
            }
        }
        5 => *due = 1.0,
        6 => {
            if *phase == STILL {
                *due = 0.0;
            }
        }
        _ => return -1,
    }
    0
}

// atan2 of the skew part and trace of R1^T R2 is stable near zero and detects roll.
fn rotation_deg(a: &[f64], b: &[f64]) -> f64 {
    let dot = |i: usize, j: usize| (0..3).map(|k| a[3 * i + k] * b[3 * j + k]).sum::<f64>();
    let sin = (dot(2, 1) - dot(1, 2))
        .hypot(dot(0, 2) - dot(2, 0))
        .hypot(dot(1, 0) - dot(0, 1));
    let cos = dot(0, 0) + dot(1, 1) + dot(2, 2) - 1.0;
    sin.atan2(cos).to_degrees()
}

fn sample(s: &mut [f64; 29], now: f64) -> i32 {
    if s[27] < 0.0 {
        s.copy_within(0..9, 9);
        s.copy_within(0..9, 18);
        s[27] = now;
        return 0;
    }
    let dt = now - s[27];
    if dt <= 0.0 {
        return 0;
    }
    let moved = rotation_deg(&s[..9], &s[9..18]) >= 0.02;
    if !moved && dt < 200.0 {
        return 0;
    }
    let delta = rotation_deg(&s[..9], &s[18..27]);
    s[28] = if delta < 0.005 {
        0.0
    } else {
        delta * 1000.0 / dt
    };
    if moved {
        s.copy_within(0..9, 9);
    }
    s.copy_within(0..9, 18);
    s[27] = now;
    if moved { 2 } else { 1 }
}

// The IMU path runs at sensor frequency. Copy into fixed-size stack buffers instead
// of allocating JSON (or native handles) on every sample.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_motionStep(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    op: i32,
    state: JDoubleArray<'_>,
    time: i64,
    rate: f64,
    flag: jni::sys::jboolean,
) -> i32 {
    catch_unwind(AssertUnwindSafe(|| -> jni::errors::Result<i32> {
        if op == 7 {
            let mut data = [0.0; 29];
            env.get_double_array_region(&state, 0, &mut data)?;
            let result = sample(&mut data, time as f64);
            env.set_double_array_region(&state, 0, &data)?;
            Ok(result)
        } else {
            let mut data = [0.0; 12];
            env.get_double_array_region(&state, 0, &mut data)?;
            let result = gate(&mut data, op, time as f64, rate, flag != 0);
            env.set_double_array_region(&state, 0, &data)?;
            Ok(result)
        }
    }))
    .ok()
    .and_then(Result::ok)
    .unwrap_or(-1)
}

fn number(v: &Value) -> Result<f64, String> {
    v.as_f64()
        .filter(|n| n.is_finite())
        .ok_or_else(|| "Invalid motion value".into())
}
fn integer(v: &Value) -> Result<i64, String> {
    v.as_i64().ok_or_else(|| "Invalid elapsed time".into())
}
fn boolean(v: &Value) -> Result<bool, String> {
    v.as_bool().ok_or_else(|| "Missing motion flag".into())
}

type Vector = [f64; 3];

fn vector(v: &Value) -> Result<Vector, String> {
    Ok([number(&v[0])?, number(&v[1])?, number(&v[2])?])
}
fn dot(a: Vector, b: Vector) -> f64 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
fn cross(a: Vector, b: Vector) -> Vector {
    [
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0],
    ]
}
fn add(a: Vector, b: Vector, scale: f64) -> Vector {
    std::array::from_fn(|i| a[i] + b[i] * scale)
}
fn unit(v: Vector) -> Result<Vector, String> {
    let length = dot(v, v).sqrt();
    if !length.is_finite() || length <= 1e-12 {
        return Err("Invalid optical basis".into());
    }
    Ok(v.map(|x| x / length))
}

struct Projection {
    pose: [Vector; 3],
    later: [Vector; 3],
    x: f64,
    y: f64,
    scale: f64,
    parity: f64,
}
impl Projection {
    // Build one stationary terrestrial camera pose per image, shared by all stars.
    fn at(v: &Value, elapsed: i64) -> Result<Self, String> {
        let a = &v["anchor"];
        let site = &v["site"];
        let utc = integer(&a["utc"])?;
        let next = utc
            .checked_add(elapsed)
            .and_then(|n| n.checked_sub(a["elapsed"].as_i64()?))
            .ok_or("Invalid optical epoch")?;
        let static_direction = |axis: Vector| -> Result<Vector, String> {
            let mut horizontal = astro::j2000_to_topocentric(&json!({
                "raDeg":axis[1].atan2(axis[0]).to_degrees().rem_euclid(360.0),
                "decDeg":axis[2].clamp(-1.0,1.0).asin().to_degrees(),
                "epochMillis":utc,"site":site
            }))?;
            horizontal["epochMillis"] = json!(next);
            horizontal["site"] = site.clone();
            let result = astro::topocentric_to_j2000(&horizontal)?;
            let (sr, cr) = number(&result["raDeg"])?.to_radians().sin_cos();
            let (sd, cd) = number(&result["decDeg"])?.to_radians().sin_cos();
            Ok([cr * cd, sr * cd, sd])
        };
        let pose = [
            vector(&a["right"])?,
            vector(&a["up"])?,
            vector(&a["forward"])?,
        ];
        let forward = static_direction(pose[2])?;
        let nearby = static_direction(unit(add(pose[2], pose[1], 0.001))?)?;
        let up = unit(add(nearby, forward, -dot(nearby, forward)))?;
        let scale = number(&a["scale"])?.to_radians();
        if scale <= 0.0 {
            return Err("Invalid optical scale".into());
        }
        Ok(Self {
            pose,
            later: [unit(cross(up, forward))?, up, forward],
            x: number(&a["x"])?,
            y: number(&a["y"])?,
            scale,
            parity: if boolean(&a["mirror"])? { -1.0 } else { 1.0 },
        })
    }
    fn predict(&self, star: Vector) -> Result<(f64, f64), String> {
        let ray = unit(add(
            add(
                self.pose[2],
                self.pose[0],
                (star[0] - self.x) * self.scale * self.parity,
            ),
            self.pose[1],
            -(star[1] - self.y) * self.scale,
        ))?;
        let [x, y, z] = self.later.map(|axis| dot(axis, ray));
        if z <= 0.01 {
            return Err("Star outside the optical field".into());
        }
        Ok((
            self.x + x / z / self.scale * self.parity,
            self.y - y / z / self.scale,
        ))
    }
}

fn stars(value: &Value) -> Result<Vec<Vector>, String> {
    let values = value
        .as_array()
        .filter(|rows| (5..=32).contains(&rows.len()))
        .ok_or("Invalid star count")?;
    values.iter().map(vector).collect()
}

// Shared one-to-one correspondence for bootstrap and the stricter exposure certificate.
fn residual(
    old: &[Vector],
    new: &[Vector],
    projection: Option<&Projection>,
    certify: bool,
) -> Result<Option<f64>, String> {
    let mut used = [false; 32];
    let mut count = 0;
    let mut worst: f64 = 0.0;
    for &star in old {
        let (x, y) = match projection {
            Some(model) => match model.predict(star) {
                Ok(xy) => xy,
                Err(_) if !certify => continue,
                Err(message) => return Err(message),
            },
            None => (star[0], star[1]),
        };
        let closest = new
            .iter()
            .enumerate()
            .filter(|(i, _)| !used[*i])
            .map(|(i, p)| (i, (p[0] - x).hypot(p[1] - y)))
            .min_by(|a, b| a.1.total_cmp(&b.1));
        let Some((i, d)) = closest else { break };
        if d > 60.0 {
            continue;
        }
        used[i] = true;
        count += 1;
        let floor = if certify {
            4.0 * star[2].max(new[i][2]) + 0.5
        } else {
            0.0
        };
        worst = worst.max(d + floor);
    }
    Ok((count >= 5 && count as f64 >= old.len().min(new.len()) as f64 * 0.6).then_some(worst))
}

fn measure_frame(v: &Value) -> Result<Value, String> {
    let old = stars(&v["before"])?;
    let new = stars(&v["after"])?;
    let start = integer(&v["start"])?;
    let end = integer(&v["end"])?;
    let tracking = boolean(&v["tracking"])?;
    let anchored = boolean(&v["anchored"])?;
    let projection = (anchored && !tracking)
        .then(|| Projection::at(v, start.midpoint(end)))
        .transpose()?;
    let Some(distance) = residual(&old, &new, projection.as_ref(), false)? else {
        return Ok(Value::Null);
    };
    let threshold = if anchored {
        0.75
    } else {
        let allowance = match v["knownScale"].as_f64() {
            Some(scale) if !tracking && scale > 0.0 => {
                (end - start) as f64 * 0.0042 / 1000.0 / scale
            }
            _ => 0.0,
        };
        3.0 * new.iter().map(|s| s[2]).fold(0.0, f64::max) + 2.0 + allowance
    };
    let moving = distance > threshold;
    let quiet = if moving {
        0
    } else {
        (integer(&v["quiet"])?.saturating_add(1)).min(3)
    };
    Ok(json!({"residual":distance, "moving":moving, "quiet":quiet, "still":quiet>=3}))
}

fn motion_bound(v: &Value) -> Result<Value, String> {
    let frames = v["frames"]
        .as_array()
        .filter(|frames| frames.len() >= 3)
        .ok_or("Missing optical frames")?;
    let old = stars(&frames[0]["stars"])?;
    let track = boolean(&v["tracking"])?;
    let mut worst: f64 = 0.0;
    let mut max_time = integer(&frames[0]["uncertainty"])?;
    for frame in &frames[1..] {
        let new = stars(&frame["stars"])?;
        max_time = max_time.max(integer(&frame["uncertainty"])?);
        let projection = (!track)
            .then(|| Projection::at(v, integer(&frame["elapsed"])?))
            .transpose()?;
        worst = worst.max(
            residual(&old, &new, projection.as_ref(), true)?
                .ok_or("Auxiliary stars cannot be matched reliably")?,
        );
    }
    let time_error = if track {
        0.0
    } else {
        (integer(&v["anchor"]["uncertainty"])? + max_time) as f64 * 0.0042 / 1000.0
    };
    Ok(json!(worst * number(&v["scale"])? + time_error))
}

fn changed_field(v: &Value) -> Result<Value, String> {
    let elapsed = (integer(&v["end"])? - integer(&v["start"])?) as f64 / 1000.0;
    if elapsed <= 0.0 {
        return Ok(json!(false));
    }
    let drift = if boolean(&v["tracking"])? {
        0.0
    } else if let Some(scale) = v["knownScale"].as_f64().filter(|scale| *scale > 0.0) {
        0.0042 * elapsed / scale
    } else {
        return Ok(json!(false));
    };
    let corridor = number(&v["width"])?.min(number(&v["height"])?) * 0.12 + drift;
    let old = stars(&v["before"])?;
    let new = stars(&v["after"])?;
    let outside = old
        .iter()
        .filter(|p| {
            new.iter()
                .all(|s| (s[0] - p[0]).hypot(s[1] - p[1]) > corridor)
        })
        .count();
    Ok(json!(outside as f64 >= (old.len() as f64 * 0.6).max(4.0)))
}

fn agreement(v: &Value) -> Result<Value, String> {
    let a = &v["a"];
    let b = &v["b"];
    let time = integer(&a["elapsed"])?.abs_diff(integer(&b["elapsed"])?) as f64
        + number(&a["uncertainty"])?
        + number(&b["uncertainty"])?;
    let allowed =
        number(&v["bound"])? + number(&a["error"])? + number(&b["error"])? + time * 0.0042 / 1000.0;
    for (field, error) in [
        ("direction", "Independent auxiliary solves disagree"),
        ("up", "Auxiliary image rotation changed"),
    ] {
        let x = vector(&a[field])?;
        let y = vector(&b[field])?;
        let c = cross(x, y);
        if dot(c, c).sqrt().atan2(dot(x, y)).to_degrees() > allowed {
            return Err(error.into());
        }
    }
    Ok(json!(true))
}

pub(super) fn evaluate(v: &Value) -> Result<Value, String> {
    match v["op"].as_str() {
        Some("autoSolve") => Ok(json!(
            boolean(&v["still"])?
                && boolean(&v["due"])?
                && !boolean(&v["solving"])?
                && !(boolean(&v["verified"])? && boolean(&v["onTarget"])?)
                && integer(&v["nowMs"])?.saturating_sub(integer(&v["lastMs"])?)
                    >= integer(&v["cooldown"])?
        )),
        Some("predict") => Ok(json!(
            Projection::at(v, integer(&v["elapsed"])?)?.predict(vector(&v["star"])?)?
        )),
        Some("frame") => measure_frame(v),
        Some("bound") => motion_bound(v),
        Some("changedField") => changed_field(v),
        Some("agreement") => agreement(v),
        Some("certified") => Ok(json!(number(&v["motion"])? <= number(&v["maximum"])?)),
        _ => Err("Unknown pointing motion operation".into()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn discontinuity_requires_fresh_quiet_sample_and_rejects_late_capture() {
        let mut state = [
            0.12, 0.035, 400.0, 0.02, 0.015, STILL, 0.0, 1.0, 0.0, -1.0, -1.0, 0.0,
        ];
        assert_eq!(gate(&mut state, 3, 0.0, 0.0, false), 1);
        assert_eq!(gate(&mut state, 3, 0.0, 0.0, false), 0);
        gate(&mut state, 2, 1_000.0, 0.0, false);
        gate(&mut state, 1, 2_000.0, 0.0, false);
        assert_eq!(state[5], SETTLING);
        gate(&mut state, 0, 2_000.0, 0.0, false);
        assert_eq!(state[10], 2_400.0);
        gate(&mut state, 0, 1_999.0, 6.0, true);
        gate(&mut state, 1, 2_400.0, 0.0, false);
        gate(&mut state, 4, 0.0, 0.0, true);
        assert_eq!(state[5], STILL);
        assert_eq!(state[8], 1.0);
        assert_eq!(gate(&mut state, 3, 0.0, 0.0, false), 1);
    }

    #[test]
    fn full_pose_detects_a_slow_roll_despite_small_window_steps() {
        let mut s = [0.0; 29];
        s[27] = -1.0;
        for i in 0..=11 {
            let (sin, cos) = (0.002 * i as f64).to_radians().sin_cos();
            s[..9].copy_from_slice(&[cos, sin, 0.0, -sin, cos, 0.0, 0.0, 0.0, 1.0]);
            let result = sample(&mut s, i as f64 * 20.0);
            if i < 10 {
                assert_eq!(result, 0);
            } else if result == 2 {
                return;
            }
        }
        panic!("roll did not invalidate the field");
    }

    #[test]
    fn optical_bounds_include_psf_and_require_unique_matches() {
        let old = [
            [0.0, 0.0, 1.0],
            [100.0, 0.0, 1.0],
            [200.0, 0.0, 1.0],
            [300.0, 0.0, 1.0],
            [400.0, 0.0, 1.0],
        ];
        let mut next = old;
        next[0][0] = 1.0;
        assert_eq!(residual(&old, &next, None, false).unwrap(), Some(1.0));
        assert_eq!(residual(&old, &next, None, true).unwrap(), Some(5.5));
        next[0] = old[1];
        assert_eq!(residual(&old, &next, None, true).unwrap(), None);
    }
}
