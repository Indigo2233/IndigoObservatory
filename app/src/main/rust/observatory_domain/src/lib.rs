#![allow(unsafe_code)]

mod apk_delta;
mod astro;
mod autofocus;
mod blind_solver;
mod computation;
mod focus_field;
mod gemini;
mod horizon;
mod mount_protocol;
mod oasis;
mod optics;
mod optics_psf;
mod optics_wcs;
mod pointing;
mod pointing_motion;
mod polar;
mod push_ephemeris;
mod sequence;
mod skywatcher;
mod star_quality;
mod star_review;
mod widefield;
mod zwo_eaf;

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JFloatArray, JString};
use serde_json::{Value, json};
use std::panic::{AssertUnwindSafe, catch_unwind};

fn dispatch(operation: &str, input: &Value) -> Result<Value, String> {
    match operation {
        "computation.registry" => computation::registry(input),
        "computation.execute" => computation::execute(input),
        "autofocus.fitCurve" => autofocus::fit_curve(input),
        "apkDelta.buildIndex" => apk_delta::build_index(input),
        "apkDelta.prepare" => apk_delta::prepare(input),
        "gemini.identity" => gemini::parse_identity(input),
        "gemini.firmware" => gemini::parse_firmware(input),
        "gemini.status" => gemini::parse_status(input),
        "astro.pushTarget" => push_ephemeris::position(input),
        "astro.j2000ToTopocentric" => astro::j2000_to_topocentric(input),
        "astro.projectField" => astro::project_field(input),
        "astro.topocentricToJ2000" => astro::topocentric_to_j2000(input),
        "astro.horizontalToEquatorial" => astro::horizontal_to_equatorial(input),
        "astro.j2000ToJnow" => astro::j2000_to_jnow(input),
        "astro.jnowToJ2000" => astro::jnow_to_j2000(input),
        "astro.greenwichSidereal" => astro::greenwich_sidereal(input),
        "astro.refractionConstants" => astro::refraction_constants(input),
        "astro.refractionAtObservedAltitude" => astro::refraction_at_observed_altitude(input),
        "astro.refractedAltitude" => astro::refracted_altitude(input),
        "astro.refractedAltitudeFromConstants" => astro::refracted_altitude_from_constants(input),
        "astro.trueAltitude" => astro::true_altitude(input),
        "astro.trueAltitudeFromConstants" => astro::true_altitude_from_constants(input),
        "pointing.assessAuxiliaryCentering" => pointing::assess_auxiliary_centering(input),
        "pointing.motion" => pointing_motion::evaluate(input),
        "pointing.measurePhoneAxis" => astro::phone::measure(input),
        "pointing.fitHandEye" => astro::phone::hand_eye::fit(input),
        "pointing.convertPose" => astro::phone::hand_eye::convert(input),
        "pointing.phoneHold" => astro::phone::hold(input),
        "optics.parseWcs" => optics_wcs::parse(input),
        "optics.computeFov" => optics::compute_fov(input),
        "optics.computeSensorAngle" => optics::compute_sensor_angle(input),
        "polar.determineAxis" => polar::determine_axis(input),
        "polar.errorFor" => polar::error_for(input),
        "polar.resultForResidual" => polar::result_for_residual(input),
        "polar.correctionFieldInfo" => polar::correction_field_info(input),
        "polar.rotateForResidual" => polar::rotate_for_residual(input),
        "polar.declinationSpreadArcsec" => polar::declination_spread_arcsec(input),
        "wideField.estimateLimitingMagnitude" => {
            widefield::estimate_limiting_magnitude_operation(input)
        }
        "wideField.buildTriangleIndex" => widefield::build_triangle_index(input),
        "wideField.solveImu" => widefield::solve_imu(input),
        "wideField.prepareCatalog" => blind_solver::prepare_catalog(input),
        "wideField.solveBlind" => blind_solver::solve_blind(input),
        "wideField.cancel" => blind_solver::cancel_search(input),
        "wideField.clearCancel" => blind_solver::clear_search_cancellation(input),
        "oasis.encode" => oasis::encode(input),
        "oasis.int32Encode" => oasis::int32_encode(input),
        "oasis.int32Decode" => oasis::int32_decode(input),
        "oasis.endpointReport" => oasis::endpoint_report(input),
        "oasis.decode" => oasis::decode(input),
        "oasis.focuserStatus" => oasis::focuser_status(input),
        "oasis.focuserConfig" => oasis::focuser_config(input),
        "oasis.focuserConfigPayload" => oasis::focuser_config_payload(input),
        "oasis.relativeMovePayload" => oasis::relative_move_payload(input),
        "oasis.filterWheelStatus" => oasis::filter_wheel_status(input),
        "oasis.slotNamePayload" => oasis::slot_name_payload(input),
        "oasis.slotNameQueryPayload" => oasis::slot_name_query_payload(input),
        "oasis.parseSlotName" => oasis::parse_slot_name(input),
        "zwoEaf.query" => zwo_eaf::query(input),
        "zwoEaf.parseIdentity" => zwo_eaf::parse_identity(input),
        "zwoEaf.isReply" => zwo_eaf::is_reply_operation(input),
        "zwoEaf.supportsVerifiedProtocol" => zwo_eaf::supports_verified_protocol(input),
        "zwoEaf.parseStatus" => zwo_eaf::parse_status(input),
        "zwoEaf.moveCommand" => zwo_eaf::move_command(input),
        "zwoEaf.stopCommand" => zwo_eaf::stop_command(input),
        "zwoEaf.resetPositionCommand" => zwo_eaf::reset_position_command(input),
        "zwoEaf.settingsCommand" => zwo_eaf::settings_command(input),
        "mount.parseLx200" => mount_protocol::parse_lx200(input),
        "mount.parseIoptron" => mount_protocol::parse_ioptron(input),
        "mount.encodeLx200Goto" => mount_protocol::encode_lx200_goto(input),
        "mount.parseDmsDegrees" => mount_protocol::parse_dms_degrees(input),
        "skyWatcher.instantStop" => skywatcher::instant_stop(input),
        "skyWatcher.command" => skywatcher::command(input),
        "skyWatcher.axisCommand" => skywatcher::axis_command(input),
        "skyWatcher.parseReply" => skywatcher::parse_reply(input),
        "skyWatcher.isMotorReply" => skywatcher::is_motor_reply(input),
        "skyWatcher.intToHex" => skywatcher::int_to_hex(input),
        "skyWatcher.hexToInt" => skywatcher::hex_to_int(input),
        "skyWatcher.isAxisActive" => skywatcher::is_axis_active(input),
        "skyWatcher.isLowSpeedContinuous" => skywatcher::is_low_speed_continuous(input),
        "skyWatcher.needsInitialize" => skywatcher::needs_initialize(input),
        "sequence.evaluate" => sequence::dispatch(input),
        "starQuality.measureFits" => star_quality::measure_fits(input),
        "starQuality.cancel" => star_quality::cancel(input),
        "starQuality.layout" => star_quality::layout(input),
        "starQuality.review" => star_review::review(input),
        "starQuality.focusField" => focus_field::focus_field(input),
        "horizon.parseHrz" => horizon::parse_hrz(input),
        "horizon.formatHrz" => horizon::format_hrz(input),
        "horizon.sampleProfile" => horizon::sample_profile(input),
        "horizon.summarizeProfile" => horizon::summarize_profile(input),
        "horizon.imuAttitude" => horizon::imu_attitude(input),
        "horizon.matchLoopClosure" => horizon::match_loop_closure(input),
        "horizon.finalizeScan" => horizon::finalize_scan(input),
        "horizon.calibrateNorth" => horizon::calibrate_north(input),
        "horizon.targetVisibility" => horizon::target_visibility(input),
        "horizon.rankTargets" => horizon::rank_targets(input),
        "horizon.projectTouchSamples" => horizon::project_touch_samples(input),
        "horizon.applyEditSegment" => horizon::apply_edit_segment(input),
        _ => Err(format!("unknown observatory domain operation: {operation}")),
    }
}

fn result_json(result: Result<Value, String>) -> String {
    match result {
        Ok(value) => json!({"ok": true, "value": value}).to_string(),
        Err(error) => json!({"ok": false, "error": error}).to_string(),
    }
}

fn execute_jni(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    operation: JString<'_>,
    input_json: JString<'_>,
) -> jni::sys::jstring {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        let operation: String = env
            .get_string(&operation)
            .map_err(|error| error.to_string())?
            .into();
        let input_json: String = env
            .get_string(&input_json)
            .map_err(|error| error.to_string())?
            .into();
        let input: Value =
            serde_json::from_str(&input_json).map_err(|error| format!("invalid JSON: {error}"))?;
        Ok(result_json(dispatch(&operation, &input)))
    }))
    .unwrap_or_else(|_| Err("observatory domain call panicked".to_string()));
    let output = match result {
        Ok(value) => value,
        Err(error) => result_json(Err(error)),
    };
    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_execute(
    env: JNIEnv<'_>,
    class: JClass<'_>,
    operation: JString<'_>,
    input_json: JString<'_>,
) -> jni::sys::jstring {
    execute_jni(env, class, operation, input_json)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_astro_StarMapOpticsNative_execute(
    env: JNIEnv<'_>,
    class: JClass<'_>,
    operation: JString<'_>,
    input_json: JString<'_>,
) -> jni::sys::jstring {
    execute_jni(env, class, operation, input_json)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_extractStars(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    pixels: JFloatArray<'_>,
    width: jni::sys::jint,
    height: jni::sys::jint,
    max_stars: jni::sys::jint,
    grid_cell_px: jni::sys::jint,
    sigma_k: jni::sys::jfloat,
    fov_width_deg: jni::sys::jdouble,
    fov_height_deg: jni::sys::jdouble,
) -> jni::sys::jstring {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        let width = usize::try_from(width).map_err(|_| "invalid extraction width".to_string())?;
        let height =
            usize::try_from(height).map_err(|_| "invalid extraction height".to_string())?;
        let max_stars =
            usize::try_from(max_stars).map_err(|_| "invalid extraction star limit".to_string())?;
        let grid_cell_px =
            usize::try_from(grid_cell_px).map_err(|_| "invalid extraction grid".to_string())?;
        let expected = width
            .checked_mul(height)
            .ok_or_else(|| "extraction dimensions overflow".to_string())?;
        let actual = env
            .get_array_length(&pixels)
            .map_err(|error| error.to_string())?;
        let actual = usize::try_from(actual).map_err(|_| "invalid pixel buffer".to_string())?;
        if actual < expected {
            return Err("invalid image dimensions or pixel buffer".to_string());
        }
        let mut values = vec![0.0_f32; expected];
        env.get_float_array_region(&pixels, 0, &mut values)
            .map_err(|error| error.to_string())?;
        let extraction = widefield::extract(
            &values,
            widefield::ExtractionOptions {
                width,
                height,
                max_stars,
                grid_cell_px,
                sigma_k,
                fov_width_deg: fov_width_deg.is_finite().then_some(fov_width_deg),
                fov_height_deg: fov_height_deg.is_finite().then_some(fov_height_deg),
            },
        )?;
        Ok(json!({"ok": true, "value": extraction}).to_string())
    }))
    .unwrap_or_else(|_| Err("star extraction panicked".to_string()));
    let output = match result {
        Ok(value) => value,
        Err(error) => json!({"ok": false, "error": error}).to_string(),
    };
    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_extractHorizonRidge(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    luma: JByteArray<'_>,
    blue_chroma: JByteArray<'_>,
    width: jni::sys::jint,
    height: jni::sys::jint,
    pitch_deg: jni::sys::jdouble,
    roll_deg: jni::sys::jdouble,
    relative_azimuth_deg: jni::sys::jdouble,
    hfov_deg: jni::sys::jdouble,
    vfov_deg: jni::sys::jdouble,
) -> jni::sys::jstring {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<String, String> {
        if luma.is_null() {
            return Err("luma buffer is null".to_string());
        }
        let width = usize::try_from(width).map_err(|_| "invalid ridge width".to_string())?;
        let height = usize::try_from(height).map_err(|_| "invalid ridge height".to_string())?;
        let expected = width
            .checked_mul(height)
            .ok_or_else(|| "ridge dimensions overflow".to_string())?;
        let luma_len = usize::try_from(
            env.get_array_length(&luma)
                .map_err(|error| error.to_string())?,
        )
        .map_err(|_| "invalid luma buffer".to_string())?;
        if luma_len < expected {
            return Err("truncated luma buffer".to_string());
        }
        let mut luma_raw = vec![0_i8; expected];
        env.get_byte_array_region(&luma, 0, &mut luma_raw)
            .map_err(|error| error.to_string())?;
        let luma_u8: Vec<u8> = luma_raw.into_iter().map(|b| b as u8).collect();

        let blue_u8 = if blue_chroma.is_null() {
            None
        } else {
            let cb_len = usize::try_from(
                env.get_array_length(&blue_chroma)
                    .map_err(|error| error.to_string())?,
            )
            .map_err(|_| "invalid blue chroma buffer".to_string())?;
            if cb_len < expected {
                return Err("truncated blue chroma buffer".to_string());
            }
            let mut cb_raw = vec![0_i8; expected];
            env.get_byte_array_region(&blue_chroma, 0, &mut cb_raw)
                .map_err(|error| error.to_string())?;
            Some(cb_raw.into_iter().map(|b| b as u8).collect::<Vec<u8>>())
        };

        let extracted = horizon::extract_horizon_ridge(
            &luma_u8,
            blue_u8.as_deref(),
            horizon::RidgeExtractionInput {
                width,
                height,
                pitch_deg,
                roll_deg,
                relative_azimuth_deg,
                hfov_deg,
                vfov_deg,
            },
        )?;
        Ok(json!({"ok": true, "value": extracted}).to_string())
    }))
    .unwrap_or_else(|_| Err("horizon ridge extraction panicked".to_string()));
    let output = match result {
        Ok(value) => value,
        Err(error) => json!({"ok": false, "error": error}).to_string(),
    };
    match env.new_string(output) {
        Ok(value) => value.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_domain_ObservatoryDomainNative_frameToFloatPixels(
    mut env: JNIEnv<'_>,
    _class: JClass<'_>,
    data: JByteArray<'_>,
    pixel_count: jni::sys::jint,
    bytes_per_pixel: jni::sys::jint,
    mono8: jni::sys::jboolean,
) -> jni::sys::jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let pixel_count =
            usize::try_from(pixel_count).map_err(|_| "invalid pixel count".to_string())?;
        let bytes_per_pixel =
            usize::try_from(bytes_per_pixel).map_err(|_| "invalid bytes per pixel".to_string())?;
        if bytes_per_pixel == 0 {
            return Err("invalid bytes per pixel".to_string());
        }
        let required = pixel_count
            .checked_mul(bytes_per_pixel)
            .ok_or_else(|| "pixel buffer size overflow".to_string())?;
        let actual = usize::try_from(
            env.get_array_length(&data)
                .map_err(|error| error.to_string())?,
        )
        .map_err(|_| "invalid pixel buffer".to_string())?;
        if actual < required {
            return Err("unsupported pixel format or truncated pixel buffer".to_string());
        }
        let mut output = vec![0.0_f32; pixel_count];
        let mut source = Vec::<i8>::new();
        const PIXELS_PER_CHUNK: usize = 16_384;
        for chunk_start in (0..pixel_count).step_by(PIXELS_PER_CHUNK) {
            let chunk_pixels = (pixel_count - chunk_start).min(PIXELS_PER_CHUNK);
            let chunk_bytes = chunk_pixels
                .checked_mul(bytes_per_pixel)
                .ok_or_else(|| "pixel chunk overflow".to_string())?;
            source.resize(chunk_bytes, 0);
            env.get_byte_array_region(
                &data,
                (chunk_start * bytes_per_pixel) as jni::sys::jsize,
                &mut source,
            )
            .map_err(|error| error.to_string())?;
            for local_index in 0..chunk_pixels {
                let offset = local_index * bytes_per_pixel;
                output[chunk_start + local_index] = if bytes_per_pixel == 1 || mono8 != 0 {
                    f32::from(source[offset] as u8)
                } else {
                    f32::from(
                        u16::from(source[offset] as u8)
                            | (u16::from(source[offset + 1] as u8) << 8),
                    )
                };
            }
        }
        Ok(output)
    }))
    .unwrap_or_else(|_| Err("pixel conversion panicked".to_string()));
    let values = match result {
        Ok(values) => values,
        Err(error) => {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error);
            return std::ptr::null_mut();
        }
    };
    let Ok(array) = env.new_float_array(values.len() as jni::sys::jsize) else {
        return std::ptr::null_mut();
    };
    if env.set_float_array_region(&array, 0, &values).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

pub(crate) fn bytes(input: &Value) -> Result<Vec<u8>, String> {
    input
        .as_array()
        .ok_or_else(|| "expected byte array".to_string())?
        .iter()
        .map(|value| {
            value
                .as_u64()
                .and_then(|value| u8::try_from(value).ok())
                .ok_or_else(|| "invalid byte value".to_string())
        })
        .collect()
}

pub(crate) fn json_bytes(value: &[u8]) -> Value {
    Value::Array(value.iter().copied().map(Value::from).collect())
}
