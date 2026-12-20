# 靛空台远程客户端架构研究

2026-12-18 设计与研究基线，2026-12-19 完成双端架构重构及控制权只读隔离加固。共享 Compose 工作区、第三批设备/任务控制、显式申请/心跳/释放/接管、授权代次、观看端字段裁剪和一次性下载授权已落地；剩余旧版专用参数迁移与真实设备验收仍在[验证顺序](05-validation.md)和 [TODO](../../TODO.md) 追踪。已发布行为见[远程观测说明](../REMOTE_OBSERVATORY.md)。

业务界面的共享范围、页面对应关系和迁移约束见[业务界面设计原则](../BUSINESS_UI_DESIGN_PRINCIPLES.md)。共享页面以 Android 原生界面为迁移基线，星图已使用 Stellarium 与共享 HUD，拍摄已复用原生预览布局和记录栏。

**每台 Host 同时最多有一个完整远程控制端。其他远程客户端只能查看。** Android App、iPhone Safari、平板和电脑竞争同一个控制席位。允许无人控制时继续执行已获授权的自动任务。Host 本地保留设备安全处置能力。

## 已确定的方向

| 目标 | 对工程的约束 |
|---|---|
| 一份业务界面 | Android 和浏览器从同一组 Compose 源码编译，共用状态模型、交互和远程协议。Android 本机也逐项复用这些界面 |
| 浏览器作为长期远程入口 | Compose Multiplatform Web 产物随 APK 分发，Host 局域网提供资源，无需独立网站。iPhone 只作为客户端 |
| 单控制端，多观看端 | 控制席位与客户端平台无关。所有其他会话使用 Host 限定的只读数据，各自缩放、切页，互不影响 |
| 观测计算归 Host | 包括对极轴、解析、设备控制闭环和采集文件。客户端断线不应导致计算迁移或重复启动 |
| 后期修图优先 Client | 处理已完成的影像副本，按客户端资源决定可用范围。首版远控没有自研 Rust Wasm 依赖。Kotlin/Wasm 与图形运行时仍属于 Web 构建 |

## 双端架构基线（2026-12-19，以下构建和测试数字为历史记录）

| 组成部分 | 实现位置 | 说明 |
|---|---|---|
| 共享 KMP 模块 | `remote-shared/` | `androidTarget()` + `wasmJs`，共享 Compose UI、数据模型、协议解析、命令编码、Ktor 传输、轮询与手动移动租约 |
| 共享状态与控制器 | `RemoteWorkspaceController.kt`、`RemoteApi.kt`、`RemoteProtocol.kt`、`RemoteCommands.kt` | 真实连接 Host `/api/v1/state`、`/api/v1/frame/{kind}.jpg`、`/api/v1/command` 与 `/api/v1/files`；断线重连和 401 失效提示 |
| 共享 Compose 界面 | `RemoteWorkspaceApp.kt`、`ui/screens/Observatory*Screen.kt`、`ui/components/*` | 星图、拍摄、影像、器材、工具五个工作区；Android 本机、Android 远程和浏览器共用页面、导航、状态模型与文案 |
| 浏览器分发 | `remote-shared/build/dist/wasmJs/productionExecutable/` → APK `assets/remote/compiled/` | 通过 `prepareRemoteWebAssets` 自动嵌入 APK；`index.html` 离线加载中文子集字体，不依赖公网 |
| Host 静态资源 | `RemoteWebAssets.kt`、`RemoteHttpServer.kt` | Host `/` 优先提供 Compose Web 客户端；按白名单提供 JS/Wasm/字体、MIME、缓存与含 `'wasm-unsafe-eval'` 的 CSP；旧页面仅作缺失时回退 |
| Android 远程端 | `MainActivity.kt`、`CameraViewModel.kt`、`RemoteObservatorySettings.kt` | “设置 → 远程观测”扫描或输入链接后进入共享远程工作区，返回键/返回按钮退出；保留“旧版原生远程工作台”兼容入口 |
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
- 未覆盖的真实环境验证包括 iOS Safari 18.2+ 真机、S22 覆盖安装后的完整 UI 流程、App 在长时热点/息屏下的完整远控，以及旧版本原生远程界面全部专属流程在共享工作区中的逐项等价迁移。

### 当前实现与后续研究项的边界

本轮落实了共享模块、双端同一套 Compose 远程界面、Host 内嵌分发、显式控制协议和观看端数据隔离。当前边界如下：

- 控制权已改为显式申请、心跳续租、释放和接管协议。每个控制实例持有独立的内存凭据；申请、释放、撤销、接管或租约到期都会推进授权代次。状态轮询不会申请、续租或抢占席位。Host 服务停止或本机调用 `revokeRemoteControl()` 可立即回收控制权；本机普通写入前的自动接管 UI 仍需后续接入。
- 观看端（观看令牌、或尚未取得租约的控制资格会话）只接收公开主机摘要、相机摘要、赤道仪指向、主画面与实时叠加。设备序列号、精确台址、热点 SSID 与内网地址、设备列表、序列目标与模板、导星细节与导星画面、解算与太阳线扫诊断、文件标识和任务文件均不返回；状态轮询与工作区 UI 同步按公开范围展示。
- 文件列表、导入、重命名、删除等写入操作和文件下载均要求当前活动控制端。浏览器锚点下载通过一次性下载票据完成，票据绑定会话、文件、授权代次，有效期 60 秒且只能使用一次；长期控制凭据不进入 URL 或持久存储。
- 共享工作区已覆盖设备发现与连接、主相机切换、导星相机与配件连接、自动曝光/AWB/CFA、录像格式、模拟相机、导星算法与校准参数、赤道仪坐标/台址/时间读取与同步、精度 GOTO/SYNC、序列模板载入、滤镜轮/平场罩/旋转器/电源盒、太阳线扫与手动试验租约、Host 侧解析/极轴任务、文件浏览/下载/重命名/回收站恢复与永久删除等。
- 星图在 Android 本机使用 WebView，浏览器使用同源 Stellarium iframe。星图目标、HUD、确认框与导航继续共享。顶部赤道仪入口进入器材下的详情页，返回原工作区。
- 远控根页面只观察去除时钟、续租到期时间、帧号和预览后的业务状态。连接消息、反馈层和各预览区域独立订阅。轮询仍为 500 ms，保留重连时间和控制代次。控制权丢失时清空私有状态，不能用上一代的请求结果重建页面。
- 赤道仪详情来自 Android 的 `MountControlScreen`，连接、手动控制盘、十档摆速、跟踪、回零、零位、台址和时间共用原生页面组件。手动运动使用短租约，松手、移出、取消和失焦主动停止，Host 独立检查超时。断网验收以 Host 实际停机为准。
- 拍摄面板按设备能力显示参数分区，保留 ROI 草稿、行星跟踪和预览工具。导星工作台复用原生工具栏、旋转视口、点星与图表。旧 Host 未报告原始帧尺寸时仅允许自动选星，避免按缩放 JPEG 的像素发送坐标。
- 高级序列复用 Android 的指令库、树和拖放编辑。进入编辑器时读取计划，提交时校验 Host 修订号。应用草稿不会启动设备。导星支持星点剖面、校准结果和两轴滤波设置。实时叠加接入校准库、背景取样、保护区域、处理参数和导出。
- 板解和极轴计算都在 Host。解算成功后可看星图上的曝光框。手动三点不会驱动架台。自动三点需确认赤经轴转动，之后只复测误差，由观测者调整螺栓。太阳线扫支持硬件、手动试验、重建参数、历史和演示。
- 浏览器通过文件选择器将媒体流式上传到 Host，可取消或重试。预览和下载分开申请票据。HTTP 层在提前拒绝请求时消费有限的剩余请求体，不能安全复用时关闭连接，避免新请求读到残留的数据。
- 分发包、浏览器和实机的验收范围不同。请查阅 [任务清单](../../TODO.md) 和 [本轮验证与复测方法](05-validation.md)。旧 Host 未声明新能力时只使用它支持的入口。
- 观测控制与计算仍归 Host：相机采集、序列调度、导星、叠加、对极轴、解析、太阳线扫与重建均在 Host 执行，Client 断线不会触发计算迁移或重复启动。首版浏览器只解码 Host 输出的 JPEG 预览并渲染 Compose UI，没有把自研 Rust 计算核心编译进 Web；后期修图属于可选的客户端低带宽高算力任务，继续独立评估，不阻塞远程链路。

### 本轮验证范围

浏览器回归使用本机构建的 Compose Wasm、Chromium 与回环模拟 Host。板解后的星图加载实际 Stellarium 资源。本轮 2,171 项 JVM 测试和 132 项 API 34 模拟器用例经分组复测通过。具体数量、失败复测、未覆盖项目和本地包信息见 [P1 验证记录](05-validation.md)。现场仍需复验真实器材的动作与图像、弱网断开时的停机、Safari 触摸和整夜功耗。

### 跨端验收对照

下表以原生页面为基准，列出可以在浏览器中实际操作的路径。文件名指向 `remote-shared/src/commonMain` 下的共享实现。远控仅在 Host 报告相应能力且当前实例持有控制权时提供写操作。

| 任务 | 共用的原生组件 | 浏览器操作与限制 |
| --- | --- | --- |
| 赤道仪 | `SharedMountControlScreen.kt`、`MountManualControlCard.kt` | 顶栏进入详情。连接及授权在 Host 完成，读写模式与可用方向服从 Host。 |
| 拍摄 | `ControlPanel.kt`、`CameraPreviewTools.kt`、`PlanetTrackingControls.kt` | 预览中打开参数，切分区、编辑 ROI、检查行星跟踪窗口。回读不得覆盖正在编辑的值。 |
| 导星 | `GuideWorkbench.kt`、`SharedGuideCanvas.kt`、`SharedGuideSettingsDialog.kt` | 旋转预览、选星、启停、校准、剖面、曲线和散点。按轴编辑滤波参数，采样和统计留在 Host。 |
| 序列 | `SimpleSequenceEditor.kt`、`SharedSequenceAdvancedEditor.kt`、`SequenceTree.kt` | 编辑简单计划或高级树、拖放、插入片段、保存模板。Host 版本变更时重新核对，再单独确认运行。 |
| 实时叠加 | `LiveStackControls.kt`、`SharedStackRoiPanel.kt`、`SharedCalibrationPanel.kt`、`SharedBackgroundEditor.kt` | 可选合并档、比例与裁剪中心，Host 复核可用范围。选择校准主帧或用 Host 上的 SER、PSER 制作，设置背景与保护区域，导出 FITS 和 PNG。过期任务与离线处理占用会阻止写入。 |
| 图像解析 | `HostSolveControls.kt`、`SolveOpticsFields.kt`、`SolvedFrameAction` | 当前帧或 Host 文件解析成功后，在星图查看有位置角的 J2000 曝光框。返回保留文件和参数。曝光框不能充当实时指向，也不会同步架台。 |
| 极轴 | `SharedPolarWorkflow.kt`、`PolarRefreshSelector` | 手动模式按顺序采三点，或确认后自动移动两次。复测引用本次基准，单次或连续更新。容差设为零时需手动停止。图像区是实时预览。 |
| 太阳 | `SharedSolarHardwareTab.kt`、`SolarSlitControls.kt`、`SharedSolarReconstruction.kt`、`SharedSolarHistory.kt` | 设备准备、试扫、点动、往复确认、选择 SER、调整重建、按需查看任务与产品。演示不控制设备。 |
| 影像 | `ObservatoryMediaScreen.kt`、`ObservatoryMediaDetailScreen.kt` | 文件选择器由平台提供。上传取消或撤权后检查 Host 没有发布半个原片；预览和另存各取新票据。 |

## 阅读顺序

1. [控制权、只读隔离与交接](01-authority.md) 解释为何现有独占租约还不足以覆盖目标，给出权限表、断线行为和验证场景。
2. [模块依赖与共享边界](02-modules.md) 记录 Kotlin 统计、间接依赖、页面分组和三个实际调用路径。
3. [协议迁移与离线部署](03-protocol-web.md) 记录协议兼容、构建工具链、Safari、缓存与安全策略。
4. [Host 计算与 Client 修图](04-computation.md) 追踪对极轴的临时 FITS 路径，评估 Rust、原片、配方及导出。
5. [验证顺序与退出条件](05-validation.md) 把后续研究拆成可独立确认的工作，明确何时可以切换默认入口。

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
- 保留现有 Android 客户端和旧网页作为迁移期间的验证基线。浏览器控制端达到功能与安全要求后再切换扫码入口。架构目标不要求复制一份 HTML 业务界面。

本轮改造修改了 Android 远控入口、Host 静态资源、会话与控制权协议、只读数据投影和共享 KMP 模块。旧版原生工作台和旧 HTML 页作为兼容基线保留；[原路线图](../REMOTE_OBSERVATORY_ROADMAP.md) 中多控制端接入的描述统一按单一活动控制席位理解；[任务清单](../../TODO.md) 已记录已实现和待验收边界。安全目标与[交互规范](../INTERACTION_GUIDELINES.md)、[设备交互约定](../DESIGN_NOTES.md) 一起验收。
