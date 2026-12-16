# Indigo Observatory 的 Rust 重构计划

**新增的计算与确定性决策优先使用 Rust，首个迁移候选为相机软件像素合并（SoftwareBinning）。** 先在同一台 arm64 手机上测量现有路径，再按整帧迁移。只有输出、错误处理、缓冲区归属和端到端性能全部通过验收，才切换默认实现。第二批复用这套验证方法处理录像。设备控制和序列执行权继续由 Kotlin 持有。

计划基线为 2026-12-13 的 `main`，提交 `8c21ae3`，版本 1.1.1（78）。本文给出拟议工作，实施状态以 [Rust 迁移清单](RUST_MIGRATION_TODO.md) 为准。现有 [P0 交互任务](../TODO.md) 优先级不变。迁移期间保持界面、公开接口、文件格式、设备操作和版本号稳定。

## 1. 工作量分布

统计 `git ls-files app/src/main` 返回的受控文件，按物理行计入注释、空行和文件内测试。排除子模块内部、外部二进制、私有覆盖文件、生成物、独立测试目录和着色器。C/C++ 包括 `.c`、`.cpp`、`.h` 和 Eigen 无扩展名源码。分类以 [CMake](../app/src/main/cpp/CMakeLists.txt) 和 [Gradle](../app/build.gradle.kts) 为依据。

| 分类 | 文件数 | 行数 | 后续处理 |
|---|---:|---:|---|
| Kotlin 的 `ui/`，含 ViewModel | 153 | 50,093 | 保留 Compose、状态发布与导航，提取其中可独立验证的计算 |
| Kotlin 的其他目录 | 418 | 71,155 | 逐项识别计算、规则、平台调用和设备操作 |
| Rust 的 8 个项目内 crate | 26 | 12,448 | 扩展已有实现，保留现有 JNI 库名 |
| C/C++ 适配与兼容代码 | 7 | 2,254 | 6 个编译源文件与 `zwo_676mm_compat.h`，限制增长 |
| PHD2 与 Eigen 外部参考 | 0 | 0 | 从外部仓库按固定提交读取，不再进入本仓库文件树 |
| QHY、ToupTek、Purism 等外部头文件 | 9 | 15,760 | 维持依赖，部分头文件包含实现 |

当前受控 C/C++ 共 18,014 行。PHD2 与 Eigen 的 152,994 行外部参考已移出仓库。
剔除外部厂商头文件后，Kotlin、Rust 和 C/C++ 合计 135,950 行，Rust 约占 9.2%。
Kotlin 共 121,248 行，`ui/` 占其 41.3%。这些比例只描述源码规模，运行耗时和
APK 体积需要另测。

**当前 Rust 能力。** `planetary_stack`、`demosaic`、`calibration`、`dwt_stack`、`imaging_codec`、`phd2_guiding`、`solar_scan`、`iris_model` 和 `vulkan_bayer` 已接入 Android 与主机测试构建。手机深空流程使用 Rust PWS 加权 shift-and-add，避免 Drizzle 的每帧重投影工作平面。Drizzle 保留给行星、显式研究和数值测试。2026-12-14 已删除 VNG、双线性、DDFAPD、行星 warp 和校准路径的 Kotlin 生产回退。参见 [v1.1.1 验证记录](releases/v1.1.1.md) 和 [PHD2 外部参考仓库](PHD2_EXTERNAL_REFERENCE.md)。

**需要核对的版本。** `AGENTS.md` 记录 MJSol'Ex `2b047d9`，当前 Git 子模块指针、发布说明及 [AGPL 源码交付记录](../AGPL_SOURCE_DELIVERY.md) 指向 `9986a75`。两个版本包含 FITS、光谱和校正差异。保存现状并分别记录提交与补丁状态，在专项核对完成前冻结太阳重建依赖。维持 `default-features = false`、现有 JNI 职责和 APK 体积检查。

### 2026-12-13 本地复测

| 范围 | 在 Windows 主机上执行的检查 | 结果 |
|---|---|---|
| 当前应用 | `./gradlew.bat :app:testDebugUnitTest`，汇总 Gradle XML | 2,016 项通过，0 失败，0 跳过。含行星配准、Lint 和 Android JNI 定向验证 |
| 8 个 Rust crate | 各自执行 `cargo test --offline --locked --manifest-path <Cargo.toml>` | 81 项通过，0 失败，0 忽略。深空 5、行星 4、去马赛克 5、校准 7、DWT 23、编解码 8、导星 20、太阳 9 |
| MJSol'Ex | 对 `9986a75` 逐一执行 6 份 `mjsolex-*.patch` 的 `git apply --reverse --check` | 全部通过，保留当前子模块与补丁状态 |

这些结果仅建立现有实现的主机基线。本文引用的 52 个测试类中，38 个包含在本次 JVM 回归内，另 14 个为 Android 设备测试，本次未运行。新旧差异比对、真机性能、硬件及现场验证仍待实施。

## 2. 新功能的语言选择

| 代码位置 | 默认职责 | 约束 |
|---|---|---|
| Rust 计算模块 | 新增的整帧变换、科学计算、可批处理的匹配与统计、独立协议编解码、确定性决策 | 输入显式包含单位、布局、时刻和状态。返回数据或待执行动作。可脱离 Android 测试 |
| Kotlin 适配与业务流程 | Compose、ViewModel、协程、权限、Camera2、MediaCodec、文件事务、服务、设备连接和停止 | 继续持有任务、时钟、会话、缓冲池和指令执行权。相机、架台、配件各自独立 |
| C/C++ 原生适配 | 厂商 SDK、USB 文件描述符、回调、ABI 兼容 | 新增 C/C++ 限于确有原生接口约束的适配，代码评审需标明 SDK、资源归属和测试设备 |

- 对新增领域功能，设计时先写 Rust 接口和对应测试。需要逐字段跨 JNI、只有一次简单判断或强依赖 Android 状态时，保留 Kotlin，并在评审中说明原因。
- 对存量代码，先测量调用频率、耗时、内存、复制次数和异常路径。优先选择有实测开销、跨路径重复或明确维护风险且能回放的单元。缺少性能数据时先采样，收益不足时保留原实现。
- 优先在现有 crate 内按职责拆文件。纯 Rust 函数只操作切片和有界结构，JNI 层处理参数校验、异常和资源释放。跨领域复用达到两个实际调用方再抽取共享 crate。新增路径依赖需同时声明 Gradle 的主机及 Android 构建输入，验证只改依赖也能触发重建。
- 每次发布分别跟踪新增领域功能采用 Rust 的项数及例外、通过验收并切换的单元数、仍在维护的双实现、JNI 复制量、耗时和峰值内存。以功能清单复核，避免用删除第三方源码、行数配额或新增 JNI 包装衡量成果。

### 拟议的模块划分

| 方向 | Rust 代码放置建议 | Kotlin 调用粒度 |
|---|---|---|
| 帧转换与录像 | 复用 `imaging_codec`，将合并、科学样本转换、NV12 转换分为独立模块 | 一次处理一帧，分别指定只读输入、独占输入或可复用输出 |
| 叠加与导星 | 行星质量测量放入 `planetary_stack`。导星测量与现有 `phd2_guiding` 数值滤波分模块 | 每次提交一幅图像与一个或多个 ROI，返回统计值及状态 |
| 协议与序列 | 首个验证通过的领域单元接入时，再考虑新增 `observatory_domain`，按 `protocol`、`sequence` 隔离代码，JNI 入口单独放置 | 一次解析完整响应或计算一次事件转移。返回领域数据，保留现有 Kotlin 类型和上层调用方式 |
| 天文与指向 | 将坐标变换、投影及解算拆为独立 Rust 模块，先由同一领域 JNI 库导出 | 一次传入星表批次或一次解算请求，避免逐星调用。明确角度、时标、历元与图像方向 |

首批直接复用现有构建。若需加入第 9 个 JNI 库，先测量 APK 增量、装载耗时与失败影响。保持既有库各自的装载时机，避免一次性合并 8 个库扩大故障范围。

## 3. 分批实施

以下是单人全职开发和自动化验证的初估，以人日计。设备借测、晴夜实拍、问题修复和版本观察期另算。先安排第 0、1 批，共 **8–13 人日**。试点完成后按实测 JNI 成本和样本缺口重估后续工作。每个编号单独评审、切换和回退，同一批内也按表中顺序逐个实施。

| 顺序 | 工作项 | 迁移范围与保留职责 | 主要风险与放行条件 | 初估 |
|---|---|---|---|---:|
| 0 | RUST-09 基线 | 为旧实现建立可重复输入、预期输出、设备测量和故障记录。记录每个库加载失败时的现有行为 | 原实现重复运行稳定。主动篡改一个像素、一个元数据字段及一个动作次序，比较器均能报错 | 3–5 |
| 1 | RUST-10 软件像素合并 | `camera/SoftwareBinning.kt` 的 5 个像素循环进入 `imaging_codec`。Kotlin 管理倍率选择和缓冲池 | 中。整帧逐字节一致，原始录像、预览和静态保存数据来源保持一致。详见第 4 节 | 5–8 |
| 2 | RUST-11A/B 录像 | A 迁移 `RawRecordingNormalizer.convert` 的样本转换。B 迁移 `Mp4YuvConverter` 的 NV12 变换与缩放。保留文件、队列、MediaCodec 和提交事务 | 中高。先比对只读输入，再测独占副本原地转换。科学录像和显示录像分别验收 | 8–14 |
| 3 | RUST-12A/B 预览与叠加 | A 先评估 `FrameProcessor.computeHistogram` 和整帧 CPU 映射。B 按测量结果选择 `PlanetaryQualityEstimator.measure`、`BackgroundGradient` 或 `StackPostProcessor` 的一个热点 | 中高。保留 Bitmap、Vulkan 路由和工作区预算。排名、拒绝原因、内存准入和取消一致 | 8–15 |
| 4 | RUST-07A 配件与架台协议 | 先做 `GeminiPowerProtocol.parseStatusDetailed`，再逐个评估 `OasisHidProtocol`、`ZwoEafProtocol`、`MountProtocolCodec`、`SkyWatcherMotorCodec`。先解码，编码仅离线比对 | 高。保留串口、HID、网络、写入、重试和 STOP 路径。读回、错误类型与报文逐项一致，有对应实机再启用 | 8–15 |
| 5 | RUST-07B 指向与天文计算 | 先处理 `CoordinateTransform` 相关批量坐标计算，再评估 `WideFieldStarExtractor`、`WideFieldSolver`、`PolarAlignmentCalculator`。保留相机、传感器时间线与校准有效性检查 | 高。坐标约定、候选排序、歧义拒绝、到位判定全部通过。先离线回放，再做独立夜间验证 | 12–20 |
| 6 | RUST-07C/D 序列 | C 提取 `SequencePolicy` 的条件和触发器决策。D 在虚拟硬件下逐项验证 `SequenceEngine` 的状态转移。`SequenceRuntime`、服务、协程、持久化和设备执行保留 Kotlin | 很高。恢复时零重复曝光，取消后零新增动作。虚拟硬件、进程恢复、手机和真实设备按层验收 | 15–25 |
| 7 | RUST-13 导星扩展与清理 | 帧重建、检测、匹配、质量、滤波、诊断星图和校准状态机迁入 `phd2_guiding`。Kotlin 保留设备、协程、STOP、持久化和界面 | 完成。82 组单星 fixture、滤波/PPEC/MassChecker 金样、校准取消与闭环测试通过；真实设备覆盖单列 | 完成 |
| 8 | RUST-14A Iris MOC3 | 用纯 Rust `mocari` 替代 PurismCore C/JNI，保留 42 帧 UV 金样 | 168 个 Float 逐位一致，Android 动画测试通过 | 完成 |
| 9 | RUST-14B Vulkan Bayer | 用 Rust `ash` 替代 C++ 主机层，保留 GLSL compute shader | 全部 CFA、插值、尺寸、对齐、取消和降级一致 | 完成 |
| 10 | RUST-15A FITS 显示 | FITS 整数预览、LP700 和 8 位 Bayer CPU 路径迁入 `imaging_codec` | 独立像素 oracle、取消、映射与 Android JNI 通过 | 完成 |
| 11 | RUST-15B ASTAP 输入 | Gray 与 Sum2 求解输入转换迁入 `imaging_codec` | 真实弱 CFA 固定摘要、端序、取消和文件事务通过 | 完成 |
| 12 | RUST-17 行星高精度叠加 | 配准、亮度、多层参考、逐点选帧和加权累加迁入 `planetary_stack` | 定向 JVM/Rust/Android JNI 通过；固定合成场校验和一致，512×384 总 p50 下降 11.9%，1024×768 叠加 p95 下降 10.6% | 完成 |

截至 2026-12-16，RUST-09、RUST-07C/D、RUST-13、RUST-14A/B、RUST-15A/B 与 RUST-17 已完成。统一证据和剩余硬件覆盖见
[Rust 统一验证矩阵](RUST_VALIDATION_MATRIX.md)及[迁移清单](RUST_MIGRATION_TODO.md)。

**依赖与停止条件。** 第 0 批为共同前置。第 2、3 批复用第 1 批的帧接口与验证设施。第 4、5 批可在试点通过后按设备和数据可用性调序。第 6 批涉及设备的动作需先完成相应协议和指向回放。某项在原始测量、差异比对或真机验证阶段未通过时，隔离该项，继续其他独立单元。禁止把算法优化、参数调整、界面重做和语言迁移放进同一次切换。

### C/C++ 的处置

1. 保留 `qhyccd_jni.cpp`、`qhy_usb_transfers.cpp`、`toupcam_jni.cpp` 和 `usb_helper_jni.cpp` 的资源管理。QHY 传输取消与释放互斥、ToupTek 回调线程、USB 文件描述符归属均依赖具体 SDK。以后只有发现可分离的计算且能回放，才提取为 Rust 函数。先用 `scripts/tests/qhy_usb_transfers_test.cpp` 和 `UsbFdOwnershipInstrumentedTest` 固定行为。
2. Vulkan Bayer 主机层已迁入 Rust `ash` 实现，保留原有 GLSL 计算着色器源码和预编译 SPIR-V。Iris 已改用纯 Rust `mocari` 求值 MOC3，并以旧 PurismCore 的 168 个 Float 输出作为逐位金样。两条 JNI 路径继续使用原库名，Kotlin 调用边界不变。
3. 冻结 ZWO 的 `libusb-1.0.so` 和 7,042,880 字节官方 `libASICamera2.so`。核对 ZWO、QHY、Player One 的 `libusb-1.0.so`、`libusb1.0.so`、`libusb-1.0-po.so` 各自 SONAME 与依赖指向，禁止用 `pickFirsts` 覆盖冲突。保持 JNI 包名与既有导出。详见 [原生库说明](../app/src/main/jniLibs/README.md)。

## 4. 首个试点的工作单

入口为 [SoftwareBinning.apply](../app/src/main/java/com/indigo/mobileobservatory/camera/SoftwareBinning.kt)。[CameraViewModel](../app/src/main/java/com/indigo/mobileobservatory/ui/viewmodel/CameraViewModel.kt) 在帧回调、单次拍摄和显示帧保存等路径使用它。[硬件倍率协商](CAMERA_BINNING.md) 与 [CFA 色彩规则](CAMERA_COLOR_AND_SER_CFA.md) 维持原有语义。试点限于相机软件合并，叠加 ROI 的合并顺序保持独立。

### 4.1 可分别交付的步骤

- [ ] **09.1 记录基线。** 使用固定种子生成合成帧，补充脱敏实拍帧。逐例记录提交、输入字节摘要、格式、端序、尺寸、倍率、帧元数据、预期输出与异常。原始样本只读。大文件保留于本地 `out/`，入库仅放可分发的小样本、生成器与摘要。
- [ ] **09.2 测量成本。** 用相同输入对比直通、2×、3×、4×，包含小 ROI、常用全幅和目标设备允许的最大画幅。分别记录单次合并时间、采集至预览和采集至写入时间、缓冲复用、丢帧与内存。确认合并发生在所测路径，记录硬件和软件各自倍率。
- [ ] **10.1 固定旧行为。** 扩充 `SoftwareBinningTest`、`SoftwareBayerBinningTest`。测试目录保留独立 Kotlin oracle 与手算金样，生产代码不保留回退循环。用相同尺寸和编号但不同字节的反例验证比较器。`FrameData.equals()` 仅比较 `frameId`、宽和高，不能作为帧等价判据。
- [ ] **10.2 实现纯函数。** 拟在 `app/src/main/rust/imaging_codec/src/binning.rs` 增加 `bin_into(src, dst, layout, factor)`，依次覆盖 Mono、RGB、Bayer。预先检查尺寸乘法、两端长度、布局和重叠。使用足够宽的整数累加，保持原有整除截断。测试无 Android 依赖。
- [ ] **10.3 接入 JNI。** 复用 `libimaging_codec_jni.so`，Kotlin 继续持有 `ReusableByteArrayPool` 和 `owned` 集合。一次调用完成一帧。先用稳定的显式格式码，禁止依赖枚举声明顺序。核对源和目标数组身份，失败与取消时归还目标一次，丢弃未完成输出。
- [ ] **10.4 差异验证。** 强制旧实现与强制 Rust 分别跑同一语料，断言实际使用的后端及调用次数。在测试构建对只读样本做双算，始终发布旧结果。内存不足时转为离线重放。记录首个不同字节、坐标、通道、期望值与实测值。
- [ ] **10.5 验收与切换。** 用 `ColourBinningInstrumentedTest`、`CameraCfaPipelineInstrumentedTest` 和 `PreviewPipelineLifecycleInstrumentedTest` 验证调用链，再用 arm64 实机验证软硬件混合倍率、切换 ROI、停止重启和原始录像。原生库不可用或计算失败时明确报错，不执行 Kotlin 像素回退。

### 4.2 最小用例矩阵

| 场景 | 期待结果 |
|---|---|
| `bin <= 1` 或输出任一维为 0 | 返回同一帧对象。无缓冲借用、无 JNI 调用 |
| Mono8/10/12/14/16，RGB24/48，四种 Bayer 排列各 8/10/12/14/16 位 | 覆盖 [CameraModels](../app/src/main/java/com/indigo/mobileobservatory/camera/CameraModels.kt) 中全部 27 种格式。双字节样本覆盖大小端，单独覆盖省略 traits 的路径。按存储值求平均，格式和有效位解释不变 |
| 2×、3×、4× 与 `24×24`、`11×9`、最小可合并尺寸，暗场、饱和、斜坡和固定随机样本 | 输出宽高向下取整。Bayer 按原相位间隔 2 采样，最后不完整单元按实际样本数平均。RGB 各通道独立 |
| 已知答案 | Mono8 的 2×2 输入 `[0, 10, 40, 50]` 输出 `[25]`。8×8 的 RG8 按行写入 0 至 63，2× 合并后左上 2×2 单元从上到下依次为 `[9, 10, 13, 14]` 和 `[17, 18, 21, 22]` |
| 复用、异常与取消 | 逐字节检查源未变，逐字段检查 `frameId`、`timestamp`、`captureGeneration`、`previewOnly`、`pixelFormat`。新目标首次归还成功，二次归还和归还源均失败。截断、溢出和别名在写入前被拒绝。停止后旧代次结果不得发布 |
| 真实链路 | 保持 SER/PSER 原始录制与显示分支分离。核对 FITS、MP4 各自的尺寸、颜色、元数据及已显示帧保存来源。只有被调用方独占的缓冲区可原地写入 |

对原实现尚未定义的非法输入，单列安全校验与错误映射。发现原版本身有缺陷时，保留原始差异证据，另行修复和评审后再更新基线。

### 4.3 当前实施结果（2026-12-13）

`SoftwareBinning` 的生产像素循环已全部移除，`apply` 只调用 Rust。测试源码保留独立 Kotlin oracle 和固定摘要用于行为验证。原生库缺失、JNI 失败、非法输入或 Rust panic 都会终止本次处理并返回明确错误，不执行 Kotlin 像素回退。

| 验证项 | 结果 |
|---|---|
| Rust 算法 | `imaging_codec` 共 15 项通过，新增 7 项覆盖 Mono/RGB/Bayer、大小端、溢出和安全拒绝 |
| JVM 独立差异 | 测试目录 Kotlin oracle 对 27 种像素格式乘 2×、3×、4×和两种端序逐字节比对。生产 Kotlin 像素循环已删除，源数据、格式、帧编号、时间戳、采集代次和预览标记保持 |
| Android JNI | Android 34 x86_64 模拟器 2 项通过，Java 与原生缓冲区的别名和截断输入在写入前拒绝 |
| 性能采样 | 2048×2048 BAYER_RG16、2×。迁移前 Kotlin 基线中位 44.80 ms，强制 Rust 后 5 轮中位 8.32 ms，约为 5.39×提升。该数据含 JNI，不含后续消费者，且来自软件渲染模拟器 |
| 构建与打包 | arm64 Debug APK 包含 `libimaging_codec_jni.so` 和 `Java_com_indigo_mobileobservatory_camera_SoftwareBinningNative_bin`。x86/x86_64 仪器测试 APK 已实际安装并运行 |
| 全量回归 | JVM 1,964 项通过，0 失败，0 跳过。Android 测试源码、Debug APK 和 Lint 编译通过 |
| 独立审查 | CodexReview `cr-20261213-223457-93e589` 完成两轮 AIS 高强度审查，Rust 专项复核后 findings 仍为空 |

相机相关仪器测试在模拟器上定向运行 24 项，23 项通过。`CameraCfaPipelineInstrumentedTest` 的照片/FITS 时间断言相差 33 ms，失败点为 `FITSWriter` 对比相机墙钟时间戳，软件像素合并测试本身通过。该项保留为独立时序问题，未在本次迁移中修改。详细 XML 在 `out/rust-stage1/camera-cfa-timing-failure.xml`。

`RUST-10` 的软件实现验收已经完成。主机和 Android 模拟器验证了功能、JNI、固定摘要、性能和错误路径，arm64 交叉构建、APK 打包与导出符号也已核对。兼容 arm64 真机的负载、内存和冻结样本验证属于独立硬件覆盖矩阵，不改变本次软件迁移的完成状态。当前连接的实体手机仅有 `armeabi-v7a`，不能运行本项目的 `arm64-v8a` 安装包。生产路径保持强制 Rust，不因硬件测试排期恢复 Kotlin 回退。

### 4.4 批次 2、3 实施结果

- `RawRecordingNormalizer` 的样本转换已进入 `imaging_codec`。独立目标缓冲和独占缓冲原地压缩均通过逐字节测试。
- `Mp4YuvConverter` 的 Mono、RGB、Bayer NV12 转换、白平衡、缩放和大型 Bayer 并行路径已进入 Rust。
- `FrameProcessor.computeHistogram` 的逐像素统计已进入 Rust。Kotlin 保留高位布局探测和拉伸点计算。
- `PlanetaryQualityEstimator.measure` 已进入 `planetary_stack`。JNI 测试验证了评分、黑帧拒绝、ROI 隔离和取消回调。
- `imaging_codec` 26 项与 `planetary_stack` 8 项 Rust 测试通过。全量 JVM 回归 1,966 项通过。
- Android x86_64 新增 7 项 JNI 测试通过，已有 MP4 写入与相机录像集成测试 7 项通过。
- CodexReview `cr-20261214-001458-a21e3f` 第一轮发现 Bayer 绿色插值窄化回归。修复后第二轮复核无 findings。

## 5. 原功能回归矩阵

下表列出现有回归入口和需要补齐的验证场景。测试类名可在 `app/src/test`、`app/src/androidTest` 查找。保留原有断言，单独增加强制调用 Rust 的测试。每个测试必须能报告后端，避免库缺失导致两次都走旧实现。

| 功能 | 必须验证的行为 | 现有回归入口 |
|---|---|---|
| 科学录像与文件 | 覆盖 12 位全部 4,096 个码值、大小端、左右对齐、BGR、奇数 ROI、CFA 和截断。对比 SER/PSER 帧、位偏移、FITS 头与读回值。录制副本原地转换失败即丢弃。写入失败不得发布残缺结果 | `RawRecordingNormalizerTest`、`RawRecordingBufferReuseTest`、`SERPrecisionReaderTest`、`FITSWriterTest`、`RecordingWriterFailureTest` |
| MP4 与预览 | 编码前 Y 和交错 UV 有效字节、步幅、色彩、白平衡、直方图各桶一致。编码后核对解码尺寸、帧数、时间顺序和颜色。保持预览背压与原始科学帧分离 | `Mp4YuvConverterTest`、`Mp4InputPlanesTest`、`Mp4WriterInstrumentedTest`、`PreviewBackpressureTest`、`WhiteBalanceFrameInstrumentedTest` |
| 叠加和校准 | 全图与区域一致，参考帧及入选序列、有效覆盖、边缘、非有限值、内存拒绝和取消后复用均保持。原有 OpenCV、Menon 参考样本继续运行 | `DeepSkyAlgorithmsTest`、`PlanetarySearchRegressionTest`、`PlanetaryPipelineIntegrationTest`、`StackMemoryBudgetTest`、`DdfapdReferenceTest`、`VngDemosaicerTest` |
| 配件和架台 | 回放正常、分段、粘连、空帧、畸形、超时、断连和过期响应。核对未知状态、方向、符号、字节序、错误码与顺序。只读连接零写入，手动松手停止与全局 STOP 保持各自行为 | `GeminiPowerProtocolTest`、`OasisHidProtocolTest`、`ZwoEafProtocolTest`、`MountProtocolCodecTest`、`SkyWatcherMotorCodecTest`、`MountReadOnlyLoopbackTest`、`PrecisionGotoStopCrashInstrumentedTest` |
| 坐标、指向和极轴 | 双方使用同一时刻、站点与光路。区分赤经小时和角度、J2000 与当日历元，覆盖角度跨零、极区、南北半球、折射、镜像与退化星场。保持手机宽场解算与外接 ASTAP 路由，歧义不得转成功 | `CoordinateTransformTest` 的 ERFA 样本、`EquatorialEpochTest`、`WideFieldSolverTest`、`WideFieldPositionAngleTest`、`PlateSolveRoutingTest`、`PolarErrorDeterminationTest` |
| 序列与历史数据 | 使用固定时钟、时区、节点标识和事件流。覆盖跨午夜、空信号、无穷值、翻转一次、并行取消、跳过、失败与进程重启。旧 NINA JSON、会话和清单可读取。曝光发出前先记账，已发未确认的曝光不自动重放 | `NinaCompatibilityAcceptanceTest`、`SequenceEngineTest`、`SequenceInterruptedRunTest`、`VirtualSequenceHardwareTest`、`SequenceCaptureServiceTest`、`SequenceSessionInstrumentedTest` |
| 导星与太阳扫描 | 维持 PHD2 620 周期及 `1e-10` 原容差，独立核对质心、丢星、停止和脉冲方向。太阳样本使用同源 SER，检查取消、产物和原片处置 | `Phd2FilterReferenceTest`、`Phd2StarReferenceTest`、`GuideFitsReplayTest`、`GuideSafetyTest`、`SolarScanFeatureTest`、`SolarSlitMotionTest` |
| 应用端到端 | 保留星图跟随、工作光路、零位用语、赤道式与经纬式能力、全局 STOP、旋转与返回后的任务状态。用旧版素材和配置执行升级与回退演练 | [设计决策](DESIGN_NOTES.md)、`ObservatoryWorkflowInstrumentedTest`、`StarMapPointingFollowInstrumentedTest`、`CaptureMountPadInstrumentedTest`、`UnifiedStackWorkflowInstrumentedTest` |

**比较方法**

- 整数、布尔、枚举、格式、异常类型、可见错误信息、报文字节、持久化字段及顺序要求完全一致。固定时间、随机种子与输入顺序。容器包含动态字段时，先固定生成条件，仍无法固定的字段逐个说明并验证语义。
- 浮点优先逐值一致。对已有数值标准，继续执行原测试和独立参考值。迁移差异另行给出单位、绝对误差、相对误差、最大误差位置及依据。角度按最短角距比较。没有获准误差预算时，任何差异均待审。禁止根据失败结果放宽容差。接受、拒绝、排序、停止和控制方向必须一致。
- 对并发路径，记录有因果关系的事件顺序、每条指令次数和最终状态。用虚拟时间注入超时、取消与断连，检查清理和互斥。真实设备只允许一个执行者。影子实现只读相同快照，禁止访问设备、落盘、修改共享状态或再次读取时钟。

## 6. 切换、回退与验收

### 接口安全

- Kotlin 先完成设备和内存准入。JNI 按帧、批或完整报文调用。校验尺寸乘积、偏移、行跨度、缓冲容量、端序与可写区域。绑定生命周期，调用结束后释放访问权，禁止跨调用持有临时数组地址或跨线程共享 `JNIEnv`。
- Rust 计算层使用安全代码和 `Result`。必要的 `unsafe` 限在 JNI 适配模块，逐处说明 `SAFETY` 条件。错误、取消、加载失败分别映射。禁止 panic 或 C++ 异常穿越 FFI。测试写入前、处理中和提交前取消，检查无半成品、无泄漏、无重复释放。
- 持续运行的状态机按会话固定实现。序列使用 `旧状态 + 事件 + 信号快照 → 新状态 + 待执行动作`。Kotlin 独占 `ExposureDispatchLedger`、资源锁、设备调用与清理。保留既有等待、重试和中断恢复语义。STOP 直接使用既有控制路径，不能等待影子比较。

### 放行规则

下列性能采样次数与阈值是试点建议值。第 0 批先量化自然波动，确定书面预算后再开始比较。

| 检查 | 通过条件 |
|---|---|
| 行为一致性 | 冻结样本 N/N 全部通过，零未解释差异。覆盖所有主动报错分支。新旧两种强制模式都跑过，切换路径无意外回退。原有回归无新增失败或跳过 |
| 科学与设备安全 | 独立参考、真实样本与边界场景通过。零额外设备指令、零误报成功、零重复曝光、零丢失已提交结果。实机能力矩阵逐项记录，缺少证据的型号或功能保留原路径 |
| 性能 | 固定机型、ABI、构建类型、输入和温度区间。预热后交替测量新旧各至少 5 轮，连续帧场景每轮至少 300 帧。比较各轮 P95 的中位数，包含 JNI、复制和排队。建议端到端 P95 增幅 ≤5%，丢帧率不升，STOP 与取消延迟不退化。噪声超出预算时重测 |
| 资源 | 记录 Java 堆、原生堆、进程 PSS、GC、全帧复制次数、热降频和 APK 分 ABI 增量。原有内存上限、最大可接收画幅保持，禁止新增常驻全帧副本。建议至少 30 分钟连续运行，反复开始与停止 20 次，检查缓冲池和句柄恢复 |
| 构建与维护 | 格式、Clippy、Rust 测试、JVM 全量测试、Android 测试编译、Lint、装包加载和新旧开关回退通过。核对导出符号、已有库名、许可和依赖锁。记录消除的重复实现或实测收益，未体现收益则暂缓切换 |

### 发布顺序与故障处理

1. **旧实现为默认。** 增加内部、按模块选择的测试策略。强制 Rust 时缺库或缺符号必须让测试失败。生产缺库按各模块已验证的旧行为处理。现有只支持 Rust 的模块维持明确失败机制。
2. **测试构建双算。** 对纯计算先离线回放，再做有资源上限的抽样。状态机只打印差异与预期动作。文件输出使用独立测试目录。避免在真实控制线程双算，记录脱敏样本标识与差异摘要。
3. **测试构建单独启用 Rust。** 完成模拟器和实机验证。以编译期默认值或内部测试配置控制模块，不新增用户入口。验证启用、停用和旧配置重启。按独立模块提交，发布前完成既有审查流程。
4. **正式切换。** 建议保留旧实现一个稳定发布周期。若发生崩溃、数据差异、超预算、停止失效或新指令，停止扩大范围。先停止并清理现有会话，核对设备实际状态和曝光账本。禁止中途切换后重发。下一会话用已验证的旧实现，新版已发布时用关闭该模块的修复版本恢复。
5. **移除旧生产路径。** 观察期和验收矩阵均通过、已演练回退后再单独删除。长期保留脱敏金样、参考测试和许可。清理后通过回退对应代码变更并重新构建恢复。存储结构升级另立任务，确保切回旧实现可读现有数据。

## 7. 执行与记录

在 `D:\Unity\IndigoObservatory` 的 `main` 上使用 PowerShell，Gradle 命令串行执行。以下是试点的验证入口。单项失败先调查，禁止覆盖原始预期值。

```powershell
# 首个试点已有的 JVM 测试。新差异测试由下方全量任务覆盖
.\gradlew.bat :app:testDebugUnitTest --tests '*SoftwareBinningTest' --tests '*SoftwareBayerBinningTest'

# 试点所属 crate，其他批次替换为各自的清单
$manifest = 'app/src/main/rust/imaging_codec/Cargo.toml'
cargo fmt --manifest-path $manifest -- --check
cargo clippy --locked --manifest-path $manifest --all-targets -- -D warnings
cargo test --locked --manifest-path $manifest

# 每批放行前
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebugAndroidTest :app:lintDebug
.\Build.ps1 -NonCommercial
```

- [Android CI](../.github/workflows/android-ci.yml) 已对当前 Rust crate 做格式、Clippy 与测试。新增 crate 时同步更新主机库、Android 库、CI 和打包检查。Rust 固定 1.95.0，NDK 25.1.8937393，CI 使用 cargo-ndk 4.1.2。
- `assembleDebugAndroidTest` 仅编译测试。用 [模拟器流程](EMULATOR_SEQUENCE_TEST.md) 验证 x86/x86_64，按 [设备流程](BUILD_AND_DEVICE_TEST.md) 验证 arm64-v8a 的真实加载和任务。模拟器通过后仍要实测相机与设备。性能构建关闭序列，序列验收使用启用该功能的构建。常规调试构建保持 `versionCode` 不变。
- 主机测试记录见 `app/build/test-results/testDebugUnitTest/`。每批在 `out/` 下按提交和设备隔离详细日志，入库只记录可复核的结论与可分发样本。将审查结果与以下记录一并写回 [迁移清单](RUST_MIGRATION_TODO.md)。

| 每项验收记录 | 填写内容 |
|---|---|
| 实现与数据 | 编号、旧版与候选提交、样本版本和摘要、设备/固件/ABI、实际后端、命令 |
| 行为与性能 | 匹配数/总数、首个差异、数值误差与单位、跳过及原因、P95、丢帧、内存、复制次数、停止延迟 |
| 决策 | 实机覆盖与未覆盖项、回退演练、审查结论、默认实现、观察截止条件、旧路径移除记录 |
