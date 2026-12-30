#include <jni.h>
#include <algorithm>
#include <chrono>
#include <cstdio>
#include <new>
#include "uvc_diagnostic.h"
#include "uvc_transport.h"

namespace {
class Callbacks final : public indigo::uvc::Observer {
    JNIEnv* env;
    jobject receiver;
    jmethodID isCancelled, onEvent, onMode, onControls, onFrame, onConfigured;

    jlongArray values(const indigo::uvc::ControlValues& source) {
        const auto count = static_cast<jsize>(source.size());
        auto array = env->NewLongArray(count);
        if (!array) return nullptr;
        const jlong data[]{source[0], source[1], source[2], source[3], source[4], source[5]};
        env->SetLongArrayRegion(array, 0, count, data);
        return env->ExceptionCheck() ? nullptr : array;
    }
public:
    Callbacks(JNIEnv* e, jobject object, jclass type, bool preview)
        : env(e), receiver(object),
          isCancelled(e->GetMethodID(type, "cancelled", "()Z")),
          onEvent(isCancelled ? e->GetMethodID(type, "event", "(Ljava/lang/String;)V") : nullptr),
          onMode(onEvent ? e->GetMethodID(type, "mode", "(Ljava/lang/String;Ljava/lang/String;)V") : nullptr),
          onControls(onMode ? e->GetMethodID(type, "controls", "(Ljava/lang/String;)V") : nullptr),
          onFrame(onControls ? e->GetMethodID(type, "frame", "([BLjava/lang/String;IIJJLjava/lang/String;)V") : nullptr),
          onConfigured(onFrame && preview ? e->GetMethodID(type, "configured", "(Ljava/lang/String;I[J[JZZ)V") : nullptr) {}

    bool cancelled() override {
        if (env->ExceptionCheck()) return true;
        auto stop = env->CallBooleanMethod(receiver, isCancelled);
        return env->ExceptionCheck() || stop;
    }

    void event(const std::string& message) override { send(onEvent, message); }
    void controls(const std::string& details) override { send(onControls, details); }

    bool configured(const std::string& id, int ae, const indigo::uvc::ControlValues& exposure,
                    const indigo::uvc::ControlValues& gain, bool manual, bool automatic) override {
        if (cancelled() || !onConfigured || env->PushLocalFrame(3) < 0) return false;
        auto token = env->NewStringUTF(id.c_str());
        auto exposureValues = token ? values(exposure) : nullptr;
        auto gainValues = exposureValues ? values(gain) : nullptr;
        const bool ready = gainValues != nullptr;
        if (ready) {
            env->CallVoidMethod(receiver, onConfigured, token, ae, exposureValues, gainValues,
                                static_cast<jboolean>(manual), static_cast<jboolean>(automatic));
        }
        env->PopLocalFrame(nullptr);
        return ready && !env->ExceptionCheck();
    }

    void send(jmethodID method, const std::string& message) {
        if (env->ExceptionCheck()) return;
        if (auto text = env->NewStringUTF(message.c_str())) {
            env->CallVoidMethod(receiver, method, text);
            env->DeleteLocalRef(text);
        }
    }

    void mode(const std::string& id, const std::string& label) override {
        if (env->ExceptionCheck()) return;
        if (auto token = env->NewStringUTF(id.c_str())) {
            if (auto text = env->NewStringUTF(label.c_str())) {
                env->CallVoidMethod(receiver, onMode, token, text);
                env->DeleteLocalRef(text);
            }
            env->DeleteLocalRef(token);
        }
    }

    bool snapshot(const uint8_t* bytes, size_t size, const char* format, int width, int height,
                  uint32_t sequence, int64_t receivedNs, const std::string& metadata) override {
        if (cancelled()) return false;
        // The Rust layout check bounds the copy and the destination size.
        auto data = env->NewByteArray(static_cast<jsize>(size));
        if (!data) return false;
        env->SetByteArrayRegion(data, 0, static_cast<jsize>(size), reinterpret_cast<const jbyte*>(bytes));
        if (!cancelled()) {
            if (auto name = env->NewStringUTF(format)) {
                if (auto info = env->NewStringUTF(metadata.c_str())) {
                    env->CallVoidMethod(receiver, onFrame, data, name, width, height,
                                        static_cast<jlong>(sequence), static_cast<jlong>(receivedNs), info);
                    env->DeleteLocalRef(info);
                }
                env->DeleteLocalRef(name);
            }
        }
        env->DeleteLocalRef(data);
        return !env->ExceptionCheck();
    }

    int64_t nowNs() override {
        using namespace std::chrono;
        return duration_cast<nanoseconds>(steady_clock::now().time_since_epoch()).count();
    }
};
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_brightness(
    JNIEnv* env, jobject, jintArray pixels) {
    if (!pixels) return nullptr;
    const auto count = env->GetArrayLength(pixels);
    auto data = env->GetIntArrayElements(pixels, nullptr);
    if (!data) return nullptr;
    UvcBrightness stats{};
    const auto ok = uvc_diag_brightness(reinterpret_cast<const uint32_t*>(data), count, &stats);
    env->ReleaseIntArrayElements(pixels, data, JNI_ABORT);
    if (!ok) return nullptr;
    char message[96];
    std::snprintf(message, sizeof(message), "Still luma (0-255) mean=%.2f min=%d max=%d",
                  stats.mean, stats.low, stats.high);
    return env->NewStringUTF(message);
}

static jlongArray planResult(JNIEnv* env, const UvcExposurePlan& plan) {
    if (!plan.frames) return nullptr;
    auto result = env->NewLongArray(4);
    if (!result) return nullptr;
    const jlong data[]{plan.hardware_us, plan.frames, plan.over_interval, plan.applied_us};
    env->SetLongArrayRegion(result, 0, 4, data);
    return env->ExceptionCheck() ? nullptr : result;
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_exposurePlan(
    JNIEnv* env, jobject, jlong requestedUs, jlong minUs, jlong maxUs, jlong stepUs,
    jlong interval100ns, jlong budgetMs) {
    return planResult(env, uvc_diag_exposure_plan(requestedUs, minUs, maxUs, stepUs, interval100ns, budgetMs));
}

extern "C" JNIEXPORT jlongArray JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_guideExposurePlan(
    JNIEnv* env, jobject, jlong requestedUs, jlong minUs, jlong maxUs, jlong stepUs,
    jlong interval100ns, jlong budgetMs) {
    return planResult(env, uvc_guide_exposure_plan(requestedUs, minUs, maxUs, stepUs, interval100ns, budgetMs));
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_guidePrimeUs(
    JNIEnv*, jobject, jlong hardwareUs, jlong periodNs) {
    return uvc_guide_prime_us(hardwareUs, periodNs);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_guideReuseBlocker(
    JNIEnv* env, jobject, jlong exposureUs, jlong hardwareUs, jint frames, jlong periodNs,
    jlong sinceRawNs, jlong sinceOutputNs, jlong sinceFirstRawNs, jlong priorPeriodNs,
    jlong sinceStartNs, jlong priorStartupNs) {
    const auto reason = uvc_guide_reuse_blocker(exposureUs, hardwareUs, frames, periodNs,
                                               sinceRawNs, sinceOutputNs, sinceFirstRawNs, priorPeriodNs,
                                               sinceStartNs, priorStartupNs);
    return reason ? env->NewStringUTF(reason) : nullptr;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_linearFrame(
    JNIEnv* env, jobject, jbyteArray pixels, jint width, jint height, jint transfer) {
    if (!pixels) return nullptr;
    const auto count = env->GetArrayLength(pixels);
    if (count <= 0 || count > 4096 * 3072) return nullptr;
    auto frame = env->NewByteArray(count * 2);
    if (!frame) return nullptr;
    auto input = env->GetByteArrayElements(pixels, nullptr);
    if (!input) return nullptr;
    auto output = env->GetByteArrayElements(frame, nullptr);
    const bool ok = output && uvc_diag_linear_frame(
        reinterpret_cast<const uint8_t*>(input), count, reinterpret_cast<uint8_t*>(output),
        width, height, transfer);
    if (output) env->ReleaseByteArrayElements(frame, output, ok ? 0 : JNI_ABORT);
    env->ReleaseByteArrayElements(pixels, input, JNI_ABORT);
    return ok ? frame : nullptr;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_burstAdd(
    JNIEnv* env, jobject, jbyteArray sum, jlongArray seen, jint accepted,
    jbyteArray pixels, jint width, jint height, jint transfer) {
    if (!sum || !seen || !pixels || env->IsSameObject(sum, pixels)) return -1;
    const auto count = env->GetArrayLength(pixels);
    const auto bytes = env->GetArrayLength(sum);
    const auto entries = env->GetArrayLength(seen);
    // Bound any JVM copies before borrowing the arrays. Rust verifies the complete
    // layout and history before changing even one byte of a directly pinned array.
    if (count <= 0 || count > 4096 * 3072 || bytes != count * 4 || entries != 121) return -1;
    auto input = env->GetByteArrayElements(pixels, nullptr);
    if (!input) return -1;
    auto history = env->GetLongArrayElements(seen, nullptr);
    auto output = history ? env->GetByteArrayElements(sum, nullptr) : nullptr;
    const auto result = output ? uvc_diag_burst_add(
        reinterpret_cast<uint8_t*>(output), bytes, reinterpret_cast<int64_t*>(history), entries,
        accepted, reinterpret_cast<const uint8_t*>(input), count, width, height, transfer) : -1;
    if (output) env->ReleaseByteArrayElements(sum, output, result == 1 && accepted != -1 ? 0 : JNI_ABORT);
    if (history) env->ReleaseLongArrayElements(seen, history, result == 1 ? 0 : JNI_ABORT);
    env->ReleaseByteArrayElements(pixels, input, JNI_ABORT);
    return result;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_burstFinish(
    JNIEnv* env, jobject, jbyteArray sum, jint frames, jint width, jint height) {
    const jsize bytes = uvc_diag_burst_finish_size(frames, width, height);
    if (!sum || !bytes || env->GetArrayLength(sum) != bytes * 2) return nullptr;
    auto frame = env->NewByteArray(bytes);
    if (!frame) return nullptr;
    // Convert aligned chunks without pinning or duplicating the entire float plane.
    constexpr jsize capacity = 8 * 1024;
    jbyte scratch[capacity * 2];
    for (jsize start = 0; start < bytes; start += capacity) {
        const auto count = std::min(capacity, bytes - start);
        env->GetByteArrayRegion(sum, start * 2, count * 2, scratch);
        if (env->ExceptionCheck() ||
            !uvc_diag_burst_finish_chunk(reinterpret_cast<uint8_t*>(scratch), count * 2, frames))
            return nullptr;
        env->SetByteArrayRegion(frame, start, count, scratch);
        if (env->ExceptionCheck()) return nullptr;
    }
    return frame;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_luma(
    JNIEnv* env, jobject, jintArray pixels, jboolean rgb24) {
    if (!pixels) return nullptr;
    const auto count = env->GetArrayLength(pixels);
    if (count <= 0 || count > 4096 * 3072) return nullptr;
    const jsize size = rgb24 ? count * 3 : count;
    auto result = env->NewByteArray(size);
    if (!result) return nullptr;
    auto data = env->GetIntArrayElements(pixels, nullptr);
    if (!data) return nullptr;
    auto bytes = env->GetByteArrayElements(result, nullptr);
    const auto* argb = reinterpret_cast<const uint32_t*>(data);
    auto* output = reinterpret_cast<uint8_t*>(bytes);
    const bool ok = output && (rgb24 ? uvc_diag_argb_rgb24(argb, count, output, size)
                                      : uvc_diag_luma(argb, count, output));
    if (bytes) env->ReleaseByteArrayElements(result, bytes, ok ? 0 : JNI_ABORT);
    env->ReleaseIntArrayElements(pixels, data, JNI_ABORT);
    return ok ? result : nullptr;
}

static jstring stream(JNIEnv* env, jint fd, jobject callback, jstring modeId, jint ae,
                      jlong exposureUs, jint gain, jlong session, jboolean experimental, bool preview, bool rgb24,
                      bool guide = false, bool warmRestart = false) {
    auto type = env->GetObjectClass(callback);
    if (!type) return nullptr;
    Callbacks observer(env, callback, type, preview);
    env->DeleteLocalRef(type);
    if (env->ExceptionCheck()) return nullptr;
    try {
        // Mode tokens are bounded ASCII strings generated by the bridge.
        char token[128]{};
        if (!modeId || env->GetStringUTFLength(modeId) >= static_cast<jsize>(sizeof(token)))
            return env->NewStringUTF("Invalid mode ID");
        env->GetStringUTFRegion(modeId, 0, env->GetStringLength(modeId), token);
        if (env->ExceptionCheck()) return nullptr;
        const indigo::uvc::Request request{token, ae, exposureUs, gain, session, experimental == JNI_TRUE,
                                            preview, rgb24, guide, warmRestart};
        auto result = indigo::uvc::run(fd, observer, request);
        return env->ExceptionCheck() ? nullptr : env->NewStringUTF(result.c_str());
    } catch (const std::bad_alloc&) {
        return env->ExceptionCheck() ? nullptr : env->NewStringUTF("Not enough memory for USB capture");
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_run(
    JNIEnv* env, jobject, jint fd, jobject callback, jstring modeId, jint ae,
    jlong exposureUs, jint gain, jlong session, jboolean experimental) {
    return stream(env, fd, callback, modeId, ae, exposureUs, gain, session, experimental, false, false);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_indigo_mobileobservatory_camera_uvc_UvcNative_preview(
    JNIEnv* env, jobject, jint fd, jobject callback, jstring modeId, jint ae,
    jlong exposureUs, jint gain, jlong session, jboolean experimental, jboolean rgb24,
    jboolean guide, jboolean warmRestart) {
    return stream(env, fd, callback, modeId, ae, exposureUs, gain, session, experimental, true,
                  rgb24 == JNI_TRUE, guide == JNI_TRUE, warmRestart == JNI_TRUE);
}
