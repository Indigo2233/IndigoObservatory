//! Read-only review of a caller-owned, capture-ordered selection. The output
//! references stable member IDs only. Filtering and sorting never mutate marks,
//! touch files, or change the capture order handed to the stack preflight.
use serde_json::{Value, json};
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};

const KEYS: [&str; 7] = [
    "group", "night", "filter", "camera", "exposure", "bin", "status",
];

fn text<'a>(row: &'a Value, key: &str) -> &'a str {
    row[key].as_str().unwrap_or("")
}

fn exposure(row: &Value) -> Option<f64> {
    row["exposure"]
        .as_f64()
        .filter(|v| v.is_finite() && *v >= 0.0)
}

fn available(row: &Value) -> bool {
    row["available"].as_bool() == Some(true) && text(row, "status") != "missing"
}

fn comparable(row: &Value) -> bool {
    !text(row, "signature").trim().is_empty()
        && !matches!(text(row, "status"), "incomparable" | "unsupported")
}

fn key_value(row: &Value, key: &str) -> String {
    match key {
        "exposure" => exposure(row).map(|v| v.to_string()).unwrap_or_default(),
        "bin" => row["bin"]
            .as_f64()
            .filter(|v| v.is_finite() && *v >= 1.0 && v.fract() == 0.0)
            .map(|v| v.to_string())
            .unwrap_or_default(),
        _ => text(row, key).to_owned(),
    }
}

fn matches_value(key: &str, actual: &str, requested: &str, incompatible: bool) -> bool {
    if requested.is_empty() || actual == requested {
        return true;
    }
    match key {
        "exposure" | "bin" => matches!((actual.parse::<f64>(),requested.parse::<f64>()),
            (Ok(a),Ok(b)) if a==b),
        "status" => requested == "incomparable" && incompatible,
        _ => false,
    }
}

fn metric(row: &Value, sort: &str) -> Option<f64> {
    if !available(row) || !comparable(row) || text(row, "status") != "valid" {
        return None;
    }
    row[sort].as_f64().filter(|v| {
        v.is_finite()
            && match sort {
                "stars" => *v >= 0.0 && v.fract() == 0.0,
                "eccentricity" => (0.0..=1.0).contains(v),
                "fwhm" | "hfr" => *v > 0.0,
                _ => false,
            }
    })
}

struct Visible<'a> {
    id: &'a str,
    group: usize,
    value: Option<f64>,
}

impl Visible<'_> {
    fn compare(&self, other: &Self, descending: bool) -> Ordering {
        self.group
            .cmp(&other.group)
            .then_with(|| match (self.value, other.value) {
                (Some(x), Some(y)) => {
                    if descending {
                        y.total_cmp(&x)
                    } else {
                        x.total_cmp(&y)
                    }
                }
                (Some(_), None) => Ordering::Less,
                (None, Some(_)) => Ordering::Greater,
                (None, None) => Ordering::Equal,
            })
    }
}

pub fn review(input: &Value) -> Result<Value, String> {
    let frames = input["frames"].as_array().ok_or("invalid_frames")?;
    let filters = &input["filters"];
    if !filters.is_null()
        && filters.as_object().is_none_or(|obj| {
            obj.iter()
                .any(|(k, v)| !KEYS.contains(&k.as_str()) || !v.is_string())
        })
    {
        return Err("invalid_filters".into());
    }
    let sort = input
        .get("sort")
        .map_or(Ok("capture"), |v| v.as_str().ok_or("invalid_sort"))?;
    if !matches!(sort, "capture" | "hfr" | "fwhm" | "eccentricity" | "stars") {
        return Err("invalid_sort".into());
    }
    let flag = |key: &str| {
        input
            .get(key)
            .map_or(Ok(false), |v| v.as_bool().ok_or("invalid_flag"))
    };
    let descending = flag("descending")?;
    let kept_only = flag("keptOnly")?;
    let primary = frames
        .iter()
        // A filter or target change also changes the reference population. The status
        // filter itself must not choose a different reference for "incomparable".
        .find(|row| {
            available(row)
                && comparable(row)
                && KEYS.iter().all(|&key| {
                    key == "status"
                        || text(filters, key).is_empty()
                        || matches_value(key, &key_value(row, key), text(filters, key), false)
                })
        })
        .map(|row| (text(row, "group"), text(row, "signature")));
    let mut options = json!({});
    let mut seen = HashSet::new();
    let mut choices: [_; 7] = KEYS.map(|_| (Vec::<String>::new(), HashSet::<String>::new()));
    let mut order = HashMap::new();
    let mut incompatible = Vec::new();
    let mut visible = Vec::new();
    let mut selected = Vec::new();
    let mut first_group = None;
    let mut mixed_groups = false;
    let mut excluded = 0;
    let mut unmeasured = 0;
    let mut seconds = 0.0;
    let mut missing = 0;
    for row in frames {
        let id = text(row, "id");
        if id.trim().is_empty() || !seen.insert(id) {
            return Err("invalid_frame_id".into());
        }
        let target = text(row, "group");
        let signature = (target, text(row, "signature"));
        let is_incompatible = !comparable(row) || Some(signature) != primary;
        if is_incompatible {
            incompatible.push(id);
        }
        let rank = order.len();
        let group = *order.entry(signature).or_insert(rank);
        let mut include = true;
        // Choices always come from the complete source, even when another
        // filter or the temporary "kept only" view hides every matching row.
        for ((values, unique), key) in choices.iter_mut().zip(KEYS) {
            let actual = key_value(row, key);
            include &= matches_value(key, &actual, text(filters, key), is_incompatible);
            if !actual.is_empty() && unique.insert(actual.clone()) {
                values.push(actual);
            }
        }
        if !include {
            continue;
        }
        unmeasured += usize::from(text(row, "status") == "unmeasured");
        if row["excluded"].as_bool() == Some(true) {
            excluded += 1;
            if kept_only {
                continue;
            }
        } else {
            // Distinct target nodes can share a display name and identical optics.
            // Never mix their kept frames into a single registration/stacking task.
            mixed_groups |= *first_group.get_or_insert(target) != target;
            selected.push(id);
            missing += usize::from(!available(row));
            seconds += exposure(row).unwrap_or_default();
        }
        visible.push(Visible {
            id,
            group,
            value: metric(row, sort),
        });
    }
    for ((mut values, unique), key) in choices.into_iter().zip(KEYS) {
        if key == "status" && !incompatible.is_empty() && !unique.contains("incomparable") {
            values.push("incomparable".into());
        }
        options[key] = json!(values);
    }
    if sort == "capture" {
        if descending {
            visible.reverse();
        }
    } else {
        // Stable ties preserve capture order. Never compare two signatures'
        // widths as though they were measured on the same pixel scale.
        visible.sort_by(|a, b| a.compare(b, descending));
    }
    let ids: Vec<_> = visible.iter().map(|item| item.id).collect();
    if !seconds.is_finite() {
        return Err("invalid_exposure".into());
    }
    Ok(json!({
        "options":options,"ids":ids,"keptIds":selected,"kept":selected.len(),
        "excluded":excluded,"seconds":seconds,"unmeasured":unmeasured,
        "canSubmit":!selected.is_empty() && missing==0 && !mixed_groups,
        "mixedGroups":mixed_groups,"incompatible":incompatible,
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn evening() -> Value {
        let frames = (1..=60)
            .map(|i| {
                let filter = if i % 2 == 0 { "L" } else { "R" };
                let status = match i {
                    7 => "unmeasured",
                    13 => "missing",
                    22 => "few",
                    30 => "unsupported",
                    47 => "failed",
                    _ => "valid",
                };
                json!({
                    "id":format!("member-{i:02}"), "group":"M42",
                    "night":if i<=40 {"2026-12-27"} else {"2026-12-28"},
                    "filter":filter, "camera":"main", "exposure":if filter=="L" {30.0}else{45.0},
                    "bin":1, "signature":if i==30 {""} else {filter},
                    "hfr":if i==36 {5.0}else{2.0}, "fwhm":4.5, "eccentricity":0.3, "stars":90,
                    "status":status,"available":i!=13,"excluded":i==36,
                })
            })
            .collect::<Vec<_>>();
        json!({"frames":frames,"filters":{},"sort":"capture","descending":false,"keptOnly":false})
    }

    #[test]
    fn sixty_members_keep_cross_night_selection_separate_from_display_order() {
        let mut input = evening();
        let before = crate::dispatch("starQuality.review", &input).unwrap();
        assert_eq!(before["ids"].as_array().unwrap().len(), 60);
        assert_eq!(before["ids"][35], "member-36");
        assert_eq!(
            before["options"]["night"],
            json!(["2026-12-27", "2026-12-28"])
        );
        assert_eq!(before["options"]["filter"], json!(["R", "L"]));
        assert_eq!(before["kept"], 59);
        assert_eq!(before["excluded"], 1);
        assert_eq!(before["unmeasured"], 1);
        assert_eq!(before["canSubmit"], false);
        assert_eq!(before["seconds"], 2220.0);
        input["filters"] = json!({"filter":"L","camera":"main","bin":"1","exposure":"30.0"});
        input["sort"] = json!("hfr");
        input["descending"] = json!(true);
        let light = review(&input).unwrap();
        assert_eq!(light["ids"][0], "member-36");
        assert_eq!(light["ids"].as_array().unwrap().len(), 30);
        assert!(
            !light["incompatible"]
                .as_array()
                .unwrap()
                .contains(&json!("member-36"))
        );
        assert_eq!(light["kept"], 29);
        assert_eq!(light["excluded"], 1);
        assert_eq!(light["seconds"], 870.0);
        assert_eq!(light["canSubmit"], true);
        assert_eq!(light["keptIds"][0], "member-02");
        assert_eq!(light["keptIds"][17], "member-38");
        assert_eq!(light["options"], before["options"]);
        input["keptOnly"] = json!(true);
        let kept = review(&input).unwrap();
        assert_eq!(kept["ids"].as_array().unwrap().len(), 29);
        assert_eq!(kept["keptIds"], light["keptIds"]);
        assert_eq!(kept["excluded"], 1);
        input["frames"][35]["excluded"] = json!(false);
        let restored = review(&input).unwrap();
        assert_eq!(restored["ids"][0], "member-36");
        assert_eq!(restored["kept"], 30);
        assert_eq!(restored["seconds"], 900.0);
        input["filters"]["night"] = json!("2026-12-28");
        let second_night = review(&input).unwrap();
        assert_eq!(second_night["kept"], 10);
        assert_eq!(second_night["keptIds"][0], "member-42");
        assert_eq!(second_night["seconds"], 300.0);
    }

    #[test]
    fn missing_and_unknown_are_never_implicitly_excluded() {
        let mut input = evening();
        input["keptOnly"] = json!(true);
        input["filters"] = json!({"status":"missing"});
        let absent = review(&input).unwrap();
        assert_eq!(absent["ids"], json!(["member-13"]));
        assert_eq!(absent["kept"], 1);
        assert_eq!(absent["canSubmit"], false);
        input["filters"] = json!({"status":"unmeasured"});
        let unknown = review(&input).unwrap();
        assert_eq!(unknown["ids"], json!(["member-07"]));
        assert_eq!(unknown["canSubmit"], true);
        input["filters"] = json!({"filter":"R","night":"2026-12-27"});
        input["frames"][12]["excluded"] = json!(true);
        let repaired = review(&input).unwrap();
        assert_eq!(repaired["canSubmit"], true);
        assert_eq!(repaired["kept"], 19);
        input["filters"] = json!({"camera":"missing-camera"});
        let empty = review(&input).unwrap();
        assert_eq!(empty["canSubmit"], false);
        assert_eq!(empty["kept"], 0);
        assert_eq!(empty["options"], unknown["options"]);
    }

    #[test]
    fn group_order_is_stable_and_nulls_always_follow_measured_rows() {
        let mut input = evening();
        let frames = input["frames"].as_array_mut().unwrap();
        frames.truncate(7);
        for (i, row) in frames.iter_mut().enumerate() {
            row["hfr"] = json!([2.0, 0.35, 1.0, 0.25, 1.0, 0.3, 0.0][i]);
        }
        input["sort"] = json!("hfr");
        let result = review(&input).unwrap();
        assert_eq!(
            result["ids"],
            json!([
                "member-03",
                "member-05",
                "member-01",
                "member-07",
                "member-04",
                "member-06",
                "member-02"
            ])
        );
        input["descending"] = json!(true);
        input["frames"][3]["hfr"] = Value::Null;
        let result = review(&input).unwrap();
        assert_eq!(
            result["ids"],
            json!([
                "member-01",
                "member-03",
                "member-05",
                "member-07",
                "member-02",
                "member-06",
                "member-04"
            ])
        );
        input["filters"] = json!({"status":"incomparable"});
        input["frames"][4]["signature"] = json!("");
        let mismatch = review(&input).unwrap();
        assert_eq!(
            mismatch["incompatible"],
            json!(["member-02", "member-04", "member-05", "member-06"])
        );
        assert_eq!(mismatch["kept"], 4);
        assert_eq!(mismatch["canSubmit"], true);
        assert!(
            mismatch["options"]["status"]
                .as_array()
                .unwrap()
                .contains(&json!("incomparable"))
        );
    }

    #[test]
    fn matching_optics_cannot_merge_targets_or_rank_their_stars_together() {
        let mut input = json!({"frames":[
            {"id":"first","group":"a","signature":"same","available":true,"status":"valid","hfr":3.0},
            {"id":"last","group":"b","signature":"same","available":true,"status":"valid","hfr":1.0}
        ], "sort":"hfr"});
        let both = review(&input).unwrap();
        assert_eq!(both["mixedGroups"], true);
        assert_eq!(both["canSubmit"], false);
        assert_eq!(both["incompatible"], json!(["last"]));
        assert_eq!(both["ids"], json!(["first", "last"]));
        input["filters"] = json!({"group":"b"});
        assert_eq!(review(&input).unwrap()["keptIds"], json!(["last"]));
        assert_eq!(review(&input).unwrap()["canSubmit"], true);
        input["filters"] = json!({});
        input["frames"][1]["excluded"] = json!(true);
        assert_eq!(review(&input).unwrap()["canSubmit"], true);
    }

    #[test]
    fn invalid_input_cannot_accidentally_select_the_entire_group() {
        let mut input = evening();
        input["filters"] = json!({"unknown":"L"});
        assert!(review(&input).is_err());
        input["filters"] = json!({});
        input["sort"] = json!("bytes");
        assert!(review(&input).is_err());
        input["sort"] = json!("capture");
        input["frames"][1]["id"] = json!("member-01");
        assert!(review(&input).is_err());
        assert_eq!(review(&json!({"frames":[]})).unwrap()["canSubmit"], false);
    }
}
