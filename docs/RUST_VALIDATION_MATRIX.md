# Rust 统一验证矩阵

本文汇总当前 Rust 迁移模块的参考数据、异常、取消、内存和 Android 验证入口。矩阵记录
可复核的自动化证据，不把未执行的设备验证写成通过。

## 基线记录格式

每条可重放基线至少记录以下字段：

| 字段 | 要求 |
|---|---|
| 输入 | 固定文件、生成器版本、维度、像素格式、字节序、随机种子和 SHA-256 |
| 配置 | 算法、倍率、ROI、阈值、时区、站点、目标坐标和 ABI |
| 输出 | 原始输出 SHA-256 或逐值参考；浮点记录单位、绝对误差和相对误差 |
| 状态 | 返回值、异常类型、错误文本、取消阶段、覆盖计数和资源归还 |
| 动作 | 设备动作类别、次数、因果顺序和 STOP/取消后的最后动作 |
| 证据 | 测试类、命令、报告路径、设备和提交 |

整数、布尔、枚举、格式、字节、元数据和动作顺序必须逐项一致。浮点采用各模块已经批准的容差。
比较器必须同时验证金样和故意篡改样本，避免只比较文件名、帧编号或尺寸。

## 统一矩阵

| 编号 | 模块 | 参考数据与数值证据 | 异常与取消 | 内存与资源 | 自动化入口 | 剩余覆盖 |
|---|---|---|---|---|---|---|
| RUST-01 | 深空累加器 | PWS 加权 shift-and-add、双线性采样、sigma 拒绝、M2、覆盖计数；QHY268M 全分辨率摘要 `f6e38affc3a260fc420a0c87986362bf02616dc8c871b354abbf93b7c3d09956` | `-3` 取消、越界、非有限输入、JVM heap 与 native/system 预算独立拒绝 | 26 MP 手机路径不使用 Drizzle；M2/coverage 上限、`releaseM2`、`release` | `DeepSkyAlgorithmsTest`、`StackMemoryBudgetTest`、`DeepSkyMaterialInstrumentedTest`、crate 单元测试 | arm64 真机长会话 |
| RUST-02 | 行星 warp 与累加 | identity、RGB、非平凡 mesh、Kotlin Float oracle | 取消、越界、NaN | 工作区复用、Double 累加、UInt16 coverage | `PlanetarySearchRegressionTest`、`PlanetaryPipelineIntegrationTest` | 大画幅真机峰值 |
| RUST-17 | 行星配准、多层参考与逐点选帧 | Rust/Kotlin 合成场、identity 与非平凡 shift、C++ 可选 SER 金样、加权累加与点选排序 | 参考失败、局部匹配失败、折叠 mesh、边缘不一致、取消 | native handle 显式关闭、参考累积器覆盖、逐点 top-K 和有效帧并集预算 | `NativePlanetaryStackTest`、`PlanetaryStackerTest`、`PlanetaryBufferReuseTest`、`PlanetaryCppRustParityTest`、`PlanetaryRegistrationInstrumentedTest` | 真实大画幅 SER、arm64 峰值与长序列 |
| RUST-03/04 | 双线性/VNG/DDFAPD | OpenCV 4.10 VNG、Menon DDFAPD、全部 CFA | 非有限值、奇数尺寸、无效 CFA、取消 | 四块 Double scratch、方向面、借出输出 | `VngDemosaicerTest`、`DdfapdReferenceTest`、Android demosaic 仪器测试 | arm64 相机端到端 |
| RUST-05A | BIAS/DARK/FLAT | 全画幅、区域、原图 row pitch、Kotlin Float oracle | JNI 别名、截断、非有限输出、取消后复用 | direct buffer、flat occupancy、内存预算 | `CalibrationTest`、`CalibrationStorageTest`、`StackMemoryBudgetTest` | 实体相机全尺寸校准 |
| RUST-05B | 星点检测与配准 | DWT 29 项测试、相似变换、PWS shift-and-add 与 Drizzle 数值 | 空场、退化匹配、取消 | 可复用工作区、预览检测、帧缓冲边界 | DWT Rust 测试、`DeepSkyAlgorithmsTest` | 行星 Drizzle 路径及 arm64 峰值 |
| RUST-06 | FITS/SER/PSER | 10/12/14 位打包、页边界、FITS 有符号样本 | 截断、畸形头、非法位深 | 区域解码、头部块边界 | `FITSWriterTest`、`SERWriterTest`、`SERPrecisionReaderTest`、`SERPreviewReaderTest` | 厂商大文件与慢存储 |
| RUST-07A | 配件与架台协议 | Gemini、Oasis、ZWO EAF、LX200、iOptron、Sky-Watcher 捕获帧 | 空帧、粘连、畸形、超时、断连、过期响应 | 报文长度、整数范围、零写只读 | 各协议主机测试、Android JNI 测试、loopback | 各实体型号兼容矩阵 |
| RUST-07B | 坐标、极轴与宽场解算 | ERFA、NINA、Astropy、合成星场、姿态先验 | 极区、跨零、退化场、歧义拒绝、取消 | 星点上限、三角索引容量、图像缓冲 | `CoordinateTransformTest`、`PolarErrorDeterminationTest`、`WideFieldSolverTest` | 真机相机、传感器和长时间性能 |
| RUST-07C/D | 序列条件与状态转移 | 固定时钟、站点、目标、触发器顺序、NINA JSON | 未知节点、无效表达式、丢失信号、暂停、跳过、STOP | 状态快照有界；曝光账本和恢复仍在 Kotlin | `SequenceEngineTest`、`SequenceInterruptedRunTest`、`VirtualSequenceHardwareTest`、`NinaCompatibilityAcceptanceTest` | Android 服务和实体设备回归 |
| RUST-08 | PHD2 数值核心 | PHD2 C++ 620 周期、Z-filter、4096 点 FFT | 丢星、停止、无效拟合 | 8192 点历史、固定工作区 | `Phd2FilterReferenceTest`、`Phd2StarReferenceTest`、`GuideFitsReplayTest` | 真实导星夜观测 |
| RUST-10 | 软件像素合并 | 27 种格式、2/3/4 倍、大小端、Kotlin oracle、语料摘要 | 别名、截断、溢出、缺库 | 复用池、所有权、源数组不变 | `SoftwareBinningTest`、`SoftwareBayerBinningTest`、Android JNI 测试 | arm64 真机大画幅 |
| RUST-11 | 录像规范化与 NV12 | SER/PSER、Mono/RGB/Bayer、Y/UV 逐字节样本 | 截断、非法布局、编码失败 | 原地压缩、复用 Y/UV、无整帧额外副本 | `RawRecordingNormalizerTest`、`Mp4YuvConverterTest`、Android JNI 测试 | 实体 MediaCodec 与厂商格式 |
| RUST-12 | 预览直方图和行星质量 | Mono/RGB 各布局、Laplacian、分位数、黑帧 | 取消回调、空 ROI、无有效样本 | 256/1024 桶、采样工作区、ROI 隔离 | 直方图测试、`PlanetaryQualityEstimator` 测试、Android JNI 测试 | GPU 预览与真机温度压力 |
| RUST-13 | 导星测量、滤波与校准 | 82 组 PHD2 单星 fixture、196 行滤波、620 周期 PPEC、超过 1,500 行 MassChecker、完整检测 Float 位摘要 `f3d1303b5b3d772b21fd0524f7ed2269c8304614f474cd685c77203d0a181178` | 丢星、质量变化、匹配丢失、退化矩阵、校准取消、回差确认失败、无效搜索窗口 | 有状态句柄按使用延迟创建并显式关闭、校准句柄 `finally` 释放、局部 Bayer patch 上限 | `Phd2FilterReferenceTest`、`Phd2MassReferenceTest`、`Phd2StarReferenceTest`、`GuideFitsReplayTest`、`GuideSafetyTest`、`GuideBacklashClearingTest`、`Phd2NativeInstrumentedTest` | 真实导星夜、实体相机与架台闭环 |
| RUST-14A | Iris MOC3 求值 | 旧 PurismCore 42×4 Float 金样，SHA-256 `96d2329947f73e10c13d698081455088e8d56a91dc7a16b36df14fb9ada67e34` | 空模型、超长模型、参数/结构不匹配、缺库 | 模型输入上限 65,536 字节，初始化内存 2 MiB 上限 | `iris_model` Rust 测试、`IrisPuppetInstrumentedTest` | 实体手机动画内存/帧率 |
| RUST-14B | Vulkan Bayer 预览 | 四种 CFA、两种插值、奇数尺寸、分条 halo，与 CPU 逐像素一致 | dispatch 失败、输出不一致、取消、非 Vulkan 设备降级 | 输入约 1.02 MiB、输出 1 MiB，驱动开销另计 | `VulkanBayerPreviewTest` | 骁龙/天玑真机 GPU 与功耗 |
| RUST-15A | FITS、LP700 与 8 位 Bayer | 独立 Kotlin oracle、真实弱 CFA、四种 CFA、两种插值、奇数尺寸、显示窗口和 LP700 recipe | 截断 FITS、非法头、取消、映射失败、输出别名 | 预览最多 1600 边、LP700 原位处理 | `imaging_codec`、FITS/LP700 JVM 测试、Android 成像输入测试 | 大尺寸真实 FITS 内存与设备耗时 |
| RUST-15B | ASTAP Gray 与 Sum2 | 真实弱 CFA 固定 SHA-256、8/16 位输入、16/32 位输出和 FITS 块补齐 | 截断输入、奇数尺寸、非法 BITPIX/BSCALE、取消 | 逐行流式处理，不保存整帧转换副本 | `AstapGrayInputTest`、`AstapSum2InputTest`、Android 成像输入测试 | 真实 ASTAP 进程耗时与低存储空间 |
| RUST-16A1 | 叠加显示整帧处理 | 旧 Kotlin Float 位金样、固定背景摘要、Android Rust/Kotlin 标量 oracle、三次性能校验和 | JNI 数组别名、非法 preset/参数、阶段取消 | 整帧输入/输出各一份；滤镜平面按参数分配 | `StackPostProcessorTest`、`StackPreparedProcessingTest`、`StackDisplayRustInstrumentedTest`、`imaging_codec` 单元测试 | 16 MP arm64 峰值和真机耗时 |

## 篡改检测

`RustBaselineTamperTest` 对三类单字段篡改执行反例验证：

| 类别 | 固定基线 | 篡改 | 必须观察到的失败 |
|---|---|---|---|
| 像素 | RGGB8 4×4 输入，2×2 输出为 `05 06 09 0a`，SHA-256 `e9434a7aa5d1b9d00a94a0c155da539876cd90d8cf37a80440bf2fb4161b70b0` | 翻转输出第 3 字节 | 报告首个不同字节索引 |
| 元数据 | 固定 schema、算法 `BILINEAR`、4 帧、source SHA-256；规范化摘要 `168814b93e3a619fa1a5a83b49c642b287050daeb1f290b94102aaaaa5cb0b8c` | 算法改为 `VNG` 或 source SHA-256 改为全 `f` | 报告规范化摘要不同 |
| 动作次序 | `SwitchFilter`、`TakeExposure`、`TakeExposure` | 交换前两项 | 报告首个次序不同的索引 |

动作基线来自真实 `SequenceEngine` 执行路径。像素基线来自生产 `SoftwareBinning` JNI 路径。
元数据基线固定结构用于验证规范化比较器，后续清单格式增加字段时必须同步更新摘要。

## 当前执行记录（2026-12-16）

| 检查 | 结果 |
|---|---|
| `observatory_domain` Rust | 39 项通过，0 失败、0 跳过 |
| Rust 静态检查 | `cargo fmt --check` 与 Clippy `-D warnings` 通过 |
| 序列定向 JVM | 114 项通过，包含全部 `sequence` 测试和 3 项篡改反例 |
| 全量 JVM | 2,022 项通过，0 失败、0 错误、0 跳过 |
| Android 34 x86_64 模拟器 | `SequenceSessionInstrumentedTest` 1 项通过，21.458 秒 |
| QHY268M 全分辨率深空 | `6252×4176`、4/4 帧、`dwt_pws_shift_add_sigma`；最终 12 项组合仪器测试 219.747 秒，heap 上限 576 MiB、准入预算约 461 MiB、Java 峰值约 352 MiB、native 峰值约 458 MiB |
| Android 构建 | `assembleDebugAndroidTest`、`lintDebug`、`assembleDebug` 通过 |
| Lint | 0 errors、475 warnings，警告均来自项目既有代码 |
| Iris Rust JNI | 2 项 Rust 测试和 6 项 Android 动画测试通过，168 个 Float 逐位一致 |
| Vulkan Bayer Rust JNI | 2 项 Android JNI 测试通过，覆盖全部 CFA、插值、尺寸、不一致和取消 |
| RUST-15A/B 定向 JVM | 7 个测试类共 34 项通过，0 失败、0 跳过，含真实弱 CFA 固定摘要 |
| `imaging_codec` Rust | 38 项测试通过，覆盖 FITS、Bayer 8、LP700、显示窗口和 ASTAP 输入 |
| RUST-15A/B 全量 JVM | 2,000 项通过，0 失败、0 错误、0 跳过 |
| RUST-15A/B Android | Android 14 x86_64 模拟器 6 项通过，覆盖 FITS 映射、SER 预览、Vulkan CPU 等价和 ASTAP 取消清理 |
| RUST-16A1 定向 JVM | 10 个测试类共 50 项通过，固定 Float 位金样、背景元数据、取消和预览误差限值一致 |
| RUST-16A1 Rust | `imaging_codec` 44 项通过，新增整帧显示、Java NaN/负零排序、非有限白平衡/锐化、无效参数和取消测试 |
| RUST-16A1 Android | Android 14 x86_64 模拟器 6 项通过，覆盖 mono/RGB、背景坐标、Rust/Kotlin 标量逐 Float 等价、别名拒绝和取消 |
| RUST-16A1 JVM 回归 | 隔离构建 1,983 项通过，0 失败、0 错误、0 跳过；排除 5 个并行未完成的行星测试文件，目标 10 个测试类 50 项已单独通过 |
| RUST-16A1 性能 | 隔离背景拟合后的 6 轮正反向桌面 JVM 内核对比：默认 p50 -7.37%，锐化加局部对比 p50 -0.48%、p95 -5.12%；校验和全部一致 |
| RUST-13 JVM | 导星包 130 项通过，覆盖检测、匹配、质量、滤波、校准状态机、取消和闭环 |
| RUST-13 Rust | `phd2_guiding` 20 项通过，`cargo fmt` 与 Clippy `-D warnings` 通过 |
| RUST-13 Android | Android 14 x86_64 `IndigoRustStage1` 上 `Phd2NativeInstrumentedTest` 5 项通过，覆盖 Mono/Bayer 检测、PPEC、Z-filter、匹配、RMS、质量历史、回差、校准状态机和诊断 Profile |
| RUST-13 全量构建 | 当前工作树 JVM 2,013 项通过；Debug APK、Android Test APK、Lint 构建通过；Lint 0 errors、493 warnings |
| RUST-13 审查 | CodexReview `cr-20261215-223952-4bc80a` 第二轮无 findings |
| RUST-13 性能 | 桌面 Release DLL：12 星匹配约 2.47 倍，MassChecker 约 7.80 倍；小 RMS/单轴滤波调用受 JNI 编组限制，生产纠偏已合并调用边界 |
| RUST-17 Rust/JVM | `planetary_stack` 15 项 Rust 测试通过；目标 7 个 JVM 测试类 49 项通过，0 失败、0 跳过 |
| RUST-17 Android | Android 14 x86_64 `IndigoRustStage1` 上 `PlanetaryRegistrationInstrumentedTest` 与 `PlanetaryQualityInstrumentedTest` 共 4 项通过 |
| RUST-17 性能 | 512×384 RGB 8 帧总 p50 下降 11.9%，叠加 p95 下降 16.4%；1024×768 RGB 6 帧总 p50 下降 5.3%，叠加 p95 下降 10.6%；校验和一致 |
| RUST-17 全量构建 | 当前工作树 JVM 2,016 项通过；Debug APK、Android Test APK 和 Lint 通过；Lint 0 errors、493 warnings |

模拟器覆盖生产序列引擎、Rust JNI、虚拟设备、FITS/session 写入、取消和恢复。实体相机、USB、
架台和导星型号仍未纳入本轮模拟器结果。

## 执行命令

```powershell
cargo fmt --manifest-path app/src/main/rust/observatory_domain/Cargo.toml -- --check
cargo clippy --offline --locked --manifest-path app/src/main/rust/observatory_domain/Cargo.toml --all-targets -- -D warnings
cargo test --offline --locked --manifest-path app/src/main/rust/observatory_domain/Cargo.toml
.\gradlew.bat :app:testDebugUnitTest --tests '*RustBaselineTamperTest' --tests '*Sequence*'
.\gradlew.bat :app:assembleDebugAndroidTest :app:lintDebug :app:assembleDebug
```

模拟器使用 `docs/EMULATOR_SEQUENCE_TEST.md` 的构建和定向测试命令。实体设备证据继续按
[设备流程](BUILD_AND_DEVICE_TEST.md)单独记录。

## 放行规则

- 金样与篡改反例都必须通过，篡改没有被检出时阻止合并。
- 任何新增错误分支、取消点、整帧缓冲或状态转移都必须增加对应矩阵行。
- 浮点容差变更必须单独记录依据，禁止为消除失败直接放宽容差。
- Android 模拟器通过只证明 JVM/JNI 链路。相机、USB、架台、导星和长会话仍需实体设备证据。
- 缺少当前硬件证据的项目保留明确限制，不将软件测试结果标记为真机通过。
