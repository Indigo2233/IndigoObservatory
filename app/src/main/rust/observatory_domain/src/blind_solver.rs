use serde_json::{Value, json};
use std::collections::{HashMap, HashSet};
use std::f64::consts::PI;
use std::sync::{Arc, Mutex, OnceLock};

use crate::widefield;

const ANCHOR_MAGNITUDE: f64 = 4.5;
const DETECTED_LIMIT: usize = 18;
const TRIANGLE_TOLERANCE_RAD: f64 = PI / 180.0 * 0.35;
const VERIFY_TOLERANCE_RAD: f64 = PI / 180.0 * 0.45;
const MAXIMUM_RESIDUAL_DEG: f64 = 0.30;
const MINIMUM_MATCHES: usize = 5;
const MAXIMUM_VERIFICATIONS_PER_SCALE: usize = 2_800;
const CLUSTER_SEPARATION_RAD: f64 = PI / 180.0 * 5.0;
const AMBIGUITY_SEPARATION_RAD: f64 = PI / 180.0 * 8.0;
const AMBIGUITY_SCORE_RATIO: f64 = 1.22;

#[derive(Clone, Copy, Debug)]
struct SkyVec {
    x: f64,
    y: f64,
    z: f64,
}

impl SkyVec {
    fn from_ra_dec(ra_deg: f64, dec_deg: f64) -> Self {
        let ra = ra_deg * PI / 180.0;
        let dec = dec_deg * PI / 180.0;
        Self {
            x: dec.cos() * ra.cos(),
            y: dec.cos() * ra.sin(),
            z: dec.sin(),
        }
    }

    fn sub(self, other: Self) -> Self {
        Self {
            x: self.x - other.x,
            y: self.y - other.y,
            z: self.z - other.z,
        }
    }

    fn mul(self, scalar: f64) -> Self {
        Self {
            x: self.x * scalar,
            y: self.y * scalar,
            z: self.z * scalar,
        }
    }

    fn dot(self, other: Self) -> f64 {
        self.x * other.x + self.y * other.y + self.z * other.z
    }

    fn cross(self, other: Self) -> Self {
        Self {
            x: self.y * other.z - self.z * other.y,
            y: self.z * other.x - self.x * other.z,
            z: self.x * other.y - self.y * other.x,
        }
    }

    fn length(self) -> f64 {
        self.dot(self).sqrt()
    }

    fn unit(self) -> Self {
        let length = self.length();
        if length <= 1e-12 {
            self
        } else {
            self.mul(1.0 / length)
        }
    }

    fn unit_or_none(self) -> Option<Self> {
        let length = self.length();
        (length > 1e-8).then(|| self.mul(1.0 / length))
    }

    fn ra_rad(self) -> f64 {
        self.y.atan2(self.x)
    }

    fn ra_deg(self) -> f64 {
        normalize_degrees(self.ra_rad().to_degrees())
    }

    fn dec_deg(self) -> f64 {
        self.z.atan2(self.x.hypot(self.y)).to_degrees()
    }
}

#[derive(Clone, Copy)]
struct SkyMat {
    x: SkyVec,
    y: SkyVec,
    z: SkyVec,
}

impl SkyMat {
    fn multiply(self, vector: SkyVec) -> SkyVec {
        SkyVec {
            x: self.x.dot(vector),
            y: self.y.dot(vector),
            z: self.z.dot(vector),
        }
    }
}

#[derive(Clone, Copy)]
struct CatalogStar {
    vector: SkyVec,
    magnitude: f64,
}

#[derive(Clone, Copy, Debug, Eq, Hash, PartialEq)]
enum Bucket {
    A,
    B,
    C,
}

impl Bucket {
    fn of_diagonal(diagonal_deg: f64) -> Self {
        if diagonal_deg >= 70.0 {
            Self::A
        } else if diagonal_deg >= 45.0 {
            Self::B
        } else {
            Self::C
        }
    }

    fn parameters(self) -> (f64, usize, &'static str) {
        match self {
            Self::A => (50.0, 12, "WF_A"),
            Self::B => (32.0, 10, "WF_B"),
            Self::C => (22.0, 8, "WF_C"),
        }
    }
}

struct TriangleIndex {
    rows_by_key: HashMap<u64, Vec<usize>>,
    vertices: Vec<[usize; 3]>,
}

impl TriangleIndex {
    fn build(stars: &[CatalogStar], bucket: Bucket) -> Self {
        let (max_side_deg, neighbour_count, _) = bucket.parameters();
        let max_side = max_side_deg * PI / 180.0;
        let anchors = stars
            .iter()
            .enumerate()
            .filter_map(|(index, star)| (star.magnitude <= ANCHOR_MAGNITUDE).then_some(index))
            .collect::<Vec<_>>();
        let mut rows = Vec::new();
        for anchor in anchors.iter().copied() {
            let mut neighbours = anchors
                .iter()
                .copied()
                .filter(|candidate| *candidate != anchor)
                .collect::<Vec<_>>();
            neighbours.sort_by(|a, b| {
                angular_distance(stars[anchor].vector, stars[*a].vector)
                    .total_cmp(&angular_distance(stars[anchor].vector, stars[*b].vector))
            });
            neighbours.truncate(neighbour_count);
            for i in 0..neighbours.len().saturating_sub(1) {
                for j in i + 1..neighbours.len() {
                    let b = neighbours[i];
                    let c = neighbours[j];
                    let mut sides = [
                        angular_distance(stars[anchor].vector, stars[b].vector),
                        angular_distance(stars[anchor].vector, stars[c].vector),
                        angular_distance(stars[b].vector, stars[c].vector),
                    ];
                    sides.sort_by(f64::total_cmp);
                    if sides[2] > max_side {
                        continue;
                    }
                    let key = triangle_key_from_sides(sides);
                    rows.push((key, [anchor, b, c]));
                }
            }
        }
        rows.sort_by_key(|row| row.0);
        let mut rows_by_key: HashMap<u64, Vec<usize>> = HashMap::new();
        let mut vertices = Vec::with_capacity(rows.len());
        for (row_index, (key, row)) in rows.into_iter().enumerate() {
            rows_by_key.entry(key).or_default().push(row_index);
            vertices.push(row);
        }
        Self {
            rows_by_key,
            vertices,
        }
    }

    fn append_candidates(&self, key: TriangleKey, rows: &mut Vec<usize>) {
        rows.clear();
        for da in -1..=1 {
            for db in -1..=1 {
                for dc in -1..=1 {
                    let a = key.a as i32 + da;
                    let b = key.b as i32 + db;
                    let c = key.c as i32 + dc;
                    if a < 0 || b < 0 || c < 0 {
                        continue;
                    }
                    let wanted = pack_key(a as u32, b as u32, c as u32);
                    if let Some(indices) = self.rows_by_key.get(&wanted) {
                        rows.extend(indices);
                    }
                }
            }
        }
    }
}

struct Catalog {
    stars: Vec<CatalogStar>,
    spatial: HashMap<(i32, i32), Vec<usize>>,
    anchor_count: usize,
    indexes: Mutex<Vec<(Bucket, Arc<TriangleIndex>)>>,
}

impl Catalog {
    fn new(stars: Vec<CatalogStar>) -> Self {
        let mut spatial: HashMap<(i32, i32), Vec<usize>> = HashMap::new();
        for (index, star) in stars.iter().enumerate() {
            let cell = (
                star.vector.ra_deg().floor() as i32,
                star.vector.dec_deg().floor() as i32,
            );
            spatial.entry(cell).or_default().push(index);
        }
        let anchor_count = stars
            .iter()
            .filter(|star| star.magnitude <= ANCHOR_MAGNITUDE)
            .count();
        Self {
            stars,
            spatial,
            anchor_count,
            indexes: Mutex::new(Vec::new()),
        }
    }

    fn index(self: &Arc<Self>, bucket: Bucket) -> Arc<TriangleIndex> {
        let mut indexes = self.indexes.lock().unwrap();
        if let Some(position) = indexes.iter().position(|(cached, _)| *cached == bucket) {
            let cached = indexes.remove(position);
            let index = cached.1.clone();
            indexes.push(cached);
            return index;
        }
        let index = Arc::new(TriangleIndex::build(&self.stars, bucket));
        if indexes.len() >= 2 {
            indexes.remove(0);
        }
        indexes.push((bucket, index.clone()));
        index
    }

    fn append_nearby(&self, center: SkyVec, radius_deg: f64, stars: &mut Vec<usize>) {
        stars.clear();
        let dec = center.dec_deg();
        let dec_min = (dec - radius_deg).max(-90.0).floor() as i32;
        let dec_max = (dec + radius_deg).min(90.0).floor() as i32;
        let cos_dec = (dec * PI / 180.0).cos().abs().max(0.01);
        let ra_span = (radius_deg / cos_dec).min(180.0).ceil() as i32;
        let ra_center = center.ra_deg().floor() as i32;
        for dec_bin in dec_min..=dec_max {
            for offset in -ra_span..=ra_span {
                let ra_bin = (ra_center + offset).rem_euclid(360);
                if let Some(indices) = self.spatial.get(&(ra_bin, dec_bin)) {
                    stars.extend(indices);
                }
            }
        }
    }
}

type CatalogCache = Mutex<Option<(String, Arc<Catalog>)>>;
static RUNTIME_CATALOG: OnceLock<CatalogCache> = OnceLock::new();
static CANCELLED_SEARCHES: OnceLock<Mutex<HashSet<u64>>> = OnceLock::new();

fn cancellation_token(input: &Value) -> Option<u64> {
    input.get("cancelToken").and_then(Value::as_u64)
}

fn search_cancelled(token: Option<u64>) -> bool {
    token.is_some_and(|token| {
        CANCELLED_SEARCHES
            .get_or_init(|| Mutex::new(HashSet::new()))
            .lock()
            .unwrap()
            .contains(&token)
    })
}

pub fn cancel_search(input: &Value) -> Result<Value, String> {
    let token =
        cancellation_token(input).ok_or_else(|| "missing cancellation token".to_string())?;
    CANCELLED_SEARCHES
        .get_or_init(|| Mutex::new(HashSet::new()))
        .lock()
        .unwrap()
        .insert(token);
    Ok(Value::Bool(true))
}

pub fn clear_search_cancellation(input: &Value) -> Result<Value, String> {
    let token =
        cancellation_token(input).ok_or_else(|| "missing cancellation token".to_string())?;
    CANCELLED_SEARCHES
        .get_or_init(|| Mutex::new(HashSet::new()))
        .lock()
        .unwrap()
        .remove(&token);
    Ok(Value::Bool(true))
}

fn normalize_degrees(value: f64) -> f64 {
    let result = value % 360.0;
    if result < 0.0 { result + 360.0 } else { result }
}

fn angular_distance(a: SkyVec, b: SkyVec) -> f64 {
    a.dot(b).clamp(-1.0, 1.0).acos()
}

fn pack_key(a: u32, b: u32, c: u32) -> u64 {
    (u64::from(a) << 20) | (u64::from(b) << 10) | u64::from(c)
}

fn triangle_key_from_sides(sides: [f64; 3]) -> u64 {
    pack_key(
        (sides[0].to_degrees() / 0.35) as u32,
        (sides[1].to_degrees() / 0.35) as u32,
        (sides[2].to_degrees() / 0.35) as u32,
    )
}

#[derive(Clone, Copy)]
struct TriangleKey {
    a: u32,
    b: u32,
    c: u32,
}

impl TriangleKey {
    fn of(points: [SkyVec; 3]) -> Self {
        let sides = side_lengths(points);
        Self {
            a: (sides[0].to_degrees() / 0.35) as u32,
            b: (sides[1].to_degrees() / 0.35) as u32,
            c: (sides[2].to_degrees() / 0.35) as u32,
        }
    }
}

fn side_lengths(points: [SkyVec; 3]) -> [f64; 3] {
    let mut sides = [
        angular_distance(points[0], points[1]),
        angular_distance(points[0], points[2]),
        angular_distance(points[1], points[2]),
    ];
    sides.sort_by(f64::total_cmp);
    sides
}

fn same_triangle(source: [SkyVec; 3], target: [SkyVec; 3]) -> bool {
    let source = side_lengths(source);
    let target = side_lengths(target);
    source
        .iter()
        .zip(target)
        .all(|(a, b)| (*a - b).abs() <= TRIANGLE_TOLERANCE_RAD)
}

fn basis(a: SkyVec, b: SkyVec) -> Option<SkyMat> {
    let x = a.unit();
    let temp = b.sub(x.mul(b.dot(x)));
    let y = temp.unit_or_none()?;
    Some(SkyMat {
        x,
        y,
        z: x.cross(y).unit(),
    })
}

fn rotation_from_pairs(source: [SkyVec; 3], target_a: SkyVec, target_b: SkyVec) -> Option<SkyMat> {
    let s = basis(source[0], source[1])?;
    let t = basis(target_a, target_b)?;
    let row = |a: f64, b: f64, c: f64| SkyVec {
        x: a * s.x.x + b * s.y.x + c * s.z.x,
        y: a * s.x.y + b * s.y.y + c * s.z.y,
        z: a * s.x.z + b * s.y.z + c * s.z.z,
    };
    Some(SkyMat {
        x: row(t.x.x, t.y.x, t.z.x),
        y: row(t.x.y, t.y.y, t.z.y),
        z: row(t.x.z, t.y.z, t.z.z),
    })
}

#[derive(Clone)]
struct ImagePoint {
    vector: SkyVec,
    base_tangent_radius: f64,
}

#[derive(Clone)]
struct Candidate {
    center_ra: f64,
    center_dec: f64,
    center: SkyVec,
    rotation_deg: f64,
    matches: usize,
    residual_deg: f64,
    score: f64,
    fov_scale: f64,
}

#[derive(Clone, Copy)]
struct MatchEdge {
    image_index: usize,
    catalog_index: usize,
    alignment: f64,
}

struct VerifyScratch {
    nearby: Vec<usize>,
    edges: Vec<MatchEdge>,
    accepted: Vec<MatchEdge>,
    used_image: Vec<bool>,
    used_catalog: HashSet<usize>,
}

impl VerifyScratch {
    fn for_image_count(image_count: usize) -> Self {
        Self {
            nearby: Vec::new(),
            edges: Vec::new(),
            accepted: Vec::new(),
            used_image: vec![false; image_count],
            used_catalog: HashSet::with_capacity(image_count),
        }
    }
}

#[derive(Clone)]
struct Prior {
    center: SkyVec,
    center_uncertainty_deg: f64,
    rotation_deg: Option<f64>,
    rotation_uncertainty_deg: f64,
}

#[derive(Clone)]
struct SearchConstraints {
    prior: Option<Prior>,
    radius_deg: f64,
    use_rotation: bool,
}

impl SearchConstraints {
    fn accepts(&self, candidate: &Candidate) -> bool {
        let Some(prior) = &self.prior else {
            return true;
        };
        if angular_distance(candidate.center, prior.center) > self.radius_deg * PI / 180.0 {
            return false;
        }
        if self.use_rotation
            && let Some(expected) = prior.rotation_deg
        {
            let delta = shortest_rotation_delta_deg(candidate.rotation_deg, expected);
            if delta > prior.rotation_uncertainty_deg {
                return false;
            }
        }
        true
    }
}

fn shortest_rotation_delta_deg(a: f64, b: f64) -> f64 {
    let delta = ((a - b) % 360.0 + 540.0) % 360.0 - 180.0;
    delta.abs()
}

fn scaled_fov_deg(fov_deg: f64, scale: f64) -> f64 {
    2.0 * ((fov_deg * PI / 360.0).tan() * scale).atan().to_degrees()
}

fn diagonal_fov_deg(width: f64, height: f64) -> f64 {
    2.0 * ((width * PI / 360.0)
        .tan()
        .hypot((height * PI / 360.0).tan()))
    .atan()
    .to_degrees()
}

fn image_point(
    star: &widefield::Star,
    width: usize,
    height: usize,
    fov_width: f64,
    fov_height: f64,
    scale: f64,
) -> ImagePoint {
    let x = (1.0 - (f64::from(star.x) + 0.5) / width as f64 * 2.0) * (fov_width * PI / 360.0).tan();
    let y =
        (1.0 - (f64::from(star.y) + 0.5) / height as f64 * 2.0) * (fov_height * PI / 360.0).tan();
    ImagePoint {
        vector: SkyVec {
            x: x * scale,
            y: y * scale,
            z: 1.0,
        }
        .unit(),
        base_tangent_radius: x.hypot(y),
    }
}

fn median(values: &mut [f64]) -> Option<f64> {
    if values.is_empty() {
        return None;
    }
    values.sort_by(f64::total_cmp);
    let middle = values.len() / 2;
    if values.len().is_multiple_of(2) {
        Some((values[middle - 1] + values[middle]) / 2.0)
    } else {
        Some(values[middle])
    }
}

fn verify(
    rotation: SkyMat,
    image: &[ImagePoint],
    catalog: &Catalog,
    image_scale: f64,
    scratch: &mut VerifyScratch,
) -> Option<Candidate> {
    let minimum_dot = VERIFY_TOLERANCE_RAD.cos();
    scratch.edges.clear();
    for (image_index, point) in image.iter().enumerate() {
        let sky = rotation.multiply(point.vector);
        catalog.append_nearby(sky, VERIFY_TOLERANCE_RAD.to_degrees(), &mut scratch.nearby);
        for &star_index in &scratch.nearby {
            let alignment = sky.dot(catalog.stars[star_index].vector);
            if alignment >= minimum_dot {
                scratch.edges.push(MatchEdge {
                    image_index,
                    catalog_index: star_index,
                    alignment,
                });
            }
        }
    }
    scratch
        .edges
        .sort_by(|a, b| b.alignment.total_cmp(&a.alignment));
    scratch.used_image.fill(false);
    scratch.used_catalog.clear();
    scratch.accepted.clear();
    for edge in &scratch.edges {
        if scratch.used_image[edge.image_index]
            || scratch.used_catalog.contains(&edge.catalog_index)
        {
            continue;
        }
        scratch.used_image[edge.image_index] = true;
        scratch.used_catalog.insert(edge.catalog_index);
        scratch.accepted.push(*edge);
    }
    if scratch.accepted.is_empty() {
        return None;
    }
    let matches = scratch.accepted.len();
    let square = scratch
        .accepted
        .iter()
        .map(|edge| {
            let distance = edge.alignment.clamp(-1.0, 1.0).acos();
            distance * distance
        })
        .sum::<f64>();
    let center = rotation.multiply(SkyVec {
        x: 0.0,
        y: 0.0,
        z: 1.0,
    });
    let y_axis = rotation.multiply(SkyVec {
        x: 0.0,
        y: 1.0,
        z: 0.0,
    });
    let center_ra = center.ra_rad();
    let east = SkyVec {
        x: -center_ra.sin(),
        y: center_ra.cos(),
        z: 0.0,
    };
    let center_dec = center.dec_deg() * PI / 180.0;
    let north = SkyVec {
        x: -center_ra.cos() * center_dec.sin(),
        y: -center_ra.sin() * center_dec.sin(),
        z: center_dec.cos(),
    };
    let rotation_deg = y_axis.dot(east).atan2(y_axis.dot(north)).to_degrees();
    let mut fitted_scales = scratch
        .accepted
        .iter()
        .filter_map(|edge| {
            let tangent_radius = image[edge.image_index].base_tangent_radius;
            if tangent_radius <= 1e-7 {
                return None;
            }
            let sky_radius = angular_distance(center, catalog.stars[edge.catalog_index].vector);
            let scale = sky_radius.tan() / tangent_radius;
            (scale.is_finite() && (0.65..=1.45).contains(&scale)).then_some(scale)
        })
        .collect::<Vec<_>>();
    let fitted_scale = median(&mut fitted_scales).unwrap_or(image_scale);
    Some(Candidate {
        center_ra: center.ra_deg(),
        center_dec: center.dec_deg(),
        center,
        rotation_deg,
        matches,
        residual_deg: (square / matches as f64).sqrt().to_degrees(),
        score: 0.0,
        fov_scale: fitted_scale,
    })
}

fn decode_catalog(input: &Value) -> Result<Vec<CatalogStar>, String> {
    input
        .get("stars")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing catalog stars".to_string())?
        .iter()
        .map(|star| {
            let ra = star
                .get("raDeg")
                .and_then(Value::as_f64)
                .ok_or_else(|| "invalid catalog right ascension".to_string())?;
            let dec = star
                .get("decDeg")
                .and_then(Value::as_f64)
                .ok_or_else(|| "invalid catalog declination".to_string())?;
            let magnitude = star
                .get("magnitude")
                .and_then(Value::as_f64)
                .ok_or_else(|| "invalid catalog magnitude".to_string())?;
            Ok(CatalogStar {
                vector: SkyVec::from_ra_dec(ra, dec),
                magnitude,
            })
        })
        .collect()
}

pub fn prepare_catalog(input: &Value) -> Result<Value, String> {
    let fingerprint = input
        .get("fingerprint")
        .and_then(Value::as_str)
        .filter(|value| !value.is_empty())
        .ok_or_else(|| "missing catalog fingerprint".to_string())?;
    let cache = RUNTIME_CATALOG.get_or_init(|| Mutex::new(None));
    if cache
        .lock()
        .unwrap()
        .as_ref()
        .is_some_and(|(cached, _)| cached == fingerprint)
    {
        return Ok(Value::Bool(true));
    }
    let catalog = Arc::new(Catalog::new(decode_catalog(input)?));
    *cache.lock().unwrap() = Some((fingerprint.to_string(), catalog));
    Ok(Value::Bool(true))
}

fn runtime_catalog(fingerprint: &str) -> Result<Arc<Catalog>, String> {
    RUNTIME_CATALOG
        .get_or_init(|| Mutex::new(None))
        .lock()
        .unwrap()
        .as_ref()
        .filter(|(cached, _)| cached == fingerprint)
        .map(|(_, catalog)| catalog.clone())
        .ok_or_else(|| "wide-field catalog is not prepared".to_string())
}

fn detected_stars(input: &Value) -> Result<Vec<widefield::Star>, String> {
    input
        .get("stars")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing detected stars".to_string())?
        .iter()
        .map(|star| {
            Ok(widefield::matching_star(
                star.get("x")
                    .and_then(Value::as_f64)
                    .ok_or_else(|| "invalid detected star x".to_string())? as f32,
                star.get("y")
                    .and_then(Value::as_f64)
                    .ok_or_else(|| "invalid detected star y".to_string())? as f32,
                star.get("snr")
                    .and_then(Value::as_f64)
                    .ok_or_else(|| "invalid detected star SNR".to_string())? as f32,
            ))
        })
        .collect()
}

fn prior(input: &Value) -> Result<Option<Prior>, String> {
    let Some(value) = input.get("prior") else {
        return Ok(None);
    };
    if value.is_null() {
        return Ok(None);
    }
    let center_ra_deg = value
        .get("centerRaDeg")
        .and_then(Value::as_f64)
        .ok_or_else(|| "invalid prior center RA".to_string())?;
    let center_dec_deg = value
        .get("centerDecDeg")
        .and_then(Value::as_f64)
        .ok_or_else(|| "invalid prior center Dec".to_string())?;
    Ok(Some(Prior {
        center: SkyVec::from_ra_dec(center_ra_deg, center_dec_deg),
        center_uncertainty_deg: value
            .get("centerUncertaintyDeg")
            .and_then(Value::as_f64)
            .unwrap_or(4.0),
        rotation_deg: value.get("rotationDeg").and_then(Value::as_f64),
        rotation_uncertainty_deg: value
            .get("rotationUncertaintyDeg")
            .and_then(Value::as_f64)
            .unwrap_or(15.0),
    }))
}

struct SolveRequest {
    stars: Vec<widefield::Star>,
    width: usize,
    height: usize,
    fov_width: f64,
    fov_height: f64,
    prior: Option<Prior>,
}

fn decode_request(input: &Value) -> Result<SolveRequest, String> {
    Ok(SolveRequest {
        stars: detected_stars(input)?,
        width: input
            .get("frameWidth")
            .and_then(Value::as_u64)
            .and_then(|value| usize::try_from(value).ok())
            .ok_or_else(|| "invalid frame width".to_string())?,
        height: input
            .get("frameHeight")
            .and_then(Value::as_u64)
            .and_then(|value| usize::try_from(value).ok())
            .ok_or_else(|| "invalid frame height".to_string())?,
        fov_width: input
            .get("fovWidthDeg")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid field width".to_string())?,
        fov_height: input
            .get("fovHeightDeg")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid field height".to_string())?,
        prior: prior(input)?,
    })
}

fn candidate_json(candidate: &Candidate) -> Value {
    json!({
        "centerRaDeg": candidate.center_ra,
        "centerDecDeg": candidate.center_dec,
        "rotationDeg": candidate.rotation_deg,
        "matches": candidate.matches,
        "residualDeg": candidate.residual_deg,
        "score": candidate.score,
        "fovScale": candidate.fov_scale
    })
}

pub fn solve_blind(input: &Value) -> Result<Value, String> {
    let request = decode_request(input)?;
    let fingerprint = input
        .get("fingerprint")
        .and_then(Value::as_str)
        .ok_or_else(|| "missing catalog fingerprint".to_string())?;
    let catalog = runtime_catalog(fingerprint)?;
    let cancel_token = cancellation_token(input);
    let image_stars = widefield::spread_for_matching(&request.stars, DETECTED_LIMIT);
    if image_stars.len() < MINIMUM_MATCHES {
        return Ok(json!({"outcome": "failure", "reason": "NO_CANDIDATE"}));
    }
    if catalog.anchor_count < MINIMUM_MATCHES {
        return Ok(json!({"outcome": "failure", "reason": "NO_CANDIDATE"}));
    }
    let fov_radius = diagonal_fov_deg(request.fov_width, request.fov_height) / 2.0;
    let prior_radius = fov_radius
        + request
            .prior
            .as_ref()
            .map_or(4.0, |prior| prior.center_uncertainty_deg);
    let mut passes = Vec::new();
    if let Some(prior) = request.prior.clone() {
        passes.push(SearchConstraints {
            prior: Some(prior.clone()),
            radius_deg: prior_radius,
            use_rotation: prior.rotation_deg.is_some(),
        });
        if prior.rotation_deg.is_some() {
            passes.push(SearchConstraints {
                prior: Some(prior),
                radius_deg: prior_radius,
                use_rotation: false,
            });
        }
    }
    passes.push(SearchConstraints {
        prior: None,
        radius_deg: 0.0,
        use_rotation: false,
    });
    let scale_samples = std::iter::once(1.0).chain(
        (15..=26)
            .map(|value| value as f64 / 20.0)
            .filter(|value| *value != 1.0),
    );
    let mut counters = json!({
        "candidateTriangles": 0_u64,
        "verifiedOrientations": 0_u64,
        "searchPasses": 0,
        "searchedBuckets": Vec::<String>::new()
    });
    let mut candidates = 0_u64;
    let mut verifications = 0_u64;
    let mut searched_buckets = Vec::<String>::new();
    let mut last_failure = "NO_CANDIDATE";
    for constraints in passes {
        let pass_index = counters["searchPasses"].as_i64().unwrap_or(0) + 1;
        counters["searchPasses"] = Value::from(pass_index);
        let mut clusters: Vec<Candidate> = Vec::new();
        let prior_vector = constraints.prior.as_ref().map(|prior| prior.center);
        let prior_radius_rad = constraints.radius_deg * PI / 180.0;
        for image_scale in scale_samples.clone() {
            if search_cancelled(cancel_token) {
                return Ok(json!({
                    "outcome": "failure",
                    "reason": "NO_CANDIDATE",
                    "candidateTriangles": candidates,
                    "verifiedOrientations": verifications,
                    "searchPasses": counters["searchPasses"],
                    "searchedBuckets": searched_buckets
                }));
            }
            let image = image_stars
                .iter()
                .map(|star| {
                    image_point(
                        star,
                        request.width,
                        request.height,
                        request.fov_width,
                        request.fov_height,
                        image_scale,
                    )
                })
                .collect::<Vec<_>>();
            let scaled_width = scaled_fov_deg(request.fov_width, image_scale);
            let scaled_height = scaled_fov_deg(request.fov_height, image_scale);
            let bucket = Bucket::of_diagonal(diagonal_fov_deg(scaled_width, scaled_height));
            let bucket_name = bucket.parameters().2;
            if !searched_buckets.iter().any(|name| name == bucket_name) {
                searched_buckets.push(bucket_name.to_string());
            }
            let triangle_index = catalog.index(bucket);
            let vectors = image.iter().map(|point| point.vector).collect::<Vec<_>>();
            let mut scale_verifications = 0_usize;
            let mut candidate_rows = Vec::new();
            let mut verify_scratch = VerifyScratch::for_image_count(image.len());
            'triangles: for a in 0..vectors.len() - 2 {
                for b in a + 1..vectors.len() - 1 {
                    for c in b + 1..vectors.len() {
                        let triangle = [vectors[a], vectors[b], vectors[c]];
                        let key = TriangleKey::of(triangle);
                        triangle_index.append_candidates(key, &mut candidate_rows);
                        for &row_index in &candidate_rows {
                            candidates += 1;
                            if candidates.is_multiple_of(128) && search_cancelled(cancel_token) {
                                return Ok(json!({
                                    "outcome": "failure",
                                    "reason": "NO_CANDIDATE",
                                    "candidateTriangles": candidates,
                                    "verifiedOrientations": verifications,
                                    "searchPasses": counters["searchPasses"],
                                    "searchedBuckets": searched_buckets
                                }));
                            }
                            let vertices = triangle_index.vertices[row_index];
                            let target = [
                                catalog.stars[vertices[0]].vector,
                                catalog.stars[vertices[1]].vector,
                                catalog.stars[vertices[2]].vector,
                            ];
                            if let Some(prior_vector) = prior_vector
                                && !target.iter().any(|vector| {
                                    angular_distance(*vector, prior_vector) <= prior_radius_rad
                                })
                            {
                                continue;
                            }
                            if !same_triangle(triangle, target) {
                                continue;
                            }
                            for permutation in 0..6 {
                                if scale_verifications >= MAXIMUM_VERIFICATIONS_PER_SCALE {
                                    break;
                                }
                                scale_verifications += 1;
                                let first = match permutation {
                                    0 | 1 => target[0],
                                    2 | 3 => target[1],
                                    _ => target[2],
                                };
                                let second = match permutation {
                                    0 | 5 => target[1],
                                    1 | 3 => target[2],
                                    _ => target[0],
                                };
                                let Some(rotation) = rotation_from_pairs(triangle, first, second)
                                else {
                                    continue;
                                };
                                verifications += 1;
                                let Some(candidate) = verify(
                                    rotation,
                                    &image,
                                    &catalog,
                                    image_scale,
                                    &mut verify_scratch,
                                ) else {
                                    continue;
                                };
                                if !constraints.accepts(&candidate) {
                                    continue;
                                }
                                let mut scored = candidate;
                                scored.score =
                                    scored.matches as f64 * 100.0 - scored.residual_deg * 100.0;
                                if let Some(existing) = clusters.iter_mut().find(|existing| {
                                    angular_distance(existing.center, scored.center)
                                        <= CLUSTER_SEPARATION_RAD
                                }) {
                                    if scored.score > existing.score {
                                        *existing = scored;
                                    }
                                } else {
                                    clusters.push(scored);
                                }
                            }
                            if scale_verifications >= MAXIMUM_VERIFICATIONS_PER_SCALE {
                                break 'triangles;
                            }
                        }
                    }
                }
            }
        }
        let required_matches = MINIMUM_MATCHES.max(image_stars.len().div_ceil(2));
        let mut valid = clusters
            .into_iter()
            .filter(|candidate| {
                candidate.matches >= required_matches
                    && candidate.residual_deg <= MAXIMUM_RESIDUAL_DEG
            })
            .collect::<Vec<_>>();
        valid.sort_by(|a, b| b.score.total_cmp(&a.score));
        let Some(best) = valid.first().cloned() else {
            last_failure = "NO_CANDIDATE";
            continue;
        };
        let runner_up = valid.iter().find(|candidate| {
            angular_distance(candidate.center, best.center) > AMBIGUITY_SEPARATION_RAD
        });
        if let Some(runner_up) = runner_up
            && runner_up.matches >= best.matches.saturating_sub(1)
            && best.score < runner_up.score * AMBIGUITY_SCORE_RATIO
        {
            return Ok(json!({
                "outcome": "failure",
                "reason": "AMBIGUOUS_CANDIDATE",
                "candidateTriangles": candidates,
                "verifiedOrientations": verifications,
                "searchPasses": counters["searchPasses"],
                "searchedBuckets": searched_buckets
            }));
        }
        return Ok(json!({
            "outcome": "success",
            "candidate": candidate_json(&best),
            "candidateTriangles": candidates,
            "verifiedOrientations": verifications,
            "searchPasses": counters["searchPasses"],
            "searchedBuckets": searched_buckets
        }));
    }
    Ok(json!({
        "outcome": "failure",
        "reason": last_failure,
        "candidateTriangles": candidates,
        "verifiedOrientations": verifications,
        "searchPasses": counters["searchPasses"],
        "searchedBuckets": searched_buckets
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn triangle_key_is_ordered_and_quantized() {
        let points = [
            SkyVec::from_ra_dec(0.0, 0.0),
            SkyVec::from_ra_dec(1.0, 0.0),
            SkyVec::from_ra_dec(0.0, 1.0),
        ];
        let key = TriangleKey::of(points);
        assert!(key.a <= key.b);
        assert!(key.b <= key.c);
    }

    #[test]
    fn cancellation_tokens_are_cleared_independently() {
        let token = 42_u64;
        cancel_search(&json!({"cancelToken": token})).unwrap();
        assert!(search_cancelled(Some(token)));
        clear_search_cancellation(&json!({"cancelToken": token})).unwrap();
        assert!(!search_cancelled(Some(token)));
    }
}
