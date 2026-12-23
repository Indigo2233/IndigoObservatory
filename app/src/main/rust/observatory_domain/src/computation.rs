use serde_json::{Map, Value, json};
use std::collections::{BTreeMap, BTreeSet};
use std::time::{Duration as StdDuration, Instant};

const MAX_GRAPH_NODES: usize = 128;
const MAX_SEQUENCE_ITEMS: usize = 4_000_000;

#[derive(Clone, Debug, PartialEq)]
struct Quantity {
    value: f64,
    unit: String,
    uncertainty: Option<f64>,
}

#[derive(Clone, Debug, PartialEq)]
enum ComputeValue {
    Quantity(Quantity),
    Instant {
        epoch_millis: i64,
        time_scale: String,
    },
    Duration {
        seconds: f64,
    },
    Flag(bool),
    Text(String),
    Record(BTreeMap<String, ComputeValue>),
    Sequence(Vec<ComputeValue>),
}

impl ComputeValue {
    fn from_json(value: &Value) -> Result<Self, String> {
        let object = value
            .as_object()
            .ok_or_else(|| "typed value must be an object".to_string())?;
        let kind = object
            .get("kind")
            .and_then(Value::as_str)
            .ok_or_else(|| "typed value is missing kind".to_string())?;
        match kind {
            "quantity" => {
                let amount = finite_number(object, "value")?;
                let unit = object
                    .get("unit")
                    .and_then(Value::as_str)
                    .filter(|unit| !unit.is_empty())
                    .ok_or_else(|| "quantity unit is missing".to_string())?
                    .to_string();
                let uncertainty = match object.get("uncertainty") {
                    None | Some(Value::Null) => None,
                    Some(value) => {
                        let uncertainty = value
                            .as_f64()
                            .filter(|number| number.is_finite() && *number >= 0.0)
                            .ok_or_else(|| {
                                "quantity uncertainty must be finite and non-negative".to_string()
                            })?;
                        Some(uncertainty)
                    }
                };
                Ok(Self::Quantity(Quantity {
                    value: amount,
                    unit,
                    uncertainty,
                }))
            }
            "instant" => {
                let epoch_millis = object
                    .get("epochMillis")
                    .and_then(Value::as_i64)
                    .filter(|value| *value >= 0)
                    .ok_or_else(|| {
                        "instant epochMillis must be a non-negative integer".to_string()
                    })?;
                let time_scale = object
                    .get("timeScale")
                    .and_then(Value::as_str)
                    .filter(|value| !value.is_empty())
                    .unwrap_or("UTC")
                    .to_string();
                Ok(Self::Instant {
                    epoch_millis,
                    time_scale,
                })
            }
            "duration" => {
                let seconds = finite_number(object, "seconds")?;
                if seconds < 0.0 {
                    return Err("duration must be non-negative".to_string());
                }
                Ok(Self::Duration { seconds })
            }
            "flag" => Ok(Self::Flag(
                object
                    .get("value")
                    .and_then(Value::as_bool)
                    .ok_or_else(|| "flag value must be boolean".to_string())?,
            )),
            "text" => Ok(Self::Text(
                object
                    .get("value")
                    .and_then(Value::as_str)
                    .ok_or_else(|| "text value must be a string".to_string())?
                    .to_string(),
            )),
            "record" => {
                let fields = object
                    .get("fields")
                    .and_then(Value::as_object)
                    .ok_or_else(|| "record fields must be an object".to_string())?;
                let mut result = BTreeMap::new();
                for (name, field) in fields {
                    if name.is_empty() {
                        return Err("record field name is blank".to_string());
                    }
                    result.insert(name.clone(), Self::from_json(field)?);
                }
                Ok(Self::Record(result))
            }
            "sequence" => {
                let values = object
                    .get("values")
                    .and_then(Value::as_array)
                    .ok_or_else(|| "sequence values must be an array".to_string())?;
                if values.len() > MAX_SEQUENCE_ITEMS {
                    return Err(format!("sequence exceeds {MAX_SEQUENCE_ITEMS} items"));
                }
                let mut result = Vec::with_capacity(values.len());
                for item in values {
                    result.push(Self::from_json(item)?);
                }
                Ok(Self::Sequence(result))
            }
            _ => Err(format!("unknown typed value kind {kind}")),
        }
    }

    fn to_json(&self) -> Value {
        match self {
            Self::Quantity(quantity) => {
                let mut object = Map::new();
                object.insert("kind".into(), json!("quantity"));
                object.insert("value".into(), json!(quantity.value));
                object.insert("unit".into(), json!(quantity.unit));
                if let Some(uncertainty) = quantity.uncertainty {
                    object.insert("uncertainty".into(), json!(uncertainty));
                }
                Value::Object(object)
            }
            Self::Instant {
                epoch_millis,
                time_scale,
            } => json!({
                "kind": "instant", "epochMillis": epoch_millis, "timeScale": time_scale
            }),
            Self::Duration { seconds } => json!({"kind": "duration", "seconds": seconds}),
            Self::Flag(value) => json!({"kind": "flag", "value": value}),
            Self::Text(value) => json!({"kind": "text", "value": value}),
            Self::Record(fields) => json!({
                "kind": "record",
                "fields": fields.iter().map(|(name, value)| (name.clone(), value.to_json())).collect::<Map<_, _>>()
            }),
            Self::Sequence(values) => json!({
                "kind": "sequence", "values": values.iter().map(Self::to_json).collect::<Vec<_>>()
            }),
        }
    }

    fn estimated_bytes(&self) -> Result<usize, String> {
        let size = match self {
            Self::Quantity(quantity) => quantity.unit.len().saturating_add(40),
            Self::Instant { time_scale, .. } => time_scale.len().saturating_add(32),
            Self::Duration { .. } | Self::Flag(_) => 32,
            Self::Text(value) => value.len().saturating_add(24),
            Self::Record(fields) => fields
                .iter()
                .try_fold(24usize, |total, (name, value)| {
                    total
                        .checked_add(name.len().saturating_add(16))
                        .and_then(|total_bytes| {
                            total_bytes.checked_add(value.estimated_bytes().ok()?)
                        })
                })
                .ok_or_else(|| "record size overflow".to_string())?,
            Self::Sequence(values) => values.iter().try_fold(24usize, |total, value| {
                total
                    .checked_add(value.estimated_bytes()?)
                    .ok_or_else(|| "sequence size overflow".to_string())
            })?,
        };
        Ok(size)
    }
}

fn finite_number(object: &Map<String, Value>, key: &str) -> Result<f64, String> {
    object
        .get(key)
        .and_then(Value::as_f64)
        .filter(|value| value.is_finite())
        .ok_or_else(|| format!("{key} must be a finite number"))
}

#[derive(Clone, Debug)]
struct FieldSpec {
    name: String,
    spec: Spec,
    required: bool,
}

#[derive(Clone, Debug)]
enum Spec {
    Any,
    AnyQuantity,
    Quantity {
        dimension: &'static str,
        units: &'static [&'static str],
        preferred: &'static str,
    },
    Instant {
        time_scale: &'static str,
    },
    Duration,
    Flag,
    Text {
        max_length: usize,
        choices: &'static [&'static str],
    },
    Record(Vec<FieldSpec>),
    Sequence {
        element: Box<Spec>,
        max_items: usize,
    },
}

impl Spec {
    fn to_json(&self) -> Value {
        match self {
            Self::Any => json!({"kind": "any"}),
            Self::AnyQuantity => json!({"kind": "anyQuantity"}),
            Self::Quantity {
                dimension,
                units,
                preferred,
            } => json!({
                "kind": "quantity", "dimension": dimension, "allowedUnits": units, "preferredUnit": preferred
            }),
            Self::Instant { time_scale } => json!({"kind": "instant", "timeScale": time_scale}),
            Self::Duration => json!({"kind": "duration"}),
            Self::Flag => json!({"kind": "flag"}),
            Self::Text {
                max_length,
                choices,
            } => json!({
                "kind": "text", "maxLength": max_length, "allowedValues": choices
            }),
            Self::Record(fields) => json!({
                "kind": "record",
                "fields": fields.iter().map(|field| json!({
                    "name": field.name,
                    "type": field.spec.to_json(),
                    "required": field.required,
                })).collect::<Vec<_>>()
            }),
            Self::Sequence { element, max_items } => json!({
                "kind": "sequence", "element": element.to_json(), "maxItems": max_items
            }),
        }
    }
}

fn field(name: &str, spec: Spec, required: bool) -> FieldSpec {
    FieldSpec {
        name: name.to_string(),
        spec,
        required,
    }
}

fn record_spec(fields: Vec<FieldSpec>) -> Spec {
    Spec::Record(fields)
}

fn sequence_spec(element: Spec, max_items: usize) -> Spec {
    Spec::Sequence {
        element: Box::new(element),
        max_items,
    }
}

fn count_spec() -> Spec {
    Spec::Quantity {
        dimension: "count",
        units: &[
            "count", "frame", "frames", "item", "items", "pixel", "pixels",
        ],
        preferred: "count",
    }
}

fn text_spec(choices: &'static [&'static str]) -> Spec {
    Spec::Text {
        max_length: 64,
        choices,
    }
}

#[derive(Clone, Copy, Debug)]
struct UnitInfo {
    dimension: &'static str,
    factor: f64,
}

fn unit_info(unit: &str) -> Option<UnitInfo> {
    let (dimension, factor) = match unit {
        "s" => ("time", 1.0),
        "ms" => ("time", 1e-3),
        "us" => ("time", 1e-6),
        "ns" => ("time", 1e-9),
        "min" => ("time", 60.0),
        "h" => ("time", 3600.0),
        "d" => ("time", 86400.0),
        "rad" => ("angle", 1.0),
        "deg" => ("angle", std::f64::consts::PI / 180.0),
        "arcmin" => ("angle", std::f64::consts::PI / 10_800.0),
        "arcsec" => ("angle", std::f64::consts::PI / 648_000.0),
        "count" | "frame" | "frames" | "item" | "items" | "pixel" | "pixels" => ("count", 1.0),
        "ratio" => ("ratio", 1.0),
        "%" | "percent" => ("ratio", 0.01),
        "m" => ("length", 1.0),
        "mm" => ("length", 1e-3),
        "um" => ("length", 1e-6),
        "nm" => ("length", 1e-9),
        "byte" | "bytes" => ("storage", 1.0),
        "adu" | "dn" => ("signal", 1.0),
        "gain" => ("gain", 1.0),
        "mag" => ("magnitude", 1.0),
        _ => return None,
    };
    Some(UnitInfo { dimension, factor })
}

fn validate_type(spec: &Spec, value: &ComputeValue, path: &str) -> Result<(), String> {
    match spec {
        Spec::Any => Ok(()),
        Spec::AnyQuantity => match value {
            ComputeValue::Quantity(quantity) => unit_info(&quantity.unit)
                .map(|_| ())
                .ok_or_else(|| format!("{path}: unknown quantity unit {}", quantity.unit)),
            _ => Err(format!("{path}: expected quantity")),
        },
        Spec::Quantity {
            dimension, units, ..
        } => match value {
            ComputeValue::Quantity(quantity) => {
                if !units.contains(&quantity.unit.as_str()) {
                    return Err(format!("{path}: unit {} is not accepted", quantity.unit));
                }
                let info = unit_info(&quantity.unit)
                    .ok_or_else(|| format!("{path}: unknown unit {}", quantity.unit))?;
                if info.dimension != *dimension {
                    return Err(format!(
                        "{path}: unit {} has dimension {}, expected {dimension}",
                        quantity.unit, info.dimension
                    ));
                }
                Ok(())
            }
            _ => Err(format!(
                "{path}: expected quantity in dimension {dimension}"
            )),
        },
        Spec::Instant { time_scale } => match value {
            ComputeValue::Instant {
                time_scale: actual, ..
            } if actual == time_scale => Ok(()),
            ComputeValue::Instant { .. } => Err(format!("{path}: incompatible time scale")),
            _ => Err(format!("{path}: expected instant")),
        },
        Spec::Duration => match value {
            ComputeValue::Duration { .. } => Ok(()),
            _ => Err(format!("{path}: expected duration")),
        },
        Spec::Flag => match value {
            ComputeValue::Flag(_) => Ok(()),
            _ => Err(format!("{path}: expected flag")),
        },
        Spec::Text {
            max_length,
            choices,
        } => match value {
            ComputeValue::Text(text) => {
                if text.chars().count() > *max_length {
                    return Err(format!("{path}: text exceeds {max_length} characters"));
                }
                if !choices.is_empty() && !choices.contains(&text.as_str()) {
                    return Err(format!("{path}: text is outside declared choices"));
                }
                Ok(())
            }
            _ => Err(format!("{path}: expected text")),
        },
        Spec::Record(fields) => match value {
            ComputeValue::Record(values) => {
                let declared: BTreeSet<&str> =
                    fields.iter().map(|field| field.name.as_str()).collect();
                if let Some(name) = values.keys().find(|name| !declared.contains(name.as_str())) {
                    return Err(format!("{path}: unknown record field {name}"));
                }
                for field in fields {
                    match values.get(&field.name) {
                        None if field.required => {
                            return Err(format!("{path}: missing required field {}", field.name));
                        }
                        None => {}
                        Some(value) => {
                            validate_type(&field.spec, value, &format!("{path}.{}", field.name))?
                        }
                    }
                }
                Ok(())
            }
            _ => Err(format!("{path}: expected record")),
        },
        Spec::Sequence { element, max_items } => match value {
            ComputeValue::Sequence(values) => {
                if values.len() > *max_items {
                    return Err(format!("{path}: sequence exceeds {max_items} items"));
                }
                for (index, value) in values.iter().enumerate() {
                    validate_type(element, value, &format!("{path}[{index}]"))?;
                }
                Ok(())
            }
            _ => Err(format!("{path}: expected sequence")),
        },
    }
}

fn convert_quantity(quantity: &Quantity, target_unit: &str) -> Result<Quantity, String> {
    let source = unit_info(&quantity.unit)
        .ok_or_else(|| format!("unknown quantity unit {}", quantity.unit))?;
    let target =
        unit_info(target_unit).ok_or_else(|| format!("unknown target unit {target_unit}"))?;
    if source.dimension != target.dimension {
        return Err(format!(
            "cannot convert {} to {target_unit}: dimensions {} and {} differ",
            quantity.unit, source.dimension, target.dimension
        ));
    }
    let value = quantity.value * source.factor / target.factor;
    if !value.is_finite() {
        return Err("unit conversion produced a non-finite value".to_string());
    }
    let uncertainty = quantity
        .uncertainty
        .map(|value| value * source.factor / target.factor);
    if uncertainty.is_some_and(|value| !value.is_finite()) {
        return Err("unit conversion produced a non-finite uncertainty".to_string());
    }
    Ok(Quantity {
        value,
        unit: target_unit.to_string(),
        uncertainty,
    })
}

fn quantity(value: &ComputeValue, field: &str) -> Result<Quantity, String> {
    match value {
        ComputeValue::Quantity(quantity) => Ok(quantity.clone()),
        _ => Err(format!("{field} must be a quantity")),
    }
}

fn text<'a>(value: &'a ComputeValue, field: &str) -> Result<&'a str, String> {
    match value {
        ComputeValue::Text(text) => Ok(text),
        _ => Err(format!("{field} must be text")),
    }
}

fn flag(value: &ComputeValue, field: &str) -> Result<bool, String> {
    match value {
        ComputeValue::Flag(flag) => Ok(*flag),
        _ => Err(format!("{field} must be a flag")),
    }
}

fn record<'a>(
    value: &'a ComputeValue,
    field: &str,
) -> Result<&'a BTreeMap<String, ComputeValue>, String> {
    match value {
        ComputeValue::Record(values) => Ok(values),
        _ => Err(format!("{field} must be a record")),
    }
}

fn sequence<'a>(value: &'a ComputeValue, field: &str) -> Result<&'a [ComputeValue], String> {
    match value {
        ComputeValue::Sequence(values) => Ok(values),
        _ => Err(format!("{field} must be a sequence")),
    }
}

fn integer_parameter(value: &ComputeValue, field: &str) -> Result<usize, String> {
    let quantity = quantity(value, field)?;
    let info =
        unit_info(&quantity.unit).ok_or_else(|| format!("{field} uses an unknown count unit"))?;
    if info.dimension != "count" || quantity.value < 0.0 || quantity.value.fract() != 0.0 {
        return Err(format!("{field} must be a non-negative whole count"));
    }
    if quantity.value > usize::MAX as f64 {
        return Err(format!("{field} exceeds platform range"));
    }
    Ok(quantity.value as usize)
}

fn instant(value: &ComputeValue, field: &str) -> Result<i64, String> {
    match value {
        ComputeValue::Instant { epoch_millis, .. } => Ok(*epoch_millis),
        _ => Err(format!("{field} must be an instant")),
    }
}

type KernelFunction =
    fn(&BTreeMap<String, ComputeValue>) -> Result<BTreeMap<String, ComputeValue>, String>;

struct KernelDefinition {
    id: &'static str,
    version: u32,
    inputs: fn() -> Vec<FieldSpec>,
    output: fn() -> Spec,
    basis: &'static str,
    operations: u64,
    run: KernelFunction,
}

const AGGREGATE_METHODS: &[&str] = &["sum", "mean", "median", "min", "max"];
const VERDICTS: &[&str] = &["PASS", "FAIL", "INSUFFICIENT_EVIDENCE"];

fn kernels() -> Vec<KernelDefinition> {
    vec![
        KernelDefinition {
            id: "core.quantity.convert",
            version: 1,
            inputs: convert_inputs,
            output: convert_output,
            basis: "derived",
            operations: 1,
            run: quantity_convert,
        },
        KernelDefinition {
            id: "core.quantity.scale",
            version: 1,
            inputs: scale_inputs,
            output: scale_output,
            basis: "derived",
            operations: 1,
            run: quantity_scale,
        },
        KernelDefinition {
            id: "core.quantity.ratio",
            version: 1,
            inputs: ratio_inputs,
            output: ratio_output,
            basis: "derived",
            operations: 1,
            run: quantity_ratio,
        },
        KernelDefinition {
            id: "core.quantity.add",
            version: 1,
            inputs: add_inputs,
            output: add_output,
            basis: "derived",
            operations: 1,
            run: quantity_add,
        },
        KernelDefinition {
            id: "core.statistics.aggregate",
            version: 1,
            inputs: aggregate_inputs,
            output: aggregate_output,
            basis: "derived",
            operations: 1,
            run: statistics_aggregate,
        },
        KernelDefinition {
            id: "core.sequence.at",
            version: 1,
            inputs: sequence_at_inputs,
            output: sequence_at_output,
            basis: "derived",
            operations: 1,
            run: sequence_at,
        },
        KernelDefinition {
            id: "core.time.quantityToDuration",
            version: 1,
            inputs: quantity_to_duration_inputs,
            output: quantity_to_duration_output,
            basis: "derived",
            operations: 1,
            run: quantity_to_duration,
        },
        KernelDefinition {
            id: "core.time.addDuration",
            version: 1,
            inputs: add_duration_inputs,
            output: add_duration_output,
            basis: "derived",
            operations: 1,
            run: time_add_duration,
        },
        KernelDefinition {
            id: "core.time.order",
            version: 1,
            inputs: time_order_inputs,
            output: time_order_output,
            basis: "derived",
            operations: 1,
            run: time_order,
        },
        KernelDefinition {
            id: "core.record.pack3",
            version: 1,
            inputs: record_pack3_inputs,
            output: record_pack3_output,
            basis: "derived",
            operations: 1,
            run: record_pack3,
        },
        KernelDefinition {
            id: "core.time.overlap",
            version: 1,
            inputs: time_overlap_inputs,
            output: time_overlap_output,
            basis: "derived",
            operations: 1,
            run: time_overlap,
        },
        KernelDefinition {
            id: "core.policy.quantityRange",
            version: 1,
            inputs: policy_range_inputs,
            output: policy_range_output,
            basis: "policyVerdict",
            operations: 1,
            run: policy_quantity_range,
        },
        KernelDefinition {
            id: "image.roi.statistics",
            version: 1,
            inputs: roi_statistics_inputs,
            output: roi_statistics_output,
            basis: "derived",
            operations: 1,
            run: image_roi_statistics,
        },
        KernelDefinition {
            id: "image.blocks.statistics",
            version: 1,
            inputs: block_statistics_inputs,
            output: block_statistics_output,
            basis: "derived",
            operations: 1,
            run: image_block_statistics,
        },
    ]
}

fn convert_inputs() -> Vec<FieldSpec> {
    vec![
        field("value", Spec::AnyQuantity, true),
        field(
            "unit",
            Spec::Text {
                max_length: 16,
                choices: &[],
            },
            true,
        ),
    ]
}
fn convert_output() -> Spec {
    record_spec(vec![field("result", Spec::AnyQuantity, true)])
}
fn scale_inputs() -> Vec<FieldSpec> {
    vec![
        field("factor", Spec::AnyQuantity, true),
        field("value", Spec::AnyQuantity, true),
        field(
            "outputUnit",
            Spec::Text {
                max_length: 16,
                choices: &[],
            },
            true,
        ),
    ]
}
fn scale_output() -> Spec {
    record_spec(vec![field("result", Spec::AnyQuantity, true)])
}
fn ratio_inputs() -> Vec<FieldSpec> {
    vec![
        field("numerator", Spec::AnyQuantity, true),
        field("denominator", Spec::AnyQuantity, true),
        field("asPercent", Spec::Flag, true),
    ]
}
fn ratio_output() -> Spec {
    record_spec(vec![field("result", Spec::AnyQuantity, true)])
}
fn add_inputs() -> Vec<FieldSpec> {
    vec![
        field("left", Spec::AnyQuantity, true),
        field("right", Spec::AnyQuantity, true),
        field(
            "unit",
            Spec::Text {
                max_length: 16,
                choices: &[],
            },
            true,
        ),
    ]
}
fn add_output() -> Spec {
    record_spec(vec![field("result", Spec::AnyQuantity, true)])
}
fn aggregate_inputs() -> Vec<FieldSpec> {
    vec![
        field(
            "values",
            sequence_spec(Spec::AnyQuantity, MAX_SEQUENCE_ITEMS),
            true,
        ),
        field("method", text_spec(AGGREGATE_METHODS), true),
        field(
            "unit",
            Spec::Text {
                max_length: 16,
                choices: &[],
            },
            true,
        ),
    ]
}
fn aggregate_output() -> Spec {
    record_spec(vec![field("value", Spec::AnyQuantity, true)])
}
fn sequence_at_inputs() -> Vec<FieldSpec> {
    vec![
        field("values", sequence_spec(Spec::Any, MAX_SEQUENCE_ITEMS), true),
        field("index", count_spec(), true),
    ]
}
fn sequence_at_output() -> Spec {
    record_spec(vec![field("value", Spec::Any, true)])
}
fn time_range_type() -> Spec {
    record_spec(vec![
        field("start", Spec::Instant { time_scale: "UTC" }, true),
        field("end", Spec::Instant { time_scale: "UTC" }, true),
    ])
}
fn quantity_to_duration_inputs() -> Vec<FieldSpec> {
    vec![field("value", Spec::AnyQuantity, true)]
}
fn quantity_to_duration_output() -> Spec {
    record_spec(vec![field("duration", Spec::Duration, true)])
}
fn add_duration_inputs() -> Vec<FieldSpec> {
    vec![
        field("start", Spec::Instant { time_scale: "UTC" }, true),
        field("duration", Spec::Duration, true),
    ]
}
fn add_duration_output() -> Spec {
    record_spec(vec![field(
        "end",
        Spec::Instant { time_scale: "UTC" },
        true,
    )])
}
fn time_order_inputs() -> Vec<FieldSpec> {
    vec![
        field("first", Spec::Instant { time_scale: "UTC" }, true),
        field("second", Spec::Instant { time_scale: "UTC" }, true),
    ]
}
fn time_order_output() -> Spec {
    record_spec(vec![field(
        "ordering",
        text_spec(&["BEFORE", "EQUAL", "AFTER"]),
        true,
    )])
}
fn record_pack3_inputs() -> Vec<FieldSpec> {
    vec![
        field("first", Spec::Any, true),
        field("second", Spec::Any, true),
        field("third", Spec::Any, true),
    ]
}
fn record_pack3_output() -> Spec {
    record_spec(vec![
        field("first", Spec::Any, true),
        field("second", Spec::Any, true),
        field("third", Spec::Any, true),
    ])
}
fn time_overlap_inputs() -> Vec<FieldSpec> {
    vec![
        field("first", time_range_type(), true),
        field("second", time_range_type(), true),
    ]
}
fn time_overlap_output() -> Spec {
    record_spec(vec![
        field("intersects", Spec::Flag, true),
        field("start", Spec::Instant { time_scale: "UTC" }, false),
        field("end", Spec::Instant { time_scale: "UTC" }, false),
        field("duration", Spec::Duration, false),
    ])
}
fn policy_range_inputs() -> Vec<FieldSpec> {
    vec![
        field("measured", Spec::AnyQuantity, true),
        field("minimum", Spec::AnyQuantity, true),
        field("maximum", Spec::AnyQuantity, true),
    ]
}
fn policy_range_output() -> Spec {
    record_spec(vec![
        field("measured", Spec::AnyQuantity, true),
        field("minimumMargin", Spec::AnyQuantity, true),
        field("maximumMargin", Spec::AnyQuantity, true),
        field("verdict", text_spec(VERDICTS), true),
    ])
}
fn roi_statistics_inputs() -> Vec<FieldSpec> {
    vec![
        field(
            "pixels",
            sequence_spec(Spec::AnyQuantity, MAX_SEQUENCE_ITEMS),
            true,
        ),
        field("width", count_spec(), true),
        field("height", count_spec(), true),
        field("x", count_spec(), true),
        field("y", count_spec(), true),
        field("regionWidth", count_spec(), true),
        field("regionHeight", count_spec(), true),
        field("method", text_spec(AGGREGATE_METHODS), true),
    ]
}
fn roi_statistics_output() -> Spec {
    record_spec(vec![field("value", Spec::AnyQuantity, true)])
}
fn block_statistics_inputs() -> Vec<FieldSpec> {
    vec![
        field(
            "pixels",
            sequence_spec(Spec::AnyQuantity, MAX_SEQUENCE_ITEMS),
            true,
        ),
        field("width", count_spec(), true),
        field("height", count_spec(), true),
        field("columns", count_spec(), true),
        field("rows", count_spec(), true),
        field("method", text_spec(AGGREGATE_METHODS), true),
    ]
}
fn block_statistics_output() -> Spec {
    record_spec(vec![field(
        "blocks",
        sequence_spec(Spec::AnyQuantity, MAX_SEQUENCE_ITEMS),
        true,
    )])
}

fn single_output(field_name: &str, value: ComputeValue) -> BTreeMap<String, ComputeValue> {
    BTreeMap::from([(field_name.to_string(), value)])
}

fn checked_finite(value: f64, message: &str) -> Result<f64, String> {
    if value.is_finite() {
        Ok(value)
    } else {
        Err(message.to_string())
    }
}

fn quantity_convert(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let value = quantity(input.get("value").ok_or("missing value")?, "value")?;
    let unit = text(input.get("unit").ok_or("missing unit")?, "unit")?;
    Ok(single_output(
        "result",
        ComputeValue::Quantity(convert_quantity(&value, unit)?),
    ))
}

fn quantity_scale(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let factor = quantity(input.get("factor").ok_or("missing factor")?, "factor")?;
    let value = quantity(input.get("value").ok_or("missing value")?, "value")?;
    let output_unit = text(
        input.get("outputUnit").ok_or("missing outputUnit")?,
        "outputUnit",
    )?;
    let factor_info =
        unit_info(&factor.unit).ok_or_else(|| format!("unknown factor unit {}", factor.unit))?;
    if factor_info.dimension != "count" && factor_info.dimension != "ratio" {
        return Err("scale factor must be dimensionless (count or ratio)".to_string());
    }
    let scalar = checked_finite(factor.value * factor_info.factor, "scale factor overflow")?;
    let mut converted = convert_quantity(&value, output_unit)?;
    let original_value = converted.value;
    converted.value = checked_finite(original_value * scalar, "scaled value is not finite")?;
    converted.uncertainty = match (converted.uncertainty, factor.uncertainty) {
        (Some(value_uncertainty), Some(factor_uncertainty)) => {
            let scaled_factor = factor_uncertainty * factor_info.factor;
            let first = value_uncertainty * scalar;
            let second = original_value * scaled_factor;
            Some(checked_finite(
                (first * first + second * second).sqrt(),
                "scale uncertainty is not finite",
            )?)
        }
        _ => None,
    };
    Ok(single_output("result", ComputeValue::Quantity(converted)))
}

fn quantity_ratio(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let numerator = quantity(
        input.get("numerator").ok_or("missing numerator")?,
        "numerator",
    )?;
    let denominator = quantity(
        input.get("denominator").ok_or("missing denominator")?,
        "denominator",
    )?;
    let as_percent = flag(
        input.get("asPercent").ok_or("missing asPercent")?,
        "asPercent",
    )?;
    let converted_numerator = convert_quantity(&numerator, &denominator.unit)?;
    if denominator.value == 0.0 {
        return Err("ratio denominator is zero".to_string());
    }
    let value = checked_finite(
        converted_numerator.value / denominator.value,
        "ratio is not finite",
    )?;
    let uncertainty = match (converted_numerator.uncertainty, denominator.uncertainty) {
        (Some(numerator_uncertainty), Some(denominator_uncertainty)) => {
            let first = numerator_uncertainty / denominator.value;
            let second = value * denominator_uncertainty / denominator.value;
            Some((first * first + second * second).sqrt())
        }
        _ => None,
    };
    let (final_value, unit) = if as_percent {
        (value * 100.0, "%")
    } else {
        (value, "ratio")
    };
    let final_uncertainty = uncertainty.map(|value| if as_percent { value * 100.0 } else { value });
    if final_uncertainty.is_some_and(|value| !value.is_finite()) {
        return Err("ratio uncertainty is not finite".to_string());
    }
    Ok(single_output(
        "result",
        ComputeValue::Quantity(Quantity {
            value: checked_finite(final_value, "ratio is not finite")?,
            unit: unit.to_string(),
            uncertainty: final_uncertainty,
        }),
    ))
}

fn quantity_add(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let left = quantity(input.get("left").ok_or("missing left")?, "left")?;
    let right = quantity(input.get("right").ok_or("missing right")?, "right")?;
    let unit = text(input.get("unit").ok_or("missing unit")?, "unit")?;
    let left = convert_quantity(&left, unit)?;
    let right = convert_quantity(&right, unit)?;
    let value = checked_finite(left.value + right.value, "sum is not finite")?;
    let uncertainty = match (left.uncertainty, right.uncertainty) {
        (Some(left), Some(right)) => Some((left * left + right * right).sqrt()),
        _ => None,
    };
    Ok(single_output(
        "result",
        ComputeValue::Quantity(Quantity {
            value,
            unit: unit.to_string(),
            uncertainty,
        }),
    ))
}

fn aggregate_quantities(values: &[Quantity], method: &str, unit: &str) -> Result<Quantity, String> {
    if values.is_empty() {
        return Err("cannot aggregate an empty sequence".to_string());
    }
    if !AGGREGATE_METHODS.contains(&method) {
        return Err(format!("unsupported aggregate method {method}"));
    }
    let target_info = unit_info(unit).ok_or_else(|| format!("unknown output unit {unit}"))?;
    let converted = values
        .iter()
        .map(|value| convert_quantity(value, unit))
        .collect::<Result<Vec<_>, _>>()?;
    if converted.iter().any(|value| {
        unit_info(&value.unit).is_none_or(|info| info.dimension != target_info.dimension)
    }) {
        return Err("aggregate values have incompatible dimensions".to_string());
    }
    let count = converted.len() as f64;
    match method {
        "sum" | "mean" => {
            let sum = converted.iter().try_fold(0.0, |total, value| {
                checked_finite(total + value.value, "aggregate overflow")
            })?;
            let value = if method == "mean" { sum / count } else { sum };
            let uncertainty = if converted.iter().all(|value| value.uncertainty.is_some()) {
                let variance = converted
                    .iter()
                    .map(|value| value.uncertainty.unwrap_or(0.0).powi(2))
                    .sum::<f64>();
                Some(variance.sqrt() / if method == "mean" { count } else { 1.0 })
            } else {
                None
            };
            Ok(Quantity {
                value: checked_finite(value, "aggregate result is not finite")?,
                unit: unit.to_string(),
                uncertainty,
            })
        }
        "median" => {
            let mut sorted = converted
                .into_iter()
                .map(|value| value.value)
                .collect::<Vec<_>>();
            sorted.sort_by(f64::total_cmp);
            let middle = sorted.len() / 2;
            let value = if sorted.len() % 2 == 0 {
                (sorted[middle - 1] + sorted[middle]) / 2.0
            } else {
                sorted[middle]
            };
            Ok(Quantity {
                value: checked_finite(value, "median is not finite")?,
                unit: unit.to_string(),
                uncertainty: None,
            })
        }
        "min" => {
            let value = converted
                .into_iter()
                .map(|value| value.value)
                .fold(f64::INFINITY, f64::min);
            Ok(Quantity {
                value,
                unit: unit.to_string(),
                uncertainty: None,
            })
        }
        "max" => {
            let value = converted
                .into_iter()
                .map(|value| value.value)
                .fold(f64::NEG_INFINITY, f64::max);
            Ok(Quantity {
                value,
                unit: unit.to_string(),
                uncertainty: None,
            })
        }
        _ => unreachable!(),
    }
}

fn statistics_aggregate(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let items = sequence(input.get("values").ok_or("missing values")?, "values")?;
    let method = text(input.get("method").ok_or("missing method")?, "method")?;
    let unit = text(input.get("unit").ok_or("missing unit")?, "unit")?;
    let quantities = items
        .iter()
        .enumerate()
        .map(|(index, item)| quantity(item, &format!("values[{index}]")))
        .collect::<Result<Vec<_>, _>>()?;
    Ok(single_output(
        "value",
        ComputeValue::Quantity(aggregate_quantities(&quantities, method, unit)?),
    ))
}

fn sequence_at(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let values = sequence(input.get("values").ok_or("missing values")?, "values")?;
    let index = integer_parameter(input.get("index").ok_or("missing index")?, "index")?;
    let value = values.get(index).ok_or_else(|| {
        format!(
            "sequence index {index} is out of bounds for {} items",
            values.len()
        )
    })?;
    Ok(single_output("value", value.clone()))
}

fn quantity_to_duration(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let value = quantity(input.get("value").ok_or("missing value")?, "value")?;
    let seconds = convert_quantity(&value, "s")?.value;
    if seconds < 0.0 {
        return Err("time quantity must not be negative".to_string());
    }
    Ok(single_output(
        "duration",
        ComputeValue::Duration { seconds },
    ))
}

fn time_add_duration(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let start = instant(input.get("start").ok_or("missing start")?, "start")?;
    let seconds = match input.get("duration").ok_or("missing duration")? {
        ComputeValue::Duration { seconds } => *seconds,
        _ => return Err("duration must be a duration value".to_string()),
    };
    if !seconds.is_finite() || seconds < 0.0 {
        return Err("duration must be finite and non-negative".to_string());
    }
    let millis = seconds * 1000.0;
    let rounded = millis.round();
    if !millis.is_finite()
        || millis < 0.0
        || rounded >= i64::MAX as f64
        || (millis - rounded).abs() > 1e-6
    {
        return Err("duration must resolve to whole milliseconds within instant range".to_string());
    }
    let end = start
        .checked_add(rounded as i64)
        .ok_or_else(|| "instant arithmetic overflow".to_string())?;
    Ok(single_output(
        "end",
        ComputeValue::Instant {
            epoch_millis: end,
            time_scale: "UTC".to_string(),
        },
    ))
}

fn time_order(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let first = instant(input.get("first").ok_or("missing first")?, "first")?;
    let second = instant(input.get("second").ok_or("missing second")?, "second")?;
    let ordering = if first < second {
        "BEFORE"
    } else if first == second {
        "EQUAL"
    } else {
        "AFTER"
    };
    Ok(single_output(
        "ordering",
        ComputeValue::Text(ordering.to_string()),
    ))
}

fn record_pack3(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let first = input.get("first").ok_or("missing first")?.clone();
    let second = input.get("second").ok_or("missing second")?.clone();
    let third = input.get("third").ok_or("missing third")?.clone();
    Ok(BTreeMap::from([
        ("first".to_string(), first),
        ("second".to_string(), second),
        ("third".to_string(), third),
    ]))
}

fn time_overlap(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let first = record(input.get("first").ok_or("missing first")?, "first")?;
    let second = record(input.get("second").ok_or("missing second")?, "second")?;
    let first_start = instant(
        first.get("start").ok_or("first.start is missing")?,
        "first.start",
    )?;
    let first_end = instant(first.get("end").ok_or("first.end is missing")?, "first.end")?;
    let second_start = instant(
        second.get("start").ok_or("second.start is missing")?,
        "second.start",
    )?;
    let second_end = instant(
        second.get("end").ok_or("second.end is missing")?,
        "second.end",
    )?;
    if first_start > first_end || second_start > second_end {
        return Err("time range start must not be after end".to_string());
    }
    let start = first_start.max(second_start);
    let end = first_end.min(second_end);
    let mut output = BTreeMap::from([("intersects".to_string(), ComputeValue::Flag(start <= end))]);
    if start <= end {
        output.insert(
            "start".to_string(),
            ComputeValue::Instant {
                epoch_millis: start,
                time_scale: "UTC".to_string(),
            },
        );
        output.insert(
            "end".to_string(),
            ComputeValue::Instant {
                epoch_millis: end,
                time_scale: "UTC".to_string(),
            },
        );
        output.insert(
            "duration".to_string(),
            ComputeValue::Duration {
                seconds: (end - start) as f64 / 1000.0,
            },
        );
    }
    Ok(output)
}

fn policy_quantity_range(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let measured = quantity(input.get("measured").ok_or("missing measured")?, "measured")?;
    let minimum_raw = quantity(input.get("minimum").ok_or("missing minimum")?, "minimum")?;
    let maximum_raw = quantity(input.get("maximum").ok_or("missing maximum")?, "maximum")?;
    let minimum = convert_quantity(&minimum_raw, &measured.unit)?;
    let maximum = convert_quantity(&maximum_raw, &measured.unit)?;
    if minimum.value > maximum.value {
        return Err("policy minimum exceeds maximum".to_string());
    }
    let minimum_margin = checked_finite(
        measured.value - minimum.value,
        "minimum margin is not finite",
    )?;
    let maximum_margin = checked_finite(
        maximum.value - measured.value,
        "maximum margin is not finite",
    )?;
    let verdict = if measured.uncertainty.is_some()
        || minimum_raw.uncertainty.is_some()
        || maximum_raw.uncertainty.is_some()
    {
        "INSUFFICIENT_EVIDENCE"
    } else if minimum_margin >= 0.0 && maximum_margin >= 0.0 {
        "PASS"
    } else {
        "FAIL"
    };
    Ok(BTreeMap::from([
        (
            "measured".to_string(),
            ComputeValue::Quantity(measured.clone()),
        ),
        (
            "minimumMargin".to_string(),
            ComputeValue::Quantity(Quantity {
                value: minimum_margin,
                unit: measured.unit.clone(),
                uncertainty: None,
            }),
        ),
        (
            "maximumMargin".to_string(),
            ComputeValue::Quantity(Quantity {
                value: maximum_margin,
                unit: measured.unit.clone(),
                uncertainty: None,
            }),
        ),
        (
            "verdict".to_string(),
            ComputeValue::Text(verdict.to_string()),
        ),
    ]))
}

fn materialize_pixels(
    values: &[ComputeValue],
    width: usize,
    height: usize,
) -> Result<(Vec<Quantity>, String), String> {
    let expected = width
        .checked_mul(height)
        .ok_or_else(|| "image dimensions overflow".to_string())?;
    if values.len() != expected {
        return Err(format!(
            "pixel count {} does not match {width}x{height}",
            values.len()
        ));
    }
    if values.is_empty() {
        return Err("image has no pixels".to_string());
    }
    let first = quantity(&values[0], "pixels[0]")?;
    let info =
        unit_info(&first.unit).ok_or_else(|| format!("unknown pixel unit {}", first.unit))?;
    let mut converted = Vec::with_capacity(values.len());
    for (index, value) in values.iter().enumerate() {
        let quantity = quantity(value, &format!("pixels[{index}]"))?;
        let quantity_info = unit_info(&quantity.unit)
            .ok_or_else(|| format!("unknown pixel unit {}", quantity.unit))?;
        if quantity_info.dimension != info.dimension {
            return Err("pixels use more than one physical dimension".to_string());
        }
        converted.push(convert_quantity(&quantity, &first.unit)?);
    }
    Ok((converted, first.unit))
}

fn image_roi_statistics(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let values = sequence(input.get("pixels").ok_or("missing pixels")?, "pixels")?;
    let width = integer_parameter(input.get("width").ok_or("missing width")?, "width")?;
    let height = integer_parameter(input.get("height").ok_or("missing height")?, "height")?;
    let x = integer_parameter(input.get("x").ok_or("missing x")?, "x")?;
    let y = integer_parameter(input.get("y").ok_or("missing y")?, "y")?;
    let region_width = integer_parameter(
        input.get("regionWidth").ok_or("missing regionWidth")?,
        "regionWidth",
    )?;
    let region_height = integer_parameter(
        input.get("regionHeight").ok_or("missing regionHeight")?,
        "regionHeight",
    )?;
    let method = text(input.get("method").ok_or("missing method")?, "method")?;
    let x_end = x
        .checked_add(region_width)
        .ok_or_else(|| "ROI bounds overflow".to_string())?;
    let y_end = y
        .checked_add(region_height)
        .ok_or_else(|| "ROI bounds overflow".to_string())?;
    if region_width == 0 || region_height == 0 || x_end > width || y_end > height {
        return Err("ROI is empty or outside image bounds".to_string());
    }
    let (pixels, unit) = materialize_pixels(values, width, height)?;
    let mut region = Vec::with_capacity(
        region_width
            .checked_mul(region_height)
            .ok_or("ROI size overflow")?,
    );
    for row in y..y_end {
        for column in x..x_end {
            region.push(pixels[row * width + column].clone());
        }
    }
    Ok(single_output(
        "value",
        ComputeValue::Quantity(aggregate_quantities(&region, method, &unit)?),
    ))
}

fn image_block_statistics(
    input: &BTreeMap<String, ComputeValue>,
) -> Result<BTreeMap<String, ComputeValue>, String> {
    let values = sequence(input.get("pixels").ok_or("missing pixels")?, "pixels")?;
    let width = integer_parameter(input.get("width").ok_or("missing width")?, "width")?;
    let height = integer_parameter(input.get("height").ok_or("missing height")?, "height")?;
    let columns = integer_parameter(input.get("columns").ok_or("missing columns")?, "columns")?;
    let rows = integer_parameter(input.get("rows").ok_or("missing rows")?, "rows")?;
    let method = text(input.get("method").ok_or("missing method")?, "method")?;
    if columns == 0 || rows == 0 || columns > width || rows > height {
        return Err("block grid must be non-empty and fit inside the image".to_string());
    }
    let (pixels, unit) = materialize_pixels(values, width, height)?;
    let mut blocks = Vec::with_capacity(columns.checked_mul(rows).ok_or("block count overflow")?);
    for block_row in 0..rows {
        let y_start = block_row * height / rows;
        let y_end = (block_row + 1) * height / rows;
        for block_column in 0..columns {
            let x_start = block_column * width / columns;
            let x_end = (block_column + 1) * width / columns;
            let mut region = Vec::with_capacity((x_end - x_start) * (y_end - y_start));
            for row in y_start..y_end {
                for column in x_start..x_end {
                    region.push(pixels[row * width + column].clone());
                }
            }
            blocks.push(ComputeValue::Quantity(aggregate_quantities(
                &region, method, &unit,
            )?));
        }
    }
    Ok(single_output("blocks", ComputeValue::Sequence(blocks)))
}

pub(crate) fn registry(_input: &Value) -> Result<Value, String> {
    Ok(Value::Array(
        kernels()
            .into_iter()
            .map(|kernel| {
                json!({
                    "id": kernel.id,
                    "version": kernel.version,
                    "inputs": (kernel.inputs)().into_iter().map(|field| json!({
                        "name": field.name,
                        "type": field.spec.to_json(),
                        "required": field.required,
                    })).collect::<Vec<_>>(),
                    "output": (kernel.output)().to_json(),
                    "basis": kernel.basis,
                    "operations": kernel.operations,
                })
            })
            .collect(),
    ))
}

#[derive(Clone, Debug)]
enum Binding {
    Literal(ComputeValue),
    Parameter(String),
    Resource { name: String, field: Option<String> },
    Node { node_id: String, field: String },
}

#[derive(Clone, Debug)]
struct PlanNode {
    id: String,
    kernel_id: String,
    version: u32,
    inputs: BTreeMap<String, Binding>,
}

#[derive(Clone, Debug)]
struct ResourceInput {
    value: ComputeValue,
    revision: u64,
}

#[derive(Clone, Copy, Debug)]
struct ComputeBudget {
    max_input_items: usize,
    max_operations: usize,
    max_memory_bytes: usize,
    max_duration_ms: u64,
}

impl Default for ComputeBudget {
    fn default() -> Self {
        Self {
            max_input_items: 1_000,
            max_operations: 10_000,
            max_memory_bytes: 16 * 1024 * 1024,
            max_duration_ms: 1_000,
        }
    }
}

fn parse_budget(input: &Value) -> Result<ComputeBudget, String> {
    let Some(object) = input.as_object() else {
        return Err("budget must be an object".to_string());
    };
    let mut budget = ComputeBudget::default();
    if let Some(value) = object.get("maxInputItems") {
        budget.max_input_items = positive_usize(value, "maxInputItems")?;
    }
    if let Some(value) = object.get("maxOperations") {
        budget.max_operations = positive_usize(value, "maxOperations")?;
    }
    if let Some(value) = object.get("maxMemoryBytes") {
        budget.max_memory_bytes = positive_usize(value, "maxMemoryBytes")?;
    }
    if let Some(value) = object.get("maxDurationMillis") {
        budget.max_duration_ms = value
            .as_u64()
            .filter(|value| *value > 0)
            .ok_or_else(|| "maxDurationMillis must be a positive integer".to_string())?;
    }
    Ok(budget)
}

fn positive_usize(value: &Value, name: &str) -> Result<usize, String> {
    let value = value
        .as_u64()
        .filter(|value| *value > 0)
        .ok_or_else(|| format!("{name} must be a positive integer"))?;
    usize::try_from(value).map_err(|_| format!("{name} exceeds platform range"))
}

fn parse_typed_object(input: &Value, name: &str) -> Result<BTreeMap<String, ComputeValue>, String> {
    let object = input
        .as_object()
        .ok_or_else(|| format!("{name} must be an object"))?;
    let mut result = BTreeMap::new();
    for (key, value) in object {
        if key.is_empty() {
            return Err(format!("{name} contains a blank key"));
        }
        result.insert(key.clone(), ComputeValue::from_json(value)?);
    }
    Ok(result)
}

fn parse_resources(input: &Value) -> Result<BTreeMap<String, ResourceInput>, String> {
    let Some(object) = input.as_object() else {
        return Err("resources must be an object".to_string());
    };
    let mut resources = BTreeMap::new();
    for (name, raw) in object {
        if name.is_empty() {
            return Err("resource input has a blank name".to_string());
        }
        let entry = raw
            .as_object()
            .ok_or_else(|| format!("resource input {name} must be an object"))?;
        let revision = entry
            .get("revision")
            .and_then(Value::as_u64)
            .ok_or_else(|| format!("resource input {name} has no valid revision"))?;
        let value = ComputeValue::from_json(
            entry
                .get("value")
                .ok_or_else(|| format!("resource input {name} has no typed value"))?,
        )?;
        resources.insert(name.clone(), ResourceInput { value, revision });
    }
    Ok(resources)
}

fn parse_binding(value: &Value) -> Result<Binding, String> {
    let object = value
        .as_object()
        .ok_or_else(|| "graph input binding must be an object".to_string())?;
    let recognized = ["literal", "parameter", "resource", "node"]
        .into_iter()
        .filter(|key| object.contains_key(*key))
        .count();
    if recognized != 1 {
        return Err(
            "graph input binding must contain exactly one of literal, parameter, resource or node"
                .to_string(),
        );
    }
    if let Some(literal) = object.get("literal") {
        return Ok(Binding::Literal(ComputeValue::from_json(literal)?));
    }
    if let Some(parameter) = object.get("parameter") {
        let name = parameter
            .as_str()
            .filter(|name| !name.is_empty())
            .ok_or_else(|| "parameter binding must be a non-empty string".to_string())?;
        return Ok(Binding::Parameter(name.to_string()));
    }
    if let Some(resource) = object.get("resource") {
        let name = resource
            .as_str()
            .filter(|name| !name.is_empty())
            .ok_or_else(|| "resource binding must be a non-empty string".to_string())?;
        let field = match object.get("field") {
            None | Some(Value::Null) => None,
            Some(Value::String(field)) if !field.is_empty() => Some(field.clone()),
            Some(_) => return Err("resource binding field must be a non-empty string".to_string()),
        };
        return Ok(Binding::Resource {
            name: name.to_string(),
            field,
        });
    }
    let node = object
        .get("node")
        .and_then(Value::as_object)
        .ok_or_else(|| "node binding must be an object".to_string())?;
    let node_id = node
        .get("nodeId")
        .and_then(Value::as_str)
        .filter(|id| !id.is_empty())
        .ok_or_else(|| "node binding requires nodeId".to_string())?;
    let field = node
        .get("field")
        .and_then(Value::as_str)
        .filter(|field| !field.is_empty())
        .ok_or_else(|| "node binding requires a non-empty field".to_string())?;
    Ok(Binding::Node {
        node_id: node_id.to_string(),
        field: field.to_string(),
    })
}

fn parse_plan(input: &Value) -> Result<(Vec<PlanNode>, String), String> {
    let plan = input
        .as_object()
        .ok_or_else(|| "plan must be an object".to_string())?;
    let output_node_id = plan
        .get("outputNodeId")
        .and_then(Value::as_str)
        .filter(|id| !id.is_empty())
        .ok_or_else(|| "plan outputNodeId must be set".to_string())?
        .to_string();
    let nodes = plan
        .get("nodes")
        .and_then(Value::as_array)
        .ok_or_else(|| "plan nodes must be an array".to_string())?;
    if nodes.is_empty() || nodes.len() > MAX_GRAPH_NODES {
        return Err(format!("plan must contain 1 to {MAX_GRAPH_NODES} nodes"));
    }
    let mut result = Vec::with_capacity(nodes.len());
    let mut ids = BTreeSet::new();
    for raw in nodes {
        let node = raw
            .as_object()
            .ok_or_else(|| "plan node must be an object".to_string())?;
        let id = node
            .get("nodeId")
            .and_then(Value::as_str)
            .filter(|id| !id.is_empty())
            .ok_or_else(|| "plan node requires nodeId".to_string())?
            .to_string();
        if !ids.insert(id.clone()) {
            return Err(format!("duplicate computation node {id}"));
        }
        let kernel_id = node
            .get("kernelId")
            .and_then(Value::as_str)
            .filter(|id| !id.is_empty())
            .ok_or_else(|| format!("node {id} requires kernelId"))?
            .to_string();
        let version = node
            .get("version")
            .and_then(Value::as_u64)
            .and_then(|version| u32::try_from(version).ok())
            .filter(|version| *version > 0)
            .ok_or_else(|| format!("node {id} requires a positive version"))?;
        let inputs = node
            .get("inputs")
            .and_then(Value::as_object)
            .ok_or_else(|| format!("node {id} inputs must be an object"))?;
        let mut bindings = BTreeMap::new();
        for (name, binding) in inputs {
            if name.is_empty() {
                return Err(format!("node {id} has a blank input name"));
            }
            bindings.insert(
                name.clone(),
                parse_binding(binding)
                    .map_err(|error| format!("node {id} input {name}: {error}"))?,
            );
        }
        result.push(PlanNode {
            id,
            kernel_id,
            version,
            inputs: bindings,
        });
    }
    if !ids.contains(&output_node_id) {
        return Err(format!("outputNodeId {output_node_id} is not declared"));
    }
    Ok((result, output_node_id))
}

fn count_items(value: &ComputeValue) -> Result<usize, String> {
    match value {
        ComputeValue::Record(fields) => fields.values().try_fold(0usize, |total, value| {
            total
                .checked_add(count_items(value)?)
                .ok_or_else(|| "input item count overflow".to_string())
        }),
        ComputeValue::Sequence(values) => values.iter().try_fold(0usize, |total, value| {
            total
                .checked_add(count_items(value)?)
                .ok_or_else(|| "input item count overflow".to_string())
        }),
        _ => Ok(1),
    }
}

fn kernel_for(id: &str, version: u32) -> Option<KernelDefinition> {
    kernels()
        .into_iter()
        .find(|kernel| kernel.id == id && kernel.version == version)
}

fn topological_order(nodes: &[PlanNode]) -> Result<Vec<usize>, String> {
    let index = nodes
        .iter()
        .enumerate()
        .map(|(position, node)| (node.id.as_str(), position))
        .collect::<BTreeMap<_, _>>();
    let mut indegree = vec![0usize; nodes.len()];
    let mut dependents = vec![Vec::<usize>::new(); nodes.len()];
    let mut edges_seen = BTreeSet::new();
    for (position, node) in nodes.iter().enumerate() {
        for binding in node.inputs.values() {
            if let Binding::Node { node_id, .. } = binding {
                let dependency = *index
                    .get(node_id.as_str())
                    .ok_or_else(|| format!("node {} references unknown node {node_id}", node.id))?;
                if edges_seen.insert((dependency, position)) {
                    indegree[position] += 1;
                    dependents[dependency].push(position);
                }
            }
        }
    }
    let mut ready = nodes
        .iter()
        .enumerate()
        .filter_map(|(position, node)| {
            (indegree[position] == 0).then_some((node.id.clone(), position))
        })
        .collect::<BTreeSet<_>>();
    let mut ordered = Vec::with_capacity(nodes.len());
    while let Some((_, position)) = ready.pop_first() {
        ordered.push(position);
        for dependent in &dependents[position] {
            indegree[*dependent] -= 1;
            if indegree[*dependent] == 0 {
                ready.insert((nodes[*dependent].id.clone(), *dependent));
            }
        }
    }
    if ordered.len() != nodes.len() {
        return Err("computation graph contains a cycle".to_string());
    }
    Ok(ordered)
}

fn resolve_binding(
    node_id: &str,
    input_name: &str,
    binding: &Binding,
    parameters: &BTreeMap<String, ComputeValue>,
    resources: &BTreeMap<String, ResourceInput>,
    outputs: &BTreeMap<String, ComputeValue>,
    used_resources: &mut BTreeSet<String>,
) -> Result<ComputeValue, String> {
    match binding {
        Binding::Literal(value) => Ok(value.clone()),
        Binding::Parameter(name) => parameters.get(name).cloned().ok_or_else(|| {
            format!("node {node_id} input {input_name} reads missing parameter {name}")
        }),
        Binding::Resource { name, field } => {
            let resource = resources.get(name).ok_or_else(|| {
                format!("node {node_id} input {input_name} reads missing resource {name}")
            })?;
            used_resources.insert(name.clone());
            if let Some(field) = field {
                let fields = record(&resource.value, name)?;
                fields
                    .get(field)
                    .cloned()
                    .ok_or_else(|| format!("node {node_id} input {input_name} reads missing resource field {name}.{field}"))
            } else {
                Ok(resource.value.clone())
            }
        }
        Binding::Node {
            node_id: source,
            field,
        } => {
            let output = outputs.get(source).ok_or_else(|| {
                format!("node {node_id} input {input_name} reads unavailable node {source}")
            })?;
            let fields = record(output, source)?;
            fields.get(field).cloned().ok_or_else(|| {
                format!("node {node_id} input {input_name} reads missing field {source}.{field}")
            })
        }
    }
}

pub(crate) fn execute(input: &Value) -> Result<Value, String> {
    let object = input
        .as_object()
        .ok_or_else(|| "computation request must be an object".to_string())?;
    let started = Instant::now();
    let (nodes, output_node_id) =
        parse_plan(object.get("plan").ok_or("missing computation plan")?)?;
    let parameters = object
        .get("parameters")
        .map(|value| parse_typed_object(value, "parameters"))
        .transpose()?
        .unwrap_or_default();
    let resources = object
        .get("resources")
        .map(parse_resources)
        .transpose()?
        .unwrap_or_default();
    let budget = object
        .get("budget")
        .map(parse_budget)
        .transpose()?
        .unwrap_or_default();

    let parameter_items = parameters.values().try_fold(0usize, |total, value| {
        total
            .checked_add(count_items(value)?)
            .ok_or_else(|| "input item count overflow".to_string())
    })?;
    let resource_items = resources.values().try_fold(0usize, |total, resource| {
        total
            .checked_add(count_items(&resource.value)?)
            .ok_or_else(|| "input item count overflow".to_string())
    })?;
    if parameter_items.saturating_add(resource_items) > budget.max_input_items {
        return Err(format!(
            "input items exceed budget {}",
            budget.max_input_items
        ));
    }
    let baseline_bytes = parameters
        .values()
        .try_fold(0usize, |total, value| {
            total
                .checked_add(value.estimated_bytes()?)
                .ok_or_else(|| "input memory overflow".to_string())
        })?
        .checked_add(resources.values().try_fold(0usize, |total, resource| {
            total
                .checked_add(resource.value.estimated_bytes()?)
                .ok_or_else(|| "input memory overflow".to_string())
        })?)
        .ok_or_else(|| "input memory overflow".to_string())?;
    if baseline_bytes > budget.max_memory_bytes {
        return Err(format!(
            "input values exceed memory budget {}",
            budget.max_memory_bytes
        ));
    }

    let order = topological_order(&nodes)?;
    let mut outputs = BTreeMap::<String, ComputeValue>::new();
    let mut used_resources = BTreeSet::new();
    let mut trace = Vec::with_capacity(nodes.len());
    let mut operations = 0usize;

    for position in order {
        let node = &nodes[position];
        let kernel = kernel_for(&node.kernel_id, node.version).ok_or_else(|| {
            format!(
                "node {} references unknown kernel {}@{}",
                node.id, node.kernel_id, node.version
            )
        })?;
        let definitions = (kernel.inputs)();
        let expected_names = definitions
            .iter()
            .map(|field| field.name.as_str())
            .collect::<BTreeSet<_>>();
        if let Some(unknown) = node
            .inputs
            .keys()
            .find(|name| !expected_names.contains(name.as_str()))
        {
            return Err(format!("node {} has unknown input {unknown}", node.id));
        }
        let mut resolved = BTreeMap::new();
        for definition in &definitions {
            match node.inputs.get(&definition.name) {
                None if definition.required => {
                    return Err(format!(
                        "node {} is missing input {}",
                        node.id, definition.name
                    ));
                }
                None => {}
                Some(binding) => {
                    let value = resolve_binding(
                        &node.id,
                        &definition.name,
                        binding,
                        &parameters,
                        &resources,
                        &outputs,
                        &mut used_resources,
                    )?;
                    validate_type(
                        &definition.spec,
                        &value,
                        &format!("node {}.{}", node.id, definition.name),
                    )?;
                    resolved.insert(definition.name.clone(), value);
                }
            }
        }
        let input_bytes = resolved.values().try_fold(0usize, |total, value| {
            total
                .checked_add(value.estimated_bytes()?)
                .ok_or_else(|| "node memory overflow".to_string())
        })?;
        let output =
            (kernel.run)(&resolved).map_err(|error| format!("node {} failed: {error}", node.id))?;
        let output = ComputeValue::Record(output);
        validate_type(
            &(kernel.output)(),
            &output,
            &format!("node {}.output", node.id),
        )?;
        let output_bytes = output.estimated_bytes()?;
        let retained_bytes = outputs.values().try_fold(0usize, |total, value| {
            total
                .checked_add(value.estimated_bytes()?)
                .ok_or_else(|| "node memory overflow".to_string())
        })?;
        let working_bytes = baseline_bytes
            .checked_add(retained_bytes)
            .and_then(|value| value.checked_add(input_bytes))
            .and_then(|value| value.checked_add(output_bytes))
            .ok_or_else(|| "node memory overflow".to_string())?;
        if working_bytes > budget.max_memory_bytes {
            return Err(format!(
                "node {} exceeds memory budget {}",
                node.id, budget.max_memory_bytes
            ));
        }
        operations = operations
            .checked_add(
                usize::try_from(kernel.operations).map_err(|_| "operation count overflow")?,
            )
            .ok_or_else(|| "operation count overflow".to_string())?;
        if operations > budget.max_operations {
            return Err(format!(
                "computation exceeds operation budget {}",
                budget.max_operations
            ));
        }
        if started.elapsed() > StdDuration::from_millis(budget.max_duration_ms) {
            return Err(format!(
                "computation exceeds duration budget {} ms",
                budget.max_duration_ms
            ));
        }
        trace.push(json!({
            "nodeId": node.id,
            "kernelId": kernel.id,
            "version": kernel.version,
            "operations": kernel.operations,
            "basis": kernel.basis,
        }));
        outputs.insert(node.id.clone(), output);
    }

    let output = outputs
        .remove(&output_node_id)
        .ok_or_else(|| format!("output node {output_node_id} was not evaluated"))?;
    let output_node = nodes
        .iter()
        .find(|node| node.id == output_node_id)
        .ok_or_else(|| format!("output node {output_node_id} is missing"))?;
    let final_basis = kernel_for(&output_node.kernel_id, output_node.version)
        .map(|kernel| kernel.basis)
        .ok_or_else(|| {
            format!(
                "output node {} references an unavailable kernel",
                output_node.id
            )
        })?;
    let resource_revisions = used_resources
        .iter()
        .map(|name| {
            let resource = resources
                .get(name)
                .ok_or_else(|| format!("used resource {name} disappeared"))?;
            Ok((name.clone(), json!(resource.revision)))
        })
        .collect::<Result<Map<String, Value>, String>>()?;
    Ok(json!({
        "outputNodeId": output_node_id,
        "value": output.to_json(),
        "basis": final_basis,
        "operations": operations,
        "resourceRevisions": resource_revisions,
        "trace": trace,
        "elapsedMilliseconds": started.elapsed().as_millis(),
    }))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn quantity_json(value: f64, unit: &str) -> Value {
        json!({"kind": "quantity", "value": value, "unit": unit})
    }

    fn count_json(value: u64) -> Value {
        quantity_json(value as f64, "count")
    }

    fn text_json(value: &str) -> Value {
        json!({"kind": "text", "value": value})
    }

    fn flag_json(value: bool) -> Value {
        json!({"kind": "flag", "value": value})
    }

    fn instant_json(epoch_millis: i64) -> Value {
        json!({"kind": "instant", "epochMillis": epoch_millis, "timeScale": "UTC"})
    }

    fn record_json(fields: Value) -> Value {
        json!({"kind": "record", "fields": fields})
    }

    fn scaled_duration_request() -> Value {
        json!({
            "plan": {
                "outputNodeId": "total",
                "nodes": [{
                    "nodeId": "total",
                    "kernelId": "core.quantity.scale",
                    "version": 1,
                    "inputs": {
                        "factor": {"parameter": "count"},
                        "value": {"parameter": "each"},
                        "outputUnit": {"literal": text_json("s")}
                    }
                }]
            },
            "parameters": {
                "count": quantity_json(3.0, "frames"),
                "each": quantity_json(90_000.0, "ms")
            }
        })
    }

    #[test]
    fn registry_has_unique_versioned_kernels_and_explicit_evidence_class() {
        let entries = registry(&json!({})).unwrap().as_array().unwrap().clone();
        let mut ids = BTreeSet::new();
        assert!(entries.len() >= 12);
        for entry in &entries {
            assert_eq!(entry["version"], 1);
            assert!(ids.insert(entry["id"].as_str().unwrap().to_string()));
            assert!(entry["output"].is_object());
            assert!(entry["inputs"].is_array());
        }
        let policy = entries
            .iter()
            .find(|entry| entry["id"] == "core.policy.quantityRange")
            .unwrap();
        assert_eq!(policy["basis"], "policyVerdict");
    }

    #[test]
    fn executes_quantity_scale_with_unit_conversion_and_structured_trace() {
        let request = scaled_duration_request();
        let original = request.clone();
        let result = execute(&request).unwrap();
        assert_eq!(request, original);
        assert_eq!(result["outputNodeId"], "total");
        assert_eq!(result["basis"], "derived");
        assert_eq!(result["operations"], 1);
        let total = &result["value"]["fields"]["result"];
        assert_eq!(total["unit"], "s");
        assert!((total["value"].as_f64().unwrap() - 270.0).abs() < 1e-12);
        assert_eq!(result["trace"][0]["kernelId"], "core.quantity.scale");
        assert_eq!(result["trace"][0]["version"], 1);
        assert_eq!(result["resourceRevisions"].as_object().unwrap().len(), 0);
    }

    #[test]
    fn composes_duration_instant_and_ordering_across_general_kernels() {
        let request = json!({
            "plan": {
                "outputNodeId": "combined",
                "nodes": [
                    {
                        "nodeId": "total",
                        "kernelId": "core.quantity.scale",
                        "version": 1,
                        "inputs": {
                            "factor": {"parameter": "count"},
                            "value": {"parameter": "each"},
                            "outputUnit": {"literal": text_json("s")}
                        }
                    },
                    {
                        "nodeId": "duration",
                        "kernelId": "core.time.quantityToDuration",
                        "version": 1,
                        "inputs": {"value": {"node": {"nodeId": "total", "field": "result"}}}
                    },
                    {
                        "nodeId": "finish",
                        "kernelId": "core.time.addDuration",
                        "version": 1,
                        "inputs": {
                            "start": {"parameter": "windowStart"},
                            "duration": {"node": {"nodeId": "duration", "field": "duration"}}
                        }
                    },
                    {
                        "nodeId": "order",
                        "kernelId": "core.time.order",
                        "version": 1,
                        "inputs": {
                            "first": {"node": {"nodeId": "finish", "field": "end"}},
                            "second": {"parameter": "eventAt"}
                        }
                    },
                    {
                        "nodeId": "combined",
                        "kernelId": "core.record.pack3",
                        "version": 1,
                        "inputs": {
                            "first": {"node": {"nodeId": "total", "field": "result"}},
                            "second": {"node": {"nodeId": "finish", "field": "end"}},
                            "third": {"node": {"nodeId": "order", "field": "ordering"}}
                        }
                    }
                ]
            },
            "parameters": {
                "count": count_json(3),
                "each": quantity_json(1800.0, "s"),
                "windowStart": instant_json(10_000_000),
                "eventAt": instant_json(20_000_000)
            }
        });
        let result = execute(&request).unwrap();
        assert_eq!(result["operations"], 5);
        assert_eq!(result["trace"].as_array().unwrap().len(), 5);
        let fields = &result["value"]["fields"];
        assert!((fields["first"]["value"].as_f64().unwrap() - 5400.0).abs() < 1e-12);
        assert_eq!(fields["second"]["epochMillis"], 15_400_000);
        assert_eq!(fields["third"]["value"], "BEFORE");
    }

    #[test]
    fn image_roi_and_block_kernels_compose_into_a_relative_response() {
        let values = [80.0, 80.0, 80.0, 80.0, 100.0, 80.0, 80.0, 80.0, 80.0];
        let pixels = json!({
            "kind": "sequence",
            "values": values
                .iter()
                .map(|value| quantity_json(*value, "adu"))
                .collect::<Vec<_>>()
        });
        let request = json!({
            "plan": {
                "outputNodeId": "ratio",
                "nodes": [
                    {
                        "nodeId": "blocks",
                        "kernelId": "image.blocks.statistics",
                        "version": 1,
                        "inputs": {
                            "pixels": {"parameter": "pixels"},
                            "width": {"literal": quantity_json(3.0, "pixel")},
                            "height": {"literal": quantity_json(3.0, "pixel")},
                            "columns": {"literal": count_json(3)},
                            "rows": {"literal": count_json(3)},
                            "method": {"literal": text_json("mean")}
                        }
                    },
                    {
                        "nodeId": "edge",
                        "kernelId": "core.sequence.at",
                        "version": 1,
                        "inputs": {
                            "values": {"node": {"nodeId": "blocks", "field": "blocks"}},
                            "index": {"literal": count_json(0)}
                        }
                    },
                    {
                        "nodeId": "center",
                        "kernelId": "core.sequence.at",
                        "version": 1,
                        "inputs": {
                            "values": {"node": {"nodeId": "blocks", "field": "blocks"}},
                            "index": {"literal": count_json(4)}
                        }
                    },
                    {
                        "nodeId": "ratio",
                        "kernelId": "core.quantity.ratio",
                        "version": 1,
                        "inputs": {
                            "numerator": {"node": {"nodeId": "edge", "field": "value"}},
                            "denominator": {"node": {"nodeId": "center", "field": "value"}},
                            "asPercent": {"literal": flag_json(true)}
                        }
                    }
                ]
            },
            "parameters": {"pixels": pixels}
        });
        let result = execute(&request).unwrap();
        let ratio = &result["value"]["fields"]["result"];
        assert_eq!(ratio["unit"], "%");
        assert!((ratio["value"].as_f64().unwrap() - 80.0).abs() < 1e-12);

        let roi = execute(&json!({
            "plan": {
                "outputNodeId": "roi",
                "nodes": [{
                    "nodeId": "roi",
                    "kernelId": "image.roi.statistics",
                    "version": 1,
                    "inputs": {
                        "pixels": {"parameter": "pixels"},
                        "width": {"literal": count_json(3)},
                        "height": {"literal": count_json(3)},
                        "x": {"literal": count_json(1)},
                        "y": {"literal": count_json(1)},
                        "regionWidth": {"literal": count_json(1)},
                        "regionHeight": {"literal": count_json(1)},
                        "method": {"literal": text_json("median")}
                    }
                }]
            },
            "parameters": {"pixels": request["parameters"]["pixels"].clone()}
        }))
        .unwrap();
        assert_eq!(roi["value"]["fields"]["value"]["value"], 100.0);
        assert_eq!(roi["value"]["fields"]["value"]["unit"], "adu");
    }

    #[test]
    fn policy_range_reports_margins_and_does_not_hide_uncertainty() {
        let mut measured = quantity_json(72.0, "%");
        let request = json!({
            "plan": {
                "outputNodeId": "policy",
                "nodes": [{
                    "nodeId": "policy",
                    "kernelId": "core.policy.quantityRange",
                    "version": 1,
                    "inputs": {
                        "measured": {"parameter": "measured"},
                        "minimum": {"parameter": "minimum"},
                        "maximum": {"parameter": "maximum"}
                    }
                }]
            },
            "parameters": {
                "measured": measured,
                "minimum": quantity_json(0.6, "ratio"),
                "maximum": quantity_json(0.9, "ratio")
            }
        });
        let result = execute(&request).unwrap();
        assert_eq!(result["basis"], "policyVerdict");
        let fields = &result["value"]["fields"];
        assert_eq!(fields["verdict"]["value"], "PASS");
        assert!((fields["minimumMargin"]["value"].as_f64().unwrap() - 12.0).abs() < 1e-12);
        assert!((fields["maximumMargin"]["value"].as_f64().unwrap() - 18.0).abs() < 1e-12);

        measured["uncertainty"] = json!(2.0);
        let uncertain = execute(&json!({
            "plan": {
                "outputNodeId": "policy",
                "nodes": [{
                    "nodeId": "policy",
                    "kernelId": "core.policy.quantityRange",
                    "version": 1,
                    "inputs": {
                        "measured": {"parameter": "measured"},
                        "minimum": {"parameter": "minimum"},
                        "maximum": {"parameter": "maximum"}
                    }
                }]
            },
            "parameters": {
                "measured": measured,
                "minimum": quantity_json(0.6, "ratio"),
                "maximum": quantity_json(0.9, "ratio")
            }
        }))
        .unwrap();
        assert_eq!(
            uncertain["value"]["fields"]["verdict"]["value"],
            "INSUFFICIENT_EVIDENCE"
        );
    }

    #[test]
    fn interval_overlap_is_inclusive_and_optional_outputs_are_absent_without_overlap() {
        fn request(first_end: i64, second_start: i64) -> Value {
            json!({
                "plan": {
                    "outputNodeId": "overlap",
                    "nodes": [{
                        "nodeId": "overlap",
                        "kernelId": "core.time.overlap",
                        "version": 1,
                        "inputs": {
                            "first": {"literal": record_json(json!({
                                "start": instant_json(1_000), "end": instant_json(first_end)
                            }))},
                            "second": {"literal": record_json(json!({
                                "start": instant_json(second_start), "end": instant_json(5_000)
                            }))}
                        }
                    }]
                }
            })
        }
        let touching = execute(&request(2_000, 2_000)).unwrap();
        assert_eq!(touching["value"]["fields"]["intersects"]["value"], true);
        assert_eq!(touching["value"]["fields"]["duration"]["seconds"], 0.0);
        assert_eq!(touching["value"]["fields"]["start"]["epochMillis"], 2_000);

        let disjoint = execute(&request(1_500, 2_000)).unwrap();
        assert_eq!(disjoint["value"]["fields"]["intersects"]["value"], false);
        assert!(disjoint["value"]["fields"].get("start").is_none());
    }

    #[test]
    fn add_duration_accepts_binary_rounded_milliseconds_and_checks_fraction_and_overflow() {
        for (seconds, expected_millis) in [(0.0, 0), (1.001, 1_001), (1.005, 1_005), (1.015, 1_015)]
        {
            let input = BTreeMap::from([
                (
                    "start".to_string(),
                    ComputeValue::Instant {
                        epoch_millis: 1_000,
                        time_scale: "UTC".to_string(),
                    },
                ),
                ("duration".to_string(), ComputeValue::Duration { seconds }),
            ]);
            let output = time_add_duration(&input).unwrap();
            assert_eq!(
                output.get("end"),
                Some(&ComputeValue::Instant {
                    epoch_millis: 1_000 + expected_millis,
                    time_scale: "UTC".to_string(),
                })
            );
        }

        let fractional = BTreeMap::from([
            (
                "start".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 1_000,
                    time_scale: "UTC".to_string(),
                },
            ),
            (
                "duration".to_string(),
                ComputeValue::Duration { seconds: 0.0015 },
            ),
        ]);
        assert!(
            time_add_duration(&fractional)
                .unwrap_err()
                .contains("whole milliseconds")
        );

        let first = ComputeValue::Record(BTreeMap::from([
            (
                "start".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 1_000,
                    time_scale: "UTC".to_string(),
                },
            ),
            (
                "end".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 2_005,
                    time_scale: "UTC".to_string(),
                },
            ),
        ]));
        let second = ComputeValue::Record(BTreeMap::from([
            (
                "start".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 1_000,
                    time_scale: "UTC".to_string(),
                },
            ),
            (
                "end".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 2_005,
                    time_scale: "UTC".to_string(),
                },
            ),
        ]));
        let overlap = time_overlap(&BTreeMap::from([
            ("first".to_string(), first),
            ("second".to_string(), second),
        ]))
        .unwrap();
        let duration = overlap.get("duration").cloned().unwrap();
        let combined = time_add_duration(&BTreeMap::from([
            (
                "start".to_string(),
                ComputeValue::Instant {
                    epoch_millis: 3_000,
                    time_scale: "UTC".to_string(),
                },
            ),
            ("duration".to_string(), duration),
        ]))
        .unwrap();
        assert_eq!(
            combined.get("end"),
            Some(&ComputeValue::Instant {
                epoch_millis: 4_005,
                time_scale: "UTC".to_string(),
            })
        );

        let overflow = time_add_duration(&BTreeMap::from([
            (
                "start".to_string(),
                ComputeValue::Instant {
                    epoch_millis: i64::MAX - 1,
                    time_scale: "UTC".to_string(),
                },
            ),
            (
                "duration".to_string(),
                ComputeValue::Duration { seconds: 1.0 },
            ),
        ]));
        assert!(overflow.unwrap_err().contains("overflow"));
    }

    #[test]
    fn rejects_invalid_graphs_versions_types_inputs_and_budgets() {
        let cycle = json!({
            "plan": {
                "outputNodeId": "a",
                "nodes": [
                    {
                        "nodeId": "a",
                        "kernelId": "core.quantity.convert",
                        "version": 1,
                        "inputs": {
                            "value": {"node": {"nodeId": "b", "field": "result"}},
                            "unit": {"literal": text_json("s")}
                        }
                    },
                    {
                        "nodeId": "b",
                        "kernelId": "core.quantity.convert",
                        "version": 1,
                        "inputs": {
                            "value": {"node": {"nodeId": "a", "field": "result"}},
                            "unit": {"literal": text_json("s")}
                        }
                    }
                ]
            }
        });
        assert!(execute(&cycle).unwrap_err().contains("cycle"));

        let mut unknown = scaled_duration_request();
        unknown["plan"]["nodes"][0]["kernelId"] = json!("core.missing");
        assert!(execute(&unknown).unwrap_err().contains("unknown kernel"));

        let mut wrong_version = scaled_duration_request();
        wrong_version["plan"]["nodes"][0]["version"] = json!(99);
        assert!(
            execute(&wrong_version)
                .unwrap_err()
                .contains("unknown kernel")
        );

        let mut missing = scaled_duration_request();
        missing["parameters"]
            .as_object_mut()
            .unwrap()
            .remove("each");
        assert!(
            execute(&missing)
                .unwrap_err()
                .contains("missing parameter each")
        );

        let mut mismatch = scaled_duration_request();
        mismatch["parameters"]["value"] = quantity_json(10.0, "deg");
        mismatch["plan"]["nodes"][0]["inputs"]["value"] = json!({"parameter": "value"});
        assert!(execute(&mismatch).unwrap_err().contains("cannot convert"));

        let mut budget = scaled_duration_request();
        budget["budget"] = json!({"maxInputItems": 1});
        assert!(
            execute(&budget)
                .unwrap_err()
                .contains("input items exceed budget 1")
        );

        let mut operations = scaled_duration_request();
        operations["budget"] = json!({"maxOperations": 0});
        assert!(execute(&operations).unwrap_err().contains("maxOperations"));

        let out_of_bounds = json!({
            "plan": {
                "outputNodeId": "item",
                "nodes": [{
                    "nodeId": "item",
                    "kernelId": "core.sequence.at",
                    "version": 1,
                    "inputs": {
                        "values": {"parameter": "values"},
                        "index": {"literal": count_json(2)}
                    }
                }]
            },
            "parameters": {
                "values": {"kind": "sequence", "values": [quantity_json(1.0, "adu")]}
            }
        });
        assert!(
            execute(&out_of_bounds)
                .unwrap_err()
                .contains("out of bounds")
        );
    }
}
