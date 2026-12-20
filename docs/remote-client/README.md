# 靛空台远程客户端架构研究

## PR #50 合并后的差距与本轮变化

2026-12-20 以 PR #50 合并提交 `9e0c2cb` 为基线，按本轮源码对照。Android 本机由 `ObservatoryShell.kt` 组织页面，Android 远程和浏览器进入 `SharedRemoteWorkspace`。下表“本轮”指 `9e0c2cb` 之后的改动。

当前受审代码为 `b56db857be6f5014cb5d893ee9d7ab24ac476f89`：`review2.log` 已在 `bffa2ab` 上确认初审六项修复，`review3.log` 无新发现。应用 2175 项、共享 114 项 JVM 测试，以及模拟器 x86_64 的 15 项和 117 项仪器测试均通过；NINA 往返 1 项重复、去重后 131 项唯一。`webFinal.log` 12/12 组通过（Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium + 模拟 Host）；`liveFinal.log` 验证 S22 SM-S9010 独立测试包与可见 Chromium 全通过，包内 Wasm 与浏览器验证产物逐字节相同。本轮受审代码的自动化、模拟器和 S22/Web 验收完成。证据见[验证记录](05-validation.md#合并后验收结果)。

| 路径 | PR #50 基线 | 本轮源码变化 | 平台、能力与验收边界 |
|---|---|---|---|
| 导航与返回 | 本机使用独立返回栈，远程在 `RemoteWorkspaceApp` 单独记录来源、浮层和选中文件 | 远程使用共享 `RemoteWorkspaceNavigation` 与 `ObservatoryNavigation` 返回栈，Android 本机与远程复用 `ObservatoryWorkspaceFrame` 和导航状态。Tools 后期入口只复用无来源任务，Media 入口按稳定文件 ID 绑定 `ObservatoryMediaItem` | 共享导航模型与壳层，Android 本机的本地状态和页面接线仍由 `ObservatoryShell`/`CameraScreen` 维护；S22/Web 分项验收已通过，独立业务代码边界见下文 |
| 工具 → 后期叠加 | 本机区分后期与实时，远程两个入口均指向无参数的 `STACK` 页，未提供 `postStackSlot` | 实时入口使用 `STACK/LIVE`，后期入口使用 `STACK/PLANETARY`。Android 提供 `LocalRemotePostStackSlot`，`RemotePostStackScreen` 按 `sourceItem` 下载授权 SER/PSER 副本到独立任务缓存，页内复用原生 `StackingScreen` 与 Rust 离线处理及 `PlayerScreen`；离页等待任务结束并释放副本，不支持同名回退 | Android 远程仅在有槽位且有控制权时提供媒体副本处理，媒体入口仅允许 SER/PSER；Web 无槽位，显示不支持，不回退实时。缓存从打开、离页、撤权、任务中到完成删除的完整生命周期和真机流程待验收 |
| 影像 → 查看、播放与编辑 | 远程文件详情支持预览、下载和板解，`canEdit`、`canPostStack` 为 false | 新增 Host 授权预览 `/api/v1/files/{id}/preview?frame=N`，覆盖 JPEG/PNG/FITS/SER/PSER/MP4（实现同时支持 WebP），不返回原片；原片下载仍经一次性票据和 `/api/v1/files/{id}`。旧 Host 未声明 `files.preview` 时，受限大小的静态图片回退旧字节预览。Android 编辑仅允许 JPG/JPEG/PNG/FIT/FITS，经编辑槽位下载副本并复用原生编辑页；Web 未提供编辑槽位 | 活动控制端且 Host 声明 `files.preview` 才启用帧预览；编辑仅在有槽位、控制权和受支持类型时启用。最终 Web 12/12 组及 S22 最终包验收通过；旧包 S22/webS22 结果保留为历史 |
| 拍摄 → 预览、对焦与虚拟观测 | 共用拍摄参数面板，远程未接对焦辅助、太阳 ROI 查找和虚拟观测菜单 | 共享 `CameraPreviewTools`、`SharedFocusAssistOverlay` 已接入拍摄页；`/api/v1/focus/preview` 在 Host 按已下发主画面序号与 ROI 调用 Rust `planetary_stack` 的焦点测量，返回 HFD 或行星锐度读数，能力为 `camera.preview.focus`；`solarRoi.recommend` 在 Host Rust 路径推荐光谱 ROI（`solar.roi`）；虚拟观测命令（`camera.virtualObservation`）复用共享交互 | 只读端不显示写操作。旧 Host 缺少能力时隐藏或提示不可用。Android 本机焦点读数同样经本机 Rust；Web 不编译 Rust Wasm。真实对焦效果、ROI 与虚拟观测待真机验收 |
| 星图 → 取景与时间 | 远程已有 Stellarium、目标库和板解曝光框，缺少光路与视场、星图时间、影像工具、手机跟随和叠加层锁定 | `ObservatoryStarMapScreen` 接入共享 `StarMapFovSheet`、时间、叠加层锁定、手机跟随和 `StarMapPlatform`。FOV 计算由 Rust `observatory_domain` 的 `optics.computeFov` 完成；Android 本机走 JNI，Android 远程与 Web 走 `POST /api/v1/star-map/fov`，Host 校验活动控制、同源 JSON 和请求大小。Android 会话光学几何接入 `withSessionGeometry`，`ProvideAndroidStarMapPlatform` 提供方向传感器 | Android 使用 WebView，Web 使用同源 iframe 作为独立星图宿主；Web 无本地 Rust FOV。旧 Host 缺少 FOV POST 时显示不可用；真机传感器、缓存、在线巡天与 Stellarium 消息待复测 |
| 器材 → 设备设置与虚拟观测 | 三端共用设备页与赤道仪详情，本机另开高级设置，远程仅有部分控制 | 共享设备设置页 `ObservatoryEquipmentSettings` 与 Host 投影 `RemoteEquipmentSettingsHost`。活动控制端可读取和保存相机默认、调焦器、平场罩、旋转器与电源盒字段。旋转器按 `stepsPerDegree`、`reversed`、可选 `hold` 分步发送并在每步前后回读；失败、换机、断开或撤权返回 `PARTIAL`/`READBACK`，界面显示已应用字段和当前读回 | 无控制权或旧 Host 缺少字段时只读或不可用。逐设备字段、部分保存提示、保存冲突和系统操作边界待真机复测 |
| 拍摄 → 太阳重建 | 远程将两个回调都接到硬件页，需手动切换 | 共享导航提供太阳标签参数，远程按入口区分硬件页与重建入口，空闲时可直接进入重建标签 | 硬件任务运行时的限制与切换保留情况待三端验证 |

优先核对入口与实际动作，再按原生页面验收剩余交互。[模块边界](02-modules.md)记录源码归属，[验收清单](05-validation.md#合并后验收结果)区分已取得的分项实测、待复测项、已复审修复和未实现功能。

**每台 Host 同时最多有一个完整远程控制端。其他远程客户端只能查看。** Android App、iPhone Safari、平板和电脑竞争同一个控制席位。允许无人控制时继续执行已获授权的自动任务。Host 本地保留设备安全处置能力。

### 2026-12-20 分项里程碑与复审状态

- **Rust 测试**：`planetary_stack` 17/17、`observatory_domain` 42/42 通过，覆盖焦点 HFD、预览亮度 16 位、星图 FOV 与无效几何拒绝。
- **JVM 测试**：`emu6`/XML 核对应用 2175 项、共享 114 项，均为 0 失败、0 错误、0 跳过。
- **API 34 x86_64 仪器测试**：`instrument3.log` 15 项（星图面板 14 项 + NINA 往返 1 项）和 `instrument4.log` 117 项均 OK、无跳过。NINA 导入导出一项重复，去重后 131 项唯一，已确认导出。模拟器 APK 的内嵌 Web 资源沿用此前构建产物，最终浏览器验收见下条。
- **最终 Web 验收（`webFinal.log`）**：12/12 组通过，Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium 使用模拟 Host；赤道仪与竖屏点动各 9/9。`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块定位、播放/暂停/续播、MP4 节拍、FITS 静帧、撤权后停止并关闭播放器以及返回。
- **S22 最终验收（`liveFinal.log`）**：S22 SM-S9010 独立测试包 `v1.2.0-sequence` build 80，APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`；包内 Wasm 与浏览器验证产物逐字节相同。可见 Chromium 与 S22 全通过：两次 JPEG 预览均为 HTTP 200、8,409 字节且播放器正常，赤道仪详情、返回、控制释放转只读及星图显式导航均重验通过。
- **复审**：`review2.log` 在 `bffa2ab` 上确认初审六项修复；`review3.log` 在受审提交 `b56db857be6f5014cb5d893ee9d7ab24ac476f89` 上未发现新问题。
- **旧包 S22（历史）**：`v1.2.0-sequence` build 80（APK SHA-256 `986546F0A1DE3EA2D3C781E4266892C772D68CC5164A32A085B02EF363FD476E`，Wasm `b50308c8275a411da63b.wasm`）的 `live6.log` 通过五个工作区、控制申请/释放、两次 JPEG 授权预览（每次 HTTP 200、8,409 字节）与返回、赤道仪详情返回；结果保留为历史。
- **旧包 Chromium（历史）**：`webS22.log` 11/12 组通过，`media_frames` 连续上一帧在帧 98 超时失败；该旧包结果保留为历史，最终 Web 已通过 12/12 组。
- **验收边界**：Safari 18.2+ 真机、真实相机/赤道仪/导星/太阳器材、USB Hub 供电和 6～8 小时息屏稳定性仍属独立现场验收，不由上述模拟器/Chromium 结果替代。

## 已确定的方向

| 目标 | 对工程的约束 |
|---|---|
| 一份业务界面 | Android 和浏览器从同一组 Compose 源码编译，共用状态模型、交互和远程协议。Android 本机也逐项复用这些界面 |
| 浏览器作为长期远程入口 | Compose Multiplatform Web 产物随 APK 分发，Host 局域网提供资源，无需独立网站。iPhone 只作为客户端 |
| 单控制端，多观看端 | 控制席位与客户端平台无关。所有其他会话使用 Host 限定的只读数据，各自缩放、切页，互不影响 |
| 观测计算归 Host | 包括对极轴、解析、设备控制闭环和采集文件。客户端断线不应导致计算迁移或重复启动 |
| 后期修图优先 Client | 处理已完成的影像副本，按客户端资源决定可用范围。首版远控没有自研 Rust Wasm 依赖。Kotlin/Wasm 与图形运行时仍属于 Web 构建 |

## 共享远程架构基线（2026-12-19，以下构建和测试数字为历史记录）

| 组成部分 | 实现位置 | 说明 |
|---|---|---|
| 共享 KMP 模块 | `remote-shared/` | `androidTarget()` + `wasmJs`，共享 Compose UI、数据模型、协议解析、命令编码、Ktor 传输、轮询与手动移动租约 |
| 共享状态与控制器 | `RemoteWorkspaceController.kt`、`RemoteApi.kt`、`RemoteProtocol.kt`、`RemoteCommands.kt` | 真实连接 Host `/api/v1/state`、`/api/v1/frame/{kind}.jpg`、`/api/v1/command` 与 `/api/v1/files`；断线重连和 401 失效提示 |
| 共享 Compose 界面 | `RemoteWorkspaceApp.kt`、`ui/screens/Observatory*Screen.kt`、`ui/components/*` | Android 远程与浏览器共用星图、拍摄、影像、器材、工具五个工作区。本机复用范围见上表 |
| 浏览器分发 | `remote-shared/build/dist/wasmJs/productionExecutable/` → APK `assets/remote/compiled/` | 通过 `prepareRemoteWebAssets` 自动嵌入 APK；`index.html` 离线加载中文子集字体，不依赖公网 |
| Host 静态资源 | `RemoteWebAssets.kt`、`RemoteHttpServer.kt` | Host `/` 优先提供 Compose Web 客户端；按白名单提供 JS/Wasm/字体、MIME、缓存与含 `'wasm-unsafe-eval'` 的 CSP；旧页面仅作缺失时回退 |
| Android 远程端 | `MainActivity.kt`、`CameraViewModel.kt`、`RemoteObservatorySettings.kt` | “设置 → 远程观测”扫描或输入链接后进入共享远程工作区，返回键/返回按钮退出；保留“使用旧版远程界面”兼容入口 |
| 单一控制权与只读隔离 | `RemoteHttpServer.kt`、`RemoteSessionArchitecture.kt`、`RemotePublicStatusProjection.kt`、`RemoteWorkspaceController.kt` | 扫码只取得申请资格；`POST /api/v1/control` 的 `claim/heartbeat/release/takeover` 管理席位；实例凭据仅保存在客户端内存，状态轮询不占用或续租。观看端只接收公开状态、主画面与实时叠加；导星画面、设备标识、精确台址、模板、诊断和文件仅活动控制端可用；浏览器下载使用绑定会话、文件与代次的一次性短期票据 |

### 构建与验证

```powershell
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:testDebugUnitTest
```

- Android 与 Web 使用 Kotlin 2.2.21、Compose Multiplatform 1.9.3、Gradle 8.7、AGP 8.6.0、compileSdk 35。
- Android API 34 x86_64 模拟器仪器测试通过：验证 APK 资产扫描、Host 静态服务、真实 OkHttp 会话、显式申请控制、预览 JPEG 解码与命令下发。
- 共享模块 `remote-shared:testDebugUnitTest` 4 项通过；Android 全量 `app:testDebugUnitTest` 2092 项通过，0 失败。
- 使用带严格 CSP、Cookie 会话和远程 API 的模拟 Host，在无头 Chromium 验证被动打开、显式申请、同 Cookie 多标签隔离、显式接管与旧页失效、增益步进、赤道仪手动移动 `start → renew → stop` 租约、单张拍摄、一次性票据下载、释放后重新申请与移动端只读限制。
- 远程 HTTP/协议测试覆盖显式申请、重复申请冲突、强制接管使旧凭据与旧代次失效、同 Cookie 多标签实例隔离、观看端字段裁剪、导星通道判权、一次性下载票据与同命令 ID 不同请求拒绝。
- 当时未覆盖的真实环境验证包括 iOS Safari 18.2+ 真机、S22 覆盖安装后的完整 UI 流程、App 在长时热点/息屏下的完整远控，以及旧版本原生远程界面全部专属流程在共享工作区中的逐项等价迁移。

## 当前实现与后续研究项的边界

2026-12-20 的源码边界如下。本轮最终验收证据见[验证记录](05-validation.md#合并后验收结果)；历史发布和旧包结果不作为当前验收依据。

- **单控制端与只读隔离。** 控制座席经 `POST /api/v1/control` 的 `claim/heartbeat/release/takeover` 管理，状态轮询不申请或续租。观看端只接收公开白名单状态、主画面与实时叠加；设备标识、精确台址、导星画面、文件历史、解算与太阳诊断、设备设置投影不向观看端返回。控制凭据只保存在客户端会话内存，释放、接管、超时或撤销后旧代次失效。
- **授权预览与独立原片下载。** `/api/v1/files/{id}/preview?frame=N` 只对活动控制端且 Host 声明 `files.preview` 时开放，返回 JPEG 帧和 `X-Indigo-Frame-Count`，覆盖 JPEG/PNG/FITS/SER/PSER/MP4（另支持 WebP），不返回原片。旧 Host 缺少该能力时仅对受限大小的静态图片回退一次性票据字节预览。原片仍经 `/api/v1/files/{id}/ticket` 取得 60 秒一次性票据，再下载 `/api/v1/files/{id}`；票据绑定会话、文件与授权代次。
- **Host Rust 与授权接口。** 对焦读数由 `GET /api/v1/focus/preview` 在已下发主画面序号与 ROI 上调用 Rust `planetary_stack` 测量，要求活动控制端并受 `camera.preview.focus` 门控。星图 FOV 由 Rust `observatory_domain` 的 `optics.computeFov` 计算；Android 本机经 JNI，Android 远程与 Web 经 `POST /api/v1/star-map/fov` 调用 Host。Host 端点只接受活动控制端、同源 `application/json`，请求上限 8,192 字符；旧 Host 无此端点时显示不可用。
- **实际客户端能力。** Android 本机使用本机 Compose、WebView 星图、本机 Rust 对焦与 FOV 以及完整本机编辑/后期；Android 远程使用共享 Compose 与 WebView 星图，经平台槽位和授权副本复用本机编辑与 SER/PSER 后期叠加，结果页内复用 `PlayerScreen`；编辑只允许 JPG/JPEG/PNG/FIT/FITS。Web 使用 Compose Wasm 与同源 iframe 星图，提供预览、播放、下载与上传，FOV 和焦点读数来自 Host，不编译 Rust Wasm，不显示编辑与后期入口。
- **共享状态与平台边界。** 共享层持有导航、草稿、选择与能力显示；Host 执行设备、任务、计算与持久化。USB 授权、热点、通知、系统文件选择、WebView/iframe 消息和传感器生命周期留在平台层。Android 星图通过 `ProvideAndroidStarMapPlatform` 使用方向传感器；会话光学几何经 `withSessionGeometry` 合并相机与板解提示。
- **仍独立维护的业务代码与平台适配。** 共享范围是导航/状态/动作契约、远程页面和共享组件。Android 本机仍由 `ObservatoryShell`/`CameraScreen` 组织壳层与本地状态，并保留未迁移的原生拍摄、星图宿主、序列、叠加、极轴、太阳等页面；旧版远程工作台保留 `RemoteClientController`/`RemoteSessionMirror` 兼容路径。Host 的 `RemoteObservatoryController`、`RemoteHttpServer`、文件/对焦/FOV 端点、设备驱动与前台服务独立；Android 的 WebView、`MainActivity` 槽位、`RemotePostStackScreen`/`RemoteMediaEditor`/`PlayerScreen`、缓存和文件选择属于平台适配；Web 的 iframe、浏览器下载/上传与无 Rust 计算属于 Web 适配。上述共享是局部页面与模型复用，不能表述为全应用只有一份实现。
- **当前验收状态。** 应用 2175 项、共享 114 项 JVM 测试、API 34 模拟器 15+117 项仪器测试、最终 Web 12/12 组和 S22 最终包通过；`review3.log` 在 `b56db85` 无新发现。Safari 与真实器材长时验收另列。

### PR #50 合并前验证范围

浏览器回归使用本机构建的 Compose Wasm、Chromium 与回环模拟 Host。板解后的星图加载实际 Stellarium 资源。本轮 2,171 项 JVM 测试和 132 项 API 34 模拟器用例经分组复测通过。具体数量、失败复测、未覆盖项目和本地包信息见 [P1 验证记录](05-validation.md)。现场仍需复验真实器材的动作与图像、弱网断开时的停机、Safari 触摸和整夜功耗。

### 跨端验收对照

下表以原生页面为基准，列出可以在浏览器中实际操作的路径。文件名指向 `remote-shared/src/commonMain` 下的共享实现。远控仅在 Host 报告相应能力且当前实例持有控制权时提供写操作。

| 任务 | 共用的原生组件 | 浏览器操作与限制 |
| --- | --- | --- |
| 赤道仪 | `SharedMountControlScreen.kt`、`MountManualControlCard.kt` | 顶栏进入详情。连接及授权在 Host 完成，读写模式与可用方向服从 Host。 |
| 拍摄 | `ControlPanel.kt`、`CameraPreviewTools.kt`、`PlanetTrackingControls.kt`、`SharedFocusAssistOverlay.kt` | 预览中打开参数，切分区、编辑 ROI、检查行星跟踪窗口、太阳 ROI 推荐和虚拟观测菜单。对焦辅助在 Host 经 Rust `planetary_stack` 测量并由 `camera.preview.focus` 门控，旧 Host 不提供读数。Host 回读不得覆盖正在编辑的值。 |
| 导星 | `GuideWorkbench.kt`、`SharedGuideCanvas.kt`、`SharedGuideSettingsDialog.kt` | 旋转预览、选星、启停、校准、剖面、曲线和散点。按轴编辑滤波参数，采样和统计留在 Host。 |
| 序列 | `SimpleSequenceEditor.kt`、`SharedSequenceAdvancedEditor.kt`、`SequenceTree.kt` | 编辑简单计划或高级树、拖放、插入片段、保存模板。Host 版本变更时重新核对，再单独确认运行。 |
| 实时叠加 | `LiveStackControls.kt`、`SharedStackRoiPanel.kt`、`SharedCalibrationPanel.kt`、`SharedBackgroundEditor.kt` | 可选合并档、比例与裁剪中心，Host 复核可用范围。选择校准主帧或用 Host 上的 SER、PSER 制作，设置背景与保护区域，导出 FITS 和 PNG。过期任务与离线处理占用会阻止写入。 |
| 图像解析 | `HostSolveControls.kt`、`SolveOpticsFields.kt`、`SolvedFrameAction` | 当前帧或 Host 文件解析成功后，在星图查看有位置角的 J2000 曝光框。返回保留文件和参数。曝光框不能充当实时指向，也不会同步架台。 |
| 极轴 | `SharedPolarWorkflow.kt`、`PolarRefreshSelector` | 手动模式按顺序采三点，或确认后自动移动两次。复测引用本次基准，单次或连续更新。容差设为零时需手动停止。图像区是实时预览。 |
| 太阳 | `SharedSolarHardwareTab.kt`、`SolarSlitControls.kt`、`SharedSolarReconstruction.kt`、`SharedSolarHistory.kt` | 设备准备、试扫、点动、往复确认、选择 SER、调整重建、按需查看任务与产品。演示不控制设备。 |
| 星图 | `ObservatoryStarMapScreen.kt`、`StarMapFovSheet.kt`、`StarMapPlatform.kt` | Android 使用 WebView，Web 使用同源 iframe。FOV 由 Rust `optics.computeFov` 计算，Android 本机走 JNI，远程客户端走 Host `POST /api/v1/star-map/fov`；Web 不在本地计算 FOV。 |
| 影像 | `ObservatoryMediaScreen.kt`、`ObservatoryMediaDetailScreen.kt`、`ObservatoryMediaPlayer.kt` | 文件选择器由平台提供。授权预览通过 `files.preview` 读取 JPEG 帧，原片下载另取一次性票据；旧 Host 仅对受限大小静态图片回退字节预览。编辑只允许 JPG/JPEG/PNG/FIT/FITS；Android 在槽位和控制权成立时复用原生副本处理与 SER/PSER 后期叠加，浏览器隐藏编辑与后期入口。 |

## 阅读顺序

1. [控制权、只读隔离与交接](01-authority.md) 解释为何现有独占租约还不足以覆盖目标，给出权限表、断线行为和验证场景。
2. [模块依赖与共享边界](02-modules.md) 记录 Kotlin 统计、间接依赖、页面分组和三个实际调用路径。
3. [协议迁移与离线部署](03-protocol-web.md) 记录协议兼容、构建工具链、Safari、缓存与安全策略。
4. [Host 计算与 Client 修图](04-computation.md) 追踪对极轴的临时 FITS 路径，评估 Rust、原片、配方及导出。
5. [验证顺序与退出条件](05-validation.md) 区分合并前验证、合并后复测和现场验收。

## 目标结构

```mermaid
flowchart TD
    UI["共享 Compose 页面与交互"] --> State["按功能组织的状态与操作接口"]
    State --> Local["Android 本机会话"]
    State --> Remote["共享远程会话与协议"]
    Remote --> Native["Android 网络与文件适配"]
    Remote --> Web["浏览器同源请求与下载适配"]
    Native --> Gate["Host 会话、唯一控制权、只读数据过滤"]
    Web --> Gate
    Gate --> Tasks["Host 任务与设备仲裁"]
    Local --> Tasks
    Tasks --> HW["设备驱动、Rust 计算、原片存储"]
    Gate --> View["公开状态与允许观看的预览"]
    Gate --> Files["授权控制端读取已完成的作品"]
    Files --> Edit["可选的本地修图与导出"]
```

一个席位约束的是远程操作权。扫码观看、画面解码、浏览历史、修图草稿都可在各自设备上独立维护。Host 仍负责控制资源互斥，例如序列占用主相机时，即使控制端也要遵守占用规则。

## 默认策略：已落地的部分与待收敛部分

- 控制二维码授予申请资格。空闲时通过明确操作取得控制，忙时可观看。控制者主动释放或 Host 撤销后，其他设备仍需主动申请。只读二维码始终只能观看。
- 观看端首期仅开放获准的实时画面和精简状态。默认关闭原片、历史文件、导星细节、设备标识和精确台址。公开范围可再收敛或扩大。
- Host 本机保留紧急停止和收回控制权。普通本地写入遇到远程控制者时，建议先显式接管，避免双向改参。断线时各类任务的处置见[控制权设计](01-authority.md)。
- 扫码默认进入共享工作区。Android 旧版原生远程界面仅作为设置中的兼容入口保留，不再作为本轮验收基线；Host 缺少编译产物时保留旧页面回退。

本轮改造修改了 Android 远控入口、Host 静态资源、会话与控制权协议、只读数据投影和共享 KMP 模块。旧版原生工作台和旧 HTML 页作为兼容基线保留；[原路线图](../REMOTE_OBSERVATORY_ROADMAP.md) 中多控制端接入的描述统一按单一活动控制席位理解；[任务清单](../../TODO.md) 已记录已实现和待验收边界。安全目标与[交互规范](../INTERACTION_GUIDELINES.md)、[设备交互约定](../DESIGN_NOTES.md) 一起验收。
