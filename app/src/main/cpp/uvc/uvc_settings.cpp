#include "uvc_settings.h"
#include "uvc_diagnostic.h"

namespace indigo::uvc {
namespace {
using std::to_string;

uint32_t exposureKind(const Request& request) {
    if (!request.experimental) return UVC_DIAG_EXPOSURE;
    return request.preview ? UVC_DIAG_PREVIEW_LONG_EXPOSURE : UVC_DIAG_TRIAL_EXPOSURE;
}

std::string status(int64_t code) {
    switch (code) {
        case UVC_DIAG_EXACT: return "confirmed";
        case UVC_DIAG_ROUNDED: return "rounded to device step, confirmed";
        case UVC_DIAG_MISMATCH: return "readback mismatch";
        case UVC_DIAG_UNSUPPORTED: return "unsupported or incomplete range";
        case UVC_DIAG_RANGE: return "outside device range";
        case UVC_DIAG_TOO_LONG: return "exceeds negotiated frame interval";
        default: return "invalid value, range or step";
    }
}

std::string value(int64_t raw) {
    return raw < 0 ? "?" : to_string(raw);
}

std::string access(const ControlInfo& c) {
    std::string text;
    if (c.disabled()) text = "disabled by auto mode";
    else if (c.writable()) text = "writable";
    else if (c.readable()) text = "read only";
    if (!c.error.empty()) text += (text.empty() ? "" : ", ") + c.error;
    return text;
}

std::string aeMode(int64_t mode) {
    switch (mode) {
        case 1: return "manual (1)";
        case 2: return "auto (2)";
        case 4: return "shutter priority (4)";
        case 8: return "aperture priority (8)";
        default: return value(mode);
    }
}

std::string range(const ControlInfo& c, bool exposure) {
    if (!c.readable()) return access(c);
    auto display = [exposure](int64_t raw) {
        return value(exposure ? uvc_diag_exposure_us(raw) : raw);
    };
    return "current=" + display(c.current) + " min=" + display(c.min) +
           " max=" + display(c.max) + " step=" + display(c.step) +
           " default=" + display(c.def) + " (" + access(c) + ")";
}
} // namespace

void Settings::query() {
    ae_ = usb_.query(Control::Ae);
    exposure_ = usb_.query(Control::Exposure);
    gain_ = usb_.query(Control::Gain);
}

bool Settings::publish(const std::string& modeId) const {
    auto values = [](const ControlInfo& c, bool exposure) -> ControlValues {
        auto units = [exposure](int64_t raw) { return exposure ? uvc_diag_exposure_us(raw) : raw; };
        // GET_INFO bit 2 can be set until switching to manual. apply() will
        // always read the new mode's flags and ranges again before writing.
        return {units(c.current), units(c.min), units(c.max), units(c.step), units(c.def),
                c.readable() && (c.info & 2)};
    };
    auto supports = [&](int policy) {
        const auto mode = uvc_diag_ae(policy, ae_.current, ae_.step);
        // An unknown GET_RES does not demonstrate another mode is available.
        return mode > 0 && (mode == ae_.current || (ae_.step >= 0 && ae_.writable()));
    };
    return observer_.configured(modeId, ae_.current, values(exposure_, true), values(gain_, false),
                                supports(1), supports(2));
}

std::string Settings::summary() const {
    const auto policy = request_.ae == 1 ? "manual" : request_.ae == 2 ? "auto" : "keep";
    std::string text = std::string("Requested AE=") + policy +
        " exposureUs=" + (request_.exposureUs < 0 ? "keep" : to_string(request_.exposureUs)) +
        " gain=" + (request_.gain < 0 ? "keep" : to_string(request_.gain));
    if (request_.experimental)
        text += "\nExperimental long exposure, integration unverified";
    text += "\nAE " + aeMode(ae_.current) + " default=" + aeMode(ae_.def) +
            " supported mask=" + value(ae_.step) + " (" + access(ae_) + ")";
    text += "\nExposure (us) " + range(exposure_, true) +
            "\nGain (native) " + range(gain_, false);
    return text + results_;
}

std::string Settings::failed(const std::string& error) {
    if (observer_.cancelled()) return "Stopped";
    observer_.controls(summary() + "\n" + error);
    return error;
}

std::string Settings::apply() {
    // The stream has been committed but has no queued transfer yet.
    query();
    if (observer_.cancelled()) return "Stopped";
    observer_.controls(summary());
    if (!request_.ae) return {};
    // Reject a known out-of-range long write before changing AE. Some controls
    // only expose limits in manual mode. Revalidate after the switch.
    if (request_.experimental && exposure_.min >= 0 && exposure_.max >= 0) {
        const auto trial = uvc_diag_target(exposureKind(request_), request_.exposureUs,
                                          exposure_.min, exposure_.max, exposure_.step, interval_);
        if (trial == UVC_DIAG_RANGE) return failed("Exposure: " + status(trial));
    }
    targetAe_ = uvc_diag_ae(request_.ae, ae_.current, ae_.step);
    if (targetAe_ <= 0) return failed("AE mode: " + status(targetAe_));
    warmRestart_ = request_.warmRestart && targetAe_ == ae_.current;
    if (ae_.current != targetAe_) {
        auto err = usb_.write(Control::Ae, targetAe_);
        if (!err.empty()) return failed("AE write: " + err);
        // AE can change GET_INFO flags, legal ranges and current values.
        query();
        if (ae_.current != targetAe_) return failed("AE mode readback mismatch");
    }
    if (observer_.cancelled()) return "Stopped";

    struct Write {
        Control key;
        uint32_t kind;
        const char* name;
        ControlInfo& info;
        int64_t requested;
        int64_t target = -1;
    };
    Write writes[] = {
        {Control::Exposure, exposureKind(request_),
         "Exposure", exposure_, request_.exposureUs},
        {Control::Gain, UVC_DIAG_GAIN, "Gain", gain_, request_.gain}
    };
    // Check both requests against the new mode before writing either one.
    for (auto& w : writes) {
        if (w.requested < 0) continue;
        if (!w.info.writable() || w.info.current < 0)
            return failed(std::string(w.name) + " unavailable: " + access(w.info));
        w.target = uvc_diag_target(w.kind, w.requested, w.info.min, w.info.max, w.info.step, interval_);
        if (w.target < 0) return failed(std::string(w.name) + ": " + status(w.target));
        if (w.info.current != w.target) warmRestart_ = false;
    }
    // A reset during re-open needs the normal write and startup drain. Otherwise
    // leave controls untouched and still verify after STREAMON and on the first frame.
    if (warmRestart_) return {};
    for (auto& w : writes) {
        if (w.target < 0) continue;
        if (observer_.cancelled()) return "Stopped";
        auto err = usb_.write(w.key, w.target);
        if (!err.empty()) return failed(std::string(w.name) + " write: " + err);
        w.info.current = usb_.current(w.key, err);
        if (!err.empty()) return failed(std::string(w.name) + " readback: " + err);
        const auto check = uvc_diag_readback(w.kind, w.requested, w.info.min, w.info.max,
                                             w.info.step, interval_, w.info.current);
        if (check != UVC_DIAG_EXACT && check != UVC_DIAG_ROUNDED)
            return failed(std::string(w.name) + ": " + status(check));
    }
    return {};
}

std::string Settings::verify() {
    // The camera can reset controls at STREAMON. Read them again before
    // admitting the first new frame and fail closed on any requested drift.
    query();
    if (observer_.cancelled()) return "Stopped";
    if (targetAe_ > 0 && ae_.current != targetAe_)
        return failed("AE changed after start or cannot be read back");
    if (request_.ae == 1 && request_.exposureUs < 0 && exposure_.current >= 0) {
        const auto us = uvc_diag_exposure_us(exposure_.current);
        if (us <= 0 || !uvc_diag_fits(us, interval_))
            return failed("Existing exposure is invalid for this interval. Specify a shorter exposure");
    }
    auto check = [&](const ControlInfo& c, uint32_t kind, int64_t requested, const std::string& name) {
        if (requested < 0) return true;
        const auto code = uvc_diag_readback(kind, requested, c.min, c.max, c.step, interval_, c.current);
        results_ += "\n" + name + " " + (c.disabled() ? "disabled by auto mode" : status(code));
        return !c.disabled() && (code == UVC_DIAG_EXACT || code == UVC_DIAG_ROUNDED);
    };
    const bool expOk = check(exposure_, exposureKind(request_),
                             request_.exposureUs, "Exposure");
    const bool gainOk = check(gain_, UVC_DIAG_GAIN, request_.gain, "Gain");
    observer_.controls(summary());
    if (!expOk || !gainOk) return "Control verification failed after start";
    return {};
}

std::string Settings::confirm() const {
    // A firmware reset may arrive several frames after STREAMON. Check only
    // the requested controls without replacing the session's frozen values.
    if (!targetAe_) return {};
    std::string error;
    auto changed = [&](Control control, int64_t sampled, const char* name) {
        const auto current = usb_.current(control, error);
        if (current == sampled && error.empty()) return false;
        if (error.empty()) error = "expected raw=" + value(sampled) + " read raw=" + value(current);
        error = std::string(name) + " readback changed: " + error;
        return true;
    };
    if (changed(Control::Ae, targetAe_, "AE") ||
        (request_.exposureUs >= 0 && changed(Control::Exposure, exposure_.current, "Exposure")) ||
        (request_.gain >= 0 && changed(Control::Gain, gain_.current, "Gain"))) return error;
    return {};
}
} // namespace indigo::uvc
