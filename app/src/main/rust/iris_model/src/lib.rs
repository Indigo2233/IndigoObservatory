use jni::JNIEnv;
use jni::objects::{JByteArray, JClass};
use mocari::json::Model3;
use mocari::moc3::{
    Moc3ArtMeshKeyforms, Moc3ArtMeshes, Moc3CanvasInfo, Moc3Deformers, Moc3DrawOrderGroups,
    Moc3Glues, Moc3Ids, Moc3KeyformBindings, Moc3OffscreenInfo, Moc3Parts,
};
use mocari::runtime::ModelRuntime;
use std::panic::{AssertUnwindSafe, catch_unwind};

const FRAME_COUNT: usize = 42;
const RECT_SIZE: usize = 4;
const MIN_MODEL_BYTES: usize = 64;
const MAX_MODEL_BYTES: usize = 65_536;
const MODEL_JSON: &str = include_str!("../../../assets/iris/iris.model3.json");

pub fn frame_rects(moc3: &[u8]) -> Result<Vec<f32>, String> {
    if !(MIN_MODEL_BYTES..=MAX_MODEL_BYTES).contains(&moc3.len()) {
        return Err("invalid Iris model size".to_string());
    }
    let model = Model3::from_json_str(MODEL_JSON).map_err(|error| error.to_string())?;
    let art_meshes = Moc3ArtMeshes::parse(moc3).map_err(|error| error.to_string())?;
    let art_mesh_keyforms = Moc3ArtMeshKeyforms::parse(moc3).map_err(|error| error.to_string())?;
    let deformers = Moc3Deformers::parse(moc3).map_err(|error| error.to_string())?;
    let bindings = Moc3KeyformBindings::parse(moc3).map_err(|error| error.to_string())?;
    let ids = Moc3Ids::parse(moc3).map_err(|error| error.to_string())?;
    if ids.parameters() != ["ParamIrisFrame"] {
        return Err("Iris model parameter mismatch".to_string());
    }
    let offscreen = Moc3OffscreenInfo::parse(moc3).map_err(|error| error.to_string())?;
    let glues = Moc3Glues::parse(moc3).map_err(|error| error.to_string())?;
    let parts = Moc3Parts::parse(moc3).map_err(|error| error.to_string())?;
    let canvas = Moc3CanvasInfo::parse(moc3).map_err(|error| error.to_string())?;
    let draw_order_groups = Moc3DrawOrderGroups::parse(moc3).map_err(|error| error.to_string())?;
    let mut runtime = ModelRuntime::new(
        model,
        canvas,
        art_meshes,
        art_mesh_keyforms,
        deformers,
        bindings,
        ids,
        offscreen,
        glues,
        parts,
        draw_order_groups,
        None,
    )
    .ok_or_else(|| "cannot initialize Iris model".to_string())?;
    if runtime.parameter_values().len() != 1 || runtime.meshes().len() != FRAME_COUNT {
        return Err("Iris model structure mismatch".to_string());
    }
    let frame_parameter = runtime
        .parameter_index("ParamIrisFrame")
        .ok_or_else(|| "Iris frame parameter missing".to_string())?;

    let mut rects = Vec::with_capacity(FRAME_COUNT * RECT_SIZE);
    for frame in 0..FRAME_COUNT {
        if !runtime.set_parameter_by_index(frame_parameter, frame as f32) {
            return Err(format!("cannot set Iris frame {frame}"));
        }
        runtime
            .update_meshes()
            .ok_or_else(|| format!("cannot update Iris frame {frame}"))?;
        let mut visible = runtime.meshes().iter().filter(|mesh| mesh.opacity() != 0.0);
        let mesh = visible
            .next()
            .ok_or_else(|| format!("Iris frame {frame} has no visible mesh"))?;
        if mesh.opacity() != 1.0 || visible.next().is_some() {
            return Err(format!("Iris frame {frame} has ambiguous visibility"));
        }
        if mesh.texture_index() != 0 || mesh.vertices().len() != 4 || mesh.indices().len() != 6 {
            return Err(format!("Iris frame {frame} mesh mismatch"));
        }
        let vertices = mesh.vertices();
        let xy = [
            vertices[0].position(),
            vertices[1].position(),
            vertices[2].position(),
            vertices[3].position(),
        ];
        let uv = [
            vertices[0].uv(),
            vertices[1].uv(),
            vertices[2].uv(),
            vertices[3].uv(),
        ];
        if xy[0][0] != xy[2][0]
            || xy[1][0] != xy[3][0]
            || xy[0][1] != xy[1][1]
            || xy[2][1] != xy[3][1]
            || !(xy[0][0] < xy[1][0] && xy[0][1] > xy[2][1])
            || uv[0][0] != uv[2][0]
            || uv[1][0] != uv[3][0]
            || uv[0][1] != uv[1][1]
            || uv[2][1] != uv[3][1]
        {
            return Err(format!(
                "Iris frame {frame} is not an axis-aligned rectangle"
            ));
        }
        // Mocari exposes the MOC3 texture origin at the top. PurismCore stored the
        // original bottom-origin value and flipped it once. Reconstruct that
        // operation order so every f32 bit remains identical, including the final ULP.
        let top = 1.0 - (1.0 - uv[0][1]);
        let bottom = 1.0 - (1.0 - uv[3][1]);
        let rect = [uv[0][0], top, uv[3][0], bottom];
        if rect[0] < 0.0
            || rect[1] < 0.0
            || rect[2] > 1.0
            || rect[3] > 1.0
            || rect[0] >= rect[2]
            || rect[1] >= rect[3]
        {
            return Err(format!(
                "Iris frame {frame} rectangle {rect:?} is outside the atlas"
            ));
        }
        rects.extend_from_slice(&rect);
    }
    Ok(rects)
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_assistant_IrisModelFrames_nativeEvaluate(
    env: JNIEnv<'_>,
    _class: JClass<'_>,
    bytes: JByteArray<'_>,
) -> jni::sys::jfloatArray {
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<Vec<f32>, String> {
        let length = env
            .get_array_length(&bytes)
            .map_err(|error| error.to_string())?;
        if !(MIN_MODEL_BYTES as i32..=MAX_MODEL_BYTES as i32).contains(&length) {
            return Err("invalid Iris model size".to_string());
        }
        let source = env
            .convert_byte_array(&bytes)
            .map_err(|error| error.to_string())?;
        frame_rects(&source)
    }));
    let values = match result {
        Ok(Ok(values)) => values,
        Ok(Err(_)) | Err(_) => return std::ptr::null_mut(),
    };
    let Ok(array) = env.new_float_array(values.len() as jni::sys::jsize) else {
        return std::ptr::null_mut();
    };
    if env.set_float_array_region(&array, 0, &values).is_err() {
        return std::ptr::null_mut();
    }
    array.into_raw()
}

#[cfg(test)]
mod tests {
    use super::frame_rects;

    const MODEL: &[u8] = include_bytes!("../../../assets/iris/iris.moc3");
    const GOLDEN: &[u8] = include_bytes!("../tests/iris-frames.bin");

    #[test]
    fn rust_runtime_matches_the_retired_purism_core_bit_for_bit() {
        let actual = frame_rects(MODEL).expect("evaluate Iris model");
        let expected = GOLDEN
            .chunks_exact(4)
            .map(|bytes| f32::from_le_bytes(bytes.try_into().expect("four float bytes")))
            .collect::<Vec<_>>();
        assert_eq!(actual.len(), 42 * 4);
        assert_eq!(actual.len(), expected.len());
        for (index, (actual, expected)) in actual.iter().zip(expected).enumerate() {
            assert_eq!(
                actual.to_bits(),
                expected.to_bits(),
                "Iris UV mismatch at component {index}"
            );
        }
    }

    #[test]
    fn rejects_empty_and_oversized_models() {
        assert!(frame_rects(&[]).is_err());
        assert!(frame_rects(&vec![0; 65_537]).is_err());
    }
}
