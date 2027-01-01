use super::*;

fn field(id: &str, horizontal: f64, vertical: f64, curvature: f64) -> Value {
    let mut samples = Vec::new();
    for step in -4..=4 {
        let position = 1_000 + step * 50;
        let mut regions = Vec::new();
        for index in AREAS {
            let col = (index % 3) as f64;
            let row = (index / 3) as f64;
            let best = 1_000.0
                + horizontal * (col - 1.0) * 0.5
                + vertical * (row - 1.0) * 0.5
                + if index == 4 { 0.0 } else { curvature };
            let hfr = 2.0 * ((position as f64 - best) / 135.0).hypot(1.0);
            let mut stars = Vec::new();
            for (k, (x, y)) in [(-28.0, 0.0), (0.0, 24.0), (18.0, -17.0), (23.0, 15.0)]
                .into_iter()
                .enumerate()
            {
                // A small global drift moves all five groups by the same vector.
                let u = 100.0 + 200.0 * col + x + step as f64 * 1.2;
                let v = 100.0 + 200.0 * row + y - step as f64 * 0.8;
                stars.push(json!([
                    u,
                    v,
                    hfr + (k as f64 - 1.5) * 0.02,
                    15_000 + k * 500
                ]));
            }
            regions.push(json!({"index":index,"stars":stars}));
        }
        samples.push(json!({"phase":"sweep","position":position,"version":1,"method":"mono",
            "status":"valid","positionVerified":true,"width":600,"height":600,"regions":regions,"frameId":format!("{id}-{step}")}));
    }
    json!({"scanId":id,"signature":"fixture|A|roi|L|bin1","direction":"inward",
        "validated":true,"fullField":true,"framesPerPosition":1,"samples":samples})
}

fn solve(input: &Value) -> Value {
    crate::dispatch("starQuality.focusField", input).unwrap()
}

fn close(value: &Value, expected: f64) {
    assert!(
        (value.as_f64().unwrap() - expected).abs() < 0.2,
        "{value} expected {expected}"
    );
}

#[test]
fn regional_covariance_scales_with_motor_microsteps() {
    fn fit(b: i64) -> f64 {
        let mut series = curve::Series::new();
        for i in -2..=2 {
            let x = i as f64 / 4.0;
            let reading = matching::Reading {
                hfr: 1.5 * x.hypot(1.0),
                sigma: 2.0,
                stars: 6,
                fraction: 1.0,
            };
            series.insert(b + i * (b / 4), vec![[Ok(reading); COUNT]]);
        }
        let region = curve::regional(&series, 0, 1).unwrap();
        assert_eq!(region["valid"], true, "{region}");
        region["uncertainty"].as_f64().unwrap()
    }
    let base = fit(200);
    for factor in [750, 1000] {
        let ratio = fit(200 * factor) / base;
        assert!((ratio - factor as f64).abs() < 1e-6, "{factor}: {ratio}");
    }
}

#[test]
fn corner_plane_and_center_are_independent_in_step_units() {
    for (x, y, bow) in [
        (0.0, 0.0, 0.0),
        (30.0, -20.0, 0.0),
        (0.0, 0.0, 26.0),
        (18.0, 8.0, -10.0),
    ] {
        let value = solve(&field("scan", x, y, bow));
        assert_eq!(value["status"], "valid", "{value}");
        assert_eq!(value["validRegions"], 5);
        assert_eq!(value["positions"], 9);
        close(&value["plane"]["leftRight"], x);
        close(&value["plane"]["topBottom"], y);
        close(&value["plane"]["cornerCenter"], bow);
        close(&value["plane"]["residual"], 0.0);
        close(&value["regions"][2]["bestPosition"], 1_000.0);
        for i in 0..5 {
            assert!(value["regions"][i]["uncertainty"].as_f64().unwrap() > 0.0);
            assert!(value["regions"][i]["leftCount"].as_i64().unwrap() >= 2);
            assert!(value["regions"][i]["rightCount"].as_i64().unwrap() >= 2);
            assert_eq!(value["regions"][i]["samples"][0]["stars"], 4);
        }
        assert_eq!(value["repeatability"]["status"], "unavailable");
        eprintln!("focusField x={x} y={y} bow={bow} result={}", value["plane"]);
    }
}

#[test]
fn missing_corner_or_exchanged_stars_do_not_invent_a_plane() {
    let mut input = field("scan", 0.0, 0.0, 0.0);
    for exposure in input["samples"].as_array_mut().unwrap() {
        exposure["regions"][0]["stars"] = json!([]);
    }
    let partial = solve(&input);
    assert_eq!(partial["status"], "partial");
    assert_eq!(partial["regions"][0]["valid"], false);
    assert!(partial["plane"].is_null());
    assert_eq!(partial["validRegions"], 4);

    let mut input = field("scan", 0.0, 0.0, 0.0);
    for (i, frame) in input["samples"]
        .as_array_mut()
        .unwrap()
        .iter_mut()
        .enumerate()
    {
        if i != 4 {
            for star in frame["regions"][4]["stars"].as_array_mut().unwrap() {
                star[0] = json!(star[0].as_f64().unwrap() + 60.0);
            }
        }
    }
    let changed = solve(&input);
    assert_eq!(
        changed["regions"][4]["reason"], "star_mismatch",
        "{changed}"
    );
    assert!(changed["plane"].is_null());
    assert_eq!(changed["regions"][2]["valid"], true);
}

#[test]
fn repeated_exposures_are_merged_only_when_a_majority_survives() {
    let mut input = field("scan", 15.0, 7.0, 4.0);
    let frames = input["samples"].as_array().unwrap().clone();
    input["framesPerPosition"] = json!(3);
    let single = solve(&input);
    assert_eq!(single["validRegions"], 0);
    let rows = input["samples"].as_array_mut().unwrap();
    for mut frame in frames {
        rows.push(frame.clone()); // same member twice is not another exposure
        frame["frameId"] = json!(format!("repeat-{}", frame["position"]));
        rows.push(frame.clone());
        frame["phase"] = json!("verify");
        frame["position"] = json!(9999);
        rows.push(frame);
    }
    let value = solve(&input);
    assert_eq!(value["status"], "valid");
    assert_eq!(value["positions"], 9);
    assert_eq!(value["sampleCount"], 18);
    assert_eq!(value["regions"][2]["samples"][0]["frames"], 2);
    close(&value["plane"]["leftRight"], 15.0);
}

#[test]
fn no_device_verification_or_changed_setup_prevents_interpretation() {
    let mut input = field("scan", 12.0, 0.0, 0.0);
    input["validated"] = json!(false);
    let value = solve(&input);
    assert_eq!(value["reason"], "validation_failed");
    assert!(value["plane"].is_null());
    assert_eq!(value["validRegions"], 5);
    input["validated"] = json!(true);
    input["samples"][0]["signature"] = json!("different");
    let value = solve(&input);
    assert_eq!(value["reason"], "setup_changed");
    assert!(value["plane"].is_null());
    input["samples"] = json!([]);
    input["curve"] = json!([
        [800, 2.0],
        [900, 1.5],
        [1000, 1.2],
        [1100, 1.5],
        [1200, 2.0]
    ]);
    let legacy = solve(&input);
    assert_eq!(legacy["status"], "unmeasurable");
    assert!(legacy["plane"].is_null());
}

#[test]
fn repeat_evidence_requires_distinct_valid_scans_of_same_optics_and_direction() {
    let first = solve(&field("first", 24.0, -8.0, 2.0));
    let mut second = field("second", 24.0, -8.0, 2.0);
    second["previous"] = json!([first, first]);
    let stable = solve(&second);
    assert_eq!(stable["repeatability"]["status"], "consistent");
    assert_eq!(stable["repeatability"]["count"], 2);
    for (key, value) in [
        ("signature", "other"),
        ("direction", "outward"),
        ("scanId", "first"),
    ] {
        let mut incompatible = second.clone();
        incompatible[key] = json!(value);
        assert_eq!(
            solve(&incompatible)["repeatability"]["status"],
            "unavailable"
        );
    }
    let mut changed = field("third", -38.0, -8.0, 2.0);
    changed["previous"] = json!([first]);
    assert_eq!(solve(&changed)["repeatability"]["status"], "different");
}

#[test]
fn unbracketed_minimum_outlier_and_bad_readback_are_diagnosed_per_zone() {
    let mut input = field("scan", 20.0, 0.0, 10.0);
    for exposure in input["samples"].as_array_mut().unwrap() {
        let pos = exposure["position"].as_f64().unwrap();
        for point in exposure["regions"][2]["stars"].as_array_mut().unwrap() {
            point[2] = json!(2.0 * ((pos - 1400.0) / 140.0).hypot(1.0));
        }
        if pos == 1000.0 {
            for point in exposure["regions"][0]["stars"].as_array_mut().unwrap() {
                point[2] = json!(8.0);
            }
        }
        if pos == 1150.0 {
            exposure["positionVerified"] = json!(false);
        }
    }
    let result = solve(&input);
    assert_eq!(result["status"], "partial", "{result}");
    assert_eq!(result["validRegions"], 4);
    assert_eq!(result["regions"][2]["valid"], false);
    assert_eq!(result["regions"][0]["rejectedPositions"], json!([1000]));
    assert_eq!(result["regions"][0]["omitted"][0]["position"], 1150);
    assert_eq!(
        result["regions"][0]["omitted"][0]["reason"],
        "invalid_position"
    );
    assert!(result["plane"]["cornerCenter"].is_null());
    assert!(result["plane"]["cornerCenterSigma"].is_null());
    close(&result["plane"]["leftRight"], 20.0);
}

#[test]
fn frame_and_repeat_limits_reject_oversized_or_unsupported_configs() {
    let mut input = field("scan", 0.0, 0.0, 0.0);
    input["framesPerPosition"] = json!(6);
    assert_eq!(focus_field(&input), Err("invalid_repetitions".to_owned()));
    input["framesPerPosition"] = json!(1);
    input["samples"] = Value::Array(vec![Value::Null; MAX_FRAMES + 1]);
    assert_eq!(focus_field(&input), Err("too_many_samples".to_owned()));
    input["samples"] = json!([]);
    input["previous"] = Value::Array(vec![Value::Null; 101]);
    assert_eq!(focus_field(&input), Err("too_many_samples".to_owned()));
}

fn saddle(id: &str, amplitude: f64) -> Value {
    let mut input = field(id, 0.0, 0.0, 0.0);
    for row in input["samples"].as_array_mut().unwrap() {
        let position = row["position"].as_f64().unwrap();
        for zone in row["regions"].as_array_mut().unwrap() {
            let sign = match zone["index"].as_u64().unwrap() {
                0 | 8 => 1.0,
                2 | 6 => -1.0,
                _ => 0.0,
            };
            let hfr = 2.0 * ((position - 1000.0 - amplitude * sign) / 135.0).hypot(1.0);
            for star in zone["stars"].as_array_mut().unwrap() {
                star[2] = json!(hfr);
            }
        }
    }
    input
}

#[test]
fn opposite_diagonals_are_different_even_when_other_contrasts_match() {
    let first = solve(&saddle("first", 30.0));
    let mut reverse = saddle("reverse", -30.0);
    reverse["previous"] = json!([first]);
    let other = solve(&reverse);
    assert_eq!(other["repeatability"]["status"], "different");
    for (report, diagonal) in [(&first, 60.0), (&other, -60.0)] {
        let plane = &report["plane"];
        for key in ["leftRight", "topBottom", "cornerCenter"] {
            close(&plane[key], 0.0);
        }
        close(&plane["center"], 1000.0);
        close(&plane["residual"], 30.0);
        close(&plane["diagonal"], diagonal);
        let variance: f64 = [0, 1, 3, 4]
            .into_iter()
            .map(|i: usize| {
                report["regions"][i]["uncertainty"]
                    .as_f64()
                    .unwrap()
                    .powi(2)
            })
            .sum();
        assert!(variance > 0.0);
        assert!((plane["diagonalSigma"].as_f64().unwrap() - variance.sqrt() * 0.5).abs() < 1e-10);
    }
    let mut repeat = saddle("repeat", 30.0);
    repeat["previous"] = json!([first]);
    assert_eq!(solve(&repeat)["repeatability"]["status"], "consistent");
}

#[test]
fn partial_old_or_invalid_planes_cannot_confirm_or_refute_repeatability() {
    let first = solve(&field("old", 40.0, 0.0, 0.0));
    let current = solve(&field("current", -40.0, 0.0, 0.0));
    for key in [
        "diagonal",
        "diagonalSigma",
        "cornerCenterSigma",
        "topBottom",
        "leftRightSigma",
        "unit",
    ] {
        let mut old = first.clone();
        old["plane"].as_object_mut().unwrap().remove(key);
        let verdict = repeatability(&current, &[old]);
        assert_eq!(verdict["status"], "unavailable", "{key}");
        assert_eq!(verdict["count"], 1);
    }
    for value in [json!(0), json!(-1), json!("4"), Value::Null] {
        let mut old = first.clone();
        old["plane"]["diagonalSigma"] = value;
        assert_eq!(repeatability(&current, &[old])["status"], "unavailable");
    }
    let mut cropped = coverage();
    cropped["x"] = json!(1);
    for (key, value) in [
        ("simulated", json!(true)),
        ("interruption", json!("cancelled")),
        ("fieldCoverage", cropped),
    ] {
        let mut old = first.clone();
        old[key] = value;
        assert_eq!(repeatability(&current, &[old])["status"], "unavailable");
    }
    let mut old = first.clone();
    old.as_object_mut().unwrap().remove("fullField");
    assert_eq!(
        repeatability(&current, std::slice::from_ref(&old))["status"],
        "unavailable"
    );
    old["fullField"] = json!(false);
    assert_eq!(
        repeatability(&current, &[old.clone()])["status"],
        "unavailable"
    );
    let evidence = repeatability(&current, &[old, first]);
    assert_eq!(evidence["status"], "different");
    assert_eq!(evidence["count"], 2);
}

fn coverage() -> Value {
    json!({"x":0,"y":0,"cropX":0,"cropY":0,
           "width":600,"height":600,"sensorWidth":1200,"sensorHeight":1200,
           "scale":2,"outputWidth":600,"outputHeight":600})
}

fn only_roi(report: &Value) {
    assert_eq!(report["fullField"], false);
    assert_eq!(report["validRegions"], 5);
    assert_eq!(report["status"], "partial");
    assert_eq!(report["reason"], "incomplete_field");
    assert!(report["plane"].is_null());
    assert_eq!(report["repeatability"]["status"], "unavailable");
    assert_eq!(report["repeatability"]["count"], 0);
    close(&report["regions"][2]["bestPosition"], 1000.0);
}

#[test]
fn software_bin_uses_actual_sample_dimensions_without_silently_cropping_a_row() {
    let mut input = field("binned", 25.0, -12.0, -5.0);
    let mut full = coverage();
    full["width"] = json!(1200);
    full["height"] = json!(1200);
    full["scale"] = json!(1);
    full["softwareBin"] = json!(2);
    input["fieldCoverage"] = full.clone();
    assert_eq!(solve(&input)["status"], "valid");
    for invalid in [json!(0), json!(-1), json!(u64::MAX), json!(1), Value::Null] {
        input["fieldCoverage"]["softwareBin"] = invalid;
        only_roi(&solve(&input));
    }
    input["fieldCoverage"] = full;
    input["fieldCoverage"]["height"] = json!(1201);
    input["fieldCoverage"]["sensorHeight"] = json!(1201);
    assert_eq!(solve(&input)["status"], "valid");
    input["fieldCoverage"]["height"] = json!(1202);
    input["fieldCoverage"]["sensorHeight"] = json!(1202);
    only_roi(&solve(&input));
}

#[test]
fn incomplete_bins_at_sensor_edges_are_not_subframes() {
    let mut source = json!({"fieldCoverage": {
        "x":0, "y":0, "cropX":0, "cropY":0, "scale":1, "softwareBin":3,
        "width":3008, "height":3008, "sensorWidth":3008, "sensorHeight":3008,
        "outputWidth":1002, "outputHeight":1002
    }});
    assert!(full_coverage(&source, Some((1002, 1002))));
    assert!(!full_coverage(&source, Some((1000, 1002))));
    source["fieldCoverage"]["outputWidth"] = json!(1000);
    assert!(!full_coverage(&source, Some((1000, 1002))));
    source["fieldCoverage"]["width"] = json!(3002);
    assert!(!full_coverage(&source, Some((1000, 1002))));
}

#[test]
fn only_confirmed_full_sensor_coverage_can_interpret_or_compare_planes() {
    let mut input = field("current", 25.0, -12.0, -5.0);
    let prior = solve(&field("prior", 25.0, -12.0, -5.0));
    input["previous"] = json!([prior]);
    input.as_object_mut().unwrap().remove("fullField");
    only_roi(&solve(&input));
    for flag in [json!(false), Value::Null, json!(1)] {
        input["fullField"] = flag;
        only_roi(&solve(&input));
    }
    input["fullField"] = json!(false);
    input["fieldCoverage"] = coverage();
    let valid = solve(&input);
    assert_eq!(valid["status"], "valid");
    assert_eq!(valid["fullField"], true);
    assert_eq!(valid["repeatability"]["status"], "consistent");
    input["fullField"] = json!(true);
    input["fieldCoverage"] = Value::Null;
    only_roi(&solve(&input));
    // The same output size can be offset or cover only the sensor origin.
    for (key, value) in [
        ("x", json!(2)),
        ("y", json!(-1)),
        ("cropX", json!(1)),
        ("cropY", json!(1)),
        ("sensorWidth", json!(2400)),
        ("sensorHeight", json!(1201)),
        ("outputHeight", json!(580)),
        ("outputWidth", json!(580)),
        ("scale", json!(0)),
        ("scale", json!(-1)),
        ("scale", json!(u64::MAX)),
        ("scale", json!(2.0)),
        ("x", json!("0")),
    ] {
        input["fieldCoverage"] = coverage();
        input["fieldCoverage"][key] = value;
        only_roi(&solve(&input));
    }
    // The declared dimensions agree internally, but disagree with the frame.
    input["fieldCoverage"] = coverage();
    input["fieldCoverage"]["outputWidth"] = json!(800);
    input["fieldCoverage"]["width"] = json!(800);
    input["fieldCoverage"]["sensorWidth"] = json!(1600);
    only_roi(&solve(&input));
    for key in coverage().as_object().unwrap().keys() {
        input["fieldCoverage"] = coverage();
        input["fieldCoverage"].as_object_mut().unwrap().remove(key);
        only_roi(&solve(&input));
    }
    input["fieldCoverage"] = coverage();
    input["samples"][1]["fullField"] = json!(false);
    only_roi(&solve(&input));
    input["samples"][1]["fieldCoverage"] = coverage();
    assert_eq!(solve(&input)["status"], "valid");
    input["samples"][1]["fieldCoverage"]["x"] = json!(1);
    only_roi(&solve(&input));
}

#[test]
fn unavailable_sample_reasons_survive_aggregation() {
    for (reason, expected) in [
        ("timeout", "timeout"),
        ("time_budget", "time_budget"),
        ("cancelled", "cancelled"),
        ("memory_budget", "memory_budget"),
        ("invalid_metadata", "missing_metadata"),
        ("missing_metadata", "missing_metadata"),
        ("invalid_position", "invalid_position"),
        ("unsupported_format", "unsupported_format"),
        ("invalid_samples", "invalid_sample"),
        ("truncated", "truncated"),
        ("read_error", "read_error"),
        ("setup_changed", "setup_changed"),
        ("failed", "failed"),
        ("insufficient_stars", "insufficient_stars"),
        ("untrusted arbitrary text", "unavailable"),
    ] {
        let mut input = field("current", 0.0, 0.0, 0.0);
        for frame in input["samples"].as_array_mut().unwrap() {
            *frame = json!({"position":frame["position"],"phase":"sweep","status":"unavailable","reason":reason});
        }
        let report = solve(&input);
        assert_eq!(report["status"], "unmeasurable");
        assert_eq!(report["reason"], expected);
        assert_eq!(report["sampleCount"], 0);
        assert!(report["plane"].is_null());
        for region in report["regions"].as_array().unwrap() {
            assert_eq!(region["reason"], expected);
            assert_eq!(region["omitted"].as_array().unwrap().len(), 9);
            assert!(
                region["omitted"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .all(|v| v["reason"] == expected)
            );
        }
    }
}

#[test]
fn omitted_readbacks_distinguish_time_position_metadata_and_star_failures() {
    let mut input = field("current", 0.0, 0.0, 0.0);
    let rows = input["samples"].as_array_mut().unwrap();
    rows[0]["status"] = json!("timeout");
    rows[1]["positionVerified"] = json!(false);
    rows[2].as_object_mut().unwrap().remove("positionVerified");
    rows[3].as_object_mut().unwrap().remove("method");
    rows[4]["status"] = json!("few_stars");
    rows[5]["status"] = json!("unavailable");
    rows[5]["reason"] = json!("time_budget");
    let report = solve(&input);
    assert_eq!(report["reason"], "time_budget");
    assert_eq!(
        report["regions"][0]["omitted"],
        json!([
            {"position":800,"reason":"timeout"},
            {"position":850,"reason":"invalid_position"},
            {"position":900,"reason":"invalid_position"},
            {"position":950,"reason":"missing_metadata"},
            {"position":1000,"reason":"insufficient_stars"},
            {"position":1050,"reason":"time_budget"}
        ])
    );
}

#[test]
fn diagonal_threshold_uses_both_measurement_uncertainties() {
    let mut first = solve(&field("first", 0.0, 0.0, 0.0));
    first["plane"]["diagonalSigma"] = json!(3.0);
    let mut second = first.clone();
    second["plane"]["diagonalSigma"] = json!(4.0);
    for (change, different) in [
        (-10.0001, true),
        (-10.0, false),
        (10.0, false),
        (10.0001, true),
    ] {
        second["plane"]["diagonal"] = json!(change);
        assert_eq!(
            different_plane(&first["plane"], &second["plane"]),
            Some(different)
        );
    }
}

#[test]
fn camera_alignment_and_overscan_are_not_arbitrary_crop_tolerances() {
    let mut v = json!({"fieldCoverage": {
        "scale":2, "sensorWidth":6248, "sensorHeight":4176, "width":3120, "height":2088,
        "x":0,"y":0,"cropX":0,"cropY":0,"outputWidth":3120,"outputHeight":2088
    }});
    assert!(!full_coverage(&v, None));
    v["fieldCoverage"]["asiAligned"] = json!(true);
    assert!(full_coverage(&v, None));
    v["fieldCoverage"]["sensorWidth"] = json!(6264);
    assert!(!full_coverage(&v, None));
    v["fieldCoverage"]["asiAligned"] = json!(false);
    v["fieldCoverage"]["sensorWidth"] = json!(6240);
    v["fieldCoverage"]["cropX"] = json!(18);
    assert!(!full_coverage(&v, None));
    v["fieldCoverage"]["activeX"] = json!(18);
    assert!(full_coverage(&v, None));
    v["fieldCoverage"]["x"] = json!(1);
    assert!(!full_coverage(&v, None));
}

#[test]
fn dim_wing_can_retain_three_of_eight_reference_stars() {
    let mut input = field("scan", 0.0, 0.0, 0.0);
    for (i, frame) in input["samples"]
        .as_array_mut()
        .unwrap()
        .iter_mut()
        .enumerate()
    {
        let stars = frame["regions"][0]["stars"].as_array_mut().unwrap();
        if i == 4 {
            for j in 0..4 {
                let mut extra = stars[j].clone();
                extra[1] = json!(extra[1].as_f64().unwrap() + 30.0);
                stars.push(extra);
            }
        } else {
            stars.truncate(3);
        }
    }
    assert_eq!(solve(&input)["status"], "valid");
}
