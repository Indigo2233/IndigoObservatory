# Host 观测计算与 Client 后期修图

[研究索引](README.md) · **首版远控可以只用 Android 上的 Rust。** 在浏览器渲染 Compose 界面需要 Web 运行时。靛空台的 Rust 计算核心是否另行编译为 Wasm，是一项独立选择。建议等客户端修图确有需求再引入。

## 2026-12-20 本轮计算与验证边界

- **Host 授权文件预览。** `/api/v1/files/{id}/preview?frame=N` 在 Host 读取受管文件并渲染显示尺寸 JPEG 帧：静态图经现有图像预览路径，FITS 读取预览帧，SER/PSER 读取指定帧，MP4 按 100 ms 位置取帧（实现同时支持 WebP）。接口只返回 JPEG 帧、帧号和 `X-Indigo-Frame-Count`，不返回原始像素或原片；活动控制权在渲染前后复验，一次只运行一个预览渲染。原片下载仍使用独立一次性票据和 `/api/v1/files/{id}`。
- **旧 Host 回退。** Host 未声明 `files.preview` 时，客户端对受限大小的 JPG/JPEG/PNG/WebP 回退旧票据字节预览；FITS、SER/PSER 和 MP4 提示下载或不可预览。回退不改变 Host 侧权限校验。
- **Host 预览对焦与 Rust 路径。** `/api/v1/focus/preview` 按已下发主画面序号和 ROI 在 Host 对 JPEG 做区域解码，调用 `FocusMeter`/`RemoteFocusAssist` 与 Rust `planetary_stack` 的焦点测量，返回星点 HFD 或行星锐度读数。能力为 `camera.preview.focus`，只有活动控制端可以读取；序号不匹配不测量，旧 Host 缺少能力时不显示读数。Android 本机 `FocusMeter` 经同一 `planetary_stack` JNI 执行，Web 不在本地测量。读数用于手动比较焦点变化，不能替代调焦器自动对焦闭环。
- **星图 FOV 与 Rust 路径。** Rust `observatory_domain` 的 `optics.computeFov` 计算目镜真实视场/放大倍率或带 binning 的传感器矩形 FOV，并拒绝无效几何。Android 本机通过 `StarMapOpticsRuntime.android` 调用 `observatory_domain_jni`；Android 远程与 Web 通过 `POST /api/v1/star-map/fov` 调用 Host，请求须为活动控制端、同源 `application/json` 且不超过 8,192 字符。`RemoteWorkspaceController.computeStarMapFov` 在调用前后核对授权；`wasmJs` 的本地 FOV 实现固定返回不可用，浏览器不编译 Rust Wasm，也不另写 JS 数值算法。
- **Android 远程本地后期与编辑。** 只有 Android 槽位存在且当前持有控制权时，`RemotePostStackScreen` / `RemoteMediaEditor` 才通过 `cacheRemoteFile` 下载授权副本到独立任务缓存，再复用 Android 本机既有离线叠加 Rust 路径或原生编辑页。编辑只允许 JPG/JPEG/PNG/FIT/FITS，`RemotePostStackScreen` 媒体入口仅允许 SER/PSER 并按 `sourceItem` 绑定；结果查看在页内复用 `PlayerScreen`，离页后等待任务结束、解除源引用再释放副本。Web 端不提供这些槽位，不把 Rust 计算核心编译为 Wasm。
- **授权与隔离。** 预览、对焦和 FOV 接口分别复验活动控制权；原片下载使用独立一次性票据；观看端仅接收公开白名单状态、主画面与实时叠加。`solarRoi.recommend` 由 Host Rust 路径计算，虚拟观测命令由 Host 驱动模拟状态，客户端只显示公开结果。
- **分项实测与复审结果。** `planetary_stack` Rust 测试 17/17、`observatory_domain` Rust 测试 42/42、应用 2175 项与共享 114 项 JVM 测试（均 0 失败/错误/跳过）通过；API 34 x86_64 的 `instrument3.log` 15 项和 `instrument4.log` 117 项均 OK、无跳过，NINA 往返 1 项重复，去重后 131 项唯一并已确认导出。浏览器最终验收 `webFinal.log` 12/12 组通过（Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium + 模拟 Host，赤道仪/竖屏各 9/9），`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块、播放、MP4、FITS、撤权与返回。S22 最终独立包 `v1.2.0-sequence` build 80（APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`）经 `liveFinal.log` 通过，包内 Wasm 与浏览器验证产物逐字节相同。旧包 S22/webS22 结果保留为历史。`review2.log` 在 `bffa2ab` 确认初审六项修复，`review3.log` 在受审 `b56db857be6f5014cb5d893ee9d7ab24ac476f89` 无新发现。共享的是 Rust/协议/部分页面和组件；Android 本机壳层、旧版远程工作台、Host 端点和平台适配仍独立维护。Safari 与真实器材长时验收另列。

## 一、先区分实时预览和后期编辑

| 任务 | 建议执行位置 | 需要跨网络传递的内容 |
|---|---|---|
| 相机读出、校准、去马赛克、录制、原始帧保存 | Host | 设备状态、预览、已完成文件索引 |
| 实时叠加、实时拉伸、自动曝光 | Host | 控制参数、进度和渲染结果。共享输出只能由控制者修改 |
| 对极轴、解析、精度 GOTO | Host | 参数、任务状态、误差、调整方向、可选诊断小图 |
| 自动对焦、导星、赤道仪脉冲与安全判断 | Host | 曲线采样、进度、状态及结果 |
| 序列调度、子任务、重试与中天翻转 | Host | 编辑草稿、确认、执行进度。不把设备调度放到浏览器定时器 |
| 星图显示、浏览与选中对象 | Client | 复用 Stellarium 引擎，Host 提供允许读取的状态。执行指向时由 Host 校验坐标、时刻和安全条件 |
| 平移、缩放、通道选择、绘制图表 | Client | 使用已有显示数据，各端可独立操作 |
| 已拍作品的白平衡、黑白点、曝光与 Gamma | Client 优先 | 已授权的作品副本与编辑配方。滑块拖动无需逐次发命令给 Host |
| 已拍作品全分辨率导出 | 有能力的 Client | 保存为本地新文件。资源不足时允许只存配方、下载原片或转到桌面继续 |
| 深空离线重叠加、行星处理、太阳光谱重建 | 后续单独评估 | 先保留既有执行位置。视频帧与大批原片的传输和存储成本需要专项评估 |

实时预览由采集管线产生，控制者改变主机拉伸可能影响多人画面。后期修图处理固定作品副本。观看端可以独立放大画面，默认无权拉取原片。退出远程控制后，用户仍可编辑已经保存的作品。将成品写回 Host 属于新的写入操作，需另行设计授权、空间与冲突处理。

## 二、对极轴的执行位置

PR #50 合并后，默认 Android 远程和 Web 都通过 `RemoteObservatoryActions` 提交极轴任务。Host 负责采样、解算和误差计算。自动三点需要确认转轴，连续复测只更新误差。现场仍需核对架台转向和停机距离，见[验证记录](05-validation.md)。

### 旧版 Android 远程路径

旧版 Android 远程界面可复用本机的采样页面，部分工作仍发生在操作手机上。以下为静态调用路径，具体设备流程需要真机复测。

1. [ObservatoryShell](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/ObservatoryShell.kt) 将 `vm.captureTempFitsForPlateSolve` 作为 onCaptureFits 传给极轴页面。
2. [PolarAlignmentScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/PolarAlignmentScreen.kt) 的 settledCapture 等待稳定，executeSample 接收 File，读取 FITS 线索，再调用 solveWithFallback。页面还负责重采、样本和调整阶段的编排。
3. [CameraViewModel](../../app/src/main/java/com/indigo/mobileobservatory/ui/viewmodel/CameraViewModel.kt) 远程分支调用 [RemoteClientController.captureTempFitsForPlateSolve](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteClientController.kt)。复核时工作区已改为异步采集。命令 `camera.solveFits.capture` 先返回 sequence，客户端等待状态中的 solveCapture 变为 READY，取得 fileId 后再下载到本地。
4. 该方式依赖客户端文件系统、星表和解算能力。直接共享原页面会把这些依赖引入 Web。现有 `mount.precisionGoto.start` 和 `mount.precisionGoto` 进度可作为 Host 执行、客户端订阅结果的参考。

原调研记录的等待条件使用 `solveCapture.sequence >= sequence`。换机后若新的采集先完成，旧等待者可能看到更新的样本。建议将任务、样本和请求标识精确关联。后续序号只能表明有新进度，不能充当旧请求的解算输入。临时文件名和 ID 也要从观看状态中移除。

### 推荐的主机任务

- **准备。** Host 固定本次任务的光学参数、采样模式、设备、台址、时间源和解算资源版本。核对相机所有权、架台模式、运动状态、星表和磁盘。条件不足时指出缺项。
- **采样。** Host 执行稳定等待、曝光、实际参数读回、FITS 管理、求解和有限重试。记录样本序号、采集时刻、解算坐标与质量。允许人工移动的步骤明确等待人工确认。
- **调整。** Host 使用原 Rust 极轴算法生成带方向、单位、有效时间的误差和修正建议。Client 显示引导、进度与可选低带宽图像。机械旋钮仍需现场调整。
- **恢复。** 断线时允许安全完成当前样本，依任务策略暂停后续运动。重连按任务标识与修订号读取结果。新控制者看到已有进度，不能靠旧请求隐式启动下一次运动。
- **结束。** 完成、失败和取消都要释放相机与运动占用。遵守现有失败样本保留规则。常规路径不经过临时 FITS 下载。受控诊断导出可独立保留。

建议先定义开始、确认下一步、重试指定样本、取消和查询快照的语义，再决定协议字段。不能只把解算函数移到 Host，却让采样重试和旋转步骤继续依赖页面存活。真实设备、模拟观测和本地导入 FITS 应分别测试。

## 三、后期修图可以复用多少

目前已有三个合适的切入点。

| 代码 | 可复用的设计 | 落地前要解决的问题 |
|---|---|---|
| [MediaEditRecipe](../../app/src/main/java/com/indigo/mobileobservatory/media/MediaEditRecipe.kt) | `indigo-image-edit-1`、uint16 工作精度、窗口、LP 增益、RGB 增益、黑白点、Gamma、曝光 | 将纯参数和版本解析从 File、JSONObject、路径哈希及存储分开 |
| [MediaImageEditing](../../app/src/main/java/com/indigo/mobileobservatory/media/MediaImageEditing.kt) | prepare 目前按 1600 长边参数读取预览。PNG/FITS 导出沿用 32 行分带思路 | 现有 fingerprint 含绝对路径、长度和修改时间。跨设备配方需要稳定的作品标识和内容版本，不应暴露路径 |
| [MediaImagePixels](../../app/src/main/java/com/indigo/mobileobservatory/media/MediaImagePixels.kt) | 现有窗口、增益、色调运算及 16 位精度可形成对照样本 | 部分计算仍在 Kotlin。按工程约束先固定测试样本，提取 Rust 核心，经 Android 等价验证后移除被替代的生产计算 |

### 建议的两级能力

**基础远控。** 预览、已完成文件浏览、经授权下载。下载到本地后可以交给现有 Android 编辑器或其他工具。浏览器先提供查看和导出原片，保持观测功能可独立交付。

**可选本地编辑。** 打开作品时再加载独立 Rust Wasm 模块。Android 通过 JNI 调用同一算法。Kotlin 共享配方、操作记录、撤销、预览调度和导出状态。优先处理小预览，拖动只显示最新结果。最终输出从原始样本和固定配方重新生成，避免从有损 JPEG 或上一次预览反复处理。预览代理缺少线性样本时明确标注显示近似，禁止用它生成科学原片。

作品标识应绑定具体版本。现有文件 ID 解决定位问题，无法独自证明内容未更改。新旧配方若无法验证同源，要求用户重新选取原片并确认。不同机器的本地路径不参与远程身份。保留原始数据与元数据，区分原片、编辑成品和配方。

### 内存与传输的量级

以 6000 × 4000 的 16 位整数图为例，忽略头部、行对齐与压缩。以下是容量估算，尚无 Safari 峰值实测。

| 缓冲区 | 字节 | 约 MiB |
|---|---:|---:|
| 单通道原始样本 | 48,000,000 | 45.8 |
| RGB 三通道样本 | 144,000,000 | 137.3 |
| 全幅 RGBA8 显示缓冲 | 96,000,000 | 91.6 |
| 6000 × 32 的 RGB16 分带 | 1,152,000 | 1.1 |

仅 RGB16 与 RGBA8 同时存在就约 229 MiB，还要考虑 JS、Kotlin/Wasm、Rust Wasm、GPU、解码器和导出临时副本。分带能减少中间计算内存，无法保证浏览器下载或编码链路也会分带。Host 当前下载响应使用 `Accept-Ranges: none`。若需真正按区域读取，应先验证文件格式、索引、传输与本地存储方案。Web 需独立的内存准入，Android 的 [MediaImageMemory](../../app/src/main/java/com/indigo/mobileobservatory/media/MediaImageMemory.kt) 依赖 ART 和系统内存读数。

## 四、Rust 复用清单

按 [Rust 源目录](../../app/src/main/rust/) 中可见的 Cargo 清单核对。现有 `rlib` 并不能证明目标平台可编译。先根据功能决定哪些计算必须本地执行，再选择最小依赖集。

| crate | 现有边界与建议 |
|---|---|
| observatory_domain | `astro.rs` 主要使用 serde_json 和数学函数，`optics.rs` 提供 `optics.computeFov`（目镜与传感器 FOV），当前 `lib.rs` 还分派极轴、协议、序列等操作并依赖 JNI。Android 本机星图 FOV 通过 JNI 调用；远程星图经 Host `POST /api/v1/star-map/fov` 调用该 Rust 实现。极轴和执行决策保留在 Host |
| imaging_codec | 最值得为修图复核。display、fits_preview、lp700、bayer8 可评估提取。preview_histogram 等源文件含 JNI。先核对数值语义和位深，再决定可复用范围 |
| demosaic、calibration | 仅在需要客户端处理原始 Bayer 或校准帧时评估。实时链路保留在 Host |
| dwt_stack、planetary_stack | 保留现有叠加实现与内存策略；`planetary_stack` 的 `focus.rs` 提供焦点 HFD、行星锐度与预览亮度 16 位路径，供 Host 对焦预览和 Android 本机 `FocusMeter` 共同调用 |
| phd2_guiding | 保持 Host 内导星控制闭环 |
| solar_scan、mjsolex | 继续遵守固定子模块和 JNI 边界，保持 Host 文件与重建流程 |
| vulkan_bayer、iris_model | Vulkan 运行时和角色模型独立处理。均无首版远控的浏览器编译需求 |

若以后验证 Rust Wasm，先分离纯算法、JNI 和 Web 绑定。选择一条编辑操作，比较原有固定样本、Rust 原生、Android 和 Wasm 输出。整数路径逐像素核对，浮点路径沿用有依据的容差。覆盖无效值、截断、取消、内存不足、重复导出和原片变更。评估 Worker、缓冲区复制及中止耗时。Rust 的 [wasm32-unknown-unknown 限制](https://doc.rust-lang.org/rustc/platform-support/wasm32-unknown-unknown.html) 包括常规文件系统与线程实现，Kotlin 侧可参考 [JS 互操作](https://kotlinlang.org/docs/wasm-js-interop.html)。不假定两套 Wasm 可直接交换内部对象或共享堆。

延伸阅读见 [Rust 迁移清单](../RUST_MIGRATION_TODO.md) 和 [验证矩阵](../RUST_VALIDATION_MATRIX.md)。


## 实现记录（2026-12-19，历史）

共享 Web 客户端使用 Compose Multiplatform 的 Compose 运行时 Wasm 与 Skiko 渲染；首版没有把 `observatory_domain`、`imaging_codec` 或其他自研 Rust crate 编译进浏览器。

- 实时观测计算全部留在 Host：相机采集、序列调度、自动对焦、导星闭环、实时叠加、极轴采样与解算、主/盲解析、太阳线扫、太阳手动试验 SER 重建和太阳自动往复扫描均由 Host 执行。Client 只负责状态展示、参数下发、预览 JPEG 解码、图表与交互；断线、页面挂起或客户端退出不会触发计算迁移或重复启动。
- 传输带宽敏感的计算不放到 Client：预览拉伸、叠加、校准与全分辨率产品在 Host 完成后再输出预览或受控下载。
- 客户端承担低带宽、高算力的后期任务是一条独立路线：用户获得合法下载的作品副本后，可在 Client 侧维护修图配方、预览和导出。首版采用已授权下载加现有本地编辑/外部工具；浏览器端自研 Rust Wasm 修图模块继续按上文条件单独评估，不阻塞远程观测链路，也不改变 Host 的观测算法边界。
- 控制端释放控制权后，已经合法下载到本机的作品副本仍可继续本地修图；再次读取原片或把成品写回 Host 都需要新的授权与写入协议。
