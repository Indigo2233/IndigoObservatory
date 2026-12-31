use serde_json::{Value, json};

mod hfr;

const CONTAINERS: &[&str] = &[
    "SequenceRootContainer",
    "StartAreaContainer",
    "TargetAreaContainer",
    "EndAreaContainer",
    "DeepSkyObjectContainer",
    "SequentialContainer",
    "ParallelContainer",
    "SmartExposure",
    "TakeManyExposures",
];

const KNOWN_INSTRUCTIONS: &[&str] = &[
    "TakeExposure",
    "SwitchFilter",
    "CoolCamera",
    "WarmCamera",
    "DewHeater",
    "SetUSBLimit",
    "SlewScopeToRaDec",
    "SlewScopeToAltAz",
    "Center",
    "CenterAndRotate",
    "SolveAndSync",
    "SolveAndRotate",
    "MoveRotatorMechanical",
    "StartGuiding",
    "StopGuiding",
    "Dither",
    "SetTracking",
    "FindHome",
    "OpenCover",
    "CloseCover",
    "ToggleLight",
    "SetBrightness",
    "MoveFocuserAbsolute",
    "MoveFocuserRelative",
    "RunAutofocus",
    "WaitForTime",
    "WaitForTimeSpan",
    "WaitForAltitude",
    "WaitUntilAboveHorizon",
    "WaitForSunAltitude",
    "WaitForMoonAltitude",
    "Annotation",
];

const KNOWN_CONDITIONS: &[&str] = &[
    "LoopCondition",
    "AltitudeCondition",
    "TimeCondition",
    "TimeSpanCondition",
    "AboveHorizonCondition",
    "SunAltitudeCondition",
    "MoonAltitudeCondition",
    "MoonIlluminationCondition",
];

const KNOWN_TRIGGERS: &[&str] = &[
    "MeridianFlipTrigger",
    "CenterAfterDriftTrigger",
    "DitherAfterExposures",
    "RestoreGuiding",
    "AutofocusAfterExposures",
    "AutofocusAfterTimeTrigger",
    "AutofocusAfterTemperatureChangeTrigger",
    "AutofocusAfterFilterChange",
    "AutofocusAfterHFRIncreaseTrigger",
];

pub(crate) fn dispatch(input: &Value) -> Result<Value, String> {
    let action = input
        .get("action")
        .and_then(Value::as_str)
        .ok_or_else(|| "sequence action is missing".to_string())?;
    match action {
        "classifyNode" => classify_node(input),
        "knownCondition" => Ok(json!(
            class_name(required_node(input)?)
                .map(is_known_condition)
                .unwrap_or(false)
        )),
        "knownTrigger" => Ok(json!(
            class_name(required_node(input)?)
                .map(is_known_trigger)
                .unwrap_or(false)
        )),
        "isContainer" => is_container_operation(input),
        "loopAllows" => loop_allows(input),
        "limitAllows" => limit_allows(input),
        "compareOrdered" => compare_ordered(input),
        "altitudeComparator" => altitude_comparator_operation(input),
        "altitudeOffset" => altitude_offset_operation(input),
        "aboveHorizonOffset" => above_horizon_offset_operation(input),
        "insertedInstructions" => inserted_instructions_operation(input),
        "triggerRunner" => trigger_runner(input),
        "triggerPlan" => trigger_plan(input),
        "canContinue" => can_continue(input),
        "nextChild" => next_child(input),
        "errorOutcome" => error_outcome(input),
        "meridianFlipDue" => meridian_flip_due_operation(input),
        "meridianWindowOpen" => meridian_window_open_operation(input),
        "equatorialSeparation" => equatorial_separation_operation(input),
        "noteLight" => note_light(input),
        "nextIsLight" => next_is_light_operation(input),
        _ => Err(format!("unknown sequence action: {action}")),
    }
}

fn classify_node(input: &Value) -> Result<Value, String> {
    let node = required_node(input)?;
    let class_name = class_name(node).unwrap_or("");
    let kind = if class_name == "ParkScope" || class_name == "UnparkScope" {
        "mountUnsupported"
    } else if class_name == "MessageBox" {
        "message"
    } else if class_name == "ParallelContainer" {
        "parallel"
    } else if is_container(class_name) {
        "container"
    } else if is_known_instruction(class_name) {
        "instruction"
    } else {
        "unknown"
    };
    Ok(json!({
        "className": class_name,
        "kind": kind,
        "knownCondition": is_known_condition(class_name),
        "knownTrigger": is_known_trigger(class_name),
        "unsupportedExpression": node_has_unsupported_expression(node),
        "attempts": int_field(node, "Attempts").unwrap_or(1).max(1),
        "errorBehavior": int_field(node, "ErrorBehavior").unwrap_or(0),
    }))
}

fn is_container_operation(input: &Value) -> Result<Value, String> {
    let class_name = input
        .get("className")
        .and_then(Value::as_str)
        .ok_or_else(|| "className is missing".to_string())?;
    Ok(json!(is_container(class_name)))
}

fn loop_allows(input: &Value) -> Result<Value, String> {
    let condition = required_node(input)?;
    let completed = integer(input, "completed").unwrap_or(0);
    let limit = expression_number(condition, "Iterations").unwrap_or(2.0);
    Ok(json!((completed as f64) < limit))
}

fn limit_allows(input: &Value) -> Result<Value, String> {
    let condition = required_node(input)?;
    let signals = input.get("signals").cloned().unwrap_or_else(|| json!({}));
    let started_at = input
        .get("startedAtMillis")
        .and_then(Value::as_i64)
        .unwrap_or(0);
    let result = limit_decision(condition, &signals, started_at)?;
    Ok(json!({
        "allows": result.allows,
        "unavailable": result.unavailable,
    }))
}

fn compare_ordered(input: &Value) -> Result<Value, String> {
    let value = number(input, "value").ok_or_else(|| "value is missing".to_string())?;
    let threshold = number(input, "threshold").ok_or_else(|| "threshold is missing".to_string())?;
    let comparator = integer(input, "comparator").unwrap_or(3);
    Ok(json!(compare_order(value, threshold, comparator)))
}

fn altitude_offset_operation(input: &Value) -> Result<Value, String> {
    Ok(json!(altitude_offset(required_node(input)?)))
}

fn above_horizon_offset_operation(input: &Value) -> Result<Value, String> {
    Ok(json!(above_horizon_offset(required_node(input)?)))
}

fn altitude_comparator_operation(input: &Value) -> Result<Value, String> {
    Ok(json!(altitude_comparator(required_node(input)?)))
}

fn inserted_instructions_operation(input: &Value) -> Result<Value, String> {
    let trigger = required_node(input)?;
    let settings = input.get("settings").cloned().unwrap_or_else(|| json!({}));
    Ok(json!(inserted_instructions(trigger, &settings)))
}

fn trigger_runner(input: &Value) -> Result<Value, String> {
    let trigger = required_node(input)?;
    let runner = trigger.get("TriggerRunner");
    let items = runner
        .and_then(|value| value.get("Items"))
        .and_then(|value| value.get("$values"))
        .or_else(|| runner.and_then(|value| value.get("$values")))
        .and_then(Value::as_array)
        .cloned()
        .unwrap_or_default();
    let class_names = items.iter().filter_map(class_name).collect::<Vec<_>>();
    Ok(json!({
        "present": !items.is_empty(),
        "classNames": class_names,
    }))
}

fn trigger_plan(input: &Value) -> Result<Value, String> {
    let moment = input
        .get("moment")
        .and_then(Value::as_str)
        .unwrap_or("before");
    let next = input.get("next").filter(|value| !value.is_null());
    let signals = input.get("signals").cloned().unwrap_or_else(|| json!({}));
    let settings = input.get("settings").cloned().unwrap_or_else(|| json!({}));
    let entries = input
        .get("triggers")
        .and_then(Value::as_array)
        .ok_or_else(|| "triggers are missing".to_string())?;

    let mut unknown = Vec::new();
    let mut unsupported = Vec::new();
    let mut due = Vec::new();
    let mut hfr_updates = Vec::new();
    for (index, entry) in entries.iter().enumerate() {
        let trigger = entry
            .get("node")
            .ok_or_else(|| format!("trigger {index} node is missing"))?;
        let status = entry
            .get("status")
            .and_then(Value::as_str)
            .unwrap_or("CREATED");
        if status == "DISABLED" || status == "SKIPPED" {
            continue;
        }
        let Some(class_name) = class_name(trigger) else {
            unknown.push(index);
            continue;
        };
        if !is_known_trigger(class_name) {
            unknown.push(index);
            continue;
        }
        if node_has_unsupported_expression(trigger) {
            unsupported.push(index);
            continue;
        }
        if class_name == "AutofocusAfterHFRIncreaseTrigger" {
            let Some(settings) = hfr::Settings::parse(trigger) else {
                unsupported.push(index);
                continue;
            };
            if moment == "before"
                && next_is_light(next)
                && let Some(sample) = entry.get("hfrSample")
                && let Some(update) =
                    settings.observe(sample, signal_string(&signals, "filterName"))
            {
                hfr_updates.push(json!({
                    "index": index, "windows": update.windows,
                    "pending": update.pending, "source": update.source,
                }));
                if update.source.is_some() {
                    due.push(index);
                }
            }
            continue;
        }
        if moment == "before" {
            let light_count = entry.get("lightCount").and_then(Value::as_i64).unwrap_or(0);
            let meridian_fired = entry
                .get("meridianFired")
                .and_then(Value::as_bool)
                .unwrap_or(false);
            if should_trigger_before(
                trigger,
                next,
                &signals,
                &settings,
                light_count,
                meridian_fired,
            )? {
                due.push(index);
            }
        }
    }
    Ok(json!({
        "unknown": unknown,
        "unsupportedExpression": unsupported,
        "due": due,
        "hfrUpdates": hfr_updates,
    }))
}

fn can_continue(input: &Value) -> Result<Value, String> {
    let containers = input
        .get("containers")
        .and_then(Value::as_array)
        .ok_or_else(|| "containers are missing".to_string())?;
    for (container_index, container) in containers.iter().enumerate() {
        let conditions = container
            .get("conditions")
            .and_then(Value::as_array)
            .ok_or_else(|| format!("container {container_index} conditions are missing"))?;
        let active_conditions = conditions
            .iter()
            .filter(|condition| {
                let status = condition
                    .get("status")
                    .and_then(Value::as_str)
                    .unwrap_or("CREATED");
                status != "SKIPPED" && status != "DISABLED"
            })
            .collect::<Vec<_>>();
        let iterations = container
            .get("iterations")
            .and_then(Value::as_i64)
            .unwrap_or(0);
        let started_at = container
            .get("startedAtMillis")
            .and_then(Value::as_i64)
            .unwrap_or(0);
        if active_conditions.is_empty() {
            if iterations >= 1 {
                return Ok(container_decision(false, None, None));
            }
            continue;
        }
        for condition in &active_conditions {
            let node = condition
                .get("node")
                .ok_or_else(|| "condition node is missing".to_string())?;
            let Some(class_name) = class_name(node) else {
                return Ok(container_decision(false, Some(""), None));
            };
            if !is_known_condition(class_name) {
                return Ok(container_decision(false, Some(class_name), None));
            }
            if class_name != "LoopCondition" {
                continue;
            }
            let completed = condition
                .get("completedIterations")
                .and_then(Value::as_i64)
                .or_else(|| int_field(node, "CompletedIterations").map(i64::from))
                .unwrap_or(0);
            let limit = expression_number(node, "Iterations").unwrap_or(2.0);
            if (completed as f64).partial_cmp(&limit) != Some(std::cmp::Ordering::Less) {
                return Ok(container_decision(false, None, None));
            }
        }
        for condition in active_conditions {
            let node = condition
                .get("node")
                .ok_or_else(|| "condition node is missing".to_string())?;
            let Some(class_name) = class_name(node) else {
                return Ok(container_decision(false, Some(""), None));
            };
            if class_name == "LoopCondition" {
                continue;
            }
            let signals = condition
                .get("signals")
                .cloned()
                .unwrap_or_else(|| json!({}));
            let decision = if class_name == "TimeCondition" {
                let deadline = condition.get("deadlineMillis").and_then(Value::as_i64);
                match deadline {
                    Some(deadline) => LimitDecision {
                        allows: signals
                            .get("nowMillis")
                            .and_then(Value::as_i64)
                            .unwrap_or(0)
                            < deadline,
                        unavailable: None,
                    },
                    None => LimitDecision {
                        allows: false,
                        unavailable: Some("Time provider unavailable".to_string()),
                    },
                }
            } else {
                limit_decision(node, &signals, started_at)?
            };
            if decision.unavailable.is_some() || !decision.allows {
                return Ok(container_decision(false, None, decision.unavailable));
            }
        }
    }
    Ok(container_decision(true, None, None))
}

fn container_decision(allows: bool, unknown: Option<&str>, unavailable: Option<String>) -> Value {
    json!({
        "allows": allows,
        "unknown": unknown,
        "unavailable": unavailable,
    })
}

fn next_child(input: &Value) -> Result<Value, String> {
    let statuses = input
        .get("statuses")
        .and_then(Value::as_array)
        .ok_or_else(|| "child statuses are missing".to_string())?;
    let index = statuses
        .iter()
        .position(|status| status.as_str().unwrap_or("CREATED") == "CREATED");
    Ok(json!(index))
}

fn error_outcome(input: &Value) -> Result<Value, String> {
    let node = required_node(input)?;
    let outcome = match int_field(node, "ErrorBehavior").unwrap_or(0) {
        1 => "skipRest",
        2 => "abort",
        3 => "jumpToEnd",
        _ => "continue",
    };
    Ok(json!(outcome))
}

fn meridian_flip_due_operation(input: &Value) -> Result<Value, String> {
    let minutes = number(input, "minutesToMeridian")
        .ok_or_else(|| "minutesToMeridian is missing".to_string())?;
    let settings = input.get("settings").cloned().unwrap_or_else(|| json!({}));
    Ok(json!(meridian_flip_due(minutes, &settings)))
}

fn meridian_window_open_operation(input: &Value) -> Result<Value, String> {
    let minutes = number(input, "minutesToMeridian")
        .ok_or_else(|| "minutesToMeridian is missing".to_string())?;
    let settings = input.get("settings").cloned().unwrap_or_else(|| json!({}));
    Ok(json!(meridian_window_open(minutes, &settings)))
}

fn equatorial_separation_operation(input: &Value) -> Result<Value, String> {
    let ra1 = number(input, "raHours1").ok_or_else(|| "raHours1 is missing".to_string())?;
    let dec1 = number(input, "decDeg1").ok_or_else(|| "decDeg1 is missing".to_string())?;
    let ra2 = number(input, "raHours2").ok_or_else(|| "raHours2 is missing".to_string())?;
    let dec2 = number(input, "decDeg2").ok_or_else(|| "decDeg2 is missing".to_string())?;
    Ok(json!(equatorial_separation_arcmin(ra1, dec1, ra2, dec2)))
}

fn note_light(input: &Value) -> Result<Value, String> {
    let triggers = input
        .get("triggers")
        .and_then(Value::as_array)
        .ok_or_else(|| "triggers are missing".to_string())?;
    let counts = triggers
        .iter()
        .map(|entry| {
            let count = entry.get("lightCount").and_then(Value::as_i64).unwrap_or(0);
            let class_name = entry.get("node").and_then(class_name).unwrap_or_default();
            if matches!(
                class_name,
                "DitherAfterExposures" | "AutofocusAfterExposures" | "CenterAfterDriftTrigger"
            ) {
                count + 1
            } else {
                count
            }
        })
        .collect::<Vec<_>>();
    Ok(json!(counts))
}

fn next_is_light_operation(input: &Value) -> Result<Value, String> {
    Ok(json!(next_is_light(Some(required_node(input)?))))
}

struct LimitDecision {
    allows: bool,
    unavailable: Option<String>,
}

fn limit_decision(
    condition: &Value,
    signals: &Value,
    started_at: i64,
) -> Result<LimitDecision, String> {
    let class_name = required_class_name(condition)?;
    Ok(match class_name {
        "AltitudeCondition" => {
            let Some(altitude) = signal_number(signals, "altitudeDeg") else {
                return Ok(LimitDecision {
                    allows: false,
                    unavailable: Some(
                        "Target altitude unavailable. Set the observing site and target coordinates."
                            .to_string(),
                    ),
                });
            };
            if signal_bool(signals, "altitudeRising") == Some(true) {
                LimitDecision {
                    allows: true,
                    unavailable: None,
                }
            } else {
                LimitDecision {
                    allows: altitude >= altitude_offset(condition),
                    unavailable: None,
                }
            }
        }
        "AboveHorizonCondition" => {
            let Some(altitude) = signal_number(signals, "altitudeDeg") else {
                return Ok(LimitDecision {
                    allows: false,
                    unavailable: Some(
                        "Target altitude unavailable. Set the observing site and target coordinates."
                            .to_string(),
                    ),
                });
            };
            if let Some(horizon_altitude) = signal_number(signals, "horizonAltitudeDeg") {
                let threshold = horizon_altitude + above_horizon_offset(condition);
                LimitDecision {
                    allows: altitude >= threshold,
                    unavailable: None,
                }
            } else if signal_bool(signals, "altitudeRising") == Some(true) {
                LimitDecision {
                    allows: true,
                    unavailable: None,
                }
            } else {
                LimitDecision {
                    allows: altitude >= altitude_offset(condition),
                    unavailable: None,
                }
            }
        }
        "SunAltitudeCondition" => {
            let Some(altitude) = signal_number(signals, "sunAltitudeDeg") else {
                return Ok(LimitDecision {
                    allows: false,
                    unavailable: Some(
                        "Solar altitude unavailable. Set the observing site.".to_string(),
                    ),
                });
            };
            LimitDecision {
                allows: !compare_order(
                    altitude,
                    altitude_offset(condition),
                    altitude_comparator(condition),
                ),
                unavailable: None,
            }
        }
        "MoonAltitudeCondition" => {
            let Some(altitude) = signal_number(signals, "moonAltitudeDeg") else {
                return Ok(LimitDecision {
                    allows: false,
                    unavailable: Some(
                        "Lunar altitude unavailable. Set the observing site.".to_string(),
                    ),
                });
            };
            LimitDecision {
                allows: !compare_order(
                    altitude,
                    altitude_offset(condition),
                    altitude_comparator(condition),
                ),
                unavailable: None,
            }
        }
        "MoonIlluminationCondition" => {
            let Some(illumination) = signal_number(signals, "moonIlluminationPct") else {
                return Ok(LimitDecision {
                    allows: false,
                    unavailable: None,
                });
            };
            let limit = expression_number(condition, "UserMoonIllumination").unwrap_or(0.0);
            LimitDecision {
                allows: !compare_order(
                    illumination,
                    limit,
                    int_field(condition, "Comparator").unwrap_or(3).into(),
                ),
                unavailable: None,
            }
        }
        "TimeCondition" => {
            let now = signals
                .get("nowMillis")
                .and_then(Value::as_i64)
                .unwrap_or(0);
            let deadline = signals.get("timeDeadlineMillis").and_then(Value::as_i64);
            match deadline {
                Some(deadline) => LimitDecision {
                    allows: now < deadline,
                    unavailable: None,
                },
                None => LimitDecision {
                    allows: false,
                    unavailable: Some("Time provider unavailable".to_string()),
                },
            }
        }
        "TimeSpanCondition" => {
            let seconds = expression_number(condition, "TimeSpan")
                .map(|minutes| minutes * 60.0)
                .unwrap_or_else(|| {
                    number_field(condition, "Hours").unwrap_or(0.0) * 3600.0
                        + number_field(condition, "Minutes").unwrap_or(0.0) * 60.0
                        + number_field(condition, "Seconds").unwrap_or(0.0)
                });
            let now = signal_number(signals, "nowMillis").unwrap_or(0.0);
            LimitDecision {
                allows: now - (started_at as f64) < (seconds * 1000.0) as i64 as f64,
                unavailable: None,
            }
        }
        "LoopCondition" => LimitDecision {
            allows: true,
            unavailable: None,
        },
        _ => LimitDecision {
            allows: true,
            unavailable: None,
        },
    })
}

#[allow(clippy::too_many_arguments)]
fn should_trigger_before(
    trigger: &Value,
    next: Option<&Value>,
    signals: &Value,
    settings: &Value,
    light_count: i64,
    meridian_fired: bool,
) -> Result<bool, String> {
    let class_name = required_class_name(trigger)?;
    Ok(match class_name {
        "MeridianFlipTrigger" => {
            if meridian_fired {
                false
            } else {
                signal_number(signals, "minutesToMeridian")
                    .is_some_and(|minutes| meridian_flip_due(minutes, settings))
            }
        }
        "CenterAfterDriftTrigger" => next_is_light(next) && interval_due(trigger, light_count, 1),
        "DitherAfterExposures" => next_is_light(next) && interval_due(trigger, light_count, 3),
        "RestoreGuiding" => next_is_light(next),
        "AutofocusAfterExposures" => next_is_light(next) && interval_due(trigger, light_count, 5),
        "AutofocusAfterTimeTrigger" => {
            let minutes = expression_number(trigger, "Amount").unwrap_or(30.0);
            signal_number(signals, "minutesSinceAutofocus").unwrap_or(f64::INFINITY) >= minutes
        }
        "AutofocusAfterTemperatureChangeTrigger" => {
            let delta = expression_number(trigger, "Amount").unwrap_or(5.0);
            match (
                signal_number(signals, "temperatureC"),
                signal_number(signals, "temperatureAtAutofocus"),
            ) {
                (Some(now), Some(then)) => (now - then).abs() >= delta,
                _ => false,
            }
        }
        "AutofocusAfterFilterChange" => {
            match (
                signal_string(signals, "filterName"),
                signal_string(signals, "filterAtAutofocus"),
            ) {
                (Some(now), Some(then)) => now != then,
                _ => false,
            }
        }
        _ => false,
    })
}

fn interval_due(trigger: &Value, light_count: i64, default_interval: i64) -> bool {
    let interval = expression_number(trigger, "AfterExposures")
        .map(|value| value as i64)
        .unwrap_or(default_interval);
    interval > 0 && light_count >= interval
}

fn next_is_light(next: Option<&Value>) -> bool {
    let Some(next) = next else {
        return false;
    };
    if class_name(next) != Some("TakeExposure") {
        return false;
    }
    text_field(next, "ImageType")
        .filter(|value| !value.trim().is_empty())
        .unwrap_or("LIGHT")
        .eq_ignore_ascii_case("LIGHT")
}

fn inserted_instructions(trigger: &Value, settings: &Value) -> Vec<&'static str> {
    match class_name(trigger) {
        Some("MeridianFlipTrigger") => {
            let mut values = vec!["StopGuiding", "SlewScopeToRaDec"];
            if settings
                .get("recenterAfterFlip")
                .and_then(Value::as_bool)
                .unwrap_or(true)
            {
                values.push("Center");
            }
            if settings
                .get("autofocusAfterFlip")
                .and_then(Value::as_bool)
                .unwrap_or(false)
            {
                values.push("RunAutofocus");
            }
            values.push("StartGuiding");
            values
        }
        Some("CenterAfterDriftTrigger") => vec!["Center"],
        Some("DitherAfterExposures") => vec!["Dither"],
        Some("RestoreGuiding") => vec!["StartGuiding"],
        Some(
            "AutofocusAfterExposures"
            | "AutofocusAfterTemperatureChangeTrigger"
            | "AutofocusAfterTimeTrigger"
            | "AutofocusAfterFilterChange"
            | "AutofocusAfterHFRIncreaseTrigger",
        ) => vec!["RunAutofocus"],
        _ => Vec::new(),
    }
}

fn compare_order(value: f64, threshold: f64, comparator: i64) -> bool {
    match comparator {
        0 => (value - threshold).abs() < 0.5,
        1 => value < threshold,
        2 => value <= threshold,
        3 => value > threshold,
        4 => value >= threshold,
        5 => (value - threshold).abs() >= 0.5,
        _ => value > threshold,
    }
}

fn meridian_flip_due(minutes_to_meridian: f64, settings: &Value) -> bool {
    let past = -minutes_to_meridian;
    let until = minutes_to_meridian;
    let pause_before = settings
        .get("pauseTimeBeforeMeridian")
        .and_then(Value::as_f64)
        .unwrap_or(0.0);
    let after = settings
        .get("minutesAfterMeridian")
        .and_then(Value::as_f64)
        .unwrap_or(0.0);
    let max_after = settings
        .get("maxMinutesAfterMeridian")
        .and_then(Value::as_f64)
        .unwrap_or(0.0);
    let in_pause = pause_before > 0.0 && until > 0.0 && until <= pause_before;
    let in_window = past >= after && (max_after <= 0.0 || past <= max_after);
    in_pause || in_window
}

fn meridian_window_open(minutes_to_meridian: f64, settings: &Value) -> bool {
    let after = settings
        .get("minutesAfterMeridian")
        .and_then(Value::as_f64)
        .unwrap_or(0.0);
    -minutes_to_meridian >= after
}

fn equatorial_separation_arcmin(
    ra_hours_1: f64,
    dec_deg_1: f64,
    ra_hours_2: f64,
    dec_deg_2: f64,
) -> f64 {
    let mut delta_ra = (ra_hours_1 - ra_hours_2) * 15.0;
    while delta_ra > 180.0 {
        delta_ra -= 360.0;
    }
    while delta_ra < -180.0 {
        delta_ra += 360.0;
    }
    let ra_arc = delta_ra * dec_deg_2.to_radians().cos();
    ra_arc.hypot(dec_deg_1 - dec_deg_2) * 60.0
}

fn altitude_comparator(node: &Value) -> i64 {
    int_field(node, "Comparator")
        .or_else(|| {
            node.get("Data")
                .and_then(|value| int_field(value, "Comparator"))
        })
        .map(i64::from)
        .unwrap_or(3)
}

fn altitude_offset(node: &Value) -> f64 {
    number_field(node, "AltitudeOffset")
        .or_else(|| {
            node.get("Data")
                .and_then(|value| number_field(value, "Offset"))
        })
        .unwrap_or(30.0)
}

fn above_horizon_offset(node: &Value) -> f64 {
    number_field(node, "AltitudeOffset")
        .or_else(|| {
            node.get("Data")
                .and_then(|value| number_field(value, "Offset"))
        })
        .unwrap_or(0.0)
}

fn required_node(input: &Value) -> Result<&Value, String> {
    input
        .get("node")
        .filter(|value| value.is_object())
        .ok_or_else(|| "sequence node is missing".to_string())
}

fn required_class_name(node: &Value) -> Result<&str, String> {
    class_name(node).ok_or_else(|| "sequence node class is missing".to_string())
}

fn class_name(node: &Value) -> Option<&str> {
    node.get("$type").and_then(Value::as_str).map(|value| {
        let full = value.split(',').next().unwrap_or(value).trim();
        full.rsplit('.').next().unwrap_or(full)
    })
}

fn is_container(class_name: &str) -> bool {
    CONTAINERS.contains(&class_name)
}

fn is_known_instruction(class_name: &str) -> bool {
    KNOWN_INSTRUCTIONS.contains(&class_name)
}

fn is_known_condition(class_name: &str) -> bool {
    KNOWN_CONDITIONS.contains(&class_name)
}

fn is_known_trigger(class_name: &str) -> bool {
    KNOWN_TRIGGERS.contains(&class_name)
}

fn number(value: &Value, key: &str) -> Option<f64> {
    value.get(key).and_then(|value| match value {
        Value::Number(number) => number.as_f64(),
        Value::String(text) => parse_number(text),
        _ => None,
    })
}

fn integer(value: &Value, key: &str) -> Option<i64> {
    value.get(key).and_then(|value| match value {
        Value::Number(number) => number.as_i64(),
        Value::String(text) => text.parse().ok(),
        _ => None,
    })
}

fn number_field(node: &Value, name: &str) -> Option<f64> {
    node.get(name).and_then(|value| match value {
        Value::Number(number) => number.as_f64(),
        Value::String(text) => parse_number(text),
        _ => None,
    })
}

fn parse_number(text: &str) -> Option<f64> {
    match text {
        "NaN" => Some(f64::NAN),
        "Infinity" => Some(f64::INFINITY),
        "-Infinity" => Some(f64::NEG_INFINITY),
        _ => text.parse().ok(),
    }
}

fn int_field(node: &Value, name: &str) -> Option<i32> {
    node.get(name).and_then(|value| match value {
        Value::Number(number) => number.as_i64().and_then(|value| i32::try_from(value).ok()),
        Value::String(text) => text.parse().ok(),
        _ => None,
    })
}

fn text_field<'a>(node: &'a Value, name: &str) -> Option<&'a str> {
    node.get(name).and_then(Value::as_str)
}

fn expression_definition<'a>(node: &'a Value, name: &str) -> Option<&'a str> {
    let expression_name = format!("{name}Expression");
    if let Some(definition) = node
        .get(&expression_name)
        .and_then(|value| value.get("Definition"))
        .and_then(Value::as_str)
        .filter(|value| !value.trim().is_empty())
    {
        return Some(definition);
    }
    let definition_name = format!("{name}Definition");
    if let Some(definition) = node
        .get(&definition_name)
        .and_then(Value::as_str)
        .filter(|value| !value.trim().is_empty())
    {
        return Some(definition);
    }
    node.get(name).and_then(|value| match value {
        Value::String(text) => Some(text.as_str()),
        _ => None,
    })
}

fn expression_number(node: &Value, name: &str) -> Option<f64> {
    expression_definition(node, name)
        .and_then(|value| value.parse().ok())
        .or_else(|| number_field(node, name))
}

fn node_has_unsupported_expression(node: &Value) -> bool {
    let Some(fields) = node.as_object() else {
        return false;
    };
    fields.iter().any(|(name, value)| {
        if name.ends_with("Definition") {
            return value.as_str().is_some_and(|definition| {
                !definition.trim().is_empty() && definition.parse::<f64>().is_err()
            });
        }
        if name.ends_with("Expression") {
            return value
                .get("Definition")
                .and_then(Value::as_str)
                .is_some_and(|definition| {
                    !definition.trim().is_empty() && definition.parse::<f64>().is_err()
                });
        }
        false
    })
}

fn signal_number(signals: &Value, name: &str) -> Option<f64> {
    number_field(signals, name)
}

fn signal_bool(signals: &Value, name: &str) -> Option<bool> {
    signals.get(name).and_then(Value::as_bool)
}

fn signal_string<'a>(signals: &'a Value, name: &str) -> Option<&'a str> {
    signals.get(name).and_then(Value::as_str)
}

#[cfg(test)]
mod tests {
    use super::dispatch;
    use serde_json::{Value, json};

    fn node(class_name: &str, fields: serde_json::Value) -> serde_json::Value {
        let mut value = json!({
            "$type": format!("NINA.Sequencer.{class_name}, NINA.Sequencer"),
        });
        if let (Some(target), Some(source)) = (value.as_object_mut(), fields.as_object()) {
            for (key, value) in source {
                target.insert(key.clone(), value.clone());
            }
        }
        value
    }

    #[test]
    fn classifies_containers_instructions_and_unknown_nodes() {
        let container = dispatch(&json!({
            "action": "classifyNode",
            "node": node("Container.SequentialContainer", json!({})),
        }))
        .expect("container classification");
        assert_eq!(container["kind"], "container");

        let exposure = dispatch(&json!({
            "action": "classifyNode",
            "node": node("SequenceItem.Imaging.TakeExposure", json!({})),
        }))
        .expect("instruction classification");
        assert_eq!(exposure["kind"], "instruction");

        let unknown = dispatch(&json!({
            "action": "classifyNode",
            "node": node("SequenceItem.Plugin.Unknown", json!({})),
        }))
        .expect("unknown classification");
        assert_eq!(unknown["kind"], "unknown");

        let missing_type = dispatch(&json!({
            "action": "classifyNode",
            "node": {"$id": "missing-type"},
        }))
        .expect("missing type classification");
        assert_eq!(missing_type["kind"], "unknown");
        assert_eq!(missing_type["className"], "");

        assert_eq!(
            dispatch(&json!({
                "action": "isContainer",
                "className": "ParallelContainer",
            }))
            .expect("container name"),
            true
        );
        assert_eq!(
            dispatch(&json!({
                "action": "isContainer",
                "className": "TakeExposure",
            }))
            .expect("instruction name"),
            false
        );
    }

    #[test]
    fn conditions_cover_loops_altitude_time_span_and_missing_signals() {
        let loop_condition = node(
            "Conditions.LoopCondition",
            json!({"Iterations": 3, "CompletedIterations": 2}),
        );
        assert_eq!(
            dispatch(&json!({
                "action": "loopAllows",
                "node": loop_condition,
                "completed": 2,
            }))
            .expect("loop"),
            true
        );

        let altitude = node(
            "Conditions.AltitudeCondition",
            json!({"AltitudeOffset": 30}),
        );
        assert_eq!(
            dispatch(&json!({
                "action": "limitAllows",
                "node": altitude,
                "signals": {"altitudeDeg": 20.0, "altitudeRising": true},
                "startedAtMillis": 0,
            }))
            .expect("altitude")["allows"],
            true
        );

        let span = node(
            "Conditions.TimeSpanCondition",
            json!({"Hours": 0, "Minutes": 0, "Seconds": 3}),
        );
        assert_eq!(
            dispatch(&json!({
                "action": "limitAllows",
                "node": span,
                "signals": {"nowMillis": 2000},
                "startedAtMillis": 0,
            }))
            .expect("time span")["allows"],
            true
        );
    }

    #[test]
    fn trigger_plan_preserves_list_order_and_separates_validation_from_due() {
        let dither = node(
            "Trigger.Guider.DitherAfterExposures",
            json!({"AfterExposures": 2}),
        );
        let unknown = node("Trigger.Plugin.Unknown", json!({}));
        let result = dispatch(&json!({
            "action": "triggerPlan",
            "moment": "before",
            "next": node("SequenceItem.Imaging.TakeExposure", json!({"ImageType": "LIGHT"})),
            "signals": {},
            "settings": {},
            "triggers": [
                {"node": dither, "status": "CREATED", "lightCount": 2, "meridianFired": false},
                {"node": unknown, "status": "CREATED", "lightCount": 0, "meridianFired": false}
            ],
        }))
        .expect("trigger plan");
        assert_eq!(result["due"], json!([0]));
        assert_eq!(result["unknown"], json!([1]));

        let missing_type = dispatch(&json!({
            "action": "triggerPlan",
            "moment": "before",
            "next": node("SequenceItem.Imaging.TakeExposure", json!({"ImageType": "LIGHT"})),
            "signals": {},
            "settings": {},
            "triggers": [{
                "node": {"$id": "missing-trigger-type"},
                "status": "CREATED",
                "lightCount": 0,
                "meridianFired": false,
            }],
        }))
        .expect("missing trigger type");
        assert_eq!(missing_type["unknown"], json!([0]));
    }

    #[test]
    fn trigger_plan_executes_all_due_entries_in_input_order() {
        let dither = node(
            "Trigger.Guider.DitherAfterExposures",
            json!({"AfterExposures": 1}),
        );
        let center = node(
            "Trigger.Plating.CenterAfterDriftTrigger",
            json!({"AfterExposures": 1}),
        );
        let result = dispatch(&json!({
            "action": "triggerPlan",
            "moment": "before",
            "next": node("SequenceItem.Imaging.TakeExposure", json!({"ImageType": "LIGHT"})),
            "signals": {},
            "settings": {},
            "triggers": [
                {"node": dither, "status": "CREATED", "lightCount": 1, "meridianFired": false},
                {"node": center, "status": "CREATED", "lightCount": 1, "meridianFired": false}
            ],
        }))
        .expect("ordered triggers");
        assert_eq!(result["due"], json!([0, 1]));
    }

    #[test]
    fn trigger_runner_reads_the_nested_items_collection() {
        let trigger = node(
            "Trigger.Guider.DitherAfterExposures",
            json!({
                "TriggerRunner": {
                    "$type": "NINA.Sequencer.Container.SequentialContainer, NINA.Sequencer",
                    "Items": {
                        "$type": "System.Collections.ObjectModel.ObservableCollection`1",
                        "$values": [
                            {
                                "$type": "NINA.Sequencer.SequenceItem.Guider.Dither, NINA.Sequencer"
                            }
                        ]
                    }
                }
            }),
        );
        let result = dispatch(&json!({
            "action": "triggerRunner",
            "node": trigger,
        }))
        .expect("trigger runner");
        assert_eq!(result["present"], true);
        assert_eq!(result["classNames"], json!(["Dither"]));
    }

    #[test]
    fn container_decision_checks_loop_and_parent_conditions() {
        let decision = dispatch(&json!({
            "action": "canContinue",
            "containers": [
                {
                    "iterations": 0,
                    "startedAtMillis": 0,
                    "conditions": [{
                        "node": node("Conditions.LoopCondition", json!({"Iterations": 2})),
                        "status": "CREATED",
                        "completedIterations": 0,
                    }]
                },
                {
                    "iterations": 0,
                    "startedAtMillis": 0,
                    "conditions": [{
                        "node": node("Conditions.AltitudeCondition", json!({"AltitudeOffset": 30})),
                        "status": "CREATED",
                        "signals": {"altitudeDeg": 50.0, "altitudeRising": false},
                    }]
                }
            ]
        }))
        .expect("container decision");
        assert_eq!(decision["allows"], true);
    }

    #[test]
    fn exhausted_loop_short_circuits_missing_limit_signals_and_parents() {
        let decision = dispatch(&json!({
            "action": "canContinue",
            "containers": [{
                "iterations": 0,
                "startedAtMillis": 0,
                "conditions": [
                    {
                        "node": node("Conditions.AltitudeCondition", json!({"AltitudeOffset": 30})),
                        "status": "CREATED",
                        "signals": {},
                    },
                    {
                        "node": node("Conditions.LoopCondition", json!({"Iterations": 1})),
                        "status": "CREATED",
                        "completedIterations": 1,
                    }
                ]
            }]
        }))
        .expect("loop short circuit");
        assert_eq!(decision["allows"], false);
        assert_eq!(decision["unavailable"], Value::Null);

        let parent_decision = dispatch(&json!({
            "action": "canContinue",
            "containers": [
                {
                    "iterations": 1,
                    "startedAtMillis": 0,
                    "conditions": []
                },
                {
                    "iterations": 0,
                    "startedAtMillis": 0,
                    "conditions": [{
                        "node": node("Conditions.AltitudeCondition", json!({"AltitudeOffset": 30})),
                        "status": "CREATED",
                        "signals": {},
                    }]
                }
            ]
        }))
        .expect("parent short circuit");
        assert_eq!(parent_decision["allows"], false);
        assert_eq!(parent_decision["unavailable"], Value::Null);
    }

    #[test]
    fn time_span_uses_kotlin_millisecond_truncation() {
        let condition = node(
            "Conditions.TimeSpanCondition",
            json!({"TimeSpanDefinition": "0.00001665"}),
        );
        let result = dispatch(&json!({
            "action": "limitAllows",
            "node": condition,
            "signals": {"nowMillis": 0},
            "startedAtMillis": 0,
        }))
        .expect("fractional time span");
        assert_eq!(result["allows"], false);
    }

    #[test]
    fn non_finite_loop_limits_match_the_legacy_less_than_rule() {
        let nan_limit = dispatch(&json!({
            "action": "canContinue",
            "containers": [{
                "iterations": 0,
                "startedAtMillis": 0,
                "conditions": [{
                    "node": node(
                        "Conditions.LoopCondition",
                        json!({"IterationsDefinition": "NaN"}),
                    ),
                    "status": "CREATED",
                    "completedIterations": 0,
                }]
            }]
        }))
        .expect("NaN loop limit");
        assert_eq!(nan_limit["allows"], false);

        let infinite_limit = dispatch(&json!({
            "action": "canContinue",
            "containers": [{
                "iterations": 0,
                "startedAtMillis": 0,
                "conditions": [{
                    "node": node(
                        "Conditions.LoopCondition",
                        json!({"IterationsDefinition": "Infinity"}),
                    ),
                    "status": "CREATED",
                    "completedIterations": 1_000_000,
                }]
            }]
        }))
        .expect("infinite loop limit");
        assert_eq!(infinite_limit["allows"], true);
    }

    #[test]
    fn special_float_signals_remain_present_after_json_transport() {
        let altitude = node(
            "Conditions.AltitudeCondition",
            json!({"AltitudeOffset": 30}),
        );
        let result = dispatch(&json!({
            "action": "limitAllows",
            "node": altitude,
            "signals": {"altitudeDeg": "NaN", "altitudeRising": false},
            "startedAtMillis": 0,
        }))
        .expect("non-finite altitude");
        assert_eq!(result["allows"], false);
        assert_eq!(result["unavailable"], Value::Null);

        let autofocus = node(
            "Trigger.Autofocus.AutofocusAfterTimeTrigger",
            json!({"Amount": 30}),
        );
        let plan = dispatch(&json!({
            "action": "triggerPlan",
            "moment": "before",
            "next": node("SequenceItem.Imaging.TakeExposure", json!({"ImageType": "LIGHT"})),
            "signals": {"minutesSinceAutofocus": "Infinity"},
            "settings": {},
            "triggers": [{
                "node": autofocus,
                "status": "CREATED",
                "lightCount": 0,
                "meridianFired": false,
            }],
        }))
        .expect("infinite autofocus interval");
        assert_eq!(plan["due"], json!([0]));
    }

    #[test]
    fn error_outcome_and_next_child_are_deterministic() {
        assert_eq!(
            dispatch(&json!({
                "action": "errorOutcome",
                "node": node("SequenceItem.Imaging.TakeExposure", json!({"ErrorBehavior": 2})),
            }))
            .expect("error outcome"),
            "abort"
        );
        assert_eq!(
            dispatch(&json!({
                "action": "nextChild",
                "statuses": ["FINISHED", "CREATED", "CREATED"],
            }))
            .expect("next child"),
            1
        );
    }

    #[test]
    fn disabled_conditions_use_container_iteration_limit() {
        let loop_condition = node("Conditions.LoopCondition", json!({"Iterations": 3}));
        let first = dispatch(&json!({
            "action": "canContinue",
            "containers": [{
                "iterations": 0,
                "startedAtMillis": 0,
                "conditions": [{
                    "node": loop_condition,
                    "status": "DISABLED",
                    "completedIterations": 0,
                }]
            }],
        }))
        .expect("first iteration");
        assert_eq!(first["allows"], true);

        let second = dispatch(&json!({
            "action": "canContinue",
            "containers": [{
                "iterations": 1,
                "startedAtMillis": 0,
                "conditions": [{
                    "node": node("Conditions.LoopCondition", json!({"Iterations": 3})),
                    "status": "SKIPPED",
                    "completedIterations": 0,
                }]
            }],
        }))
        .expect("completed iteration");
        assert_eq!(second["allows"], false);
    }

    #[test]
    fn light_and_meridian_window_helpers_preserve_runtime_rules() {
        assert_eq!(
            dispatch(&json!({
                "action": "nextIsLight",
                "node": node(
                    "SequenceItem.Imaging.TakeExposure",
                    json!({"ImageType": "LiGhT"}),
                ),
            }))
            .expect("light classification"),
            true
        );
        assert_eq!(
            dispatch(&json!({
                "action": "meridianWindowOpen",
                "minutesToMeridian": -10.0,
                "settings": {"minutesAfterMeridian": 10.0},
            }))
            .expect("meridian window"),
            true
        );
    }

    #[test]
    fn flip_window_and_equatorial_distance_match_legacy_rules() {
        assert_eq!(
            dispatch(&json!({
                "action": "meridianFlipDue",
                "minutesToMeridian": -1.0,
                "settings": {"minutesAfterMeridian": 0.0, "maxMinutesAfterMeridian": 5.0},
            }))
            .expect("flip"),
            true
        );
        let separation = dispatch(&json!({
            "action": "equatorialSeparation",
            "raHours1": 1.0,
            "decDeg1": 2.0,
            "raHours2": 1.0,
            "decDeg2": 2.1,
        }))
        .expect("separation")
        .as_f64()
        .expect("number");
        assert!((separation - 6.0).abs() < 1e-9);
    }

    #[test]
    fn above_horizon_condition_blocks_rising_target_behind_eastern_building() {
        let condition = node("Conditions.AboveHorizonCondition", json!({}));
        let result = dispatch(&json!({
            "action": "limitAllows",
            "node": condition,
            "signals": {
                "altitudeDeg": 24.0,
                "azimuthDeg": 92.0,
                "horizonAltitudeDeg": 32.0,
                "altitudeRising": true,
            },
            "startedAtMillis": 0,
        }))
        .expect("rising target blocked by building");
        assert_eq!(result["allows"], false);
        assert_eq!(result["unavailable"], Value::Null);
    }

    #[test]
    fn above_horizon_condition_allows_rising_target_clearing_eastern_building_with_offset() {
        let condition_offset = node(
            "Conditions.AboveHorizonCondition",
            json!({"AltitudeOffset": 3.0}),
        );
        let blocked = dispatch(&json!({
            "action": "limitAllows",
            "node": condition_offset,
            "signals": {
                "altitudeDeg": 34.5,
                "azimuthDeg": 92.0,
                "horizonAltitudeDeg": 32.0,
                "altitudeRising": true,
            },
            "startedAtMillis": 0,
        }))
        .expect("below building plus offset");
        assert_eq!(blocked["allows"], false);

        let data_offset = node(
            "Conditions.AboveHorizonCondition",
            json!({"Data": {"Offset": 3.0}}),
        );
        let cleared = dispatch(&json!({
            "action": "limitAllows",
            "node": data_offset,
            "signals": {
                "altitudeDeg": 35.0,
                "azimuthDeg": 92.0,
                "horizonAltitudeDeg": 32.0,
                "altitudeRising": true,
            },
            "startedAtMillis": 0,
        }))
        .expect("clears building plus offset");
        assert_eq!(cleared["allows"], true);
    }

    #[test]
    fn above_horizon_condition_blocks_setting_target_behind_western_tree() {
        let condition = node("Conditions.AboveHorizonCondition", json!({}));
        let blocked = dispatch(&json!({
            "action": "limitAllows",
            "node": condition,
            "signals": {
                "altitudeDeg": 21.5,
                "azimuthDeg": 268.0,
                "horizonAltitudeDeg": 24.0,
                "altitudeRising": false,
            },
            "startedAtMillis": 0,
        }))
        .expect("setting target behind western tree");
        assert_eq!(blocked["allows"], false);

        let clear = dispatch(&json!({
            "action": "limitAllows",
            "node": node("Conditions.AboveHorizonCondition", json!({})),
            "signals": {
                "altitudeDeg": 24.0,
                "azimuthDeg": 268.0,
                "horizonAltitudeDeg": 24.0,
                "altitudeRising": false,
            },
            "startedAtMillis": 0,
        }))
        .expect("setting target on tree edge");
        assert_eq!(clear["allows"], true);
    }

    #[test]
    fn above_horizon_condition_falls_back_without_horizon_signal_and_altitude_condition_unchanged()
    {
        let above_horizon = node("Conditions.AboveHorizonCondition", json!({}));
        let rising_legacy = dispatch(&json!({
            "action": "limitAllows",
            "node": above_horizon,
            "signals": {
                "altitudeDeg": 18.0,
                "altitudeRising": true,
            },
            "startedAtMillis": 0,
        }))
        .expect("legacy rising fallback");
        assert_eq!(rising_legacy["allows"], true);

        let setting_legacy = dispatch(&json!({
            "action": "limitAllows",
            "node": node("Conditions.AboveHorizonCondition", json!({})),
            "signals": {
                "altitudeDeg": 25.0,
                "altitudeRising": false,
            },
            "startedAtMillis": 0,
        }))
        .expect("legacy setting fallback uses default 30 deg");
        assert_eq!(setting_legacy["allows"], false);

        let altitude_cond = node(
            "Conditions.AltitudeCondition",
            json!({"AltitudeOffset": 20.0}),
        );
        let altitude_rising_with_horizon = dispatch(&json!({
            "action": "limitAllows",
            "node": altitude_cond,
            "signals": {
                "altitudeDeg": 15.0,
                "horizonAltitudeDeg": 40.0,
                "altitudeRising": true,
            },
            "startedAtMillis": 0,
        }))
        .expect("AltitudeCondition ignores horizonAltitudeDeg");
        assert_eq!(altitude_rising_with_horizon["allows"], true);
    }
}
