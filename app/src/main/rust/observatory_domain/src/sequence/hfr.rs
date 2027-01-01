//! Stateful HFR trigger expressed as a pure transition. The engine owns the
//! lifetime of each trigger/target/optical setup and supplies one fresh LIGHT.
use serde_json::{Value, json};

pub(super) struct Update {
    pub windows: Value,
    pub pending: Value,
    pub source: Option<String>,
}

pub(super) struct Settings {
    amount: f64,
    sample_size: usize,
    per_filter: bool,
}

impl Settings {
    pub(super) fn parse(trigger: &Value) -> Option<Self> {
        let amount = parameter(trigger, "Amount", 5.0)?;
        let size = parameter(trigger, "SampleSize", 10.0)?;
        if amount <= 0.0 || size.fract() != 0.0 || !(1.0..=i32::MAX as f64).contains(&size) {
            return None;
        }
        let per_filter = match trigger.get("TrendPerFilter") {
            Some(value) => value.as_bool()?,
            None => true,
        };
        Some(Self {
            amount,
            sample_size: size as usize,
            per_filter,
        })
    }

    pub(super) fn observe(&self, sample: &Value, next_filter: Option<&str>) -> Option<Update> {
        if sample.get("measurement")?.as_str()? != "valid"
            || !sample.get("filterKnown")?.as_bool()?
        {
            return None;
        }
        let value = positive(sample.get("value")?)?;
        let filter = match sample.get("filter") {
            Some(Value::Null) | None => None, // Confirmed unfiltered.
            Some(value) => {
                let name = value.as_str()?.trim();
                if name.is_empty() {
                    return None;
                }
                Some(name)
            }
        };
        let frame_id = sample.get("frameId")?.as_str()?.trim();
        if frame_id.is_empty() || next_filter.is_some_and(|f| f.trim().is_empty()) {
            return None;
        }
        let group = |filter: Option<&str>| {
            if self.per_filter {
                filter.map_or_else(|| "none".to_owned(), |name| format!("filter:{name}"))
            } else {
                "all".to_owned()
            }
        };
        let key = group(filter);
        let next_key = group(next_filter.map(str::trim));
        // The caller supplies a separate baseline per sampling layout. Pending
        // actions may span a verified bin switch, so address them by bin as well.
        let bin = |field: &str| match sample.get(field) {
            None => Some(1),
            Some(n) => n.as_u64().filter(|b| *b > 0),
        };
        let pending_key = |bin, key: &str| {
            if bin == 1 {
                key.to_owned()
            } else {
                format!("bin:{bin}:{key}")
            }
        };
        let observed = pending_key(bin("bin")?, &key);
        let upcoming = pending_key(bin("nextBin")?, &next_key);
        let mut windows = sample.get("windows")?.as_object()?.clone();
        let previous = windows.get(&key);
        let (baseline, mut values) = match previous {
            Some(window) => {
                let stored = window.get("values")?.as_array()?;
                // Never allocate a user-provided SampleSize up front.
                let keep = self.sample_size - 1;
                let values = stored[stored.len().saturating_sub(keep)..]
                    .iter()
                    .map(positive)
                    .collect::<Option<Vec<_>>>()?;
                (positive(window.get("baseline")?)?, values)
            }
            None => (value, Vec::new()),
        };
        values.push(value);
        let qualifies = previous.is_some()
            && self.estimate(&values).is_some_and(|end| {
                end.is_finite() && end >= baseline * (1.0 + self.amount / 100.0)
            });

        // A rotating wheel can switch before every LIGHT. Record the decision
        // while the measurement is current, then consume it exactly once, at
        // the next exposure through that filter. A newer sample supersedes it.
        let mut pending = sample.get("pending")?.as_object()?.clone();
        if qualifies {
            pending.insert(observed, json!(frame_id));
        } else {
            pending.remove(&observed);
        }
        let source = pending
            .remove(&upcoming)
            .and_then(|id| id.as_str().map(str::to_owned));
        windows.insert(key, json!({"baseline": baseline, "values": values}));
        Some(Update {
            windows: Value::Object(windows),
            pending: Value::Object(pending),
            source,
        })
    }

    fn estimate(&self, samples: &[f64]) -> Option<f64> {
        if self.sample_size == 1 {
            return samples.last().copied();
        }
        if self.sample_size == 2 {
            return Some(samples.first()? / 2.0 + samples.last()? / 2.0);
        }
        if samples.len() < 3 {
            return None;
        }
        // Linear least squares on the equally spaced valid observations.
        // The intercept at the centered origin is the sample mean.
        let n = samples.len() as f64;
        let center = (n - 1.0) / 2.0;
        let mean = samples.iter().sum::<f64>() / n;
        let mut xx = 0.0;
        let mut xy = 0.0;
        for (i, y) in samples.iter().enumerate() {
            let x = i as f64 - center;
            xx += x * x;
            xy += x * (y - mean);
        }
        Some(mean + center * (xy / xx))
    }
}

fn positive(value: &Value) -> Option<f64> {
    value.as_f64().filter(|v| v.is_finite() && *v > 0.0)
}

fn parameter(trigger: &Value, name: &str, default: f64) -> Option<f64> {
    if trigger.get(name).is_none()
        && trigger.get(format!("{name}Definition")).is_none()
        && trigger.get(format!("{name}Expression")).is_none()
    {
        return Some(default);
    }
    super::expression_number(trigger, name).filter(|value| value.is_finite())
}

#[cfg(test)]
mod tests {
    use crate::sequence::dispatch;
    use serde_json::{Value, json};

    fn request(mut config: Value, windows: &Value, value: f64, filter: Option<&str>) -> Value {
        config["$type"] =
            json!("NINA.Sequencer.Trigger.Autofocus.AutofocusAfterHFRIncreaseTrigger");
        json!({
            "action": "triggerPlan", "moment": "before",
            "next": {"$type": "TakeExposure", "ImageType": "LIGHT"},
            "signals": {"filterName": filter, "lastHfr": 200.0, "hfrAtAutofocus": 1.0},
            "triggers": [{"node": config, "hfrSample": {
                "measurement": "valid", "filterKnown": true, "filter": filter,
                "frameId": "current", "value": value, "windows": windows, "pending": {}
            }}]
        })
    }

    fn step(config: &Value, state: &mut Value, value: f64, filter: Option<&str>) -> bool {
        let plan = dispatch(&request(config.clone(), state, value, filter)).unwrap();
        *state = plan["hfrUpdates"][0]["windows"].clone();
        assert!(state.is_object());
        !plan["due"].as_array().unwrap().is_empty()
    }

    #[test]
    fn default_window_uses_regression_from_three_samples_and_keeps_first_baseline() {
        let defaults = json!({});
        let mut state = json!({});
        assert!(!step(&defaults, &mut state, 2.0, None));
        assert!(!step(&defaults, &mut state, 2.31, None));
        // Last point is below threshold but the fitted endpoint is above 2.1.
        assert!(step(&defaults, &mut state, 2.05, None));
        for _ in 0..12 {
            step(&defaults, &mut state, 1.0, None);
        }
        assert_eq!(state["none"]["baseline"], 2.0);
        assert_eq!(state["none"]["values"].as_array().unwrap().len(), 10);
        // One high outlier at the end would have triggered the old last-value rule.
        assert!(!step(&defaults, &mut state, 2.5, None));
    }

    #[test]
    fn small_windows_use_their_median_and_imported_percentage() {
        let single = json!({"SampleSize": 1, "Amount":5, "AmountExpression":{"Definition":"25"}});
        let mut state = json!({});
        assert!(!step(&single, &mut state, 2.0, None));
        assert!(!step(&single, &mut state, 2.49, None));
        assert!(step(&single, &mut state, 2.5, None));
        assert_eq!(state["none"]["values"], json!([2.5]));
        let pair = json!({"SampleSizeDefinition":"2", "Amount":10.0});
        state = json!({});
        assert!(!step(&pair, &mut state, 2.0, None));
        assert!(!step(&pair, &mut state, 2.3, None));
        assert!(step(&pair, &mut state, 2.2, None));
    }

    #[test]
    fn filters_are_independent_and_another_filters_light_cannot_drive_focus() {
        let per_filter = json!({"SampleSize": 1});
        let mut state = json!({});
        assert!(!step(&per_filter, &mut state, 2.0, Some("R")));
        assert!(!step(&per_filter, &mut state, 4.0, Some("G")));
        assert!(!step(&per_filter, &mut state, 6.0, None));
        assert!(step(&per_filter, &mut state, 2.4, Some("R")));
        let mut input = request(per_filter, &state, 3.0, Some("R"));
        input["signals"]["filterName"] = json!("G");
        let plan = dispatch(&input).unwrap();
        assert_eq!(plan["due"], json!([]));
        assert_eq!(
            plan["hfrUpdates"][0]["windows"]["filter:R"]["values"],
            json!([3.0])
        );
        let all = json!({"SampleSize": 1, "TrendPerFilter": false});
        let mut state = json!({});
        assert!(!step(&all, &mut state, 2.0, Some("R")));
        assert!(step(&all, &mut state, 2.3, Some("G")));
    }

    #[test]
    fn rotating_filters_consume_one_ready_result_on_the_next_matching_light() {
        let mut windows = json!({});
        let mut pending = json!({});
        let mut advance = |id: &str, filter: &str, value: f64, next: &str| {
            let mut input = request(json!({"SampleSize": 1}), &windows, value, Some(filter));
            input["signals"]["filterName"] = json!(next);
            input["triggers"][0]["hfrSample"]["frameId"] = json!(id);
            input["triggers"][0]["hfrSample"]["pending"] = pending.clone();
            let plan = dispatch(&input).unwrap();
            let update = &plan["hfrUpdates"][0];
            windows = update["windows"].clone();
            pending = update["pending"].clone();
            assert!(pending.as_object().unwrap().len() <= 2);
            let source = update["source"].as_str().map(str::to_owned);
            assert_eq!(
                plan["due"].as_array().unwrap().len(),
                usize::from(source.is_some())
            );
            source
        };
        assert_eq!(advance("L1", "L", 2.0, "R"), None);
        assert_eq!(advance("R1", "R", 4.0, "L"), None);
        assert_eq!(advance("L2", "L", 2.8, "R"), None);
        assert_eq!(advance("R2", "R", 4.0, "B"), None);
        assert_eq!(advance("B1", "B", 7.0, "L").as_deref(), Some("L2"));
        // A skipped or failed runner cannot reissue the same decision.
        assert_eq!(advance("B2", "B", 7.0, "L"), None);
        assert!(pending.as_object().unwrap().is_empty());
    }

    #[test]
    fn even_a_shared_filter_trend_only_dispatches_at_the_matching_bin() {
        let config = json!({"SampleSize": 1, "TrendPerFilter": false});
        let mut state = json!({});
        assert!(!step(&config, &mut state, 2.0, None));
        let mut first = request(config.clone(), &state, 3.0, Some("L"));
        first["triggers"][0]["hfrSample"]["nextBin"] = json!(2);
        let plan = dispatch(&first).unwrap();
        assert_eq!(plan["due"], json!([]));
        let mut second = request(config, &json!({}), 1.0, Some("L"));
        let sample = &mut second["triggers"][0]["hfrSample"];
        sample["pending"] = plan["hfrUpdates"][0]["pending"].clone();
        sample["frameId"] = json!("binned");
        sample["bin"] = json!(2);
        sample["nextBin"] = json!(1);
        let plan = dispatch(&second).unwrap();
        assert_eq!(plan["due"], json!([0]));
        assert_eq!(plan["hfrUpdates"][0]["source"], "current");
        assert_eq!(plan["hfrUpdates"][0]["pending"], json!({}));
    }

    #[test]
    fn missing_invalid_or_old_samples_never_advance_the_window() {
        let config = json!({"SampleSize":1});
        let mut state = json!({});
        step(&config, &mut state, 2.0, None);
        let input = request(config, &state, 4.0, None);
        for (pointer, replacement) in [
            ("/moment", json!("after")),
            ("/next", Value::Null),
            ("/next/$type", json!("WaitForTime")),
            ("/next/ImageType", json!("DARK")),
            ("/triggers/0/hfrSample", Value::Null),
            ("/triggers/0/hfrSample/frameId", json!("")),
            ("/triggers/0/hfrSample/measurement", json!("pending")),
            ("/triggers/0/hfrSample/filterKnown", json!(false)),
            ("/triggers/0/hfrSample/value", json!("NaN")),
            ("/triggers/0/hfrSample/value", json!(0.0)),
            ("/triggers/0/hfrSample/value", Value::Null),
        ] {
            let mut test = input.clone();
            *test.pointer_mut(pointer).unwrap() = replacement;
            let plan = dispatch(&test).unwrap();
            assert_eq!(plan["due"], json!([]), "{pointer}");
            assert_eq!(plan["hfrUpdates"], json!([]), "{pointer}");
        }
    }

    #[test]
    fn invalid_settings_are_reported_instead_of_falling_back_to_defaults() {
        for config in [
            json!({"SampleSize":0}),
            json!({"SampleSize":-1}),
            json!({"SampleSize":1.5}),
            json!({"SampleSize":"NaN"}),
            json!({"SampleSize":2_147_483_648u64}),
            json!({"Amount":0}),
            json!({"Amount":"Infinity"}),
            json!({"Amount":"invalid"}),
            json!({"Amount":1, "AmountDefinition":"temperature + 1"}),
            json!({"TrendPerFilter":"false"}),
        ] {
            let plan = dispatch(&request(config.clone(), &json!({}), 2.0, None)).unwrap();
            assert_eq!(plan["unsupportedExpression"], json!([0]), "{config}");
            assert_eq!(plan["due"], json!([]));
            assert_eq!(plan["hfrUpdates"], json!([]));
        }
    }
}
