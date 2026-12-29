#include "uvc_controls.h"
#include "uvc_transport.h"
#include <array>

extern "C" {
#include <libusb.h>
#include <libuvc/libuvc.h>
#include <libuvc/libuvc_internal.h>
}

namespace indigo::uvc {
namespace {
// UVC 1.5 camera terminal and processing unit bmControls bit positions
// differ from the control selector values (especially PU_GAIN, bit D9).
struct Field {
    uint8_t selector, width;
    uint32_t mask;
};

Field field(Control key) {
    switch (key) {
        case Control::Ae: return {UVC_CT_AE_MODE_CONTROL, 1, 1u << 1};
        case Control::Exposure: return {UVC_CT_EXPOSURE_TIME_ABSOLUTE_CONTROL, 4, 1u << 3};
        case Control::Gain: return {UVC_PU_GAIN_CONTROL, 2, 1u << 9};
    }
    return {};
}

const char* requestName(uint8_t request) {
    switch (request) {
        case UVC_GET_INFO: return "GET_INFO";
        case UVC_GET_CUR: return "GET_CUR";
        case UVC_GET_MIN: return "GET_MIN";
        case UVC_GET_MAX: return "GET_MAX";
        case UVC_GET_RES: return "GET_RES";
        case UVC_GET_DEF: return "GET_DEF";
        case UVC_SET_CUR: return "SET_CUR";
    }
    return "Unknown request";
}

const libusb_interface_descriptor* videoControl(const uvc_device_info_t* info) {
    const auto* config = info->config;
    if (!config) return nullptr;
    for (int i = 0; i < config->bNumInterfaces; ++i) {
        const auto& iface = config->interface[i];
        if (!iface.num_altsetting) continue;
        const auto& alt = iface.altsetting[0];
        if (alt.bInterfaceNumber == info->ctrl_if.bInterfaceNumber &&
            alt.bInterfaceClass == LIBUSB_CLASS_VIDEO && alt.bInterfaceSubClass == UVC_SC_VIDEOCONTROL)
            return &alt;
    }
    return nullptr;
}
} // namespace

Controls::Controls(uvc_device_handle* device, const uvc_streaming_interface* stream, Observer& observer)
    : device_(device), observer_(observer) {
    if (!device || !device->info || !stream || !stream->bTerminalLink) return;
    const auto* vc = videoControl(device->info);
    if (!vc || !vc->extra) return;

    // libuvc doesn't retain output terminal or extension unit source links.
    // Trace this stream's bTerminalLink rather than addressing the first camera
    // on a composite device. Decline ambiguous selectors, cycles and bad lengths.
    std::array<const uint8_t*, 256> entities{};
    const uint8_t* p = vc->extra;
    for (int left = vc->extra_length; left > 0;) {
        const int size = p[0];
        if (size < 3 || size > left) return;
        if (p[1] == 0x24 && p[2] >= UVC_VC_INPUT_TERMINAL && p[2] <= UVC_VC_ENCODING_UNIT) {
            if (size < 4 || !p[3] || entities[p[3]]) return;
            entities[p[3]] = p;
        }
        p += size;
        left -= size;
    }
    uint8_t id = stream->bTerminalLink;
    p = entities[id];
    if (!p || p[0] < 9 || p[2] != UVC_VC_OUTPUT_TERMINAL ||
        (p[4] | (p[5] << 8)) != UVC_TT_STREAMING) return;
    id = p[7];
    while (id && entities[id]) {
        p = entities[id];
        entities[id] = nullptr;
        switch (p[2]) {
            case UVC_VC_INPUT_TERMINAL:
                for (auto* ct = device->info->ctrl_if.input_term_descs; ct; ct = ct->next) {
                    if (ct->bTerminalID == id && ct->wTerminalType == UVC_ITT_CAMERA) {
                        camera_ = id;
                        cameraBits_ = static_cast<uint32_t>(ct->bmControls);
                        return;
                    }
                }
                return;
            case UVC_VC_PROCESSING_UNIT:
                if (p[0] < 8 || processing_) return;
                processing_ = id;
                for (auto* pu = device->info->ctrl_if.processing_unit_descs; pu; pu = pu->next) {
                    if (pu->bUnitID == id && pu->bSourceID == p[4])
                        processingBits_ = static_cast<uint32_t>(pu->bmControls);
                }
                id = p[4];
                break;
            case UVC_VC_EXTENSION_UNIT:
                if (p[0] < 24 || p[21] != 1) return;
                id = p[22];
                break;
            case UVC_VC_SELECTOR_UNIT:
                if (p[0] < 7 || p[4] != 1) return;
                id = p[5];
                break;
            case UVC_VC_ENCODING_UNIT:
                if (p[0] < 7) return;
                id = p[4];
                break;
            default:
                return;
        }
    }
}

uint8_t Controls::unit(Control control) const {
    if (!camera_) return 0;
    const bool gain = control == Control::Gain;
    if (!((gain ? processingBits_ : cameraBits_) & field(control).mask)) return 0;
    return gain ? processing_ : camera_;
}

int64_t Controls::transfer(Control control, uint8_t request, int64_t value, std::string& error) const {
    const auto entity = unit(control);
    if (!entity) {
        error = camera_ ? "Unsupported control" : "Unresolved video control path";
        return -1;
    }
    if (observer_.cancelled()) {
        error = "Stopped";
        return -1;
    }
    const auto spec = field(control);
    const bool writing = request == UVC_SET_CUR;
    const int width = request == UVC_GET_INFO ? 1 : spec.width;
    uint8_t data[4]{};
    if (writing) {
        if (value < 0 || value >= (int64_t{1} << (8 * width))) {
            error = "Value exceeds control width";
            return -1;
        }
        for (int i = 0; i < width; ++i) data[i] = static_cast<uint8_t>(value >> (8 * i));
    }
    const auto index = (entity << 8) | device_->info->ctrl_if.bInterfaceNumber;
    int rc = libusb_control_transfer(device_->usb_devh, writing ? 0x21 : 0xa1, request,
                                     spec.selector << 8, index, data, width, 1000);
    if (rc != width) {
        if (!error.empty()) error += ", ";
        error += requestName(request);
        error += (rc < 0 ? " USB error " : " short transfer ") + std::to_string(rc);
        return -1;
    }
    int64_t raw = 0;
    for (int i = width - 1; i >= 0; --i) raw = (raw << 8) | data[i];
    return raw;
}

ControlInfo Controls::query(Control control) const {
    ControlInfo result;
    result.advertised = unit(control) != 0;
    auto get = [&](uint8_t request) { return transfer(control, request, 0, result.error); };
    result.info = get(UVC_GET_INFO);
    if (!result.readable()) {
        if (result.info >= 0) result.error = "GET unsupported";
        return result;
    }
    if (control != Control::Ae) {
        result.min = get(UVC_GET_MIN);
        result.max = get(UVC_GET_MAX);
    }
    result.step = get(UVC_GET_RES);
    result.def = get(UVC_GET_DEF);
    result.current = get(UVC_GET_CUR);
    return result;
}

int64_t Controls::current(Control control, std::string& error) const {
    error.clear();
    return transfer(control, UVC_GET_CUR, 0, error);
}

std::string Controls::write(Control control, int64_t raw) const {
    ControlInfo check;
    check.info = transfer(control, UVC_GET_INFO, 0, check.error);
    if (check.info < 0) return check.error;
    if (check.disabled()) return "Control disabled by automatic mode";
    if (!check.writable()) return "Control does not support verifiable writes";
    transfer(control, UVC_SET_CUR, raw, check.error);
    return check.error;
}
} // namespace indigo::uvc
