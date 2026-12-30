#include "uvc_transport.h"
#include "uvc_diagnostic.h"
#include "uvc_settings.h"
#include <algorithm>
#include <array>
#include <charconv>
#include <memory>
#include <utility>

extern "C" {
#include <libusb.h>
#include <libuvc/libuvc.h>
// Pinned internal interface for enumerating *all* VS interfaces and probing
// the exact advertised 100 ns interval. The public fps helper rounds rates.
#include <libuvc/libuvc_internal.h>

// Wrap only libuvc's init so it owns its context and event thread. Setting
// discovery on the default context would also affect later QHY sessions.
int __wrap_libusb_init(libusb_context** ctx) {
    if (!ctx) return LIBUSB_ERROR_INVALID_PARAM;
    const libusb_init_option option{LIBUSB_OPTION_NO_DEVICE_DISCOVERY, {}};
    return libusb_init_context(ctx, &option, 1);
}

int __real_libusb_control_transfer(libusb_device_handle*, uint8_t, uint8_t, uint16_t,
                                   uint16_t, unsigned char*, uint16_t, unsigned);

// libuvc passes timeout=0 (infinite) for probe/commit. Limit this library's
// synchronous transfers only. A short reply must not look like a valid probe.
int __wrap_libusb_control_transfer(libusb_device_handle* dev, uint8_t type, uint8_t request,
                                   uint16_t value, uint16_t index, unsigned char* data,
                                   uint16_t length, unsigned timeout) {
    int result = __real_libusb_control_transfer(dev, type, request, value, index, data, length,
                                               timeout ? timeout : 1000);
    if ((type == 0x21 || type == 0xa1) && result >= 0 && result != length)
        return LIBUSB_ERROR_IO;
    return result;
}
}

namespace indigo::uvc {
namespace {
using std::to_string;

struct Mode {
    uint64_t score = UINT64_MAX;
    uint32_t kind = 0;
    uvc_frame_format format = UVC_FRAME_FORMAT_UNKNOWN;
    uvc_frame_desc_t* frame = nullptr;
    uint32_t interval = 0;
    const char* name = nullptr;
    std::string id;
};

std::string error(const char* phase, uvc_error_t code) {
    return std::string(phase) + ": " + uvc_strerror(code) + " (" + to_string(code) + ")";
}

std::string dimensions(uvc_frame_desc_t* frame) {
    return to_string(frame->wWidth) + "x" + to_string(frame->wHeight);
}

// A composite device can have other IN endpoints, including a serial port.
// Match the VS header to its own bulk or isochronous endpoint. Alt 0 on an
// isochronous camera normally has no bandwidth and no endpoint.
bool hasVideoInput(const libusb_interface* intf, uint8_t address) {
    if (!intf || !(address & LIBUSB_ENDPOINT_IN) || !(address & LIBUSB_ENDPOINT_ADDRESS_MASK))
        return false;
    for (int i = 0; i < intf->num_altsetting; ++i) {
        const auto& alt = intf->altsetting[i];
        if (alt.bInterfaceClass != LIBUSB_CLASS_VIDEO ||
            alt.bInterfaceSubClass != UVC_SC_VIDEOSTREAMING) continue;
        for (int j = 0; j < alt.bNumEndpoints; ++j) {
            const auto& ep = alt.endpoint[j];
            const auto type = ep.bmAttributes & LIBUSB_TRANSFER_TYPE_MASK;
            if (ep.bEndpointAddress == address &&
                (type == LIBUSB_TRANSFER_TYPE_BULK || type == LIBUSB_TRANSFER_TYPE_ISOCHRONOUS))
                return true;
        }
    }
    return false;
}

// libuvc skips VS_COLORFORMAT. UVC 1.5 §3.9.2.6 places this optional
// descriptor after the frames of *one* format, not the whole interface.
std::pair<uint8_t, uint8_t> colorMatching(const libusb_interface* intf, const uvc_format_desc_t& format) {
    if (!intf || !intf->num_altsetting) return {};
    const auto& alt = intf->altsetting[0];
    const uint8_t* p = alt.extra;
    int left = alt.extra_length;
    // Use the same endpoint fallback as libuvc's uvc_scan_streaming().
    for (int i = 0; left == 0 && alt.endpoint && i < alt.bNumEndpoints; ++i) {
        p = alt.endpoint[i].extra;
        left = alt.endpoint[i].extra_length;
    }
    bool selected = false;
    while (p && left >= 3) {
        const int size = p[0];
        if (size < 3 || size > left) return {};
        if (p[1] == 0x24) { // CS_INTERFACE
            if (p[2] == format.bDescriptorSubtype) {
                selected = size >= 4 && p[3] == format.bFormatIndex;
            } else if (selected && p[2] == UVC_VS_COLORFORMAT && size == 6) {
                return {p[4] <= 7 ? p[4] : 0, p[5] <= 5 ? p[5] : 0};
            } else if (p[2] != UVC_VS_FRAME_UNCOMPRESSED && p[2] != UVC_VS_FRAME_MJPEG &&
                       p[2] != UVC_VS_STILL_IMAGE_FRAME) {
                selected = false;
            }
        }
        p += size;
        left -= size;
    }
    return {};
}

// A single candidate per format keeps USB negotiation bounded. A camera that
// cannot sustain its advertised uncompressed mode can still try its MJPEG mode.
std::array<Mode, 3> enumerate(uvc_device_handle_t* device, Observer& observer,
                              const Request& request, std::string& problem) {
    std::array<Mode, 3> choices{};
    unsigned reports = 0, options = 0;
    if (!request.modeId.empty()) problem = "Selected mode is no longer advertised";
    uint32_t selectedTicks = 0;
    const auto slash = request.modeId.rfind('/');
    if (slash != std::string::npos) {
        const char* token = request.modeId.data();
        std::from_chars(token + slash + 1, token + request.modeId.size(), selectedTicks);
    }
    for (auto vs = device->info->stream_ifs; vs; vs = vs->next) {
        auto intf = uvc_find_interface(device->info->config, vs->bInterfaceNumber);
        // libuvc tracks claimed interfaces with a signed integer bit mask.
        if (vs->bInterfaceNumber >= 31 || !hasVideoInput(intf, vs->bEndpointAddress)) {
            observer.event("Unsupported video input on VS " + to_string(vs->bInterfaceNumber));
            continue;
        }

        for (auto fmt = vs->format_descs; fmt; fmt = fmt->next) {
            const auto format = uvc_frame_format_for_guid(fmt->guidFormat);
            uint32_t kind = 0;
            const char* name = nullptr;
            if (fmt->bDescriptorSubtype == UVC_VS_FORMAT_UNCOMPRESSED) {
                if (format == UVC_FRAME_FORMAT_GRAY8 && fmt->bBitsPerPixel == 8) {
                    kind = UVC_DIAG_MONO8;
                    name = "MONO8";
                } else if (format == UVC_FRAME_FORMAT_YUYV && fmt->bBitsPerPixel == 16) {
                    kind = UVC_DIAG_YUYV;
                    name = "YUYV";
                }
            } else if (fmt->bDescriptorSubtype == UVC_VS_FORMAT_MJPEG && format == UVC_FRAME_FORMAT_MJPEG) {
                kind = UVC_DIAG_MJPEG;
                name = "MJPEG";
            }
            char fourcc[5] = {};
            for (int i = 0; i < 4; ++i) {
                const auto c = fmt->guidFormat[i];
                fourcc[i] = (c >= 32 && c < 127) ? static_cast<char>(c) : '?';
            }
            for (auto frame = fmt->frame_descs; frame; frame = frame->next) {
                if (observer.cancelled()) return {};
                auto line = "VS " + to_string(vs->bInterfaceNumber) + " " + fourcc + " " +
                            dimensions(frame) + " intervals(100ns)=";
                bool eligible = false;
                auto offer = [&](uint32_t ticks) {
                    if (!kind || !fmt->bFormatIndex || !frame->bFrameIndex) return;
                    const auto rank = request.preview ? uvc_preview_score :
                                      request.experimental ? uvc_diag_trial_score : uvc_diag_score;
                    const auto score = rank(kind, frame->wWidth, frame->wHeight, ticks);
                    if (score == UINT64_MAX) return;
                    eligible = true;
                    // Include descriptor indexes and geometry to reject stale choices.
                    const auto id = to_string(vs->bInterfaceNumber) + "/" + to_string(fmt->bFormatIndex) +
                                    "/" + to_string(frame->bFrameIndex) + "/" + name + "/" +
                                    dimensions(frame) + "/" + to_string(ticks);
                    if (++options <= 256) {
                        auto ms = to_string(ticks);
                        if (ms.size() < 5) ms.insert(0, 5 - ms.size(), '0');
                        ms.insert(ms.size() - 4, ".");
                        observer.mode(id, std::string(name) + " " + dimensions(frame) + " / " + ms +
                                          " ms (VS " + to_string(vs->bInterfaceNumber) + ")");
                    } else if (options == 257) observer.event("Mode picker limited to 256 choices");
                    if (!request.modeId.empty() && id != request.modeId) return;
                    if (request.preview && request.rgb24 && kind == UVC_DIAG_MONO8) {
                        problem = "RGB24 requires YUYV or MJPEG";
                        return;
                    }
                    if (!request.experimental && !uvc_diag_fits(request.exposureUs, ticks)) {
                        problem = "No matching interval for requested exposure (us): " + to_string(request.exposureUs);
                        return;
                    }
                    auto& best = choices[kind - 1];
                    if (score < best.score) best = {score, kind, format, frame, ticks, name, id};
                };
                if (frame->intervals) {
                    for (unsigned i = 0; i < frame->bFrameIntervalType; ++i) {
                        if (i) line += ",";
                        line += to_string(frame->intervals[i]);
                        offer(frame->intervals[i]);
                    }
                } else {
                    line += to_string(frame->dwMinFrameInterval) + ".." + to_string(frame->dwMaxFrameInterval)
                            + " step=" + to_string(frame->dwFrameIntervalStep)
                            + " default=" + to_string(frame->dwDefaultFrameInterval);
                    const auto preferredRate = request.preview ? uvc_preview_interval : uvc_diag_interval;
                    const auto preferred = preferredRate(frame->dwMinFrameInterval, frame->dwMaxFrameInterval,
                                                         frame->dwFrameIntervalStep, frame->dwDefaultFrameInterval);
                    const auto covering = request.experimental
                        ? uvc_diag_trial_interval(frame->dwMinFrameInterval, frame->dwMaxFrameInterval,
                                                  frame->dwFrameIntervalStep, frame->dwDefaultFrameInterval)
                        : uvc_diag_interval_for(frame->dwMinFrameInterval, frame->dwMaxFrameInterval,
                                                frame->dwFrameIntervalStep, frame->dwDefaultFrameInterval,
                                                request.exposureUs);
                    offer(preferred);
                    if (covering != preferred) offer(covering);
                    // A previous long interval must remain selectable with a
                    // shorter request. Match the full token again in offer().
                    if (selectedTicks && selectedTicks != preferred && selectedTicks != covering &&
                        uvc_diag_interval_valid(frame->dwMinFrameInterval, frame->dwMaxFrameInterval,
                                                frame->dwFrameIntervalStep, frame->dwDefaultFrameInterval,
                                                selectedTicks)) offer(selectedTicks);
                }
                if (!kind) line += " unsupported";
                else if (!eligible) line += " outside diagnostic limits";
                if (++reports <= 128) observer.event(line);
                else if (reports == 129) observer.event("Mode log truncated at 128 entries");
            }
        }
    }
    std::sort(choices.begin(), choices.end(), [](const Mode& a, const Mode& b) { return a.score < b.score; });
    return choices;
}

// Until a stream is opened, the probe owns the VS claim. uvc_stream_close
// stops transfers, waits for cancellation and releases the interface itself.
struct Stream {
    uvc_device_handle_t* device;
    int claimed = -1;
    uvc_stream_handle_t* handle = nullptr;
    ~Stream() {
        if (handle) uvc_stream_close(handle);
        else if (claimed >= 0) uvc_release_if(device, claimed);
    }
};

std::string capture(uvc_device_handle_t* dev, const Mode& mode, Observer& observer,
                    const Request& request, bool& retry) {
    auto frame = mode.frame;
    auto fmt = frame->parent;
    const auto iface = fmt->parent->bInterfaceNumber;
    const auto label = std::string(mode.name) + " " + dimensions(frame) + " interval(100ns)=" +
                       to_string(mode.interval) + " VS=" + to_string(iface);
    observer.event("Trying " + label);
    Stream stream{dev};
    auto rc = uvc_claim_if(dev, iface);
    if (rc != UVC_SUCCESS) return error("Claim", rc);
    stream.claimed = iface;

    uvc_stream_ctrl_t ctrl{};
    ctrl.bInterfaceNumber = iface;
    // GET_MAX is optional. As in libuvc, start with an empty probe if unsupported.
    if (uvc_query_stream_ctrl(dev, &ctrl, 1, UVC_GET_MAX) != UVC_SUCCESS) ctrl = {};
    if (observer.cancelled()) return "Stopped";
    ctrl.bInterfaceNumber = iface;
    ctrl.bmHint = 1;
    ctrl.bFormatIndex = fmt->bFormatIndex;
    ctrl.bFrameIndex = frame->bFrameIndex;
    ctrl.dwFrameInterval = mode.interval;
    rc = uvc_probe_stream_ctrl(dev, &ctrl);
    if (rc != UVC_SUCCESS) return error("Probe", rc);
    if (ctrl.bFormatIndex != fmt->bFormatIndex || ctrl.bFrameIndex != frame->bFrameIndex ||
        ctrl.dwFrameInterval != mode.interval)
        return "Camera changed the requested mode, interval(100ns)=" + to_string(ctrl.dwFrameInterval);
    // Bounds for the two libuvc frame buffers, polled copy and 16 USB transfers.
    if (!ctrl.dwMaxVideoFrameSize || ctrl.dwMaxVideoFrameSize > 16 * 1024 * 1024 ||
        !ctrl.dwMaxPayloadTransferSize || ctrl.dwMaxPayloadTransferSize > 1024 * 1024)
        return "Unsupported frame/payload limits: " + to_string(ctrl.dwMaxVideoFrameSize) +
               "/" + to_string(ctrl.dwMaxPayloadTransferSize);
    if (observer.cancelled()) return "Stopped";
    rc = uvc_stream_open_ctrl(dev, &stream.handle, &ctrl);
    if (rc != UVC_SUCCESS) return error("Commit", rc);
    if (observer.cancelled()) return "Stopped";
    // Never retry a partially applied configuration on another stream.
    if (request.ae != 0) retry = false;
    Controls usb(dev, fmt->parent, observer);
    Settings settings(usb, request, mode.interval, observer);
    auto failure = settings.apply();
    if (!failure.empty()) return failure;
    if (observer.cancelled()) return "Stopped";
    const bool primary = request.preview && !request.guide;
    const bool onePeriod = primary || settings.warmRestart();
    const auto streamOn = onePeriod ? observer.nowNs() : 0;
    rc = uvc_stream_start(stream.handle, nullptr, nullptr, 0);
    if (rc != UVC_SUCCESS) return error("Start", rc);
    observer.event("Streaming " + label);
    failure = settings.verify();
    if (!failure.empty()) return failure;
    const auto epoch = onePeriod ? streamOn : observer.nowNs();
    // A long manual setting can slow the camera without changing the negotiated period.
    const auto wait = onePeriod ? uvc_capture_wait_ns(mode.interval, request.experimental ? request.exposureUs : -1) :
                      request.experimental ? uvc_diag_preview_long_wait_ns(mode.interval, request.exposureUs)
                                           : uvc_diag_wait_ns(mode.interval, -1);
    const auto timeout = request.experimental ? uvc_diag_preview_long_timeout_ns(mode.interval, request.exposureUs)
                                              : uvc_diag_timeout_ns(mode.interval);
    if (wait < 0 || timeout <= wait) return "Invalid stream timing";
    const auto session = "session=" + to_string(request.session) + " " + label +
        (request.experimental ? " trialRequestUs=" + to_string(request.exposureUs) : "");
    const auto [transfer, matrix] = colorMatching(uvc_find_interface(dev->info->config, iface), *fmt);
    const auto configuration = session + "\n" + settings.summary() + "\nReadback epochNs=" + to_string(epoch) +
        " transfer=" + to_string(transfer) + " matrix=" + to_string(matrix);
    observer.event(session + " draining startup frames, waitNs=" + to_string(wait));
    constexpr int64_t second = 1000000000LL;
    int64_t lastValid = epoch, lastReport = epoch, previousNs = -1, firstNs = -1;
    uint32_t previousSeq = 0, discarded = 0;
    uint64_t valid = 0, rejected = 0, previousFingerprint = 0, repeats = 0;
    const auto convert = request.preview ? uvc_diag_preview_frame : uvc_diag_frame;
    const bool rgb = request.preview && request.rgb24 && mode.kind == UVC_DIAG_YUYV;
    std::unique_ptr<uint8_t[]> image;
    while (!observer.cancelled()) {
        uvc_frame_t* raw = nullptr;
        rc = uvc_stream_get_frame(stream.handle, &raw, 100000); // 100 ms cancellation poll
        const auto now = observer.nowNs();
        if (rc != UVC_SUCCESS && rc != UVC_ERROR_TIMEOUT) return error("Read", rc);
        if (now - lastValid >= timeout)
            return "No valid frame before timeout, rejected=" + to_string(rejected) +
                   " drained=" + to_string(discarded);
        if (!raw || rc == UVC_ERROR_TIMEOUT) continue;
        const auto bytes = static_cast<const uint8_t*>(raw->data);
        const bool matches = raw->frame_format == mode.format && raw->width == frame->wWidth &&
                             raw->height == frame->wHeight;
        size_t size = matches ? convert(mode.kind, raw->width, raw->height, raw->step,
                                        bytes, raw->data_bytes, nullptr, 0) : 0;
        if (!size) {
            if (++rejected == 1) observer.event("Rejected frame: bytes=" + to_string(raw->data_bytes) +
                                               " stride=" + to_string(raw->step));
            continue;
        }
        if (observer.cancelled()) break;
        // UvcCamera consumes the first valid primary frame as its discarded baseline.
        // Only subsequent frames can supply pixels, after a full sensor period.
        const bool baseline = primary && !valid;
        const auto freshness = onePeriod && !baseline
            ? uvc_capture_fresh(epoch, wait, previousNs, previousSeq, now, raw->sequence)
            : uvc_diag_fresh(epoch, baseline ? 0 : wait, discarded, previousNs, previousSeq, now, raw->sequence);
        if (freshness < 0) {
            if (++rejected == 1) observer.event("Stale frame sequence or receipt time");
            continue;
        }
        previousNs = now;
        previousSeq = raw->sequence;
        if (!freshness) {
            ++discarded;
            continue;
        }
        if (!valid || (primary && valid == 1) || now - lastReport >= 2 * second) {
            failure = settings.confirm();
            if (observer.cancelled()) return "Stopped";
            if (!failure.empty()) {
                observer.controls(settings.summary() + "\n" + failure);
                return failure;
            }
        }
        if (!request.preview) {
            // Byte repeats cannot establish whether integration was genuine.
            const auto fingerprint = uvc_diag_fingerprint(bytes, raw->data_bytes);
            if (valid && fingerprint == previousFingerprint) ++repeats;
            previousFingerprint = fingerprint;
        }
        lastValid = now;
        if (!valid) {
            firstNs = now;
            retry = false;
            if (request.preview) {
                if (!settings.publish(mode.id)) return "Preview configuration failed";
                if (observer.cancelled()) return "Stopped";
            }
        }
        if (!valid || request.preview) {
            const auto metadata = configuration + " drained=" + to_string(discarded) +
                " stride=" + to_string(raw->step) + " sourceBytes=" + to_string(raw->data_bytes) +
                "\nExposure is a control sample, integration time unverified.";
            // libuvc owns the latest frame until the next poll. Borrow the
            // validated JPEG prefix directly, and reuse one fixed-size output
            // for uncompressed pixels. JNI copies synchronously, with no queue.
            const auto* payload = bytes;
            if (mode.kind != UVC_DIAG_MJPEG) {
                if (rgb) size *= 3; // The validated preview size is one byte per pixel.
                if (!image) image = std::make_unique<uint8_t[]>(size);
                const bool ok = rgb
                    ? uvc_diag_rgb24(bytes, raw->data_bytes, raw->width, raw->height, raw->step,
                                     matrix, image.get(), size) == 1
                    : convert(mode.kind, raw->width, raw->height, raw->step,
                              bytes, raw->data_bytes, image.get(), size) == size;
                if (!ok) return "Frame conversion failed";
                payload = image.get();
            }
            if (!observer.snapshot(payload, size, mode.name, raw->width, raw->height,
                                   raw->sequence, now, metadata)) return "Snapshot failed";
            if (!request.preview) image.reset();
        }
        if (++valid == 1 || now - lastReport >= 2 * second) {
            lastReport = now;
            observer.event(session + " frames=" + to_string(valid) + " rejected=" + to_string(rejected) +
                           " drained=" + to_string(discarded) +
                           (request.preview ? "" : " repeatHints=" + to_string(repeats)) +
                           " seq=" + to_string(raw->sequence) + " bytes=" + to_string(raw->data_bytes) +
                           " stride=" + to_string(raw->step) +
                           (valid > 1 ? " meanPeriodUs=" + to_string(uvc_diag_mean_period_us(firstNs, now, valid)) : "") +
                           " receivedNs=" + to_string(now));
        }
    }
    return "Stopped";
}
} // namespace

std::string run(int fd, Observer& observer, const Request& request) {
    if (fd < 0) return "Invalid USB descriptor";
    if ((request.guide && !request.preview) ||
        (request.warmRestart && (!request.guide || request.modeId.empty() || request.ae != 1 ||
                                 request.gain < 0 || request.exposureUs <= 0 || request.rgb24)))
        return "Invalid guide restart";
    const auto slowValid = request.preview ? uvc_diag_preview_long_valid : uvc_diag_trial_valid;
    if (request.experimental && (request.ae != 1 || !slowValid(request.exposureUs)))
        return request.preview ? "Invalid long manual exposure"
                               : "Invalid experimental exposure. Choose manual 0.5 s or 1 s";
    if (request.ae < 0 || request.ae > 2 || request.exposureUs < -1 ||
        request.exposureUs == 0 || request.gain < -1 ||
        (request.ae != 1 && (request.exposureUs != -1 || request.gain != -1)))
        return "Invalid exposure or gain request";
    if (observer.cancelled()) return "Stopped";
    uvc_context_t* ctx = nullptr;
    auto rc = uvc_init(&ctx, nullptr);
    if (rc != UVC_SUCCESS) return error("Init", rc);
    std::unique_ptr<uvc_context_t, decltype(&uvc_exit)> context(ctx, uvc_exit);
    uvc_device_handle_t* handle = nullptr;
    rc = uvc_wrap(fd, ctx, &handle);
    if (rc != UVC_SUCCESS) return error("Open", rc);
    std::unique_ptr<uvc_device_handle_t, decltype(&uvc_close)> device(handle, uvc_close);
    observer.event("Opened USB camera");
    std::string result = "No supported MONO8, YUYV or MJPEG mode";
    bool retry = request.modeId.empty();
    for (const auto& mode : enumerate(handle, observer, request, result)) {
        if (observer.cancelled()) return "Stopped";
        if (!mode.frame) break;
        result = capture(handle, mode, observer, request, retry);
        if (!retry || observer.cancelled()) break;
        observer.event(result);
    }
    return result;
}
} // namespace indigo::uvc
