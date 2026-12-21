# 业务界面设计原则

> 2026-12-20。适用于 Android 本机、Android 远程客户端和 Web 远程客户端。
> 交互与任务归属继续遵循 [全应用交互规范](INTERACTION_GUIDELINES.md) 和
> [观测流程、导航与校准统一设计](OBSERVING_WORKFLOW_DESIGN.md)。

## 1. 目标

靛空台的观测业务界面只有一份。Android 本机、Android 远程和 Web 远程使用同一组
Compose 页面、同一套导航结构、同一套文案和同一套状态与动作约定。平台差异通过
能力声明和平台适配实现，页面层级保持一致。

远程客户端展示靛空台自身的业务工作区，不另建独立的远程控制面板或远程专属仪表盘。
用户从手机本机切换到远程或浏览器时，仍按星图、拍摄、影像、器材、工具寻找功能。

## 2. 页面与导航对应

一级工作区固定为以下五项，顺序、名称和图标保持一致。序列等受功能开关控制的内容
按原有规则显示。

| 一级工作区 | 用户任务 | 主要子页面 |
|---|---|---|
| 星图 | 找天体、确定指向并执行推镜或 GOTO | 搜索、目标库、今夜推荐、观测准备、指向校准、极轴校准、引导 |
| 拍摄 | 对焦、采集、录像、导星与拍摄准备 | 主相机、导星、序列、对焦、实时拍摄状态 |
| 影像 | 找回、查看和处理已有素材 | 最近、照片、录像、叠加结果、播放器、图像解析、后期叠加、图像编辑 |
| 器材 | 发现、连接和配置设备与光路 | 主相机、导星相机、赤道仪、滤镜轮、调焦器、旋转器、电源盒、平场罩、光路 |
| 工具 | 集中打开常用能力 | 实时叠加、后期叠加、太阳线扫、图像解析、极轴校准、导星、序列 |

约束如下：

- 一级工作区沿用原生布局，竖屏使用底部导航，横屏和平板使用侧边导航。Web 端采用
  同一套响应式规则。
- 子页面共用 `ObservatoryDestination` 与返回栈规则。返回目标由进入来源决定，
  不按平台另写一套导航逻辑。
- 不增加原生侧不存在的一级工作区。远程连接状态、电源和在线客户端等摘要放在
  共享状态区域或所属工作区，不单设“总览”页。
- 同一功能只有一个归属页面。工具页提供快捷入口，复用所属工作区的页面和状态。
- 平台专属设置只承载系统能力，例如系统权限、应用更新、热点配置和扫码入口。
  这类页面放在共享设置壳层内，不进入观测业务页面树。

## 3. 一份业务界面，多种会话

共享 Compose 界面位于跨平台公共源码集，通过会话接口获取状态并发送动作。
页面不直接依赖 Android `ViewModel`、设备驱动或 Host HTTP 协议。

| 会话 | 状态来源 | 动作去向 |
|---|---|---|
| Android 本机会话 | 本机相机、架台、导星、电源和任务模块 | 本机设备编排与 Rust 计算库 |
| Android 远程会话 | Host 状态快照与预览帧 | Host 远程协议 |
| Web 远程会话 | Host 状态快照与浏览器预览帧 | Host 同源远程协议 |

共享层至少包含以下内容：

1. 页面、导航、主题、布局和通用控件。
2. 跨平台的界面状态模型与用户动作定义。
3. 能力查询、权限判断结果、忙碌与阻断原因的显示规则。
4. 输入校验、单位转换显示和错误恢复提示。
5. 面向 Android 与 Web 的同一组文案键。

Host 仍是观测设备、任务和控制权的权威来源。客户端只维护会话、草稿、选择和
显示状态，不复制设备控制闭环、图像计算或任务调度。

## 4. 状态、动作与权限

共享页面按单向数据流组织。界面展示状态，用户操作转换成动作，由会话控制器决定
是否执行，再把结果写回状态。

| 状态类别 | 内容 | 丢失控制权或断线后的处理 |
|---|---|---|
| Host 事实 | 设备连接、曝光参数、架台位置、任务阶段、叠加进度、结果文件 | 保留最近值并标明过期，重新连接后以 Host 读回为准 |
| 会话权限 | 角色、控制席位、心跳剩余、能力列表、功能开关 | 立即按新权限降级，撤销写入动作 |
| 客户端草稿 | 未提交输入、展开面板、当前选择、视图缩放 | 与 Host 身份隔离，不自动提交 |
| 平台能力 | 文件选择、下载、扫码、通知、系统设置 | 仅控制对应平台入口是否可用 |

控制权限和只读能力由共享会话状态驱动：

- 控制席位通过显式申请、心跳续租、释放和接管管理。状态轮询不申请控制权，也不续租。
- 观看端复用同一套页面结构，通过共享能力规则隐藏或禁用写入操作，并显示只读原因。
  某个工作区在只读状态下没有可见内容时，由统一导航规则整体隐藏该工作区。
- 设备能力、任务忙碌、连接状态和授权失效都可能阻断动作。界面显示具体阻断原因
  和可执行的恢复入口，不只提供一个灰色按钮。
- 全局 STOP 在所有观测工作区可达。按住移动类控件在松手、取消、切页或失去权限时
  停止，不依赖页面隐藏后的后台回调。
- 手动方向键不触发全局 STOP 弹窗，状态提示和进度信息不得改变方向键布局或打断
  当前按压所有权。指令成功不额外弹出成功提示，失败和运行状态沿用现有短提示。
- 简单序列的新增或编辑草稿保存在当前会话，离线时保留并提示，不隐式上传或覆盖
  Host；Host 修订或基线草稿变化后旧草稿失效。

Host 必须在服务端执行同样的能力与权限校验。界面隐藏只用于减少干扰，不作为数据
隔离手段。

## 5. 共享视觉与组件

暗色主题、红光夜视、字体、间距、状态色、触控尺寸和圆角全部由共享设计令牌提供。
Android 与 Web 使用同一组组件，不为 Web 单独调色或重新设计控件。

共享组件至少覆盖：

- 顶部设备状态带、全局 STOP、控制席位状态与设置入口。
- 底部导航栏与侧边导航栏。
- 页面标题、分组卡片、列表行、状态标签和空状态。
- 数字与单位输入、步进器、滑块、开关、单选与下拉选择。
- 主要操作、次要操作、危险操作、确认对话框和底部面板。
- 进度、等待、失败、重试和完成反馈。

布局遵循现有原生响应式规则。竖屏使用底部导航，横屏和平板使用侧边导航。Web 的
鼠标、键盘、触控和屏幕阅读器交互沿用相同语义，不复制页面结构。

业务页面不得出现 `isWeb` 分支。平台差异通过以下三种方式进入共享页面：

1. 能力声明决定入口是否显示或可用。
2. 平台服务接口提供文件、位图、下载、扫码和星图渲染实现。
3. 布局槽位承载平台专属附加控件，例如浏览器下载按钮或 Android 文件选择按钮。

## 6. 平台适配边界

| 内容 | 归属 |
|---|---|
| 页面结构、导航、主题、通用控件、文案、状态与动作定义 | 跨平台共享层 |
| 相机、架台、导星、电源和任务编排 | Host 本机模块 |
| 数值计算、图像处理、堆叠、校准、解析与重建 | Rust 计算库，默认在 Host 执行 |
| USB、串口、蓝牙、MediaStore、系统权限、前台服务、通知、应用更新 | Android 平台层 |
| 同源请求、Cookie 会话、浏览器下载与上传、WebAssembly 资源 | Web 平台层 |
| 星图、位图解码和后期编辑渲染 | 共享页面与状态下的可替换平台实现 |

低功耗原生星图和 Stellarium 可以共存，但目标选择、光路、指向状态、控制动作和
返回行为由共享层维护。浏览器星图沿用相同的目标与推镜状态，不另建独立任务模型。

后期修图可由客户端执行，前提是共享页面已声明对应能力和结果状态。未获得该能力的
平台隐藏编辑入口并保留查看或下载操作。

平台槽位与能力必须同时成立。Android 远程提供后期叠加与编辑槽位时，仅在持有控制权
时启用入口，并先取得允许下载的文件副本。浏览器未提供槽位时隐藏或显示不支持。
Host 授权预览用于 JPEG、PNG、FITS、SER、PSER 和 MP4 的显示帧，原片下载保持独立授权。
旧 Host 缺少预览能力时按平台回退到可用操作。对焦读数由 Host 在已下发预览帧上测量。
星图 FOV 由 Rust `optics.computeFov` 计算，Android 本机经 JNI，Android 远程与 Web
经 Host `POST /api/v1/star-map/fov`；Web 不编译 Rust Wasm。Android 本机与远程的
WebView 星图和 Web 的同源 iframe 星图是独立宿主实现，共用目标、视场与导航状态。
旋转器的传感器角映射、误差和校准由 Host Rust `optics.computeSensorAngle` 执行：
Android 本机经 JNI，Android 远程与 Web 经同一 `POST /api/v1/star-map/fov` 的
`operation:"sensorAngle"`；Web 无本地回退，旧 Host 不支持时控件不可用。
拍摄页与星图页的速度选择统一按 `canSetSlewRate` 门控；无能力时不显示可选菜单，
保留当前速度读数、方向点动与松手停止。Host 文件预览帧使用合法帧索引，非法查询由
Host 返回 400；FITS 序列目录隐藏单文件动作，并保留平台允许的复核帧、叠加与批量操作。
手机方向传感器只用于浏览跟随，样本过期、拖动或切换跟随模式即暂停；手机姿态不构成
光路指向，未验证光路不可启用架台跟随。地点与时间面板保持内联，保留读取、应用、取消、
系统返回、Escape 和全部能力门控，关闭后不丢失主语义 Owner。

## 7. 迁移规则

以现有 Android 原生界面为迁移基线。每次迁移一个完整业务流程，同时迁移其页面、
共享状态、动作和测试。

“共享”指直接迁移 Android 原页面、原组件和原交互结构。禁止在共享模块另写一套
视觉相似但布局、层级或操作路径不同的页面。平台代码只提供状态适配、动作适配和
平台插槽；尚未迁移的页面不得视为最终界面，也不得继续向临时替代页面叠加功能。

建议顺序如下：

1. 共享设计令牌、导航模型、页面壳层、顶部状态带和底部或侧边导航。
2. 拍摄工作区，包括主相机、导星、曝光与拍摄动作。
3. 器材工作区，包括设备连接、快捷控制和设备详情。
4. 影像工作区，包括素材分类、查看、下载与结果入口。
5. 工具工作区，包括序列、叠加、极轴校准、图像解析和太阳线扫。
6. 星图工作区，保留原生与 Stellarium 两种渲染实现，共享目标、指向和推镜流程。

迁移期间必须满足：

- 不长期维护两个同类控件或两套命令字符串。
- 新功能只在共享页面中增加，同时声明平台能力和只读行为。
- 每迁完一页，在同一批状态与控制用例下验证 Android 本机、Android 远程和 Web 远程。
- `RemoteWorkspaceApp` 与 Android 远程共用 `RemoteWorkspaceNavigation` 和
  `ObservatoryNavigation` 返回栈。Android 本机与远程复用 `ObservatoryWorkspaceFrame`。
  以[远程客户端架构与三端差异](remote-client/README.md)跟踪进度。

## 8. 实现范围与平台限制

共享页面与组件已覆盖主要观测业务，入口按业务统一：

- 壳层与导航：`ObservatoryWorkspaceFrame`、`ObservatoryWorkspaceRouting`、`ObservatoryNavigation`、`RemoteWorkspaceNavigation`、`ObservatoryToolsScreen`。Android 本机由 `ObservatoryShell`/`CameraScreen` 提供本机会话和兼容入口，Android 远程与 Web 进入同一 `SharedRemoteWorkspace` 和 `RemoteWorkspaceApp`。
- 拍摄：`ObservatoryCapturePage`、`ObservatoryCaptureScreen`、`CapturePagePlatform`、`ControlPanel`、`CapturePreviewLayout`、`RecordBar`、`CameraPreviewTools`、`CaptureMountPad` 和虚拟观测菜单。速度选择通过 `canSetSlewRate` 门控；无能力时保留当前速度读数、方向点动和松手停止；指令成功不额外弹提示。
- 目标库：`ObservatoryTargetLibraryPage` 是共享全屏目标库入口，Android 本机 `TargetLibraryScreen`、Android 远程/Web 工作区和星图内选择复用同一页面；旧 `ObservatoryTargetLibraryDialog` 已移除。
- 导星：`GuideWorkspace` 提供唯一共享页面，本机 `GuideScreen` 与远程 `ObservatoryGuideScreen` 都调用 `GuidePage`，共用 `GuideWorkbench`、`SharedGuideImage`、`SharedGuidePlots`、`GuideStarPanel`、`GuideStarSummary` 和 `SharedGuideSettingsDialog`。
- 序列：`SequenceWorkspace` 提供唯一共享页面，本机与远程分别绑定运行树和 Host 修订，共用 `SimpleEditor`、`SharedSequenceAdvancedEditor`、确认、状态、历史和执行入口。确认绑定会话、控制代次、修订、草稿和运行条件，变化后失效并在发送前复核；远程简单草稿保持 Host 基线、原草稿与用户草稿的顺序，离线时提示保留，恢复后继续核对同一修订与编辑，不隐式上传。共享页显示 Host 顶层 `autofocus` 进度、序列历史和 `altitudeCurve`，旧 Host 缺字段保持空值或不可用；只读高度按钮受 `canControl` 与序列能力门控，高级树读取响应复核会话、控制代次、修订、模式与坐标。
- 器材与设置：`ObservatoryEquipmentScreen`、`ObservatoryEquipmentSettingsPage`、`MountControlScreen`、`SharedMountControlScreen`、`MountManualControlCard`、`CameraEnvironmentCard` 共享；地点与时间使用内联 `MountSiteTimePanel`，保留读取、应用、取消、返回/Escape 与全部能力门控。Host 投影并校验保存字段，Android USB/蓝牙/定位/通知权限留在平台层；旋转器分步保存逐项读回并提示部分结果。加热器/风扇按 `camera.environment` 与真实支持通道显示并限幅，只读或无能力不可写；赤道仪入口进入器材控制，星图快捷面板由显式操作打开。
- 影像与 FITS：`ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen`、`ObservatoryMediaDetailModels`、`ObservatoryMediaPlayer`、`MediaParityPolicy` 共享；旧 `MediaFileBrowser` 与 `MediaBatchActions` 已移除。Android 远程在控制权与 `files.import` 成立时经系统文件选择器流式导入 Host，支持取消和离页清理。非目录 JPG/JPEG/PNG/FIT/FITS 可编辑，Android 本机 `onLocalEdit` 槽位可打开可编辑 JPG，FTS 仅经 Host 预览；普通文件保留预览、下载、解析和平台编辑入口，Android 本机保留单文件分享。FITS 序列目录以 `scope=fits-sequence` 虚拟条目展示，单文件分享、重命名、编辑、下载和解析隐藏；Android 本机用 `AndroidMediaWorkspace`、`LocalMediaDetailAdapter`、`MediaBatchViewModel` 提供复核帧、FITS 叠加和批量分享/导出/移入回收站。远程使用授权预览帧和一次性票据，远程协议不提供本机批量归档槽位；Web 无编辑/后期叠加槽位。
- 叠加、解析、极轴与太阳：`SharedStackWorkflowScreen`、`SharedPlateSolvePage`、`SharedPolarWorkflowPage`、`ObservatorySolarScanScreen`/`ObservatorySolarWorkflow` 等共享页面由三端适配器绑定；Host 负责叠加、解析、极轴、太阳重建和文件，浏览器不执行本地 Rust。
- 星图、推镜与观测地点：`ObservatoryStarMapScreen`、`StarMapPage`、`StarMapHud`、`StarMapFovSheet`、`StarMapPageSensorAngle`、`StarMapPlatform`、`StarMapPreferenceStore`、`ObservatoryMainCameraPushToScreen`、`ObservatoryUnsupportedPushToScreen`、`ObserverSiteDialog`、`StarMapPlatformSiteStore` 共享交互和表单。Android 远程通过 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 接入方向传感器；手机姿态只驱动浏览跟随，样本过期、拖动或切换模式即暂停，未验证光路不可启用架台跟随。FOV 由 `optics.computeFov` 计算，Android 本机走 JNI，Android 远程与 Web 走 Host `POST /api/v1/star-map/fov`。主相机远程推镜请求 Host 当前帧解析，辅助推镜明确显示不支持；Android 本机提供手机定位，远程/Web 使用客户端手动观测地点。Web 星图偏好由 `StarMapPreferenceStore` 以白名单键值保存到 `localStorage` 并在不可用时降级，与 Host 观测地点分离。星图速度选择与拍摄页共用 `canSetSlewRate` 门控。
- 旋转器角度校准：`SensorAngleRuntime.kt`、`SensorAngleUiHost.kt` 与 `StarMapPageSensorAngle` 共用输入、求值和显示；Android 本机经 JNI 调用 Rust `optics.computeSensorAngle`，Android 远程与 Web 经 Host `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"` 调用 Host Rust。Web 无本地回退，旧 Host 不支持时控件不可用；远端会话、Host 连接或控制权变化清空旧结果。
- 公开 Live：`RemoteLivePage`、`RemoteLiveController`、`RemoteLiveApi` 与 `RemoteLiveModels` 承载独立 `/live` 只读页面，支持公开来源切换、全屏、红光模式和 Host 允许时的保存预览，不显示控制入口。Host 设置页复用 `RemoteLiveBroadcastSettingsPanel` 管理配置、开始、暂停/继续、停止、换码和二维码，确认后收回远程控制权。Live 使用独立 `indigo_live` 会话、白名单状态和公开来源校验，20 活跃观众上限与 30 分钟保留由 Host 管理。

权限与平台边界：Host 独占设备驱动、控制席位、任务调度与恢复、科学计算、授权预览帧、文件存储和精确观测地点管理；观看端只接收公开状态及允许画面，共享页面按 `canControl` 和平台能力隐藏或禁用写入动作，Host 再校验。Android 本机、Android 远程和 Web 的差异限定在会话适配、WebView/iframe 宿主、预览/图表渲染、方向传感器、文件/MediaStore/批量归档、编辑槽位、通知和系统权限。旧版远程工作台与 `ObservatoryShell` 兼容路径保留。

**平台限制与验证：** Web 客户端不编译 Rust Wasm，没有本地对焦、FOV、旋转器角度、解析、导星、叠加、太阳算法和编辑/后期叠加槽位，也没有 Android 文件选择器、通知、方向传感器和本地缓存；远程辅助相机推镜明确显示不支持。Host 文件预览帧要求合法帧索引，非法查询返回 400；FITS 序列目录不作为单文件处理，远程协议不提供本机批量归档。旧 Host 缺少能力时按能力提示不可用、空值或受限降级，客户端低于 `minimumClientVersion` 时提示受限。共享客户端只在可见且前台预览建立 5 秒帧需求窗口并通过 2 秒条件请求续期，切页、后台、断线或撤权清除旧预览；命令重试复用稳定 `commandId` 并在撤权后停止。最终代码与复审：`HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`，reviewId `cr-20261221-150216-b1214b` turn 3 状态 `completed`、`findings=[]`。最终验收：`BUILD SUCCESSFUL in 9m 31s`，`remote-shared` 与 `app` JVM 测试通过；生产 Wasm 构建为 `49f8c4114284a83ae13a.wasm`（12,298,361 字节，SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`）；最终签名 Release 包 60,589,928 字节、SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`；严格 CSP Chromium 15/15（`out/parity/mergeHorizon2-strict-csp.log`，含 `live_public` 隐藏超过 15 秒后恢复）；Playwright WebKit 26.0 smoke 2/2（`out/parity/mergeHorizon-webkit-smoke.log`）；S22 正式包安装与浏览器远控验收 PASS（`out/parity/s22-final-browser.log`、`out/parity/s22-final-scan.log`）；Android 模拟器最终通过（Extra 76/76、Star 15/15、Rest 117/117、Push 31/31，执行 239 次、唯一 238 项全部通过，0 失败、0 跳过、0 负状态码；`out/parity/mergeFinalHorizon-emulator-final-summary.txt`）；Node `remote-legacy-frame-demand` PASS。见[验证顺序](remote-client/05-validation.md)。Windows Playwright WebKit 26.0 只提供近似 WebKit 证据，真实 iPhone、iPad Safari 18.2+ 仍需现场验收。

## 9. 文案与信息密度

- 标签和提示使用短句，先说明当前状态或用户要执行的动作。
- 操作按钮使用具体动词，例如“保存”“同步”“开始拍摄”“释放控制权”。
- 单位、范围和格式直接写在字段或数值旁，避免重复解释。
- 不在业务页面放实现方式、协议、架构、租约或设计方案说明。
- 不使用括号技术注释和大段小字说明。必要技术信息放在详情层、诊断页或项目文档。
- 失败状态给出简短原因和一个恢复动作，详细日志按需展开。
- 空状态说明这里会出现什么，并提供进入相关任务的入口。

## 10. 验收清单

一份业务界面迁移或新增功能完成时，至少满足以下条件：

- [ ] 一级工作区、页面归属、名称、图标和返回关系与原生设计一致。
- [ ] 页面、控件、文案和视觉样式来自跨平台共享源码。
- [ ] Android 本机、Android 远程和 Web 远程使用同一导航树和状态模型。
- [ ] 页面没有重复实现平台分支，平台能力通过能力声明和服务接口接入。
- [ ] 控制端与观看端的权限变化、断线和接管行为一致，观看端拿不到受限数据。
- [ ] 全局 STOP、按住移动停止和控制权释放路径可用。
- [ ] 竖屏、横屏、平板、200% 字体、红光夜视和键盘操作可用。
- [ ] Android 与 Web 的同类页面完成对应流程截图或自动化验证。
- [ ] 没有新增独立远程面板、远程专属仪表盘或重复的业务逻辑。
- [ ] 界面没有大段实现说明和无必要的括号技术注释。
