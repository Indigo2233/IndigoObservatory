# 模块依赖与共享边界

[研究索引](README.md) · 本文说明模块依赖、共享页面入口和平台职责边界；验证范围见[验证顺序](05-validation.md)。

## 模块归属

| 模块或源码集 | 当前内容 | 边界 |
|---|---|---|
| `remote-shared/src/commonMain` | 共享状态与动作接口（`ObservatorySessionUi`、`ObservatoryActions`）、会话/路由与壳层、远程协议与控制器、各业务共享页面与组件（含 `ObservatoryTargetLibraryPage`、`ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen`、`ObservatoryCapturePage`、`StarMapPage`）、`SensorAngleRuntime.kt`/`SensorAngleUiHost.kt`、平台服务契约 | 包含 Compose 页面、状态投影模型、输入/确认和只读规则；不包含 Host 设备驱动、任务执行、生产计算、文件持久化、Cookie/位图和系统生命周期实现；不编译 Rust Wasm |
| `remote-shared/src/androidMain` | Android 平台适配：OkHttp、`BitmapFactory`、MediaStore/文件缓存、授权副本流、WebView 星图宿主、基础 `StarMapPlatform.android`（时间、偏好、在线与缓存能力，传感器默认关闭） | 不承载本机相机/架台/导星控制和 Host 业务端点；方向传感器由 app 的 `AndroidStarMapPlatformAdapter` 注入 |
| `remote-shared/src/wasmJsMain` | 浏览器平台适配：同源 Cookie 与 HTTP、Skia 解码、锚点下载、流式上传、页面隐藏/失焦处理、iframe 星图宿主 | `StarMapPlatform.wasmJs` 声明无方向传感器、无在线巡天、无影像缓存；无 Rust Wasm、编辑槽位和后期叠加槽位 |
| `app`（Android） | 本机 Host 与 Android 适配：`CameraViewModel`、`ObservatoryShell`、`AndroidObservatorySession`、`CameraScreen`、`AndroidCapturePageAdapter`、`AndroidSequenceWorkspace`、`AndroidEquipmentWorkspace`、`AndroidMediaWorkspace`、`LocalMediaDetailAdapter`、`MediaBatchViewModel`、`AndroidStarMapPlatformAdapter`、`MainCameraPushToScreen` 等；Host 的 `RemoteObservatoryController`、`RemoteHttpServer`、文件/对焦/FOV/旋转器角度端点、设备驱动、JNI 和前台服务 | 依赖 `:remote-shared`。系统 USB/蓝牙/定位/通知权限、文件选择、批量归档和后台服务留在 Android/Host；旧版远程工作台保留兼容入口 |
| `app/src/main/rust` | 观测与科学计算内核：导星滤波、`planetary_stack` 对焦/亮度、叠加、解析/极轴、太阳重建、`observatory_domain` 的 FOV、旋转器角度映射/校准与序列模型 | Android 本机通过 JNI 调用，远程/Web 由 Host 调用；不增加 Kotlin/JS 生产算法 |

构建关系：`settings.gradle.kts` 包含 `:app` 与 `:remote-shared`。`:app:prepareRemoteWebAssets` 将 `:remote-shared:wasmJsBrowserDistribution` 的生产文件复制到 APK 的 `assets/remote/compiled/`，`RemoteHttpServer` 优先提供这些文件。构建和分发产物由当次构建生成。

## 三端页面与适配入口

Android 本机由 `ObservatoryShell`/`CameraScreen` 组织会话与返回；Android 远程和 Web 进入 `SharedRemoteWorkspace`/`RemoteWorkspaceApp`，通过共享 `ObservatoryWorkspaceFrame`、`ObservatoryWorkspaceRouting`、`ObservatoryNavigation` 和 `RemoteWorkspaceNavigation` 驱动同一组业务页面。旧 Android 远程入口通过 `RemoteClientController`/`RemoteSessionMirror` 保留兼容路径。

| 业务 | `commonMain` 共用页面/组件 | Android 本机适配 | Android 远程与 Web 差异 |
|---|---|---|---|
| 拍摄 | `ObservatoryCapturePage`、`ObservatoryCaptureScreen`、`CapturePagePlatform`、`ControlPanel`、`CapturePreviewLayout`、`RecordBar`、`CameraPreviewTools`、`CaptureMountPad`、`SharedFocusAssistOverlay`、`CaptureVirtualObservationMenu` | `CameraScreen`、`AndroidCapturePageAdapter`、`AndroidObservatorySession`；本机预览渲染、图表、ROI/CFA、设备选择、本机 Rust 对焦和系统对话框；`captureMountRateChangeAvailable` 门控调速 | 远程/Web 共用 `ObservatoryCaptureScreen`，以 Host 预览帧、Host `/api/v1/focus/preview` 和虚拟观测命令接入；调速仅在 Host 声明 `mount.rate` 时可选 |
| 导星 | `GuideWorkspace`（含 `GuidePage`、`GuideWorkspaceUi`、`GuideWorkspaceActions`、`GuideDevicesPanel`）、`ObservatoryGuideScreen`、`GuideWorkbench`、`SharedGuideImage`、`SharedGuidePlots`、`SharedGuideSettingsDialog`、`GuideStarPanel`、`GuideStarSummary` | `GuideScreen` 绑定 `CameraViewModel`、本机 `GuideDisplayFrame`、`GuideStarThumbnail`、`GuideModule.rms`、本机设备选择与 `rememberAndroidMount` | `ObservatoryGuideScreen` 绑定远程快照、`GuideVisuals`、Host RMS 和预览帧；观看端不接收私有星图/导星资料，写控件停用 |
| 序列 | `SequenceWorkspace`（含 `SequencePage`、`SequenceAdvancedEditorHost`）、`ObservatorySequenceScreen`、`SimpleEditor`、`SharedSequenceAdvancedEditor`、`SequenceEditorDocument`、`SequenceTree`、`SequenceAddPanel` | `SequenceScreen`、`AndroidSequenceWorkspace`、`SequenceAdvancedEditor`；绑定 `SequenceRuntime`、恢复核对、模板/文件选择、导入导出分享、通知选项和本地硬件预检 | `ObservatorySequenceScreen` 绑定 Host 修订、可离线保留的简单草稿、显式应用的高级树、模板/片段和冲突提示；`pendingSimpleEdit` 保存 Host 基线，无 Android 文件选择/通知入口，浏览器无本地 Rust 执行 |
| 器材与设置 | `ObservatoryEquipmentScreen`、`ObservatoryEquipmentSettingsPage`、`MountControlScreen`、`SharedMountControlScreen`（含内联 `MountSiteTimePanel`）、`MountConnectionSettings`、`MountManualControlCard`、`DeviceConnectionCard` | `AccessoriesScreen`、`AndroidEquipmentWorkspace`、`DeviceSettingsScreen`；USB/蓝牙权限、本机设备列表和本机 Host 设置 | `RemoteEquipmentSettingsHost` 投影活动控制端字段；地点与时间使用内联 `MountSiteTimePanel`（不创建 Dialog 模态层）；Host 负责校验、权限和持久化；观看端无设置投影 |
| 影像与播放 | `ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen`、`ObservatoryMediaDetailModels`、`ObservatoryMediaPlayer`、`MediaParityPolicy`、`ObservatoryMediaLibraryExtras`、`ObservatoryFullscreenImageViewer` | `AndroidMediaWorkspace`、`LocalMediaDetailAdapter`、`MediaBatchViewModel`；本机文件、MediaStore、可编辑 JPG/JPEG/PNG/FIT/FITS 与 `onLocalEdit` 槽位、后期叠加、缓存、批量分享/导出/回收站和 `PlayerScreen`；旧 `MediaFileBrowser`、`MediaBatchActions` 已移除 | 远程使用 Host 授权预览帧 `/api/v1/files/{id}/preview?frame=N` 与一次性票据原片下载；Android 远程可提供编辑/后期槽位，Web 隐藏这些入口；远程协议不提供本机批量归档槽位 |
| 实时叠加 | `ObservatoryStackScreen`、`ObservatoryStackWorkflow`（`SharedStackWorkflowScreen`）、`LiveStackControls`、`LiveStackWorkbench`、`SharedStackRoiPanel`、`SharedCalibrationPanel`、`SharedBackgroundEditor`、`SharedStackImage` | `StackingScreen` 注入本机预览、图表、全屏、校准面板、录制选择器和本机 Rust 离线叠加 | `ObservatoryStackScreen` 复用共享页面；Host 负责实时/离线叠加任务与文件；Android 远程可选后期叠加槽位，Web 无本地槽位 |
| 目标库 | `ObservatoryTargetLibraryPage`、`ObservatoryTargetLibraryContent`、`rememberObservatoryTargetLibraryState` | `TargetLibraryScreen` 绑定本机 `AssetDeepSkyCatalog`、定位和返回动作 | `ObservatoryStarMapScreen`、`RemoteWorkspaceApp` 与星图内目标选择共用同一页面；旧 `ObservatoryTargetLibraryDialog` 已移除 |
| 星图与旋转器角度 | `ObservatoryStarMapScreen`、`StarMapPage`、`StarMapHud`、`StarMapFovSheet`、`StarMapPageSensorAngle`、`StarMapSensorAngleControls`、`SensorAngleRuntime.kt`、`SensorAngleUiHost.kt`、`StarMapPlatform`、`StarMapOverlayBridge`、`StarMapInteractionState`、`ObservatoryStellariumMapHost` | `StarMapScreen`、Android WebView 宿主、本机 JNI `optics.computeFov`/`optics.computeSensorAngle`、本机在线资源/缓存、`StarMapPhoneOrientation` 仅浏览手机跟随及样本过期暂停；`starMapMountRateChangeAvailable` 门控调速 | Android 远程 WebView 与 `ProvideAndroidStarMapPlatform`/`StarMapPhoneOrientation` 方向传感器适配；Web 同源 iframe、无方向传感器/在线巡天/本地缓存；Android 远程与 Web 的 FOV 和 `operation:"sensorAngle"` 经 Host `POST /api/v1/star-map/fov` |
| 解析与极轴 | `SharedPlateSolvePage`、`SharedPolarWorkflowPage`、`ObservatorySolveScreens`、`SharedPolarWorkflow`、`ObservatoryPreparationScreens`、`SolveOpticsFields`、`HostSolveControls` | `PlateSolveScreen`、`PolarAlignmentScreen`、`PointingCameraCalibrationScreen`；本机目录/星表/采样/解算和传感器 | 远程经 `RemoteObservatoryActions` 调用 Host 解析、极轴采样/解算和任务；Web 不下载临时 FITS 执行本地求解 |
| 太阳 | `ObservatorySolarScanScreen`、`ObservatorySolarWorkflow`、`SharedSolarHardwareTab`、`SharedSolarReconstruction`、`SharedSolarHistory`、`SolarSlitControls`、`SharedSolarDemo` | `SolarScanScreen` 注入本机预览、MJSol'Ex/Rust 重建、产品文件和硬件动作 | 远程经 Host 命令执行试扫、往复、重建和历史；Host 独占 MJSol'Ex 和文件处理，Web 无本地 Wasm |
| 推镜与观测地点 | `ObservatoryPushToScreen`、`ObservatoryMainCameraPushToScreen`、`ObservatoryUnsupportedPushToScreen`、`ObservatoryPushToRequestTracker`、`ObserverSiteDialog`、`StarMapPlatformSiteStore` | `MainCameraPushToScreen`、`PushToExperienceScreen`、`AuxiliaryPushToScreen`、本机指向参考/测量、手机定位和观测地点存储 | `RemoteMainCameraPushToScreen` 使用 Host 当前帧解析结果；辅助推镜显示不支持；观测地点 UI 共用，远程/Web 使用客户端手动观测地点，不支持手机定位；Host 观测地点仅对受权控制端读写 |

`CapturePagePlatform` 只传递预览渲染、相机选择、ROI/CFA 对话框、全屏、图表等平台槽位；`StarMapPlatform` 提供时间、偏好、在线巡天、影像缓存和方向传感器能力；`ObserverSitePlatform` 由 Android 本机提供手机定位，远程/Web 的 `StarMapPlatformSiteStore` 只保存客户端本地观测地点且 `supportsPhoneLocation=false`，Host 观测地点通过受权动作单独读写。页面结构、控件、文案、只读规则和确认流程保留在 `commonMain`。

旋转器传感器角映射、误差、校准和机械角换算的共享请求模型位于 `SensorAngleRuntime.kt`，界面求值位于 `SensorAngleUiHost.kt` 中的 `rememberSensorAngleUiResult`/`rememberSensorAngleAdjuster`。Android 本机通过 `computeSensorAngleWithLocalRust` 经 JNI 调用 `optics.computeSensorAngle`；Android 远程与 Web 经 `RemoteWorkspaceController.computeSensorAngle` 和 `POST /api/v1/star-map/fov`（`operation:"sensorAngle"`）调用 Host Rust；`wasmJsMain` 的本地实现返回 `null`，旧 Host 返回不支持时对应控件不可用。远端会话、Host 连接或控制权变化时清空旧计算结果。

## 平台能力和残余差异

- **Host 独占能力**：设备驱动与连接、采集与录制、任务调度和恢复、导星闭环与校准、叠加与后期处理、解析、极轴、太阳重建、序列执行、文件持久化、授权预览，以及 `optics.computeFov`/`optics.computeSensorAngle` 计算。Android 本机由同机 Host 模块执行，Android 远程与 Web 经 HTTP 命令或只读快照接入。
- **浏览器能力**：提供共享 Compose Wasm 页面、公开状态/控制端授权快照、主画面/实时叠加/授权文件预览、上传下载和同源 iframe 星图。浏览器不编译 Rust Wasm，不执行本地 FOV、旋转器角度映射与校准、对焦、解析、极轴校准、导星、叠加或重建算法；无方向传感器、在线巡天和本地影像缓存；无后期叠加和编辑槽位。
- **Android 平台能力**：本机提供 USB/蓝牙/定位/通知权限、相机与配件驱动、JNI Rust、WebView、MediaStore/文件选择器和前台任务服务；Android 远程在共享协议上增加 Android WebView、方向传感器、文件缓存/下载和可选编辑/叠加槽位，系统权限仍由 Host 和 Android 平台层处理。
- **只读与数据边界**：观看端不获得私有设备配置、精确 Host 观测地点、导星画面、模板和文件 ID；共享页按照 `canControl` 隐藏/禁用控件，Host 独立授权。客户端手动输入并保存在 `StarMapPlatformSiteStore` 的本地观测地点不写入 Host；Android 本机手机定位和 Host 观测地点分别由各自授权路径处理。
- **媒体编辑与 FITS 边界**：共享编辑动作只接受非目录文件且 `mediaKindSupportsClientEdit`（JPG、JPEG、PNG、FIT、FITS）的条目；详情页要求控制权及 `media.canEdit` 或本地 `onLocalEdit` 槽位，FTS 只经 Host 帧预览。普通 FIT/FITS 文件保留预览、下载、解析和平台槽位允许的编辑，Android 本机保留单文件分享；FITS 序列目录以 `scope=fits-sequence` 的虚拟媒体条目展示，只保留目录级入口，单文件分享、重命名、编辑、下载和解析对其隐藏。Android 本机由 `AndroidMediaWorkspace`、`LocalMediaDetailAdapter` 与 `MediaBatchViewModel` 提供复核帧、FITS 叠加和批量分享/导出/移入回收站；远程协议不提供该本机批量归档槽位，Web 不提供编辑/后期叠加槽位。
- **离线简单序列草稿**：`ObservatorySequenceScreen` 的 `pendingSimpleEdit` 把 Host 修订和基线草稿与用户编辑分开保存；新增或修改曝光后草稿保持 pending，失去连接且仍有未提交修改时显示离线保留提示，不隐式上传。回归入口为 `RemoteSequenceEditBindingTest`、`SequenceActionGuardTest` 和 `RemoteSequenceDraftTest`。
- **地点与时间内联面板**：三端共用 `SharedMountControlScreen` 的 `MountSiteTimePanel`。它保留读取、应用、取消、Back/Escape 与能力门控，不创建 Dialog 层，避免 Compose Web 关闭模态层时解除主语义 Owner。
- **仍保留的独立代码**：`ObservatoryShell`/`CameraScreen` 的本机壳层和旧版远程兼容路径、Host 的 `RemoteObservatoryController`/`RemoteHttpServer`/端点/驱动/前台服务、Android 的 WebView、文件/MediaStore/通知/权限适配，以及 Web 的 iframe、浏览器下载/上传和无 Rust 适配。共享页面减少重复布局，并未消除所有平台实现。
- **验证边界**：最终编译、JVM、生产 Wasm、严格 CSP Web、S22 与 Android 模拟器结果见[验证顺序](05-validation.md)；Android 模拟器 235 次执行、去重 234 项全部通过，复审 `findings=[]`。
