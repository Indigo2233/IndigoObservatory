use jni::objects::{
    JClass, JDoubleArray, JFloatArray, JIntArray, JLongArray, JObject, JShortArray, ReleaseMode,
};
use jni::sys::{jboolean, jint, jlong, jshort};
use jni::JNIEnv;

mod point_selection;
mod focus;
pub(crate) mod quality;
mod registration;

use point_selection::{AlignmentPoint, SelectionSession};
use registration::{luminance_into, Alignment, RegistrationOptions, RegistrationSession, Roi};

const INVALID: jint = -1;
const COVERAGE_LIMIT: jint = -2;
const CANCELLED: jint = -3;

struct OffsetTable {
    step: usize,
    columns: usize,
    rows: usize,
    column_index: Vec<usize>,
    column_next: Vec<usize>,
    column_fraction: Vec<f64>,
    row_base: Vec<usize>,
    row_next_base: Vec<usize>,
    row_fraction: Vec<f64>,
}

impl OffsetTable {
    fn new(width: usize, height: usize, step: usize) -> Option<Self> {
        if width == 0 || height == 0 || step == 0 {
            return None;
        }
        let columns = width.checked_add(step - 1)? / step + 1;
        let rows = height.checked_add(step - 1)? / step + 1;
        let mut table = Self {
            step,
            columns,
            rows,
            column_index: Vec::new(),
            column_next: Vec::new(),
            column_fraction: Vec::new(),
            row_base: Vec::new(),
            row_next_base: Vec::new(),
            row_fraction: Vec::new(),
        };
        table.column_index.try_reserve_exact(width).ok()?;
        table.column_next.try_reserve_exact(width).ok()?;
        table.column_fraction.try_reserve_exact(width).ok()?;
        table.row_base.try_reserve_exact(height).ok()?;
        table.row_next_base.try_reserve_exact(height).ok()?;
        table.row_fraction.try_reserve_exact(height).ok()?;

        for x in 0..width {
            let grid = x as f64 / step as f64;
            let index = grid as usize;
            table.column_index.push(index);
            table.column_next.push((index + 1).min(columns - 1));
            table.column_fraction.push(grid - index as f64);
        }
        for y in 0..height {
            let grid = y as f64 / step as f64;
            let index = grid as usize;
            table.row_base.push(index * columns);
            table
                .row_next_base
                .push((index + 1).min(rows - 1) * columns);
            table.row_fraction.push(grid - index as f64);
        }
        Some(table)
    }

    fn mesh_size(&self) -> Option<usize> {
        self.columns.checked_mul(self.rows)
    }
}

struct Accumulator {
    width: usize,
    height: usize,
    channels: usize,
    sums: Vec<f64>,
    coverage: Vec<u16>,
    weights: Option<Vec<f64>>,
    table: Option<OffsetTable>,
}

impl Accumulator {
    fn new(width: usize, height: usize, channels: usize) -> Option<Self> {
        Self::new_with_weights(width, height, channels, false)
    }

    fn new_weighted(width: usize, height: usize, channels: usize) -> Option<Self> {
        Self::new_with_weights(width, height, channels, true)
    }

    fn new_with_weights(
        width: usize,
        height: usize,
        channels: usize,
        weighted: bool,
    ) -> Option<Self> {
        if width == 0 || height == 0 || (channels != 1 && channels != 3) {
            return None;
        }
        let pixels = width.checked_mul(height)?;
        let samples = pixels.checked_mul(channels)?;
        if pixels > jint::MAX as usize || samples > jint::MAX as usize {
            return None;
        }
        let mut sums = Vec::new();
        let mut coverage = Vec::new();
        sums.try_reserve_exact(samples).ok()?;
        coverage.try_reserve_exact(pixels).ok()?;
        sums.resize(samples, 0.0);
        coverage.resize(pixels, 0);
        let weights = if weighted {
            let mut weights = Vec::new();
            weights.try_reserve_exact(pixels).ok()?;
            weights.resize(pixels, 0.0);
            Some(weights)
        } else {
            None
        };
        Some(Self {
            width,
            height,
            channels,
            sums,
            coverage,
            weights,
            table: None,
        })
    }

    fn prepare_table(&mut self, step: usize) -> bool {
        let rebuild = self
            .table
            .as_ref()
            .map(|table| table.step != step)
            .unwrap_or(true);
        if rebuild {
            self.table = OffsetTable::new(self.width, self.height, step);
        }
        self.table.is_some()
    }

    fn accumulate(
        &mut self,
        frame: &[f32],
        dx_mesh: &[f32],
        dy_mesh: &[f32],
        step: usize,
        cancelled: impl FnMut() -> bool,
    ) -> jint {
        self.accumulate_internal(frame, dx_mesh, dy_mesh, None, step, cancelled)
    }

    fn accumulate_weighted(
        &mut self,
        frame: &[f32],
        dx_mesh: &[f32],
        dy_mesh: &[f32],
        weight_mesh: &[f32],
        step: usize,
        cancelled: impl FnMut() -> bool,
    ) -> jint {
        if self.weights.is_none() {
            return INVALID;
        }
        self.accumulate_internal(frame, dx_mesh, dy_mesh, Some(weight_mesh), step, cancelled)
    }

    fn accumulate_internal(
        &mut self,
        frame: &[f32],
        dx_mesh: &[f32],
        dy_mesh: &[f32],
        weight_mesh: Option<&[f32]>,
        step: usize,
        mut cancelled: impl FnMut() -> bool,
    ) -> jint {
        let Some(samples) = self
            .width
            .checked_mul(self.height)
            .and_then(|pixels| pixels.checked_mul(self.channels))
        else {
            return INVALID;
        };
        if frame.len() < samples {
            return INVALID;
        }
        let width = self.width;
        let height = self.height;
        let channels = self.channels;
        if !self.prepare_table(step) {
            return INVALID;
        }
        let Some(table) = self.table.as_ref() else {
            return INVALID;
        };
        let Some(mesh_size) = table.mesh_size() else {
            return INVALID;
        };
        if dx_mesh.len() < mesh_size
            || dy_mesh.len() < mesh_size
            || weight_mesh
                .map(|weights| weights.len() < mesh_size)
                .unwrap_or(false)
        {
            return INVALID;
        }

        for y in 0..height {
            if y % 32 == 0 && cancelled() {
                return CANCELLED;
            }
            let row_top = table.row_base[y];
            let row_bottom = table.row_next_base[y];
            let mesh_y = table.row_fraction[y];
            let not_mesh_y = 1.0 - mesh_y;
            for x in 0..width {
                let column = table.column_index[x];
                let next_column = table.column_next[x];
                let mesh_x = table.column_fraction[x];
                let not_mesh_x = 1.0 - mesh_x;
                let dx_top = dx_mesh[row_top + column] as f64 * not_mesh_x
                    + dx_mesh[row_top + next_column] as f64 * mesh_x;
                let dx_bottom = dx_mesh[row_bottom + column] as f64 * not_mesh_x
                    + dx_mesh[row_bottom + next_column] as f64 * mesh_x;
                let dy_top = dy_mesh[row_top + column] as f64 * not_mesh_x
                    + dy_mesh[row_top + next_column] as f64 * mesh_x;
                let dy_bottom = dy_mesh[row_bottom + column] as f64 * not_mesh_x
                    + dy_mesh[row_bottom + next_column] as f64 * mesh_x;
                let sx = x as f64 + dx_top * not_mesh_y + dx_bottom * mesh_y;
                let sy = y as f64 + dy_top * not_mesh_y + dy_bottom * mesh_y;
                if sx < 0.0 || sy < 0.0 || sx > width as f64 - 1.0 || sy > height as f64 - 1.0 {
                    continue;
                }
                let ix = sx as usize;
                let iy = sy as usize;
                let nx = (ix + 1).min(width - 1);
                let ny = (iy + 1).min(height - 1);
                let fx = sx - ix as f64;
                let fy = sy - iy as f64;
                let a = (iy * width + ix) * channels;
                let b = (iy * width + nx) * channels;
                let c = (ny * width + ix) * channels;
                let d = (ny * width + nx) * channels;
                let p = y * width + x;
                let one_minus_fx = 1.0 - fx;
                let one_minus_fy = 1.0 - fy;

                let mut values = [0.0_f64; 3];
                let mut finite = true;
                for (channel, value) in values.iter_mut().enumerate().take(channels) {
                    *value = (frame[a + channel] as f64 * one_minus_fx
                        + frame[b + channel] as f64 * fx)
                        * one_minus_fy
                        + (frame[c + channel] as f64 * one_minus_fx
                            + frame[d + channel] as f64 * fx)
                            * fy;
                    if !value.is_finite() {
                        finite = false;
                        break;
                    }
                }
                if !finite {
                    continue;
                }
                let contribution_weight = if let Some(weight_mesh) = weight_mesh {
                    let weight_top = weight_mesh[row_top + column] as f64 * not_mesh_x
                        + weight_mesh[row_top + next_column] as f64 * mesh_x;
                    let weight_bottom = weight_mesh[row_bottom + column] as f64 * not_mesh_x
                        + weight_mesh[row_bottom + next_column] as f64 * mesh_x;
                    weight_top * not_mesh_y + weight_bottom * mesh_y
                } else {
                    1.0
                };
                if !contribution_weight.is_finite() || contribution_weight <= 0.0 {
                    continue;
                }
                let weight = self.coverage[p];
                if weight == u16::MAX {
                    return COVERAGE_LIMIT;
                }
                for (channel, value) in values.iter().enumerate().take(channels) {
                    self.sums[p * channels + channel] += *value * contribution_weight;
                }
                if let Some(weights) = self.weights.as_mut() {
                    weights[p] += contribution_weight;
                }
                self.coverage[p] = weight + 1;
            }
        }
        0
    }

    fn finish(&self, output: &mut [f32], mut cancelled: impl FnMut() -> bool) -> jlong {
        let Some(samples) = self
            .width
            .checked_mul(self.height)
            .and_then(|pixels| pixels.checked_mul(self.channels))
        else {
            return INVALID as jlong;
        };
        if output.len() < samples {
            return INVALID as jlong;
        }
        for y in 0..self.height {
            if y % 32 == 0 && cancelled() {
                return CANCELLED as jlong;
            }
            for x in 0..self.width {
                let pixel = y * self.width + x;
                let count = self.coverage[pixel];
                let denominator = self
                    .weights
                    .as_ref()
                    .map(|weights| weights[pixel])
                    .unwrap_or(count as f64);
                for channel in 0..self.channels {
                    let index = pixel * self.channels + channel;
                    output[index] = if denominator > 0.0 {
                        (self.sums[index] / denominator) as f32
                    } else {
                        0.0
                    };
                }
            }
        }
        samples as jlong
    }
}

struct ReferenceAccumulator {
    width: usize,
    height: usize,
    channels: usize,
    sums: Vec<f64>,
    coverage: Vec<u16>,
    table: Option<OffsetTable>,
}

impl ReferenceAccumulator {
    fn new(width: usize, height: usize, channels: usize, base: &[f32]) -> Option<Self> {
        if width == 0 || height == 0 || (channels != 1 && channels != 3) {
            return None;
        }
        let pixels = width.checked_mul(height)?;
        let samples = pixels.checked_mul(channels)?;
        if pixels > jint::MAX as usize
            || samples > jint::MAX as usize
            || base.len() < samples
            || !base[..samples].iter().all(|value| value.is_finite())
        {
            return None;
        }
        let mut sums = Vec::new();
        let mut coverage = Vec::new();
        sums.try_reserve_exact(samples).ok()?;
        coverage.try_reserve_exact(pixels).ok()?;
        sums.extend(base[..samples].iter().map(|value| *value as f64));
        coverage.resize(pixels, 1);
        Some(Self {
            width,
            height,
            channels,
            sums,
            coverage,
            table: None,
        })
    }

    fn prepare_table(&mut self, step: usize) -> bool {
        let rebuild = self
            .table
            .as_ref()
            .map(|table| table.step != step)
            .unwrap_or(true);
        if rebuild {
            self.table = OffsetTable::new(self.width, self.height, step);
        }
        self.table.is_some()
    }

    fn accumulate(
        &mut self,
        frame: &[f32],
        dx_mesh: &[f32],
        dy_mesh: &[f32],
        step: usize,
        mut cancelled: impl FnMut() -> bool,
    ) -> jint {
        let Some(samples) = self
            .width
            .checked_mul(self.height)
            .and_then(|pixels| pixels.checked_mul(self.channels))
        else {
            return INVALID;
        };
        if frame.len() < samples || !self.prepare_table(step) {
            return INVALID;
        }
        let Some(table) = self.table.as_ref() else {
            return INVALID;
        };
        let Some(mesh_size) = table.mesh_size() else {
            return INVALID;
        };
        if dx_mesh.len() < mesh_size || dy_mesh.len() < mesh_size {
            return INVALID;
        }

        let width = self.width;
        let height = self.height;
        let channels = self.channels;
        for y in 0..height {
            if y % 32 == 0 && cancelled() {
                return CANCELLED;
            }
            let row_top = table.row_base[y];
            let row_bottom = table.row_next_base[y];
            let mesh_y = table.row_fraction[y];
            let not_mesh_y = 1.0 - mesh_y;
            for x in 0..width {
                let column = table.column_index[x];
                let next_column = table.column_next[x];
                let mesh_x = table.column_fraction[x];
                let not_mesh_x = 1.0 - mesh_x;
                let dx_top = dx_mesh[row_top + column] as f64 * not_mesh_x
                    + dx_mesh[row_top + next_column] as f64 * mesh_x;
                let dx_bottom = dx_mesh[row_bottom + column] as f64 * not_mesh_x
                    + dx_mesh[row_bottom + next_column] as f64 * mesh_x;
                let dy_top = dy_mesh[row_top + column] as f64 * not_mesh_x
                    + dy_mesh[row_top + next_column] as f64 * mesh_x;
                let dy_bottom = dy_mesh[row_bottom + column] as f64 * not_mesh_x
                    + dy_mesh[row_bottom + next_column] as f64 * mesh_x;
                let sx = x as f64 + dx_top * not_mesh_y + dx_bottom * mesh_y;
                let sy = y as f64 + dy_top * not_mesh_y + dy_bottom * mesh_y;
                if sx < 0.0 || sy < 0.0 || sx > width as f64 - 1.0 || sy > height as f64 - 1.0 {
                    continue;
                }
                let ix = sx as usize;
                let iy = sy as usize;
                let nx = (ix + 1).min(width - 1);
                let ny = (iy + 1).min(height - 1);
                let fx = sx - ix as f64;
                let fy = sy - iy as f64;
                let one_minus_fx = 1.0 - fx;
                let one_minus_fy = 1.0 - fy;
                let a = (iy * width + ix) * channels;
                let b = (iy * width + nx) * channels;
                let c = (ny * width + ix) * channels;
                let d = (ny * width + nx) * channels;
                if [a, b, c, d].iter().any(|offset| {
                    frame[*offset..*offset + channels]
                        .iter()
                        .any(|value| !value.is_finite())
                }) {
                    continue;
                }
                let pixel = y * width + x;
                let weight = self.coverage[pixel];
                if weight == u16::MAX {
                    return COVERAGE_LIMIT;
                }
                for channel in 0..channels {
                    self.sums[pixel * channels + channel] +=
                        (frame[a + channel] as f64 * one_minus_fx + frame[b + channel] as f64 * fx)
                            * one_minus_fy
                            + (frame[c + channel] as f64 * one_minus_fx
                                + frame[d + channel] as f64 * fx)
                                * fy;
                }
                self.coverage[pixel] = weight + 1;
            }
        }
        0
    }

    fn finish(&self, output: &mut [f32], mut cancelled: impl FnMut() -> bool) -> jlong {
        let Some(samples) = self
            .width
            .checked_mul(self.height)
            .and_then(|pixels| pixels.checked_mul(self.channels))
        else {
            return INVALID as jlong;
        };
        if output.len() < samples {
            return INVALID as jlong;
        }
        for y in 0..self.height {
            if y % 32 == 0 && cancelled() {
                return CANCELLED as jlong;
            }
            for x in 0..self.width {
                let pixel = y * self.width + x;
                let weight = self.coverage[pixel] as f64;
                for channel in 0..self.channels {
                    let index = pixel * self.channels + channel;
                    output[index] = if weight > 0.0 {
                        (self.sums[index] / weight) as f32
                    } else {
                        0.0
                    };
                }
            }
        }
        samples as jlong
    }
}

fn accumulator_from_handle(handle: jlong) -> Option<&'static mut Accumulator> {
    if handle == 0 {
        return None;
    }
    // Kotlin holds each handle from one science worker.
    unsafe { (handle as *mut Accumulator).as_mut() }
}

fn reference_accumulator_from_handle(handle: jlong) -> Option<&'static mut ReferenceAccumulator> {
    if handle == 0 {
        return None;
    }
    // Kotlin holds each handle from one science worker.
    unsafe { (handle as *mut ReferenceAccumulator).as_mut() }
}

fn selection_session_from_handle(handle: jlong) -> Option<&'static mut SelectionSession> {
    if handle == 0 {
        return None;
    }
    // Kotlin holds each handle from one science worker.
    unsafe { (handle as *mut SelectionSession).as_mut() }
}

fn registration_from_handle(handle: jlong) -> Option<&'static mut RegistrationSession> {
    if handle == 0 {
        return None;
    }
    // Kotlin holds each handle from one science worker.
    unsafe { (handle as *mut RegistrationSession).as_mut() }
}

fn cancellation_callback(
    env: &JNIEnv,
    cancelled: &JObject,
    method: jni::objects::JMethodID,
) -> impl FnMut() -> bool {
    let native_env = env.get_native_interface();
    let cancelled_raw = cancelled.as_raw();
    let method_raw = method.into_raw();
    let call = unsafe { (**native_env).CallBooleanMethodA };
    let exception_check = unsafe { (**native_env).ExceptionCheck };
    let exception_clear = unsafe { (**native_env).ExceptionClear };
    move || match call {
        Some(call) => unsafe {
            let result = call(native_env, cancelled_raw, method_raw, std::ptr::null());
            if exception_check
                .map(|check| check(native_env) != 0)
                .unwrap_or(true)
            {
                if let Some(clear) = exception_clear {
                    clear(native_env);
                }
                true
            } else {
                result != 0
            }
        },
        None => true,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_create(
    _env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    channels: jint,
) -> jlong {
    if width <= 0 || height <= 0 {
        return 0;
    }
    let Some(accumulator) = Accumulator::new(width as usize, height as usize, channels as usize)
    else {
        return 0;
    };
    Box::into_raw(Box::new(accumulator)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_createWeighted(
    _env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    channels: jint,
) -> jlong {
    if width <= 0 || height <= 0 {
        return 0;
    }
    let Some(accumulator) =
        Accumulator::new_weighted(width as usize, height as usize, channels as usize)
    else {
        return 0;
    };
    Box::into_raw(Box::new(accumulator)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_accumulate(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    step: jint,
    cancelled: JObject,
) -> jint {
    let Some(accumulator) = accumulator_from_handle(handle) else {
        return INVALID;
    };
    if step <= 0 {
        return INVALID;
    }
    let expected = match accumulator
        .width
        .checked_mul(accumulator.height)
        .and_then(|pixels| pixels.checked_mul(accumulator.channels))
    {
        Some(value) => value,
        None => return INVALID,
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    if frame.len() < expected {
        return INVALID;
    }
    let dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    accumulator.accumulate(&frame, &dx, &dy, step as usize, &mut cancel)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_accumulateWeighted(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    weight_array: JFloatArray,
    step: jint,
    cancelled: JObject,
) -> jint {
    let Some(accumulator) = accumulator_from_handle(handle) else {
        return INVALID;
    };
    if step <= 0 {
        return INVALID;
    }
    let expected = match accumulator
        .width
        .checked_mul(accumulator.height)
        .and_then(|pixels| pixels.checked_mul(accumulator.channels))
    {
        Some(value) => value,
        None => return INVALID,
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) if values.len() >= expected => values,
        _ => return INVALID,
    };
    let dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let weights = match unsafe { env.get_array_elements(&weight_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    accumulator.accumulate_weighted(&frame, &dx, &dy, &weights, step as usize, &mut cancel)
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_finish(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output_array: JFloatArray,
    coverage_array: JShortArray,
    cancelled: JObject,
) -> jlong {
    let Some(accumulator) = accumulator_from_handle(handle) else {
        return INVALID as jlong;
    };
    let samples = match accumulator
        .width
        .checked_mul(accumulator.height)
        .and_then(|pixels| pixels.checked_mul(accumulator.channels))
    {
        Some(value) => value,
        None => return INVALID as jlong,
    };
    let pixels = accumulator.width * accumulator.height;
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID as jlong,
    };
    let mut coverage =
        match unsafe { env.get_array_elements(&coverage_array, ReleaseMode::CopyBack) } {
            Ok(values) => values,
            Err(_) => return INVALID as jlong,
        };
    if output.len() < samples || coverage.len() < pixels {
        return INVALID as jlong;
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID as jlong,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID as jlong,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let status = accumulator.finish(&mut output, &mut cancel);
    if status < 0 {
        return status;
    }
    for (index, value) in accumulator.coverage.iter().enumerate() {
        coverage[index] = *value as jshort;
    }
    status
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryReferenceBridge_create(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    channels: jint,
    base_array: JFloatArray,
) -> jlong {
    if width <= 0 || height <= 0 {
        return 0;
    }
    let base = match unsafe { env.get_array_elements(&base_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return 0,
    };
    let Some(accumulator) =
        ReferenceAccumulator::new(width as usize, height as usize, channels as usize, &base)
    else {
        return 0;
    };
    Box::into_raw(Box::new(accumulator)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryReferenceBridge_accumulate(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    step: jint,
    cancelled: JObject,
) -> jint {
    let Some(accumulator) = reference_accumulator_from_handle(handle) else {
        return INVALID;
    };
    if step <= 0 {
        return INVALID;
    }
    let expected = match accumulator
        .width
        .checked_mul(accumulator.height)
        .and_then(|pixels| pixels.checked_mul(accumulator.channels))
    {
        Some(value) => value,
        None => return INVALID,
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) if values.len() >= expected => values,
        _ => return INVALID,
    };
    let dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    accumulator.accumulate(&frame, &dx, &dy, step as usize, &mut cancel)
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryReferenceBridge_finish(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output_array: JFloatArray,
    cancelled: JObject,
) -> jlong {
    let Some(accumulator) = reference_accumulator_from_handle(handle) else {
        return INVALID as jlong;
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID as jlong,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID as jlong,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID as jlong,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    accumulator.finish(&mut output, &mut cancel)
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryReferenceBridge_release(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut ReferenceAccumulator));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_create(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    keep: jint,
    points_array: JDoubleArray,
) -> jlong {
    if width <= 0 || height <= 0 || keep <= 0 {
        return 0;
    }
    let points = match unsafe { env.get_array_elements(&points_array, ReleaseMode::NoCopyBack) } {
        Ok(values) if values.len() % 3 == 0 && !values.is_empty() => values,
        _ => return 0,
    };
    let parsed = points
        .chunks_exact(3)
        .map(|values| AlignmentPoint {
            x: values[0],
            y: values[1],
            radius: values[2] as usize,
        })
        .collect();
    let Some(session) =
        SelectionSession::new(width as usize, height as usize, parsed, keep as usize)
    else {
        return 0;
    };
    Box::into_raw(Box::new(session)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_add(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    frame_index: jlong,
    quality_rank: jint,
    global_dx: f64,
    global_dy: f64,
    cancelled: JObject,
) -> jint {
    let Some(session) = selection_session_from_handle(handle) else {
        return INVALID;
    };
    if frame_index < 0 || !(0..=u16::MAX as jint).contains(&quality_rank) {
        return INVALID;
    }
    let expected = match session.width.checked_mul(session.height) {
        Some(value) => value,
        None => return INVALID,
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) if values.len() >= expected => values,
        _ => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    match session.measure_and_add(
        &frame,
        frame_index,
        quality_rank as u16,
        global_dx,
        global_dy,
        &mut cancel,
    ) {
        Ok(()) => 0,
        Err(message) if message == "cancelled" => CANCELLED,
        Err(_) => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_selectedFrameCount(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    let Some(session) = selection_session_from_handle(handle) else {
        return INVALID;
    };
    match jint::try_from(session.selected_frame_count()) {
        Ok(count) => count,
        Err(_) => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_writeSelectedFrames(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output_array: JLongArray,
) -> jint {
    let Some(session) = selection_session_from_handle(handle) else {
        return INVALID;
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        _ => return INVALID,
    };
    match session.copy_selected_frames(&mut output) {
        Some(count) => jint::try_from(count).unwrap_or(INVALID),
        None => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_pointsForFrame(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_index: jlong,
    output_array: JIntArray,
) -> jint {
    let Some(session) = selection_session_from_handle(handle) else {
        return INVALID;
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let count = session.selected_points(frame_index, &mut output);
    if count == usize::MAX {
        INVALID
    } else {
        count as jint
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryPointSelectorBridge_release(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut SelectionSession));
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryLuminanceBridge_fill(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    channels: jint,
    source_array: JFloatArray,
    output_array: JFloatArray,
    cancelled: JObject,
) -> jint {
    if width <= 0 || height <= 0 || !matches!(channels, 1 | 3) {
        return INVALID;
    }
    if matches!(
        env.is_same_object(&source_array, &output_array),
        Ok(true) | Err(_)
    ) {
        return INVALID;
    }
    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    match luminance_into(
        &source,
        width as usize,
        height as usize,
        channels as usize,
        &mut output,
        &mut cancel,
    ) {
        Ok(()) => 0,
        Err(message) if message == "cancelled" => CANCELLED,
        Err(_) => INVALID,
    }
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_create(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    input_channels: jint,
    reference_array: JFloatArray,
    reference_channels: jint,
    roi_left: jint,
    roi_top: jint,
    roi_width: jint,
    roi_height: jint,
    local_alignment: jboolean,
    alignment_patch_size: jint,
    max_alignment_points: jint,
    max_global_shift: jint,
    max_local_shift: jint,
    minimum_global_correlation: f64,
    minimum_local_correlation: f64,
    maximum_edge_residual: f64,
    cancelled: JObject,
) -> jlong {
    if width <= 0
        || height <= 0
        || max_alignment_points <= 0
        || max_global_shift <= 0
        || max_local_shift <= 0
    {
        return 0;
    }
    let reference =
        match unsafe { env.get_array_elements(&reference_array, ReleaseMode::NoCopyBack) } {
            Ok(values) => values,
            Err(_) => return 0,
        };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return 0,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return 0,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let options = RegistrationOptions {
        local_alignment: local_alignment != 0,
        alignment_patch_size,
        max_alignment_points: max_alignment_points as usize,
        max_global_shift,
        max_local_shift,
        minimum_global_correlation,
        minimum_local_correlation,
        maximum_edge_residual,
    };
    let roi = Roi {
        left: roi_left,
        top: roi_top,
        width: roi_width,
        height: roi_height,
    };
    let session = match RegistrationSession::new(
        width,
        height,
        input_channels,
        &reference,
        reference_channels,
        roi,
        options,
        &mut cancel,
    ) {
        Ok(session) => session,
        Err(message) if message == "cancelled" => {
            let _ = env.throw_new(
                "java/util/concurrent/CancellationException",
                "Planetary registration discarded",
            );
            return 0;
        }
        Err(_) => return 0,
    };
    Box::into_raw(Box::new(session)) as jlong
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_pointCount(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) -> jint {
    registration_from_handle(handle)
        .and_then(|session| jint::try_from(session.points.len()).ok())
        .unwrap_or(INVALID)
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_copyPoints(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    output_array: JDoubleArray,
) -> jint {
    let Some(session) = registration_from_handle(handle) else {
        return INVALID;
    };
    let Some(length) = session.points.len().checked_mul(3) else {
        return INVALID;
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) if values.len() >= length => values,
        _ => return INVALID,
    };
    for (index, point) in session.points.iter().enumerate() {
        output[index * 3] = point.x;
        output[index * 3 + 1] = point.y;
        output[index * 3 + 2] = f64::from(point.radius);
    }
    match jint::try_from(session.points.len()) {
        Ok(count) => count,
        Err(_) => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_prepareLuminance(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    source_array: JFloatArray,
    output_array: JFloatArray,
    cancelled: JObject,
) -> jint {
    let Some(session) = registration_from_handle(handle) else {
        return INVALID;
    };
    if matches!(
        env.is_same_object(&source_array, &output_array),
        Ok(true) | Err(_)
    ) {
        return INVALID;
    }
    let source = match unsafe { env.get_array_elements(&source_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut output = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    match session.prepare_luminance(&source, &mut output, &mut cancel) {
        Ok(()) => 0,
        Err(message) if message == "cancelled" => CANCELLED,
        Err(_) => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_alignGlobal(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    result_array: JDoubleArray,
    meta_array: JIntArray,
    cancelled: JObject,
) -> jint {
    registration_align(
        &mut env,
        handle,
        frame_array,
        None,
        result_array,
        meta_array,
        cancelled,
        false,
    )
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_align(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    hints_array: JDoubleArray,
    result_array: JDoubleArray,
    meta_array: JIntArray,
    cancelled: JObject,
) -> jint {
    let hints = match unsafe { env.get_array_elements(&hints_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    registration_align(
        &mut env,
        handle,
        frame_array,
        Some(&hints),
        result_array,
        meta_array,
        cancelled,
        true,
    )
}

#[allow(clippy::too_many_arguments)]
fn registration_align(
    env: &mut JNIEnv,
    handle: jlong,
    frame_array: JFloatArray,
    hints: Option<&[f64]>,
    result_array: JDoubleArray,
    meta_array: JIntArray,
    cancelled: JObject,
    local: bool,
) -> jint {
    let Some(session) = registration_from_handle(handle) else {
        return INVALID;
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut result = match unsafe { env.get_array_elements(&result_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut meta = match unsafe { env.get_array_elements(&meta_array, ReleaseMode::CopyBack) } {
        Ok(values) if values.len() >= 3 => values,
        _ => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(env, &cancelled, method);
    let alignment = if local {
        session.align(&frame, hints, &mut cancel)
    } else {
        session.align_global(&frame, &mut cancel)
    };
    match alignment {
        Ok(alignment) => write_alignment(&alignment, &mut result, &mut meta),
        Err(message) if message == "cancelled" => CANCELLED,
        Err(_) => INVALID,
    }
}

fn write_alignment(alignment: &Alignment, result: &mut [f64], meta: &mut [i32]) -> jint {
    let Some(local_length) = alignment.local.len().checked_mul(4) else {
        return INVALID;
    };
    if result.len() < 3 + local_length || meta.len() < 3 {
        return INVALID;
    }
    result[0] = alignment.global.dx;
    result[1] = alignment.global.dy;
    result[2] = alignment.global.correlation;
    for (index, local) in alignment.local.iter().enumerate() {
        let offset = 3 + index * 4;
        result[offset] = local.point as f64;
        result[offset + 1] = local.shift.dx;
        result[offset + 2] = local.shift.dy;
        result[offset + 3] = local.shift.correlation;
    }
    meta[0] = match jint::try_from(alignment.local.len()) {
        Ok(value) => value,
        Err(_) => return INVALID,
    };
    meta[1] = alignment.mode as i32;
    meta[2] = alignment.rejection as i32;
    0
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_edgeResidual(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    frame_array: JFloatArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    step: jint,
    result_array: JDoubleArray,
    cancelled: JObject,
) -> jint {
    let Some(session) = registration_from_handle(handle) else {
        return INVALID;
    };
    let frame = match unsafe { env.get_array_elements(&frame_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut result = match unsafe { env.get_array_elements(&result_array, ReleaseMode::CopyBack) } {
        Ok(values) if !values.is_empty() => values,
        _ => return INVALID,
    };
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    match session.edge_residual(&frame, &dx, &dy, step, &mut cancel) {
        Ok(value) => {
            result[0] = value;
            0
        }
        Err(message) if message == "cancelled" => CANCELLED,
        Err(_) => INVALID,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryRegistrationBridge_release(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut RegistrationSession));
        }
    }
}

// Read a normalized output grid without materializing the full-resolution result.
#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_readGrid(
    mut env: JNIEnv,
    _class: JClass,
    handle: jlong,
    first_row: jint,
    rows: jint,
    step: jint,
    output_array: JFloatArray,
    coverage_array: JShortArray,
) -> jint {
    let Some(acc) = accumulator_from_handle(handle) else {
        return INVALID;
    };
    if first_row < 0 || rows <= 0 || step <= 0 {
        return INVALID;
    }
    let (start, rows, step) = (first_row as usize, rows as usize, step as usize);
    if start >= acc.height || rows > (acc.height - start).div_ceil(step) {
        return INVALID;
    }
    let cols = acc.width.div_ceil(step);
    let n = rows * cols;
    let mut out = match unsafe { env.get_array_elements(&output_array, ReleaseMode::CopyBack) } {
        Ok(v) => v,
        Err(_) => return INVALID,
    };
    let mut counts = match unsafe { env.get_array_elements(&coverage_array, ReleaseMode::CopyBack) }
    {
        Ok(v) => v,
        Err(_) => return INVALID,
    };
    if counts.len() < n || out.len() < n * acc.channels {
        return INVALID;
    }
    for y in 0..rows {
        for x in 0..cols {
            let src = (start + y * step) * acc.width + x * step;
            let dst = y * cols + x;
            let weight = acc.coverage[src];
            counts[dst] = weight as jshort;
            let denominator = acc
                .weights
                .as_ref()
                .map(|weights| weights[src])
                .unwrap_or(weight as f64);
            for c in 0..acc.channels {
                out[dst * acc.channels + c] = if denominator <= 0.0 {
                    0.0
                } else {
                    (acc.sums[src * acc.channels + c] / denominator) as f32
                };
            }
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryWarpBuilderBridge_build(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    step: jint,
    global_dx: f64,
    global_dy: f64,
    points_array: JDoubleArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    cancelled: JObject,
) -> jint {
    if width <= 0 || height <= 0 || step <= 0 || !global_dx.is_finite() || !global_dy.is_finite() {
        return INVALID;
    }
    let Some(table) = OffsetTable::new(width as usize, height as usize, step as usize) else {
        return INVALID;
    };
    let Some(mesh_size) = table.mesh_size() else {
        return INVALID;
    };
    let points = match unsafe { env.get_array_elements(&points_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    if points.len() % 6 != 0 || dx.len() < mesh_size || dy.len() < mesh_size {
        return INVALID;
    }
    for value in points.iter() {
        if !value.is_finite() {
            return INVALID;
        }
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let point_count = points.len() / 6;

    for y in 0..table.rows {
        if y % 16 == 0 && cancel() {
            return CANCELLED;
        }
        let node_y = (y * table.step) as f64;
        for x in 0..table.columns {
            let node_x = (x * table.step) as f64;
            let mut sx = 0.0;
            let mut sy = 0.0;
            let mut weight = 0.0;
            for point in 0..point_count {
                let offset = point * 6;
                let distance = ((node_x - points[offset]).powi(2)
                    + (node_y - points[offset + 1]).powi(2))
                .sqrt()
                    / points[offset + 5];
                if distance < 1.0 {
                    let point_weight = (1.0 - distance * distance).powi(3) * points[offset + 4];
                    sx += points[offset + 2] * point_weight;
                    sy += points[offset + 3] * point_weight;
                    weight += point_weight;
                }
            }
            let index = y * table.columns + x;
            dx[index] = (global_dx + sx / (weight + 0.002)) as f32;
            dy[index] = (global_dy + sy / (weight + 0.002)) as f32;
        }
    }

    for y in 0..table.rows - 1 {
        if y % 16 == 0 && cancel() {
            return CANCELLED;
        }
        for x in 0..table.columns - 1 {
            let index = y * table.columns + x;
            let ax = 1.0 + (dx[index + 1] - dx[index]) as f64 / table.step as f64;
            let ay = (dy[index + 1] - dy[index]) as f64 / table.step as f64;
            let bx = (dx[index + table.columns] - dx[index]) as f64 / table.step as f64;
            let by = 1.0 + (dy[index + table.columns] - dy[index]) as f64 / table.step as f64;
            if ax * by - ay * bx < 0.35 {
                return 1;
            }
        }
    }
    0
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryWarpBuilderBridge_buildWeighted(
    mut env: JNIEnv,
    _class: JClass,
    width: jint,
    height: jint,
    step: jint,
    global_dx: f64,
    global_dy: f64,
    global_frame: jboolean,
    points_array: JDoubleArray,
    dx_array: JFloatArray,
    dy_array: JFloatArray,
    weight_array: JFloatArray,
    cancelled: JObject,
) -> jint {
    if width <= 0 || height <= 0 || step <= 0 || !global_dx.is_finite() || !global_dy.is_finite() {
        return INVALID;
    }
    let Some(table) = OffsetTable::new(width as usize, height as usize, step as usize) else {
        return INVALID;
    };
    let Some(mesh_size) = table.mesh_size() else {
        return INVALID;
    };
    let points = match unsafe { env.get_array_elements(&points_array, ReleaseMode::NoCopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut dx = match unsafe { env.get_array_elements(&dx_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut dy = match unsafe { env.get_array_elements(&dy_array, ReleaseMode::CopyBack) } {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    let mut weights = match unsafe { env.get_array_elements(&weight_array, ReleaseMode::CopyBack) }
    {
        Ok(values) => values,
        Err(_) => return INVALID,
    };
    if points.len() % 7 != 0
        || dx.len() < mesh_size
        || dy.len() < mesh_size
        || weights.len() < mesh_size
    {
        return INVALID;
    }
    if points.iter().any(|value| !value.is_finite()) {
        return INVALID;
    }
    let cancel_class = match env.get_object_class(&cancelled) {
        Ok(class) => class,
        Err(_) => return INVALID,
    };
    let method = match env.get_method_id(&cancel_class, "isCancelled", "()Z") {
        Ok(method) => method,
        Err(_) => return INVALID,
    };
    let mut cancel = cancellation_callback(&env, &cancelled, method);
    let point_count = points.len() / 7;
    let global = global_frame != 0;

    for y in 0..table.rows {
        if y % 16 == 0 && cancel() {
            return CANCELLED;
        }
        let node_y = (y * table.step) as f64;
        for x in 0..table.columns {
            let node_x = (x * table.step) as f64;
            let mut total_weight = 0.0;
            let mut local_weight = 0.0;
            let mut sx = 0.0;
            let mut sy = 0.0;
            for point in 0..point_count {
                let offset = point * 7;
                let distance = ((node_x - points[offset]).powi(2)
                    + (node_y - points[offset + 1]).powi(2))
                .sqrt()
                    / points[offset + 5];
                if distance < 1.0 {
                    let weight = (1.0 - distance * distance).powi(3) * points[offset + 4];
                    total_weight += weight;
                    if points[offset + 6] != 0.0 {
                        sx += points[offset + 2] * weight;
                        sy += points[offset + 3] * weight;
                        local_weight += weight;
                    }
                }
            }
            let index = y * table.columns + x;
            let mut output_weight = 0.0;
            if total_weight > 1e-8 {
                if local_weight > 1e-12 {
                    dx[index] = (global_dx + sx / local_weight) as f32;
                    dy[index] = (global_dy + sy / local_weight) as f32;
                    output_weight = local_weight / total_weight;
                } else {
                    dx[index] = global_dx as f32;
                    dy[index] = global_dy as f32;
                }
                if global {
                    output_weight += 0.025;
                }
            } else if global {
                dx[index] = global_dx as f32;
                dy[index] = global_dy as f32;
                output_weight = 1.0;
            } else {
                dx[index] = global_dx as f32;
                dy[index] = global_dy as f32;
            }
            weights[index] = output_weight as f32;
        }
    }

    for y in 0..table.rows - 1 {
        if y % 16 == 0 && cancel() {
            return CANCELLED;
        }
        for x in 0..table.columns - 1 {
            let index = y * table.columns + x;
            let ax = 1.0 + (dx[index + 1] - dx[index]) as f64 / table.step as f64;
            let ay = (dy[index + 1] - dy[index]) as f64 / table.step as f64;
            let bx = (dx[index + table.columns] - dx[index]) as f64 / table.step as f64;
            let by = 1.0 + (dy[index + table.columns] - dy[index]) as f64 / table.step as f64;
            if weights[index] > 0.0
                && weights[index + 1] > 0.0
                && weights[index + table.columns] > 0.0
                && weights[index + table.columns + 1] > 0.0
                && ax * by - ay * bx < 0.35
            {
                return 1;
            }
        }
    }
    0
}

#[no_mangle]
pub extern "system" fn Java_com_indigo_mobileobservatory_stacking_NativePlanetaryAccumulatorBridge_release(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        unsafe {
            drop(Box::from_raw(handle as *mut Accumulator));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{Accumulator, OffsetTable, ReferenceAccumulator};

    #[test]
    fn offset_table_resolves_edges() {
        let table = OffsetTable::new(9, 8, 4).expect("table");
        assert_eq!((table.columns, table.rows), (4, 3));
        assert_eq!(table.column_index[8], 2);
        assert_eq!(table.column_next[8], 3);
        assert_eq!(table.row_base[7], 4);
        assert_eq!(table.row_next_base[7], 8);
    }

    #[test]
    fn identity_warp_accumulates_exact_values() {
        let mut accumulator = Accumulator::new(3, 2, 1).expect("accumulator");
        let frame = [1.0_f32, 2.0, 3.0, 4.0, 5.0, 6.0];
        let dx = [0.0_f32; 4];
        let dy = [0.0_f32; 4];
        assert_eq!(accumulator.accumulate(&frame, &dx, &dy, 4, || false), 0);
        assert_eq!(accumulator.accumulate(&frame, &dx, &dy, 4, || false), 0);
        assert_eq!(accumulator.coverage, vec![2; 6]);
        for (index, value) in accumulator.sums.iter().enumerate() {
            assert_eq!(*value, frame[index] as f64 * 2.0);
        }
    }

    #[test]
    fn weighted_accumulation_uses_float_denominators_and_keeps_frame_counts() {
        let mut accumulator = Accumulator::new_weighted(2, 2, 1).expect("accumulator");
        let frame = [1.0_f32, 2.0, 3.0, 4.0];
        let weights = [1.0_f32, 0.5, 0.25, 1.0];
        let dx = [0.0_f32; 4];
        let dy = [0.0_f32; 4];
        assert_eq!(
            accumulator.accumulate_weighted(&frame, &dx, &dy, &weights, 4, || false),
            0
        );
        assert_eq!(accumulator.coverage, vec![1; 4]);
        let mut output = [0.0_f32; 4];
        assert_eq!(accumulator.finish(&mut output, || false), 4);
        assert_eq!(output, frame);
    }

    #[test]
    fn cancellation_leaves_data_unchanged_at_first_row() {
        let mut accumulator = Accumulator::new(2, 2, 1).expect("accumulator");
        assert_eq!(
            accumulator.accumulate(&[1.0; 4], &[0.0; 4], &[0.0; 4], 4, || true),
            -3
        );
        assert_eq!(accumulator.coverage, vec![0; 4]);
        assert_eq!(accumulator.sums, vec![0.0; 4]);
    }

    #[test]
    fn out_of_bounds_warp_does_not_add_coverage() {
        let mut accumulator = Accumulator::new(2, 2, 1).expect("accumulator");
        assert_eq!(
            accumulator.accumulate(&[1.0; 4], &[-2.0; 4], &[0.0; 4], 4, || false),
            0
        );
        assert_eq!(accumulator.coverage, vec![0; 4]);
    }

    #[test]
    fn reference_accumulator_starts_with_base_and_averages_aligned_frames() {
        let base = [0.0_f32, 1.0, 2.0, 3.0];
        let mut reference =
            ReferenceAccumulator::new(2, 2, 1, &base).expect("reference accumulator");
        assert_eq!(reference.coverage, vec![1; 4]);
        assert_eq!(
            reference.accumulate(&base, &[0.0; 4], &[0.0; 4], 4, || false),
            0
        );
        assert_eq!(reference.coverage, vec![2; 4]);
        let mut output = [0.0_f32; 4];
        assert_eq!(reference.finish(&mut output, || false), 4);
        assert_eq!(output, base);
    }

    #[test]
    fn reference_accumulator_keeps_base_where_a_warped_frame_has_no_coverage() {
        let base = [0.25_f32; 4];
        let mut reference =
            ReferenceAccumulator::new(2, 2, 1, &base).expect("reference accumulator");
        assert_eq!(
            reference.accumulate(&[1.0; 4], &[-2.0; 4], &[0.0; 4], 4, || false),
            0
        );
        assert_eq!(reference.coverage, vec![1; 4]);
        let mut output = [0.0_f32; 4];
        reference.finish(&mut output, || false);
        assert_eq!(output, base);
    }
}
