use serde_json::{Value, json};

const MIN_SEPARATION_PX: f32 = 8.0;
const BACKGROUND_RADIUS: usize = 4;
const STAR_RADIUS: usize = BACKGROUND_RADIUS - 1;
const MINIMUM_NOISE_ADU: f32 = 1.0;
const MINIMUM_ROUNDNESS: f32 = 0.38;
const MINIMUM_SIZE_PX: f32 = 1.15;
const MAXIMUM_SIZE_PX: f32 = 4.5;
const SPREAD_COLUMNS: usize = 4;
const SPREAD_ROWS: usize = 3;
const TRIANGLE_STEP_DEG: f64 = 0.35;
const TRIANGLE_ANCHOR_MAGNITUDE: f64 = 4.5;

#[derive(Clone, Copy, Debug)]
pub(crate) struct Star {
    pub(crate) x: f32,
    pub(crate) y: f32,
    peak: f32,
    flux: f32,
    pub(crate) snr: f32,
    background: f32,
    roundness: f32,
    size_px: f32,
}

fn median(values: &[f32]) -> f32 {
    if values.is_empty() {
        return 0.0;
    }
    let mut sorted = values.to_vec();
    sorted.sort_by(f32::total_cmp);
    let middle = sorted.len() / 2;
    if sorted.len().is_multiple_of(2) {
        0.5 * (sorted[middle - 1] + sorted[middle])
    } else {
        sorted[middle]
    }
}

fn distance(a: Star, b: Star) -> f32 {
    (a.x - b.x).hypot(a.y - b.y)
}

fn spread(stars: &[Star], limit: usize) -> Vec<Star> {
    spread_with_separation(stars, limit, MIN_SEPARATION_PX, SPREAD_COLUMNS, SPREAD_ROWS)
}

pub(crate) fn spread_for_matching(stars: &[Star], limit: usize) -> Vec<Star> {
    spread(stars, limit)
}

pub(crate) fn matching_star(x: f32, y: f32, snr: f32) -> Star {
    Star {
        x,
        y,
        peak: 0.0,
        flux: 0.0,
        snr,
        background: 0.0,
        roundness: 1.0,
        size_px: 2.0,
    }
}

fn spread_with_separation(
    stars: &[Star],
    limit: usize,
    min_separation_px: f32,
    columns: usize,
    rows: usize,
) -> Vec<Star> {
    if stars.is_empty() || limit == 0 {
        return Vec::new();
    }
    if stars.len() <= limit {
        let mut selected = Vec::new();
        for (index, star) in stars.iter().copied().enumerate() {
            if stars[..index]
                .iter()
                .all(|other| distance(*other, star) >= min_separation_px)
            {
                selected.push(star);
                if selected.len() == limit {
                    break;
                }
            }
        }
        return selected;
    }
    let min_x = stars
        .iter()
        .map(|star| star.x)
        .fold(f32::INFINITY, f32::min);
    let max_x = stars
        .iter()
        .map(|star| star.x)
        .fold(f32::NEG_INFINITY, f32::max)
        .max(min_x + 1.0);
    let min_y = stars
        .iter()
        .map(|star| star.y)
        .fold(f32::INFINITY, f32::min);
    let max_y = stars
        .iter()
        .map(|star| star.y)
        .fold(f32::NEG_INFINITY, f32::max)
        .max(min_y + 1.0);
    let mut ranked = stars.to_vec();
    ranked.sort_by(|a, b| b.snr.total_cmp(&a.snr));
    let mut cells = vec![Vec::new(); columns * rows];
    for star in ranked.iter().copied() {
        let column = ((((star.x - min_x) / (max_x - min_x)) * columns as f32) as isize)
            .clamp(0, columns as isize - 1) as usize;
        let row = ((((star.y - min_y) / (max_y - min_y)) * rows as f32) as isize)
            .clamp(0, rows as isize - 1) as usize;
        cells[row * columns + column].push(star);
    }
    let mut selected = Vec::with_capacity(limit);
    let accept = |star: Star, selected: &mut Vec<Star>| {
        if selected
            .iter()
            .any(|other| distance(*other, star) < min_separation_px)
        {
            false
        } else {
            selected.push(star);
            true
        }
    };
    let max_round = cells.iter().map(Vec::len).max().unwrap_or(0);
    for round in 0..max_round {
        for cell in &cells {
            if selected.len() >= limit {
                break;
            }
            if let Some(star) = cell.get(round).copied() {
                accept(star, &mut selected);
            }
        }
    }
    if selected.len() < limit {
        for star in ranked {
            if selected.len() >= limit {
                break;
            }
            accept(star, &mut selected);
        }
    }
    selected
}

fn estimate_limiting_magnitude(star_count: usize, fov_width_deg: f64, fov_height_deg: f64) -> f32 {
    if star_count == 0 {
        return f32::NEG_INFINITY;
    }
    let area_sq_deg = (fov_width_deg * fov_height_deg).max(1e-3);
    let all_sky = 41_252.96;
    let fraction = (area_sq_deg / all_sky).clamp(1e-6, 1.0);
    let all_sky_count = star_count as f64 / fraction;
    let magnitude = ((all_sky_count.max(1.0).log10() + 1.52) / 0.517) as f32;
    magnitude.clamp(0.0, 12.0)
}

pub fn estimate_limiting_magnitude_operation(input: &Value) -> Result<Value, String> {
    let star_count = input
        .get("starCount")
        .and_then(Value::as_i64)
        .ok_or_else(|| "missing or invalid star count".to_string())?;
    if star_count <= 0 {
        return Err("star count must be positive".to_string());
    }
    let star_count = usize::try_from(star_count).map_err(|_| "invalid star count".to_string())?;
    let width = input
        .get("fovWidthDeg")
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| "missing or invalid field width".to_string())?;
    let height = input
        .get("fovHeightDeg")
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| "missing or invalid field height".to_string())?;
    Ok(Value::from(estimate_limiting_magnitude(
        star_count, width, height,
    )))
}

fn angular_distance(a: [f64; 3], b: [f64; 3]) -> f64 {
    (a[0] * b[0] + a[1] * b[1] + a[2] * b[2])
        .clamp(-1.0, 1.0)
        .acos()
}

pub fn build_triangle_index(input: &Value) -> Result<Value, String> {
    let stars = input
        .get("stars")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing triangle-index stars".to_string())?;
    let max_side_deg = input
        .get("maxSideDeg")
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite() && *value > 0.0)
        .ok_or_else(|| "invalid triangle-index maximum side".to_string())?;
    let neighbour_count = input
        .get("neighbourCount")
        .and_then(Value::as_u64)
        .and_then(|value| usize::try_from(value).ok())
        .ok_or_else(|| "invalid triangle-index neighbour count".to_string())?;
    let mut vectors = Vec::with_capacity(stars.len());
    let mut magnitudes = Vec::with_capacity(stars.len());
    for star in stars {
        let ra = star
            .get("raDeg")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid triangle-index right ascension".to_string())?
            * std::f64::consts::PI
            / 180.0;
        let dec = star
            .get("decDeg")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid triangle-index declination".to_string())?
            * std::f64::consts::PI
            / 180.0;
        magnitudes.push(
            star.get("magnitude")
                .and_then(Value::as_f64)
                .ok_or_else(|| "invalid triangle-index magnitude".to_string())?,
        );
        vectors.push([dec.cos() * ra.cos(), dec.cos() * ra.sin(), dec.sin()]);
    }
    let anchors = magnitudes
        .iter()
        .enumerate()
        .filter_map(|(index, magnitude)| (*magnitude <= TRIANGLE_ANCHOR_MAGNITUDE).then_some(index))
        .collect::<Vec<_>>();
    let mut rows = Vec::new();
    for anchor in anchors.iter().copied() {
        let mut neighbours = anchors
            .iter()
            .copied()
            .filter(|candidate| *candidate != anchor)
            .collect::<Vec<_>>();
        neighbours.sort_by(|a, b| {
            angular_distance(vectors[anchor], vectors[*a])
                .total_cmp(&angular_distance(vectors[anchor], vectors[*b]))
        });
        neighbours.truncate(neighbour_count);
        for i in 0..neighbours.len().saturating_sub(1) {
            for j in i + 1..neighbours.len() {
                let b = neighbours[i];
                let c = neighbours[j];
                let mut sides = [
                    angular_distance(vectors[anchor], vectors[b]),
                    angular_distance(vectors[anchor], vectors[c]),
                    angular_distance(vectors[b], vectors[c]),
                ];
                sides.sort_by(f64::total_cmp);
                if sides[2] > max_side_deg * std::f64::consts::PI / 180.0 {
                    continue;
                }
                let a_key = (sides[0] * 180.0 / std::f64::consts::PI / TRIANGLE_STEP_DEG) as i64;
                let b_key = (sides[1] * 180.0 / std::f64::consts::PI / TRIANGLE_STEP_DEG) as i64;
                let c_key = (sides[2] * 180.0 / std::f64::consts::PI / TRIANGLE_STEP_DEG) as i64;
                rows.push(((a_key << 20) | (b_key << 10) | c_key, anchor, b, c));
            }
        }
    }
    rows.sort_by_key(|row| row.0);
    let mut keys = Vec::with_capacity(rows.len());
    let mut vertices = Vec::with_capacity(rows.len() * 3);
    for row in rows {
        keys.push(Value::from(row.0));
        vertices.extend([row.1, row.2, row.3]);
    }
    Ok(json!({"keys": keys, "vertices": vertices}))
}

#[derive(Clone, Copy, Debug)]
struct Point2 {
    x: f64,
    y: f64,
}

impl Point2 {
    fn minus(self, other: Self) -> Self {
        Self {
            x: self.x - other.x,
            y: self.y - other.y,
        }
    }

    fn plus(self, other: Self) -> Self {
        Self {
            x: self.x + other.x,
            y: self.y + other.y,
        }
    }

    fn rotate(self, angle: f64) -> Self {
        Self {
            x: self.x * angle.cos() - self.y * angle.sin(),
            y: self.x * angle.sin() + self.y * angle.cos(),
        }
    }
}

#[derive(Clone, Copy, Debug)]
struct Direction {
    east: f64,
    north: f64,
    up: f64,
}

impl Direction {
    fn add(self, other: Self) -> Self {
        Self {
            east: self.east + other.east,
            north: self.north + other.north,
            up: self.up + other.up,
        }
    }

    fn sub(self, other: Self) -> Self {
        Self {
            east: self.east - other.east,
            north: self.north - other.north,
            up: self.up - other.up,
        }
    }

    fn mul(self, scalar: f64) -> Self {
        Self {
            east: self.east * scalar,
            north: self.north * scalar,
            up: self.up * scalar,
        }
    }

    fn dot(self, other: Self) -> f64 {
        self.east * other.east + self.north * other.north + self.up * other.up
    }

    fn cross(self, other: Self) -> Self {
        Self {
            east: self.north * other.up - self.up * other.north,
            north: self.up * other.east - self.east * other.up,
            up: self.east * other.north - self.north * other.east,
        }
    }

    fn unit(self) -> Self {
        let squared = self.dot(self);
        if squared <= 1e-24 {
            Self {
                east: 0.0,
                north: 1.0,
                up: 0.0,
            }
        } else {
            self.mul(1.0 / squared.sqrt())
        }
    }

    fn alt_az(self) -> (f64, f64) {
        (
            self.up.atan2(self.east.hypot(self.north)) * 180.0 / std::f64::consts::PI,
            normalize_degrees(self.east.atan2(self.north) * 180.0 / std::f64::consts::PI),
        )
    }
}

fn normalize_degrees(value: f64) -> f64 {
    let result = value % 360.0;
    if result < 0.0 { result + 360.0 } else { result }
}

fn close_enough(a: f64, b: f64, tolerance: f64) -> bool {
    (a - b).abs() <= tolerance
}

fn triangle_ratios(points: [Point2; 3]) -> Option<[f64; 2]> {
    let mut sides = [
        (points[0].x - points[1].x).hypot(points[0].y - points[1].y),
        (points[0].x - points[2].x).hypot(points[0].y - points[2].y),
        (points[1].x - points[2].x).hypot(points[1].y - points[2].y),
    ];
    sides.sort_by(f64::total_cmp);
    if sides[0] < 1e-4 || sides[2] / sides[0] > 20.0 {
        return None;
    }
    Some([sides[0] / sides[2], sides[1] / sides[2]])
}

fn tangent_basis(center: Direction) -> (Direction, Direction) {
    let reference = if center.up.abs() < 0.9 {
        Direction {
            east: 0.0,
            north: 0.0,
            up: 1.0,
        }
    } else {
        Direction {
            east: 0.0,
            north: 1.0,
            up: 0.0,
        }
    };
    let x_axis = reference.cross(center).unit();
    let y_axis = center.cross(x_axis).unit();
    (x_axis, y_axis)
}

fn unproject(center: Direction, x_axis: Direction, y_axis: Direction, point: Point2) -> Direction {
    center
        .add(x_axis.mul(point.x))
        .add(y_axis.mul(point.y))
        .unit()
}

fn angular_distance_deg(a: Direction, b: Direction) -> f64 {
    a.dot(b).clamp(-1.0, 1.0).acos().to_degrees()
}

fn rigid_fit(
    source: &[Point2],
    source_indices: [usize; 3],
    target: &[Point2],
    target_indices: [usize; 3],
) -> (f64, Point2) {
    let source_mean = Point2 {
        x: source_indices
            .iter()
            .map(|index| source[*index].x)
            .sum::<f64>()
            / 3.0,
        y: source_indices
            .iter()
            .map(|index| source[*index].y)
            .sum::<f64>()
            / 3.0,
    };
    let target_mean = Point2 {
        x: target_indices
            .iter()
            .map(|index| target[*index].x)
            .sum::<f64>()
            / 3.0,
        y: target_indices
            .iter()
            .map(|index| target[*index].y)
            .sum::<f64>()
            / 3.0,
    };
    let mut dot = 0.0;
    let mut cross = 0.0;
    for (source_index, target_index) in source_indices.into_iter().zip(target_indices) {
        let a = source[source_index].minus(source_mean);
        let b = target[target_index].minus(target_mean);
        dot += a.x * b.x + a.y * b.y;
        cross += a.x * b.y - a.y * b.x;
    }
    let rotation = cross.atan2(dot);
    (rotation, target_mean.minus(source_mean.rotate(rotation)))
}

fn fit_imu_candidate(
    image: &[Point2],
    image_indices: [usize; 3],
    catalog: &[Point2],
    catalog_indices: [usize; 3],
    center: Direction,
    x_axis: Direction,
    y_axis: Direction,
) -> Option<(f64, Point2, usize, f64)> {
    const MAXIMUM_PRIOR_ERROR_DEG: f64 = 18.0;
    const MATCH_TOLERANCE: f64 = 0.7;
    let image_triangle = [
        image[image_indices[0]],
        image[image_indices[1]],
        image[image_indices[2]],
    ];
    let catalog_triangle = [
        catalog[catalog_indices[0]],
        catalog[catalog_indices[1]],
        catalog[catalog_indices[2]],
    ];
    let image_ratios = triangle_ratios(image_triangle)?;
    let catalog_ratios = triangle_ratios(catalog_triangle)?;
    if !image_ratios
        .iter()
        .zip(catalog_ratios)
        .all(|(a, b)| close_enough(*a, b, 0.035))
    {
        return None;
    }
    let tolerance = MATCH_TOLERANCE.to_radians().tan();
    let permutations = [
        [catalog_indices[0], catalog_indices[1], catalog_indices[2]],
        [catalog_indices[0], catalog_indices[2], catalog_indices[1]],
        [catalog_indices[1], catalog_indices[0], catalog_indices[2]],
        [catalog_indices[1], catalog_indices[2], catalog_indices[0]],
        [catalog_indices[2], catalog_indices[0], catalog_indices[1]],
        [catalog_indices[2], catalog_indices[1], catalog_indices[0]],
    ];
    let mut best = None;
    for permutation in permutations {
        let (rotation, translation) = rigid_fit(image, image_indices, catalog, permutation);
        let fitted_center = unproject(center, x_axis, y_axis, translation);
        if angular_distance_deg(center, fitted_center) > MAXIMUM_PRIOR_ERROR_DEG {
            continue;
        }
        let mut matches = 0;
        let mut squared = 0.0;
        for source in image {
            let transformed = source.rotate(rotation).plus(translation);
            let distance = catalog
                .iter()
                .map(|point| (transformed.x - point.x).hypot(transformed.y - point.y))
                .fold(f64::INFINITY, f64::min);
            if distance <= tolerance {
                matches += 1;
                squared += distance * distance;
            }
        }
        if matches == 0 {
            continue;
        }
        let residual = (squared / matches as f64).sqrt();
        if best.is_none_or(|candidate: (f64, Point2, usize, f64)| residual < candidate.3) {
            best = Some((rotation, translation, matches, residual));
        }
    }
    best
}

fn point2(value: &Value) -> Result<Point2, String> {
    Ok(Point2 {
        x: value
            .get("x")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid point x".to_string())?,
        y: value
            .get("y")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid point y".to_string())?,
    })
}

fn direction(value: &Value) -> Result<Direction, String> {
    Ok(Direction {
        east: value
            .get("east")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid direction east".to_string())?,
        north: value
            .get("north")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid direction north".to_string())?,
        up: value
            .get("up")
            .and_then(Value::as_f64)
            .ok_or_else(|| "invalid direction up".to_string())?,
    })
}

pub fn solve_imu(input: &Value) -> Result<Value, String> {
    const MINIMUM_MATCHES: usize = 4;
    const MAXIMUM_RESIDUAL_DEG: f64 = 0.45;
    const MAXIMUM_PRIOR_ERROR_DEG: f64 = 18.0;
    let image = input
        .get("imagePoints")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing IMU image points".to_string())?
        .iter()
        .map(point2)
        .collect::<Result<Vec<_>, _>>()?;
    let catalog = input
        .get("catalogPoints")
        .and_then(Value::as_array)
        .ok_or_else(|| "missing IMU catalog points".to_string())?
        .iter()
        .map(point2)
        .collect::<Result<Vec<_>, _>>()?;
    let center = direction(
        input
            .get("priorDirection")
            .ok_or_else(|| "missing IMU prior direction".to_string())?,
    )?
    .unit();
    if image.len() < 4 || catalog.len() < 4 {
        return Ok(json!({"success": false}));
    }
    let (x_axis, y_axis) = tangent_basis(center);
    let mut best: Option<(f64, Point2, usize, f64)> = None;
    for a in 0..image.len() - 2 {
        for b in a + 1..image.len() - 1 {
            for c in b + 1..image.len() {
                for i in 0..catalog.len() - 2 {
                    for j in i + 1..catalog.len() - 1 {
                        for k in j + 1..catalog.len() {
                            let Some(candidate) = fit_imu_candidate(
                                &image,
                                [a, b, c],
                                &catalog,
                                [i, j, k],
                                center,
                                x_axis,
                                y_axis,
                            ) else {
                                continue;
                            };
                            if best.is_none_or(|existing| candidate.3 < existing.3) {
                                best = Some(candidate);
                            }
                        }
                    }
                }
            }
        }
    }
    let Some((rotation, translation, matches, residual)) = best else {
        return Ok(json!({"success": false}));
    };
    let center_direction = unproject(center, x_axis, y_axis, translation);
    let rotation_deg = rotation.to_degrees();
    let residual_deg = residual.atan2(1.0).to_degrees();
    let prior_error_deg = angular_distance_deg(center, center_direction);
    if matches < MINIMUM_MATCHES
        || residual_deg > MAXIMUM_RESIDUAL_DEG
        || prior_error_deg > MAXIMUM_PRIOR_ERROR_DEG
    {
        return Ok(json!({
            "success": false,
            "matchedStars": matches,
            "residualDeg": residual_deg,
            "priorErrorDeg": prior_error_deg
        }));
    }
    let raw_up = x_axis.mul(-rotation.sin()).add(y_axis.mul(rotation.cos()));
    let image_up = raw_up
        .sub(center_direction.mul(raw_up.dot(center_direction)))
        .unit();
    let (altitude, azimuth) = center_direction.alt_az();
    Ok(json!({
        "success": true,
        "matchedStars": matches,
        "residualDeg": residual_deg,
        "rotationDeg": rotation_deg,
        "priorErrorDeg": prior_error_deg,
        "centerAltitudeDeg": altitude,
        "centerAzimuthDeg": azimuth,
        "centerDirection": {
            "east": center_direction.east,
            "north": center_direction.north,
            "up": center_direction.up
        },
        "imageUpDirection": {
            "east": image_up.east,
            "north": image_up.north,
            "up": image_up.up
        }
    }))
}

fn measure_star(
    pixels: &[f32],
    width: usize,
    x: usize,
    y: usize,
    tile_sigma: f32,
    sigma_k: f32,
) -> Option<Star> {
    let radius = BACKGROUND_RADIUS as isize;
    let mut sum = 0.0_f64;
    let mut sum_squared = 0.0_f64;
    let mut x_sum = 0.0_f64;
    let mut y_sum = 0.0_f64;
    for dy in -radius..=radius {
        let row = (y as isize + dy) as usize * width + x;
        let step = if dy.abs() == radius { 1 } else { 2 * radius };
        let mut dx = -radius;
        while dx <= radius {
            let value = f64::from(pixels[(row as isize + dx) as usize]);
            sum += value;
            sum_squared += value * value;
            x_sum += dx as f64 * value;
            y_sum += dy as f64 * value;
            dx += step;
        }
    }
    let n = 8.0 * radius as f64;
    let radius_u = radius as f64;
    let axis_sum_squared = 2.0 * radius_u * radius_u * (2.0 * radius_u + 1.0)
        + 2.0 * (radius_u - 1.0) * radius_u * (2.0 * radius_u - 1.0) / 3.0;
    let background = sum / n;
    let slope_x = x_sum / axis_sum_squared;
    let slope_y = y_sum / axis_sum_squared;
    let variance = (sum_squared - sum * background - x_sum * slope_x - y_sum * slope_y) / n;
    let sigma = f64::from(tile_sigma).max(variance.max(0.0).sqrt());
    let peak = pixels[y * width + x];
    let contrast = f64::from(peak) - background;
    if contrast < f64::from(sigma_k) * sigma {
        return None;
    }
    let min_signal = sigma.max(contrast * 0.08);
    let mut flux = 0.0;
    let mut mx = 0.0;
    let mut my = 0.0;
    let mut mxx = 0.0;
    let mut myy = 0.0;
    let mut mxy = 0.0;
    let star_radius = STAR_RADIUS as isize;
    for dy in -star_radius..=star_radius {
        let row = (y as isize + dy) as usize * width + x;
        for dx in -star_radius..=star_radius {
            let signal = f64::from(pixels[(row as isize + dx) as usize])
                - (background + slope_x * dx as f64 + slope_y * dy as f64);
            if signal < min_signal {
                continue;
            }
            flux += signal;
            mx += dx as f64 * signal;
            my += dy as f64 * signal;
            mxx += (dx * dx) as f64 * signal;
            myy += (dy * dy) as f64 * signal;
            mxy += (dx * dy) as f64 * signal;
        }
    }
    if flux <= 0.0 {
        return None;
    }
    let cx = mx / flux;
    let cy = my / flux;
    let xx = mxx / flux - cx * cx;
    let yy = myy / flux - cy * cy;
    let xy = mxy / flux - cx * cy;
    let disc = ((xx - yy) * (xx - yy) + 4.0 * xy * xy).sqrt();
    let major = (2.0 * (xx + yy + disc).max(0.0)).sqrt();
    let minor = (2.0 * (xx + yy - disc).max(0.0)).sqrt();
    let size = ((major + minor) / 2.0) as f32;
    if !(MINIMUM_SIZE_PX..=MAXIMUM_SIZE_PX).contains(&size) {
        return None;
    }
    let roundness = (minor / major) as f32;
    if roundness < MINIMUM_ROUNDNESS {
        return None;
    }
    Some(Star {
        x: (x as f64 + cx) as f32,
        y: (y as f64 + cy) as f32,
        peak,
        flux: flux as f32,
        snr: (contrast / sigma) as f32,
        background: background as f32,
        roundness,
        size_px: size,
    })
}

pub struct ExtractionOptions {
    pub width: usize,
    pub height: usize,
    pub max_stars: usize,
    pub grid_cell_px: usize,
    pub sigma_k: f32,
    pub fov_width_deg: Option<f64>,
    pub fov_height_deg: Option<f64>,
}

pub fn extract(pixels: &[f32], options: ExtractionOptions) -> Result<Value, String> {
    let ExtractionOptions {
        width,
        height,
        max_stars,
        grid_cell_px,
        sigma_k,
        fov_width_deg,
        fov_height_deg,
    } = options;
    if width == 0
        || height == 0
        || width
            .checked_mul(height)
            .is_none_or(|required| required > pixels.len())
    {
        return Err("invalid image dimensions or pixel buffer".to_string());
    }
    let cell = grid_cell_px.clamp(16, 128);
    if width <= 2 * BACKGROUND_RADIUS || height <= 2 * BACKGROUND_RADIUS {
        return Ok(json!({
            "stars": [],
            "gridCellPx": cell,
            "sigmaThreshold": sigma_k,
            "estimatedLimitingMagnitude": Value::Null,
            "backgroundMedian": 0.0,
            "backgroundSigma": 0.0
        }));
    }
    let grid_width = width.div_ceil(cell);
    let grid_height = height.div_ceil(cell);
    let mut noise = vec![0.0_f32; grid_width * grid_height];
    let mut backgrounds = vec![0.0_f32; noise.len()];
    for gy in 0..grid_height {
        for gx in 0..grid_width {
            let cell_index = gy * grid_width + gx;
            let x0 = gx * cell;
            let y0 = gy * cell;
            let x1 = width.min(x0 + cell);
            let y1 = height.min(y0 + cell);
            let mut scratch = Vec::with_capacity(cell * cell);
            for y in (y0..y1).step_by(3) {
                for x in (x0..x1).step_by(3) {
                    scratch.push(pixels[y * width + x]);
                }
            }
            backgrounds[cell_index] = median(&scratch);
            scratch.clear();
            for y in (y0..y1).step_by(3) {
                let row = y * width;
                for x in (x0.max(2)..x1.min(width - 2)).step_by(3) {
                    scratch.push(
                        (pixels[row + x] - (pixels[row + x - 2] + pixels[row + x + 2]) / 2.0).abs(),
                    );
                }
            }
            noise[cell_index] =
                (median(&scratch) * (1.482_6_f32 / 1.5_f32.sqrt())).max(MINIMUM_NOISE_ADU);
        }
    }
    let radius = BACKGROUND_RADIUS;
    let mut candidates = Vec::new();
    for y in radius..height - radius {
        let grid_row = y / cell * grid_width;
        for x in radius..width - radius {
            let index = y * width + x;
            let peak = pixels[index];
            if peak <= pixels[index - 1]
                || peak < pixels[index + 1]
                || peak <= pixels[index - width]
                || peak < pixels[index + width]
                || peak <= pixels[index - width - 1]
                || peak <= pixels[index - width + 1]
                || peak < pixels[index + width - 1]
                || peak < pixels[index + width + 1]
            {
                continue;
            }
            let sigma = noise[grid_row + x / cell];
            let axial_background = (pixels[index - radius]
                + pixels[index + radius]
                + pixels[index - radius * width]
                + pixels[index + radius * width])
                / 4.0;
            if peak - axial_background < 2.0 * sigma {
                continue;
            }
            if let Some(star) = measure_star(pixels, width, x, y, sigma, sigma_k) {
                candidates.push(star);
            }
        }
    }
    candidates.sort_by(|a, b| b.snr.total_cmp(&a.snr));
    let stars = spread(&candidates, max_stars);
    let limiting = match (fov_width_deg, fov_height_deg) {
        (Some(width_deg), Some(height_deg)) if !stars.is_empty() => Some(
            estimate_limiting_magnitude(stars.len(), width_deg, height_deg),
        ),
        _ => None,
    };
    Ok(json!({
        "stars": stars.iter().map(|star| json!({
            "x": star.x,
            "y": star.y,
            "peak": star.peak,
            "flux": star.flux,
            "snr": star.snr,
            "background": star.background,
            "roundness": star.roundness,
            "sizePx": star.size_px
        })).collect::<Vec<_>>(),
        "gridCellPx": cell,
        "sigmaThreshold": sigma_k,
        "estimatedLimitingMagnitude": limiting,
        "backgroundMedian": median(&backgrounds),
        "backgroundSigma": median(&noise)
    }))
}

#[cfg(test)]
mod tests {
    use super::*;
    const DEFAULT_GRID: usize = 32;
    const SIGMA_K: f32 = 5.0;

    #[test]
    fn extracts_synthetic_stars_from_gradient() {
        let width = 128;
        let height = 128;
        let mut pixels = (0..width * height)
            .map(|index| {
                let x = index % width;
                let y = index / width;
                80.0 + x as f32 * 0.1 + y as f32 * 0.05
            })
            .collect::<Vec<_>>();
        for (cx, cy, peak) in [(40, 50, 400.0), (90, 70, 350.0), (60, 100, 300.0)] {
            for dy in -3..=3 {
                for dx in -3..=3 {
                    let x = (cx + dx) as usize;
                    let y = (cy + dy) as usize;
                    let radius = (dx * dx + dy * dy) as f32;
                    pixels[y * width + x] += peak * (-radius / 2.5).exp();
                }
            }
        }
        let result = extract(
            &pixels,
            ExtractionOptions {
                width,
                height,
                max_stars: 20,
                grid_cell_px: DEFAULT_GRID,
                sigma_k: SIGMA_K,
                fov_width_deg: Some(60.0),
                fov_height_deg: Some(45.0),
            },
        )
        .unwrap();
        assert!(result["stars"].as_array().unwrap().len() >= 3);
        assert!(result["estimatedLimitingMagnitude"].as_f64().is_some());
    }

    #[test]
    fn rejects_isolated_hot_pixel() {
        let width = 96;
        let mut pixels = vec![80.0; width * width];
        pixels[48 * width + 48] = 4000.0;
        let result = extract(
            &pixels,
            ExtractionOptions {
                width,
                height: width,
                max_stars: 20,
                grid_cell_px: DEFAULT_GRID,
                sigma_k: SIGMA_K,
                fov_width_deg: None,
                fov_height_deg: None,
            },
        )
        .unwrap();
        assert!(result["stars"].as_array().unwrap().is_empty());
    }
}
