mod compute;

use compute::VulkanBayer;
use jni::JNIEnv;
use jni::objects::{JIntArray, JObject};
use std::panic::{AssertUnwindSafe, catch_unwind};
use std::ptr;
use std::sync::Mutex;
use std::sync::atomic::AtomicBool;

struct JniHandle {
    cancelled: AtomicBool,
    backend: Mutex<VulkanBayer>,
}

fn checked_handle(handle: jni::sys::jlong) -> Option<*mut JniHandle> {
    usize::try_from(handle)
        .ok()
        .filter(|value| *value != 0)
        .map(|value| value as *mut JniHandle)
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_VulkanBayerNative_create(
    _env: JNIEnv<'_>,
    _receiver: JObject<'_>,
) -> jni::sys::jlong {
    let result = catch_unwind(AssertUnwindSafe(VulkanBayer::create));
    match result {
        Ok(Ok(value)) => {
            let value = JniHandle {
                cancelled: AtomicBool::new(false),
                backend: Mutex::new(value),
            };
            u64::try_from(Box::into_raw(Box::new(value)) as usize).unwrap_or(0) as i64
        }
        Ok(Err(_)) | Err(_) => 0,
    }
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_VulkanBayerNative_cancel(
    _env: JNIEnv<'_>,
    _receiver: JObject<'_>,
    handle: jni::sys::jlong,
) {
    if let Some(value) = checked_handle(handle) {
        // SAFETY: Kotlin keeps this handle alive until destroy and cancel only touches an atomic.
        unsafe {
            (*value)
                .cancelled
                .store(true, std::sync::atomic::Ordering::Relaxed)
        };
    }
}

#[allow(unsafe_code)]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_VulkanBayerNative_destroy(
    _env: JNIEnv<'_>,
    _receiver: JObject<'_>,
    handle: jni::sys::jlong,
) {
    if let Some(value) = checked_handle(handle) {
        // SAFETY: ownership of this Box is returned exactly once by Kotlin.
        let _ = catch_unwind(AssertUnwindSafe(|| unsafe { drop(Box::from_raw(value)) }));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_VulkanBayerNative_deviceName<
    'local,
>(
    env: JNIEnv<'local>,
    _receiver: JObject<'local>,
    handle: jni::sys::jlong,
) -> jni::sys::jstring {
    let Some(value) = checked_handle(handle) else {
        return ptr::null_mut();
    };
    // SAFETY: Kotlin keeps this handle alive for the duration of the JNI call.
    let guard = unsafe { (*value).backend.lock() };
    let name = guard
        .as_ref()
        .ok()
        .and_then(|backend| backend.device_name());
    let Some(name) = name else {
        return ptr::null_mut();
    };
    env.new_string(name)
        .map(|value| value.into_raw())
        .unwrap_or(ptr::null_mut())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_indigo_mobileobservatory_camera_VulkanBayerNative_render(
    env: JNIEnv<'_>,
    _receiver: JObject<'_>,
    handle: jni::sys::jlong,
    raw: JIntArray<'_>,
    output: JIntArray<'_>,
    width: jni::sys::jint,
    height: jni::sys::jint,
    recipe: jni::sys::jint,
) -> jni::sys::jboolean {
    let Some(value) = checked_handle(handle) else {
        return jni::sys::JNI_FALSE;
    };
    let result = catch_unwind(AssertUnwindSafe(|| {
        // SAFETY: Kotlin serializes render calls and keeps this handle alive until destroy.
        let handle = unsafe { &*value };
        let Ok(mut backend) = handle.backend.lock() else {
            return false;
        };
        backend.render(
            &env,
            &raw,
            &output,
            width,
            height,
            recipe,
            &handle.cancelled,
        )
    }));
    if matches!(result, Ok(true)) {
        jni::sys::JNI_TRUE
    } else {
        jni::sys::JNI_FALSE
    }
}
