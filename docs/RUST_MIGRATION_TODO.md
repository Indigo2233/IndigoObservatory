# Rust 迁移 TODO

## 目标

将不依赖 Android 生命周期和 UI 的自研计算代码逐步迁移到 Rust。Android 平台接口、厂商 SDK 和 Compose UI 继续保留 Kotlin/C++ 适配层。

## v1.1.1 后续工作

按 [Rust 重构计划](RUST_REFACTOR_PLAN.md) 逐项验收。新增领域计算优先 Rust，存量代码先测量、回放和比较。以下条目均为计划，原有 RUST-01 至 RUST-08 的验证记录保留在下方。

- [x] **RUST-09** 固定旧实现输入输出、异常、取消和内存基线，验证比较器能检出故意引入的差异。
- [x] **RUST-10** `SoftwareBinning` 的整帧像素合并已接入 `imaging_codec`。主机与 Android 34 x86_64 已逐字节验证 27 种格式、2×/3×/4×、大小端、别名和截断输入。arm64 构建、打包和导出符号已核对，真机运行纳入独立硬件覆盖矩阵。
- [x] **RUST-11A/B** 科学录像样本规范化和 MP4 编码前 NV12 转换已迁移到 Rust，主路径不再执行 Kotlin 逐像素转换。
- [x] **RUST-12A/B** 预览直方图统计和行星质量评估已迁移到 Rust，位深探测、拉伸点、采样辅助函数与调用边界保留在 Kotlin。
- [x] **RUST-07A/B** 配件与架台协议、指向和天文计算已迁移到 `observatory_domain`，生产路径不保留 Kotlin 计算回退。
- [x] **RUST-07C/D** 序列条件与触发器、序列状态转移已迁移到 Rust 决策接口。
- [x] **RUST-14A** Iris 的 MOC3 求值已从 PurismCore C/JNI 迁入纯 Rust `mocari` JNI。
- [x] **RUST-14B** Vulkan Bayer 主机层已从 C++ 迁入 Rust `ash`，GLSL compute shader 保持不变。
- [x] **RUST-15A** FITS 整数预览、LP700 映射和 8 位 Bayer CPU 路径已迁入 `imaging_codec`。
- [x] **RUST-15B** ASTAP Gray 与 Sum2 求解输入转换已迁入 `imaging_codec`。
- [x] **RUST-13** 导星帧重建、候选检测、多星匹配、质量监控、滤波、校准和纠偏决策已迁入 `phd2_guiding`。Kotlin 生产路径只保留 JNI 数据映射、相机采集、协程、设备脉冲、STOP、持久化和界面。
- [x] **RUST-17** 行星配准、亮度转换、多层参考帧、逐点选帧和加权累加已迁入 `planetary_stack`。Kotlin 保留帧读取、质量索引、内存准入、进度、取消和结果导出。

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

### 旧实现清理（2026-12-14）

- 清理前基线为 `de6c4f59879fa58e2b646e96b1551eae55441e68`。该版本的完整源码快照保存在本机忽略目录 `out/legacy-reference/pre-cleanup-de6c4f5.zip`。
- VNG、双线性和 DDFAPD 的 Kotlin 生产像素循环已删除。`VngDemosaicer` 与 `DdfapdDemosaicer` 只负责参数检查、工作区所有权和 JNI 调用。原生库缺失或调用失败时直接报错。
- 行星 warp 的 Kotlin 网格折叠回退已删除。校准 JNI 的原生路径恢复为无布尔回退接口，失败时直接报错。
- `LinearPixelDecoder.bin` 未进入生产调用链，已从主源码移到测试目录，作为区域解码测试的独立 JVM 基准。
- DDFAPD/VNG 参考生成器、PHD2 C++ 参考生成器和 FP16 诊断计算脚本已从当前文件树移除。冻结测试 fixture、来源哈希、许可和验证结论继续保留。
- 验证结果：全量 JVM 测试 1,970 项通过，0 失败、0 错误、0 跳过；`lintDebug` 为 0 errors、475 warnings；`demosaic` 5 项、`calibration` 7 项、`planetary_stack` 8 项、`stack_accumulator` 5 项 Rust 测试通过。
- Android 34 x86_64 模拟器定向运行 23 项仪器测试通过，其中 `DemosaicCoordinatorInstrumentedTest` 7 项覆盖全帧与分块解码、单帧与原位缓冲叠加、三种去马赛克选择、裁剪导出和算法切换；其余 16 项覆盖校准、行星质量、内存准入与预览渲染。

## 迁移清单

### RUST-10：软件像素合并

- 状态：完成（代码、主机、Android 模拟器和 arm64 构建验收完成）。
- 实现：`app/src/main/rust/imaging_codec/src/binning.rs` 执行 Mono、RGB 和保留 CFA 相位的 Bayer 合并。JNI 直接访问 Kotlin 源与目标 `ByteArray`，不增加整帧中间副本。
- Kotlin：`SoftwareBinning` 只保留倍率选择、`ReusableByteArrayPool`、缓冲区所有权、状态映射和 `FrameData` 元数据复制。生产像素循环与回退路径已删除。测试源码使用独立 Kotlin oracle 和固定 SHA-256 摘要验证 Rust。
- 安全：尺寸乘法、源/目标容量、布局、别名和输出几何在写目标前校验。Rust panic 不跨越 JNI。源数组保持只读，目标在失败时归还缓冲池一次。
- 验收记录（2026-12-13）：
  - `cargo fmt --check`、`cargo clippy --all-targets -- -D warnings` 和 `cargo test` 通过，crate 共 15 项测试。
  - `SoftwareBinningTest` 与 `SoftwareBayerBinningTest` 覆盖 27 种像素格式、3 种倍率和两种字节序，Rust 输出与测试目录的独立 Kotlin oracle 逐字节一致。
  - `SoftwareBinningInstrumentedTest` 在 Android 34 x86_64 模拟器上 2 项通过。
  - 2048×2048 BAYER_RG16、2×。迁移前 Kotlin 基线中位 44.80 ms，强制 Rust 后 5 轮中位 8.32 ms，约 5.39×。该结果包含 JNI，不含下游消费，来自模拟器。
  - 全量 JVM 回归 1,964 项通过，0 失败，0 跳过。`assembleDebug`、`assembleDebugAndroidTest` 和 `lintDebug` 通过。
  - arm64 库已导出 `Java_com_indigo_mobileobservatory_camera_SoftwareBinningNative_bin`。当前实体手机只有 `armeabi-v7a`，因此 arm64 真机运行属于独立硬件覆盖项，不阻塞本软件合并迁移的完成状态。
  - CodexReview `cr-20261213-223457-93e589` 完成两轮 AIS 高强度审查和 Rust JNI/数值复核，未发现开放 finding。
  - 相机相关仪器测试 24 项中 23 项通过。唯一失败为照片/FITS 时间断言相差 33 ms，位于 `FITSWriter` 与相机墙钟时间戳之间，尚未在本次迁移中修改。

### RUST-11A：科学录像样本规范化

- 状态：完成（2026-12-13）。
- 实现：`imaging_codec/src/recording.rs` 执行逐样本解码、有效位提取、8/16 位容器转换、大小端读入、RGB/BGR 重排、右对齐和小端输出。
- Kotlin：保留 `PixelFormat` 映射、`PixelTraits` 校验、CFA 标签计算、文件格式、队列和输出事务。`normalize`、`normalizeInto` 与 `normalizeOwnedInPlace` API 不变。
- 内存：JNI 直接访问源和目标 `ByteArray`。调用方独占缓冲可按 16 → 8 位容器前向压缩，不创建整帧临时副本。
- 安全：维度、样本宽度、容量、别名和原地扩展在写入前校验。原生库或符号缺失直接报错，不回退 Kotlin 循环。

### RUST-11B：MP4 NV12 转换

- 状态：完成（2026-12-13）。
- 实现：`imaging_codec/src/mp4_yuv.rs` 执行 Mono、RGB、Bayer 到 NV12 的转换、整数 YUV 公式、白平衡、最近邻缩放和可并行 Bayer 分块。
- Kotlin：保留复用 Y/UV/灰色工作区、MediaCodec 输入、行跨度和最终提交。空工作区、源和目标别名以及尺寸溢出由 JNI 边界拒绝。
- 并行：大型偶数宽度 Bayer 帧可分成上下两半并行处理，分界取偶数行，Y 与 UV 写入区域互不重叠。

### RUST-12A：预览直方图

- 状态：完成（2026-12-13）。
- 实现：`imaging_codec/src/preview_histogram.rs` 执行 Mono8、高位 Mono、RGB24 和 RGB48 的整数亮度统计。
- Kotlin：继续负责高位布局探测、有效位状态、256/1024 桶复用、拉伸点计算、发布节流和 UI 状态。
- 兼容：已知端序在统计前应用，12 位左右对齐得到相同直方图，截断 RGB 帧只统计完整像素。

### RUST-12B：行星质量评估

- 状态：完成（2026-12-13）。
- 实现：`planetary_stack/src/quality.rs` 执行 Laplacian 噪声、亮度分位数、阈值、平滑梯度、物理边缘检测、拒绝原因和评分。
- Kotlin：保留 ROI 合法性检查、`PlanetaryQuality` 类型、取消异常转换，以及供配准和其他叠加流程使用的 `PlanetarySampling`。
- 取消：Rust 在采样行之间调用 JNI 取消谓词。谓词返回真或抛出异常时停止，不发布部分质量结果。

### 批次 2、3 验证记录

- `imaging_codec` 26 项 Rust 测试通过，`planetary_stack` 8 项 Rust 测试通过。
- `cargo fmt --check` 和 Clippy `-D warnings` 对两个 crate 均通过。
- 全量 JVM 回归 1,966 项通过，0 失败，0 跳过。
- Android x86_64 新增 JNI 测试 7 项通过，覆盖录像规范化、NV12、直方图、行星质量和取消。
- 已有 MP4 写入、相机录像裁切、格式切换和软件合并集成测试 7 项通过。
- `assembleDebug`、`assembleDebugAndroidTest` 和 `lintDebug` 通过。
- CodexReview `cr-20261214-001458-a21e3f` 第一轮发现 Bayer 绿色邻点先窄化再平均的 P1 回归。修复为 `u16` 内先平均再转 `u8`，增加 Rust、JVM 和 Android 绝对输出测试，第二轮复核无 findings。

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
- Kotlin 保留帧解码、配准决策、边缘校验和进度/取消协调。Rust warp 或累加器不可用时直接失败，不执行 Kotlin 回退。
- 验收：
  - Rust identity、越界、取消、RGB、非平凡 local warp 和 NaN 像素测试通过。
  - native 输出与 Kotlin oracle 逐 Float 一致。
  - 行星搜索、完整叠加、缓冲复用和 SER/PSER 端到端测试通过。
  - APK 包含 `libplanetary_stack_jni.so`，5 个 JNI 导出符号已核对。

### RUST-03：双线性与 VNG 去马赛克

- 状态：已完成（2026-11-16）。
- 范围：`NativeDemosaic` 的双线性与 VNG 像素循环及 `CopyBack` 输出。
- Kotlin 保留 CFA 相位解析、非 Bayer 直通和预算计算。Rust 去马赛克不可用时直接失败，不执行 Kotlin 回退。
- 验收：
  - Rust 常量色、全部 CFA、边缘、非有限输入和取消测试通过。
  - 官方 OpenCV 4.10 VNG fixture、仿射、旋转、16 位和极弱信号测试通过。
  - DDFAPD 与解码器回归测试通过。
  - APK 包含 `libdemosaic_jni.so`，bilinear/VNG JNI 符号已核对。

### RUST-04：DDFAPD 去马赛克

- 状态：已完成（2026-11-16）。
- 范围：`DdfapdDemosaicer` 的方向决策、镜像边界和三个阶段 refinement。
- Kotlin `Workspace` 保留四块 Double scratch、方向字节面、并发占用和借出输出契约；Rust 直接写入这些连续缓冲区。Rust 库或符号不可用时直接失败。
- 验收：
  - Menon 独立参考 fixture、全部 CFA、小图像/奇数尺寸/HDR 边界通过。
  - 工作区复用、缓存容量、借出输出、取消、无效样本和并发占用测试通过。
  - Rust 常量色与取消测试通过。
  - APK 包含 `libdemosaic_jni.so`，DDFAPD JNI 符号已核对。

### RUST-05A：BIAS、DARK 与 FLAT 校准

- 状态：已完成（2026-11-16）。
- 范围：全画幅与区域校准的减 Bias/Dark、除 Flat、取消和数值边界检查。
- Kotlin 保留主帧构建归一化、元数据校验和内存预算。校准 JNI 不可用时直接失败，不执行 Kotlin 计算回退。
- 磁盘主帧直接使用只读映射的 BIG_ENDIAN `Float32` 数据；新建主帧在构建结束时转为 direct buffer，JNI 不复制整帧主帧。
- 验收：
  - Rust 全画幅与带原图 row pitch 的区域计算通过。
  - Rust 输出与 Kotlin oracle 逐 Float 一致，覆盖 borrowed workspace 路径。
  - 非有限输入、非有限输出、取消、重叠行 pitch 和越界缓冲区测试通过。
  - JNI 拒绝源/目标数组别名并明确失败；取消后的部分输出可安全复用。
  - Flat 有效性位图、主帧替换和新建 direct 主帧的 native 峰值计入内存预算。
  - `CalibrationTest`、`CalibrationStorageTest`、`CalibrationSensorInputTest` 和区域解码回归通过。
  - APK 包含 `libcalibration_jni.so`，JNI 符号已核对。

### RUST-05B：星点检测与配准

- 状态：已完成（2026-12-13）。
- 范围：可复用星点检测工作区、星点质心、形状统计、相似变换配准和取消。
- 目标实现：`app/src/main/rust/dwt_stack`。该 crate 集成 DWT 星点检测、三角匹配、邻帧调整、PWS 权重、低内存 shift-and-add 和 Drizzle 累积。Kotlin `StarRegistration` 仅保留 JNI 数据交换、异常转换和已有统计工具，不再包含星点配准算法。
- 生产接入范围：手机深空流程固定使用 Rust PWS 加权 shift-and-add。Drizzle 保留给行星、显式研究和数值测试，不进入深空手机生产路径。26 MP 深空准入分别检查 JVM heap 和 native/system 字节预算。
- 验收：
  - Rust DWT 配准 22 项单元测试通过。
  - `DeepSkyAlgorithmsTest`、`OfflineDeepSkyStackerTest` 及配准回归通过。
  - 相似变换支持 scale、旋转和平移，Rust 深空累加器已同步缩放采样。
  - QHY268M `6252×4176` 全分辨率 4 帧在 Android 14 x86_64 模拟器通过，算法为 `dwt_pws_shift_add_sigma`，4/4 帧接受、覆盖计数 4。最终 12 项组合仪器测试耗时 219.747 秒；JVM heap 上限 576 MiB，实际准入预算约 461 MiB，采样 Java 峰值约 352 MiB，native 峰值约 458 MiB。

### RUST-06：FITS、SER、PSER 编解码

- 状态：已完成（2026-12-13）。
- 范围：FITS 头块和 16 位有符号数据转换、标准 SER 头、PSER 头、PSER 位打包/解包、打包 SER 区域解码。
- 目标实现：`app/src/main/rust/imaging_codec`。Kotlin 只负责文件句柄、时间戳 trailer 和格式映射。
- 验收：
  - 10/12/14 位打包往返、非字节对齐区域解码和 FITS 大端有符号样本测试通过。
  - `FITSWriterTest`、`SERWriterTest`、`SERPrecisionReaderTest`、`SERPreviewReaderTest` 通过。

### RUST-07：领域状态机

- 状态：07A/B/C/D 已完成（2026-12-14）。
- 07A 目标实现：`app/src/main/rust/observatory_domain` 的 Gemini Power、Oasis HID、ZWO EAF、LX200/iOptron 与 Sky-Watcher 纯协议编解码。
- 07B 目标实现：同一 Rust 库的视位置变换、折射、J2000/JNOW 转换、三极轴求解、宽场星点提取、三角索引、IMU 先验匹配和盲解。
- Kotlin 保留串口、HID、USB、网络、相机、传感器时间线、协程、停止、持久化和结果呈现。原生库缺失或调用失败时直接报错，不执行 Kotlin 计算回退。
- 验收：
  - Gemini、Oasis、ZWO、LX200/iOptron 和 Sky-Watcher 原有主机测试全部通过。
  - ERFA 坐标样本保持在 1 角秒内，J2000/JNOW 往返、NINA/Astropy 三极轴样本和折射极处理通过。
  - 宽场合成场、镜像首用、双远场歧义拒绝、姿态先验、持久化/运行时索引一致性和图像上方位置角测试通过。
  - Android JNI 测试覆盖协议、坐标和星点提取边界。
  - 07C/D 使用 `app/src/main/rust/observatory_domain/src/sequence.rs` 的 `sequence.evaluate` 无状态决策接口。Kotlin 提交状态快照，Rust 返回节点分类、条件结果、触发器计划、错误策略、下一个子节点、中天翻转和距离判断。
  - Kotlin 保留设备动作、曝光、协程、暂停、立即 STOP、`SequenceRuntime`、持久化、manifest、并行调度、恢复和 `ExposureDispatchLedger`。原生库缺失或调用失败时直接报错，不执行 Kotlin 策略回退。
  - 序列定向 JVM 集 114 项通过。全量 JVM 1,998 项通过，0 失败、0 错误、0 跳过。
  - `SequenceSessionInstrumentedTest` 在 Android 34 x86_64 `IndigoRustStage1` 模拟器通过，执行时间 21.458 秒，覆盖 120 帧持续曝光、取消、会话中断和恢复。
  - 实体相机、USB、架台会话仍属于硬件覆盖项，不将模拟器结果标记为真机通过。

### RUST-09：统一基线

- 状态：完成（2026-12-14）。
- 矩阵：[Rust 统一验证矩阵](RUST_VALIDATION_MATRIX.md)。
- 比较器：`app/src/test/java/com/indigo/mobileobservatory/validation/RustBaselineComparator.kt`。
- 篡改测试：`RustBaselineTamperTest` 对 RGGB8 像素、固定元数据和真实序列动作次序各执行一次故意篡改，三类差异均被检出。
- 固定摘要：
  - RGGB8 4×4、2×2 输出：`e9434a7aa5d1b9d00a94a0c155da539876cd90d8cf37a80440bf2fb4161b70b0`。
  - 元数据规范化 JSON：`168814b93e3a619fa1a5a83b49c642b287050daeb1f290b94102aaaaa5cb0b8c`。
  - 动作顺序基线：`SwitchFilter`、`TakeExposure`、`TakeExposure`。
- 验证记录：`observatory_domain` 39 项 Rust 测试通过，`cargo fmt --check` 和 Clippy `-D warnings` 通过。全量 JVM、测试 APK、Lint 和 Debug APK 构建通过。Lint 为 0 errors、475 warnings；警告为项目既有项。

### RUST-08：PHD2 数值核心评估

- 状态：已完成（2026-12-13）。
- 范围：Gaussian Process Guider、周期核、显式线性趋势、数据正则化、Z-filter 系数和 JNI。
- 目标实现：`app/src/main/rust/phd2_guiding`。Android CMake 与 host JVM 测试不再编译 Eigen/PHD2 C++ 数值实现。
- 外部参考：2026-12-14 已从当前文件树移除 `app/src/main/cpp/phd2` 和旧 `phd2_guiding_jni.cpp`。PHD2 与 Eigen 通过 [外部参考仓库](PHD2_EXTERNAL_REFERENCE.md) 的固定版本读取。
- 验收：
  - Z-filter 系数与 PHD2 C++ 参考值逐项一致。
  - `Phd2FilterReferenceTest` 和 `GuideFitsReplayTest` 通过。
  - 通过 Rust JNI 重放原 C++ 核心生成的 620 个预测周期，输出按 `1e-10` 容差逐周期一致。
  - 协方差信号方差、显式趋势布局、数据正则化、8192 点历史窗口、Hamming/4096 点 FFT 周期估计、全量推断和 Z-filter 路径已按原 C++ 实现对齐。

### RUST-13：导星扩展与 Kotlin 清理

- 状态：完成（2026-12-15）。
- 范围：QLR 2×2 帧重建、PHD2 单星测量、完整多星检测、星点匹配、质量筛选、自动选星、校准矩阵投影、RMS、dither 收敛、MassChecker、Hysteresis/LowPass/LowPass2/ResistSwitch/Z-filter/PPEC、DEC 回差、诊断星图 Profile 和完整校准状态机均位于 `app/src/main/rust/phd2_guiding`。
- Kotlin 边界：`GuideModule`、`GuideBacklashCompensation`、`Phd2MassChecker` 和 `Phd2GuideFilter` 只持有原生句柄并映射参数。`GuideCalibrator` 保留 `suspend` 脉冲和测量循环，所有拟合、返回值、回差确认、建议项和下一动作由 Rust 状态机产生。生产代码不执行导星数值回退。
- 正确性：
  - 82 组 PHD2 单星 fixture 的 X、Y、mass、SNR、HFD、peak 和 result 与冻结 Kotlin oracle 逐项一致。
  - 完整检测的 Float 原始位 SHA-256 保持 `f3d1303b5b3d772b21fd0524f7ed2269c8304614f474cd685c77203d0a181178`。
  - 196 行滤波、620 周期 PPEC 和超过 1,500 行 MassChecker 参考数据通过。
  - `com.indigo.mobileobservatory.guide.*` JVM 套件 130 项通过，覆盖校准脉冲次序、取消、丢星、回差、实时闭环和公开接口回归。
  - 当前工作树全量 JVM 2,013 项通过，0 失败、0 错误、0 跳过；Debug APK、Android Test APK 和 Lint 构建通过，Lint 为 0 errors、493 warnings。
  - `phd2_guiding` 20 项 Rust 测试、格式检查和 Clippy `-D warnings` 通过。
  - Android 14 x86_64 `IndigoRustStage1` 上 `Phd2NativeInstrumentedTest` 5 项通过。
  - CodexReview `cr-20261215-223952-4bc80a` 第二轮复核无 findings；第一轮两处性能/进度问题已修复并用测试覆盖。
- 性能：Windows 主机 JVM、Release Rust DLL、固定输入和 15 轮 p50。12 星平移匹配由 5.3741 ms/500 次降至 2.1734 ms，提升约 2.47 倍；MassChecker 由 809.73 ms/1,000 次降至 103.80 ms，提升约 7.80 倍。128 点 RMS 和单轴滤波的独立 JNI 调用被编组开销支配，分别约为 Kotlin 的 0.37 倍和 0.19 倍；生产纠偏把双轴滤波、投影、方向和回差合并在一次 JNI 调用中。该数据只证明主机内核，不标记为 Android 真机性能。

## 暂不迁移

- Compose UI、`Activity`、`ViewModel`、生命周期和权限。
- USB、蓝牙、Camera2、MediaCodec、ContentResolver、MediaStore、WebView。
- 厂商 SDK 的 JAR/AAR 和必须保留的 C/C++ 二进制。

## RUST-14A/B：Iris 与 Vulkan Bayer 原生层

- 状态：完成（2026-12-15）。
- **RUST-14A**：新增 `app/src/main/rust/iris_model`，使用纯 Rust `mocari 0.4.3` 解析固定 `iris.moc3`、设置 `ParamIrisFrame`、更新 mesh 并提取 42 个纹理矩形。删除 `iris_jni.c`、`PurismCoreBundle.h` 和对应 CMake target，Kotlin `IrisModelFrames` 的原 JNI 签名保持不变。
- **RUST-14B**：新增 `app/src/main/rust/vulkan_bayer`，使用 Rust `ash 0.38.0` 管理 Vulkan 实例、设备、内存、描述符、命令缓冲、fence、取消和 JNI。删除 `vulkan_bayer.cpp` 和 CMake target，保留原 GLSL shader 源码及预编译 SPIR-V。Kotlin `VulkanBayerNative` 的原 JNI 签名保持不变。
- Iris 金样：旧 PurismCore 对全部 42 帧输出 168 个 Float，golden SHA-256 为 `96d2329947f73e10c13d698081455088e8d56a91dc7a16b36df14fb9ada67e34`。Rust 输出逐值比较通过，包含 y 方向最后一个 ULP 的运算顺序复现。
- Android 34 x86_64：`VulkanBayerPreviewTest` 2 项和 `IrisPuppetInstrumentedTest` 6 项通过，共 8 项。
- arm64 APK 中 `libiris_model.so` 为 716,816 字节，`libvulkan_bayer.so` 为 438,128 字节。两个库均导出原 JNI 符号，Iris 依赖 `libdl`、`libm`、`libc`，Vulkan 库依赖 `libdl`、`libc` 并在运行时加载系统 Vulkan loader。
- `mocari 0.4.3` 使用 MIT 许可，`ash 0.38.0` 使用 MIT 或 Apache-2.0 双许可。Iris NOTICE 已改为 Mocari，PurismCore 许可文件已从当前文件树移除。

## RUST-15A/B：FITS 显示与 ASTAP 输入

- 状态：完成（2026-12-15）。
- **RUST-15A**：`imaging_codec` 新增 FITS 整数样本读取、相位保持降采样、显示窗口、8 位 Bayer 双线性/方向插值、LP700 色彩矩阵、背景平衡和显示色调曲线。`FitsIntegerPreviewDecoder` 只保留文件头解析和只读映射，`FitsIntegerPreview` 通过 JNI 渲染。`BayerDemosaic`、`FitsDisplayStretch` 和 `Lp700PreviewMapping` 的生产像素循环已删除。
- **RUST-15B**：`AstapGrayInput` 与 `AstapSum2Input` 只保留 FITS 头、临时文件、取消和事务。CFA 转灰度、2×2 无损求和、端序转换、FITS 数据区补齐和取消检查由 Rust 流式处理，不创建整帧 Kotlin 临时副本。
- 金样：`BayerDemosaicTest` 新增独立 Kotlin oracle，覆盖四种 CFA 和两种插值。`FitsIntegerPreviewTest` 使用独立窗口、去马赛克和色调实现。`Lp700PreviewRecipeTest` 使用独立完整图像 oracle，并继续验证缩略图复用 recipe。ASTAP 真实弱 CFA 文件继续核对固定 SHA-256。
- 验证：`imaging_codec` 38 项 Rust 测试通过。定向 JVM 7 个测试类共 34 项通过。全量 JVM 2,000 项通过，0 失败、0 错误、0 跳过。Android 14 x86_64 模拟器 6 项定向 instrumentation 通过，覆盖 DirectByteBuffer FITS、LP700、ASTAP 部分写入取消、SER 预览和 Vulkan CPU 等价。

## RUST-16A1：叠加显示整帧处理

- 状态：完成（2026-12-15）。
- 范围：`StackPostProcessor.process` 的整帧背景修正、自动白平衡、滤镜、多尺度显示映射、色调曲线、高光压缩和色域限制迁入 `app/src/main/rust/imaging_codec/src/stack_display.rs`。JNI 入口为 `stackProcessFull`。
- Kotlin 保留 RAW 直通、背景模型拟合、`PreparedStack` 的流式预览 `prepare`/`writeRow`/`writePreviewRow`、Bitmap/PNG/FITS 输出编排和任务取消接线。Rust 库或符号缺失时直接报错，不执行 Kotlin 整帧回退。
- 正确性：`StackPreparedProcessingTest` 继续按 Float 原始位比较旧 Kotlin 金样，10 个固定像素/背景摘要未修改即通过。Android x86_64 另外逐 Float 比较 Rust 整帧输出与保留的 Kotlin 标量 `PreparedStack` 路径，覆盖 RGB、自动白平衡、锐化和局部对比。
- 边界：JNI 拒绝源/目标数组别名；取消不发布整帧结果；Rust 测试覆盖无效 preset、取消、Java 的 NaN/负零排序语义和确定性。
- 验证：`imaging_codec` 44 项 Rust 测试、Clippy 和 doc-tests 通过；目标 10 个 JVM 测试类 50 项通过；隔离构建其余 JVM 回归 1,983 项通过；Android 14 x86_64 模拟器 6 项通过。
- 性能：`scripts/benchmark_stacking/PostProcessingPerformance.kt` 使用 1024×768 RGB、固定种子 `20261215`、warmup 8、测量 24、`-Xms512m -Xmx512m -XX:+UseG1GC -XX:ActiveProcessorCount=2`。在同一 JVM 内通过隔离类加载器交替运行旧 Kotlin 与 Rust，正向、反向合计 6 轮，全部校验和一致。无背景模型用例用于隔离本轮迁移的显示内核，排除仍由 Kotlin 执行的背景拟合成本。

| 用例 | Kotlin 平均 p50 | Rust 平均 p50 | 变化 | Kotlin 平均 p95 | Rust 平均 p95 | 变化 |
|---|---:|---:|---:|---:|---:|---:|
| 默认显示内核 | 226.45 ms | 209.75 ms | -7.37% | 281.39 ms | 242.12 ms | -13.96% |
| 锐化 + 局部对比内核 | 362.82 ms | 361.08 ms | -0.48% | 418.97 ms | 397.53 ms | -5.12% |

按单次平均耗时计算，默认内核由 232.66 ms 变为 214.36 ms，下降 7.86%；锐化加局部对比内核由 367.19 ms 变为 363.50 ms，下降 1.01%。优化包括省略 brightness 为 1.0 时的逐像素幂运算、预计算多尺度归一化坐标，以及按行更新纵向模糊窗口。启用背景模型时仍包含 Kotlin 共有的背景拟合耗时，端到端结果受宿主负载影响较大，因此不作为 Rust 内核收益结论。上述数据只证明宿主 JVM/JNI 软件性能，不标记为 Android 真机性能。

## RUST-17：行星配准、多层参考与逐点选帧

- 状态：完成（2026-12-16）。
- 范围：`planetary_stack` 新增 RGB 亮度转换、全局与多点 NCC 配准、局部位移提示、边缘残差、多层参考帧累积、逐点 top-K 选帧、加权贡献 mesh 和权重分母累加。`LivePlanetaryEngine` 的亮度准备和参考生命周期直接使用 Rust。
- Kotlin 边界：保留 SER/内存帧读取、质量索引文件、JVM/系统内存准入、进度回调、取消、参考候选排序、逐点贡献并集和最终结果导出。像素配准与权重计算不保留生产 Kotlin 回退。
- 正确性：Rust crate 15 项测试通过，覆盖 identity、非平凡 warp、参考累积、取消、加权分母、采样覆盖阈值、top-K 排序和点选择。行星定向 JVM 7 个测试类共 49 项通过，校验和保持一致。新增 Android instrumentation 覆盖 packaged registration、reference、weighted accumulator、point selector 和取消。
- 性能：`scripts/benchmark_planetary/Run-Benchmark.ps1` 以 `ca76e1d` 为 Kotlin 基线、Release Rust DLL、JDK 21、2 个活动处理器，使用 3 个独立 JVM，每个 JVM 预热后测量 7 次。`512×384`、8 帧总 p50 由 725.34 ms 降至 639.11 ms，下降 11.9%，叠加 p50 下降 16.8%，p95 下降 16.4%。`1024×768`、6 帧总 p50 由 1370.37 ms 降至 1298.43 ms，下降 5.3%，叠加 p50 下降 17.0%，p95 下降 10.6%。所有输出校验和一致。原始结果见 [planetary-rust-performance.json](testing/planetary-rust-performance.json)。

## 审查与推送

每个迁移项完成后：

```powershell
pwsh -NoProfile -File C:\Users\yao.su\.codex\skills\codexreview-loop\scripts\review-loop.ps1 start -Repo E:\Unity\IndigoObservatory -Revision HEAD
```

根据审查结果修复、反驳或记录延期项。审查收敛后提交：

```powershell
git add <迁移文件>
git commit -m "perf(rust): migrate <module>"
git push origin main
```

推送后在本文档记录提交哈希、测试命令和审查结论。
