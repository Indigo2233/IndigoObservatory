pub(crate) mod phone;

use serde_json::{Value, json};
use std::f64::consts::PI;

const ARCSEC_TO_RAD: f64 = PI / (180.0 * 3600.0);
const JD_J2000: f64 = 2_451_545.0;
const DAYS_PER_JULIAN_CENTURY: f64 = 36_525.0;
const SPEED_OF_LIGHT_AU_PER_DAY: f64 = 173.144_632_684_7;
const EARTH_EQUATORIAL_RADIUS_M: f64 = 6_378_137.0;
const EARTH_FLATTENING: f64 = 1.0 / 298.257_223_563;
const EARTH_ANGULAR_VELOCITY_RAD_PER_S: f64 = 7.292_115e-5;
const METERS_PER_AU: f64 = 1.495_978_707e11;
const MIN_REFRACTED_ALTITUDE_DEG: f64 = 1.0;

#[derive(Clone, Copy, Debug, PartialEq)]
struct Vec3 {
    x: f64,
    y: f64,
    z: f64,
}

impl Vec3 {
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

    fn spherical(longitude_rad: f64, latitude_rad: f64) -> Self {
        let cos_latitude = latitude_rad.cos();
        Self {
            x: cos_latitude * longitude_rad.cos(),
            y: cos_latitude * longitude_rad.sin(),
            z: latitude_rad.sin(),
        }
    }

    fn longitude_rad(self) -> f64 {
        normalize_radians(self.y.atan2(self.x))
    }

    fn latitude_rad(self) -> f64 {
        self.z.atan2((self.x * self.x + self.y * self.y).sqrt())
    }
}

impl std::ops::Add for Vec3 {
    type Output = Self;

    fn add(self, other: Self) -> Self {
        Self {
            x: self.x + other.x,
            y: self.y + other.y,
            z: self.z + other.z,
        }
    }
}

impl std::ops::Sub for Vec3 {
    type Output = Self;

    fn sub(self, other: Self) -> Self {
        Self {
            x: self.x - other.x,
            y: self.y - other.y,
            z: self.z - other.z,
        }
    }
}

impl std::ops::Mul<f64> for Vec3 {
    type Output = Self;

    fn mul(self, scalar: f64) -> Self {
        Self {
            x: self.x * scalar,
            y: self.y * scalar,
            z: self.z * scalar,
        }
    }
}

#[derive(Clone, Copy)]
struct Mat3([[f64; 3]; 3]);

impl Mat3 {
    fn multiply(self, vector: Vec3) -> Vec3 {
        Vec3 {
            x: self.0[0][0] * vector.x + self.0[0][1] * vector.y + self.0[0][2] * vector.z,
            y: self.0[1][0] * vector.x + self.0[1][1] * vector.y + self.0[1][2] * vector.z,
            z: self.0[2][0] * vector.x + self.0[2][1] * vector.y + self.0[2][2] * vector.z,
        }
    }

    fn multiply_matrix(self, other: Self) -> Self {
        let mut result = [[0.0; 3]; 3];
        for (row, output_row) in result.iter_mut().enumerate() {
            for (column, output) in output_row.iter_mut().enumerate() {
                *output = self.0[row][0] * other.0[0][column]
                    + self.0[row][1] * other.0[1][column]
                    + self.0[row][2] * other.0[2][column];
            }
        }
        Self(result)
    }

    fn transpose(self) -> Self {
        Self([
            [self.0[0][0], self.0[1][0], self.0[2][0]],
            [self.0[0][1], self.0[1][1], self.0[2][1]],
            [self.0[0][2], self.0[1][2], self.0[2][2]],
        ])
    }

    fn rotate_x(angle_rad: f64) -> Self {
        let (sin, cos) = angle_rad.sin_cos();
        Self([[1.0, 0.0, 0.0], [0.0, cos, -sin], [0.0, sin, cos]])
    }

    fn rotate_z(angle_rad: f64) -> Self {
        let (sin, cos) = angle_rad.sin_cos();
        Self([[cos, -sin, 0.0], [sin, cos, 0.0], [0.0, 0.0, 1.0]])
    }
}

#[derive(Clone, Copy)]
pub(crate) struct Site {
    pub(crate) latitude_deg: f64,
    pub(crate) longitude_deg: f64,
    pub(crate) elevation_meters: f64,
}

#[derive(Clone, Copy)]
pub(crate) struct RefractionParameters {
    pub(crate) pressure_hpa: f64,
    pub(crate) temperature_c: f64,
    pub(crate) relative_humidity: f64,
    pub(crate) wavelength_micron: f64,
}

impl Default for RefractionParameters {
    fn default() -> Self {
        Self {
            pressure_hpa: 1013.25,
            temperature_c: 15.0,
            relative_humidity: 0.0,
            wavelength_micron: 0.55,
        }
    }
}

#[derive(Clone, Copy)]
struct RefractionConstants {
    a: f64,
    b: f64,
}

fn input_number(input: &Value, key: &str) -> Result<f64, String> {
    input
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn input_i64(input: &Value, key: &str) -> Result<i64, String> {
    input
        .get(key)
        .and_then(Value::as_i64)
        .ok_or_else(|| format!("missing or invalid {key}"))
}

fn site(input: &Value) -> Result<Site, String> {
    let site = input
        .get("site")
        .ok_or_else(|| "missing observer site".to_string())?;
    Ok(Site {
        latitude_deg: input_number(site, "latitudeDeg")?,
        longitude_deg: input_number(site, "longitudeDeg")?,
        elevation_meters: site
            .get("elevationMeters")
            .map(|_| input_number(site, "elevationMeters"))
            .transpose()?
            .unwrap_or(0.0),
    })
}

fn refraction(input: &Value) -> Result<Option<RefractionParameters>, String> {
    let Some(value) = input.get("refraction") else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    Ok(Some(RefractionParameters {
        pressure_hpa: input_number(value, "pressureHPa")?,
        temperature_c: input_number(value, "temperatureC")?,
        relative_humidity: input_number(value, "relativeHumidity")?,
        wavelength_micron: input_number(value, "wavelengthMicron")?,
    }))
}

fn normalize_radians(radians: f64) -> f64 {
    let result = radians % (2.0 * PI);
    if result < 0.0 {
        result + 2.0 * PI
    } else {
        result
    }
}

fn normalize_degrees(degrees: f64) -> f64 {
    let result = degrees % 360.0;
    if result < 0.0 { result + 360.0 } else { result }
}

pub(crate) fn normalize_signed_degrees(degrees: f64) -> f64 {
    let result = normalize_degrees(degrees);
    if result > 180.0 {
        result - 360.0
    } else {
        result
    }
}

fn julian_date_utc(epoch_millis: i64) -> f64 {
    epoch_millis as f64 / 86_400_000.0 + 2_440_587.5
}

fn tai_minus_utc_seconds(julian_date_utc: f64) -> f64 {
    // IERS Bulletin C, Leap_Second_History.dat. Dates are effective at 00:00 UTC.
    // UTC before the 1972 step system is outside the observing model.
    const EFFECTIVE_MJD: [u32; 28] = [
        41317, 41499, 41683, 42048, 42413, 42778, 43144, 43509, 43874, 44239, 44786, 45151, 45516,
        46247, 47161, 47892, 48257, 48804, 49169, 49534, 50083, 50630, 51179, 53736, 54832, 56109,
        57204, 57754,
    ];
    let mjd = julian_date_utc - 2_400_000.5;
    9.0 + EFFECTIVE_MJD
        .partition_point(|&date| mjd >= f64::from(date))
        .max(1) as f64
}

fn julian_date_tt(epoch_millis: i64) -> f64 {
    let jd_utc = julian_date_utc(epoch_millis);
    jd_utc + (tai_minus_utc_seconds(jd_utc) + 32.184) / 86_400.0
}

fn centuries_tt(epoch_millis: i64) -> f64 {
    (julian_date_tt(epoch_millis) - JD_J2000) / DAYS_PER_JULIAN_CENTURY
}

fn earth_rotation_angle(epoch_millis: i64) -> f64 {
    let tu = julian_date_utc(epoch_millis) - JD_J2000;
    let fraction = tu - tu.floor();
    normalize_radians(2.0 * PI * (fraction + 0.779_057_273_264 + 0.002_737_811_911_354_48 * tu))
}

fn mean_obliquity_rad(t: f64) -> f64 {
    let arcsec = 84_381.406
        + t * (-46.836_769
            + t * (-0.000_183_1
                + t * (0.002_003_40 + t * (-0.000_000_576 + t * -0.000_000_043_4))));
    arcsec * ARCSEC_TO_RAD
}

fn moon_ascending_node_rad(t: f64) -> f64 {
    normalize_radians(
        (125.044_52 + t * (-1_934.136_261 + t * (0.002_070_8 + t / 450_000.0))) * PI / 180.0,
    )
}

fn greenwich_mean_sidereal_time(epoch_millis: i64) -> f64 {
    let t = centuries_tt(epoch_millis);
    let polynomial_arcsec = 0.014_506
        + t * (4_612.156_534
            + t * (1.391_581_7
                + t * (-0.000_000_44 + t * (-0.000_029_956 + t * -0.000_000_036_8))));
    normalize_radians(earth_rotation_angle(epoch_millis) + polynomial_arcsec * ARCSEC_TO_RAD)
}

fn nutation(t: f64) -> (f64, f64) {
    const ARGUMENTS: [i32; 245] = [
        0, 0, 0, 0, 1, -2, 0, 0, 2, 2, 0, 0, 0, 2, 2, 0, 0, 0, 0, 2, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0,
        -2, 1, 0, 2, 2, 0, 0, 0, 2, 1, 0, 0, 1, 2, 2, -2, -1, 0, 2, 2, -2, 0, 1, 0, 0, -2, 0, 0, 2,
        1, 0, 0, -1, 2, 2, 2, 0, 0, 0, 0, 0, 0, 1, 0, 1, 2, 0, -1, 2, 2, 0, 0, -1, 0, 1, 0, 0, 1,
        2, 1, -2, 0, 2, 0, 0, 0, 0, -2, 2, 1, 2, 0, 0, 2, 2, 0, 0, 2, 2, 2, 0, 0, 2, 0, 0, -2, 0,
        1, 2, 2, 0, 0, 0, 2, 0, -2, 0, 0, 2, 0, 0, 0, -1, 2, 1, 0, 2, 0, 0, 0, 2, 0, -1, 0, 1, -2,
        2, 0, 2, 2, 0, 1, 0, 0, 1, -2, 0, 1, 0, 1, 0, -1, 0, 0, 1, 0, 0, 2, -2, 0, 2, 0, -1, 2, 1,
        2, 0, 1, 2, 2, 0, 1, 0, 2, 2, -2, 1, 1, 0, 0, 0, -1, 0, 2, 2, 2, 0, 0, 2, 1, 2, 0, 1, 0, 0,
        -2, 0, 2, 2, 2, -2, 0, 1, 2, 1, 2, 0, -2, 0, 1, 2, 0, 0, 0, 1, 0, -1, 1, 0, 0, -2, -1, 0,
        2, 1, -2, 0, 0, 0, 1, 0, 0, 2, 2, 1,
    ];
    const COEFFICIENTS: [f64; 196] = [
        -171_996.0, -174.2, 92_025.0, 8.9, -13_187.0, -1.6, 5_736.0, -3.1, -2_274.0, -0.2, 977.0,
        -0.5, 2_062.0, 0.2, -895.0, 0.5, 1_426.0, -3.4, 54.0, -0.1, 712.0, 0.1, -7.0, 0.0, -517.0,
        1.2, 224.0, -0.6, -386.0, -0.4, 200.0, 0.0, -301.0, 0.0, 129.0, -0.1, 217.0, -0.5, -95.0,
        0.3, -158.0, 0.0, 0.0, 0.0, 129.0, 0.1, -70.0, 0.0, 123.0, 0.0, -53.0, 0.0, 63.0, 0.0, 0.0,
        0.0, 63.0, 0.1, -33.0, 0.0, -59.0, 0.0, 26.0, 0.0, -58.0, -0.1, 32.0, 0.0, -51.0, 0.0,
        27.0, 0.0, 48.0, 0.0, 0.0, 0.0, 46.0, 0.0, -24.0, 0.0, -38.0, 0.0, 16.0, 0.0, -31.0, 0.0,
        13.0, 0.0, 29.0, 0.0, 0.0, 0.0, 29.0, 0.0, -12.0, 0.0, 26.0, 0.0, 0.0, 0.0, -22.0, 0.0,
        0.0, 0.0, 21.0, 0.0, -10.0, 0.0, 17.0, -0.1, 0.0, 0.0, 16.0, 0.0, -8.0, 0.0, -16.0, 0.1,
        7.0, 0.0, -15.0, 0.0, 9.0, 0.0, -13.0, 0.0, 7.0, 0.0, -12.0, 0.0, 6.0, 0.0, 11.0, 0.0, 0.0,
        0.0, -10.0, 0.0, 5.0, 0.0, -8.0, 0.0, 3.0, 0.0, 7.0, 0.0, -3.0, 0.0, -7.0, 0.0, 0.0, 0.0,
        -7.0, 0.0, 3.0, 0.0, -7.0, 0.0, 3.0, 0.0, 6.0, 0.0, 0.0, 0.0, 6.0, 0.0, -3.0, 0.0, 6.0,
        0.0, -3.0, 0.0, -6.0, 0.0, 3.0, 0.0, -6.0, 0.0, 3.0, 0.0, 5.0, 0.0, 0.0, 0.0, -5.0, 0.0,
        3.0, 0.0, -5.0, 0.0, 3.0, 0.0, -5.0, 0.0, 3.0, 0.0,
    ];
    let to_rad = PI / 180.0;
    let d = (297.850_36 + t * (445_267.111_480 + t * (-0.001_914_2 + t / 189_474.0))) * to_rad;
    let m = (357.527_72 + t * (35_999.050_340 + t * (-0.000_160_3 - t / 300_000.0))) * to_rad;
    let m_prime = (134.962_98 + t * (477_198.867_398 + t * (0.008_697_2 + t / 56_250.0))) * to_rad;
    let f = (93.271_91 + t * (483_202.017_538 + t * (-0.003_682_5 + t / 327_270.0))) * to_rad;
    let omega = moon_ascending_node_rad(t);
    let mut delta_psi = 0.0;
    let mut delta_epsilon = 0.0;
    for term in 0..49 {
        let a = term * 5;
        let argument = f64::from(ARGUMENTS[a]) * d
            + f64::from(ARGUMENTS[a + 1]) * m
            + f64::from(ARGUMENTS[a + 2]) * m_prime
            + f64::from(ARGUMENTS[a + 3]) * f
            + f64::from(ARGUMENTS[a + 4]) * omega;
        let c = term * 4;
        delta_psi += (COEFFICIENTS[c] + COEFFICIENTS[c + 1] * t) * argument.sin();
        delta_epsilon += (COEFFICIENTS[c + 2] + COEFFICIENTS[c + 3] * t) * argument.cos();
    }
    let scale = 1e-4 * ARCSEC_TO_RAD;
    (delta_psi * scale, delta_epsilon * scale)
}

fn fukushima_williams_matrix(gamma: f64, phi: f64, psi: f64, epsilon: f64) -> Mat3 {
    Mat3::rotate_x(epsilon)
        .multiply_matrix(Mat3::rotate_z(psi))
        .multiply_matrix(Mat3::rotate_x(-phi))
        .multiply_matrix(Mat3::rotate_z(-gamma))
}

fn bias_precession_nutation_matrix(t: f64) -> Mat3 {
    let gamma_bar = (-0.052_928
        + t * (10.556_378
            + t * (0.493_204_4
                + t * (-0.000_312_38 + t * (-0.000_002_788 + t * 0.000_000_026_0)))))
        * ARCSEC_TO_RAD;
    let phi_bar = (84_381.412_819
        + t * (-46.811_016
            + t * (0.051_126_8
                + t * (0.000_532_89 + t * (-0.000_000_440 + t * -0.000_000_017_6)))))
        * ARCSEC_TO_RAD;
    let psi_bar = (-0.041_775
        + t * (5_038.481_484
            + t * (1.558_417_5
                + t * (-0.000_185_22 + t * (-0.000_026_452 + t * -0.000_000_014_8)))))
        * ARCSEC_TO_RAD;
    let (delta_psi, delta_epsilon) = nutation(t);
    fukushima_williams_matrix(
        gamma_bar,
        phi_bar,
        psi_bar + delta_psi,
        mean_obliquity_rad(t) + delta_epsilon,
    )
}

fn equation_of_the_equinoxes(t: f64, delta_psi: f64) -> f64 {
    let omega = moon_ascending_node_rad(t);
    delta_psi * mean_obliquity_rad(t).cos()
        + 0.002_640_96 * ARCSEC_TO_RAD * omega.sin()
        + 0.000_063_52 * ARCSEC_TO_RAD * (2.0 * omega).sin()
}

fn compute_refraction_constants(parameters: RefractionParameters) -> RefractionConstants {
    let optical = parameters.wavelength_micron <= 100.0;
    let t = parameters.temperature_c.clamp(-150.0, 200.0);
    let p = parameters.pressure_hpa.clamp(0.0, 10_000.0);
    let r = parameters.relative_humidity.clamp(0.0, 1.0);
    let w = parameters.wavelength_micron.clamp(0.1, 1.0e6);
    let water_vapour_pressure = if p > 0.0 {
        let saturation = 10.0_f64.powf((0.785_9 + 0.034_77 * t) / (1.0 + 0.004_12 * t))
            * (1.0 + p * (4.5e-6 + 6.0e-10 * t * t));
        r * saturation / (1.0 - (1.0 - r) * saturation / p)
    } else {
        0.0
    };
    let tk = t + 273.15;
    let gamma = if optical {
        let wlsq = w * w;
        ((77.534_84e-6 + (4.391_08e-7 + 3.666e-9 / wlsq) / wlsq) * p
            - 11.268_4e-6 * water_vapour_pressure)
            / tk
    } else {
        (77.689_0e-6 * p - (6.393_8e-6 - 0.375_463 / tk) * water_vapour_pressure) / tk
    };
    let mut beta = 4.447_4e-6 * tk;
    if !optical {
        beta -= 0.007_4 * water_vapour_pressure * beta;
    }
    RefractionConstants {
        a: gamma * (1.0 - beta),
        b: -gamma * (beta - gamma / 2.0),
    }
}

fn refraction_at_observed_altitude_deg(
    observed_altitude_deg: f64,
    constants: RefractionConstants,
) -> f64 {
    if observed_altitude_deg < MIN_REFRACTED_ALTITUDE_DEG {
        return 0.0;
    }
    let tan_z = ((90.0 - observed_altitude_deg) * PI / 180.0).tan();
    (constants.a * tan_z + constants.b * tan_z * tan_z * tan_z) * 180.0 / PI
}

fn refracted_altitude_deg(true_altitude_deg: f64, constants: RefractionConstants) -> f64 {
    if true_altitude_deg < MIN_REFRACTED_ALTITUDE_DEG {
        return true_altitude_deg;
    }
    let mut observed = true_altitude_deg;
    for _ in 0..6 {
        let next = true_altitude_deg + refraction_at_observed_altitude_deg(observed, constants);
        if (next - observed).abs() < 1.0e-10 {
            return next;
        }
        observed = next;
    }
    observed
}

pub(crate) fn refracted_altitude_for_parameters(
    true_altitude_deg: f64,
    parameters: RefractionParameters,
) -> f64 {
    refracted_altitude_deg(true_altitude_deg, compute_refraction_constants(parameters))
}

fn true_altitude_deg(observed_altitude_deg: f64, constants: RefractionConstants) -> f64 {
    observed_altitude_deg - refraction_at_observed_altitude_deg(observed_altitude_deg, constants)
}

#[derive(Clone, Copy)]
pub(crate) struct ReductionContext {
    matrix: Mat3,
    local_apparent_sidereal_time: f64,
    velocity_over_c: Vec3,
}

pub(crate) fn reduction_context(epoch_millis: i64, site: Site) -> ReductionContext {
    let t = centuries_tt(epoch_millis);
    let (delta_psi, delta_epsilon) = nutation(t);
    let matrix = bias_precession_nutation_matrix(t);
    let gast = normalize_radians(
        greenwich_mean_sidereal_time(epoch_millis) + equation_of_the_equinoxes(t, delta_psi),
    );
    let last = normalize_radians(gast + site.longitude_deg * PI / 180.0);
    let obliquity = mean_obliquity_rad(t) + delta_epsilon;
    let velocity =
        annual_velocity_au_per_day(t, obliquity) + diurnal_velocity_au_per_day(site, last);
    ReductionContext {
        matrix,
        local_apparent_sidereal_time: last,
        velocity_over_c: velocity * (1.0 / SPEED_OF_LIGHT_AU_PER_DAY),
    }
}

fn annual_velocity_au_per_day(t: f64, obliquity_rad: f64) -> Vec3 {
    let mean_longitude = 280.466_46 + t * (36_000.769_83 + t * 0.000_303_2);
    let mean_anomaly = (357.529_11 + t * (35_999.050_29 - t * 0.000_153_7)) * PI / 180.0;
    let equation_of_center = (1.914_602 - t * (0.004_817 + t * 0.000_014)) * mean_anomaly.sin()
        + (0.019_993 - t * 0.000_101) * (2.0 * mean_anomaly).sin()
        + 0.000_289 * (3.0 * mean_anomaly).sin();
    let true_longitude = (mean_longitude + equation_of_center) * PI / 180.0;
    let perihelion_longitude = (102.937_35 + t * (1.719_46 + t * 0.000_46)) * PI / 180.0;
    let eccentricity = 0.016_708_634 - t * (0.000_042_037 + t * 0.000_000_126_7);
    let speed = 0.017_202_098 / (1.0 - eccentricity * eccentricity).sqrt();
    let ecliptic_x = speed * (true_longitude.sin() - eccentricity * perihelion_longitude.sin());
    let ecliptic_y = -speed * (true_longitude.cos() - eccentricity * perihelion_longitude.cos());
    Vec3 {
        x: ecliptic_x,
        y: ecliptic_y * obliquity_rad.cos(),
        z: ecliptic_y * obliquity_rad.sin(),
    }
}

fn diurnal_velocity_au_per_day(site: Site, local_sidereal_time: f64) -> Vec3 {
    let latitude = site.latitude_deg * PI / 180.0;
    let eccentricity_squared = EARTH_FLATTENING * (2.0 - EARTH_FLATTENING);
    let prime_vertical = EARTH_EQUATORIAL_RADIUS_M
        / (1.0 - eccentricity_squared * latitude.sin() * latitude.sin()).sqrt();
    let axial_distance = (prime_vertical + site.elevation_meters) * latitude.cos();
    let speed_au_per_day =
        EARTH_ANGULAR_VELOCITY_RAD_PER_S * axial_distance * 86_400.0 / METERS_PER_AU;
    Vec3 {
        x: -speed_au_per_day * local_sidereal_time.sin(),
        y: speed_au_per_day * local_sidereal_time.cos(),
        z: 0.0,
    }
}

fn coordinates(input: &Value) -> Result<(f64, f64), String> {
    Ok((
        input_number(input, "raDeg")?,
        input_number(input, "decDeg")?,
    ))
}

pub(crate) fn observed_position(
    ra_deg: f64,
    dec_deg: f64,
    site: Site,
    refraction_parameters: Option<RefractionParameters>,
    context: ReductionContext,
) -> (f64, f64) {
    let apparent = context
        .matrix
        .multiply(Vec3::spherical(ra_deg * PI / 180.0, dec_deg * PI / 180.0));
    let aberrated = (apparent + context.velocity_over_c).unit();
    let hour_angle = context.local_apparent_sidereal_time - aberrated.longitude_rad();
    let latitude = site.latitude_deg * PI / 180.0;
    let declination = aberrated.latitude_rad();
    let sin_altitude =
        declination.sin() * latitude.sin() + declination.cos() * latitude.cos() * hour_angle.cos();
    let altitude = sin_altitude.clamp(-1.0, 1.0).asin();
    let azimuth = (-hour_angle.sin() * declination.cos()).atan2(
        declination.sin() * latitude.cos() - declination.cos() * latitude.sin() * hour_angle.cos(),
    );
    let altitude_deg = altitude * 180.0 / PI;
    let altitude_deg = refraction_parameters.map_or(altitude_deg, |parameters| {
        refracted_altitude_deg(altitude_deg, compute_refraction_constants(parameters))
    });
    (altitude_deg, normalize_degrees(azimuth * 180.0 / PI))
}

pub fn j2000_to_topocentric(input: &Value) -> Result<Value, String> {
    let (ra_deg, dec_deg) = coordinates(input)?;
    let epoch_millis = input_i64(input, "epochMillis")?;
    let position_site = site(input)?;
    let parameters = refraction(input)?;
    let (altitude_deg, azimuth_deg) = observed_position(
        ra_deg,
        dec_deg,
        position_site,
        parameters,
        reduction_context(epoch_millis, position_site),
    );
    Ok(json!({"altitudeDeg": altitude_deg, "azimuthDeg": azimuth_deg}))
}

pub fn project_field(input: &Value) -> Result<Value, String> {
    let epoch_millis = input_i64(input, "epochMillis")?;
    let position_site = site(input)?;
    let context = reduction_context(epoch_millis, position_site);
    let coordinates = input
        .get("coordinates")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing field coordinates".to_string())?
        .iter()
        .map(|coordinate| {
            let ra_deg = input_number(coordinate, "raDeg")?;
            let dec_deg = input_number(coordinate, "decDeg")?;
            let (altitude_deg, azimuth_deg) =
                observed_position(ra_deg, dec_deg, position_site, None, context);
            Ok(json!({
                "altitudeDeg": altitude_deg,
                "azimuthDeg": azimuth_deg
            }))
        })
        .collect::<Result<Vec<_>, String>>()?;
    Ok(Value::Array(coordinates))
}

fn horizontal_icrs(
    altitude_deg: f64,
    azimuth_deg: f64,
    position_site: Site,
    context: ReductionContext,
) -> Vec3 {
    let altitude = altitude_deg * PI / 180.0;
    let azimuth = azimuth_deg * PI / 180.0;
    let latitude = position_site.latitude_deg * PI / 180.0;
    let sin_declination =
        altitude.sin() * latitude.sin() + altitude.cos() * latitude.cos() * azimuth.cos();
    let declination = sin_declination.clamp(-1.0, 1.0).asin();
    let hour_angle = (-azimuth.sin() * altitude.cos())
        .atan2(altitude.sin() * latitude.cos() - altitude.cos() * latitude.sin() * azimuth.cos());
    let right_ascension = context.local_apparent_sidereal_time - hour_angle;
    let aberrated = Vec3::spherical(right_ascension, declination);
    let apparent = (aberrated - context.velocity_over_c).unit();
    context.matrix.transpose().multiply(apparent)
}

pub fn topocentric_to_j2000(input: &Value) -> Result<Value, String> {
    let altitude_deg = input_number(input, "altitudeDeg")?;
    let azimuth_deg = input_number(input, "azimuthDeg")?;
    let epoch_millis = input_i64(input, "epochMillis")?;
    let position_site = site(input)?;
    let parameters = refraction(input)?;
    let context = reduction_context(epoch_millis, position_site);
    let altitude_deg = parameters.map_or(altitude_deg, |parameters| {
        true_altitude_deg(altitude_deg, compute_refraction_constants(parameters))
    });
    let icrs = horizontal_icrs(altitude_deg, azimuth_deg, position_site, context);
    Ok(json!({
        "raDeg": normalize_degrees(icrs.longitude_rad() * 180.0 / PI),
        "decDeg": icrs.latitude_rad() * 180.0 / PI
    }))
}

pub fn horizontal_to_equatorial(input: &Value) -> Result<Value, String> {
    let altitude = input_number(input, "altitudeDeg")? * PI / 180.0;
    let azimuth = input_number(input, "azimuthDeg")? * PI / 180.0;
    let latitude = input_number(input, "latitudeDeg")? * PI / 180.0;
    let sin_declination =
        altitude.sin() * latitude.sin() + altitude.cos() * latitude.cos() * azimuth.cos();
    let declination = sin_declination.clamp(-1.0, 1.0).asin();
    let hour_angle = (-azimuth.sin() * altitude.cos())
        .atan2(altitude.sin() * latitude.cos() - altitude.cos() * latitude.sin() * azimuth.cos());
    Ok(json!({
        "hourAngleRad": hour_angle,
        "declinationRad": declination
    }))
}

fn rotate_epoch(input: &Value, transpose: bool) -> Result<Value, String> {
    let (ra_deg, dec_deg) = coordinates(input)?;
    let epoch_millis = input_i64(input, "epochMillis")?;
    let matrix = bias_precession_nutation_matrix(centuries_tt(epoch_millis));
    let matrix = if transpose {
        matrix.transpose()
    } else {
        matrix
    };
    let rotated = matrix.multiply(Vec3::spherical(ra_deg * PI / 180.0, dec_deg * PI / 180.0));
    Ok(json!({
        "raDeg": normalize_degrees(rotated.longitude_rad() * 180.0 / PI),
        "decDeg": rotated.latitude_rad() * 180.0 / PI
    }))
}

pub fn j2000_to_jnow(input: &Value) -> Result<Value, String> {
    rotate_epoch(input, false)
}

pub fn jnow_to_j2000(input: &Value) -> Result<Value, String> {
    rotate_epoch(input, true)
}

pub fn greenwich_sidereal(input: &Value) -> Result<Value, String> {
    let epoch_millis = input_i64(input, "epochMillis")?;
    let t = centuries_tt(epoch_millis);
    let (delta_psi, _) = nutation(t);
    let apparent = normalize_radians(
        greenwich_mean_sidereal_time(epoch_millis) + equation_of_the_equinoxes(t, delta_psi),
    );
    Ok(json!({
        "meanRad": greenwich_mean_sidereal_time(epoch_millis),
        "apparentRad": apparent
    }))
}

fn parameters(input: &Value) -> Result<RefractionParameters, String> {
    let value = input
        .get("parameters")
        .ok_or_else(|| "missing refraction parameters".to_string())?;
    Ok(RefractionParameters {
        pressure_hpa: input_number(value, "pressureHPa")?,
        temperature_c: input_number(value, "temperatureC")?,
        relative_humidity: input_number(value, "relativeHumidity")?,
        wavelength_micron: input_number(value, "wavelengthMicron")?,
    })
}

pub fn refraction_constants(input: &Value) -> Result<Value, String> {
    let constants = compute_refraction_constants(parameters(input)?);
    Ok(json!({"a": constants.a, "b": constants.b}))
}

fn constant_parameters(input: &Value) -> Result<RefractionConstants, String> {
    let constants = input
        .get("constants")
        .ok_or_else(|| "missing refraction constants".to_string())?;
    Ok(RefractionConstants {
        a: input_number(constants, "a")?,
        b: input_number(constants, "b")?,
    })
}

pub fn refraction_at_observed_altitude(input: &Value) -> Result<Value, String> {
    Ok(Value::from(refraction_at_observed_altitude_deg(
        input_number(input, "observedAltitudeDeg")?,
        constant_parameters(input)?,
    )))
}

pub fn refracted_altitude(input: &Value) -> Result<Value, String> {
    let true_altitude = input_number(input, "trueAltitudeDeg")?;
    let constants = compute_refraction_constants(parameters(input)?);
    Ok(Value::from(refracted_altitude_deg(
        true_altitude,
        constants,
    )))
}

pub fn refracted_altitude_from_constants(input: &Value) -> Result<Value, String> {
    Ok(Value::from(refracted_altitude_deg(
        input_number(input, "trueAltitudeDeg")?,
        constant_parameters(input)?,
    )))
}

pub fn true_altitude(input: &Value) -> Result<Value, String> {
    let observed_altitude = input_number(input, "observedAltitudeDeg")?;
    let constants = compute_refraction_constants(parameters(input)?);
    Ok(Value::from(true_altitude_deg(observed_altitude, constants)))
}

pub fn true_altitude_from_constants(input: &Value) -> Result<Value, String> {
    Ok(Value::from(true_altitude_deg(
        input_number(input, "observedAltitudeDeg")?,
        constant_parameters(input)?,
    )))
}

#[cfg(test)]
mod tests {
    use super::*;
    const J2000_MILLIS: i64 = 946_684_800_000;

    #[test]
    fn iers_atomic_offsets_change_at_utc_midnight() {
        for (mjd, value) in [
            (41317.0, 10.0),
            (47161.0, 24.0),
            (51179.0, 32.0),
            (57204.0, 36.0),
            (57754.0, 37.0),
            (60700.0, 37.0),
        ] {
            assert_eq!(tai_minus_utc_seconds(2_400_000.5 + mjd), value);
        }
        assert_eq!(tai_minus_utc_seconds(2_457_754.5 - 1.0 / 86_400.0), 36.0);
    }

    fn site_value() -> Value {
        json!({"latitudeDeg": 40.0, "longitudeDeg": 0.0, "elevationMeters": 250.0})
    }

    fn refraction_value() -> Value {
        json!({
            "pressureHPa": 1005.0,
            "temperatureC": 7.0,
            "relativeHumidity": 0.8,
            "wavelengthMicron": 0.55
        })
    }

    #[test]
    fn sidereal_time_and_refraction_match_erfa() {
        let sidereal = greenwich_sidereal(&json!({"epochMillis": J2000_MILLIS})).unwrap();
        assert!((sidereal["meanRad"].as_f64().unwrap() * 180.0 / PI - 99.967_798_748).abs() < 1e-6);
        assert!(
            (sidereal["apparentRad"].as_f64().unwrap() * 180.0 / PI - 99.964_248_757).abs() < 1e-5
        );
        let constants = refraction_constants(&json!({
            "parameters": {
                "pressureHPa": 1005.0,
                "temperatureC": 7.0,
                "relativeHumidity": 0.8,
                "wavelengthMicron": 0.574
            }
        }))
        .unwrap();
        assert!((constants["a"].as_f64().unwrap() / ARCSEC_TO_RAD - 58.243_3).abs() < 1e-3);
        assert!((constants["b"].as_f64().unwrap() / ARCSEC_TO_RAD + 0.064_41).abs() < 1e-5);
    }

    #[test]
    fn observed_place_matches_erfa_fixture() {
        let result = j2000_to_topocentric(&json!({
            "raDeg": 186.417_909_440,
            "decDeg": 27.753_756_453,
            "epochMillis": J2000_MILLIS,
            "site": site_value(),
            "refraction": refraction_value()
        }))
        .unwrap();
        assert!((result["altitudeDeg"].as_f64().unwrap() - 20.0).abs() < 1.0 / 3600.0);
        let azimuth_on_sky =
            normalize_signed_degrees(result["azimuthDeg"].as_f64().unwrap() - 70.0)
                * (20.0_f64 * PI / 180.0).cos();
        assert!(azimuth_on_sky.abs() < 1.0 / 3600.0);
    }
}
