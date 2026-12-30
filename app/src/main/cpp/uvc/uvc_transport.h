#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>

namespace indigo::uvc {

// One immutable request per start. An empty ID selects an advertised mode.
struct Request {
    std::string modeId;
    int ae = 0; // 0 keep, 1 manual exposure, 2 automatic exposure
    int64_t exposureUs = -1; // -1 means do not write
    int gain = -1;
    int64_t session = 0;
    bool experimental = false; // slow manual timing (diagnostics require a preset)
    bool preview = false;
    bool rgb24 = false; // Preview only. MJPEG is decoded after the callback.
    bool guide = false;
    bool warmRestart = false; // Same attachment, pinned mode and confirmed manual settings.
};

// Current, minimum, maximum, step, default, supports GET+SET. Unknowns are
// -1. Exposure uses microseconds and gain uses the camera's native units.
using ControlValues = std::array<int64_t, 6>;

// The worker polls libuvc and calls the observer synchronously. Neither a JNI
// reference nor a borrowed camera buffer may outlive its callback.
struct Observer {
    virtual bool cancelled() = 0;
    virtual void event(const std::string& message) = 0;
    virtual void mode(const std::string& id, const std::string& label) = 0;
    virtual void controls(const std::string& details) = 0;
    // Preview only. Published once for the actual stream after verification.
    virtual bool configured(const std::string&, int, const ControlValues&,
                            const ControlValues&, bool, bool) { return false; }
    virtual bool snapshot(const uint8_t* bytes, size_t size, const char* format,
                          int width, int height, uint32_t sequence, int64_t receivedNs,
                          const std::string& metadata) = 0;
    virtual int64_t nowNs() = 0;
};

std::string run(int fd, Observer& observer, const Request& request);

} // namespace indigo::uvc
