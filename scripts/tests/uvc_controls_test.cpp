// Exercise real VC routing and byte-level queries with a fake USB endpoint.
#include "uvc_controls.h"
#include "uvc_transport.h"
#include <cassert>
#include <cstdio>
#include <vector>

#ifdef NDEBUG
#error This test requires active assertions.
#endif

extern "C" {
#include <libusb.h>
#include <libuvc/libuvc.h>
#include <libuvc/libuvc_internal.h>
}

namespace {
using namespace indigo::uvc;

struct Reader : Observer {
    bool stopped = false;
    bool cancelled() override { return stopped; }
    void event(const std::string&) override {}
    void mode(const std::string&, const std::string&) override {}
    void controls(const std::string&) override {}
    bool snapshot(const uint8_t*, size_t, const char*, int, int, uint32_t, int64_t,
                  const std::string&) override {
        assert(false);
        return false;
    }
    int64_t nowNs() override { return 0; }
};

struct Camera {
    Reader observer;
    uvc_device_handle device{};
    uvc_device_info_t info{};
    uvc_streaming_interface_t stream{};
    libusb_config_descriptor config{};
    libusb_interface iface{};
    libusb_interface_descriptor ctrl{};
    uvc_input_terminal_t other{}, terminal{};
    uvc_processing_unit_t pu{};
    // Interface 6, output 8 -> extension 7 -> PU 5 -> camera 4.
    // Camera 1 appears before camera 4 but does not feed the chosen stream.
    uint8_t descriptors[79] = {
        16, 0x24, 2, 1, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 1, 10,
        16, 0x24, 2, 4, 1, 2, 0, 0, 0, 0, 0, 0, 0, 0, 1, 10,
        12, 0x24, 5, 5, 4, 0, 0, 2, 0, 2, 0, 0,
        26, 0x24, 6, 7, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
        1, 1, 5, 1, 1, 0,
        9, 0x24, 3, 8, 1, 1, 0, 7, 0
    };

    Camera() {
        device.info = &info;
        info.config = &config;
        config.interface = &iface;
        config.bNumInterfaces = 1;
        iface.altsetting = &ctrl;
        iface.num_altsetting = 1;
        ctrl.bInterfaceNumber = info.ctrl_if.bInterfaceNumber = 6;
        ctrl.bInterfaceClass = LIBUSB_CLASS_VIDEO;
        ctrl.bInterfaceSubClass = UVC_SC_VIDEOCONTROL;
        ctrl.extra = descriptors;
        ctrl.extra_length = sizeof(descriptors);
        stream.bTerminalLink = 8;
        info.ctrl_if.input_term_descs = &other;
        other.bTerminalID = 1;
        other.next = &terminal;
        terminal.bTerminalID = 4;
        terminal.wTerminalType = UVC_ITT_CAMERA;
        terminal.bmControls = 10;
        info.ctrl_if.processing_unit_descs = &pu;
        pu.bUnitID = 5;
        pu.bSourceID = 4;
        pu.bmControls = 1 << 9;
    }

    Controls controls() { return Controls(&device, &stream, observer); }
};

struct Transfer {
    uint8_t request;
    uint16_t selector, index, length;
    uint32_t raw;
    int result = 0;  // 0 means full length
};
std::vector<Transfer> expected;
} // namespace

extern "C" int libusb_control_transfer(libusb_device_handle*, uint8_t type, uint8_t request,
                                       uint16_t value, uint16_t index, unsigned char* data,
                                       uint16_t length, unsigned timeout) {
    assert(!expected.empty() && timeout > 0 && timeout <= 1000);
    auto next = expected.front();
    expected.erase(expected.begin());
    assert(next.request == request && next.length == length && next.index == index);
    assert(next.selector == value && type == (request == UVC_SET_CUR ? 0x21 : 0xa1));
    for (int i = 0; i < length; ++i) {
        uint8_t byte = next.raw >> (8 * i);
        if (request == UVC_SET_CUR) assert(data[i] == byte);
        else data[i] = byte;
    }
    return next.result ? next.result : length;
}

int main() {
    Camera camera;
    auto controls = camera.controls();
    constexpr uint16_t ct = 0x0406, pu = 0x0506, ae = 0x0200, exposure = 0x0400, gain = 0x0400;
    expected = {
        {UVC_GET_INFO, ae, ct, 1, 3}, {UVC_GET_RES, ae, ct, 1, 9},
        {UVC_GET_DEF, ae, ct, 1, 8}, {UVC_GET_CUR, ae, ct, 1, 8},
        {UVC_GET_INFO, exposure, ct, 1, 7}, {UVC_GET_MIN, exposure, ct, 4, 1},
        {UVC_GET_MAX, exposure, ct, 4, 0xf0010203}, {UVC_GET_RES, exposure, ct, 4, 10},
        {UVC_GET_DEF, exposure, ct, 4, 120}, {UVC_GET_CUR, exposure, ct, 4, 0x123456},
        {UVC_GET_INFO, gain, pu, 1, 3}, {UVC_GET_MIN, gain, pu, 2, 5},
        {UVC_GET_MAX, gain, pu, 2, 65535}, {UVC_GET_RES, gain, pu, 2, 1, LIBUSB_ERROR_PIPE},
        {UVC_GET_DEF, gain, pu, 2, 50}, {UVC_GET_CUR, gain, pu, 2, 0xffee}
    };
    auto a = controls.query(Control::Ae);
    assert(a.advertised && a.writable() && a.step == 9 && a.current == 8 && a.def == 8);
    assert(a.min == -1 && a.max == -1 && a.error.empty());
    auto e = controls.query(Control::Exposure);
    assert(e.disabled() && !e.writable() && e.min == 1 && e.max == 0xf0010203 && e.step == 10);
    assert(e.current == 0x123456 && e.def == 120);
    auto g = controls.query(Control::Gain);
    assert(g.writable() && g.min == 5 && g.max == 65535 && g.current == 0xffee && g.step == -1);
    assert(g.error.find("GET_RES") != std::string::npos && expected.empty());

    // Re-read the flags before each SET, including after a successful AE change.
    expected = {
        {UVC_GET_INFO, exposure, ct, 1, 7},
        {UVC_GET_INFO, ae, ct, 1, 3}, {UVC_SET_CUR, ae, ct, 1, 1},
        {UVC_GET_CUR, ae, ct, 1, 1},
        {UVC_GET_INFO, exposure, ct, 1, 3}, {UVC_SET_CUR, exposure, ct, 4, 0x12345678},
        {UVC_GET_CUR, exposure, ct, 4, 0x12345000},
        {UVC_GET_INFO, gain, pu, 1, 3}, {UVC_SET_CUR, gain, pu, 2, 0xabcd}
    };
    assert(!controls.write(Control::Exposure, 10).empty());
    assert(controls.write(Control::Ae, 1).empty());
    std::string error;
    assert(controls.current(Control::Ae, error) == 1 && error.empty());
    assert(controls.write(Control::Exposure, 0x12345678).empty());
    assert(controls.current(Control::Exposure, error) == 0x12345000);
    assert(controls.write(Control::Gain, 0xabcd).empty() && expected.empty());

    expected = {
        {UVC_GET_INFO, gain, pu, 1, 1},
        {UVC_GET_INFO, gain, pu, 1, 3},
        {UVC_GET_INFO, gain, pu, 1, 3}, {UVC_SET_CUR, gain, pu, 2, 100, 1},
        {UVC_GET_CUR, exposure, ct, 4, 100, 2},
        {UVC_GET_INFO, ae, ct, 1, 0, LIBUSB_ERROR_NO_DEVICE}
    };
    assert(!controls.write(Control::Gain, 5).empty());
    assert(!controls.write(Control::Gain, 65536).empty());
    assert(!controls.write(Control::Gain, 100).empty());
    assert(controls.current(Control::Exposure, error) == -1 && !error.empty());
    a = controls.query(Control::Ae);
    assert(a.advertised && a.info == -1 && !a.writable() && !a.error.empty() && expected.empty());

    // No I/O is permitted after cancellation or through an ambiguous VC path.
    camera.observer.stopped = true;
    assert(controls.current(Control::Gain, error) == -1 && !error.empty());
    camera.observer.stopped = false;
    camera.pu.bmControls = 1 << 3; // D3 means something else on a PU.
    const auto unsupported = camera.controls().query(Control::Gain);
    assert(!unsupported.advertised && unsupported.error == "Unsupported control");
    camera.descriptors[44 + 22] = 7; // cycle
    assert(!camera.controls().query(Control::Ae).advertised);
    camera.descriptors[44 + 21] = 2; // ambiguous source
    assert(camera.controls().write(Control::Ae, 1) == "Unresolved video control path");
    camera.descriptors[0] = 0;
    assert(!camera.controls().query(Control::Exposure).advertised);
    std::puts("UVC camera terminal, processing unit and control request checks passed");
}
