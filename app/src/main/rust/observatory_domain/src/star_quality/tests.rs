use super::*;
use std::fs;
use std::path::PathBuf;
use std::sync::atomic::AtomicUsize;

struct Fixture(PathBuf);

impl Fixture {
    fn new(bytes: &[u8]) -> Self {
        static SERIAL: AtomicUsize = AtomicUsize::new(0);
        let root = PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("target/star_quality");
        fs::create_dir_all(&root).unwrap();
        let path = root.join(format!(
            "frame-{}-{}.raw",
            std::process::id(),
            SERIAL.fetch_add(1, Ordering::Relaxed)
        ));
        fs::write(&path, bytes).unwrap();
        Self(path)
    }

    fn input(&self, width: usize, height: usize) -> Value {
        json!({"path": self.0, "width": width, "height": height, "dataOffset": 0,
            "bitpix": 16, "validBits":16, "encoding":"raw_le", "cfa":"MONO", "details":true})
    }

    fn measure(data: &[u16], width: usize) -> Value {
        let file = Self::new(&le(data));
        dispatch(&file.input(width, data.len() / width))
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

fn dispatch(input: &Value) -> Value {
    crate::dispatch("starQuality.measureFits", input).unwrap()
}

fn le(data: &[u16]) -> Vec<u8> {
    data.iter().flat_map(|s| s.to_le_bytes()).collect()
}

fn star(data: &mut [u16], width: usize, center: (f64, f64), sigma: f64, peak: f64) {
    let (cx, cy) = center;
    let height = data.len() / width;
    let r = (sigma * 5.0).ceil() as usize;
    for y in (cy as usize).saturating_sub(r)..=(cy as usize + r).min(height - 1) {
        for x in (cx as usize).saturating_sub(r)..=(cx as usize + r).min(width - 1) {
            let d2 = (x as f64 - cx).powi(2) + (y as f64 - cy).powi(2);
            let signal = peak * (-0.5 * d2 / (sigma * sigma)).exp();
            let value = &mut data[y * width + x];
            *value = value.saturating_add(signal.round() as u16);
        }
    }
}

fn nine(center: f64, outer: f64, brightest: usize) -> Vec<u16> {
    let mut frame = vec![250; 320 * 320];
    for i in 0..9 {
        let xy = (60.0 + 100.0 * (i % 3) as f64, 60.0 + 100.0 * (i / 3) as f64);
        star(
            &mut frame,
            320,
            xy,
            if i == 4 { center } else { outer },
            if i == brightest { 24_000.0 } else { 12_000.0 },
        );
    }
    frame
}

#[test]
fn field_median_follows_the_eight_stars_not_the_brightest() {
    for brightest in [0, 4, 8] {
        let mut radii = Vec::new();
        for (center, outer) in [(1.4, 1.4), (1.4, 3.0), (3.0, 1.4)] {
            let value = Fixture::measure(&nine(center, outer, brightest), 320);
            assert_eq!(value["status"], "valid", "{value}");
            assert_eq!(value["detected"], 9);
            assert_eq!(value["sampled"], 9);
            assert_eq!(value["validStars"], 9);
            assert_eq!(value["coverage"], 9);
            radii.push(value["hfr"].as_f64().unwrap());
        }
        assert!(radii[1] > radii[0] * 1.85, "{radii:?}");
        assert!((radii[2] - radii[0]).abs() < 0.02, "{radii:?}");
        eprintln!("brightest={brightest} HFR={radii:?}");
    }
}

#[test]
fn blank_single_and_one_zone_are_not_field_measurements() {
    let mut image = vec![250; 320 * 320];
    let blank = Fixture::measure(&image, 320);
    assert_eq!(blank["reason"], "no_stars");
    assert_eq!(blank["validStars"], 0);
    assert!(blank["hfr"].is_null());
    star(&mut image, 320, (40.0, 40.0), 2.0, 4000.0);
    let single = Fixture::measure(&image, 320);
    assert_eq!(single["reason"], "insufficient_stars");
    assert_eq!(single["validStars"], 1);
    assert!(single["stars"][0]["hfr"].is_number());
    assert!(single["hfr"].is_null());
    for xy in [(40.0, 80.0), (80.0, 80.0)] {
        star(&mut image, 320, xy, 2.0, 4000.0);
    }
    let one_zone = Fixture::measure(&image, 320);
    assert_eq!(one_zone["reason"], "insufficient_coverage", "{one_zone}");
    assert_eq!(one_zone["validStars"], 3);
    assert!(one_zone["hfr"].is_null());
}

#[test]
fn hot_saturated_clipped_and_blended_are_distinct() {
    let mut image = vec![250; 320 * 320];
    image[60 * 320 + 60] = 26_000;
    star(&mut image, 320, (160.0, 60.0), 2.0, 90_000.0);
    star(&mut image, 320, (319.0, 60.0), 2.0, 10_000.0);
    for x in [60.0, 67.0] {
        star(&mut image, 320, (x, 160.0), 1.8, 17_000.0);
    }
    let value = Fixture::measure(&image, 320);
    for reason in ["hot_pixel", "saturated", "edge", "blended"] {
        assert!(
            value["rejected"][reason].as_u64().unwrap() > 0,
            "{reason} {value}"
        );
    }
    assert_eq!(value["validStars"], 0, "{value}");
    assert!(value["hfr"].is_null());
}

#[test]
fn raw_and_fits_encodings_are_equivalent_and_validate_metadata() {
    let image = nine(2.2, 2.0, 4);
    let raw = Fixture::measure(&image, 320);
    let be = Fixture::new(
        &image
            .iter()
            .flat_map(|s| s.to_be_bytes())
            .collect::<Vec<_>>(),
    );
    let mut input = be.input(320, 320);
    input["encoding"] = json!("raw_be");
    assert_eq!(dispatch(&input), raw);
    let mut bytes = vec![b' '; 2880];
    bytes.extend(image.iter().flat_map(|s| (s ^ 0x8000).to_be_bytes()));
    let fits = Fixture::new(&bytes);
    let mut input = fits.input(320, 320);
    input["encoding"] = json!("fits");
    input["dataOffset"] = json!(2880);
    input["bzero"] = json!(32768);
    assert_eq!(dispatch(&input), raw);
    input["bscale"] = json!(2.0);
    input["bzero"] = json!(65_536);
    let scaled = dispatch(&input);
    assert_eq!(scaled["hfr"], raw["hfr"]);
    assert_eq!(
        scaled["stars"][0]["flux"].as_f64().unwrap(),
        raw["stars"][0]["flux"].as_f64().unwrap() * 2.0
    );
    for (key, bad) in [
        ("width", json!(-1)),
        ("height", json!(0)),
        ("cfa", json!("????")),
        ("dataOffset", json!(u64::MAX)),
        ("bitpix", json!(-32)),
        ("bscale", json!(0)),
        ("channels", json!(3)),
        ("validBits", Value::Null),
        ("alignment", json!("left")),
    ] {
        let mut invalid = input.clone();
        invalid[key] = bad;
        let result = dispatch(&invalid);
        assert_eq!(result["status"], "unmeasurable", "{key} {result}");
        assert!(result["hfr"].is_null());
    }
    input["height"] = json!(321);
    assert_eq!(dispatch(&input)["reason"], "truncated");
}

#[test]
fn timeout_and_cancel_discard_all_samples_and_release_the_ticket() {
    let input = json!({"cancelToken": 85981001});
    let budget = Budget::new(&input).unwrap();
    assert!(Budget::new(&input).is_err());
    assert_eq!(crate::dispatch("starQuality.cancel", &input).unwrap(), true);
    assert_eq!(budget.check(), Err("cancelled"));
    drop(budget);
    assert_eq!(
        crate::dispatch("starQuality.cancel", &input).unwrap(),
        false
    );
    assert_eq!(
        dispatch(&json!({"precise":true,"model":"unknown"}))["reason"],
        "unsupported_method"
    );
    let expired = dispatch(&json!({"timeoutMs": 0, "cancelToken":85981001}));
    assert_eq!(expired["status"], "timeout");
    assert!(expired["hfr"].is_null());
    assert_eq!(expired["sampled"], 0);
}

#[test]
fn all_bayer_patterns_and_shifted_roi_have_native_pixel_coordinates() {
    let mono = nine(2.0, 2.0, 0);
    let reference = Fixture::measure(&mono, 320)["hfr"].as_f64().unwrap();
    for (cfa, rx, ry) in [
        ("RGGB", 0, 0),
        ("GRBG", 1, 0),
        ("GBRG", 0, 1),
        ("BGGR", 1, 1),
    ] {
        for (dx, dy) in [(0, 0), (1, 0), (0, 1), (1, 1)] {
            let level = |i: usize| ((i % 2) ^ rx ^ dx) + 2 * ((i / 320 % 2) ^ ry ^ dy);
            let mut raw: Vec<_> = mono
                .iter()
                .enumerate()
                .map(|(i, v)| {
                    let p = level(i);
                    [173, 290, 275, 50][p] + (((v - 250) as f64 * [1.2, 1.0, 1.0, 0.8][p]) as u16)
                })
                .collect();
            raw[35 * 320 + 25] = 42_000;
            let fixture = Fixture::new(&le(&raw));
            let mut input = fixture.input(320, 320);
            input["cfa"] = json!(cfa);
            input["xPhase"] = json!(dx);
            input["yPhase"] = json!(dy);
            let value = dispatch(&input);
            assert_eq!(value["validStars"], 9, "{cfa}/{dx}/{dy} {value}");
            assert_eq!(value["rejected"]["hot_pixel"], 1, "{cfa}/{dx}/{dy} {value}");
            assert!((value["hfr"].as_f64().unwrap() - reference).abs() < 0.18);
            let center = value["stars"]
                .as_array()
                .unwrap()
                .iter()
                .find(|s| s["region"] == 4)
                .unwrap();
            assert!((center["x"].as_f64().unwrap() - 160.0).abs() < 0.02);
            assert!((center["y"].as_f64().unwrap() - 160.0).abs() < 0.02);
        }
    }
}

#[test]
fn strip_boundaries_and_zone_budget_do_not_duplicate_sources() {
    let w = 601;
    let mut data = vec![300; w * 601];
    for row in 0..4 {
        for col in 0..4 {
            star(
                &mut data,
                w,
                (32.0 + 42.0 * col as f64, 42.0 + 42.0 * row as f64),
                2.0,
                20_000.0,
            );
        }
    }
    for y in [127.0, 256.0, 383.0, 512.0] {
        star(&mut data, w, (256.0, y), 2.0, 14_000.0);
    }
    let value = Fixture::measure(&data, w);
    assert_eq!(value["detected"], 20, "{value}");
    assert_eq!(value["validStars"], 12);
    assert_eq!(value["sampled"], 12);
    assert_eq!(value["coverage"], 4);
}

#[test]
fn sensor_depth_sets_clipping_and_phase_offsets_are_not_stars() {
    let mut bytes = vec![24_u8; 320 * 320];
    for (i, v) in bytes.iter_mut().enumerate() {
        *v = [24, 30, 30, 19][(i % 2) + 2 * (i / 320 % 2)];
    }
    let file = Fixture::new(&bytes);
    let mut input = file.input(320, 320);
    input["cfa"] = json!("RGGB");
    input["validBits"] = json!(8);
    input["bitpix"] = json!(8);
    let result = dispatch(&input);
    assert_eq!(result["detected"], 0);
    assert!(result["hfr"].is_null());

    let mut image = vec![200_u16; 320 * 320];
    star(&mut image, 320, (70.0, 80.0), 2.0, 5_000.0);
    for pixel in &mut image {
        *pixel = (*pixel).min(4_095);
    }
    let file = Fixture::new(&le(&image));
    let mut input = file.input(320, 320);
    input["validBits"] = json!(12);
    let result = dispatch(&input);
    assert_eq!(result["rejected"]["saturated"], 1, "{result}");
    assert_eq!(result["validStars"], 0);
    image[0] = 4096;
    let out_of_range = Fixture::new(&le(&image));
    input["path"] = json!(out_of_range.0);
    assert_eq!(dispatch(&input)["reason"], "invalid_samples");
}

#[test]
fn recorded_imx585() {
    use std::io::Read;
    let gz = include_bytes!("../../../../../test/resources/guide/imx585-field.raw8.gz");
    let mut image = Vec::with_capacity(1024 * 768);
    flate2::read::GzDecoder::new(&gz[..])
        .read_to_end(&mut image)
        .unwrap();
    assert_eq!(image.len(), 1024 * 768);
    let file = Fixture::new(&image);
    let value = dispatch(
        &json!({"path":file.0,"dataOffset":0,"width":1024,"height":768,
        "encoding":"raw_le","cfa":"RGGB","bitpix":8,"validBits":8,"details":true}),
    );
    let mut fields = value.clone();
    fields.as_object_mut().unwrap().remove("stars");
    fields.as_object_mut().unwrap().remove("regions");
    fields.as_object_mut().unwrap().remove("distribution");
    eprintln!("IMX585 {fields}");
    assert_eq!(value["status"], "valid");
    assert!(value["rejected"]["saturated"].as_u64().unwrap() > 0);
    assert!(value["rejected"]["edge"].as_u64().unwrap() > 0);
    assert_eq!(value["coverage"], 9);
    let mut accepted: Vec<(f64, f64)> = Vec::new();
    for star in value["stars"].as_array().unwrap() {
        if star["hfr"].is_number() {
            assert_eq!(star["saturated"], false);
            assert!(star["peak"].as_f64().unwrap() < 255.0);
            let (x, y) = (star["x"].as_f64().unwrap(), star["y"].as_f64().unwrap());
            assert!(accepted.iter().all(|&(a, b)| (a - x).hypot(b - y) >= 1.5));
            accepted.push((x, y));
        }
    }
}

// Generate a field a row at a time so the fixture itself never holds a full
// image in memory. It contains 216 isolated stars (24 per zone), deterministic
// background noise, unequal CFA sky levels and an unsigned-16 FITS data block.
fn benchmark_input(width: usize, height: usize) -> (Fixture, Value) {
    use std::io::Write;
    let fixture = Fixture::new(&[]);
    let mut writer = std::io::BufWriter::new(fs::File::create(&fixture.0).unwrap());
    let mut header = [b' '; 2880];
    for (card, key) in [
        "SIMPLE  =                    T",
        "BITPIX  =                   16",
        "NAXIS   =                    2",
        &format!("NAXIS1  = {width:>20}"),
        &format!("NAXIS2  = {height:>20}"),
        "BZERO   =                32768",
        "VALIDBIT=                   16",
        "BAYERPAT= 'RGGB'",
        "END",
    ]
    .into_iter()
    .enumerate()
    {
        header[card * 80..card * 80 + key.len()].copy_from_slice(key.as_bytes());
    }
    writer.write_all(&header).unwrap();
    let mut line = vec![0_u8; width * 2];
    let mut state = 0x55aa_55aa_u32;
    for y in 0..height {
        for x in 0..width {
            state = state.wrapping_mul(1664525).wrapping_add(1013904223);
            let noise = (state >> 26) as u16;
            let level = [320, 404, 408, 268][(x & 1) + 2 * (y & 1)] + noise;
            line[2 * x..2 * x + 2].copy_from_slice(&(level ^ 0x8000).to_be_bytes());
        }
        for row in 0..12 {
            let cy = (2 * row + 1) * height / 24;
            if cy.abs_diff(y) > 16 {
                continue;
            }
            for col in 0..18 {
                let cx = (2 * col + 1) * width / 36;
                let sigma = 1.7 + ((row + col) % 8) as f64 / 5.0;
                for x in cx - 16..=cx + 16 {
                    let p = 2 * x;
                    let sky = u16::from_be_bytes([line[p], line[p + 1]]) ^ 0x8000;
                    let d2 = (cx.abs_diff(x).pow(2) + cy.abs_diff(y).pow(2)) as f64;
                    let light = 16_000.0 * (-0.5 * d2 / sigma.powi(2)).exp();
                    let code = (sky + light.round() as u16) ^ 0x8000;
                    line[p..p + 2].copy_from_slice(&code.to_be_bytes());
                }
            }
        }
        writer.write_all(&line).unwrap();
    }
    let padding = (2880 - (width * height * 2) % 2880) % 2880;
    writer.write_all(&vec![0; padding]).unwrap();
    writer.flush().unwrap();
    let input = json!({"path":fixture.0, "width":width, "height":height, "bitpix":16,
        "validBits":16,"dataOffset":2880,"bzero":32768,"cfa":"RGGB"});
    (fixture, input)
}

#[test]
fn full_frame_scan_buffers_stay_bounded() {
    for (w, h) in [(4000, 3000), (6000, 4000)] {
        assert!(source::peak_scan_buffers(w, h, 2) < 4 * 1024 * 1024);
    }
}

// cargo test --release star_quality::tests::benchmark_full_frames -- --ignored --nocapture --test-threads=1
// First observation is a first call on a newly written file; the OS cache is not flushed.
#[test]
#[ignore = "large deterministic release benchmark"]
fn benchmark_full_frames() {
    for (w, h) in [(4000, 3000), (6000, 4000)] {
        let (_file, input) = benchmark_input(w, h);
        let bound = source::peak_scan_buffers(w, h, 2);
        eprintln!(
            "{w}x{h} peak scan buffers <= {bound} B ({:.3} MiB), excluding allocator overhead",
            bound as f64 / (1024.0 * 1024.0)
        );
        assert!(bound < 4 * 1024 * 1024);
        let mut samples = Vec::new();
        let mut first = 0.0;
        for i in 0..24 {
            let start = Instant::now();
            let value = dispatch(&input);
            let millis = start.elapsed().as_secs_f64() * 1e3;
            if i == 0 {
                first = millis;
                eprintln!("{w}x{h} {value}");
            } else if i >= 4 {
                samples.push(millis);
            }
            assert_eq!(value["status"], "valid");
            assert_eq!(value["coverage"], 9);
            assert_eq!(value["validStars"], 72);
            assert!(value["detected"].as_u64().unwrap() >= 216);
            assert!(value.get("stars").is_none());
        }
        samples.sort_by(f64::total_cmp);
        let p50 = 0.5 * (samples[9] + samples[10]);
        eprintln!(
            "{w}x{h} first={first:.3} ms n={} p50={p50:.3} ms p95={:.3} ms max={:.3} ms",
            samples.len(),
            samples[18],
            samples[19]
        );
    }
}

fn integrated_star(major: f64, minor: f64, angle: f64, dx: f64, dy: f64) -> Vec<u16> {
    let mut image = vec![0; 128 * 128];
    let (sin, cos) = angle.to_radians().sin_cos();
    for y in 0..128 {
        for x in 0..128 {
            let mut sum = 0.0;
            for u in 0..5 {
                for v in 0..5 {
                    let fx = x as f64 - 64.0 - dx + (u as f64 - 2.0) / 5.0;
                    let fy = y as f64 - 64.0 - dy + (v as f64 - 2.0) / 5.0;
                    let a = (fx * cos + fy * sin) / major;
                    let b = (-fx * sin + fy * cos) / minor;
                    sum += (-0.5 * (a * a + b * b)).exp();
                }
            }
            // Include a linear background ramp in both directions.
            image[y * 128 + x] =
                (200.0 + x as f64 * 2.0 + y as f64 + 20_000.0 * sum / 25.0).round() as u16;
        }
    }
    image
}

#[test]
fn integrated_gaussians_have_accurate_hfr_and_independent_radial_fwhm() {
    let mut hfr_errors = Vec::new();
    let mut width_errors = Vec::new();
    for sigma in [2.0, 2.5, 3.0, 3.5, 4.0] {
        for (dx, dy) in [
            (0.0, 0.0),
            (0.15, 0.3),
            (0.35, 0.7),
            (0.5, 0.5),
            (0.95, 0.2),
        ] {
            let data = integrated_star(sigma, sigma, 0.0, dx, dy);
            let result = Fixture::measure(&data, 128);
            assert_eq!(result["validStars"], 1, "{sigma} {dx} {dy} {result}");
            let s = &result["stars"][0];
            let hfr = s["hfr"].as_f64().unwrap();
            let fwhm = s["fwhm"].as_f64().unwrap();
            let reference = sigma * (2.0 * std::f64::consts::LN_2).sqrt();
            let hfr_error = (hfr / reference - 1.0).abs();
            let width_error = (fwhm / (2.0 * reference) - 1.0).abs();
            assert!(hfr_error <= 0.05, "HFR {hfr} ref={reference}");
            assert!(width_error <= 0.10, "FWHM {fwhm} ref={reference}");
            assert!(s["eccentricity"].as_f64().unwrap() < 0.05);
            assert!(s["angleDeg"].is_null());
            assert!((s["x"].as_f64().unwrap() - 64.0 - dx).abs() < 0.02);
            assert!((s["y"].as_f64().unwrap() - 64.0 - dy).abs() < 0.02);
            hfr_errors.push(hfr_error);
            width_errors.push(width_error);
        }
    }
    eprintln!(
        "integrated Gaussian n={} HFR median={:.3}% max={:.3}%, FWHM median={:.3}% max={:.3}%",
        hfr_errors.len(),
        100.0 * median(&mut hfr_errors),
        100.0 * hfr_errors.iter().copied().fold(0.0, f64::max),
        100.0 * median(&mut width_errors),
        100.0 * width_errors.iter().copied().fold(0.0, f64::max)
    );
}

#[test]
fn ellipse_axes_have_image_orientation_and_do_not_reject_stretched_stars() {
    for angle in [0.0, 1.0, 30.0, 45.0, 80.0, 90.0, 125.0, 179.0] {
        let data = integrated_star(4.0, 2.0, angle, 0.32, 0.86);
        let result = Fixture::measure(&data, 128);
        assert_eq!(result["validStars"], 1, "{result}");
        let s = &result["stars"][0];
        let e = s["eccentricity"].as_f64().unwrap();
        assert!((e - 0.8660254).abs() < 0.05, "{s}");
        let error = (s["angleDeg"].as_f64().unwrap() - angle).abs();
        assert!(error.min(180.0 - error) < 1.0, "{angle} {s}");
        assert!((s["major"].as_f64().unwrap() - 4.0).abs() < 0.15);
        assert!((s["minor"].as_f64().unwrap() - 2.0).abs() < 0.15);
    }
}

#[test]
fn radial_fwhm_rejects_flat_tops_but_keeps_half_pixel_gaussians() {
    let mut flat = vec![250; 320 * 320];
    let mut gaussian = flat.clone();
    for c in [60, 161, 260] {
        for y in c - 1..=c + 1 {
            for x in c - 1..=c + 1 {
                flat[y * 320 + x] = 12_000;
            }
        }
        let center = c as f64 + 0.5;
        star(&mut gaussian, 320, (center, center), 2.0, 12_000.0);
    }

    let report = Fixture::measure(&flat, 320);
    assert_eq!(report["validStars"], 3);
    assert!(report["hfr"].is_number());
    assert_eq!(report["fwhmCount"], 0, "{report}");
    assert!(report["fwhm"].is_null());
    for source in report["stars"].as_array().unwrap() {
        assert!(source["fwhm"].is_null());
        assert_eq!(source["saturated"], false);
    }

    let report = Fixture::measure(&gaussian, 320);
    assert_eq!(report["fwhmCount"], 3, "{report}");
    let expected = 4.0 * (2.0 * std::f64::consts::LN_2).sqrt();
    for source in report["stars"].as_array().unwrap() {
        assert!((source["fwhm"].as_f64().unwrap() / expected - 1.0).abs() < 0.10);
    }
}

#[test]
fn region_denominators_are_independent_and_sparse_regions_do_not_borrow() {
    let mut data = nine(2.0, 2.0, 4);
    star(&mut data, 320, (130.0, 130.0), 2.3, 10_000.0);
    star(&mut data, 320, (190.0, 190.0), 2.4, 10_000.0);
    // Flatten one core well below sensor clipping. It keeps flux and
    // moment estimates but cannot supply a radial half-maximum estimate.
    for y in 128..=132 {
        for x in 128..=132 {
            data[y * 320 + x] = 10_250;
        }
    }
    let value = Fixture::measure(&data, 320);
    assert_eq!(value["validStars"], 11, "{value}");
    assert_eq!(value["fwhmCount"], 10);
    assert_eq!(value["regions"][4]["validStars"], 3);
    assert_eq!(value["regions"][4]["fwhmCount"], 2);
    assert!(value["regions"][4]["hfr"].is_number());
    assert!(value["regions"][4]["fwhm"].is_null());
    for i in [0, 1, 2, 3, 5, 6, 7, 8] {
        assert_eq!(value["regions"][i]["index"], i);
        assert_eq!(value["regions"][i]["validStars"], 1);
        assert!(value["regions"][i]["hfr"].is_null());
    }
}

#[test]
fn a_moffat_profile_has_distinct_half_flux_and_radial_width() {
    let alpha = 5.2_f64;
    let mut pixels = vec![0_u16; 129 * 129];
    for (i, p) in pixels.iter_mut().enumerate() {
        let r2 = (i % 129).abs_diff(64).pow(2) + (i / 129).abs_diff(64).pow(2);
        *p = (120.0 + 16_000.0 / (1.0 + r2 as f64 / alpha.powi(2)).powi(4)).round() as u16;
    }
    let result = Fixture::measure(&pixels, 129);
    let first = &result["stars"][0];
    let hfr = first["hfr"].as_f64().unwrap();
    let width = first["fwhm"].as_f64().unwrap();
    let expected_radius = alpha * (2.0_f64.powf(1.0 / 3.0) - 1.0).sqrt();
    let expected_width = 2.0 * alpha * (2.0_f64.powf(0.25) - 1.0).sqrt();
    assert!((hfr / expected_radius - 1.0).abs() < 0.05);
    assert!((width / expected_width - 1.0).abs() < 0.10);
    assert!((width - 2.0 * hfr).abs() > 0.3);
}

#[test]
fn comet_wings_trailing_and_under_sampled_stars_keep_reliable_metrics_only() {
    let mut image = vec![240; 321 * 321];
    star(&mut image, 321, (60.0, 65.0), 2.0, 13_000.0);
    star(&mut image, 321, (64.0, 65.0), 3.5, 2_000.0);
    for x in 150..=166 {
        star(&mut image, 321, (x as f64, 160.0), 1.7, 2_000.0);
    }
    star(&mut image, 321, (255.0, 260.0), 0.74, 12_000.0);
    let value = Fixture::measure(&image, 321);
    assert_eq!(value["validStars"], 3, "{value}");
    assert!(value["stars"][1]["eccentricity"].as_f64().unwrap() > 0.9);
    assert!(value["stars"][2]["fwhm"].is_null());
    assert_eq!(value["fwhmCount"], 2);
    assert!(value["fwhm"].is_null());
}

#[test]
fn odd_edges_and_tiny_geometry_never_escape_the_band() {
    for (width, height) in [
        (4, 4),
        (4, 88),
        (17, 19),
        (45, 45),
        (127, 101),
        (129, 259),
        (621, 855),
    ] {
        let mut data = vec![22; width * height];
        for (x, y) in [(0, 0), (width - 1, height - 1), (width / 2, height / 2)] {
            data[y * width + x] = 50_000;
        }
        let result = Fixture::measure(&data, width);
        assert_eq!(result["validStars"], 0);
        assert!(result["hfr"].is_null());
    }
}

#[test]
fn signed_bayer_origins_use_the_same_phase_as_positive_offsets() {
    let mut input = json!({"width": 32, "height": 32, "dataOffset": 2880,
        "bitpix": 16, "validBits": 12, "bzero": 32768, "cfa":"RGGB",
        "xPhase": -1, "yPhase": -2});
    assert_eq!(Frame::parse(&input).unwrap().red, Some((1, 0)));
    input["xPhase"] = json!(1);
    input["yPhase"] = json!(0);
    assert_eq!(Frame::parse(&input).unwrap().red, Some((1, 0)));
    input["yPhase"] = json!(-0.5);
    assert!(Frame::parse(&input).is_err());
}

#[test]
fn source_change_detection_and_scalar_validation() {
    let image = nine(2.0, 2.0, 4);
    let file = Fixture::new(&le(&image));
    let mut input = file.input(320, 320);
    let frame = source::FileSource::open(&input).unwrap();
    fs::write(&file.0, [0; 32]).unwrap();
    assert_eq!(frame.verify(), Err("source_changed"));
    for (k, v) in [
        ("bscale", json!(1e302)),
        ("bitpix", json!(10)),
        ("validBits", json!(0)),
        ("encoding", json!("fits")),
        ("dataOffset", json!(-1)),
        ("path", json!("relative.raw")),
        ("xPhase", json!(0.1)),
        ("rotation", json!(45)),
        ("flipH", json!(1)),
        ("flipV", json!("true")),
        ("width", json!(1_u64 << 60)),
    ] {
        let mut attempt = input.clone();
        attempt[k] = v;
        assert_eq!(dispatch(&attempt)["status"], "unmeasurable");
    }
    input.as_object_mut().unwrap().remove("cfa");
    assert_eq!(dispatch(&input)["reason"], "invalid_metadata");
}

fn oval_field(model: &str, angle: f64) -> (Vec<u16>, f64, f64) {
    let mut image = vec![240_u16; 384 * 384];
    let (major, minor): (f64, f64) = if model == "gaussian" {
        (4.0, 2.0)
    } else {
        (6.0, 3.0)
    };
    let (s, c) = angle.to_radians().sin_cos();
    let factor = if model == "gaussian" {
        (2.0 * std::f64::consts::LN_2).sqrt()
    } else {
        (2.0_f64.powf(0.25) - 1.0).sqrt()
    };
    for row in 0..3 {
        for col in 0..3 {
            let cx = 64 + col * 128;
            let cy = 64 + row * 128;
            for y in cy - 32..=cy + 32 {
                for x in cx - 32..=cx + 32 {
                    let u = x as f64 - cx as f64 - 0.38;
                    let v = y as f64 - cy as f64 - 0.17;
                    let q = ((u * c + v * s) / major).powi(2) + ((-u * s + v * c) / minor).powi(2);
                    let profile = if model == "gaussian" {
                        (-0.5 * q).exp()
                    } else {
                        (1.0 + q).powi(-4)
                    };
                    image[y * 384 + x] += (profile * 22_000.0).round() as u16;
                }
            }
        }
    }
    (image, 2.0 * major * factor, 2.0 * minor * factor)
}

#[test]
fn optional_elliptical_fits_recover_axes_and_leave_quick_results_identical() {
    for model in ["gaussian", "moffat4"] {
        let (data, major, minor) = oval_field(model, 37.0);
        let fixture = Fixture::new(&le(&data));
        let mut input = fixture.input(384, 384);
        let quick = dispatch(&input);
        assert!(quick.get("psf").is_none());
        input["precise"] = json!(true);
        input["model"] = json!(model);
        let mut precise = dispatch(&input);
        let fits = precise.as_object_mut().unwrap().remove("psf").unwrap();
        assert_eq!(quick, precise);
        assert_eq!(fits["status"], "valid", "{fits}");
        assert_eq!(fits["model"], model);
        assert_eq!(fits["validStars"], 9);
        assert_eq!(fits["coverage"], 9);
        let s = &fits["stars"][0];
        assert!(
            (s["fwhmMajor"].as_f64().unwrap() / major - 1.0).abs() < 0.01,
            "{s}"
        );
        assert!(
            (s["fwhmMinor"].as_f64().unwrap() / minor - 1.0).abs() < 0.01,
            "{s}"
        );
        assert!((fits["fwhm"].as_f64().unwrap() / (major * minor).sqrt() - 1.0).abs() < 0.01);
        assert!((fits["direction"]["angleDeg"].as_f64().unwrap() - 37.0).abs() < 0.1);
        input["rotation"] = json!(90);
        input["flipH"] = json!(true);
        let oriented = dispatch(&input);
        assert_eq!(oriented["direction"], quick["direction"]);
        assert_eq!(oriented["psf"]["direction"], fits["direction"]);
        assert_eq!(oriented["psf"]["stars"], fits["stars"]);
        assert!((s["eccentricity"].as_f64().unwrap() - 0.8660254).abs() < 0.005);
        assert!((s["x"].as_f64().unwrap() - 64.38).abs() < 0.02);
        assert!((s["y"].as_f64().unwrap() - 64.17).abs() < 0.02);
        assert!(s["residual"].as_f64().unwrap() < 0.001);
        eprintln!("{model} {s}");
    }
}

#[test]
fn failed_psf_does_not_fill_fit_metrics_or_erase_quick_hfr() {
    let mut data = vec![200_u16; 320 * 320];
    for cy in [60, 160, 260] {
        for cx in [60, 160, 260] {
            for y in cy - 4..=cy + 4 {
                for x in cx - 4..=cx + 4 {
                    data[y * 320 + x] = 17_000;
                }
            }
        }
    }
    let file = Fixture::new(&le(&data));
    let mut input = file.input(320, 320);
    input["precise"] = json!(true);
    let result = dispatch(&input);
    assert_eq!(result["status"], "valid");
    assert!(result["hfr"].is_number());
    let fits = &result["psf"];
    assert_eq!(fits["model"], "moffat4");
    assert_eq!(fits["attempted"], 9);
    assert_eq!(fits["validStars"], 0, "{fits}");
    assert_eq!(fits["reason"], "fit_failed");
    assert!(fits["stars"][0]["reason"].is_string());
    assert!(fits["stars"][0]["fwhm"].is_null());
    assert!(fits["fwhm"].is_null());
}

#[test]
fn exports_report_the_sampling_limits_only_in_detailed_results() {
    let file = Fixture::new(&le(&nine(1.8, 1.8, 4)));
    let mut input = file.input(320, 320);
    input["precise"] = json!(true);
    let detailed = dispatch(&input);
    assert_eq!(detailed["perRegionLimit"], 8);
    assert_eq!(detailed["psf"]["perRegionLimit"], 32);
    input["details"] = json!(false);
    let compact = dispatch(&input);
    assert!(compact.get("perRegionLimit").is_none());
    assert!(compact["psf"].get("perRegionLimit").is_none());
}

#[test]
fn comparisons_follow_display_axes_but_samples_keep_source_coordinates() {
    let mut image = vec![250; 384 * 384];
    for row in 0..3 {
        for col in 0..3 {
            let sigma = 1.8 + 0.45 * col as f64 + 0.18 * row as f64;
            for (x, y) in [(32, 32), (96, 32), (32, 96)] {
                let center = ((128 * col + x) as f64, (128 * row + y) as f64);
                star(&mut image, 384, center, sigma, 10_000.0);
            }
        }
    }
    let fixture = Fixture::new(&le(&image));
    let mut input = fixture.input(384, 384);
    input["precise"] = json!(true);
    input["model"] = json!("gaussian");
    let original = dispatch(&input);
    for rotation in [0, 90, 180, 270] {
        for (flip_h, flip_v) in [(false, false), (true, false), (false, true), (true, true)] {
            input["rotation"] = json!(rotation);
            input["flipH"] = json!(flip_h);
            input["flipV"] = json!(flip_v);
            let view = dispatch(&input);
            for (source, display, metric) in [
                (&original, &view, "hfr"),
                (&original["psf"], &view["psf"], "fwhm"),
            ] {
                assert_eq!(source["stars"], display["stars"]);
                assert_eq!(source["regions"], display["regions"]);
                let before = &source["distribution"][metric];
                let after = &display["distribution"][metric];
                assert_eq!(before["values"], after["values"]);
                assert_eq!(before["cells"], after["cells"]);
                assert_eq!(before["cornerCenter"], after["cornerCenter"]);
                let r = before["leftRight"].as_f64().unwrap();
                let b = before["topBottom"].as_f64().unwrap();
                assert!(r > b && b > 0.1);
                let (x, y) = match rotation {
                    90 => (-b, r),
                    180 => (-r, -b),
                    270 => (b, -r),
                    _ => (r, b),
                };
                assert_eq!(after["leftRight"], if flip_h { -x } else { x });
                assert_eq!(after["topBottom"], if flip_v { -y } else { y });
                let advice = if x.abs() > y.abs() {
                    "compare_left_right"
                } else {
                    "compare_top_bottom"
                };
                assert_eq!(after["advice"], advice);
            }
        }
    }

    // Remove the left middle zone. A clockwise turn moves that gap to the top.
    for row in image.chunks_exact_mut(384).skip(128).take(128) {
        row[..128].fill(250);
    }
    let sparse = Fixture::new(&le(&image));
    input["path"] = json!(sparse.0);
    input["rotation"] = json!(90);
    input["flipH"] = json!(false);
    input["flipV"] = json!(false);
    let rotated = dispatch(&input);
    input["precise"] = json!(false);
    let quick = dispatch(&input);
    assert_eq!(quick["distribution"], rotated["distribution"]);
    for (data, metric) in [(&quick, "hfr"), (&rotated["psf"], "fwhm")] {
        let map = &data["distribution"][metric];
        assert!(map["values"][3].is_null());
        assert!(map["topBottom"].is_null());
        assert!(map["leftRight"].as_f64().unwrap() < -0.1);
        assert_eq!(map["advice"], "compare_left_right");
    }
}

#[test]
fn dense_fits_have_a_separate_budget_and_zoom_independent_scales() {
    let mut data = vec![250; 756 * 756];
    for i in 0..18 {
        for j in 0..18 {
            star(
                &mut data,
                756,
                (21.0 + i as f64 * 42.0, 21.0 + j as f64 * 42.0),
                1.8 + (i / 6) as f64 * 0.3,
                10_000.0,
            );
        }
    }
    let file = Fixture::new(&le(&data));
    let mut input = file.input(756, 756);
    input["precise"] = json!(true);
    input["model"] = json!("gaussian");
    input["scales"] = json!({"hfr":{"min":1.0,"max":5.0}});
    input["psfScales"] = json!({"fwhm":{"min":1.0,"max":10.0}});
    let result = dispatch(&input);
    assert_eq!(result["validStars"], 72);
    assert_eq!(result["psf"]["validStars"], 288);
    assert_eq!(result["psf"]["regions"][4]["validStars"], 32);
    assert_eq!(result["distribution"]["hfr"]["max"], 5.0);
    assert!(result["distribution"]["fwhm"]["trend"].is_null());
    let grid = &result["psf"]["distribution"]["fwhm"];
    assert_eq!(grid["max"], 10.0);
    assert_eq!(grid["trend"]["values"].as_array().unwrap().len(), 49);
    assert!(grid["leftRight"].as_f64().unwrap() > 1.25);
    assert_eq!(grid["advice"], "compare_left_right");
}

fn compare_fast_fit(data: &[u16], width: usize, model: &str) -> Value {
    let file = Fixture::new(&le(data));
    let mut input = file.input(width, data.len() / width);
    let fast = dispatch(&input);
    input["precise"] = json!(true);
    input["model"] = json!(model);
    let mut full = dispatch(&input);
    let fit = full.as_object_mut().unwrap().remove("psf").unwrap();
    assert_eq!(fast, full);
    full["psf"] = fit;
    full
}

#[test]
fn defocused_rings_and_severely_truncated_wings_are_not_precise_psfs() {
    for radius in [3.0, 5.0, 8.0, 12.0, 17.0, 24.0] {
        let mut image = vec![120; 127 * 127];
        for (i, p) in image.iter_mut().enumerate() {
            let r = ((i % 127) as f64 - 63.2).hypot((i / 127) as f64 - 63.65);
            *p += (14_000.0 * (-0.5 * ((r - radius) / 1.2).powi(2)).exp()).round() as u16;
        }
        let value = compare_fast_fit(&image, 127, "moffat4");
        eprintln!(
            "ring r={radius} n={} accepted={} fit={} rejects={}",
            value["detected"], value["validStars"], value["psf"]["validStars"], value["rejected"]
        );
        assert_eq!(value["psf"]["validStars"], 0, "ring r={radius}");
        assert!(value["hfr"].is_null());
    }
    for sigma in [5.0, 6.0, 7.0, 9.0, 12.0, 16.0] {
        let mut data = vec![200; 129 * 129];
        star(&mut data, 129, (64.16, 64.36), sigma, 20_000.0);
        let value = compare_fast_fit(&data, 129, "gaussian");
        eprintln!(
            "sigma={sigma} accepted={} fit={} rejects={}",
            value["validStars"], value["psf"]["validStars"], value["rejected"]
        );
        for entry in value["stars"].as_array().unwrap() {
            if let Some(hfr) = entry["hfr"].as_f64() {
                assert!(
                    (hfr / (sigma * 1.1774100) - 1.0).abs() < 0.05,
                    "truncated source: {entry}"
                );
            }
        }
        if sigma > 7.0 {
            assert_eq!(value["psf"]["validStars"], 0);
        }
    }
}

#[test]
fn blended_pairs_and_clipped_neighbors_cannot_produce_clean_fit_metrics() {
    for separation in [5.5, 6.5, 8.0, 9.5] {
        for neighbor in [20_000.0, 120_000.0] {
            let mut image = vec![300; 129 * 129];
            star(&mut image, 129, (58.0, 64.0), 1.8, 20_000.0);
            star(&mut image, 129, (58.0 + separation, 64.0), 1.8, neighbor);
            let value = compare_fast_fit(&image, 129, "gaussian");
            eprintln!(
                "binary d={separation} second={neighbor} accepted={} fit={} rejects={}",
                value["validStars"], value["psf"]["validStars"], value["rejected"]
            );
            assert_eq!(
                value["psf"]["validStars"], 0,
                "separation={separation} second={neighbor}"
            );
            assert_eq!(value["validStars"], 0);
        }
    }
}

#[test]
#[ignore = "end-to-end JSON benchmark of fast, detail and optional PSF paths"]
fn benchmark_quality_modes() {
    for (w, h) in [(4000, 3000), (6000, 4000)] {
        let (_file, mut input) = benchmark_input(w, h);
        for mode in ["fast", "detail", "gaussian", "moffat4"] {
            input["details"] = json!(mode != "fast");
            input["precise"] = json!(matches!(mode, "gaussian" | "moffat4"));
            input["model"] = json!(mode);
            let request = input.to_string();
            let mut samples = Vec::new();
            let mut first = 0.0;
            for run in 0..24 {
                let start = Instant::now();
                let parsed = serde_json::from_str(&request).unwrap();
                let result =
                    crate::result_json(crate::dispatch("starQuality.measureFits", &parsed));
                let ms = start.elapsed().as_secs_f64() * 1e3;
                let report: Value = serde_json::from_str(&result).unwrap();
                let value = &report["value"];
                assert_eq!(value["validStars"], 72);
                assert_eq!(value["coverage"], 9);
                if input["precise"] == true {
                    assert_eq!(value["psf"]["coverage"], 9);
                    assert_eq!(value["psf"]["validStars"], 216);
                }
                if run == 0 {
                    first = ms;
                    eprint!("{w}x{h} {mode} bytes={} ", result.len());
                }
                if run >= 4 {
                    samples.push(ms);
                }
            }
            samples.sort_by(f64::total_cmp);
            eprintln!(
                "first={first:.3} p50={:.3} p95={:.3} max={:.3} ms",
                (samples[9] + samples[10]) / 2.0,
                samples[18],
                samples[19]
            );
        }
    }
}

#[test]
fn adc_flat_tops_cannot_enter_hfr_or_focus_samples() {
    for rail in [4095, 16383, 65520, 65532] {
        let mut data = nine(2.0, 2.0, 0);
        for pixel in &mut data {
            *pixel = pixel.saturating_mul(12).min(rail);
        }
        let result = Fixture::measure(&data, 320);
        assert_eq!(result["validStars"], 0, "{rail} {result}");
        assert!(result["rejected"]["saturated"].as_u64().unwrap() > 0);
        assert!(result["hfr"].is_null());
    }
}

#[test]
fn narrow_band_undersampling_does_not_invent_a_direction() {
    let mut raw = vec![250; 320 * 320];
    star(&mut raw, 320, (161.0, 160.0), 1.0, 24000.0);
    for (i, pixel) in raw.iter_mut().enumerate() {
        if i % 2 != 0 || i / 320 % 2 != 0 {
            *pixel = 250;
        }
    }
    let fixture = Fixture::new(&le(&raw));
    let mut input = fixture.input(320, 320);
    input["cfa"] = json!("RGGB");
    let result = dispatch(&input);
    assert_eq!(result["validStars"], 1, "{result}");
    assert!(result["stars"][0]["eccentricity"].is_null());
    assert!(result["stars"][0]["angleDeg"].is_null());
}

// Four stars per region, with the centroid on each possible CFA cell parity.
fn focused_field(sigma: f64) -> Vec<u16> {
    let mut image = vec![250; 384 * 384];
    let (s, c) = 30_f64.to_radians().sin_cos();
    for row in 0..6 {
        for col in 0..6 {
            let cx = 32 + col * 64 + col % 2;
            let cy = 32 + row * 64 + row % 2;
            for y in cy - 12..=cy + 12 {
                for x in cx - 12..=cx + 12 {
                    let u = x as f64 - cx as f64 - 0.3;
                    let v = y as f64 - cy as f64 - 0.4;
                    let a = (u * c + v * s) / (1.12 * sigma);
                    let b = (-u * s + v * c) / (0.90 * sigma);
                    image[y * 384 + x] +=
                        (22_000.0 * (-0.5 * (a * a + b * b)).exp()).round() as u16;
                }
            }
        }
    }
    image
}

#[test]
fn focused_broadband_bayer_has_quick_shapes_and_precise_fits() {
    let eccentricity = (1.0 - (0.90_f64 / 1.12).powi(2)).sqrt();
    for sigma in [1.1, 1.3, 1.5] {
        let image = focused_field(sigma);
        for (cfa, red) in [("RGGB", 0), ("GRBG", 1), ("GBRG", 2), ("BGGR", 3)] {
            let mut raw = image.clone();
            for (i, pixel) in raw.iter_mut().enumerate() {
                let phase = (i % 2 + 2 * (i / 384 % 2)) ^ red;
                *pixel = [173, 290, 275, 50][phase]
                    + (f64::from(*pixel - 250) * [1.2, 1.0, 1.0, 0.8][phase]).round() as u16;
            }
            let fixture = Fixture::new(&le(&raw));
            let mut input = fixture.input(384, 384);
            input["cfa"] = json!(cfa);
            let quick = dispatch(&input);
            assert_eq!(quick["eccentricityCount"], 36, "{cfa} {sigma}");
            assert!((quick["eccentricity"].as_f64().unwrap() - eccentricity).abs() < 0.08);
            assert!((quick["direction"]["angleDeg"].as_f64().unwrap() - 30.0).abs() < 2.0);
            for model in ["gaussian", "moffat4"] {
                input["precise"] = json!(true);
                input["model"] = json!(model);
                let mut precise = dispatch(&input);
                let psf = precise.as_object_mut().unwrap().remove("psf").unwrap();
                assert_eq!(precise, quick);
                assert_eq!(psf["status"], "valid", "{cfa} {sigma} {model}");
                assert_eq!(
                    psf["validStars"], 36,
                    "{cfa} {sigma} {model}: {}",
                    psf["rejected"]
                );
                assert_eq!(psf["rejected"], json!({}));
            }
        }
    }
}

#[test]
fn interpolation_does_not_make_a_subpixel_bayer_core_resolved() {
    let fixture = Fixture::new(&le(&focused_field(0.6)));
    let mut input = fixture.input(384, 384);
    input["cfa"] = json!("RGGB");
    input["precise"] = json!(true);
    let result = dispatch(&input);
    assert_eq!(result["validStars"], 36);
    assert!(result["hfr"].as_f64().unwrap() > 1.0);
    assert_eq!(result["fwhmCount"], 0);
    assert_eq!(result["eccentricityCount"], 0);
    assert_eq!(result["psf"]["rejected"], json!({"undersampled":36}));
}

#[test]
fn sharp_single_phase_bayer_retains_hfr_but_rejects_psf_as_undersampled() {
    for sigma in [0.6, 1.0] {
        for (cfa, x, y) in [
            ("RGGB", 0, 0),
            ("GRBG", 1, 0),
            ("GBRG", 0, 1),
            ("BGGR", 1, 1),
        ] {
            let mut raw = nine(sigma, sigma, 0);
            for (i, pixel) in raw.iter_mut().enumerate() {
                if i % 2 != x || i / 320 % 2 != y {
                    *pixel = 250;
                }
            }
            let fixture = Fixture::new(&le(&raw));
            let mut input = fixture.input(320, 320);
            input["cfa"] = json!(cfa);
            input["precise"] = json!(true);
            let result = dispatch(&input);
            assert_eq!(
                result["validStars"], 9,
                "{cfa} {sigma} {}",
                result["rejected"]
            );
            assert_eq!(result["eccentricityCount"], 0);
            let psf = &result["psf"];
            assert_eq!(psf["validStars"], 0);
            assert_eq!(psf["attempted"], 0);
            assert_eq!(psf["rejected"], json!({"undersampled":9}));
            assert_eq!(psf["reason"], "undersampled");
        }
    }
}

#[test]
fn fits_flat_top_detection_respects_signed_storage_and_ignores_non_rails() {
    let raw = focused_field(2.2);
    for rail in [1023, 4095, 16383, 16_382] {
        for bzero in [0, 32_768] {
            let mut bytes = vec![b' '; 2880];
            bytes.extend(raw.iter().flat_map(|&v| {
                v.saturating_mul(2)
                    .min(rail)
                    .wrapping_sub(bzero)
                    .to_be_bytes()
            }));
            let file = Fixture::new(&bytes);
            let mut input = file.input(384, 384);
            input["encoding"] = json!("fits");
            input["dataOffset"] = json!(2880);
            input["bzero"] = json!(bzero);
            let result = dispatch(&input);
            let saturated = if rail == 16_382 { 0 } else { 36 };
            assert_eq!(result["rejected"]["saturated"], saturated, "{rail} {bzero}");
            assert_eq!(result["validStars"], 36 - saturated);
        }
    }
}
