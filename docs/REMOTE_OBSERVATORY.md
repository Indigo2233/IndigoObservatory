# 靛空台远程观测

后续产品设计、Client 工作区、控制权和分阶段验收目标见[远程观测设计与发展目标](REMOTE_OBSERVATORY_ROADMAP.md)。

[Iris 远程助手计划](IRIS_APP_INTEGRATION_PLAN.md)覆盖 Android 远程、浏览器工作区和公开 Live。Host 校验计算与操作权限，并限制每个观看端每 60 秒最多提问一次。Android 主机助手已能发现远程观测入口并读取主机服务、控制连接、当前角色和公开广播状态；共享远程工作区与公开 Live 已接入只读问答面板，活动控制者远程写入与真实负载验收仍按 I5/I6 推进。

实现以共享 Compose 业务页面、Host 权威边界和只读隔离为基线。架构与平台限制见[远程客户端架构](remote-client/README.md)，验证范围与最终验收结果见[验证记录](remote-client/05-validation.md)。最终代码为 `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`，第三轮复审 `cr-20261221-150216-b1214b` 为 `completed`、`findings=[]`。最终验收已确认 Rust `observatory_domain` 62 项通过、`remote-shared` 与 `app` JVM 测试通过、严格 CSP Chromium 15/15、Playwright WebKit smoke 2/2、Android 模拟器 Extra 76/76、Rest 117/117、Push 31/31、Star 15/15、导航 52 项 51 通过 + 1 预期跳过、0 失败，S22 正式包安装与浏览器远控验收 PASS。

## 共享远程工作区

远程客户端以 `remote-shared/` 中的 Kotlin Multiplatform 模块为核心：Android 本机、Android 远程和浏览器共用 `commonMain` 的 Compose 页面、状态模型、导航返回栈、动作契约和请求编码。Android 本机通过会话适配器绑定本机 `CameraViewModel`、设备模块与 Rust；Android 远程与浏览器通过共享远程控制器绑定 Host 状态和命令。Host 由 Android 端 `RemoteObservatoryController` 驱动设备、权限与计算，并在 `/` 提供随 APK 分发的 Compose Web 产物（`assets/remote/compiled/`）。浏览器地址为 Host 的局域网或热点地址，扫码后进入共享工作区。

Android 端在设置 → 远程观测 → 远程工作区中扫码或粘贴链接。浏览器直接打开 Host 链接。三端共用星图、拍摄、导星、序列、影像、器材与工具工作区及统一子页返回栈；目标库使用共享 `ObservatoryTargetLibraryPage`，本机、远程工作区和星图内选择复用同一页面；媒体列表与详情使用共享 `ObservatoryMediaScreen`/`ObservatoryMediaDetailScreen`，旧 `MediaFileBrowser` 已移除。具体共享入口见[远程客户端架构与三端差异](remote-client/README.md)。Android 本机通过 `ObservatoryWorkspaceFrame` 复用导航状态与壳层，`ObservatoryShell`/`CameraScreen` 仍保留本机壳层、平台槽位及旧版远程兼容入口。使用控制链接连接后，在顶部连接栏选择“申请控制权”。观看链接只允许查看。Android 设置页另有“使用旧版远程界面”入口。

观看端（观看二维码会话，以及尚未取得租约的控制资格会话）只接收公开白名单状态、主画面与实时叠加，不接收设备序列号、精确观测地点、热点 SSID 与内网地址、设备列表、序列目标与模板、导星细节或导星画面、解算与太阳线扫诊断、文件标识、设备设置投影和文件历史。命令、文件列表、授权文件预览、导入、重命名、删除、下载和编辑所需副本均要求当前活动控制端。

Host 提供授权预览帧 `/api/v1/files/{id}/preview?frame=N`（JPEG/PNG/FITS/SER/PSER/MP4，实现同时支持 WebP），`frame` 必须为从 0 开始且小于返回帧数的整数，非法查询返回 400；FITS 序列目录不作为单文件预览、解析或编辑。原片下载仍通过 `POST /api/v1/files/{id}/ticket` 获取 60 秒一次性票据；旧 Host 缺少 `files.preview` 时仅对受限大小的静态图片回退字节预览。对焦读数由 `GET /api/v1/focus/preview` 在已下发主画面序号与 ROI 上调用 Rust `planetary_stack` 测量，受 `camera.preview.focus` 门控。星图 FOV 由 Rust `observatory_domain` 的 `optics.computeFov` 计算，Android 本机走 JNI，Android 远程与 Web 走 `POST /api/v1/star-map/fov`，Host 要求活动控制端、同源 JSON 和请求大小上限。旋转器传感器角映射、误差和校准由同一 Rust crate 的 `optics.computeSensorAngle` 执行；Android 本机走 JNI，Android 远程与 Web 经 `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"` 调用 Host，远端会话、Host 连接或控制权变化清空旧角度结果，旧 Host 不支持时控件不可用。Web 不编译 Rust Wasm，也不在浏览器侧计算 FOV、焦点、解析、导星、叠加或太阳重建；Android 远程可在有平台槽位且持有控制权时下载副本并复用本机编辑或 SER/PSER 后期叠加，结果在页内复用 `PlayerScreen`。设备采集、导星、叠加、极轴、解算、太阳线扫、重建和预览渲染继续在 Host 执行。完整设计、实现记录和验证状态见[远程客户端架构与三端共用界面](remote-client/README.md)。

共享部分包括导航/状态/动作契约、业务页面与组件，以及 `SensorAngleRuntime.kt` 等共享请求模型。Android 远程星图方向传感器由 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 注入；三端地点与时间使用内联 `MountSiteTimePanel`，保留读取、应用、取消、系统返回、Escape 和全部能力门控，关闭后不丢失主语义 Owner。远程简单序列的新增或编辑草稿在离线时保留并提示，不隐式上传。平台专用实现保留为槽位：Android 的本机壳层、`MainActivity`、WebView 星图宿主、方向传感器、文件/MediaStore、通知、系统权限与后台服务，以及 Android 远程的缓存和可选编辑/后期叠加；Web 的 iframe 星图、浏览器下载/上传及无 Rust 适配。Host 的 `RemoteObservatoryController`、`RemoteHttpServer`、文件/对焦/FOV/旋转器角度端点、设备驱动、任务和前台服务独立维护；旧版远程工作台保留 `RemoteClientController`/`RemoteSessionMirror` 兼容路径。上述复用不表示所有平台能力和现场验收已等价。

## 角色

| 角色 | 职责 |
|---|---|
| Host | 连接相机、导星相机、赤道仪和配件，执行采集、导星、叠加与序列 |
| Control Client | 持有控制令牌并通过显式申请获得活动控制租约的浏览器或原生 Client。只有活动控制者可提交命令、读取文件或访问导星画面 |
| View Client | 浏览器或尚未取得租约的控制资格端；只接收公开状态、主画面与实时叠加，可本地缩放和切页 |
| Live Viewer | 通过独立 `/live` 观看码与 `indigo_live` 会话进入公开 Live，只接收 Host 明确公开的来源和白名单字段，最多 20 个活跃观众，无控制入口 |
| 热点提供者 | 当前创建 Wi-Fi 网络的设备。Host 可选择创建 Android LocalOnlyHotspot，也可接入已有局域网 |

Host 持有设备状态、采集所有权和任务状态的唯一来源；三端共享页面读取各自会话投影并发送动作命令，不另建设备或序列实现。

## 启动

入口为“设置 → 远程观测”。

1. “使用当前局域网启动”只启动本地 HTTP 服务，Host 和客户端必须位于可互通网络。
2. “启动离线热点并运行”请求 `LocalOnlyHotspot`，同时启动本地服务。
3. 设置页分别显示控制连接与只读观看二维码。
4. Control Client 必须使用控制二维码。View Client 使用只读二维码。
5. 打开连接链接时，Host 签发独立的随机会话 Cookie。原始控制或观看令牌不会继续作为后续请求身份。

控制令牌只授予控制权申请资格，状态轮询不会占用、续租或抢回席位。控制资格端通过 `POST /api/v1/control` 的 `claim` 在空闲时取得控制；请求包含 `X-Indigo-Instance` 标识客户端实例，Host 返回仅保存在该页面或进程内存中的 `X-Indigo-Control` 凭据。当前已有活动控制者时，普通 `claim` 返回 409 并保持观看；只有显式 `takeover` 才会替换控制者并使旧凭据与旧代次立即失效，Host 同时停止旧控制端的手动运动租约。控制端通过 `heartbeat` 每 5 秒显式续租 30 秒租约，`release` 立即释放控制权。页面重载、关闭或断网不会保存凭据，租约到期后重新成为公开观看状态；其他控制资格端仍需主动申请，禁止候补自动转正。

会话身份与控制租约分别计时。Client 静默不超过 30 分钟时仍可使用原会话重连，Host 的在线 Client 数量只统计最近 15 秒内有请求的会话。同一浏览器配置下多个标签共享 `indigo_remote` Cookie，但只有持有独立内存凭据的实例能写入；其余标签即使复用 Cookie 也只得到公开裁剪状态。

### Android 旧版远程界面（兼容入口）

远程观测设置保留“使用旧版远程界面”，用于进入旧原生远程工作台。旧入口仍校验控制链接、交换独立会话 Cookie，并在用户显式连接控制链接时通过 `/api/v1/control` 申请一次控制权、每 5 秒显式心跳；释放、接管、租约到期或会话失效后不自动重新申请。该兼容实现保留原有拍摄、导星、器材、赤道仪、太阳线扫、序列、实时叠加、极轴、解析、文件和下载能力。共享远程工作的能力、授权、FOV/对焦与旋转器角度计算以[远程客户端架构](remote-client/README.md)和[验证记录](remote-client/05-validation.md)为准。

## 独立公开 Live 广播

Host 提供独立的只读 Live 页面与公开接口。入口为 `/live`，带观看码的 `/live?code=...` 会建立或复用独立观看会话，随后以 303 跳转到不含查询串的 `/live`。观看会话使用单独的 `indigo_live` Cookie（`HttpOnly`、`SameSite=Strict`、`Path=/`），不会创建或复用 `indigo_remote` 会话，也不接受控制凭据。观看会话活跃窗口为 15 秒，保留期为 30 分钟，最多保留 256 条会话记录，最多允许 20 个活跃观众。满员时新会话返回 503，暂停时帧请求返回 409，旧观看码或失效 Cookie 返回 401。

Host 可选择 `main`、`stack` 或 `compare` 来源模式，`compare` 同时公开主画面和实时叠加供观众切换。公开状态只包含白名单字段，包括服务器时间、广播代号、广播状态、默认来源、公开来源、标题、目标类型、距离、简介、各公开来源的帧序号与采集时间，以及是否显示观众数、是否显示叠加统计和是否允许保存预览的开关。观众数、叠加帧数和累计曝光仅在对应开关启用时返回。精确观测地点、私有任务、文件名与路径、设备列表、导星画面、诊断和凭据不进入公开状态或页面。

Host 设置 → 远程观测在 Host 运行区域提供广播配置、开始、暂停、继续、停止和换码。草稿修改调用 `updateConfig`，开始操作先规范化配置再提交。操作中、错误、权限不足或广播未活动时，页面不显示过期观看链接与二维码。观看链接由当前远程链接的主机地址和端口加 `/live?code=...` 组成，不写入日志。暂停保留观看会话并阻止继续取帧，继续恢复广播。换码和停止会推进广播代号并清除旧会话，使旧 `indigo_live` Cookie 在状态和帧请求上返回 401。Host 已开始的摄影继续，全局 STOP 保持可用。Live 页面支持全屏、红光模式、来源切换，以及 Host 明确允许且预览有效时保存当前预览，不提供设备或任务控制入口。

Host 运行且存在已连接远程客户端时，设置页显示“收回远程控制权”入口，并要求确认。确认后调用 `revokeRemoteControl()`，立即撤销当前控制代次，使旧控制凭据与续租失效，同时停止旧控制端的手动运动。Host 本机摄影继续，全局 STOP 保持可用。

## HTTP 接口

| 路径 | 方法 | 权限 | 用途 |
|---|---|---|---|
| `/healthz` | GET | 无 | 服务存活检查 |
| `/session?token=...&client=web` | GET | 随机令牌 | 建立唯一会话并跳转页面，可选客户端类型为 `web`、`android` |
| `/` | GET | 无 | 内置浏览器页面 |
| `/live`、`/live?code=...` | GET | `/live` 可直接加载页面；带 `code` 时要求匹配当前活动广播 | 加载公开 Live 页面；有效观看码建立或复用 `indigo_live` 会话并 303 跳转到 `/live`，满员返回 503，旧码返回 401 |
| `/api/v1/live/state` | GET | 有效 `indigo_live` Cookie | 返回公开白名单状态；换码、停止或 Cookie 失效返回 401 |
| `/api/v1/live/frame.jpg?source=...` | GET | 有效 `indigo_live` Cookie，来源在当前公开来源内 | 返回 Host 缓存的 JPEG、ETag 与 `X-Indigo-Live-Generation`；无帧返回 204，非法来源返回 400，非公开来源返回 403，暂停返回 409，失效返回 401 |
| `/api/v1/state` | GET | 控制或只读 | 协议、控制状态与按权限裁剪的遥测；仅活动控制端获得完整设备、任务、模板和诊断信息 |
| `/api/v1/control` | POST | 控制资格（观看令牌返回 403） | `claim`、`heartbeat`、`release`、`takeover`；申请/接管成功时在响应正文交付仅保存于客户端内存的控制凭据 |
| `/api/v1/frame/main.jpg` | GET | 控制或只读 | 相机预览 |
| `/api/v1/frame/stack.jpg` | GET | 控制或只读 | 实时叠加预览 |
| `/api/v1/frame/guide.jpg` | GET | 仅活动控制端 | 导星预览；观看端与未获租约的资格端返回 403 |
| `/api/v1/files` | GET | 仅控制 | 列出 Host 拍摄与录像文件，支持 `scope`、`offset`、`limit`、`q` |
| `/api/v1/files/{id}/preview?frame=N` | GET | 仅活动控制端 | `frame` 为从 0 开始且小于返回帧数的整数，非法查询返回 400；返回 Host 渲染的 JPEG 预览帧与 `X-Indigo-Frame-Count`，支持 JPEG/PNG/FITS/SER/PSER/MP4（另支持 WebP），不返回原片；FITS 序列目录不作为单文件预览、解析或编辑 |
| `/api/v1/files/{id}/ticket` | POST | 仅活动控制端 | 为浏览器锚点下载签发绑定会话、文件、授权代次的一次性 60 秒票据 |
| `/api/v1/files/{id}` | GET | 仅活动控制端或有效一次性票据 | 下载 Host 文件。`id` 为不透明文件标识，不接受路径；长期控制凭据不进入 URL |
| `/api/v1/files/import` | POST | 仅控制 | 将 Client 媒体流式导入 Host 受管媒体目录；要求 `application/octet-stream` 与 `Content-Length` |
| `/api/v1/focus/preview?sequence=&target=&x=&y=&w=&h=` | GET | 仅活动控制端 | 对指定序号主画面 ROI 调用 Host Rust `planetary_stack` 的焦点测量，返回 `detail`、`brightness`、`issue`；能力 `camera.preview.focus` |
| `/api/v1/star-map/fov` | POST | 仅活动控制端 | 同源 `application/json`（上限 8,192 字符）。无 `operation` 时调用 Rust `observatory_domain` 的 `optics.computeFov`（`EYEPIECE` 或 `SENSOR`）；`operation:"sensorAngle"` 时调用 `optics.computeSensorAngle` 处理旋转器角度映射、误差和校准；返回 `{ok,value}`。旧 Host 不支持时客户端显示不可用 |
| `/api/v1/command` | POST | 仅控制 | 远程控制命令 |
| `/api/v1/iris/ask`、`/api/v1/iris/result`、`/api/v1/iris/cancel` | POST、GET、POST | 有效 `indigo_remote` 会话；结果与取消按当前会话/授权范围隔离 | Host 配置的远程问答；`ask` 校验 JSON 与 2,000 字符问题，返回 202/200 与 `jobId`，429 携带 `Retry-After`，409 处理请求 ID 冲突。观看端由 Host 签名验证的 `indigo_iris_viewer` Cookie 计 60 秒冷却，活动控制者携带控制凭据后豁免且结果绑定控制代次 |
| `/api/v1/live/iris/ask`、`/api/v1/live/iris/result`、`/api/v1/live/iris/cancel` | POST、GET、POST | 有效 `indigo_live` Cookie，且当前广播代号与观看端一致 | 公开 Live 只读问答；与工作区共用观看端冷却，暂停时提问与查询结果返回 409 `LIVE_PAUSED`，换码或停止后旧会话返回 401，取消在暂停时仍可用 |

共享客户端按会话轮询状态。可见预览需要图像时，客户端在没有历史帧时允许用 `frameSeq=0` 请求首帧，之后每 2 秒使用最后已解码序号作为 `If-None-Match` 发出条件帧请求，以续期 Host 的 5 秒帧需求并避免在 304 响应时重复解码。切出预览、页面后台、断线、Host 切换或撤权会取消请求并清除需求与旧预览。纯状态轮询、不可见导星和只读设备或序列页面不创建帧需求。Host 只在有直接帧请求需求或存在活动 Live 观众时编码远程 JPEG，同一来源的缓存由预览与 Live 共用，同一通道最多一个在途编码。Live 默认约 1 FPS，热状态升高时降低频率或暂停 Live 编码。页面使用退避重连。服务端没有要求持久 WebSocket，因此控制端离开、锁屏或网络短时中断不会结束 Host 会话。

当前协议版本为 `2`。状态中的 `protocol.capabilities` 列出 Host 已实现的能力，Client 必须依据能力显示操作入口；门控能力包括 `files.browse`、`files.preview`、`files.import`、`files.trash`、`camera.preview.focus`、`camera.environment`、`camera.virtualObservation`、`mount.rate`、`solar.roi` 与序列能力。`star-map/fov` 未设置独立能力名，按活动控制权、同源请求和端点可用性处理；旋转器角度操作通过 `operation:"sensorAngle"` 区分，旧 Host 不支持时客户端禁用对应控件。客户端低于 `minimumClientVersion` 时显示受限说明，不推断功能可用。活动控制端状态包含设备设置投影；旧 Host 未返回该投影或能力时，客户端隐藏或禁用对应写操作。

控制命令必须包含长度 8～96 的 `commandId`，并使用范围内的字符 `[A-Za-z0-9._:-]`。命令只接受 `Content-Type: application/json`，并必须携带当前活动控制凭据 `X-Indigo-Control`。浏览器携带 `Origin` 时，Host 要求它与当前局域网地址同源。幂等缓存按会话、授权代次和 `commandId` 隔离：相同请求重复提交时返回首次结果，并由响应头 `X-Indigo-Command-Replayed: true` 标明；同一 `commandId` 携带不同请求内容时返回 409 拒绝。接管、释放或租约到期后旧代次缓存不可再用，避免网络超时后重复曝光或转轴。

共享 `RemoteApi` 为一次逻辑命令只生成一个 `commandId` 和一份请求正文。仅在暂态传输异常或 HTTP 408、425、429、500、502、503、504 时按退避间隔重试同一请求，并在等待后重新核对会话、控制凭据和授权代次。确定性 4xx、业务 `ok=false`、主动释放、撤权或会话切换后不重试，迟到响应不会写入当前反馈或页面状态。

远程 Iris 默认关闭。状态响应控制对象外的可选 `iris` 声明只包含 `version`、`cooldownSeconds` 与 `cooldownApplies`；旧 Host 缺失声明时客户端隐藏共享面板。Host 设置页分别开启活动控制者、工作区观看者和公开 Live 问答，并提示问题及允许的上下文会交到本机配置的模型服务；关闭时网关取消在途模型任务并清空待确认提案。模型请求在 Host 异步执行（单个 90 秒上限、并发 4 个槽位并预留 1 个给活动控制者），独立于状态轮询、控制心跳、帧传输与 STOP。观看端由 Host 签名验证的匿名 HttpOnly Cookie 标识，客户端伪造或清除 Cookie 不能重置已认证会话的冷却。工作区问答可使用 Host 登记的 `list_computations` 与 `compute`；活动控制者可绑定实时资源、提交登记计算并调用白名单同步写入工具。写工具首先返回 `confirmation_required`，Host 将提案和确认凭据保存在进程内，客户端在共享 `RemoteIrisOverlay` 确认后请求 `POST /api/v1/iris/action/confirm`，取消请求 `POST /api/v1/iris/action/cancel`。确认端点复验活动控制租约、控制代次、会话和 `commandId`；相同 `commandId` 与内容返回原回执，不同内容返回 409，控制权交接、租约失效、助手关闭或 60 秒过期使旧提案不可提交。工作区观看者与公开 Live 不获得写入工具，仅接收公开上下文；截图、原片、精确位置、私有诊断和外部在线查询仍不开放。真实模型、真机浏览器和现场负载验收仍待记录。

服务优先使用 `37821`，端口占用时依次尝试至 `37830`。访问地址由当前 Wi-Fi 或以太网 IPv4 地址生成。微信等外部扫码工具缺少可验证的本地 HTTPS App Link，日常连接应从靛空台 App 启动扫描；二维码仍使用 Host 当前控制链接。

## 控制范围

- 主相机：曝光、增益、偏置、预览暂停、单张拍摄、长曝光、Binning、ROI、像素格式、读数模式、原生读数模式、USB 带宽、自动拉伸、LP750、自动曝光、白平衡、制冷、目标温度、降温/回温、停止曲线、环境加热与风扇。相机环境控制使用共享 `CameraEnvironmentCard`，依据 Host `camera.environment` 能力、真实支持通道与各通道最大档位显示和限幅；只读、无控制权、能力缺失或通道不支持时不可写，不生成虚假通道。
- 设备：扫描/连接/断开主相机、导星相机、滤镜轮、调焦器、平场罩、旋转器、电源盒和赤道仪；保存主相机、调焦器和平场罩的设备默认设置。
- 录像：开始/停止录像、录像格式（SER/PSER/MP4/FITS）和帧数/时长限制，Host 回传活动状态、完成中状态、帧数、时长和字节数。
- 拍摄元数据：目标名称、校准帧类型（LIGHT/BIAS/DARK/FLAT）和拍摄格式（JPG/FITS）。
- 调焦器：相对移动、绝对移动、停止，以及位置、温度、步长和范围遥测。
- 拍摄预览与对焦：共享预览工具、对焦辅助区域选择与读数（Host `/api/v1/focus/preview` 经 Rust `planetary_stack`）、太阳 ROI 推荐（`solarRoi.recommend`）、虚拟观测启停、极轴误差预设与步进、星点显示、模拟解算失败和 Dec 回差设置。对焦辅助只辅助手动比较，不驱动自动对焦。
- 星图与视场：共享视场表单、星图时间、叠加层显示与锁定、手机跟随和平台服务；目标库使用共享 `ObservatoryTargetLibraryPage`，本机、远程工作区和星图内选择复用同一页面。手机姿态只用于客户端浏览跟随，样本超过 1 秒、拖动或切回架台跟随会暂停并关闭手机跟随；未验证光路不能启用架台跟随。FOV 由 Rust `optics.computeFov` 计算；Android 本机经 JNI，Android 远程与 Web 经 `POST /api/v1/star-map/fov`，Host 要求活动控制、同源 JSON 和请求上限。Android 远程接入 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 方向传感器适配器和会话相机光学几何。
- 旋转器角度校准：共享角度输入、±1° 调整、0/90/180/270 预设、采用解算角、反向映射、角度误差显示、校准偏移、转到构图角和加入马赛克序列。角映射、误差、校准与机械角换算由 Rust `optics.computeSensorAngle` 执行；Android 本机经 JNI，Android 远程与 Web 经 `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"`。远端会话、Host 连接或控制权变化清空旧角度结果，旧 Host 不支持时控件不可用，Web 无本地 Rust 回退。
- 赤道仪：连接/断开/取消、传输方式、协议、网络地址与端口、SynScan 配置、USB/蓝牙设备与波特率、访问模式、读取/同步观测地点与时间、GOTO、SYNC、精度 GOTO、全局 STOP、回零、跟踪开关与速率、摆速、按住式人工移动和 RA 极轴转动，以及坐标、运动状态、观测地点和能力遥测。地点与时间面板为共享内联 `MountSiteTimePanel`，保留读取、应用、取消、系统返回、Escape 和全部动作门控。拍摄页与星图页的手动调速仅在连接、控制权、手动移动能力和 `mount.rate` 均成立时提供；无能力时保留当前速度读数、方向点动和松手停止。赤道仪控制入口进入器材/赤道仪页面，星图面板由用户显式打开。
- 点动与提示：手动方向键不触发全局 STOP 弹窗，状态提示和进度信息不重新排列或挤压方向键；松手、手势取消、移出、切页或失焦会停止当前按住动作。指令成功不额外弹出成功提示，错误和运行状态沿用现有状态栏/提示。
- 太阳线扫：单向试验、赤道仪运动测试、解析居中、狭缝模式、手动试验准备与录制、Host 侧手动试验重建（按 Host 文件标识选择源 SER 与物理平场，输出参数随命令提交）、自动往复扫描、停止/取消硬件，以及扫描、狭缝、标定试验、手动移动租约和重建结果遥测。
- 导星：曝光启停、自动与手动选星、开始/停止导星、开始/清除校准、曝光、增益、像素格式、读出模式、设备原生读出模式、校准步数/距离/脉宽/导星速率/回差、RA/Dec 算法、激进度、最小移动量、滤波参数、多星和方向反向。
- 极轴采样：按曝光、焦距、像元尺寸、搜索半径、盲解回退和是否使用 Host 架台坐标提示请求 Host 拍摄并 ASTAP 解算；Host 返回解算结果、采集时刻、原图与预览尺寸、WCS 几何字段和短期小预览文件。
- 序列：简单序列目标、坐标、曝光、增益、滤镜、数量和启用状态，高级 NINA JSON 文档，Host 模板库的保存与读取，开始、暂停、继续、停止，以及重启确认。远程简单序列新增或编辑后立即保留待提交草稿；连接离线且草稿仍脏时显示“修改已保留，连接恢复后可继续”，不隐式上传，Host 修订或基线草稿变化使旧草稿失效。共享页将 Host 顶层 `autofocus` 进度、序列历史 `autofocus` 和 `altitudeCurve` 映射到 `ObservatorySequenceUi` 并实际展示；旧 Host 缺失字段时保持空值或不可用，不合成运行、完成或成功状态。私有遥测只投影给活动控制端，观看端、断线重连或撤权后不保留旧进度。高度曲线由 Host 计算，只读高度按钮要求 `canControl` 与序列能力同时成立，共享树按钮继续受 `actions.enabled` 门控。页面对高度请求和高级树读取响应复核请求令牌、会话、控制代次、修订、模式、坐标及当前可接受状态。
- 实时叠加：开始或暂停实时叠加，读取累计帧数、接纳/拒绝/丢帧、星点数、RMS、旋转角和预览。
- 配件：滤镜轮换位与复位；平场罩开合与停止、校准亮度与关灯；旋转器绝对/相对角度、回零和停止；电源盒 DC/USB 输出、USB 总开关、除露加热开关/模式/功率和接口自定义名称。
- 设备设置：活动控制端可读取并保存 Host 主相机默认设置/读出模式/像素格式/增益/偏置/overscan、调焦器步进与回差、平场罩角度和亮度、旋转器参数、电源盒输出与接口名称；旋转器分步保存并逐项回读，失败、换机、断开或撤权时以 `PARTIAL`/`READBACK` 提示已应用字段与当前读回；USB 授权等系统操作留在 Host。
- 文件：按类别与关键词列出 Host 文件；授权预览接口按合法帧索引读取显示 JPEG，原片下载另取一次性票据。Android 远程在活动控制权和 Host `files.import` 能力同时成立时打开系统文件选择器，读取所选内容并流式上传到 `POST /api/v1/files/import`，显示导入中状态，支持取消、失败提示并在离页或取消时清理上传任务与临时文件；浏览器继续使用浏览器文件选择与上传路径。单文件查看器可删除或重命名普通 Host 文件；可列出 Host 回收站条目并按 ID 恢复或永久删除。普通 FIT/FITS 文件保留预览、下载、解析和平台编辑入口，Android 本机保留单文件分享；编辑仅对非目录 JPG/JPEG/PNG/FIT/FITS 开放，本机 `onLocalEdit` 槽位可打开可编辑 JPG，FTS 仅经 Host 预览。FITS 序列目录以 `scope=fits-sequence` 虚拟条目展示，单文件分享、编辑、下载、重命名和解析对其隐藏，Android 本机可启用复核帧、FITS 叠加及批量分享/导出/移入回收站；远程协议不提供本机批量归档槽位。Android 远程可在平台槽位和控制权成立时下载授权副本做本地编辑或 SER/PSER 后期叠加；Web 不提供这两个槽位。
- 本地偏好与共享可靠性：Web 星图通过 `StarMapPreferenceStore` 将允许的偏好保存到浏览器 `localStorage`，只读写白名单键和值，存储不可用或异常时安全降级；浏览器本地偏好与 Host 观测地点、任务和序列状态分离。共享 `RemoteApi`、会话与控制器的命令重试、帧需求和能力门控规则统一覆盖 Android 远程与 Web。

计算边界：设备采集、导星、叠加、极轴、解析、太阳线扫、重建、预览渲染、对焦读数、远程星图 FOV 与旋转器角度映射/校准均由 Host 或 Rust 执行；Android 本机的对焦、FOV 和旋转器角度走同一 Rust 的 JNI，Web 不编译 Rust Wasm，也不提供 FOV 或旋转器角度的本地回退。Android 远程后期叠加和编辑仅在平台槽位和控制权成立时下载授权副本并复用本机原生路径；结果在页内复用 `PlayerScreen`，Web 不显示对应入口。

Android 共享远程工作区和浏览器的赤道仪点动均请求 1.2 秒运动租约，续租间隔设为 400 ms。太阳线扫手动移动的 Host 租约为 1.5 秒。松手、移出、切页或失焦时客户端请求停止。断线时由 Host 独立检查租约到期。实际停机时间仍需用真实架台测量。

旧版 Android 远程界面也采用 1.2 秒赤道仪运动租约和 400 ms 续租间隔。传输超时重试沿用原命令标识，Host 通过幂等缓存避免重复执行曝光、转轴和序列启动。

## 安全和网络

- 每次启动生成独立控制令牌与只读令牌。
- 令牌通过一次性链接交换为 `HttpOnly`、`SameSite=Strict` Cookie。
- 身份 Cookie 使用 Host 启动后随机生成的会话标识。会话静默 30 分钟后删除，在线数量使用独立的 15 秒活动窗口。
- 公开 Live 使用独立 `indigo_live` 会话 Cookie，和 `indigo_remote` 控制/观看 Cookie 隔离。观看会话活跃窗口 15 秒、保留 30 分钟、最多保留 256 条且最多 20 个活跃观众；换码与停止推进广播代号并清除旧会话，旧 Cookie 得到 401。暂停保留会话并阻止取帧，继续恢复广播。
- 公开 Live 状态只返回白名单字段，默认排除精确观测地点、私有任务、文件、设备列表、导星画面、诊断和凭据；非当前公开来源的帧请求返回 403。Live 页面不提供控制入口。
- 控制命令只接受同源 JSON POST。服务未开放跨域请求。
- 控制角色与活动控制权分离。扫码只取得申请资格，显式 `claim` 才占用 30 秒租约；控制实例凭据只保存在内存中，以 `X-Indigo-Control` 提交并在主线程执行前复验授权代次。`release`、`takeover`、超时、Host 服务停止或本机 `revokeRemoteControl()` 均使旧凭据和旧代次失效并停止旧端手动运动租约。设置页的“收回远程控制权”在确认后调用同一撤销路径，Host 摄影继续，全局 STOP 保持可用。
- 观看端与未获租约的控制资格会话只接收公开白名单状态、主画面和实时叠加；状态响应不包含原始会话 ID、控制凭据、设备序列号、精确观测地点、热点与内网地址、设备列表、任务目标与模板、设备设置投影、导星细节或导星画面、解算与太阳线扫诊断。授权文件预览、对焦预览和 `POST /api/v1/star-map/fov`（FOV 与 `sensorAngle`）仅活动控制端可访问；预览在渲染前后复验控制权并返回 JPEG 帧，FOV/旋转器角度端点还校验同源 `application/json` 与 8,192 字符上限。
- 命令标识在“会话 + 授权代次”内幂等，已完成结果缓存 10 分钟，最多保留 512 项；同 ID 不同请求返回 409。
- 文件列表、导入、管理和下载要求活动控制端；浏览器下载通过一次性 60 秒票据授权，票据绑定会话、文件与授权代次，使用一次后失效，长期控制凭据不进入 URL。
- 页面不加载外部脚本、字体、图片或分析服务。
- 控制二维码不能公开分发。科普活动应只提供只读二维码。
- 当前局域网使用 HTTP 加随机令牌。该模式面向可信私有网络，不应直接映射到公网。

## 息屏与功耗

- 远程会话运行在 `connectedDevice` 前台服务中，并持有可续期的 `PARTIAL_WAKE_LOCK`。
- Samsung One UI 会额外冻结部分 FGS。兼容路径同时声明 `mediaPlayback` 服务类型，并写入静音、零音量的 8 kHz 单声道 PCM 流。该流不会发声，用于阻止 `FreecessController` 把主机判定为可冻结缓存进程。
- 远程会话期间清除 Activity 的 `FLAG_KEEP_SCREEN_ON`，允许用户关闭屏幕。
- Host 进入后台时，普通模式仍暂停实时叠加。远程会话保持实时叠加和相机预览运行。
- Host 仅在直接帧请求的 5 秒需求窗口内或存在活动 Live 观众时编码远程 JPEG。纯状态轮询、页面后台、不可见预览和空来源不创建需求。同一通道最多一个在途编码，同一来源缓存由预览和 Live 共用。
- 远程 JPEG 使用现有 Rust 流式编码器。
- 预览编码间隔随热状态调整，正常为 500 ms，热状态 3 为 1 秒，4 为 2.5 秒，5 及以上为 5 秒。Live 默认约 1 FPS，热状态 3 降为每 2 秒一帧，4 及以上暂停 Live 编码并保留预览所需编码。
- 设置页与共享 Host 状态卡显示电池、外接供电、热状态、后台限制和低存储告警。后台限制来自系统优化状态。低存储按实际媒体存储根检查，依次选择 `recordings`、`captures` 和内部目录，不依据无关内部数据目录判断。状态缺少字段时按未知处理，不触发告警。首次启动远程会话会请求 Android 电池优化豁免，用户拒绝后仍可在设置页重新申请。

## 验收边界

最终代码、复审与最终验收结果：`HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`；reviewId `cr-20261221-150216-b1214b` turn 3 状态 `completed`、`findings=[]`；Rust `observatory_domain` 62 项通过，`remote-shared` 与 `app` JVM 测试通过；最终签名 Release 构建 `out/parity/final-release-build.log` 为 `BUILD SUCCESSFUL in 9m 31s`，产出 `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk`（60,589,928 字节，SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`；Android 8 旧证书与 Android 9+ 维护者证书均通过 `apksigner` 验证）。严格 CSP Chromium 15/15（`out/parity/mergeHorizon2-strict-csp.log`）、Playwright WebKit 26.0 smoke 2/2（`out/parity/mergeHorizon-webkit-smoke.log`）；S22 正式包安装（`versionCode=80`、`versionName=1.2.0`、`lastUpdateTime=2026-12-21 20:37:18`）后浏览器验收 PASS（`out/parity/s22-final-browser.log`、`out/parity/s22-final-scan.log`）；Android 模拟器最终通过（Extra 76/76、Rest 117/117、Push 31/31、Star 15/15、导航 52 项 51 通过 + 1 预期跳过、0 失败；`out/parity/mergeFinalHorizon-emulator-final-summary.txt`）；Node `remote-legacy-frame-demand` PASS。详见[验证记录](remote-client/05-validation.md)。以下为独立现场验收边界，Windows Playwright WebKit 26.0 仅为近似证据，模拟器、短时网络检查不替代真实器材、真 iPhone/iPad Safari 18.2+ 与长时证据。

1. Host 息屏运行 6～8 小时，相机、导星、序列和网络服务不中断。
2. USB 相机与供电 Hub 并发运行，手机保持供电。
3. Control Client 断网、接电话、锁屏和重新连接后恢复当前任务状态。
4. 人工移动期间断网，Host 在租约到期后停止对应运动。
5. LocalOnlyHotspot 在多品牌客户端上可访问，热点停止后服务可重新使用现有局域网。
6. 10～20 个只读 Public Live 观众连续观看时，帧编码、缓存和网络发送不阻塞采集、导星或文件写入，热状态升高后的降频或暂停符合策略。
7. Android 16 及 Samsung 后台管理下，前台服务、唤醒锁和热点不会因休眠被结束时移除。
8. 真实 iPhone、iPad 的 Safari 18.2+ 在 WasmGC、软键盘、触摸、后台恢复和保存预览上的行为。Windows Playwright WebKit 26.0 smoke 仅提供近似 WebKit 自动化证据，不等同于 Apple Safari 真机验收。
