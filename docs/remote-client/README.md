# 靛空台远程客户端架构与三端共用界面

Android 本机、Android 远程和 Web 远程使用同一组 `remote-shared/src/commonMain` Compose 页面、状态接口和动作契约。差异通过会话状态绑定、能力声明、平台服务和少量槽位接入。Host 始终是设备控制、权限、任务、文件与观测计算的权威来源。验证范围与最终结果见[验证顺序](05-validation.md)，含 Android 模拟器 235 次执行、按 `class#method` 去重 234 项全部通过及复审 `findings=[]`。

| 层次 | 共用入口 | Android 本机 | Android 远程 | Web 远程 |
|---|---|---|---|---|
| 壳层与导航 | `ObservatoryWorkspaceFrame`、`ObservatoryNavigation`、`ObservatoryWorkspaceRouting`、`RemoteWorkspaceNavigation`、`ObservatoryToolsScreen`、`ObservatoryDestination` | `ObservatoryShell`、`CameraScreen` 提供本地会话和导航桥 | `SharedRemoteWorkspace`、`RemoteWorkspaceApp`、`RemoteWorkspaceController` | 同一 Compose Wasm 入口和同源 Host 协议 |
| 拍摄 | `ObservatoryCapturePage`、`ObservatoryCaptureScreen`、`CapturePagePlatform`、`ControlPanel`、`CapturePreviewLayout`、`RecordBar`、`CameraPreviewTools`、`CaptureMountPad`、`SharedFocusAssistOverlay` | `CameraScreen` 复用共享页面，注入预览渲染、本机 Rust 对焦、ROI/CFA 控件、设备选择、图表和系统对话框 | `ObservatoryCaptureScreen` 复用同一页面，注入 Host 预览帧、Host 对焦预览 `camera.preview.focus` 和虚拟观测能力 | 同一共享页面，注入浏览器预览帧和 Host 遥测；无本地 Rust 对焦 |
| 导星 | `GuideWorkspace`（`GuidePage`、`GuideWorkspaceUi`、`GuideWorkspaceActions`、`GuideDevicesPanel`）、`ObservatoryGuideScreen`、`GuideWorkbench`、`SharedGuideImage`、`SharedGuidePlots`、`SharedGuideSettingsDialog`、`GuideStarPanel`、`GuideStarSummary` | `GuideScreen` 绑定 `CameraViewModel`、本地预览/星点缩略图和 Rust RMS；`rememberAndroidMount` 提供连接操作 | `ObservatoryGuideScreen` 绑定远程快照、预览帧和 Host `GuideVisuals`；查看端隐藏私有标记和写操作 | 同一共享页面和 Host 遥测；采样、闭环、校准和统计留在 Host |
| 序列 | `SequenceWorkspace`（`SequencePage`、`SequenceWorkspaceUi`、`SequenceAdvancedEditorHost`）、`ObservatorySequenceScreen`、`SimpleEditor`、`SharedSequenceAdvancedEditor`、`SequenceEditorDocument`、`SequenceTree` | `SequenceScreen` 与 `AndroidSequenceWorkspace` 绑定本机 `SequenceRuntime`、文件导入导出分享、恢复核对和通知选项 | `ObservatorySequenceScreen` 绑定 Host 修订、可离线保留的简单草稿、显式应用的高级树、模板与冲突提示；不展示 Android 文件导入导出分享入口 | 同一共享页面，执行 Host 修订、模板和高级树 RPC；无 Android 文件选择器和通知权限 |
| 器材与设备设置 | `ObservatoryEquipmentScreen`、`ObservatoryEquipmentSettingsPage`、`MountControlScreen`、`SharedMountControlScreen`（含内联 `MountSiteTimePanel`）、`DeviceConnectionCard`、`MountManualControlCard` | `AccessoriesScreen`、`AndroidEquipmentWorkspace`、`DeviceSettingsScreen` 绑定本机设备、USB/蓝牙权限和文件；赤道仪入口进入器材控制 | 共享设备页、`RemoteEquipmentSettingsHost` 投影和内联地点/时间面板，保存时校验活动控制权与设备身份并逐项回读 | 同一共享设备页、地点/时间面板按 Host 投影；系统权限与驱动留在 Host |
| 影像与播放 | `ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen`、`ObservatoryMediaDetailModels`、`ObservatoryMediaPlayer`、`MediaParityPolicy`、`ObservatoryMediaLibraryExtras` | `AndroidMediaWorkspace`、`LocalMediaDetailAdapter` 绑定本机文件、可编辑 JPG/JPEG/PNG/FIT/FITS 与本地编辑槽位、后期叠加、缓存和播放；本机批量分享/导出/回收站由 `MediaBatchViewModel` 实现，旧 `MediaFileBrowser` 与 `MediaBatchActions` 已移除 | 共享媒体页读取 Host 授权预览帧，原片经一次性票据下载；可编辑格式在槽位和控制权成立时复用 Android 编辑和 SER/PSER 后期叠加；远程协议不提供本机批量归档槽位 | 提供预览、播放、下载和上传；无本地 Rust Wasm、编辑槽位和后期叠加槽位 |
| 实时叠加 | `ObservatoryStackScreen`、`ObservatoryStackWorkflow` 中的 `SharedStackWorkflowScreen`、`LiveStackControls`、`LiveStackWorkbench`、`SharedStackRoiPanel`、`SharedCalibrationPanel`、`SharedBackgroundEditor` | `StackingScreen` 复用共享页面，注入本机预览、全屏查看、校准面板和录制选择器 | `ObservatoryStackScreen` 复用共享页面，Host 负责任务、处理与结果；可接入 Android 后期叠加槽位 | 同一共享页面，Host 执行叠加、裁剪、校准与导出；无本地 Rust Wasm 和后期编辑 |
| 星图 | `ObservatoryStarMapScreen`、`StarMapPage`、`StarMapHud`、`StarMapFovSheet`、`StarMapPlatform`、`StarMapOverlayBridge`、`ObservatoryStellariumMapHost` | `StarMapScreen` 与 Android WebView 宿主，使用 `StarMapPhoneOrientation` 提供仅用于浏览的手机跟随，并配合本机 Rust `optics.computeFov`；样本过期或拖动后暂停跟随，手动点动与调速受 `canSetSlewRate` 门控 | `ObservatoryStarMapScreen` 使用 WebView 宿主；`ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 提供方向传感器适配，FOV 经 Host `POST /api/v1/star-map/fov` | 同源 iframe 星图；不具备本地方向传感器、在线巡天和影像缓存，FOV 与解析由 Host 提供 |
| 目标库 | `ObservatoryTargetLibraryPage`、`ObservatoryTargetLibraryContent`、`rememberObservatoryTargetLibraryState` | `TargetLibraryScreen` 共用同一全屏页面，提供本机 `AssetDeepSkyCatalog`、定位和返回动作 | `ObservatoryStarMapScreen` 与 `RemoteWorkspaceApp` 共用同一页面及会话选中目标 | 与 Android 远程共用共享默认目标目录和同一页面；旧 `ObservatoryTargetLibraryDialog` 已移除 |
| 旋转器角度校准 | `StarMapPageSensorAngle`、`StarMapSensorAngleControls`、`SensorAngleRuntime`、`rememberSensorAngleUiResult`、`rememberSensorAngleAdjuster`、`RemoteWorkspaceController.computeSensorAngle` | `StarMapScreen` 经本机 JNI 调用 Rust `optics.computeSensorAngle`，偏移与反向偏好保存在本机平台偏好 | 经 `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"` 调用 Host Rust；旧 Host 不支持时控件不可用 | 与 Android 远程共用 Host RPC；`computeSensorAngleWithLocalRust` 返回 null，无浏览器本地算法 |
| 解析、极轴与校准 | `SharedPlateSolvePage`、`SharedPolarWorkflowPage`、`ObservatorySolveScreens`、`SharedPolarWorkflow`、`ObservatoryPreparationScreens` | `PlateSolveScreen`、`PolarAlignmentScreen`、`PointingCameraCalibrationScreen` 复用共享布局，本机设备/解算和传感器通过本地模块执行 | 共享页面经 `RemoteObservatoryActions` 调用 Host 解析、极轴与校准任务 | 同一共享页面，Host 执行采样、解算和误差计算；无浏览器本地星表或 Rust 解算 |
| 太阳线扫 | `ObservatorySolarScanScreen`、`ObservatorySolarWorkflow`、`SharedSolarHardwareTab`、`SharedSolarReconstruction`、`SharedSolarHistory`、`SolarSlitControls`、`SharedSolarDemo` | `SolarScanScreen` 复用共享页，注入本机预览、Rust 重建、MJSol'Ex 和本机文件 | 共享页经 Host 命令执行试扫、往复、重建与历史读取；Host 持有 MJSol'Ex 和产品文件 | 同一共享页，预览/进度/结果来自 Host；无本地 Rust Wasm 和本地太阳文件处理 |
| 推镜与观测地点 | `ObservatoryMainCameraPushToScreen`、`ObservatoryPushToTargetCard`、`ObservatoryPushToTaskScaffold`、`ObservatoryUnsupportedPushToScreen`、`ObserverSiteDialog`、`StarMapPlatformSiteStore` | `MainCameraPushToScreen` 绑定本机参考目录、本机指向测量、手机定位/观测地点对话框和本机天体位置 | `RemoteMainCameraPushToScreen` 请求 Host 当前帧解析并显示 Host 结果；辅助相机推镜页面显示不支持；观测地点表单使用客户端本地存储，不支持手机定位，Host 观测地点单独受权 | 与 Android 远程相同的主相机推镜由 Host 解析；辅助推镜明确显示不支持；浏览器不执行本机指向计算，观测地点使用手动本地存储 |

### 平台与权限边界

- **Host 独占。** 设备驱动与仲裁、相机采集和录制、导星闭环、序列调度与恢复、实时/离线叠加、解析、极轴、太阳重建、文件持久化、授权预览帧、对焦测量、星图 FOV、旋转器角度映射与校准和精确观测地点管理均由 Host 的设备模块或 Rust 计算执行。Android 本机的 Host 模块位于同一设备；Android 远程与 Web 经 `RemoteHttpServer` 访问。
- **控制端与查看端。** 控制权由 `POST /api/v1/control` 的 `claim/heartbeat/release/takeover` 管理，30 秒租约通过显式心跳续期，状态轮询不占用或续租。活动控制端接收完整控制和设备状态；观看端只接收公开白名单状态、允许的主画面与实时叠加。导星画面、设备标识、精确观测地点、模板、私有诊断、文件列表/原片和历史设置投影不向观看端返回。共享页面在 `canControl` 为 false 时隐藏或禁用写入操作并显示只读原因，Host 仍独立校验每个请求。
- **浏览器约束。** Web 客户端编译 Compose Wasm 界面，不编译 Rust Wasm，也不在浏览器的 Kotlin/JS 层实现数值光学、对焦、解析、导星、FOV、旋转器角度或叠加算法。浏览器通过同源 Cookie/HTTP、`files.preview` 授权帧、一次性票据下载和上传工作；`StarMapPlatform` 的 wasmJs 实现声明不提供方向传感器、在线巡天或影像缓存。共享目标库、星图和媒体页可用；编辑、后期叠加、批量归档以及 Android 文件选择器、通知和本地缓存槽位不提供。
- **Android 远程适配。** 共享远程页运行在 Android 内，使用 OkHttp、WebView 星图、`ProvideAndroidStarMapPlatform` 方向传感器、会话相机几何、Android 文件选择/下载以及可选的后期叠加和编辑槽位。槽位同时受能力、活动控制权和授权副本约束，系统 USB、蓝牙、通知和前台服务仍由 Android 或 Host 管理。
- **Android 本机适配。** `ObservatoryShell` 和 `CameraScreen` 仍负责本机壳层、旧版远程兼容入口、本机任务和文件/设备编排。共享页面通过 `AndroidObservatorySession`、`rememberAndroidMount`、`rememberGuideActions`、`AndroidSequenceWorkspace`、`AndroidMediaWorkspace`、`AndroidEquipmentWorkspace` 等适配器接入；本机设备模块、`CameraViewModel` 编排和 JNI 计算留在本机。

### 确认、草稿与安全状态

共享序列页的确认操作绑定当前 `sessionKey`、`controlEpoch`、`canControl`、运行阶段、修订、草稿、锁定/应用状态、设备快照和执行就绪条件。Host 切换、撤权、断线、修订变化、设备变化或草稿变化会使旧确认失效，确认按钮再次校验当前权限和条件，动作适配器在发送前也复查当前会话；Host 继续执行最终授权与修订校验。简单草稿和高级树草稿按会话隔离，高级树仅在显式应用到匹配修订时发送。导星控制同样在只读、未连接或忙碌时禁用，并保留校准、采样与脉冲的安全边界。星图页的 FOV 与旋转器角度求值受控制权和会话约束；远端会话、Host 连接或控制权变化会清空旧角度结果，旧 Host 不支持 `sensorAngle` 操作时对应控件不可用。

### 共享交互与功能约束

- **调速门控。** 拍摄页与星图页的速度选择统一按会话提供的 `canSetSlewRate` 能力门控。远程会话综合控制权、手动移动能力和 Host `mount.rate` 声明；本机使用本机能力投影。不支持时不显示可选速度菜单和下拉箭头，保留当前速度读数、方向点动与松手停止。共享赤道仪卡片和太阳硬件页的速度芯片按同一能力禁用。
- **手机浏览跟随。** 星图手机跟随使用独立姿态传感器，只更新浏览天空。姿态样本超过 1 秒未更新、拖动星图或切回架台跟随会暂停并关闭手机跟随；手机朝向不能作为未验证光路依据，缺少可信光路指向时「跟随赤道仪指向」保持关闭且禁用。相关回归入口为 `StarMapPanelInteractionTest`（隔离模拟器姿态事件节拍）和 `scripts/tests/star-map-interaction.test.cjs`（过期暂停与互斥）。
- **点动与状态提示。** 手动方向键不触发全局 STOP 弹窗，状态提示和进度信息不改变方向键布局与按压所有权。按住移动的所有权覆盖松手、手势取消、移出、切页和失焦；离开时停止当前按住动作。指令成功不额外弹出成功提示，错误和运行状态沿用现有状态栏/提示。
- **入口与路由。** 赤道仪控制从器材工作区或其快捷入口进入；星图中的赤道仪快捷面板由用户显式打开。`ObservatoryNavigationCommands` 将设备控制与星图导航分开，不把赤道仪入口重定向到星图。
- **目标库。** `ObservatoryTargetLibraryPage` 是唯一的全屏目标库页面，Android 本机 `TargetLibraryScreen`、Android 远程/Web 工作区和星图内目标选择共用；旧 `ObservatoryTargetLibraryDialog` 已移除。
- **媒体编辑与 FITS。** 共享 `ObservatoryMediaScreen`/`ObservatoryMediaDetailScreen` 承载列表、详情、播放和权限校验，旧 `MediaFileBrowser` 与 `MediaBatchActions` 已移除。编辑动作只对非目录文件且 `mediaKindSupportsClientEdit` 的 JPG/JPEG/PNG/FIT/FITS 开放；详情页在控制权成立且 `media.canEdit` 或本地 `onLocalEdit` 槽位存在时进入编辑，例如可编辑 JPG，FTS 仅经 Host 帧预览，不进入本机编辑。普通文件保留预览、下载、解析和平台编辑，Android 本机保留单文件分享。
- **FITS 序列目录。** FITS 序列目录以 `scope=fits-sequence` 的虚拟条目展示，只保留目录级入口，重命名、单文件分享、单文件编辑/下载和解析等文件级动作对目录隐藏。Android 本机以 `AndroidMediaWorkspace`、`LocalMediaDetailAdapter` 和 `MediaBatchViewModel` 提供复核帧、FITS 叠加与批量分享/导出/移入回收站；远程协议不提供本机批量归档槽位，Web 不提供编辑和后期叠加槽位。
- **离线序列草稿。** 远程简单序列新增或编辑曝光后立即保存为待提交编辑，同时保留 Host 修订和基线草稿用于冲突判断。连接离线且草稿仍脏时显示“修改已保留，连接恢复后可继续”，不隐式提交；Host 修订或基线草稿变化使旧草稿失效。`pendingSimpleEdit` 修正了 original 与 draft 参数反转导致新增编辑被立即清除的问题；回归入口为 `RemoteSequenceEditBindingTest`、`SequenceActionGuardTest` 和 `RemoteSequenceDraftTest`。
- **地点与时间面板。** 三端共用 `SharedMountControlScreen` 的内联 `MountSiteTimePanel`，保留读取、应用、取消、系统返回和 Escape，以及全部地点和时间动作；面板不使用 Dialog 模态层，避免 Compose Web 关闭模态层后丢失主语义 Owner。各动作继续受 `canReadSite`、`canSubmitSite`、`canReadTime`、`canWriteTime` 等能力门控。
- **Host 文件与预览帧。** 远程预览和播放经活动控制端的 `GET /api/v1/files/{id}/preview?frame=N`，原片下载使用一次性票据。`frame` 必须是从 0 开始且小于 Host 返回帧数的整数，缺失、非整数、重复或负数由 Host 返回 400；FITS 序列目录不作为单文件打开、解析或编辑。

### 平台限制与验证边界

- 平台专用实现包括 `ObservatoryShell`/`CameraScreen` 本机壳层、旧版远程工作台（`RemoteClientController`/`RemoteSessionMirror`）、Android WebView 与浏览器 iframe 星图宿主、预览/图表/文件选择、通知、后台服务、系统权限和设备驱动，以及 Host 端点和任务服务。
- 远程查看端默认不显示私有器材、导星画面、精确观测地点、设备设置投影和原片文件；页面只读约束与 Host 授权同时生效。
- 旧 Host 缺少 `files.preview`、`camera.preview.focus`、星图 FOV POST 或设备设置投影时，共享页按能力显示不可用或使用受限兼容路径，不把降级视为完全等价。
- 真实相机、赤道仪、导星相机、旋转器、太阳器材、USB Hub 供电、弱网大文件、6～8 小时息屏与热稳定、Safari 18.2+ 真机和真实控制权交接属于独立现场验收。
- 全量编译、`remote-shared` 148 项与 `app` 2221 项 JVM、星图 JS 回归、生产 Wasm `9e59a3f1035a476733ad.wasm`、严格 CSP 13/13 组、S22 真机本机可见 Chromium 与 Android 模拟器（235 次执行、去重 234 项全部通过）结果见[验证顺序](05-validation.md)；最终复审 `findings=[]`。

## 阅读顺序

1. [控制权、只读隔离与交接](01-authority.md)
2. [模块依赖与共享边界](02-modules.md)
3. [共享远程协议与离线 Web 部署](03-protocol-web.md)
4. [Host 观测计算与 Client 后期修图](04-computation.md)
5. [验证顺序与退出条件](05-validation.md)

## 目标结构

```mermaid
flowchart TD
    UI["commonMain 共享 Compose 页面与交互"] --> State["按业务组织的状态与动作接口"]
    State --> Local["Android 本机会话与本地 Host"]
    State --> Remote["共享远程会话与协议"]
    Remote --> Native["Android 远程网络/WebView/传感器/文件适配"]
    Remote --> Web["浏览器同源请求/iframe/下载上传适配"]
    Native --> Gate["Host 会话、唯一控制权、只读投影"]
    Web --> Gate
    Gate --> Tasks["Host 任务、设备仲裁与 Rust 计算"]
    Local --> Tasks
    Tasks --> HW["设备驱动、Rust 计算、原片存储"]
```

一个 Host 同时最多有一个完整远程控制端。其他会话只读浏览，各自缩放、切页和查看允许的公开预览，不改变其他会话。Host 本机保留紧急停止和收回控制权能力。
