#pragma once

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// Values belong to this bridge, not libuvc's frame format enum.
enum { UVC_DIAG_MONO8 = 1, UVC_DIAG_YUYV = 2, UVC_DIAG_MJPEG = 3 };

// Lower is preferred. UINT64_MAX means unsupported. Score each advertised
// discrete interval separately, preserving the exact descriptor value.
uint64_t uvc_diag_score(uint32_t format, uint32_t width, uint32_t height,
                        uint32_t interval_100ns);

// For a continuous descriptor only. Returns 0 if no interval can be selected.
uint32_t uvc_diag_interval(uint32_t min_100ns, uint32_t max_100ns,
                           uint32_t step_100ns, uint32_t default_100ns);

// Main and auxiliary cameras share the same preview mode preferences.
uint64_t uvc_preview_score(uint32_t format, uint32_t width, uint32_t height, uint32_t interval_100ns);
uint32_t uvc_preview_interval(uint32_t min_100ns, uint32_t max_100ns,
                              uint32_t step_100ns, uint32_t default_100ns);

// Opt-in experiment only. Choose the longest supported advertised period
// first, then use the ordinary format and geometry preferences. The returned
// interval is a real streaming descriptor value, independent of integration.
int32_t uvc_diag_trial_valid(int64_t exposure_us);
uint64_t uvc_diag_trial_score(uint32_t format, uint32_t width, uint32_t height,
                              uint32_t interval_100ns);
uint32_t uvc_diag_trial_interval(uint32_t min_100ns, uint32_t max_100ns,
                                 uint32_t step_100ns, uint32_t default_100ns);

// The bridge uses microseconds for exposure requests and the camera's
// native gain units. All range, step, target and actual values are raw UVC.
enum { UVC_DIAG_EXPOSURE = 1, UVC_DIAG_GAIN = 2, UVC_DIAG_TRIAL_EXPOSURE = 3,
       UVC_DIAG_PREVIEW_LONG_EXPOSURE = 4 };
enum {
    UVC_DIAG_INVALID = -1,      // inconsistent descriptor, argument or readback
    UVC_DIAG_UNSUPPORTED = -2,  // missing limit, readback or AE mode
    UVC_DIAG_RANGE = -3,        // request outside advertised bounds
    UVC_DIAG_TOO_LONG = -4,     // request, target or readback longer than interval
    UVC_DIAG_EXACT = 0,         // camera confirmed the request
    UVC_DIAG_ROUNDED = 1,       // camera confirmed the nearest legal target
    UVC_DIAG_MISMATCH = 2       // camera reported a different value
};

// Returns a nonnegative raw SET_CUR target, or a negative error. A missing
// step (-1) permits the nearest native unit for ordinary controls. A long
// preview or trial exposure may exceed the interval on a known exact grid.
// Trials still require 500000 or 1000000 us. Always confirm via GET_CUR.
int64_t uvc_diag_target(uint32_t kind, int64_t request, int64_t min, int64_t max,
                        int64_t step, uint32_t interval_100ns);
int32_t uvc_diag_readback(uint32_t kind, int64_t request, int64_t min, int64_t max,
                          int64_t step, uint32_t interval_100ns, int64_t actual);
// Policy 0 keeps the current mode, 1 requests manual, 2 requests auto.
// Returns 0 for keep, a UVC AE mode or a negative error. Prefer 1 over
// 4 (shutter priority) for manual exposure, 2 over 8 (aperture priority)
// for auto exposure. Confirm every change before using its settings.
// GET_RES is the mode bit mask. Use -1 for missing GET_CUR or GET_RES.
int32_t uvc_diag_ae(int32_t policy, int32_t current, int32_t mask);

// Conversion returns -1 on invalid input. For the remaining functions
// exposure_us = -1 means unspecified. fits returns 1 or 0. The range
// selector returns a supported interval or 0 if none covers the request.
int64_t uvc_diag_exposure_us(int64_t raw);
int32_t uvc_diag_fits(int64_t exposure_us, uint32_t interval_100ns);
int32_t uvc_diag_interval_valid(uint32_t min_100ns, uint32_t max_100ns,
                                uint32_t step_100ns, uint32_t default_100ns,
                                uint32_t interval_100ns);
uint32_t uvc_diag_interval_for(uint32_t min_100ns, uint32_t max_100ns,
                               uint32_t step_100ns, uint32_t default_100ns,
                               int64_t exposure_us);

// Reset the epoch, previous frame and discard count after startup or
// control changes. Durations are nanoseconds, -1 on invalid input.
int64_t uvc_diag_wait_ns(uint32_t interval_100ns, int64_t exposure_us);
int64_t uvc_diag_timeout_ns(uint32_t interval_100ns);
int32_t uvc_diag_preview_long_valid(int64_t exposure_us);
int64_t uvc_diag_preview_long_wait_ns(uint32_t interval_100ns, int64_t exposure_us);
int64_t uvc_diag_preview_long_timeout_ns(uint32_t interval_100ns, int64_t exposure_us);
// Use one monotonic clock. Pass previous_ns = -1 on the first frame.
// A zero wait checks only sequence and timestamps, including a primary baseline.
// 1 accepts, 0 drains (count and update previous), -1 rejects stale or
// invalid input (do not count or update previous).
int32_t uvc_diag_fresh(int64_t epoch_ns, int64_t wait_ns, uint32_t discarded,
                       int64_t previous_ns, uint32_t previous_seq,
                       int64_t frame_ns, uint32_t seq);
// Primary capture or verified guide restart. Use -1 for the negotiated period
// when no longer manual exposure was requested. Epoch is STREAMON.
int64_t uvc_capture_wait_ns(uint32_t interval_100ns, int64_t exposure_us);
int32_t uvc_capture_fresh(int64_t epoch_ns, int64_t wait_ns, int64_t previous_ns, uint32_t previous_seq,
                          int64_t frame_ns, uint32_t seq);
// In-session byte repeat hint only. The buffer must cover length bytes.
uint64_t uvc_diag_fingerprint(const uint8_t *data, size_t length);
// Host receipt cadence only. The first frame has no preceding interval.
int64_t uvc_diag_mean_period_us(int64_t first_ns, int64_t last_ns, uint64_t frames);

// Diagnostic still, using Android's decoded, opaque ARGB pixel values.
typedef struct {
    double mean;
    uint8_t low;
    uint8_t high;
} UvcBrightness;
int32_t uvc_diag_brightness(const uint32_t *argb, size_t count, UvcBrightness *out);
// One luma byte per decoded Android ARGB pixel. Both buffers cover count elements.
int32_t uvc_diag_luma(const uint32_t *argb, size_t count, uint8_t *out);
// Interleaved RGB24 from decoded Android ARGB or packed YUYV. Matrix is
// bMatrixCoefficients from VS_COLORFORMAT. Return 1 on success, 0 on failure.
int32_t uvc_diag_argb_rgb24(const uint32_t *argb, size_t count, uint8_t *out, size_t capacity);
int32_t uvc_diag_rgb24(const uint8_t *input, size_t len, uint32_t width, uint32_t height,
                       size_t stride, int32_t matrix, uint8_t *out, size_t capacity);

// Plan with the manual control grid independently of the descriptor cadence.
// A zero frame count signals invalid or unsupported inputs.
typedef struct {
    int64_t hardware_us, applied_us;
    int32_t frames, over_interval;
} UvcExposurePlan;
UvcExposurePlan uvc_diag_exposure_plan(int64_t requested_us, int64_t min_us, int64_t max_us,
                                        int64_t step_us, int64_t interval_100ns, int64_t budget_ms);
UvcExposurePlan uvc_guide_exposure_plan(int64_t requested_us, int64_t min_us, int64_t max_us,
                                         int64_t step_us, int64_t interval_100ns, int64_t budget_ms);
int64_t uvc_guide_prime_us(int64_t hardware_us, int64_t period_ns);
// Returns null on success, otherwise a static ASCII reason.
const char *uvc_guide_reuse_blocker(int64_t exposure_us, int64_t hardware_us, int32_t frames,
                                    int64_t period_ns, int64_t since_raw_ns, int64_t since_output_ns,
                                    int64_t since_first_raw_ns, int64_t prior_period_ns,
                                    int64_t since_start_ns, int64_t prior_startup_ns);
// Input luma is one byte per pixel. Transfer is bTransferCharacteristics plus
// bit 8 for limited range. Output is a disjoint little-endian MONO16 plane.
int32_t uvc_diag_linear_frame(const uint8_t *pixels, size_t count, uint8_t *out,
                              int32_t width, int32_t height, int32_t transfer);
// Borrowed disjoint buffers for one burst. Initialize the float sum (4 bytes
// per pixel) and 121 history entries to zero. Pass accepted = -1 once to record
// a discarded baseline, then 0..119. On a verified guide restart only, pass
// -2 to include that frame, then 1..119.
// Returns 1 for success, 0 for a repeat, or -1 for invalid input.
int32_t uvc_diag_burst_add(uint8_t *sum, size_t sum_len, int64_t *seen, size_t seen_len,
                           int32_t accepted, const uint8_t *pixels, size_t pixel_count,
                           int32_t width, int32_t height, int32_t transfer);
// Returns the final MONO16 byte count. The float sum has four bytes per pixel.
int32_t uvc_diag_burst_finish_size(int32_t frames, int32_t width, int32_t height);
// Pack a copy of complete float samples into the first len/2 bytes. Zero means failure.
int32_t uvc_diag_burst_finish_chunk(uint8_t *scratch, size_t len, int32_t frames);

// Returns the required/written byte count, or zero on invalid input or a
// short destination. Pass NULL output to validate without converting.
// Uncompressed: stride in bytes (0 for packed), output is opaque grayscale
// ARGB_8888. MJPEG: stride ignored, output is JPEG through EOI for decoding.
// Buffers are borrowed, must not overlap, and must cover the declared sizes.
size_t uvc_diag_frame(uint32_t format, uint32_t width, uint32_t height,
                      size_t stride, const uint8_t *data, size_t length,
                      uint8_t *output, size_t capacity);
// As above, but uncompressed preview output is packed luma (one byte per pixel).
size_t uvc_diag_preview_frame(uint32_t format, uint32_t width, uint32_t height,
                              size_t stride, const uint8_t *data, size_t length,
                              uint8_t *output, size_t capacity);

#ifdef __cplusplus
}
#endif
