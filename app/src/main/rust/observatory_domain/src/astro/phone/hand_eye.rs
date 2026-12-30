//! Hand-eye calibration in true ENU. The last exposure is held out of both
//! the AX=XB fit and the mean session rotation, including the excitation test.
use super::*;
use std::array::from_fn;

type Matrix = [[f64; 4]; 4];

#[derive(Clone, Copy)]
struct Quaternion([f64; 4]);

impl Quaternion {
    fn normalized(mut q: [f64; 4]) -> Result<Self, String> {
        let norm = q.iter().map(|x| x * x).sum::<f64>().sqrt().copysign(q[0]);
        if norm.abs() <= 1e-12 || !norm.is_finite() {
            return Err("Invalid rotation".into());
        }
        for x in &mut q {
            *x /= norm;
        }
        Ok(Self(q))
    }

    fn from_pose(Mat3(m): Mat3) -> Result<Self, String> {
        let trace = m[0][0] + m[1][1] + m[2][2];
        if trace > 0.0 {
            let s = (1.0 + trace).sqrt() * 2.0;
            return Self::normalized([
                s / 4.0,
                (m[2][1] - m[1][2]) / s,
                (m[0][2] - m[2][0]) / s,
                (m[1][0] - m[0][1]) / s,
            ]);
        }
        let mut i = 0;
        for n in 1..3 {
            if m[n][n] > m[i][i] {
                i = n;
            }
        }
        let j = (i + 1) % 3;
        let k = (i + 2) % 3;
        let s = (1.0 + m[i][i] - m[j][j] - m[k][k]).sqrt() * 2.0;
        let mut q = [0.0; 4];
        q[0] = (m[k][j] - m[j][k]) / s;
        q[i + 1] = s / 4.0;
        q[j + 1] = (m[j][i] + m[i][j]) / s;
        q[k + 1] = (m[k][i] + m[i][k]) / s;
        Self::normalized(q)
    }

    fn pose(self) -> Mat3 {
        let [w, x, y, z] = self.0;
        Mat3([
            [
                1.0 - 2.0 * (y * y + z * z),
                2.0 * (x * y - w * z),
                2.0 * (x * z + w * y),
            ],
            [
                2.0 * (x * y + w * z),
                1.0 - 2.0 * (x * x + z * z),
                2.0 * (y * z - w * x),
            ],
            [
                2.0 * (x * z - w * y),
                2.0 * (y * z + w * x),
                1.0 - 2.0 * (x * x + y * y),
            ],
        ])
    }

    fn vector(self) -> Vec3 {
        let [_, x, y, z] = self.0;
        Vec3 { x, y, z }
    }

    fn angle(self) -> f64 {
        2.0 * self.vector().length().atan2(self.0[0].abs()).to_degrees()
    }

    // Matrix of left vs. right quaternion multiplication.
    fn product(self, left: bool) -> Matrix {
        let [w, x, y, z] = self.0;
        let sign = if left { 1.0 } else { -1.0 };
        [
            [w, -x, -y, -z],
            [x, w, -sign * z, sign * y],
            [y, sign * z, w, -sign * x],
            [z, -sign * y, sign * x, w],
        ]
    }
}

fn add_outer(sum: &mut Matrix, q: [f64; 4]) {
    for (r, row) in sum.iter_mut().enumerate() {
        for (c, value) in row.iter_mut().enumerate() {
            *value += q[r] * q[c];
        }
    }
}

// Symmetric 4x4 Jacobi decomposition. Keep the spectral gap as evidence of
// how well the pair rotations constrain the recovered installation.
fn eigen(mut a: Matrix, smallest: bool) -> Result<(Quaternion, f64), String> {
    let mut v: Matrix = from_fn(|i| from_fn(|j| if i == j { 1.0 } else { 0.0 }));
    for _ in 0..100 {
        let (mut p, mut q) = (0, 1);
        for i in 0..4 {
            for j in i + 1..4 {
                if a[i][j].abs() > a[p][q].abs() {
                    (p, q) = (i, j);
                }
            }
        }
        let (pp, pq, qq) = (a[p][p], a[p][q], a[q][q]);
        if pq.abs() < 1e-13 {
            let mut indices = [0, 1, 2, 3];
            indices.sort_by(|&i, &j| a[i][i].total_cmp(&a[j][j]));
            let [first, second, _, last] = indices;
            let col = if smallest { first } else { last };
            return Ok((
                Quaternion::normalized(from_fn(|r| v[r][col]))?,
                a[second][second] - a[first][first],
            ));
        }
        let (s, c) = (0.5 * (2.0 * pq).atan2(qq - pp)).sin_cos();
        for k in [0, 1, 2, 3] {
            if k == p || k == q {
                continue;
            }
            let (kp, kq) = (a[k][p], a[k][q]);
            a[k][p] = c * kp - s * kq;
            a[p][k] = a[k][p];
            a[k][q] = s * kp + c * kq;
            a[q][k] = a[k][q];
        }
        a[p][p] = c * c * pp - 2.0 * s * c * pq + s * s * qq;
        a[q][q] = s * s * pp + 2.0 * s * c * pq + c * c * qq;
        a[p][q] = 0.0;
        a[q][p] = 0.0;
        for row in &mut v {
            let (vp, vq) = (row[p], row[q]);
            row[p] = c * vp - s * vq;
            row[q] = s * vp + c * vq;
        }
    }
    Err("Hand-eye eigensolver did not converge".into())
}

fn relative(a: Mat3, b: Mat3) -> Result<Quaternion, String> {
    Quaternion::from_pose(a.transpose().multiply_matrix(b))
}

pub(crate) fn convert(input: &Value) -> Result<Value, String> {
    let inverse = input["inverse"].as_bool().ok_or("Missing pose frame")?;
    Ok(json!(
        convert_frame(input, read_site(input)?, inverse)?
            .transpose()
            .0
    ))
}

pub(crate) fn fit(input: &Value) -> Result<Value, String> {
    let site = read_site(input)?;
    let tolerance = scalar(&input["tolerance"], 0.001..=5.0)?;
    let minimum = scalar(&input["rotation"], 1.0..=60.0)?;
    let separation = scalar(&input["separation"], 10.0..=90.0)?
        .to_radians()
        .sin();
    let samples = input["samples"]
        .as_array()
        .filter(|s| (4..=33).contains(&s.len()))
        .ok_or("Insufficient exposures")?;
    let mut noise = 0.0_f64;
    let mut poses = Vec::with_capacity(samples.len());
    for data in samples {
        noise = noise.max(scalar(&data["noise"], 0.0..=tolerance)?);
        poses.push((pose(&data["sensor"])?, local_optical(data, site)?));
    }
    let (validation, training) = poses.split_last().ok_or("Missing verification")?;
    let mut normal = [[0.0; 4]; 4];
    let mut axes = Vec::new();
    for (i, &(sensor, sky)) in training.iter().enumerate() {
        if relative(sensor, validation.0)?.angle() < minimum {
            return Err("Move to a new orientation for independent verification".into());
        }
        for &(other_sensor, other_sky) in &training[i + 1..] {
            let b = relative(sensor, other_sensor)?;
            let c = relative(sky, other_sky)?;
            // Near half turns the sign of a pair is ambiguous.
            if !(minimum..=170.0).contains(&b.angle()) || !(minimum..=170.0).contains(&c.angle()) {
                continue;
            }
            if (b.angle() - c.angle()).abs() > 2.0 * tolerance {
                return Err("Sensor and optical rotations disagree".into());
            }
            axes.push(b.vector().unit());
            for (left, right) in b.product(true).into_iter().zip(c.product(false)) {
                add_outer(&mut normal, from_fn(|i| left[i] - right[i]));
            }
        }
    }
    if !axes.iter().enumerate().any(|(i, &a)| {
        axes[i + 1..]
            .iter()
            .any(|&b| cross(a, b).length() >= separation)
    }) {
        return Err("Rotate about two different axes; a single sweep cannot identify the mirror installation".into());
    }
    let (solution, gap) = eigen(normal, true)?;
    if gap <= 1e-4 {
        return Err("Rotations do not sufficiently constrain the installation".into());
    }
    let x = solution.pose();
    let mut average = [[0.0; 4]; 4];
    for &(sensor, sky) in training {
        let world = sky.multiply_matrix(sensor.multiply_matrix(x).transpose());
        add_outer(&mut average, Quaternion::from_pose(world)?.0);
    }
    let world = eigen(average, false)?.0.pose();
    let residual = |&(sensor, sky): &(Mat3, Mat3)| -> Result<f64, String> {
        Ok(relative(world.multiply_matrix(sensor).multiply_matrix(x), sky)?.angle())
    };
    let mut max = 0.0_f64;
    let mut total = 0.0;
    for sample in training {
        let delta = residual(sample)?;
        max = max.max(delta);
        total += delta * delta;
    }
    if max > tolerance {
        return Err("Training roll or attitude residual exceeds tolerance".into());
    }
    let check = residual(validation)?;
    if check > tolerance {
        return Err("Independent image roll or attitude verification failed".into());
    }
    let allowance = noise * (1.0 + 2.0 * (axes.len() as f64 / gap).sqrt());
    Ok(
        json!({"rotation":x.transpose().0,"maximum":max,"rms":(total/training.len() as f64).sqrt(),
        "verification":check,"uncertainty":allowance+check.max(max)}),
    )
}

// Sensor callbacks run at IMU frequency. Use fixed-size primitive buffers, not JSON.
use jni::{
    JNIEnv,
    objects::{JClass, JDoubleArray},
};

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_imuPose(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JDoubleArray<'_>,
) -> bool {
    let mut a = [0.0; 6];
    if env.get_double_array_region(&data, 0, &mut a).is_err() {
        return false;
    }
    let f = Vec3 {
        x: a[0],
        y: a[1],
        z: a[2],
    }
    .unit();
    let raw = Vec3 {
        x: a[3],
        y: a[4],
        z: a[5],
    };
    let up = (raw - f * dot(raw, f)).unit();
    let right = cross(up, f);
    if !(0.99999..=1.00001).contains(&right.length()) {
        return false;
    }
    env.set_double_array_region(
        &data,
        0,
        &[right.x, right.y, right.z, up.x, up.y, up.z, f.x, f.y, f.z],
    )
    .is_ok()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_poseDistanceDeg(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JDoubleArray<'_>,
) -> f64 {
    let mut a = [0.0; 18];
    if env.get_double_array_region(&data, 0, &mut a).is_err() {
        return f64::NAN;
    }
    let frame = |i: usize| Mat3(from_fn(|r| from_fn(|c| a[i + 3 * c + r])));
    relative(frame(0), frame(9)).map_or(f64::NAN, Quaternion::angle)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn quaternion_roundtrip_and_small_rotation_precision() {
        for q in [
            [0.0, 1.0, 0.0, 0.0],
            [0.25, 0.4, -0.6, 0.5],
            [0.9, 0.0, 0.1, 0.0],
            [0.3, -0.2, 0.1, 0.93],
        ] {
            let pose = Quaternion::normalized(q).unwrap().pose();
            let recovered = Quaternion::from_pose(pose).unwrap().pose();
            assert!(relative(pose, recovered).unwrap().angle() < 1e-10);
        }
    }
}
