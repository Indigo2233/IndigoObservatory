# Planet tracking

[简体中文](../PLANET_CAPTURE_TRACKING.md) | **English** · [Documentation](INDEX.md)

## Record your first clip

1. Bring a bright planet into view on the **Capture** page. For a higher frame rate, reduce the camera’s hardware region of interest (ROI). Leave room for the planet to drift.
2. Open **⋮ → Planet tracking** and enable **Follow the planet in recordings**. The gold frame outlines what the app will save. The center marker shows the measured position of the planet. Compare the **Camera** and **Recording** dimensions in pixels.
3. Once the panel says **Following planet**, tap **Back to camera** and use the usual record button. The video dimensions stay fixed. If the planet briefly disappears, recording continues at the last known position. The frame follows the planet again when it reappears.

The camera reads a fixed area throughout the recording. The phone moves a smaller window inside that area to save disk space. Hardware ROI, exposure and bandwidth still limit the capture frame rate. SER, PSER, MP4 and FITS sequences share this setting. Use moving crops for planetary processing and a **fixed pixel area** for calibration frames.

## Adjust the frame

Tracking is off by default. To stop following, turn off **Follow the planet in recordings** in **⋮ → Planet tracking**. If you do this mid-clip, the app stops measuring the position and centering with the mount. It finishes the clip at the last valid position and size. The next clip uses the camera’s full capture area.

In **Advanced settings**, choose ⅓, ½ (default), ⅔ or the full capture area. The fraction applies to each side. Try a larger frame if Saturn’s rings fall outside the crop. On cameras with hardware ROI, open **Adjust camera ROI** here. Applying a new ROI preserves the recording settings and restarts detection in the new view.

The recording dimensions and crop origin align to output pixels to preserve the Bayer phase. SER and PSER retain the original samples. MP4 and FITS dimensions account for software binning.

The default position update interval is 200 ms. You can also choose 100 or 500 ms. Between updates, the app records all incoming frames at the last valid position. Time and frame limits still apply.

## Center with mount

If the planet often drifts out of the camera’s field, enable **Center with mount**. Connect an OnStep equatorial mount that supports firmware-timed pulses, turn on tracking and end any other guiding task. Once the planet is locked, tap **Calibrate and center**. The main camera measures each axis’s response. After calibration the app makes small, bounded corrections when the planet moves away from the **center of the camera’s capture area**. Recording continues. Watch the preview and use global **STOP** to halt motion.

You can record using just the software window after lock and before calibration starts. If calibration is already running, wait for it to finish. If the app loses the target or corrections fail to converge, mount corrections stop and recording continues. Global **STOP** stops the mount independently. Use the stop-recording button on **Capture** to end the clip. Advanced settings show the calibration axis, step count and pixel error before and after correction.

### References and replay checks

[FireCapture](https://firecapture.de/#features) calls the mount control that keeps a planet on the sensor *Autoguide* and provides separate tutorials for capture tools.

[SharpCap](https://docs.sharpcap.co.uk/4.1/10_FindingIdentifyingandFramingTargets.htm) tracks an isolated planet by its brightness centroid on the main camera. It shows the measured position first, calibrates the mount on demand and corrects only beyond a tolerance. This informed the visible tracking frame and separate mount-centering switch in the capture menu.

The replay used a synthetic drifting planet on a gradient background at 640 × 480. It sampled positions every 250 ms, 268 times each for Bayer RG8, Mono8 and RGB24. The first two samples confirmed the target. All 266 subsequent samples in each format locked onto the generated center. Frame rate, temperature rise and centering on long recordings still need field tests.

## Field checks

- Use the simulated camera to open the menu, adjust the window and interval, and start and stop recording. Simulated recording only updates counters. For calibration and centering, connect the paired mount and main camera in [Virtual observation](VIRTUAL_OBSERVATION.md).
- On real hardware, hold the hardware ROI, exposure, format and duration constant. Compare tracking off with all three update intervals. Check the capture rate, frames written, file size and heating over a long recording. Briefly block and restore the view. Reopen the clip to verify continuous recording, timestamps and color across the interruption.
- Check how seeing, backlash and rolling shutter affect frames during corrections. Reframe and recalibrate after rotating the camera or changing the capture layout.
