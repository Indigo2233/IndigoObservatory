//! Photometry is always in delivered image pixels, even when the coarse search
//! used complete CFA cells. Per-phase sky subtraction precedes interpolation.
use super::distribution::Point;
use super::source::{Candidate, Frame};
use super::{median, psf};
use serde_json::{Value, json};

pub(super) const HALF: usize = 22;
const RINGS_PER_PIXEL: usize = 8;
const SUB: [f64; 4] = [-0.375, -0.125, 0.125, 0.375];

#[derive(Default)]
pub(super) struct Star {
    pub(super) x: f64,
    pub(super) y: f64,
    pub region: usize,
    peak: f64,
    pub(super) flux: Option<f64>,
    saturated: bool,
    pub hfr: Option<f64>,
    pub fwhm: Option<f64>,
    major: Option<f64>,
    minor: Option<f64>,
    pub eccentricity: Option<f64>,
    angle: Option<f64>,
    pub reason: Option<&'static str>,
}

impl Star {
    pub fn point(&self) -> Point {
        Point {
            x: self.x,
            y: self.y,
            region: self.region,
            hfr: self.hfr,
            fwhm: self.fwhm,
            eccentricity: self.eccentricity,
            angle: self.angle,
            residual: None,
        }
    }

    pub fn as_json(&self) -> Value {
        json!({
            "x": self.x, "y": self.y, "region": self.region,
            "peak": self.peak, "flux": self.flux, "saturated": self.saturated,
            "hfr": self.hfr, "reason": self.reason, "fwhm": self.fwhm,
            "major": self.major, "minor": self.minor,
            "eccentricity": self.eccentricity, "angleDeg": self.angle,
        })
    }

    pub fn same_source(&self, other: &Self) -> bool {
        self.hfr.is_some()
            && other.hfr.is_some()
            && (self.x - other.x).hypot(self.y - other.y) < 1.5
    }

    fn reject(mut self, reason: &'static str) -> Self {
        self.reason = Some(reason);
        self
    }
}

// Per-request buffers are reused across the short list, including optional
// PSF fits. They never retain a frame, a JNI array or a previous request.
#[derive(Default)]
pub(super) struct Workspace {
    sky: Sky,
    visited: Vec<bool>,
    indices: Vec<usize>,
}

#[derive(Default)]
struct Sky {
    horizontal: Vec<f64>,
    vertical: Vec<f64>,
    levels: [Vec<f64>; 4],
    residual: Vec<f64>,
    signal: Vec<f64>,
    luma: Vec<f64>,
}

struct Patch<'a> {
    left: usize,
    top: usize,
    side: usize,
    raw: &'a [u16],
    light: &'a [f64],
    signal: &'a [f64],
    noise: f64,
}

impl<'a> Patch<'a> {
    fn load(frame: &Frame, candidate: &'a Candidate, sky: &'a mut Sky) -> Self {
        let (left, top, side) = frame.stamp(candidate.x, candidate.y);
        let raw = &candidate.pixels;
        let noise = subtract_sky(raw, side, frame.is_bayer(), sky);
        let light = if let Some((rx, ry)) = frame.red {
            bayer_luma(
                &sky.signal,
                side,
                rx ^ (left & 1),
                ry ^ (top & 1),
                &mut sky.luma,
            );
            &sky.luma
        } else {
            &sky.signal
        };
        Self {
            left,
            top,
            side,
            raw,
            signal: &sky.signal,
            light,
            noise,
        }
    }

    fn distance(&self, index: usize, cx: f64, cy: f64) -> f64 {
        let dx = (index % self.side) as f64 - cx;
        let dy = (index / self.side) as f64 - cy;
        (dx * dx + dy * dy).sqrt()
    }

    fn undersampled_bayer(&self, aperture: &[usize], cx: f64, cy: f64, hfr: f64) -> bool {
        // Compare the half-flux DIAMETER with two sampling intervals.
        // A broad-band source contributes between sites of the same phase.
        // A single-phase source (e.g. H-alpha) is sampled only every 2 px.
        if hfr < 1.0 {
            return true;
        }
        if hfr >= 2.0 {
            return false;
        }
        // Interpolation can broaden the apparent diameter past two pixels.
        // Check the one-pixel radius on the original samples with the same
        // subpixel grid as half_flux. Ignore sky noise for this guard only.
        let mut phases = [0.0; 4];
        let mut inside = 0.0;
        for &i in aperture {
            let signal = self.signal[i];
            if signal <= 3.0 * self.noise {
                continue;
            }
            let (x, y) = (i % self.side, i / self.side);
            phases[(x & 1) + 2 * (y & 1)] += signal;
            let (dx, dy) = (x as f64 - cx, y as f64 - cy);
            if dx.abs() < 1.5 && dy.abs() < 1.5 {
                for u in SUB {
                    for v in SUB {
                        if (dx + u).powi(2) + (dy + v).powi(2) < 1.0 {
                            inside += signal / 16.0;
                        }
                    }
                }
            }
        }
        let total: f64 = phases.iter().sum();
        // Allow weak leakage from an effectively single CFA phase.
        inside >= 0.5 * total || phases.iter().any(|&signal| signal >= 0.9 * total)
    }

    fn limit(&self, cx: f64, cy: f64) -> f64 {
        let end = (self.side - 1) as f64;
        cx.min(cy).min(end - cx).min(end - cy)
    }

    fn edge_reason(&self, frame: &Frame, cx: f64, cy: f64, radius: f64) -> &'static str {
        let x = self.left as f64 + cx;
        let y = self.top as f64 + cy;
        if x < radius
            || y < radius
            || x + radius > (frame.width - 1) as f64
            || y + radius > (frame.height - 1) as f64
        {
            "edge"
        } else {
            "aperture"
        }
    }

    fn neighborhood(&self, x: usize, y: usize, radius: usize) -> impl Iterator<Item = usize> {
        let n = self.side;
        let ys = y.saturating_sub(radius)..=(y + radius).min(n - 1);
        let xs = x.saturating_sub(radius)..=(x + radius).min(n - 1);
        ys.flat_map(move |row| xs.clone().map(move |col| row * n + col))
    }

    fn component<'b>(
        &self,
        seed: usize,
        visited: &mut Vec<bool>,
        members: &'b mut Vec<usize>,
    ) -> &'b [usize] {
        let cutoff = (self.light[seed] * 0.006).max(2.8 * self.noise);
        visited.clear();
        visited.resize(self.light.len(), false);
        members.clear();
        members.push(seed);
        visited[seed] = true;
        let mut next = 0;
        while next < members.len() {
            let i = members[next];
            next += 1;
            for j in self.neighborhood(i % self.side, i / self.side, 1) {
                if !visited[j] && self.light[j] > cutoff {
                    visited[j] = true;
                    members.push(j);
                }
            }
        }
        members
    }

    fn blended(&self, seed: usize, radius: f64) -> bool {
        let n = self.side;
        let (x, y) = (seed % n, seed / n);
        let threshold = (self.light[seed] * 0.12).max(self.noise * 5.0);
        for i in self.neighborhood(x, y, radius.ceil() as usize) {
            let other = self.light[i];
            if other < threshold {
                continue;
            }
            let d = self.distance(i, x as f64, y as f64);
            let (u, v) = (i % n, i / n);
            if d < 2.5 || d > radius || self.neighborhood(u, v, 1).any(|j| self.light[j] > other) {
                continue;
            }
            // Require a resolved valley to avoid rejecting broad elongated
            // stars or repeated equal samples on a quantized flat top.
            let near = self.light[seed].min(other);
            let steps = d.ceil() as usize;
            for k in 1..steps {
                let t = k as f64 / steps as f64;
                let sx = ((1.0 - t) * x as f64 + t * u as f64).round() as usize;
                let sy = ((1.0 - t) * y as f64 + t * v as f64).round() as usize;
                if near - self.light[sy * n + sx] > (2.5 * self.noise).max(near * 0.08) {
                    return true;
                }
            }
        }
        false
    }
}

fn subtract_sky(raw: &[u16], side: usize, bayer: bool, buffers: &mut Sky) -> f64 {
    // Opposite pixels share CFA parity on an odd-sized stamp. Median slopes
    // reject stars and hot pixels on one side of the sky ring.
    let Sky {
        horizontal,
        vertical,
        levels,
        residual,
        signal,
        ..
    } = buffers;
    horizontal.clear();
    vertical.clear();
    for phase in &mut *levels {
        phase.clear();
    }
    residual.clear();
    signal.clear();
    signal.reserve(raw.len());
    for near in 0..2.min(side / 2) {
        let far = side - 1 - near;
        let baseline = (far - near) as f64;
        for k in 0..side {
            let delta = |a, b| (f64::from(raw[b]) - f64::from(raw[a])) / baseline;
            horizontal.push(delta(k * side + near, k * side + far));
            vertical.push(delta(near * side + k, far * side + k));
        }
    }
    let (slope_x, slope_y) = (median(horizontal), median(vertical));
    let phase = |x: usize, y: usize| if bayer { 2 * (y & 1) + (x & 1) } else { 0 };
    for (y, row) in raw.chunks_exact(side).enumerate() {
        let dy = y as f64 * slope_y;
        for (x, &code) in row.iter().enumerate() {
            let value = f64::from(code) - x as f64 * slope_x - dy;
            signal.push(value);
            if x.min(y).min(side - 1 - x).min(side - 1 - y) < 3 {
                levels[phase(x, y)].push(value);
            }
        }
    }
    let mut sky = [0.0; 4];
    for (index, samples) in levels.iter_mut().enumerate() {
        if !samples.is_empty() {
            let center = median(samples);
            sky[index] = center;
            residual.extend(samples.iter().map(|v| (v - center).abs()));
        }
    }
    if bayer {
        for (y, row) in signal.chunks_exact_mut(side).enumerate() {
            for (x, value) in row.iter_mut().enumerate() {
                *value -= sky[phase(x, y)];
            }
        }
    } else {
        for value in signal {
            *value -= sky[0];
        }
    }
    (1.4826 * median(residual)).max(0.5)
}

fn bayer_luma(signal: &[f64], side: usize, red_x: usize, red_y: usize, luma: &mut Vec<f64>) {
    luma.clear();
    luma.resize(signal.len(), 0.0);
    for y in 1..side - 1 {
        for x in 1..side - 1 {
            let i = y * side + x;
            let horizontal = 0.5 * (signal[i - 1] + signal[i + 1]);
            let vertical = 0.5 * (signal[i - side] + signal[i + side]);
            let diagonal = 0.25
                * (signal[i - side - 1]
                    + signal[i - side + 1]
                    + signal[i + side - 1]
                    + signal[i + side + 1]);
            let (r, g, b) = match ((x & 1) == red_x, (y & 1) == red_y) {
                (true, true) => (signal[i], (horizontal + vertical) * 0.5, diagonal),
                (false, false) => (diagonal, (horizontal + vertical) * 0.5, signal[i]),
                (false, true) => (horizontal, signal[i], vertical),
                (true, false) => (vertical, signal[i], horizontal),
            };
            luma[i] = r * 0.2126 + g * 0.7152 + b * 0.0722;
        }
    }
}

pub(super) fn measure(
    frame: &Frame,
    candidate: &Candidate,
    model: Option<psf::Model>,
    workspace: &mut Workspace,
) -> (Star, Option<psf::Estimate>) {
    let (x, y) = (candidate.x, candidate.y);
    let patch = Patch::load(frame, candidate, &mut workspace.sky);
    let n = patch.side;
    let sx = x - patch.left;
    let sy = y - patch.top;
    let core = || patch.neighborhood(sx, sy, 2);
    let peak_code = core().map(|i| patch.raw[i]).max().unwrap();
    let seed = core()
        .max_by(|&i, &j| patch.light[i].total_cmp(&patch.light[j]))
        .unwrap();
    let x = seed % n;
    let y = seed / n;
    let mut star = Star {
        x: (patch.left + x) as f64,
        y: (patch.top + y) as f64,
        region: frame.zone((patch.left + x) as f64, (patch.top + y) as f64),
        peak: frame.physical(peak_code),
        saturated: peak_code >= frame.white,
        ..Star::default()
    };
    if n < 13 || patch.limit(sx as f64, sy as f64) < 3.0 {
        return (star.reject("edge"), None);
    }
    let peak = patch.light[seed];
    if peak < 5.0 * patch.noise {
        return (star.reject("low_snr"), None);
    }
    let members = patch.component(seed, &mut workspace.visited, &mut workspace.indices);
    if members.len() < 5
        || (frame.is_bayer()
            && members.len() <= 9
            && members
                .iter()
                .all(|&i| patch.distance(i, x as f64, y as f64) < 1.5)
            // A single hot CFA site can illuminate nine interpolated samples.
            // Independent raw neighbours distinguish a sharp stellar core.
            && core().filter(|&i| patch.signal[i] > 5.0 * patch.noise).take(2).count() < 2)
    {
        return (star.reject("hot_pixel"), None);
    }
    if star.saturated {
        return (star.reject("saturated"), None);
    }

    let mut mass = 0.0;
    let mut mx = 0.0;
    let mut my = 0.0;
    for &i in members {
        let w = patch.light[i];
        mass += w;
        mx += w * (i % n) as f64;
        my += w * (i / n) as f64;
    }
    let (cx, cy) = (mx / mass, my / mass);
    let extent = members
        .iter()
        .map(|&i| patch.distance(i, cx, cy))
        .fold(0.0, f64::max);
    let radius = (extent + 1.5).ceil().max(3.0);
    if patch.blended(seed, radius + patch.distance(seed, cx, cy) + 1.0) {
        return (star.reject("blended"), None);
    }
    let guard = radius + if frame.is_bayer() { 1.0 } else { 0.0 };
    if patch.limit(cx, cy) < guard {
        return (star.reject(patch.edge_reason(frame, cx, cy, guard)), None);
    }

    // Keep signed, sky-subtracted samples inside a bounded aperture. Clamping
    // the negative sky residuals alone would inflate HFR on faint stars.
    let mut flux = 0.0;
    let mut wx = 0.0;
    let mut wy = 0.0;
    // The connected component has already provided the aperture radius.
    let aperture = &mut workspace.indices;
    aperture.clear();
    let mut max_code = peak_code;
    for i in patch.neighborhood(cx.round() as usize, cy.round() as usize, radius as usize) {
        if patch.distance(i, cx, cy) > radius {
            continue;
        }
        aperture.push(i);
        max_code = max_code.max(patch.raw[i]);
        let weight = patch.light[i];
        flux += weight;
        wx += (i % n) as f64 * weight;
        wy += (i / n) as f64 * weight;
    }
    star.peak = frame.physical(max_code);
    // RAW16 often transports left- or right-aligned ADC codes with no
    // useful VALIDBIT. Require a tied raw plateau at a plausible rail.
    // A smooth half-pixel Gaussian can have four identical maxima.
    let clipped = frame.at_adc_rail(max_code)
        && aperture
            .iter()
            .filter(|&&i| patch.raw[i] == max_code)
            .take(5)
            .count()
            == 5;
    if max_code >= frame.white || clipped {
        star.saturated = true;
        return (star.reject("saturated"), None);
    }
    if flux <= 7.0 * patch.noise * (aperture.len() as f64).sqrt() {
        return (star.reject("low_snr"), None);
    }
    let (cx, cy) = (wx / flux, wy / flux);
    if patch.limit(cx, cy) < radius - 0.5 {
        return (star.reject("aperture"), None);
    }
    let Some(hfr) = half_flux(&patch, aperture, cx, cy, flux) else {
        return (star.reject("aperture"), None);
    };
    // With strong defocus the sky ring itself can contain stellar wings.
    // Its inflated MAD then shrinks the connected component and can hide
    // clipping. Require space for a sky annulus well outside half flux
    // (2.8 HFR is about 3.3 sigma for a Gaussian) before trusting it.
    let required = 2.8 * hfr;
    if required > patch.limit(cx, cy) {
        return (
            star.reject(patch.edge_reason(frame, cx, cy, required)),
            None,
        );
    }
    star.x = patch.left as f64 + cx;
    star.y = patch.top as f64 + cy;
    star.region = frame.zone(star.x, star.y);
    star.hfr = Some(hfr);
    star.flux = Some(flux * frame.scale);
    if frame.is_bayer() && patch.undersampled_bayer(aperture, cx, cy, hfr) {
        // Keep the observed HFR, but do not fit an interpolation artifact.
        let fit = model.map(|_| psf::Estimate::rejected(star.point(), "undersampled"));
        return (star, fit);
    }
    star.fwhm = radial_width(&patch, cx, cy, radius, seed);
    star.measure_shape(&patch, aperture, cx, cy, flux);
    let fit = model.map(|model| {
        psf::fit(
            model,
            star.point(),
            psf::Samples {
                pixels: patch.light,
                indices: aperture,
                side: n,
                center: (cx, cy),
                peak,
                axes: star.major.zip(star.minor),
                noise: patch.noise,
            },
        )
    });
    (star, fit)
}

fn half_flux(patch: &Patch, aperture: &[usize], cx: f64, cy: f64, flux: f64) -> Option<f64> {
    // Distribute each detector pixel over its finite area. Sampling only its
    // center produces steps in the growth curve as the star crosses a pixel.
    let mut rings = [0.0; (2 * HALF + 1) * RINGS_PER_PIXEL];
    for &i in aperture {
        let x = (i % patch.side) as f64 - cx;
        let y = (i / patch.side) as f64 - cy;
        let weight = patch.light[i] / 16.0;
        for u in SUB {
            for v in SUB {
                let r2 = (x + u) * (x + u) + (y + v) * (y + v);
                let index = (r2.sqrt() * RINGS_PER_PIXEL as f64) as usize;
                *rings.get_mut(index)? += weight;
            }
        }
    }
    let half = flux * 0.5;
    let mut sum = 0.0;
    let mut radius = None;
    for (i, weight) in rings.into_iter().enumerate() {
        if radius.is_none() && sum + weight >= half && weight > 0.0 {
            let f = (half - sum) / weight;
            radius = Some((i as f64 + f) / RINGS_PER_PIXEL as f64);
        }
        sum += weight;
        // A substantial recrossing means the sky or source isolation failed.
        if radius.is_some() && sum < half - 0.02 * flux {
            return None;
        }
    }
    radius
}

impl Star {
    fn measure_shape(&mut self, patch: &Patch, aperture: &[usize], cx: f64, cy: f64, flux: f64) {
        let (mut xx, mut xy, mut yy) = (0.0, 0.0, 0.0);
        for &i in aperture {
            let w = patch.light[i];
            let dx = (i % patch.side) as f64 - cx;
            let dy = (i / patch.side) as f64 - cy;
            xx += w * dx * dx;
            xy += w * dx * dy;
            yy += w * dy * dy;
        }
        let split = (xx - yy).hypot(2.0 * xy);
        let major = (xx + yy + split) / (2.0 * flux);
        let minor = (xx + yy - split) / (2.0 * flux);
        if minor <= 0.0 || !major.is_finite() {
            return;
        }
        // Axes are RMS widths, not fitted FWHM. Image y increases downwards.
        self.major = Some(major.sqrt());
        self.minor = Some(minor.sqrt());
        let e = (1.0 - minor / major).max(0.0).sqrt();
        self.eccentricity = Some(e);
        if e >= 0.2 {
            self.angle =
                Some((0.5 * (2.0 * xy).atan2(xx - yy).to_degrees()).rem_euclid(180.0) % 180.0);
        }
    }
}

fn radial_width(patch: &Patch, cx: f64, cy: f64, radius: f64, seed: usize) -> Option<f64> {
    // Average the linear profile uniformly in azimuth. Use a subpixel radial
    // step and verify the first half-height crossing persists on the next ring.
    const DIRECTIONS: usize = 24;
    const STEP: f64 = 0.25;
    static UNIT: std::sync::LazyLock<[(f64, f64); DIRECTIONS]> = std::sync::LazyLock::new(|| {
        std::array::from_fn(|i| (std::f64::consts::TAU * i as f64 / DIRECTIONS as f64).sin_cos())
    });
    let n = patch.side;
    let peak = patch.light[seed];
    if peak < 8.0 * patch.noise {
        return None;
    }
    // A tied maximum can put the seed at a corner of a flat top. Check
    // the 3x3 support of each adjacent peak pixel. A 2x2 subpixel tie or
    // a thin trail still has at most four peak pixels in any such window.
    let at_peak = |&i: &usize| (patch.light[i] - peak).abs() < 0.5;
    for i in patch.neighborhood(seed % n, seed / n, 1).filter(at_peak) {
        if patch.neighborhood(i % n, i / n, 1).filter(at_peak).count() > 4 {
            return None;
        }
    }
    let interpolate = |x: f64, y: f64| {
        let a = x.floor() as usize;
        let b = y.floor() as usize;
        let (dx, dy) = (x - a as f64, y - b as f64);
        let blend = |i: usize| patch.light[i] * (1.0 - dx) + patch.light[i + 1] * dx;
        blend(b * n + a) * (1.0 - dy) + blend((b + 1) * n + a) * dy
    };
    let center = interpolate(cx, cy);
    if center < 0.75 * peak {
        return None;
    }
    let profile = |r: f64| {
        UNIT.iter()
            .map(|&(u, v)| interpolate(cx + r * u, cy + r * v))
            .sum::<f64>()
            / DIRECTIONS as f64
    };
    let half = center / 2.0;
    let mut previous = center;
    let limit = radius.min(patch.limit(cx, cy) - STEP);
    let mut r = STEP;
    while r + STEP < limit {
        let current = profile(r);
        if current <= half {
            let crossing = r - STEP + STEP * (previous - half) / (previous - current);
            return (crossing >= 1.1 && profile(r + STEP) < half).then_some(2.0 * crossing);
        }
        previous = current;
        r += STEP;
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_reused_patch_has_no_previous_sky_phase_or_component() {
        fn run(
            work: &mut Workspace,
            side: usize,
            phase: Option<(usize, usize)>,
            seed: usize,
        ) -> (Vec<f64>, f64, Vec<usize>) {
            let mut raw: Vec<_> = (0..side * side)
                .map(|i| (250 + (i * 13 + seed) % 31) as u16)
                .collect();
            let core = raw.len() / 2;
            for (i, value) in raw[core - 2..=core + 2].iter_mut().enumerate() {
                *value += ((1000 + (i + core - 2) * seed) % 10_000) as u16;
            }
            let noise = subtract_sky(&raw, side, phase.is_some(), &mut work.sky);
            let light = if let Some((x, y)) = phase {
                bayer_luma(&work.sky.signal, side, x, y, &mut work.sky.luma);
                &work.sky.luma
            } else {
                &work.sky.signal
            };
            let patch = Patch {
                left: 0,
                top: 0,
                side,
                raw: &raw,
                signal: light,
                light,
                noise,
            };
            let indices = patch.component(core, &mut work.visited, &mut work.indices);
            (light.to_vec(), noise, indices.to_vec())
        }
        let mut work = Workspace::default();
        for (seed, (size, phase)) in [
            (45, Some((0, 1))),
            (45, None),
            (19, Some((1, 0))),
            (45, Some((1, 1))),
            (13, None),
            (45, Some((0, 0))),
        ]
        .into_iter()
        .enumerate()
        {
            assert_eq!(
                run(&mut work, size, phase, seed),
                run(&mut Workspace::default(), size, phase, seed)
            );
        }
    }
}
