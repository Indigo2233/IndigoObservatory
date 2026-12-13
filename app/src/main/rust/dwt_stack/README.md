# DWT stack

This crate carries the CPU registration, PWS weighting, and Drizzle accumulation
core from the maintainer's DWT-Drizzle repository.

Source:

- repository: `D:\Unity\DWT-Drizzle`
- Rust workspace: `core-rs`
- source commit: `2de65b8`
- license: MIT, copied to `DWT_DRIZZLE_LICENSE.txt`

Indigo Observatory adds the Android JNI boundary in `src/jni_api.rs` and the
deterministic star-field detector in `src/detection.rs`.
