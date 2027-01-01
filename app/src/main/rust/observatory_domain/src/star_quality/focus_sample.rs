//! Sampling of an already owned autofocus or sequence exposure. No file, device
//! action, long-lived JNI reference, or full frame copy is needed.
use super::{Budget, Frame, INVALID, Measurement, UNSUPPORTED, VERSION, analyze, metric};
use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use serde_json::{Value, json};
use std::panic::{AssertUnwindSafe, catch_unwind};

// This optional observer shares an autofocus exposure callback. Bound the
// default too, even if a recorder omits or overstates its remaining time.
const MAX_SAMPLE_MS: u64 = 500;
// A sequence summary runs on a separate worker. Match the fast FITS budget
// without extending a focus callback or rereading the exposure on timeout.
const MAX_SEQUENCE_MS: u64 = 1_500;

fn metadata(mut input: Value) -> Measurement<Value> {
    if !input.is_object()
        || input.get("dataOffset").is_some_and(|v| v != 0)
        || input
            .get("encoding")
            .is_some_and(|v| v != "raw_le" && v != "raw_be")
    {
        return Err(INVALID);
    }
    let limit = if input["sequenceSummary"] == true {
        MAX_SEQUENCE_MS
    } else {
        MAX_SAMPLE_MS
    };
    let timeout = super::optional_u64(&input, "timeoutMs", limit)?;
    input["timeoutMs"] = json!(timeout.min(limit));
    input["dataOffset"] = json!(0);
    if input.get("encoding").is_none() {
        input["encoding"] = json!("raw_le");
    }
    if let Some(name) = input.get("pixelFormat") {
        let name = name.as_str().ok_or(INVALID)?;
        let first = name.find(|c: char| c.is_ascii_digit()).ok_or(UNSUPPORTED)?;
        let (pattern, bits) = name.split_at(first);
        let cfa = match pattern {
            "MONO" => "MONO",
            "BAYER_RG" => "RGGB",
            "BAYER_GR" => "GRBG",
            "BAYER_GB" => "GBRG",
            "BAYER_BG" => "BGGR",
            _ => return Err(UNSUPPORTED),
        };
        let valid = bits.parse::<u8>().map_err(|_| UNSUPPORTED)?;
        if !matches!(valid, 8 | 10 | 12 | 14 | 16) {
            return Err(UNSUPPORTED);
        }
        for (k, v) in [
            ("cfa", json!(cfa)),
            ("validBits", json!(valid)),
            ("bitpix", json!(if valid == 8 { 8 } else { 16 })),
        ] {
            if input.get(k).is_some_and(|declared| declared != &v) {
                return Err(INVALID);
            }
            input[k] = v;
        }
    }
    Ok(input)
}

fn sample(
    input: Value,
    length: usize,
    mut read: impl FnMut(&mut [u8]) -> Measurement<()>,
) -> Measurement<Value> {
    let request = metadata(input)?;
    let budget = Budget::new(&request)?;
    budget.check()?;
    let frame = Frame::parse(&request)?;
    if frame.end()? > length as u64 {
        return Err("truncated");
    }
    let report = analyze(&frame, &budget, None, |band| {
        read(band)?;
        // JNI copying may itself take the remaining budget. Do not scan
        // another band of pixels if the controller has already cancelled.
        budget.check()
    })?;
    if request["sequenceSummary"] == true {
        let summary = report.as_json(false, &request);
        budget.check()?;
        return Ok(summary);
    }
    let points: Vec<_> = report.stars.iter().map(|star| star.point()).collect();
    let mut coverage = 0;
    let mut regions = Vec::with_capacity(5);
    for index in [0, 2, 4, 6, 8] {
        let hfr = metric(&points, Some(index), |star| star.hfr);
        coverage += usize::from(hfr.center.is_some());
        let stars = report
            .stars
            .iter()
            .filter(|star| star.region == index && star.hfr.is_some())
            .map(|star| json!([star.x, star.y, star.hfr, star.flux]))
            .collect();
        let mut region = json!({
            "index":index, "hfr":hfr.center,"hfrMad":hfr.mad,"validStars":hfr.count,
        });
        region["stars"] = Value::Array(stars);
        regions.push(region);
    }
    let mut value = json!({
        "version":VERSION,"status":if coverage>0 {"valid"} else {"few_stars"},
        "reason":(coverage==0).then_some("insufficient_stars"),
        "method":if frame.is_bayer() {"bayer_bilinear"} else {"mono"},
        "width":frame.width,"height":frame.height,"coverage":coverage,
    });
    value["regions"] = Value::Array(regions);
    budget.check()?;
    Ok(value)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_starQualitySample(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    request: JString<'_>,
) -> jni::sys::jstring {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Value, String> {
        if data.is_null() || request.is_null() {
            return Err(INVALID.to_owned());
        }
        let metadata: String = env.get_string(&request).map_err(|_| INVALID)?.into();
        let input: Value = serde_json::from_str(&metadata).map_err(|_| INVALID)?;
        let length = env.get_array_length(&data).map_err(|_| INVALID)? as usize;
        let mut offset = 0usize;
        Ok(sample(input, length, |band| {
            let next = offset
                .checked_add(band.len())
                .filter(|&n| n <= length)
                .ok_or("truncated")?;
            // SAFETY: jbyte and u8 both have alignment and size one. The
            // mutable band is exclusively borrowed for this synchronous copy.
            let destination = unsafe {
                std::slice::from_raw_parts_mut(band.as_mut_ptr().cast::<i8>(), band.len())
            };
            env.get_byte_array_region(&data, offset as i32, destination)
                .map_err(|_| "read_error")?;
            offset = next;
            Ok(())
        })
        .unwrap_or_else(|reason| {
            json!({
                "version":VERSION,
                "status":if matches!(reason,"cancelled"|"timeout"){reason}else{"unmeasurable"},
                "reason":reason,"regions":[],
            })
        }))
    }))
    .unwrap_or_else(|_| Err("focus sampling failed".to_owned()));
    env.new_string(crate::result_json(result))
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn byte_orders_and_format_metadata_use_a_single_bounded_pass() {
        let width = 961;
        let height = 720;
        let mut data = vec![120_u16; width * height];
        for row in 0..3 {
            for col in 0..3 {
                for (u, v) in [(80, 60), (130, 120), (240, 175)] {
                    let (cx, cy) = (col * 320 + u, row * 240 + v);
                    for y in cy - 12..=cy + 12 {
                        for x in cx - 12..=cx + 12 {
                            let r = (x as f64 - cx as f64).powi(2) + (y as f64 - cy as f64).powi(2);
                            data[y * width + x] += (2800.0 * (-r / 8.0).exp()).round() as u16;
                        }
                    }
                }
            }
        }
        for name in [
            "MONO12",
            "BAYER_RG12",
            "BAYER_GR12",
            "BAYER_GB12",
            "BAYER_BG12",
        ] {
            let mut measurements = Vec::new();
            for encoding in ["raw_be", "raw_le"] {
                let bytes: Vec<_> = data
                    .iter()
                    .flat_map(|v| {
                        if encoding == "raw_be" {
                            v.to_be_bytes()
                        } else {
                            v.to_le_bytes()
                        }
                    })
                    .collect();
                let request =
                    json!({"width":width,"height":height,"pixelFormat":name,"encoding":encoding});
                let mut offset = 0;
                let report = sample(request.clone(), bytes.len(), |band| {
                    assert!(band.len() < bytes.len());
                    band.copy_from_slice(&bytes[offset..offset + band.len()]);
                    offset += band.len();
                    Ok(())
                })
                .unwrap();
                assert_eq!(offset, bytes.len());
                assert_eq!(report["coverage"], 5, "{report}");
                assert_eq!(report["regions"][2]["index"], 4);
                assert_eq!(report["regions"][2]["validStars"], 3);
                let mut sequence = request;
                sequence["sequenceSummary"] = json!(true);
                offset = 0;
                let summary = sample(sequence, bytes.len(), |band| {
                    band.copy_from_slice(&bytes[offset..offset + band.len()]);
                    offset += band.len();
                    Ok(())
                })
                .unwrap();
                assert_eq!(offset, bytes.len());
                assert_eq!(summary["status"], "valid", "{summary}");
                assert_eq!(summary["version"], VERSION);
                assert!(summary["hfr"].as_f64().unwrap() > 0.0);
                assert!(summary.get("stars").is_none());
                measurements.push((report, summary));
            }
            assert_eq!(measurements[0], measurements[1]);
        }
    }

    #[test]
    fn unsupported_or_short_arrays_are_rejected_before_read() {
        for (format, expected) in [
            ("RGB24", UNSUPPORTED),
            ("BAYER_RG6", UNSUPPORTED),
            ("MONO16", "truncated"),
            ("MONO8", "truncated"),
        ] {
            let input = json!({"width":100,"height":100,"pixelFormat":format});
            assert_eq!(
                sample(input, 99, |_| panic!("unexpected read")),
                Err(expected)
            );
        }
        let invalid = json!({"width":100,"height":100,"pixelFormat":"BAYER_GB10","validBits":8});
        assert_eq!(
            sample(invalid, 30_000, |_| panic!("unexpected read")),
            Err(INVALID)
        );
    }

    #[test]
    fn focus_sample_budget_caps_and_cancellation_are_local_to_one_request() {
        assert_eq!(metadata(json!({})).unwrap()["timeoutMs"], MAX_SAMPLE_MS);
        for (input, expected) in [(0, 0), (120, 120), (500, 500), (60_000, 500)] {
            assert_eq!(
                metadata(json!({"timeoutMs":input})).unwrap()["timeoutMs"],
                expected
            );
        }
        assert_eq!(metadata(json!({"timeoutMs":-1})), Err(INVALID));
        assert_eq!(
            metadata(json!({"sequenceSummary":true})).unwrap()["timeoutMs"],
            1500
        );
        for (input, expected) in [(0, 0), (800, 800), (60_000, 1500)] {
            assert_eq!(
                metadata(json!({"sequenceSummary":true,"timeoutMs":input})).unwrap()["timeoutMs"],
                expected
            );
        }
        let mut request = json!({"width":400,"height":400,"pixelFormat":"MONO8","timeoutMs":0,"cancelToken":704569030});
        assert_eq!(
            sample(request.clone(), 160000, |_| panic!("timed out before read")),
            Err("timeout")
        );
        request["timeoutMs"] = json!(120);
        let mut reads = 0;
        let stopped = sample(request.clone(), 160000, |_| {
            reads += 1;
            assert_eq!(super::super::cancel(&request).unwrap(), true);
            Ok(())
        });
        assert_eq!(stopped, Err("cancelled"));
        assert_eq!(reads, 1);
        assert_eq!(super::super::cancel(&request).unwrap(), false);
        assert_eq!(
            sample(request, 160000, |_| Ok(())).unwrap()["status"],
            "few_stars"
        );
    }

    fn synthesize_sweep(trail_only: bool) -> Value {
        let width = 600usize;
        let height = 600usize;
        let mut samples = vec![];
        for step in -4..=4 {
            let position = 1000 + 50 * step;
            let mut bytes = vec![0u8; 2 * width * height];
            for pixel in bytes.chunks_exact_mut(2) {
                pixel.copy_from_slice(&120u16.to_le_bytes());
            }
            for index in [0usize, 2, 4, 6, 8] {
                let col = index % 3;
                let row = index / 3;
                let best = 1000.0 + 20.0 * (col as f64 - 1.0) - 10.0 * (row as f64 - 1.0)
                    + if index == 4 { 0.0 } else { 12.0 };
                let sigma = if trail_only {
                    2.0
                } else {
                    1.8 * ((position as f64 - best) / 160.0).hypot(1.0)
                };
                for (u, v) in [(54, 55), (148, 58), (48, 134), (139, 146)] {
                    let cx = 200 * col + u;
                    let cy = 200 * row + v;
                    for y in cy - 20..=cy + 20 {
                        for x in cx - 20..=cx + 20 {
                            let dx = x as f64 - cx as f64 - 0.25;
                            let dy = y as f64 - cy as f64 - 0.4;
                            let gaussian =
                                |d: f64| (-(d * d + dy * dy) / (2.0 * sigma * sigma)).exp();
                            let flux = if trail_only {
                                // Integrate a common east-west tracking trail.
                                (-4..=4).map(|t| gaussian(dx - f64::from(t))).sum::<f64>() / 9.0
                            } else {
                                gaussian(dx)
                            };
                            let p = (y * width + x) * 2;
                            let value = 120 + (11000.0 * flux / (sigma * sigma)).round() as u16;
                            bytes[p..p + 2].copy_from_slice(&value.to_le_bytes());
                        }
                    }
                }
            }
            let request = json!({"width":width,"height":height,"pixelFormat":"MONO12"});
            let mut offset = 0;
            let mut measured = sample(request, bytes.len(), |band| {
                band.copy_from_slice(&bytes[offset..offset + band.len()]);
                offset += band.len();
                Ok(())
            })
            .unwrap();
            assert_eq!(measured["coverage"], 5, "{measured}");
            measured["phase"] = json!("sweep");
            measured["position"] = json!(position);
            measured["positionVerified"] = json!(true);
            samples.push(measured);
        }
        let sweep = json!({"scanId":"synthetic","signature":"12bit|L","direction":"inward",
            "validated":true,"fullField":true,"samples":samples});
        crate::dispatch("starQuality.focusField", &sweep).unwrap()
    }

    #[test]
    fn raw_sweep_recovers_a_plane_while_constant_tracking_trails_do_not() {
        let solved = synthesize_sweep(false);
        assert_eq!(solved["status"], "valid", "{solved}");
        let plane = &solved["plane"];
        eprintln!("raw 12-bit synthetic sweep: {plane}");
        for (key, expected) in [
            ("leftRight", 40.0),
            ("topBottom", -20.0),
            ("cornerCenter", 12.0),
        ] {
            assert!(
                (plane[key].as_f64().unwrap() - expected).abs() < 3.0,
                "{plane}"
            );
        }
        let trails = synthesize_sweep(true);
        assert_eq!(trails["status"], "unmeasurable", "{trails}");
        assert_eq!(trails["validRegions"], 0);
        assert!(trails["plane"].is_null());
    }
}
