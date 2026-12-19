# 验证顺序与退出条件

[研究索引](README.md) · 以下第一阶段记录已有实现验证，其余项为后续验收边界。

## 2026-12-20 远程交互修复待验证项

本轮已提交远程交互修复，验证未完成。以下状态以提交时工作区为准。

- [x] 主代码与 Android 仪器测试源码编译通过：`remote-shared:compileDebugKotlinAndroid`、`remote-shared:compileKotlinWasmJs`、`app:compileDebugKotlin`、`app:compileDebugAndroidTestKotlin`。随后调整的单元测试断言尚未完成整套编译与运行。
- [~] 已提交的修复：下载票据接口消费请求体，修复打开 Host 图片的 HTTP 400；取消命令成功提示并把错误提示移到顶部覆盖层；点击顶部赤道仪入口改为进入器材页；预览位图从业务状态拆分；`CameraPreviewTools` 与 `Lp750Credit` 迁入共享层；修复部分大字体标签与读数截断，Compose BOM 升至 2025.11.00。
- [ ] 赤道仪详情页尚未按 Android 原生 `MountControlScreen` 完整迁移到共享层，当前仍为 `ObservatoryMountStatusCard`，控件与页面结构尚未与 App 对齐。
- [ ] 网页操作不跟手尚未完成根因修复。`RemoteWorkspaceContent` 仍整体收集 `RemoteUiState` 并在状态变化时重建 `ObservatorySessionUi`，`runConnection` 每 500 ms 仍更新 `lastUpdatedAtMs` 并触发状态发射。
- [ ] 长按点动只能移动一小段的行为尚未在 S22 浏览器复测；移除成功提示条与内联反馈条是否彻底解决按钮位移仍待确认。
- [ ] HTTP 400 修复尚未在 S22 新包上复验图片预览与下载，也缺少 `RemoteHttpServerTest` 回归用例。
- [ ] 本轮未重新构建 APK，未覆盖安装 S22，未重跑 `remote-shared:testDebugUnitTest`、全量 `app:testDebugUnitTest`、API 34 仪器测试与 Wasm 生产分发，未运行 `codexreview-loop`。
- [ ] 上一轮遗留的 `CapturePortraitInstrumentedTest` 双倍字体用例与行星跟踪用例失败尚未定位，Compose BOM 升级后的仪器测试结果未验证。

## 2026-12-19 已执行验证

- [x] `remote-shared:testDebugUnitTest`：Host 状态解析、文件分页、命令响应、命令编码常量与 fixture 等 7 项通过。
- [x] `app:testDebugUnitTest`：Android 全量单元测试 2099 项通过，0 失败；包含共享客户端 JVM 端到端测试、共享 UI 架构与接线测试、目标库搜索、显式申请/释放/接管、观看端字段裁剪与一次性下载票据测试。
- [x] `remote-shared:compileKotlinWasmJs` / `compileDebugKotlinAndroid` / `compileDebugAndroidTestKotlin`：共享 Compose UI 双目标与 Android 仪器测试源码编译通过。
- [x] `remote-shared:wasmJsBrowserDistribution`：生产 Web 分发包构建通过；应用 Wasm `c39ded460b7c68ac947d.wasm` 约 6.35 MiB，Skiko Wasm `bccfa839aa4b38489c76.wasm` 约 8.02 MiB，JS 约 583 KiB，另含离线中文字体与许可证。
- [x] 共享业务界面迁移：星图远程页在 Stellarium 同源 iframe 上复用 Android 原 HUD、交互状态、挂台运动提示、GOTO/SYNC 确认框与目标库；拍摄远程页复用 Android 原生 `CapturePreviewLayout`、`PortraitCaptureControls`、`RecordBar`、曝光/增益控件与拍摄设置；Android 原生页面与远程页面使用同一套组件和文案。
- [x] 模拟 Host + 无头 Chromium（与 Host 相同的严格 CSP）：Stellarium iframe 加载、缩放、目标居中与确认 GOTO 通过；拍摄页横向停靠设置面板、纵向快捷参数、帧类型/目标/拍照/录像/限制与记录按钮通过；全屏查看、媒体解析路由、器材详情、工具子页面返回与只读观看端通过。
- [x] `RemoteHttpServerTest`：验证显式 `claim/heartbeat/release/takeover`、401/403/409、同 Cookie 多标签实例隔离、旧代次与旧凭据拒绝、同 `commandId` 不同请求拒绝、观看端字段裁剪（序列号、精确台址、热点/内网地址、设备列表、模板、导星细节、解算/太阳诊断、文件标识均不出现）、`main/stack` 与 `guide` 通道判权、文件接口要求活动控制端、一次性下载票据单次使用及过期。
- [x] Android API 34 x86_64 仪器测试 `AndroidSharedRemoteInstrumentedTest` 与 `CameraParameterReadbackTest`：在真实 Android 运行时验证 APK 内嵌资产扫描、Host 静态服务、Cookie 握手、显式申请控制、状态轮询、BitmapFactory 解码 JPEG 预览、`gain.set` 命令回传与共享 Web 资源引用最新 Wasm。共享目标库修复分类独立搜索和 M42 编号归一化后，`CaptureMountWorkspaceInstrumentedTest` 的目标库与 Orion 导向用例通过。
- [ ] Android 模拟器 `CapturePortraitInstrumentedTest` 双倍字体标签/读数布局用例与行星跟踪用例仍有失败，留待后续排查。
- [x] 共享客户端 JVM 测试验证被动连接、显式申请/释放/接管、第二控制会话只读、命令拒绝、状态轮询不等于自动占用，以及太阳手动移动 `solar.manual.hold` 续租与 `solar.manual.release` 释放。
- [x] 真实 S22 覆盖安装 `v1.2.0 build 80`：本机 Chromium 通过 Host 局域网地址连接、申请与释放控制权，验证星图（Stellarium）、拍摄、影像、器材与工具五个工作区加载正常。
- [x] 发布 `v1.2.0` 预发布：`Build.ps1 -Release -NonCommercial` 产出 57,845,080 字节 APK（SHA-256 `4f977bb5c3dfd6c0c7a3bdb9da3adef2ac24baba747092d840033f1c5ecc93ed`），已上传版本化 APK、最新 APK、校验和、构建信息和 `update.json`。
- [ ] iOS / Safari 18.2+ 真机验证（WasmGC、Skiko 渲染、触摸、软键盘、PWA 主屏幕）。
- [x] 观看端字段级裁剪、显式控制申请/释放/接管 API、授权代次、同 Cookie 多标签实例隔离与一次性下载票据（由协议、HTTP、JVM 客户端与 Chromium 端到端测试覆盖）。
- [ ] 旧版原生工作台中剩余专用参数、媒体流式导入上传与客户端修图流程逐项迁入或独立验收。
- [ ] 真实相机、赤道仪、USB Hub、6～8 小时息屏与页面长时挂起/恢复验收。

## 第一阶段，先固定远程行为

| 顺序 | 最小交付 | 进入下一阶段的判断 |
|---|---|---|
| 1 | 明确控制申请、交接、过期、公开数据和本机接管 | 所有端使用同一权限表。明确无控制者时的任务策略 |
| 2 | 用脱敏样本固定当前协议与设备结果，整理授权变化 | 新旧客户端均有明确的连接、拒绝或只读行为。旧端不会隐式占用 |
| 3 | 确认对极轴的任务边界、解算器和样本生命周期 | 常规路径只需要远程任务及结果。浏览器不依赖临时 FITS、星表和本地求解 |
| 4 | 审查工具链、非商用资源及离线部署 | 能列出 Android 回归范围、Web 资产清单、安全策略与回退路径 |

本轮研究建议先确认前两项。观看数据默认只给公开画面和精简状态。进一步开放导星图、公开目标或文件，应逐字段说明受众、是否暴露台址和授权变化时的清理行为。

## 第二阶段，最小运行验证

未来获准编码后，选择会话状态、受控预览和一个增益输入框。它们同时覆盖资源、手势、平台网络、能力、权限与设备回读。优先使用测试替身，不对真实设备直接发出写入和运动命令。

- [ ] Android 本机、Android 远程、Safari 远程使用同一参数控件和输入规则。原生本地模式无功能回退。
- [ ] 无公网、无缓存条件下，从 Host 扫码，完整加载本地脚本、Wasm、离线字体。首屏可读，支持中文与天文单位。
- [ ] 首次打开不需要自研 Rust Wasm。断开外网后仍能查看主机画面。协议不匹配时给出更新或重新连接提示。
- [ ] 成功获得控制后改一次增益，Host 收到一次有效写入，所有有权查看该参数的界面收到设备读回值。
- [ ] 一个观看端持续观看，另一个尝试发命令和读取文件，Host 拒绝越权请求。观察者本地缩放不会改变别人画面。
- [ ] Android 普通构建和 NonCommercial 构建分别检查星图资源、生成目录、APK 内容、签名流程和版本号。按现有[发布规范](../RELEASE_PROCESS.md)验收，首轮无需发布。

## 控制权与故障测试矩阵

| 场景 | 预期结果 | 重点证据 |
|---|---|---|
| 两台控制资格端同时申请 | 恰好一台获得控制，另一台只有公开数据 | Host 授权代次和拒绝原因 |
| 同浏览器两标签、控制码与观看码交替扫描 | 不会得到第二个控制实例。身份变化使旧页停止写入和私有读取 | 操作来源、旧页状态和会话切换 |
| 当前端释放或 Host 撤销，旧端仍轮询并下载帧 | 旧端不会自动夺回控制。未获权端不能打开文件或已知私有帧地址 | 分通道和文件入口的判权结果 |
| 接管时旧命令尚在队列，或旧参数框发生失焦 | 旧操作未提交到设备。已经实际执行的任务按安全策略处置 | 设备调用记录与授权代次的顺序 |
| 命令响应丢失、同 ID 重复提交或同 ID 不同请求 | 同授权有效窗口内相同操作仅执行一次。内容冲突拒绝，未知结果先查询 | 执行次数、返回值和任务状态 |
| 断线超过租约、Host 重启或同地址换机 | 首先清空旧权限、私有快照及旧帧。重新授权后回读实际状态 | 最后有效心跳和首次新快照 |
| 方向键按下后切后台、锁屏或 Wi-Fi 断开 | 续租中断，Host 独立结束手动运动。重连不恢复运动 | 最后续租、Host 释放和物理停机时间 |
| 序列已上传未启动时接管 | 旧端的第二步启动被拒，新端能区分草稿与运行中任务 | 一次配置，零次隐式启动 |
| 序列和导星运行时切换控制者 | Host 按既定策略继续，无重复曝光、重复启动或旧参数覆盖 | 任务标识、实际帧号、落盘结果 |
| 极轴采样时换机、解析失败或取消 | 样本归 Host，失败可诊断，恢复不重复旋转。无需常规下载 FITS | 样本记录、解算结果、相机与架台占用 |
| A 等待样本 7，接管后 B 完成样本 8，A 才收到最新状态 | A 不得用样本 8 替代样本 7，也不能继续下载 B 的临时文件 | 请求、任务和样本标识，交接前后的访问结果 |
| 只读页面直接访问 API、利用旧 ETag 或文件 ID | 公开白名单以外的信息不出现在响应、错误、缓存和日志中 | 检查原始响应体及响应头 |
| 原片已下载后释放控制再编辑 | 编辑副本可以继续。不能继续读取私有原片或回写 Host | 传输记录、原片校验和编辑成品 |

## 后续迁移批次

1. 会话、只读展示、相机参数、预览。解决共享状态、软键盘、画面释放和错误提示。
2. 设备列表、导星、对焦、序列和叠加。按设备能力完成控制闭环，保留任务互斥与可见的停止入口。
3. 星图、对极轴、解析、精度 GOTO。验证坐标单位、光学来源、赤道与经纬模式、跟随及安全交接。Host 任务化可独立提前进行。
4. 作品浏览和下载。单独评估浏览器保存大文件、断点需求与磁盘不足。
5. 可选本地修图。先对齐一条 16 位处理链再评估 Rust Wasm。该任务不阻塞前四批。

每批都应由现有 Android 操作和结果作为回归基线。达到功能、权限、安全和离线要求后再切换默认入口。任一批出现旧控制者还能写入、隐私泄露、手动运动不能可靠停止、重复执行或原片损坏时，保留已验证路径并关闭受影响能力。回退版本仍需遵守单控制席位。

## 可复用的现有测试

| 目录 | 优先阅读 | 需要新增的覆盖 |
|---|---|---|
| [remote](../../app/src/test/java/com/indigo/mobileobservatory/remote/) | RemoteProtocolTest、RemoteHttpServerTest、RemoteClientProtocolTest、RemoteFileRepositoryTest | 主动交接、旧代次、观看裁剪、静态资源与新旧版本混用 |
| [ui/viewmodel](../../app/src/test/java/com/indigo/mobileobservatory/ui/viewmodel/) | RemoteSessionMirrorTest、RemoteSequenceSessionTest | 失焦提交、重连后草稿和实际任务分离 |
| [polar](../../app/src/test/java/com/indigo/mobileobservatory/polar/) | PolarSampleSessionTest、PolarCaptureAndMotionTest、PolarSoftwareWorkflowTest | 采样时客户端退出、Host 连续运行、接管与误差一致性 |
| [media](../../app/src/test/java/com/indigo/mobileobservatory/media/) | MediaImage16PipelineTest、MediaImageEditingTest | 固定配方、原片改变、颜色与位深、分带峰值和平台等价性 |

## 性能记录方法

分别测量 Android 本机、一个远程控制端、一个控制端加 1 个及 3 个观看端的结果。观看人数属于实验变量，尚未承诺并发上限。使用相同图像源和活动任务，区分已有局域网和 Host 热点。记录手机型号、系统、浏览器、网络、构建与资源版本。

- 冷启动和热启动分别记录传输字节、首个有效画面时间、首次可操作时间。
- 控制命令分别记录点击到接受、接受到设备读回的中位数和第 95 百分位。单独记录 STOP 最坏情况及实际停机。
- 主机记录供电、温度、内存、编码次数、帧率、导星周期偏差、丢帧和写盘吞吐。浏览器记录重载、失焦恢复和大图峰值。
- 先降观看刷新率，确保控制与采集优先。延续项目已有 6～8 小时息屏目标，短时可达性测试不能替代整晚验收。

记录使用脱敏标识，不保存实际控制链接、Cookie、控制凭据、文件绝对路径或精确台址。
