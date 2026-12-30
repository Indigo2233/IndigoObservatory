// Host test. Link the real uvc_transport.cpp and Rust static library. Only
// libusb/libuvc calls are simulated using the same headers as the Android build.
#include "uvc_transport.h"
#include "uvc_diagnostic.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <unistd.h>

#ifdef NDEBUG
#error This test requires active assertions.
#endif

extern "C" {
#include <libusb.h>
#include <libuvc/libuvc.h>
#include <libuvc/libuvc_internal.h>
}

struct libusb_context {};

namespace {
constexpr int VC = 2, VS = 4;
constexpr uint32_t interval = 625001; // Avoid an integer-fps round trip.
enum class Case { Capture, Iso, Cancel, Timeout, Truncated, Unplug, BadControl, Serial,
                  Output, WrongEndpoint, Interrupt, Changed, InitError, StartError, Manual, Auto,
                  Mismatch, Reset, NoGain, AutoOnly, Stale, CancelWrite, LateReset, Longer,
                  Clamp, Drift };

struct Camera : indigo::uvc::Observer {
    Case which;
    int fd;
    uvc_context_t context{};
    uvc_device_handle_t device{};
    uvc_device_info_t info{};
    libusb_config_descriptor config{};
    libusb_interface_descriptor alt[3]{};
    libusb_interface interfaces[2]{};
    libusb_endpoint_descriptor endpoint{};
    uvc_streaming_interface_t input{};
    uvc_format_desc_t format{};
    uvc_frame_desc_t desc{};
    uint32_t rates[3]{1, interval, 0};
    uvc_stream_handle_t stream{};
    uvc_frame_t frame{};
    uint8_t data[8]{11, 128, 22, 128, 33, 128, 44, 128};
    int64_t time = 0;
    int64_t firstReceipt = -1;
    uint32_t firstSequence = 0;
    int probes = 0, polls = 0, snapshots = 0;
    int unplugAfter = 5, frameEvery = 1, cancelPoll = -1;
    libusb_context usb{};
    bool claimed = false;
    std::string order, metadata, readback, modeId, lastReport;
    int ae = 2, exposure = 70, gain = 4, writes = 0, maxExposure = 2000;
    uint32_t expectedInterval = interval;
    bool streaming = false;
    uvc_input_terminal_t terminal{};
    uvc_processing_unit_t pu{};
    uint8_t descriptors[37] = {
        16, 0x24, 2, 4, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 1, 10,
        12, 0x24, 5, 5, 4, 0, 0, 2, 0, 2, 0, 0,
        9, 0x24, 3, 8, 1, 1, 0, 5, 0
    };

    Camera(Case scenario, int descriptor) : which(scenario), fd(descriptor) {
        device.info = &info;
        info.config = &config;
        config.bNumInterfaces = 2;
        config.interface = interfaces;
        for (int i = 0; i < 2; ++i) {
            interfaces[i].num_altsetting = 1;
            interfaces[i].altsetting = &alt[i];
            alt[i].bInterfaceNumber = i ? VS : VC;
            alt[i].bInterfaceClass = LIBUSB_CLASS_VIDEO;
            alt[i].bInterfaceSubClass = i ? UVC_SC_VIDEOSTREAMING : UVC_SC_VIDEOCONTROL;
        }
        if (which == Case::BadControl) alt[0].bInterfaceClass = LIBUSB_CLASS_COMM;
        if (which == Case::Serial) alt[1].bInterfaceClass = LIBUSB_CLASS_COMM;
        alt[1].bNumEndpoints = 1;
        alt[1].endpoint = &endpoint;
        endpoint.bEndpointAddress = which == Case::Output ? 0x03 : 0x83;
        endpoint.bmAttributes = which == Case::Interrupt ? LIBUSB_TRANSFER_TYPE_INTERRUPT : LIBUSB_TRANSFER_TYPE_BULK;
        endpoint.wMaxPacketSize = 512;
        if (which == Case::Iso) {
            interfaces[1].num_altsetting = 2;
            alt[2] = alt[1];
            alt[2].bAlternateSetting = 1;
            alt[1].bNumEndpoints = 0;
            alt[1].endpoint = nullptr;
            endpoint.bmAttributes = LIBUSB_TRANSFER_TYPE_ISOCHRONOUS;
        }
        info.ctrl_if.bInterfaceNumber = VC;
        if (which >= Case::Manual) {
            input.bTerminalLink = 8;
            alt[0].extra = descriptors;
            alt[0].extra_length = sizeof(descriptors);
            info.ctrl_if.input_term_descs = &terminal;
            terminal.bTerminalID = 4;
            terminal.wTerminalType = UVC_ITT_CAMERA;
            terminal.bmControls = 10;
            info.ctrl_if.processing_unit_descs = &pu;
            pu.bUnitID = 5;
            pu.bSourceID = 4;
            pu.bmControls = which == Case::NoGain ? 0 : 1 << 9;
            if (which == Case::Auto) ae = 1;
            if (which == Case::Longer) {
                rates[0] = interval;
                rates[1] = expectedInterval = 1000000;
            }
        }
        info.stream_ifs = &input;
        input.bInterfaceNumber = VS;
        input.bEndpointAddress = which == Case::WrongEndpoint ? 0x81 : endpoint.bEndpointAddress;
        input.format_descs = &format;
        format.parent = &input;
        format.bDescriptorSubtype = UVC_VS_FORMAT_UNCOMPRESSED;
        format.bBitsPerPixel = 16;
        format.bFormatIndex = 3;
        std::memcpy(format.fourccFormat, "YUY2", 4);
        format.frame_descs = &desc;
        desc.parent = &format;
        desc.bDescriptorSubtype = UVC_VS_FRAME_UNCOMPRESSED;
        desc.bFrameIndex = 5;
        desc.wWidth = desc.wHeight = 2;
        desc.bFrameIntervalType = 2;
        desc.intervals = rates;
        desc.dwMaxVideoFrameBufferSize = sizeof(data);
        frame.data = data;
        frame.data_bytes = which == Case::Truncated ? sizeof(data) - 1 : sizeof(data);
        frame.width = frame.height = 2;
        frame.step = 4;
        frame.frame_format = UVC_FRAME_FORMAT_YUYV;
    }

    int64_t nowNs() override { return time; }
    bool cancelled() override {
        return polls == cancelPoll || (which == Case::Cancel && polls == 1) ||
               (which == Case::CancelWrite && writes == 1);
    }
    void event(const std::string& message) override {
        if (message.find(" frames=") != std::string::npos) lastReport = message;
    }
    void mode(const std::string& id, const std::string&) override { modeId = id; }
    void controls(const std::string& details) override { readback = details; }
    bool snapshot(const uint8_t* bytes, size_t size, const char* fmt, int w, int h,
                  uint32_t sequence, int64_t receivedNs, const std::string& settings) override {
        ++snapshots;
        firstReceipt = receivedNs;
        firstSequence = sequence;
        metadata = settings;
        assert(snapshots == 1 && std::strcmp(fmt, "YUYV") == 0);
        assert(w == 2 && h == 2 && sequence >= 3 && receivedNs == time);
        assert(size == 16 && bytes[0] == 11 && bytes[3] == 255 && bytes[12] == 44);
        return true;
    }
};
Camera* camera;

// The control range extends past every advertised frame period. The transport
// must still negotiate one of the actual periods and tolerate slow delivery.
struct TrialCamera : Camera {
    explicit TrialCamera(int fd, Case scenario = Case::Manual, int maxRaw = 10000)
        : Camera(scenario, fd) {
        camera = this;
        maxExposure = maxRaw;
        rates[0] = interval;
        rates[1] = expectedInterval = 2000000;
        unplugAfter = 70;
    }
};

// Structural 2x2 JPEG fixture. Android independently decodes the saved still.
struct TrialJpegCamera : TrialCamera {
    uint8_t jpeg[28] = {
        0xff, 0xd8, 0xff, 0xc0, 0, 11, 8, 0, 2, 0, 2, 1, 1, 0x11, 0,
        0xff, 0xda, 0, 8, 1, 1, 0, 0, 63, 0, 0x3f, 0xff, 0xd9
    };
    explicit TrialJpegCamera(int fd) : TrialCamera(fd, Case::Manual, 5000) {
        rates[0] = 333333;
        rates[1] = expectedInterval = 666666;
        format.bDescriptorSubtype = UVC_VS_FORMAT_MJPEG;
        std::memcpy(format.fourccFormat, "MJPG", 4);
        desc.bDescriptorSubtype = UVC_VS_FRAME_MJPEG;
        desc.dwMaxVideoFrameBufferSize = sizeof(jpeg);
        frame.frame_format = UVC_FRAME_FORMAT_MJPEG;
        frame.data = jpeg;
        frame.data_bytes = sizeof(jpeg);
        frame.step = 0;
        frameEvery = 5;
    }
    bool snapshot(const uint8_t* bytes, size_t size, const char* fmt, int w, int h,
                  uint32_t sequence, int64_t receivedNs, const std::string& settings) override {
        ++snapshots;
        assert(snapshots == 1 && std::strcmp(fmt, "MJPEG") == 0 && w == 2 && h == 2);
        assert(sequence >= 3 && receivedNs >= 1500000000);
        assert(size == sizeof(jpeg) && std::memcmp(bytes, jpeg, size) == 0);
        metadata = settings;
        return true;
    }
};
struct PreviewJpegCamera : TrialJpegCamera {
    bool published = false;
    uint8_t padded[sizeof(jpeg) + 2]{};
    explicit PreviewJpegCamera(int fd) : TrialJpegCamera(fd) {
        expectedInterval = 333333;
        std::memcpy(padded, jpeg, sizeof(jpeg));
        desc.dwMaxVideoFrameBufferSize = sizeof(padded);
        frame.data = padded;
        frame.data_bytes = sizeof(padded);
        unplugAfter = 30;
    }
    bool configured(const std::string& id, int mode, const indigo::uvc::ControlValues& exp,
                    const indigo::uvc::ControlValues& gains, bool manual, bool automatic) override {
        assert(!published && !snapshots && mode == 1 && manual && automatic);
        assert(id == "4/3/5/MJPEG/2x2/" + std::to_string(expectedInterval) && exp[0] == 500000 && gains[0] == 0);
        published = true;
        return true;
    }
    bool snapshot(const uint8_t* bytes, size_t size, const char* fmt, int w, int h,
                  uint32_t sequence, int64_t receivedNs, const std::string& settings) override {
        assert(published && std::strcmp(fmt, "MJPEG") == 0 && w == 2 && h == 2);
        if (!snapshots) firstSequence = sequence;
        assert(sequence == firstSequence + snapshots && receivedNs == sequence * 500000000LL);
        assert(size == sizeof(jpeg) && std::memcmp(bytes, jpeg, size) == 0);
        assert(settings.find("stride=0 sourceBytes=" + std::to_string(frame.data_bytes)) != std::string::npos);
        assert(settings.find("current=500000") != std::string::npos);
        metadata = settings;
        frame.data_bytes = sizeof(jpeg); // Subsequent frames omit padding.
        ++snapshots;
        return true;
    }
};

struct PreviewCamera : Camera {
    using Values = indigo::uvc::ControlValues;
    int stopAfter = -1;
    uint32_t minimumSequence = 1;
    bool published = false;
    const uint8_t* expectedRgb = nullptr;
    PreviewCamera(int fd, Case scenario = Case::Manual) : Camera(scenario, fd) {
        camera = this;
        // The chosen rate need not be the last one sent to the mode picker.
        rates[0] = interval;
        rates[1] = 1000000;
    }
    bool cancelled() override {
        return (published && snapshots == stopAfter) || Camera::cancelled();
    }
    bool configured(const std::string& id, int mode, const Values& exp, const Values& gains,
                    bool manual, bool automatic) override {
        assert(streaming && !published && !snapshots && polls >= int(minimumSequence));
        published = true;
        assert(id == "4/3/5/YUYV/2x2/625001" && id != modeId);
        if (which == Case::Capture) {
            const Values missing{-1, -1, -1, -1, -1, 0};
            assert(!manual && !automatic && mode == -1 && exp == missing && gains == missing);
        } else {
            assert(mode == ae && automatic && manual == (which != Case::AutoOnly));
            const Values expectedExp{exposure * 100, 100, maxExposure * 100, 100, 1000, 1};
            const Values expectedGain{gain, 0, 100, 2, 10, 1};
            assert(exp == expectedExp && gains == expectedGain);
        }
        return true;
    }
    bool snapshot(const uint8_t* bytes, size_t size, const char* fmt, int w, int h,
                  uint32_t sequence, int64_t receivedNs, const std::string& settings) override {
        assert(published && !cancelled() && w == 2 && h == 2 && sequence >= minimumSequence);
        assert(sequence == frame.sequence && receivedNs == time);
        assert(settings.find("stride=" + std::to_string(frame.step) +
                             " sourceBytes=" + std::to_string(frame.data_bytes)) != std::string::npos);
        assert(settings.find("session=60") != std::string::npos);
        if (snapshots == 0) {
            firstSequence = sequence;
            firstReceipt = receivedNs;
            metadata = settings;
        } else {
            assert(sequence > firstSequence && receivedNs > firstReceipt && metadata == settings);
        }
        assert(std::strcmp(fmt, "YUYV") == 0);
        if (expectedRgb) {
            assert(size == 12 && std::memcmp(bytes, expectedRgb, size) == 0);
        } else {
            assert(size == 4 && bytes[0] == 11 + snapshots && bytes[1] == 22 && bytes[2] == 33 && bytes[3] == 44);
            ++data[0]; // Next poll reuses the same libuvc storage.
        }
        ++snapshots;
        return true;
    }
};
} // namespace

extern "C" {
int libusb_control_transfer(libusb_device_handle*, uint8_t, uint8_t request, uint16_t value,
                            uint16_t index, unsigned char* bytes, uint16_t width, unsigned timeout) {
    assert(camera->claimed && timeout == 1000 && (index & 255) == VC);
    const bool gain = (index >> 8) == 5;
    const bool ae = !gain && (value >> 8) == UVC_CT_AE_MODE_CONTROL;
    int& current = ae ? camera->ae : gain ? camera->gain : camera->exposure;
    int raw = 0;
    switch (request) {
        case UVC_GET_INFO: raw = ae || camera->ae == 1 ? 3 : 7; break;
        case UVC_GET_MIN: raw = gain ? 0 : 1; break;
        case UVC_GET_MAX: raw = gain ? 100 : camera->maxExposure; break;
        case UVC_GET_DEF: raw = ae ? 2 : 10; break;
        case UVC_GET_RES: raw = ae ? (camera->which == Case::AutoOnly ? 2 : 3) : gain ? 2 : 1; break;
        case UVC_GET_CUR: raw = current; break;
        case UVC_SET_CUR:
            assert(!camera->streaming && (ae || camera->ae == 1));
            ++camera->writes;
            current = bytes[0];
            if (width >= 2) current |= bytes[1] << 8;
            if (camera->which == Case::Mismatch && !ae) ++current;
            if (camera->which == Case::Clamp && !ae && !gain) current = 2000;
            return width;
        default: assert(false);
    }
    for (int i = 0; i < width; ++i) bytes[i] = static_cast<uint8_t>(raw >> (8 * i));
    return width;
}

int libusb_init_context(libusb_context** ctx, const libusb_init_option* options, int count) {
    assert(ctx == &camera->context.usb_ctx && !*ctx);
    assert(count == 1 && options[0].option == LIBUSB_OPTION_NO_DEVICE_DISCOVERY);
    if (camera->which == Case::InitError) return LIBUSB_ERROR_NO_MEM;
    *ctx = &camera->usb;
    return LIBUSB_SUCCESS;
}
uvc_error_t uvc_init(uvc_context_t** ctx, libusb_context* usb) {
    assert(!usb);
    const int rc = libusb_init(&camera->context.usb_ctx);
    if (rc != LIBUSB_SUCCESS) return static_cast<uvc_error_t>(rc);
    *ctx = &camera->context;
    camera->order += "init ";
    return UVC_SUCCESS;
}
void uvc_exit(uvc_context_t* ctx) {
    assert(ctx->usb_ctx == &camera->usb);
    ctx->usb_ctx = nullptr;
    camera->order += "exit";
}
uvc_error_t uvc_wrap(int fd, uvc_context_t* ctx, uvc_device_handle_t** dev) {
    assert(ctx == &camera->context && fd == camera->fd && fcntl(fd, F_GETFD) >= 0);
    camera->order += "wrap ";
    // uvc_wrap rejects a device lacking a VideoControl interface in uvc_scan_control.
    if (camera->alt[0].bInterfaceClass != LIBUSB_CLASS_VIDEO) return UVC_ERROR_INVALID_DEVICE;
    *dev = &camera->device;
    return UVC_SUCCESS;
}
void uvc_close(uvc_device_handle_t*) {
    assert(!camera->claimed);
    camera->order += "close ";
}
const libusb_interface* uvc_find_interface(const libusb_config_descriptor* config, int index) {
    for (int i = 0; i < config->bNumInterfaces; ++i) {
        if (config->interface[i].altsetting->bInterfaceNumber == index) return &config->interface[i];
    }
    return nullptr;
}
uvc_frame_format uvc_frame_format_for_guid(uint8_t guid[16]) {
    if (std::memcmp(guid, "MJPG", 4) == 0) return UVC_FRAME_FORMAT_MJPEG;
    if (std::memcmp(guid, "Y800", 4) == 0) return UVC_FRAME_FORMAT_GRAY8;
    return std::memcmp(guid, "YUY2", 4) == 0 ? UVC_FRAME_FORMAT_YUYV : UVC_FRAME_FORMAT_UNKNOWN;
}
uvc_error_t uvc_claim_if(uvc_device_handle_t*, int index) {
    assert(index == VS);
    camera->claimed = true;
    return UVC_SUCCESS;
}
uvc_error_t uvc_release_if(uvc_device_handle_t*, int index) {
    assert(index == VS && camera->claimed);
    camera->claimed = false;
    return UVC_SUCCESS;
}
uvc_error_t uvc_query_stream_ctrl(uvc_device_handle_t*, uvc_stream_ctrl_t* ctrl,
                                  uint8_t probe, uvc_req_code) {
    assert(camera->claimed && probe && ctrl->bInterfaceNumber == VS);
    return UVC_SUCCESS;
}
uvc_error_t uvc_probe_stream_ctrl(uvc_device_handle_t*, uvc_stream_ctrl_t* ctrl) {
    assert(camera->claimed && ctrl->bInterfaceNumber == VS);
    assert(ctrl->bFormatIndex == 3 && ctrl->bFrameIndex == 5 &&
           ctrl->dwFrameInterval == camera->expectedInterval);
    ++camera->probes;
    if (camera->which == Case::Changed) ++ctrl->dwFrameInterval;
    ctrl->dwMaxVideoFrameSize = camera->desc.dwMaxVideoFrameBufferSize;
    ctrl->dwMaxPayloadTransferSize = 512;
    return UVC_SUCCESS;
}
uvc_error_t uvc_stream_open_ctrl(uvc_device_handle_t*, uvc_stream_handle_t** stream,
                                 uvc_stream_ctrl_t* ctrl) {
    assert(ctrl->dwFrameInterval == camera->expectedInterval);
    *stream = &camera->stream;
    camera->order += "open ";
    return UVC_SUCCESS;
}
uvc_error_t uvc_stream_start(uvc_stream_handle_t*, uvc_frame_callback_t* callback, void*, uint8_t) {
    assert(!callback);
    camera->order += "start ";
    camera->streaming = true;
    if (camera->which == Case::Reset) camera->ae = 2;
    return camera->which == Case::StartError ? UVC_ERROR_IO : UVC_SUCCESS;
}
void uvc_stream_close(uvc_stream_handle_t*) {
    uvc_release_if(&camera->device, VS);
    camera->order += "stop ";
}
uvc_error_t uvc_stream_get_frame(uvc_stream_handle_t*, uvc_frame_t** frame, int32_t timeoutUs) {
    ++camera->polls;
    assert(timeoutUs > 0 && timeoutUs <= 100000 && camera->polls <= 200);
    camera->time += int64_t(timeoutUs) * 1000;
    *frame = nullptr;
    const bool capture = camera->which == Case::Capture || camera->which == Case::Iso ||
                         camera->which == Case::Manual || camera->which == Case::Auto ||
                         camera->which == Case::Longer;
    if (camera->which == Case::Unplug || (capture && camera->polls > camera->unplugAfter))
        return UVC_ERROR_NO_DEVICE;
    if (camera->which == Case::Timeout || camera->polls % camera->frameEvery != 0)
        return UVC_ERROR_TIMEOUT;
    if (camera->which == Case::LateReset && camera->polls == 2) ++camera->exposure;
    if (camera->which == Case::Drift && camera->snapshots && camera->polls > 2) camera->exposure = 2000;
    // In the cancellation case a complete frame arrives during stop. It must not be delivered.
    camera->frame.sequence = camera->which == Case::Stale ? 1 : camera->polls / camera->frameEvery;
    *frame = &camera->frame;
    return UVC_SUCCESS;
}
const char* uvc_strerror(uvc_error_t) { return "simulated"; }
decltype(libusb_control_transfer) __wrap_libusb_control_transfer;
int __real_libusb_control_transfer(libusb_device_handle*, uint8_t, uint8_t, uint16_t, uint16_t,
                                   unsigned char*, uint16_t, unsigned int timeout) {
    assert(timeout > 0 && timeout <= 1000);
    return 4;
}
}

static void checkPreviewModes(int fd) {
    // Stop at STREAMON. The probe and commit stubs check the exact interval.
    for (bool guide : {false, true}) {
        for (bool continuous : {false, true}) {
            for (bool manual : {false, true}) {
                PreviewCamera current(fd, Case::StartError);
                current.rates[1] = 333333;
                if (continuous) {
                    current.desc.intervals = nullptr;
                    current.desc.bFrameIntervalType = 0;
                    current.desc.dwMinFrameInterval = 333333;
                    current.desc.dwMaxFrameInterval = current.desc.dwDefaultFrameInterval = interval;
                    current.desc.dwFrameIntervalStep = interval - 333333;
                }
                current.expectedInterval = manual ? interval : 333333;
                indigo::uvc::Request request{manual ? "4/3/5/YUYV/2x2/625001" : ""};
                request.preview = true;
                request.guide = guide;
                assert(indigo::uvc::run(fd, current, request).find("Start") == 0 && current.probes == 1);
            }
        }
    }
}

static void checkGuide(int fd) {
    using indigo::uvc::Request;
    using indigo::uvc::run;
    {
        PreviewJpegCamera current(fd);
        const Request guide{"", 1, 500000, 0, 60, true, true, false, true};
        assert(run(fd, current, guide).find("Read") == 0);
        assert(current.published && current.firstSequence == 3 && current.snapshots == 4);
    }
    const Request warm{"4/3/5/YUYV/2x2/625001", 1, 500000, 4, 60, true, true, false, true, true};
    for (bool same : {true, false}) {
        PreviewCamera current(fd);
        current.ae = 1;
        current.maxExposure = 10000;
        current.exposure = same ? 5000 : 100;
        current.frameEvery = 5;
        current.unplugAfter = 20;
        current.stopAfter = 1;
        current.minimumSequence = same ? 1 : 3;
        assert(run(fd, current, warm) == "Stopped");
        assert(current.firstSequence == current.minimumSequence && current.writes == (same ? 0 : 2));
        assert(current.firstReceipt == (same ? 500000000 : 1500000000));
    }
    for (auto scenario : {Case::Manual, Case::Reset, Case::LateReset}) {
        PreviewCamera current(fd, scenario);
        current.ae = 1;
        current.maxExposure = current.exposure = 5000;
        current.stopAfter = 1;
        const auto result = run(fd, current, warm);
        if (scenario == Case::Manual) {
            // Early packets must not shorten the integration window.
            assert(result == "Stopped" && current.firstReceipt == 500000000 && current.firstSequence == 5);
        } else {
            assert(!current.published && !current.snapshots && result != "Stopped");
        }
    }
}

static void checkPreview(int fd) {
    using indigo::uvc::Request;
    using indigo::uvc::run;
    const Request keep{"", 0, -1, -1, 60, false, true};
    Request rgb = keep;
    rgb.rgb24 = true;
    const Request manual{"4/3/5/YUYV/2x2/625001", 1, 10025, 7, 60, false, true};
    for (auto scenario : {Case::Manual, Case::Capture, Case::AutoOnly}) {
        PreviewCamera current(fd, scenario);
        current.stopAfter = 3;
        assert(run(fd, current, keep) == "Stopped");
        // Hand the first good frame to UvcCamera as its single discarded baseline.
        assert(current.snapshots == 3 && !current.writes && current.firstSequence == 1 && current.polls == 3);
        assert(current.metadata.find(" transfer=0 matrix=0 ") != std::string::npos);
        assert(current.order == "init wrap open start stop close exit");
    }
    for (bool bt709 : {false, true}) {
        PreviewCamera current(fd);
        const uint8_t vs[]{4, 0x24, UVC_VS_FORMAT_UNCOMPRESSED, 3, 6, 0x24, UVC_VS_COLORFORMAT, 1, 1, 1};
        if (bt709) {
            current.alt[1].extra = vs;
            current.alt[1].extra_length = sizeof vs;
        }
        // YUYV red then blue. Ignore padding, including absent final row padding.
        uint8_t padded[]{81, 90, 82, 240, 99, 99, 41, 240, 42, 110};
        current.frame.data = padded;
        current.frame.step = 6;
        current.desc.dwMaxVideoFrameBufferSize = current.frame.data_bytes = sizeof padded;
        const uint8_t rec601[]{254, 0, 0, 255, 1, 0, 0, 0, 255, 2, 1, 255};
        const uint8_t rec709[]{255, 24, 0, 255, 25, 0, 0, 15, 255, 0, 16, 255};
        current.expectedRgb = bt709 ? rec709 : rec601;
        current.stopAfter = 2;
        assert(run(fd, current, rgb) == "Stopped" && current.snapshots == 2);
    }
    {
        PreviewCamera current(fd, Case::Truncated);
        assert(run(fd, current, rgb).find("No valid frame") == 0 && !current.published);
    }
    {
        PreviewCamera current(fd);
        std::memcpy(current.format.fourccFormat, "Y800", 4);
        current.format.bBitsPerPixel = 8;
        assert(run(fd, current, rgb).find("RGB24 requires") == 0 && !current.probes && !current.writes);
    }
    {
        // Compact VS descriptor fixtures. Only the selected format's color
        // descriptor applies, even when another follows on the same interface.
        uint8_t vs[]{
            4, 0x24, UVC_VS_FORMAT_UNCOMPRESSED, 3,
            4, 0x24, UVC_VS_FRAME_UNCOMPRESSED, 5,
            6, 0x24, UVC_VS_COLORFORMAT, 1, 1, 4,
            4, 0x24, UVC_VS_FORMAT_MJPEG, 4,
            6, 0x24, UVC_VS_COLORFORMAT, 1, 7, 1
        };
        auto check = [&](int length, const char* expected) {
            PreviewCamera current(fd);
            current.alt[1].extra = vs;
            current.alt[1].extra_length = length;
            current.stopAfter = 2;
            assert(run(fd, current, keep) == "Stopped");
            assert(current.metadata.find(expected) != std::string::npos);
        };
        check(sizeof vs, " transfer=1 matrix=4 ");
        check(13, " transfer=0 matrix=0 "); // Truncated descriptor.
        vs[12] = 8;
        vs[13] = 6;
        check(sizeof vs, " transfer=0 matrix=0 "); // Reserved codes.
        vs[8] = 0;
        check(sizeof vs, " transfer=0 matrix=0 "); // Invalid bLength.
        vs[8] = 6;
        vs[10] = UVC_VS_STILL_IMAGE_FRAME;
        check(sizeof vs, " transfer=0 matrix=0 "); // No color before the next format.
    }
    {
        PreviewCamera probe(fd);
        probe.stopAfter = 0; // Probe cancelled during configured() suppresses the first frame.
        assert(run(fd, probe, keep) == "Stopped" && probe.published && !probe.snapshots);
        assert(probe.polls == 1 && probe.order == "init wrap open start stop close exit");
    }
    {
        PreviewCamera current(fd);
        assert(run(fd, current, manual).find("Read") == 0); // Unplug mid-preview.
        assert(current.snapshots == 5 && current.exposure == 100 && current.gain == 8);
        assert(current.metadata.find("current=10000") != std::string::npos);
        assert(current.order == "init wrap open start stop close exit");
    }
    for (bool rgb24 : {false, true}) {
        PreviewJpegCamera current(fd);
        const uint8_t vs[]{
            4, 0x24, UVC_VS_FORMAT_MJPEG, 2,
            6, 0x24, UVC_VS_COLORFORMAT, 1, 1, 4,
            4, 0x24, UVC_VS_FORMAT_MJPEG, 3,
            6, 0x24, UVC_VS_COLORFORMAT, 1, 7, 1
        };
        current.endpoint.extra = vs;
        current.endpoint.extra_length = sizeof vs;
        const Request trial{"", 1, 500000, 0, 60, true, true, rgb24};
        assert(run(fd, current, trial).find("Read") == 0);
        assert(current.metadata.find(" transfer=7 matrix=1 ") != std::string::npos);
        assert(current.firstSequence == 1 && current.snapshots == 6 && current.order == "init wrap open start stop close exit");
    }
    for (int total : {250000, 750000, 1000000, 1000001, 1500000, 2000000, 2000001}) {
        PreviewCamera current(fd);
        current.maxExposure = 10000;
        current.unplugAfter = 80;
        current.stopAfter = 2;
        const auto plan = uvc_diag_exposure_plan(total, 100, 1000000, 100, 625001, 60000);
        assert(plan.hardware_us == (total > 1000000 ? 1000000 : total));
        assert(plan.applied_us == plan.hardware_us * plan.frames);
        assert(plan.frames == (total + 999999) / 1000000 && plan.over_interval == 1);
        Request slow = manual;
        slow.exposureUs = plan.hardware_us;
        slow.experimental = plan.over_interval;
        current.frameEvery = (plan.hardware_us + 99999) / 100000;
        assert(run(fd, current, slow) == "Stopped");
        assert(current.snapshots == 2 && current.exposure * 100 == plan.hardware_us);
        assert(current.firstSequence == 1 && current.firstReceipt == current.frameEvery * 100000000LL);
        assert(current.polls == 2 * current.frameEvery);
    }
    {
        // Stale packets arriving before one full period must not join the baseline.
        PreviewCamera current(fd);
        current.maxExposure = 10000;
        current.cancelPoll = 5;
        const Request slow{"4/3/5/YUYV/2x2/625001", 1, 500000, 0, 60, true, true};
        assert(run(fd, current, slow) == "Stopped");
        assert(current.firstSequence == 1 && current.snapshots == 1);
    }
    {
        PreviewCamera current(fd, Case::Clamp);
        current.maxExposure = 10000;
        const Request slow{"4/3/5/YUYV/2x2/625001", 1, 750000, 0, 60, true, true};
        assert(run(fd, current, slow).find("mismatch") != std::string::npos);
        assert(!current.streaming && !current.published && !current.snapshots);
    }
    for (auto scenario : {Case::Mismatch, Case::Reset, Case::LateReset, Case::Stale, Case::Drift}) {
        PreviewCamera current(fd, scenario);
        const auto result = run(fd, current, manual);
        if (scenario == Case::Stale || scenario == Case::LateReset) {
            // The first raw frame is only a baseline. Neither fault may deliver the second.
            assert(current.snapshots == 1 && current.firstSequence == 1);
            assert(result.find(scenario == Case::Stale ? "No valid frame" : "Exposure readback changed") == 0);
        } else if (scenario == Case::Drift) {
            assert(current.snapshots > 1 && result.find("Exposure readback changed") == 0);
            assert(current.metadata.find("current=10000") != std::string::npos);
        } else assert(!current.published && !current.snapshots);
        assert(current.order.find("stop close exit") != std::string::npos);
    }
    assert(fcntl(fd, F_GETFD) >= 0);
}

static void checkLongExposure(int fd) {
    using indigo::uvc::Request;
    using indigo::uvc::run;
    const Request half{"", 1, 500000, -1, 50, true};
    const Request full{"", 1, 1000000, -1, 51, true};
    for (bool automatic : {true, false}) {
        TrialJpegCamera current(fd);
        Request jpeg = half;
        jpeg.gain = 0;
        if (!automatic) {
            jpeg.modeId = "4/3/5/MJPEG/2x2/333333";
            current.expectedInterval = 333333;
        }
        const auto result = run(fd, current, jpeg);
        assert(result.find("Read") == 0 && current.exposure == 5000 && current.gain == 0);
        assert(current.snapshots == 1 && current.metadata.find("Exposure confirmed") != std::string::npos);
        assert(current.metadata.find("interval(100ns)=" + std::to_string(current.expectedInterval)) != std::string::npos);
        assert(current.lastReport.find("meanPeriodUs=500000") != std::string::npos);
    }
    for (const auto& request : {half, full}) {
        TrialCamera current(fd, Case::Manual, request.exposureUs == 500000 ? 5000 : 10000);
        // One device continues delivering at the advertised cadence, the
        // other delivers only once per second. Neither proves integration.
        current.frameEvery = request.exposureUs == 500000 ? 2 : 10;
        const auto result = run(fd, current, request);
        assert(result.find("Read") == 0 && current.order == "init wrap open start stop close exit");
        assert(current.probes == 1 && current.snapshots == 1 && current.firstSequence >= 3);
        assert(current.firstReceipt >= request.exposureUs * 3000);
        assert(current.ae == 1 && current.exposure == request.exposureUs / 100);
        assert(current.writes == 2 && current.gain == 4);
        assert(current.metadata.find("Experimental") != std::string::npos);
        assert(current.metadata.find("integration") != std::string::npos);
        assert(current.metadata.find("interval(100ns)=2000000") != std::string::npos);
        assert(current.metadata.find("current=" + std::to_string(request.exposureUs)) != std::string::npos);
        assert(current.lastReport.find("repeatHints=") != std::string::npos);
        assert(current.lastReport.find("repeatHints=0") == std::string::npos);
        assert(current.lastReport.find("trialRequestUs=" + std::to_string(request.exposureUs)) != std::string::npos);
        assert(current.lastReport.find("meanPeriodUs=" + std::to_string(current.frameEvery * 100000)) != std::string::npos);
    }

    // No trial behavior leaks into ordinary starts, even on a capable device.
    for (const auto& invalid : {
            Request{"", 1, 500000, -1, 52}, Request{"", 1, 1000000, -1, 53},
            Request{"", 0, -1, -1, 54, true}, Request{"", 2, -1, -1, 55, true},
            Request{"", 1, -1, -1, 56, true}, Request{"", 1, 250000, -1, 57, true},
            Request{"", 1, 500001, -1, 58, true}}) {
        TrialCamera current(fd);
        const auto result = run(fd, current, invalid);
        assert(!result.empty() && !current.probes && !current.writes && !current.snapshots);
    }
    {
        TrialCamera limited(fd, Case::Manual, 5000);
        const auto result = run(fd, limited, full);
        assert(result.find("range") != std::string::npos);
        assert(!limited.writes && limited.ae == 2 && !limited.streaming && !limited.snapshots);
    }
    {
        TrialCamera clamped(fd, Case::Clamp);
        const auto result = run(fd, clamped, half);
        assert(result.find("mismatch") != std::string::npos);
        assert(clamped.exposure == 2000 && !clamped.streaming && !clamped.snapshots);
    }
    for (auto scenario : {Case::Reset, Case::LateReset, Case::Drift}) {
        TrialCamera current(fd, scenario);
        const auto result = run(fd, current, full);
        assert(current.order == "init wrap open start stop close exit");
        assert(result.find(scenario == Case::Reset ? "AE changed" : "Exposure readback changed") == 0);
        // A reset during startup must prevent delivery. A later drift must
        // terminate the stream without relabeling the original snapshot.
        assert(current.snapshots == (scenario == Case::Drift ? 1 : 0));
        if (scenario == Case::Drift)
            assert(current.metadata.find("current=1000000") != std::string::npos);
    }
    for (auto scenario : {Case::Stale, Case::Manual}) {
        TrialCamera current(fd, scenario);
        current.unplugAfter = 200;
        if (scenario == Case::Manual) current.frameEvery = 201; // No frames.
        const auto result = run(fd, current, full);
        assert(result.find("No valid frame") == 0 && !current.snapshots);
        assert(current.time >= 10000000000LL && current.time <= 20000000000LL);
        assert(current.order == "init wrap open start stop close exit");
    }
    {
        TrialCamera current(fd);
        current.cancelPoll = 7; // Stop during the extended drain.
        const auto result = run(fd, current, full);
        assert(result == "Stopped" && !current.snapshots && current.polls == 7);
        assert(current.order == "init wrap open start stop close exit");
    }
    assert(fcntl(fd, F_GETFD) >= 0);
}

int main() {
    // Check native and burst ABI, including the 100 ns interval and MONO16 byte order.
    const auto plan = uvc_diag_exposure_plan(2000000, 100, 100000, 100, 2000000, 60000);
    assert(plan.frames == 20 && plan.hardware_us == 100000 && plan.applied_us == 2000000 && !plan.over_interval);
    assert(uvc_diag_exposure_plan(2000000, 100, 100000, 100, 2000000, 4000).frames == 0);
    assert(uvc_diag_exposure_plan(2000001, 100, 100000, 100, 2000000, 60000).frames == 21);
    uint8_t sum[8]{};
    int64_t history[121]{};
    const uint8_t baseline[]{0, 0}, first[]{255, 8}, second[]{255, 9};
    auto add = [&](int accepted, const uint8_t* frame) {
        return uvc_diag_burst_add(sum, sizeof sum, history, 121, accepted, frame, 2, 2, 1, 6);
    };
    assert(add(-1, baseline) == 1 && add(0, first) == 1);
    assert(add(1, baseline) == 0 && add(1, second) == 1);
    const uint8_t expected[]{0xff, 0xff, 0x11, 0x11}; // Saturated white and 17 * 257.
    assert(uvc_diag_burst_finish_size(2, 2, 1) == sizeof expected);
    assert(uvc_diag_burst_finish_chunk(sum, sizeof sum, 2) == 1);
    assert(std::memcmp(sum, expected, sizeof expected) == 0);
    uint8_t native[4]{};
    const uint8_t gray[]{0, 100};
    assert(uvc_diag_linear_frame(gray, sizeof gray, native, 2, 1, 7) == 1);
    const int sample = native[2] | (native[3] << 8);
    assert(native[0] == 0 && native[1] == 0 && sample >= 8351 && sample <= 8352);

    uint8_t buf[8]{};
    assert(__wrap_libusb_control_transfer(nullptr, 0xa1, 0, 0, 0, buf, 8, 0) == LIBUSB_ERROR_IO);
    assert(__wrap_libusb_control_transfer(nullptr, 0x21, 0, 0, 0, buf, 4, 0) == 4);

    const int fd = open("/dev/null", O_RDONLY);
    assert(fd >= 0);
    for (auto scenario : {Case::Capture, Case::Iso, Case::Cancel, Case::Timeout, Case::Truncated, Case::Unplug,
                          Case::BadControl, Case::Serial, Case::Output, Case::WrongEndpoint, Case::Interrupt,
                          Case::Changed, Case::InitError, Case::StartError}) {
        Camera current(scenario, fd);
        camera = &current;
        const std::string result = indigo::uvc::run(fd, current, {});
        assert(fcntl(fd, F_GETFD) >= 0);
        const bool delivered = scenario == Case::Capture || scenario == Case::Iso;
        assert(current.snapshots == (delivered ? 1 : 0));
        if (delivered) assert(current.firstSequence == 3);
        if (scenario == Case::InitError) {
            assert(result.find("Init:") == 0 && current.order.empty() && !current.context.usb_ctx);
        } else if (scenario == Case::BadControl) {
            assert(!current.probes && current.order == "init wrap exit");
        } else if (scenario == Case::Serial || scenario == Case::Output ||
                   scenario == Case::WrongEndpoint || scenario == Case::Interrupt) {
            assert(!current.probes && current.order == "init wrap close exit");
        } else if (scenario == Case::Changed) {
            assert(current.probes == 1 && current.order == "init wrap close exit");
        } else {
            assert(current.probes == 1 && current.order == "init wrap open start stop close exit");
            if (scenario == Case::Cancel) assert(current.polls == 1 && result == "Stopped");
            if (scenario == Case::Unplug) assert(current.polls == 1 && result.find("Read") == 0);
            if (delivered) assert(current.polls == 6);
            if (scenario == Case::StartError) assert(current.polls == 0);
            if (scenario == Case::Timeout || scenario == Case::Truncated) {
                assert(current.time == 6000000000 && result.find("No valid frame") == 0);
            }
        }
    }
    const std::string selected = "4/3/5/YUYV/2x2/625001";
    for (auto scenario : {Case::Manual, Case::Auto, Case::Mismatch, Case::Reset, Case::NoGain,
                          Case::AutoOnly, Case::Stale, Case::CancelWrite, Case::LateReset}) {
        Camera current(scenario, fd);
        camera = &current;
        indigo::uvc::Request request{selected, 1, 10025, 7, 42};
        if (scenario == Case::Auto) request = {selected, 2, -1, -1, 42};
        auto result = indigo::uvc::run(fd, current, request);
        assert(current.modeId == selected && fcntl(fd, F_GETFD) >= 0);
        assert(current.order.find("stop close exit") != std::string::npos);
        if (scenario == Case::Manual || scenario == Case::Auto) {
            assert(current.snapshots == 1 && current.metadata.find("session=42") != std::string::npos);
            assert(current.firstSequence == 3 && current.metadata.find("Experimental") == std::string::npos);
            assert(current.metadata.find("drained=2") != std::string::npos);
            if (scenario == Case::Manual) {
                assert(current.writes == 3 && current.exposure == 100 && current.gain == 8);
                assert(current.metadata.find("current=10000") != std::string::npos);
                assert(current.readback.find("Gain rounded") != std::string::npos);
            } else assert(current.writes == 1 && current.ae == 2);
        } else {
            assert(current.snapshots == 0);
            if (scenario == Case::Mismatch) assert(result.find("readback mismatch") != std::string::npos);
            if (scenario == Case::Reset) assert(current.streaming && result.find("AE changed") == 0);
            if (scenario == Case::NoGain) assert(current.writes == 1 && result.find("Gain unavailable") == 0);
            if (scenario == Case::AutoOnly) assert(!current.writes && result.find("unsupported") != std::string::npos);
            if (scenario == Case::Stale) assert(result.find("No valid frame") == 0 && current.polls == 60);
            if (scenario == Case::CancelWrite) assert(current.writes == 1 && result == "Stopped");
            if (scenario == Case::LateReset) assert(current.polls == 3 && result.find("Exposure readback changed") == 0);
        }
    }
    // Automatic selection renegotiates a slower advertised interval that fits
    // the request. An explicit short mode below must instead be rejected.
    {
        Camera current(Case::Longer, fd);
        camera = &current;
        auto result = indigo::uvc::run(fd, current, {"", 1, 100000, -1, 45});
        assert(result.find("Read") == 0 && current.snapshots == 1 && current.exposure == 1000);
        assert(current.firstSequence == 3);
        assert(current.metadata.find("interval(100ns)=1000000") != std::string::npos);
        assert(current.metadata.find("Exposure confirmed") != std::string::npos);
        assert(current.writes == 2 && current.gain == 4);
    }
    for (const auto& request : {indigo::uvc::Request{"old mode", 1, 10000, -1, 43},
                                indigo::uvc::Request{selected, 1, 100000, -1, 44}}) {
        Camera current(Case::Manual, fd);
        camera = &current;
        auto result = indigo::uvc::run(fd, current, request);
        assert(!current.probes && !current.writes && !current.snapshots);
        assert(result.find("no longer advertised") != std::string::npos ||
               result.find("No matching interval") == 0);
    }
    checkLongExposure(fd);
    checkPreviewModes(fd);
    checkGuide(fd);
    checkPreview(fd);
    close(fd);
    std::puts("UVC simulated transport checks passed");
    return 0;
}
