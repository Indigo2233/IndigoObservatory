# 模块依赖与共享边界

[研究索引](README.md) · 当前基线为 PR #50 合并提交 `9e0c2cb`。本文先记录合并后的模块归属和页面复用边界，再保留 2026-12-18 的扫描与设计判断作为迁移历史。

## 当前模块归属

| 模块或源码集 | 当前归属 | 边界 |
|---|---|---|
| `remote-shared/src/commonMain` | 共享状态与动作接口（`ObservatorySessionUi`、`ObservatoryActions`）、远程客户端与协议（`RemoteWorkspaceController`、`RemoteApi`、`RemoteModels`、`RemoteCommands`、`RemoteStarMapFov`）、共享导航栈 `RemoteWorkspaceNavigation`、工作区壳层 `ObservatoryWorkspaceFrame`、媒体策略 `MediaParityPolicy`、星图平台契约 `StarMapPlatform`、FOV 请求库协议 `StarMapOpticsRuntime`、设备设置页 `ObservatoryEquipmentSettings`、后期叠加入口契约 `RemotePostStackContract`，以及各业务页面与组件 | 不包含 Host 设备控制、生产计算、文件持久化、Cookie/位图和平台生命周期实现；不编译 Rust Wasm |
| `remote-shared/src/androidMain` | Android 平台 `actual`：OkHttp、`BitmapFactory`、`MediaStore` 下载、`RemoteWorkingCopy.cacheRemoteFile` 授权流式副本、文档选择器、返回处理、字体、`CapturePadLifecycle`、`StarMapPlatform.android`、`StarMapOpticsRuntime.android`（JNI 调用 `observatory_domain` 的 `optics.computeFov`）、WebView Stellarium 宿主 | 不包含相机、架台、编辑器和任务编排 |
| `remote-shared/src/wasmJsMain` | 浏览器平台 `actual`：同源 Cookie 会话、Skia 解码、锚点下载、流式上传、页面隐藏与失焦停止运动、`StarMapPlatform.wasmJs`、`StarMapOpticsRuntime.wasmJs`（本地 FOV 返回不可用，改走 Host RPC）、iframe Stellarium 宿主、应用入口 | 未提供后期叠加与编辑槽位，不编译 Rust 观测或修图计算；不实现 JS 数值 FOV |
| `app`（Android） | Host 与 Android 本机编排：`CameraViewModel`、`ObservatoryShell`、`AndroidObservatorySession`、`AndroidMountActions`、设备驱动与 JNI、Host 的 `RemoteObservatoryController`、`RemoteHttpServer`、`HostStarMapFovEndpoint`（`POST /api/v1/star-map/fov`）、`RemoteWebAssets`、`PlayerScreen`、`FocusMeter`/`RemoteFocusAssist`（Rust `planetary_stack` JNI）、`RemoteFocusPreview`；`MainActivity` 用 `ProvideAndroidStarMapPlatform` 包裹共享远程工作区并提供 `LocalRemotePostStackSlot` → `RemotePostStackScreen` 与 `LocalRemoteEditorSlot` → `RemoteMediaEditor`；Host 提供授权文件预览 `RemoteFilePreview` | 依赖 `:remote-shared`。本机与远程导航规则、工作区壳层共用；系统授权留在 Host |
| `app/src/main/rust` | 导星、叠加、解析、极轴、太阳重建等计算 | Android 通过 JNI 调用，设备采集与任务编排留在 Host 的 Android 层 |

构建与分发：`settings.gradle.kts` 同时包含 `:app` 与 `:remote-shared`。`app/build.gradle.kts` 的 `prepareRemoteWebAssets` 将 `:remote-shared:wasmJsBrowserDistribution` 复制到 APK 的 `assets/remote/compiled/`。`RemoteHttpServer` 优先提供这些编译产物，`app/src/main/assets/remote/index.html` 只作缺失时的回退。

## 当前页面复用边界

共享远程工作区由 [RemoteWorkspaceApp.kt](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceApp.kt) 组织。Android 默认远程入口从 [MainActivity.kt](../../app/src/main/java/com/indigo/mobileobservatory/MainActivity.kt) 进入 `SharedRemoteWorkspace`，浏览器通过 `wasmJs` 入口进入同一组页面。Android 本机通过 `CameraViewModel` 适配器复用部分页面和组件。旧 Android 原生远程工作台经 `RemoteClientController` 与 `RemoteSessionMirror` 保留为兼容入口。

| 页面或任务 | `commonMain` 共享实现 | Android 本机与兼容入口 | 平台或 Host 边界 |
|---|---|---|---|
| 拍摄 | `ControlPanel`、`CapturePreviewLayout`、`RecordBar`、`CameraPreviewTools`、`CameraCfaDialog`、`HistogramChart`、`RoiEditing`、`PlanetTrackingControls`、`SharedFocusAssistOverlay`、`PreviewFocusAssist`、`CaptureVirtualObservationMenu`、`ObservatoryCaptureScreen` | `CameraScreen.kt` 与 `AndroidObservatorySession.kt` 复用共享参数、预览、ROI、记录、行星控件、对焦辅助与虚拟观测菜单；本机 `CaptureWorkspaceScreen` 仍保留独立容器和编排，`ObservatoryCaptureScreen` 用于共享远程页面 | 采集、设备读回、USB 与相机 SDK、原生预览和方向变化留在 Android 或 Host；Host `/api/v1/focus/preview` 与 Android 本机 `FocusMeter` 均经 Rust `planetary_stack`，远程受 `camera.preview.focus` 门控，旧 Host 缺少能力时不提供读数 |
| 导星 | `GuideWorkbench`、`SharedGuideImage`、`SharedGuidePlots`、`SharedGuideSettingsDialog`、`ObservatoryGuideScreen` | `GuideScreen.kt` 与 `GuideSettingsDialog.kt` 使用同一工作台、图像、曲线和设置组件 | 采样、闭环、校准和安全判断留在 Host |
| 架台、器材与工具 | `SharedMountControlScreen.kt`、`ObservatoryEquipmentScreen`、`ObservatoryEquipmentSettings`、`ObservatoryToolsScreen`、`ObservatoryMountUi`、`ObservatoryMountActions` | `MountControlScreen.kt` 构建共享状态并调用共享 `MountControlScreen`。`AndroidEquipmentWorkspace`、`DeviceSettingsScreen` 与 `ToolsScreen` 复用共享设备和设置页面；Host 通过 `RemoteEquipmentSettingsHost` 投影并保存可远程字段 | 连接、设备能力、运动安全、系统 USB 授权与同步由 Android 或 Host 执行 |
| 序列 | `SimpleSequenceEditor`、`SharedSequenceAdvancedEditor`、`SequenceTree`、`SequenceEditorDocument`、目录与校验模型、`ObservatorySequenceScreen` | `SequenceScreen.kt` 复用 `SimpleEditor`，`SequenceAdvancedEditor.kt` 复用 `SharedSequenceAdvancedEditor`。`SequenceRuntime` 保留执行、文件和硬件预检 | 运行、恢复、模板持久化和设备调度留在 Android 或 Host |
| 实时叠加 | `ObservatoryStackScreen`、`LiveStackControls`、`LiveStackWorkbench`、`SharedStackRoiPanel`、`SharedCalibrationPanel`、`SharedBackgroundEditor`、`SharedStackImage` | `StackingScreen.kt`、`CalibrationPanel.kt`、`BackgroundEditor.kt` 与 `StackRoiControls.kt` 复用共享面板和图像交互。`StackingCoordinator` 保留本机协调 | 离线叠加、全分辨率处理、内存准入、原片读写和 Rust 叠加留在 Android 或 Host |
| 星图 | `ObservatoryStarMapScreen`、`StarMapFovSheet`、`StarMapPlatform`、`StarMapOpticsRuntime`、`StarMapSearchDialog`、`StarMapTargetCard`、`StarMapOverlayBridge`、`StarMapInteractionState`、目标库、确认框与 `ObservatoryStellariumMapHost` 契约 | `StarMapScreen.kt` 与远程共享页复用视场表单、时间、目标、叠加层状态与平台服务；Android 适配器提供 WebView、方向和缓存。FOV 走 Rust `optics.computeFov`：Android 本机经 JNI，Android 远程与 Web 经 Host `POST /api/v1/star-map/fov` | 地图引擎、资源、手势、叠加层和宿主消息由各平台独立提供。Android 使用 WebView，浏览器使用 iframe；Web 无 Rust Wasm 和本地 FOV 计算 |
| 解析、极轴与太阳 | `ObservatoryPlateSolveScreen`、`ObservatoryPolarSolveScreen`、`ObservatoryPreparationScreens`、`SharedPolarWorkflow`、`HostSolveControls`、`SharedSolarHardwareTab`、`SharedSolarDemo`、`SharedSolarHistory`、`SharedSolarReconstruction` | `PlateSolveScreen.kt` 复用 Host 解析控件，`PolarAlignmentScreen.kt` 复用布局和曝光控件，`SolarScanScreen.kt` 复用标签页、硬件页和演示。本机重建页复用参数卡片，旧版远程入口复用远程重建页 | 解析、极轴计算、线扫、重建、架台运动和产品文件留在 Host |
| 媒体与后期 | `ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen`、`ObservatoryMediaPlayer`、`MediaParityPolicy`、`RemotePostStackContract`、远程文件与媒体投影 | `AndroidMediaWorkspace.kt` 复用媒体列表页面；`RemotePostStackScreen` 按 `sourceItem` 复用本机 `StackingScreen` 离线控件并在页内嵌入 `PlayerScreen`；`RemoteMediaEditor` 只允许 JPG/JPEG/PNG/FIT/FITS，复用本机编辑页并管理独立任务缓存 | 文件选择、保存、分享、原片下载、本地播放和编辑副本留在平台；预览帧由 Host `/api/v1/files/{id}/preview?frame=N` 生成，原片经一次性票据下载。Web 无后期叠加与编辑器槽位，共享页显示不支持并隐藏编辑 |

表中列出各模块提供的组件。三端实际启用的功能、跳转和返回路径见[三端差距表](README.md#pr-50-合并后的差距与本轮变化)。

## 本轮源码与验证状态（2026-12-20）

- 当前受审代码 `b56db857be6f5014cb5d893ee9d7ab24ac476f89`；`review2.log` 在 `bffa2ab` 确认初审六项全部通过，`review3.log` 在 `b56db85` 无新发现。远程导航统一为 `RemoteWorkspaceNavigation` 与 `ObservatoryNavigation`，Android 本机与远程共用 `ObservatoryWorkspaceFrame`；页面参数携带来源、太阳标签、媒体选择和后期素材，Tools/Media 后期任务按来源隔离并绑定具体 `ObservatoryMediaItem`。
- Android 远程与 Web 共用媒体详情、帧播放、星图表单、设备设置和拍摄预览组件。Android 通过平台槽位提供后期叠加与编辑，Web 未提供槽位。媒体列表和编辑器都按 `mediaKindSupportsClientEdit` 过滤，编辑限定 JPG/JPEG/PNG/FIT/FITS，后期叠加媒体入口限定 SER/PSER。
- Host 授权预览帧和原片下载分开。预览按活动控制权和 `files.preview` 能力控制，原片下载使用一次性票据；旧 Host 缺少预览能力时仅对受限大小静态图片回退字节预览。
- 星图 FOV 由 Host `POST /api/v1/star-map/fov` 或 Android 本机 JNI 调用 Rust `observatory_domain`；Host 校验活动控制、同源 JSON 与请求大小。对焦由 Host `/api/v1/focus/preview` 和 Android 本机 `FocusMeter` 调用 Rust `planetary_stack`，远程受 `camera.preview.focus` 门控。Web 不编译 Rust Wasm。星图按下/松开状态由共享 `StarMapPage` 监听并经 `onHudPointerStateChange` 回传，Android 本机与远程页统一更新 `hudPointerActive`，按住期间不超时、松开重新计时。
- **仍独立维护的业务代码与适配。** Android 本机的 `ObservatoryShell`/`CameraScreen` 壳层、未迁移原生拍摄/星图宿主/序列/叠加/极轴/太阳页面及旧版远程工作台仍独立；Host 的设备驱动、`RemoteObservatoryController`、`RemoteHttpServer` 与文件/对焦/FOV 端点独立；Android 的 WebView、`MainActivity` 槽位、`RemotePostStackScreen`/`RemoteMediaEditor`/`PlayerScreen`、缓存/文件选择和 Web 的 iframe/下载上传属于平台适配。共享页面与组件是局部复用，不能表述为全应用合并。
- 分项实测：`planetary_stack` 17/17、`observatory_domain` 42/42、应用 2175 项与共享 114 项 JVM 测试（均 0 失败/错误/跳过）通过；API 34 x86_64 的 `instrument3.log` 15 项和 `instrument4.log` 117 项均 OK、无跳过，NINA 往返 1 项重复，去重后 131 项唯一并已确认导出。浏览器最终验收 `webFinal.log` 12/12 组通过（Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium + 模拟 Host，赤道仪/竖屏各 9/9），`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块、播放、MP4、FITS、撤权和返回。S22 最终包 `v1.2.0-sequence` build 80（SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`）经 `liveFinal.log` 验证，包内 Wasm 与浏览器验证产物逐字节相同。旧包 S22/webS22 结果保留为历史。

## 状态与动作归属

共享界面消费 `commonMain` 的 `ObservatorySessionUi` 与 `ObservatoryActions` 子接口。Android 本机由 [AndroidObservatorySession.kt](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/AndroidObservatorySession.kt) 将 `CameraViewModel` 投影为这些类型。远程工作区由 [RemoteObservatorySession.kt](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteObservatorySession.kt) 将 `RemoteUiState` 投影为同一组类型。

| 状态归属 | 例子 | 切换设备或丢失权限时 |
|---|---|---|
| Host 事实 | 相机读回值、序列实际阶段、架台运动、叠加计数 | 重新同步，过期值加时间标记 |
| 当前会话 | 权限、协议、能力、请求中的操作、授权代次 | 撤销写入能力，丢弃上一连接的迟到结果，清除私有状态 |
| 当前客户端 | 所选页面、缩放、未提交输入、编辑配方 | 与 Host 身份隔离，草稿禁止自动提交 |
| 当前平台 | File、Bitmap、Context、WebView、浏览器下载句柄 | 随平台生命周期关闭与释放 |

已接入会话接口的组件共用状态类型。各端独立维护页面选择和输入草稿。本机适配器调用 Android 设备与任务编排。远程工作区经 `RemoteWorkspaceController` 发送协议命令，由 Host 校验权限、能力和任务占用。观看端使用 Host 裁剪后的公开状态，界面不根据缺省值构造控制操作。

## 新功能维护规则

- 仅改交互或布局时修改 `remote-shared/src/commonMain`，Android 与 Web 两个目标分别编译和验收。
- 新增设备能力时同步定义共享动作、结果与能力声明，在 Host 校验和执行。旧 Host 缺失能力时关闭相关入口。
- 新增 USB、系统权限、原生文件处理、WebView 或浏览器互操作时，由平台层适配。公共源码集通过接口或 `expect/actual` 访问平台能力。
- 生产计算和科学决策继续留在 Rust 与 Host。共享页面只持有展示数据、编辑状态和动作接口。
- 页面迁移以单个完整操作收尾。新页面复用共享实现后，及时更新本文和验证记录，避免长期维护两套控件或命令字符串。

## 规划历史（2026-12-18）

以下保留 PR #50 之前的扫描、架构判断和验证顺序。表内数字、行数和判断只代表当时快照，不代表当前迁移状态。

### 重构前静态扫描

2026-12-18 工作区快照。使用 [主源码目录](../../app/src/main/java/com/indigo/mobileobservatory/) 下受 Git 管理的 Kotlin 文件，读取工作区内容。按物理行计入注释和空行。未纳入私有覆盖、测试、生成文件和子模块。在研改动可能造成行数变化。

| 路径 | 文件 | 行数 | 直接导入所列平台包 | 导入应用 R | 提及 CameraViewModel |
|---|---:|---:|---:|---:|---:|
| ui/components | 46 | 8,760 | 12 | 30 | 1 |
| ui/screens，含子目录 | 89 | 32,214 | 57 | 71 | 25 |
| ui/viewmodel | 12 | 12,564 | 8 | 5 | 4 |
| ui/theme | 3 | 310 | 0 | 0 | 0 |
| ui 其余 | 6 | 254 | 2 | 0 | 0 |
| **ui 合计** | **156** | **54,102** | **79** | **106** | **30** |
| remote | 11 | 7,888 | 10 | 1 | 2 |
| sequence | 20 | 6,147 | 10 | 1 | 0 |
| media | 26 | 4,198 | 24 | 1 | 0 |
| **全部 Kotlin，含上表** | **591** | **136,229** | **334** | **119** | **34** |

平台包按 import 前缀匹配 `android.`、`java.`、`javax.`、`org.json.` 及 `androidx.activity/camera/core/appcompat/fragment` 各包。UI 另有 43 个文件提及 LocalContext，29 个提及 BackHandler，23 个提及 Bitmap 或 asImageBitmap，8 个直接导入 BuildConfig。计数可重叠。复核时用 `git ls-files` 枚举源码，按路径聚合，再按文件对各项独立计数。此次未解析完整 Kotlin 类型图。

仅替换 Android 导入无法解决传递依赖。UI 中分别有 49、30、25、25、19、17 个文件导入 camera、pointing、mount、astro、sequence、stacking 包。比如 [HistogramView](../../app/src/main/java/com/indigo/mobileobservatory/ui/components/HistogramView.kt) 的绘制已使用 Compose，输入类型 HistogramData 却定义在 `camera/FrameProcessor.kt` 内。当时建议提取显示所需的柱计数与范围。当前 `HistogramChart` 已迁入 `remote-shared/src/commonMain`，`HistogramData` 保留在 Android 采集层并由 `HistogramView` 适配。

### 当时规划的共享边界

| 模块 | 共享内容 | 留在平台或主机 | 当时判断的主要障碍 |
|---|---|---|---|
| 主题、控件、导航 | 样式、数字输入、页面选择、错误呈现、返回策略 | 系统返回、键盘、窗口尺寸与焦点 | 资源、图标、字体、触摸取消 |
| 远程连接 | 角色、协议、能力、快照、重试与授权失效状态 | Android 扫码和链接校验，浏览器同源 Cookie | 进程与页面生命周期不同 |
| 拍摄与设备 | 参数描述、编辑草稿、可用性、状态反馈 | 主机执行、读回、USB、相机 SDK 与驱动 | 数据类型与实现同文件，设备能力动态变化 |
| 预览与图表 | 通道选择、最新帧序号、缩放、叠加标识、曲线数据 | JPEG 解码、位图释放、GPU 和文件 I/O | Android Bitmap、像素格式、方向及坐标映射 |
| 序列 | 草稿、步骤编辑、验证反馈和进度 | 导入导出适配、Host 执行、持久化和 Rust 决策 | SequenceRuntime 同时涉及 File、NIO、JSON 和硬件 |
| 导星、对焦、叠加 | 设置、图表、选择与任务控制 | Host 采样、闭环、内存准入、原片写入 | 区分局部查看和改变主机状态 |
| 极轴、解析、精度 GOTO | 输入、进度、误差与调整建议 | Host 原片、星表、解算器、运动和样本 | 当时部分采样在客户端界面推进 |
| 星图 | 目标、视场、跟随、选择回调、构图状态 | Android WebView，浏览器图层及消息适配 | 渲染叠层、手势、离线资源和授权 |
| 媒体与修图 | 文件元数据、浏览、配方、操作历史 | 文件选择、保存、编码、可选本地 Rust | 路径指纹、缓存与内存策略 |
| 主机设置与维护 | 仅共享允许远程操作的设置描述 | 热点、系统权限、前台服务、安装更新、修复与硬件诊断 | 不应向浏览器暴露本机系统入口 |
| 手机传感器辅助指向、Iris、模拟观测、太阳重建 | 先列明具体远程需求，复用已存在的结果展示 | 本机传感器、模型、模拟器、重建与文件工作流 | 各自独立验收，避免引入首轮依赖 |

上述为当时规划判断。PR #50 后，拍摄控件、导星工作台、叠加面板、极轴布局和太阳交互已进入 `commonMain`。设备执行、原片处理和科学计算仍保持原有 Host 或平台边界。

### 三条原验证路径及落点

1. 相机增益原为首选验证项。[CameraParameterControls](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/ui/components/CameraParameterControls.kt) 的 `CameraNumberField` 已共享，[GainControl](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/camera/GainControl.kt) 承载范围和步进计算。本机和共享远程工作区分别从 `CameraViewModel` 和 `RemoteUiState` 投影 `ObservatoryCameraUi`。Host 仍按真实设备能力复验。失焦、切页和权限丢失时的提交顺序保留为验收项。
2. 序列原建议先分离草稿与执行。当前 `SimpleSequenceDraft`、`SequenceEditorDocument`、目录校验、`SimpleEditor` 与 `SharedSequenceAdvancedEditor` 已在 `remote-shared`。`SequenceRuntime`、导入导出、恢复和硬件预检仍在 Android。[RemoteWorkspaceController](../../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/remote/shared/RemoteWorkspaceController.kt) 与 Host 校验序列修订号。配置成功后的交接约束继续有效。
3. 后期处理原建议先共享作品描述和编辑状态。当前 `ObservatoryMediaScreen` 与 `ObservatoryMediaDetailScreen` 已共享，文件选择由各平台实现，`PlayerScreen`、本地编辑和导出仍在 Android。首版远程没有编译 Rust 修图 Wasm，原始样本处理、存储和内存准入仍遵循[计算分工](04-computation.md)。

### 2026-12-19 实现记录（历史修订）

`remote-shared/` 已建立 `androidTarget()` 与 `wasmJs` 两个目标，共享远程控制器、协议、Compose 页面和平台适配接口。PR #50 前的记录曾用 `Remote*Panel.kt` 表述共享界面。当前实际页面入口以 `RemoteWorkspaceApp.kt`、`Observatory*Screen.kt` 和 `Shared*.kt` 为准。Host 设备控制、采集、导星、叠加、解算、太阳线扫和重建继续留在原 Android 与 Rust 生产路径。
