# Oasis focusers and filter wheels

[简体中文](../OASIS_ACCESSORY_INTEGRATION_PLAN.md) | **English** · [Documentation](INDEX.md)

> **Initial USB HID support is implemented.** Hardware verification remains open.

## Code

`AccessoryDeviceManager` uses `OasisHidTransport` and the device protocol to reach `OasisHidFocuserController` and `OasisHidFilterWheelController`. Android does not load the Linux SDK. Filter wheel BLE is out of scope.

Focuser discovery probes the second-generation Rose status frame first. A length mismatch falls back to the first generation. Filter wheels report their slot count. Only the adapter translates between zero-based UI indices and one-based protocol positions.

## Protocol reference for implementation and troubleshooting

| Device | USB VID:PID | Report | Commands |
|---|---|---|---|
| Oasis Focuser | `338F:A0F0` | 65-byte HID report | Relative `0x35`, absolute `0x36`, stop `0x37`, sync `0x38`, set zero `0x34` |
| First-generation focuser | Same | Configuration 18 / status 14 | Configuration `0x30/0x31`, status `0x32` |
| Second-generation Rose | Same | Configuration 40 / status 40 | Configuration `0x3A/0x3B`, status `0x3C` |
| Filter wheel | `338F:0FE0` | 65-byte HID report | Slot count `0x50`, names `0x51/0x52`, position `0x57`, calibration `0x58` |

## Hardware tests

| Device | Result |
|---|---|
| Second-generation Rose focuser | Connection, position readback, relative motion and stop passed on 2026-08-10. Firmware, phone model and power supply were not recorded. |
| First-generation focuser | Pending |
| Seven-position 36 mm wheel | Pending |
| Seven-position 2-inch wheel | Pending |

Still to test are simultaneous operation with a camera, mount and ToupTek accessories, and a return to the disconnected state after unplugging, permission denial or repeated status failures.
