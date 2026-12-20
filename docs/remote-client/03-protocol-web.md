# 共享远程协议与离线 Web 部署

[研究索引](README.md) · 以现有 Host 为服务边界。保留 Android 原生客户端，浏览器通过同一 Host 获取静态资源和远程数据。

## PR #50 合并后的文件传输

2026-12-20 以 `9e0c2cb` 为基线。共享远程工作区支持流式导入；浏览器预览和原片下载使用不同路径，原片下载继续申请一次性票据。Host 对提前拒绝的 POST 请求限制剩余请求体的读取量，无法安全复用时关闭连接，防止残留数据影响下一次请求。

### 本轮授权接口、能力与实测状态（2026-12-20）

| 接口或能力 | 运行位置与权限 | 本轮行为 |
|---|---|---|
| `GET /api/v1/files/{id}/preview?frame=N` | Host；仅活动控制端 | 返回显示尺寸 JPEG 帧和 `X-Indigo-Frame-Count`。覆盖 JPEG、PNG、FITS、SER、PSER、MP4（实现同时支持 WebP）。一次只运行一个预览渲染，返回 404/409/403；渲染前后复验控制权。原片字节不通过此接口返回 |
| `POST /api/v1/files/{id}/ticket` 与 `GET /api/v1/files/{id}` | Host；仅活动控制端或一次性票据 | 保持原片下载独立。票据绑定会话、文件、授权代次，60 秒有效且只能使用一次；浏览器长期控制凭据不进入 URL |
| 能力 `files.preview` | Host 状态声明 | 客户端在有该能力且为活动控制端时调用帧预览接口。旧 Host 未声明时，静态图片（JPG/JPEG/PNG/WebP，大小受限）回退旧一次性票据字节预览，其余类型提示下载 |
| `GET /api/v1/focus/preview?sequence=&target=&x=&y=&w=&h=` | Host；仅活动控制端 | 对指定序号主画面 JPEG 的 ROI 解码，调用 Rust `planetary_stack` 的 `FocusMeter` 路径测量，返回 `detail`、`brightness`、可选 `issue` JSON。序号不匹配返回 404，忙碌或授权变化返回 409；只返回读数，不要求下载 FITS/原片 |
| 能力 `camera.preview.focus` | Host 状态声明 | 激活共享预览对焦辅助和边框叠加；旧 Host 未声明时客户端显示不可用或不显示测量。 |
| `POST /api/v1/star-map/fov` | Host；仅活动控制端 | 要求同源 `Content-Type: application/json`，请求正文上限 8,192 字符；解析 `mode=EYEPIECE|SENSOR` 后调用 Rust `observatory_domain` 的 `optics.computeFov`，返回 `{ok,value}`。无独立能力名；旧 Host 无端点时客户端显示不可用。Android 本机使用同一 Rust 的 JNI，Web 和 Android 远程走此 Host 端点 |
| 能力 `solar.roi` 与命令 `solarRoi.recommend` | Host；仅控制端 | Host Rust 路径推荐光谱 ROI；只读会话不显示写操作。 |
| 能力 `camera.virtualObservation` 与 `virtualObservation.*` 命令 | Host；仅控制端 | 保留虚拟观测启停、极轴误差预设/步进、星点显示、模拟解算失败和 Dec 回差控制；状态按活动控制端裁剪。 |
| 设备设置投影 | Host `/api/v1/state` | 活动控制端快照增加设备设置字段；非控制端和观看端不返回。保存仍提交 Host 校验和持久化。 |

`/api/v1/focus/preview` 的 `sequence` 必须对应当前已下发主画面帧，Host 只使用与授权代次匹配的缓存帧。`POST /api/v1/star-map/fov` 在每次调用前验证活动控制权；Android 本机 FOV 由 JNI 计算，Android 远程与 Web 由 Host RPC 计算，Web 不包含 Rust Wasm 或 JS 数值回退。`review2.log` 在 `bffa2ab` 上确认初审六项全部修复；`review3.log` 在 `b56db85` 上无新发现。

分项实测：`planetary_stack` 17/17、`observatory_domain` 42/42、应用 2175 项与共享 114 项 JVM 测试（均 0 失败/错误/跳过）通过；API 34 x86_64 的 `instrument3.log` 15 项与 `instrument4.log` 117 项均 OK、无跳过，NINA 往返 1 项重复，去重后 131 项唯一并已确认导出。浏览器最终验收 `webFinal.log` 12/12 组通过（Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium + 模拟 Host，赤道仪/竖屏各 9/9），`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块、播放、MP4、FITS、撤权与返回。S22 最终独立包 `v1.2.0-sequence` build 80（APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`）经 `liveFinal.log` 通过，包内 Wasm 与浏览器验证产物逐字节相同；旧包 S22/webS22 结果保留为历史。

共享范围是协议、状态/动作契约和远程页面；Android 本机的 `ObservatoryShell`/`CameraScreen`、旧版远程工作台、Host 的 `RemoteObservatoryController`/`RemoteHttpServer`/文件、对焦、FOV 端点及设备服务仍独立维护；Android 的 WebView/槽位/缓存/文件选择与 Web 的 iframe/下载上传/无 Rust 适配分别保留。

## 1. 协议现状与共用方式

[当前 HTTP 服务](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteHttpServer.kt) 的 URL 仍使用 `/api/v1`，而 [应用协议](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteSessionArchitecture.kt) 的版本和最低客户端版本均为 2。迁移时分别验证两者。

| 入口 | 现有行为 | 共享客户端应怎样处理 |
|---|---|---|
| GET /session | 令牌交换 HttpOnly、SameSite=Strict Cookie，重定向至根路径 | Android 保留链接解析与私网限制。浏览器同源导航并由浏览器管理 Cookie，业务代码不读 Cookie 或保存扫码令牌 |
| GET /api/v1/state | 返回 role、protocol、control、设备和任务等 | 先判身份、版本、授权和功能能力，按会话权限接收精简或完整快照 |
| GET /api/v1/frame/{kind}.jpg | main、stack、guide。帧号作为 ETag，缺帧 204，未变更 304 | 仅订阅可看通道，按序号拉取，丢弃迟到帧。切换 Host 时清空帧和 ETag。本轮起主画面帧序号缓存供 `focus/preview` 核对 |
| POST /api/v1/command | JSON 命令，Host 校验角色、席位、请求类型和来源，按 commandId 去重 | HTTP 成功时还要判定正文 ok。接受请求和设备已完成分别呈现 |
| GET /api/v1/files 及其下的文件 ID | 列表分页、查询与文件下载；`/preview?frame=N` 返回授权 JPEG 帧 | 限当前控制者。只使用主机下发的 ID，禁止用用户提供的本地路径定位 Host 文件；预览帧和原片下载分别授权 |
| GET /api/v1/focus/preview | 指定主画面序号和 ROI 的 Host Rust 对焦读数 | 仅活动控制端，序号不匹配不测量；旧 Host 缺少能力时客户端停用对焦辅助读数 |
| POST /api/v1/star-map/fov | 活动控制端的星图 FOV 请求，Host 调用 Rust `optics.computeFov` | 仅活动控制端发送同源 JSON，请求上限 8,192 字符；Android 本机不用 Host RPC，Web 不另写本地数值实现 |

### 初期设计与验证建议

[RemoteClientModels](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteClientModels.kt) 中大部分状态为 Kotlin 数据。RemotePreviewFrame 依赖 Bitmap，反馈默认取 System.currentTimeMillis。建议先隔离位图与时钟。共用不可变快照、命令、反馈、协议协商和状态转换，传输返回数据或字节流，位图、File 和连接对象由平台管理。

[RemoteCommandCodec](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteCommandCodec.kt) 的解析分支在扫描时包含约 161 个命令类型，[RemoteModels](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteModels.kt) 声明约 47 个能力。前者按 parseCommand 中的字符串分支统计，后者按 RemoteCapability 枚举统计。两者粒度不同。能力列表还受 SequenceFeature 影响，某项能力被声明也不能证明实际设备已连接、可写、空闲。

- 命令类型目前同时出现在解析、编码和 [RemoteClientController.commandType](../../app/src/main/java/com/indigo/mobileobservatory/remote/RemoteClientController.kt)。建议共享命令与类型映射，避免第三处手工维护。协议字段与具体驱动枚举解耦。JSON 库可评估 kotlinx.serialization，保持现有字段名、枚举大小写、单位、缺省值和错误行为。
- 客户端模型中区分缺失、空值、零、权限不可见和状态未知。当前旧协议兼容路径会在控制字段缺失时根据角色推断控制权。新协议遇到不完整授权时应关闭写操作。服务器侧保留范围、互斥和安全校验。
- 首批固定样本包括增益、微秒曝光、无预览帧、序列文档与进度、控制冲突、只读状态。应覆盖 Long、时间、非有限数、中文、未知字段和截断响应。避开真实台址、设备序列号和令牌。
- Android 当前状态轮询间隔 500 ms，失败退避上限 8 秒。Web 可见时按任务调整频率，隐藏后停止拉帧。恢复时先刷新授权和快照。每通道限制在途请求，状态与 STOP 不排在大文件或旧帧之后。多个观看端优先复用 Host 已编码帧，带宽不足时先降低观看刷新率。

### 写操作与版本过渡

- 当前 commandId 要求长度 8～96，允许字母、数字和 `._:-`。解析器对请求正文检查 512 × 1024 个 Kotlin 字符。传输字节上限须独立设计。私网 HTTP 下建议使用 [crypto.getRandomValues](https://developer.mozilla.org/en-US/docs/Web/API/Crypto/getRandomValues) 产生随机字节并按允许字符编码，避免依赖限安全上下文的 [randomUUID](https://developer.mozilla.org/en-US/docs/Web/API/Crypto/randomUUID)。
- 现有去重表使用会话与 commandId，最多 512 条，保留窗口 10 分钟，进程内存储。现有 Android 可在 I/O 异常后用相同 ID 重试一次。超过窗口、表被挤出、换会话和主机重启后均无法依赖原记录。新设计要绑定授权代次，拒绝同 ID 不同请求。涉及运动或曝光的未知结果优先回读，禁止换 ID 自动重发。
- 401 表示需要重新核验会话，403 表示访问被拒，409 表示控制冲突。业务失败还可能通过 HTTP 200 携带 `ok=false` 返回。前端应明确区分失联、无权和设备拒绝。
- [单控制端](01-authority.md)引入显式申请和实例凭据后，建议用新协议能力和最低版本共同协商。旧客户端无法证明当前授权时，只开放兼容的查看路径或提示升级。禁止旧端绕过席位检查。迁移期回退只回退 UI，保留 Host 授权约束。

## 2. 打包与服务评估（历史设计）

以下为 2026-12-18 迁移前的部署评估；当前已实现生产 Wasm 分发与 Host 白名单静态服务，见 `实现记录（2026-12-19）` 和上方接口说明。保留当时的构建链要求作为历史记录。

1. Android 和浏览器编译同一个共享模块。浏览器目标单独产出静态分发目录，以实际构建清单确定文件名。限制入口文件只负责启动、能力检测和加载错误。
2. 通过 Gradle 任务依赖将生产分发目录同步至生成资源目录，纳入对应 APK 变体。每次校验资源清单，清除旧哈希文件，避免调试包、旧缓存及 source map 混入发布包。保留 [Build.ps1](../../Build.ps1) 和既有签名、发布流程。
3. Host 按产物白名单提供资产，禁止任意路径拼接和目录遍历。Wasm 采用 `application/wasm`，JS、CSS、字体和图片使用正确类型，大文件用流式响应。静态资源请求不得触发控制租约。
4. 入口需要重新验证，带内容哈希的静态文件可长期缓存。含凭据、状态和私有响应单独限制缓存。升级后旧页面遇到资源丢失应提示刷新，禁止重复提交旧命令。局域网纯 HTTP 采用普通 HTTP 缓存，离线可用指无需外网、仍可连接 Host。
5. 现有 CSP 限制脚本为内联，阻止新同源外部脚本和 Wasm 执行。为新入口单独评估同源脚本及 `wasm-unsafe-eval`、字体、样式、Worker、图片与星图资源。保留 nosniff、禁止外部嵌入和禁传来源。按产物实测最小集合，避免宽泛放开任意脚本执行。

现有同源判断在 Origin 存在时与 HTTP Host 比较。若未来加入 TLS 需重新核对来源和 Cookie 策略。私有热点上的明文 HTTP 无传输保密，角色与界面限制无法抵御旁听或篡改。公众活动开放前，要求物理或网络隔离控制网络与公开出口，或部署经验证的加密方案。禁止将当前服务直接暴露到公网。

## 3. 工具链与浏览器约束（2026-12-18 评估）

| 项目 | 当前证据 | 后续验证 |
|---|---|---|
| Android | Kotlin 1.9.22、AGP 8.2.2、Gradle 8.5、Compose 编译扩展 1.5.8、BOM 2023.10.01、JVM 17、compileSdk 34、minSdk 26 | 先做 Android 构建和回归基线。升级矩阵需覆盖 Compose 编译插件、KGP、AGP、Gradle、D8/R8 及 Rust/JNI 任务 |
| Kotlin/Wasm | Compose Web 的 Wasm 目标要求 WasmGC。WebKit 在 Safari 18.2 引入 Wasm GC | 将 iOS 18.2 作为候选测试起点。具体产物、启动、字体、输入和触摸通过后再承诺最低版本。旧浏览器展示明确兼容提示，可另评估同源代码的 JS 目标 |
| 局域网 | 手机连接热点后以 Host 的 IP 和端口打开。端口可变 | 全新浏览器缓存、断公网、热点切换、返回前台、二维码跳转、重复扫码都要实测。桌面图标启动单独验收 |
| 字体与资源 | Android 字符串资源使用广泛。Web 应自行提供所需字形 | 验证离线中文、希腊字母、角度符号、负号和数字单位。核对字体再分发许可和下载大小 |
| 星图 | [StarMapScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/StarMapScreen.kt) 有 9 个 JavascriptInterface 回调 | 将目标、视图、跟随与错误抽为事件。浏览器验证双画布、焦点和内存。沿用 NonCommercial 构建边界，核对[AGPL 源码交付](../../AGPL_SOURCE_DELIVERY.md)与实际网络交付物 |

建议优先核对 Kotlin 2.2.20 以上的候选组合与对应 Compose 插件。若评估 AGP 8.10，官方列出所需 Gradle 8.11.1 与 JDK 17。最终版本以当次兼容矩阵和完整 Release 验证为准。此处没有锁定版本，没有实际生成 Wasm 或测量包体。

### 外部依据

- JetBrains [Compose API 共享范围](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-and-jetpack-compose.html) · [版本兼容性](https://kotlinlang.org/docs/multiplatform/compose-compatibility-and-versioning.html) · [Kotlin Gradle 插件](https://kotlinlang.org/docs/gradle-configure-project.html) · [资源与预加载](https://kotlinlang.org/docs/multiplatform/compose-multiplatform-resources-usage.html)
- Android [Kotlin 与 D8/R8](https://developer.android.com/build/kotlin-support) · [AGP 8.10 环境](https://developer.android.com/build/releases/past-releases/agp-8-10-0-release-notes)
- WebKit [Safari 18.2](https://webkit.org/blog/16301/webkit-features-in-safari-18-2/) · MDN [流式加载 Wasm](https://developer.mozilla.org/en-US/docs/WebAssembly/Reference/JavaScript_interface/instantiateStreaming_static) · [脚本安全策略](https://developer.mozilla.org/en-US/docs/Web/HTTP/Reference/Headers/Content-Security-Policy/script-src) · [页面隐藏事件](https://developer.mozilla.org/en-US/docs/Web/API/Document/visibilitychange_event)

2026-12-18 直接查阅上述发布方资料。平台文档会更新，版本选择需在实施时复核。


## 实现记录（2026-12-20）

- 本轮已实现 `POST /api/v1/star-map/fov`：`HostStarMapFovEndpoint` 只接受活动控制端、同源 `application/json` 且正文不超过 8,192 字符，调用 `optics.computeFov` 返回 FOV 值；客户端 `RemoteWorkspaceController.computeStarMapFov` 在调用前后核对授权。Android 本机使用 `observatory_domain` JNI，浏览器和 Android 远程使用 Host RPC，浏览器不编译 Rust Wasm。
- `/api/v1/focus/preview` 的 Host 测量路径已统一到 Rust `planetary_stack`（`FocusMeter`/`RemoteFocusAssist`），Android 本机对焦也使用同一 JNI；预览对焦受 `camera.preview.focus` 门控并校验已下发主画面序号。
- 文件预览、独立票据、设备设置分步回读、媒体类型过滤和后期叠加任务缓存已接入；`review2.log` 确认初审六项通过，`review3.log` 在 `b56db85` 无新发现。应用 2175 项、共享 114 项 JVM 测试、模拟器 15+117 项仪器测试、最终 Web 12/12 组和 S22 最终包通过；旧包 S22/Chromium 结果保留为历史，详见顶部和[验证记录](05-validation.md#合并后验收结果)。

## 实现记录（2026-12-19，历史）

- 工具链已采用 Kotlin 2.2.21、Compose Multiplatform 1.9.3、Compose 插件 2.2.21、Gradle 8.7、AGP 8.6.0、compileSdk 35；现有 Android 应用与 `remote-shared` 同时通过编译。
- `RemoteHttpServer` 已优先在 `/` 返回 `AndroidRemoteWebAssetStore` 中的 Compose Web `index.html`，按白名单提供同源静态文件，并为 `.wasm`、脚本、字体和应用响应设置 MIME、缓存与包含 `'wasm-unsafe-eval'` 的 CSP。旧 `app/src/main/assets/remote/index.html` 仅在编译产物缺失时作为回退。
- `:app:prepareRemoteWebAssets` 在 APK 构建前自动复制 `:remote-shared:wasmJsBrowserDistribution` 的生产产物（排除 source map）到 `assets/remote/compiled/`；当前压缩前资源约 16 MB（含 8.0 MB Skiko Wasm、3.7 MB 应用 Wasm、0.6 MB JS、3.2 MB 中文子集字体）。
- 模拟 Host 在严格 CSP、会话 Cookie 与远程 API 下通过 Chromium 端到端验证；状态轮询、预览帧、命令、手动移动租约、文件下载与观看端只读均正常。
- `POST /api/v1/control` 已加入 `claim`、`heartbeat`、`release`、`takeover` 四种动作。响应含 `control` 状态（`held`、`isController`、`expiresAt`、`epoch`），获权响应只在内存交付一次性 `credential`。客户端以 `X-Indigo-Control` 证明控制实例，以 `X-Indigo-Instance` 区分同 Cookie 的浏览器标签；状态轮询不申请或续租。控制资格会话未获租约时保持只读，与观看码会话使用同一公开数据出口。
- `GET /api/v1/state` 经 `projectRemoteStatus` 按实际权限输出。活动控制端获得完整遥测；其他会话只获得公开白名单字段和 `frames.guide=0`。`client.id` 改为独立公开标识，响应不返回会话 ID 或控制凭据。`GET /api/v1/frame/guide.jpg` 仅活动控制端可读；`main`、`stack` 对有效会话开放。
- 文件列表、导入、重命名、删除与下载统一要求活动控制端。浏览器 `<a download>` 无法附加控制头，因此新增 `POST /api/v1/files/{id}/ticket` 与 `GET /api/v1/files/{id}?ticket=...`：票据绑定会话、文件、授权代次，60 秒有效且只能使用一次；长期控制凭据不进入 URL。Android 原生下载仍可直接携带控制头。
- 旧版原生 `RemoteClientController` 在显式连接控制链接时申请一次控制权，并在轮询中每 5 秒显式心跳；失去、释放或被接管后不会自动重新申请。协议版本仍为 2，但 `control` 字段缺失时客户端按不可控制处理。
- 待验证：iOS Safari 18.2 真机/模拟器、不同 iOS 版本上的 WasmGC/Skia 启动与软键盘输入、真实 Android APK 上的 Host 服务、局域网 HTTP 的长期缓存与升级回退。
