#pragma once

#include "uvc_controls.h"
#include "uvc_transport.h"

namespace indigo::uvc {

// Bound to a single committed stream. No control state survives a restart.
class Settings {
public:
    Settings(const Controls& usb, const Request& request, uint32_t interval, Observer& observer)
        : usb_(usb), request_(request), interval_(interval), observer_(observer) {}

    // Return an error on any unconfirmed request. Keep is observation-only.
    std::string apply();
    bool warmRestart() const { return warmRestart_; }
    std::string verify();
    std::string confirm() const;
    bool publish(const std::string& modeId) const;
    std::string summary() const;

private:
    const Controls& usb_;
    const Request& request_;
    const uint32_t interval_;
    Observer& observer_;
    ControlInfo ae_, exposure_, gain_;
    int32_t targetAe_ = 0;
    bool warmRestart_ = false;
    std::string results_;

    void query();
    std::string failed(const std::string& error);
};
} // namespace indigo::uvc
