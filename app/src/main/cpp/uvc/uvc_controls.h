#pragma once

#include <cstdint>
#include <string>

struct uvc_device_handle;
struct uvc_streaming_interface;

namespace indigo::uvc {
struct Observer;

enum class Control { Ae, Exposure, Gain };

// Raw UVC units. Unknown values remain -1, including failed optional queries.
// AE's step is its GET_RES bitmap. The other two steps are scalar increments.
struct ControlInfo {
    bool advertised = false;
    int64_t info = -1, min = -1, max = -1, step = -1, def = -1, current = -1;
    std::string error;
    bool readable() const { return info >= 0 && (info & 1); }
    bool disabled() const { return info >= 0 && (info & 4); }
    bool writable() const { return readable() && (info & 2) && !disabled(); }
};

// The caller owns the device and observer and serializes all I/O.
class Controls {
public:
    Controls(uvc_device_handle* device, const uvc_streaming_interface* stream, Observer& observer);
    ControlInfo query(Control control) const;
    // Returns -1 on failure, with details in error.
    int64_t current(Control control, std::string& error) const;
    // Rechecks GET_INFO immediately before SET_CUR. Empty result means USB
    // accepted the write. The caller must still verify the actual readback.
    std::string write(Control control, int64_t raw) const;

private:
    uvc_device_handle* device_;
    Observer& observer_;
    uint8_t camera_ = 0, processing_ = 0;
    uint32_t cameraBits_ = 0, processingBits_ = 0;
    uint8_t unit(Control control) const;
    int64_t transfer(Control control, uint8_t request, int64_t value, std::string& error) const;
};
} // namespace indigo::uvc
