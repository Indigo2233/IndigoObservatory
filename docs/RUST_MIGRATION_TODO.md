# Rust 迁移 TODO

## 目标

将不依赖 Android 生命周期和 UI 的自研计算代码逐步迁移到 Rust。Android 平台接口、厂商 SDK 和 Compose UI 继续保留 Kotlin/C++ 适配层。

## 工具链

- Rust stable：`rustc 1.95.0` 或更高版本，太阳线扫使用的 MJSol'Ex v0.0.3 要求该最低版本。
- `patches/mjsolex-core-only.patch` 为 MJSol'Ex 增加 `android-ui` Cargo 特性。太阳线扫依赖关闭该特性，Gradle 在构建前幂等应用补丁。
- Android Rust targets：
  - `aarch64-linux-android`
  - `x86_64-linux-android`
  - `i686-linux-android`（模拟器 x86）
- Android NDK：项目现有 `ndkVersion = "25.1.8937393"`。
- Rust JNI：`jni` crate。
- 构建入口：Gradle 调用 `cargo-ndk`，使用 NDK 的 `clang` 作为链接器。

安装命令：

```powershell
rustup target add aarch64-linux-android x86_64-linux-android i686-linux-android
cargo install cargo-ndk --locked
```

## 迁移原则

1. 先迁移纯计算、输入输出可序列化、已有回归测试的模块。
2. 保持 Kotlin 公共 API 不变，Rust 通过 JNI 实现现有 native 接口。
3. 不跨 JNI 逐像素调用；每帧最多传输一次连续缓冲区。
4. 每个迁移项必须有数值一致性测试、取消测试和内存边界测试。
5. 每项完成后执行 `codexreview-loop`，处理审查结果，再提交并推送。
6. 未经 profile 证明的模块不因语言偏好迁移。

校准、星点匹配、深空累积、行星累积和太阳重建的生产计算路径均以 Rust 为准。Kotlin 回退像素循环已从这些路径移除。厂商 SDK、文件句柄、生命周期、权限、UI 和 JNI 数据编排仍由 Kotlin/C++ 适配层负责。

## 迁移清单

### RUST-01：深空叠加累加器

- 状态：已完成（2026-11-16）。
- 范围：`NativeStackAccumulator` 的 `create`、`accumulate`、`readRows`、`releaseM2` 和 `release`。
- 迁移前实现：`app/src/main/cpp/stack_accumulator_jni.cpp`。
- 目标实现：`app/src/main/rust/stack_accumulator`。
- 验收：
  - 双线性重采样结果与 C++ 实现一致。
  - 时序 sigma 拒绝和 M2 更新一致。
  - `UInt16` 覆盖计数、`-2` 覆盖上限和 `-3` 取消返回一致。
  - Kotlin `DeepSkyStacker` 回归测试通过。
  - Android APK 能加载 `libstack_accumulator_jni.so`。
- 验证记录：
  - `cargo fmt --check`、`cargo clippy --all-targets -- -D warnings`：通过。
  - `cargo test`：3 项通过。
  - `DeepSkyAlgorithmsTest`：通过。
  - `:app:assembleDebug`：通过。
  - APK 包含 `lib/arm64-v8a/libstack_accumulator_jni.so`，5 个 JNI 导出符号已核对。
  - CodexReview：无 findings。

### RUST-02：行星 warp 与累加

- 状态：已完成（2026-11-16）。
- 范围：`NativePlanetaryAccumulator` 和 `NativePlanetaryWarpBuilder`。Rust 生成位移 mesh，并执行每帧 mesh 插值、双线性采样、Double 累加、UInt16 覆盖计数和输出归一化。
- Kotlin 保留帧解码、配准决策、边缘校验、进度/取消协调和原生不可用时的回退路径。
- 验收：
  - Rust identity、越界、取消、RGB、非平凡 local warp 和 NaN 像素测试通过。
  - native 输出与 Kotlin oracle 逐 Float 一致。
  - 行星搜索、完整叠加、缓冲复用和 SER/PSER 端到端测试通过。
  - APK 包含 `libplanetary_stack_jni.so`，5 个 JNI 导出符号已核对。

### RUST-03：双线性与 VNG 去马赛克

- 状态：已完成（2026-11-16）。
- 范围：`NativeDemosaic` 的双线性与 VNG 像素循环及 `CopyBack` 输出。
- Kotlin 保留 CFA 相位解析、非 Bayer 直通、预算计算和原生不可用时的回退实现。
- 验收：
  - Rust 常量色、全部 CFA、边缘、非有限输入和取消测试通过。
  - 官方 OpenCV 4.10 VNG fixture、仿射、旋转、16 位和极弱信号测试通过。
  - DDFAPD 与解码器回归测试通过。
  - APK 包含 `libdemosaic_jni.so`，bilinear/VNG JNI 符号已核对。

### RUST-04：DDFAPD 去马赛克

- 状态：已完成（2026-11-16）。
- 范围：`DdfapdDemosaicer` 的方向决策、镜像边界和三个阶段 refinement。
- 实现保留 Kotlin `Workspace` 的四块 Double scratch、方向字节面、并发占用和借出输出契约；Rust 直接写入这些连续缓冲区。
- 验收：
  - Menon 独立参考 fixture、全部 CFA、小图像/奇数尺寸/HDR 边界通过。
  - 工作区复用、缓存容量、借出输出、取消、无效样本和并发占用测试通过。
  - Rust 常量色与取消测试通过。
  - APK 包含 `libdemosaic_jni.so`，DDFAPD JNI 符号已核对。

### RUST-05A：BIAS、DARK 与 FLAT 校准

- 状态：已完成（2026-11-16）。
- 范围：全画幅与区域校准的减 Bias/Dark、除 Flat、取消和数值边界检查。
- 实现保留 Kotlin 的主帧构建归一化、元数据校验、内存预算和原生不可用时的回退。
- 磁盘主帧直接使用只读映射的 BIG_ENDIAN `Float32` 数据；新建主帧在构建结束时转为 direct buffer，JNI 不复制整帧主帧。
- 验收：
  - Rust 全画幅与带原图 row pitch 的区域计算通过。
  - Rust 输出与 Kotlin oracle 逐 Float 一致，覆盖 borrowed workspace 路径。
  - 非有限输入、非有限输出、取消、重叠行 pitch 和越界缓冲区测试通过。
  - JNI 拒绝源/目标数组别名并回退 Kotlin；取消后的部分输出可安全复用。
  - Flat 有效性位图、主帧替换和新建 direct 主帧的 native 峰值计入内存预算。
  - `CalibrationTest`、`CalibrationStorageTest`、`CalibrationSensorInputTest` 和区域解码回归通过。
  - APK 包含 `libcalibration_jni.so`，JNI 符号已核对。

### RUST-05B：星点检测与配准

- 状态：已完成（2026-12-13）。
- 范围：可复用星点检测工作区、星点质心、形状统计、相似变换配准和取消。
- 目标实现：`app/src/main/rust/dwt_stack`。该 crate 集成维护者提供的 DWT-Drizzle CPU 核心，包含三角匹配、邻帧调整、PWS 权重和 Drizzle 累积。Kotlin `StarRegistration` 仅保留 JNI 数据交换、异常转换和已有统计工具，不再包含星点配准算法。
- 生产接入范围：星点检测、相似变换配准和当前 Rust 深空逐帧累积。DWT crate 已提供 PWS/Drizzle 后端，生产深空流程改用该后端仍需单独完成流式接口、内存预算和数值验收。
- 验收：
  - Rust DWT 配准 22 项单元测试通过。
  - `DeepSkyAlgorithmsTest`、`OfflineDeepSkyStackerTest` 及配准回归通过。
  - 相似变换支持 scale、旋转和平移，Rust 深空累加器已同步缩放采样。

### RUST-06：FITS、SER、PSER 编解码

- 状态：已完成（2026-12-13）。
- 范围：FITS 头块和 16 位有符号数据转换、标准 SER 头、PSER 头、PSER 位打包/解包、打包 SER 区域解码。
- 目标实现：`app/src/main/rust/imaging_codec`。Kotlin 只负责文件句柄、时间戳 trailer 和格式映射。
- 验收：
  - 10/12/14 位打包往返、非字节对齐区域解码和 FITS 大端有符号样本测试通过。
  - `FITSWriterTest`、`SERWriterTest`、`SERPrecisionReaderTest`、`SERPreviewReaderTest` 通过。

### RUST-07：领域状态机

- 状态：待开始。
- 范围：序列运行时、赤道仪协议解析、配件协议解析、指向计算。
- 验收：协议回放、并发、取消和错误恢复测试通过。

### RUST-08：PHD2 数值核心评估

- 状态：已完成（2026-12-13）。
- 范围：Gaussian Process Guider、周期核、显式线性趋势、数据正则化、Z-filter 系数和 JNI。
- 目标实现：`app/src/main/rust/phd2_guiding`。Android CMake 与 host JVM 测试不再编译 Eigen/PHD2 C++ 数值实现。
- 验收：
  - Z-filter 系数与 PHD2 C++ 参考值逐项一致。
  - `Phd2FilterReferenceTest` 和 `GuideFitsReplayTest` 通过。
  - 通过 Rust JNI 重放原 C++ 核心生成的 620 个预测周期，输出按 `1e-10` 容差逐周期一致。
  - 协方差信号方差、显式趋势布局、数据正则化、8192 点历史窗口、Hamming/4096 点 FFT 周期估计、全量推断和 Z-filter 路径已按原 C++ 实现对齐。

## 暂不迁移

- Compose UI、`Activity`、`ViewModel`、生命周期和权限。
- USB、蓝牙、Camera2、MediaCodec、ContentResolver、MediaStore、WebView。
- 厂商 SDK 的 JAR/AAR 和必须保留的 C/C++ 二进制。

## 审查与推送

每个迁移项完成后：

```powershell
pwsh -NoProfile -File C:\Users\yao.su\.codex\skills\codexreview-loop\scripts\review-loop.ps1 start -Repo D:\Unity\IndigoObservatory -Revision HEAD
```

根据审查结果修复、反驳或记录延期项。审查收敛后提交：

```powershell
git add <迁移文件>
git commit -m "perf(rust): migrate <module>"
git push origin main
```

推送后在本文档记录提交哈希、测试命令和审查结论。
