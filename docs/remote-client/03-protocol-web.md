# 共享远程协议与离线 Web 部署

[研究索引](README.md) · Host 是协议、权限、任务和计算的权威服务；Android 远程与 Web 远程共用共享协议和工作区页面，验证范围见[验证顺序](05-validation.md)。

## 协议入口与共用边界

| 接口/能力 | Host 执行与权限 | 客户端行为 |
|---|---|---|
| `GET /session` | 交换 `indigo_remote` 的 `HttpOnly`、`SameSite=Strict` 会话 Cookie | Android 保留链接解析和私网约束；Web 同源导航，业务代码不读取 Cookie 或扫码令牌 |
| `GET /live`、`GET /live?code=...` | 公开 Live 入口；带观看码时校验当前活动广播，建立或复用独立观看会话并写入 `indigo_live` `HttpOnly`、`SameSite=Strict`、`Path=/` Cookie，成功以 303 跳转到 `/live` | 满员返回 503，旧码返回 401；观看会话活跃 15 秒、保留 30 分钟、最多 256 条且最多 20 个活跃观众；与 `indigo_remote` 隔离 |
| `GET /api/v1/live/state`、`GET /api/v1/live/frame.jpg?source=...` | 两个端点均要求有效 `indigo_live` Cookie；状态只返回公开白名单字段，帧仅允许当前公开来源且返回 Host 缓存 JPEG、ETag 与 `X-Indigo-Live-Generation` | 状态在换码/停止/失效 Cookie 返回 401；帧无数据 204、非法来源 400、非公开来源 403、暂停 409、失效 401；客户端不发送控制凭据 |
| `GET /api/v1/state` | 返回版本、`minimumClientVersion`、能力、角色、控制状态、设备和任务快照；按会话权限裁剪 | 先核对身份、版本、能力与授权；低于最低版本时显示受限。远程映射到 `ObservatorySessionUi`，共享页不直接读 HTTP/JSON；私有序列遥测只给活动控制端 |
| `GET /api/v1/horizon` | 仅活动控制端能在状态中读到可选的 `horizonRevision`。读取前后复核授权。返回修订号和 Rust 采样的 180 个方位、高度点，省略方案名、地点和文件信息 | 星图、曝光框和工具详情按需读取，换方案或撤权即清除旧轮廓。无有效方案或旧主机时隐藏入口。显示开关仅影响本端星图，扫描、导入和编辑在主机完成 |
| `POST /api/v1/control` | `claim`、`heartbeat`、`release`、`takeover` 管理唯一活动控制席位；返回内存凭据或控制状态 | 显式申请/释放/接管；状态轮询不申请、不续租；凭据只保存在当前实例内存 |
| `POST /api/v1/command` | 校验会话、实例凭据、活动控制权、授权代次、命令 ID、来源和正文大小；幂等记录按会话与授权代次隔离，同 ID 不同正文返回 409 | 共享 `RemoteApi` 固定 `commandId` 与请求正文，仅在暂态传输异常或 408、425、429、500、502、503、504 时重试，并在等待后复核会话、凭据与授权代次；确定性拒绝、业务 `ok=false`、释放或撤权后停止重试 |
| `GET /api/v1/frame/{kind}.jpg` | `main`、`stack` 对有效会话开放，`guide` 仅活动控制端；直接帧请求建立 5 秒编码需求，Host 最多每通道一个在途编码并复用来源缓存 | 可见预览无历史帧时允许 `frameSeq=0` 首帧请求，之后每 2 秒用最后已解码序号作为 `If-None-Match` 续期，304 不重复解码；按单调帧序号丢弃迟到帧，切换 Host、目标、会话、离页或撤权清空帧与旧预览 |
| `GET /api/v1/files`、`POST /api/v1/files/{id}/ticket`、`GET /api/v1/files/{id}` | 文件列表/原片下载要求活动控制端；浏览器一次性票据绑定会话、文件、授权代次和 60 秒期限 | Android 使用平台存储/文件适配；Web 使用浏览器下载/上传；不使用本地路径定位 Host 文件 |
| `POST /api/v1/files/import` | 要求活动控制权与 `files.import`；流式接收并写入 Host 受管媒体目录 | Android 远程在能力成立时经系统文件选择器读取并上传，显示导入中状态，支持取消、失败提示与离页清理；Web 使用浏览器选择和上传 |
| `GET /api/v1/files/{id}/preview?frame=N` | 仅活动控制端且 Host 声明 `files.preview`；`frame` 为从 0 开始且小于返回帧数的整数，缺失、非整数、重复或负数返回 400；返回显示尺寸 JPEG 帧和 `X-Indigo-Frame-Count`，覆盖 JPEG、PNG、FITS、SER、PSER、MP4（另支持 WebP） | 共享媒体详情/播放器消费授权预览帧；原片下载走独立票据；旧 Host 缺少能力时仅对受限大小静态图片回退字节预览；FITS 序列目录不作为单文件预览、解析或编辑 |
| `GET /api/v1/focus/preview` | 仅活动控制端；按已下发主画面序号和 ROI 解码并调用 Rust `planetary_stack` 焦点测量；能力 `camera.preview.focus` | 共享拍摄/对焦辅助显示 Host 读数；旧 Host 无能力时显示不可用；Web 不本地测量 |
| `POST /api/v1/star-map/fov` | 仅活动控制端；同源 `application/json`，正文上限 8,192 字符。无 `operation` 时调用 Rust `observatory_domain` 的 `optics.computeFov`；`operation:"sensorAngle"` 时调用 `optics.computeSensorAngle` 处理旋转器角度映射、误差和校准 | Android 本机不经此端点，走 JNI；Android 远程与 Web 请求 Host；Web 无本地 Rust FOV 或旋转器角度回退，旧 Host 不支持 `sensorAngle` 时控件不可用 |
| 设备设置投影 | 活动控制端快照按能力返回可读写设备字段；Host 逐命令校验控制权、设备身份和保存结果 | 共享 `ObservatoryEquipmentSettingsPage` 通过 `RemoteEquipmentSettingsHost` 投影和保存；旋转器分步读回，观看端不返回设置 |
| 相机环境投影 | 活动控制端快照按 `camera.environment` 返回真实支持的加热器/风扇通道、当前值与最大档位；写入逐次校验控制权和通道 | 共享 `CameraEnvironmentCard` 对最大值限幅；只读、无控制权、无能力或不支持通道时不可写，不显示虚假通道 |
| 远程序列与任务 | 序列、叠加、导星、极轴、太阳、解析和设备命令由 Host 执行；序列修订按 `expectedRevision` 校验；活动控制端快照包含顶层 `autofocus` 进度、序列历史 `autofocus` 与 `altitudeCurve`，`sequence.altitude.get` 由 Host 计算高度曲线 | 共享页面提交草稿/高级树/命令；远程确认绑定控制代次、修订和草稿，旧确认在变化后失效。旧 Host 缺字段保持 null、空或不可用，不合成成功。只读高度要求 `canControl` 与序列能力，共享树按钮受 `actions.enabled` 门控，高度与高级读取回调复核请求令牌、会话、控制代次、修订、模式与坐标 |

协议版本仍为 2，并新增 `minimumClientVersion` 校验与能力声明门控。客户端版本低于 Host 要求时停止扩展操作并显示受限说明。旧 Host 缺少 `files.preview`、`files.import`、`camera.preview.focus`、`camera.environment`、序列遥测或其他新能力时，共享页保持空值、不可用或按已有路径降级，不把旧端行为描述为与当前端完全等价。普通 FIT/FITS 文件保留授权预览、下载、解析和平台编辑入口；FITS 序列目录在共享媒体页以 `scope=fits-sequence` 虚拟条目展示；批量分享、导出和移入回收站由 Android 本机平台槽位提供，远程协议不定义批量归档接口。远程控制凭据、Cookie、扫码令牌、精确观测地点、设备序列号和文件绝对路径不进入业务日志或公开页面。

公开 Live 使用独立 `indigo_live` 会话，和 `indigo_remote` Cookie、控制凭据、私有 `/api/v1` 接口及观看工作区分离。观看会话最多 20 个活跃观众，15 秒活跃窗口、30 分钟保留、最多 256 条记录。Host 的广播来源模式为 `main`、`stack` 或 `compare`，公开状态只含白名单字段。暂停保留会话并阻止取帧，继续恢复广播；换码或停止推进广播代号并清理旧会话，旧 Cookie 在状态和帧请求上返回 401，Host 摄影继续，全局 STOP 保持可用。

帧传输与命令重试共用可靠语义。Host 仅对直接帧请求记录 5 秒需求，并按 Live 观众和热状态决定编码节奏。共享客户端可见预览时以首帧请求启动，每 2 秒以最后已解码序号发出条件帧请求续期，304 不重复解码；切页、后台、断线或撤权取消需求。Host 帧序号保持单调，同来源预览与 Live 共用缓存。共享 `RemoteApi` 对一次逻辑命令固定 `commandId` 与请求正文，只对暂态异常及可重试 HTTP 状态重试，每次等待后复核会话、凭据和授权代次；确定性拒绝或撤权后停止重试且不污染当前反馈。

调速能力由活动控制权、Host 状态中的 `mount.rate` 与手动移动能力共同决定；共享拍摄页和星图页据此设置 `canSetSlewRate`，能力缺失时仅显示当前静态速度读数，保留方向点动与松手停止。Host 继续校验活动控制权限和设备写入条件。

客户端本地状态不进入远程协议：简单序列的新增或编辑草稿保存在当前会话，保持 Host 基线、原草稿与用户草稿的顺序，连接离线时只显示保留提示，Host 修订或基线草稿变化会使旧草稿失效；手机姿态只用于客户端浏览跟随，不生成指向源，也不影响 Host 光路验证；地点与时间表单使用内联 `MountSiteTimePanel`，读取、应用、取消、系统返回和 Escape 都保留在共享组合中。Web 星图偏好由 `StarMapPreferenceStore` 以白名单键值写入 `localStorage`，存储异常时降级，和 Host 观测地点及任务状态分离。

## 原片检查与筛片

仅当前控制端可用。每次请求均须携带控制凭据和当前 `epoch`，读取前和返回前均检查授权。切换控制权后丢弃旧标识。观看端、公开直播和不具备相应能力的旧主机不提供这些入口。浏览器只显示主机计算的结果。

- `GET /api/v1/inspection?action=…&epoch=…` 使用不透明标识，不传文件路径。声明 `sequence.history` 后，`history` 按 `run` 和一基的 `end` 向前分页，`preview` 按 `run`、`frame` 取 JPEG，`cover` 取已完成组的封面。
- `inspection.stars` 支持 `pin` 锁定一张，持返回的 `key` 取 `layout`、`measure` 或 PNG 图像 `overview`、`atlas`、`window`。通过 `cancelMeasurement` 取消指定请求，离开时 `release`。具备 `inspection.cancelOpen` 时可用 `cancelOpen` 取消尚未完成的打开请求。取消请求可先于读取抵达，使用相同的 `request` 配对。具备 `inspection.focus` 时用 `focusList` 和 `focusReport` 查焦面记录。
- `inspection.review` 支持同源 `POST /api/v1/inspection/review`，JSON 请求体最大 96 KiB，包含 `action` 与 `epoch`。用 `open` 按已完成组或选片列表建组，凭组 `key` 执行 `page`、`mark`、`begin`、按顺序 `next`、`stop`、`close`。缩略图用 GET 的 `reviewThumb`，参数为 `group` 和 `id`。用 `submit` 提交保留项，替换已有叠加草稿时须回传本次冲突返回的 `proposal` 并二次确认，可用 `cancelReplacement` 撤销。不会启动叠加。
- 400 表示请求无效，401/403 表示没有对应会话或角色，404 表示对象不存在、已释放或请求已取消。409 按 `code` 区分 `busy`、`source_changed`、`control_lost`，仅忙碌的幂等读取可限次重试。503 表示暂时无法读取。客户端不得在错误后沿用旧原片的结果。

## 导星相机定位与居中

协议 v2 通过 `pointing.auxiliary` 协商。主机和用户当前可用的相机是两项独立条件。缺少能力时保留原主镜解析和 `mount.precisionGoto.start`，不得用旧命令兜底发送辅助请求。状态只给活动控制席。主机拒绝陌生字段、自带光学证据、无效轴或目标条件。授权校验、幂等与原有设备占用规则照常生效。

- `mount.auxiliary` 提供导星相机显示名、不可解释的 `revision`、`primary` 与 `secondary` 两条路径的可用性、视场、残差、交接需求、临时曝光及阻断原因。`pushIssue` 另列手推条件。标定、离线星库和现场光路配置留在主机。该修订只用于匹配本次设备与授权快照，不能替代控制凭据。
- `pointing.auxiliary.solve` 只收修订号，`pointing.auxiliary.push` 另收 `raHours`、`decDegrees`、`frame`、可选的 `solarBody` 和 `tracking`。两者按回执 `sequence` 关联 `host.plateSolve`。前者的单帧解算与可选 `primaryEstimate` 只用于读数，后者在主机验证三帧稳定性后返回带时间戳的 `pushSample`，移动后需重拍。网络延迟下不报告实时入镜，也不把辅助帧记作主镜解算。导星帧的光路数据单独放在 `auxiliaryHints`，不能预填主镜、极轴或构图参数。打开星图时 `framing` 始终指向带来源标签的实际曝光范围，`primaryEstimate` 仅为附注。
- `mount.auxiliaryCenter.start` 在同一目标坐标之外要求 `name`、`revision`、`confirmed=true`、`axis=primary|secondary`、`goal=FIELD|PRECISION` 和明确的 `handoff`。目镜入镜只用于主镜，精确居中另需 `toleranceArcmin`。主机复核本机光路、设备、占用和同意交接的状态。任务仅差量纠偏，不写回架台坐标。`mount.precisionGoto.auxiliary` 标识本次任务、目标、光路、误差和不确定度。全局 STOP 仍可随时停止运动。重连读取任务，不补发动作。
- 观看、未持权和公开 Live 不公开上述记录。浏览器不读写主机原始标定，也不能提交光学证据。主机本机手机定位和现场标定操作不经这些协议执行。

### 序列居中策略

- 仍按序列修订和控制权校验。普通主镜沿用 `sequence.configure`。自定义居中要求主机声明 `pointing.auxiliary`，简单草稿必须使用 `sequence.configure.center`、`fullDraft=true`、完整曝光组和 `centerPolicy`。只居中时停用所有曝光组。独立命令名可防旧主机忽略策略后按主相机执行。旧客户端不能省略策略覆盖一份已配置的新草稿。
- 策略格式为 `v1/路径/精度/交接`。路径为 `PRIMARY`、`AUX_TO_PRIMARY`、`AUX_VERIFY_PRIMARY` 或 `AUX_ONLY`。精度为 1 至 30 角分的整数，只有 `AUX_TO_PRIMARY` 可用 `FIELD` 表示目镜入镜。交接默认 `KEEP`，仅辅助方案允许 `HANDOFF`。缺失的旧字段对应 `v1/PRIMARY/1/KEEP`，未知值或冲突组合禁止执行。
- 高级树、模板和文件用 `Indigo.Sequence.OpticalCenter` 或 `Indigo.Sequence.OpticalCenterAndRotate` 携带 `IndigoCenterPolicy`，使旧应用遇到不支持的指令时暂停。旋转仅接受主相机。新客户端在上传含策略的树和模板前检查主机能力。主机只向活动控制端返回策略及复核摘要。启动自定义序列需 `sequence.start` 同时携带 `expectedRevision` 与 `centerPolicyReviewed=true`。重发保留原请求，主机逐次重查设备与光路，不信任客户端提交的光学证据。

## 共享导航与会话接入

- **Android 本机**：`ObservatoryShell`/`CameraScreen` 组织本机页面与本地 Host；`AndroidObservatorySession`、`AndroidCapturePageAdapter`、`AndroidSequenceWorkspace` 等把 `CameraViewModel`/设备模块映射为共享状态和动作。
- **Android 远程**：`MainActivity` 经 `SharedRemoteWorkspace`/`RemoteWorkspaceApp` 进入同一共享页面；`RemoteWorkspaceController` 负责轮询、命令重试、票据下载、可见预览帧需求和手动运动租约，`ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 提供 Android WebView、方向传感器和会话相机几何适配。Android 可在平台槽位、控制权和 `files.import` 成立时经系统选择器流式导入媒体。
- **Web 远程**：Compose Wasm 入口与 Android 远程使用同一共享页面和协议模型；浏览器适配负责同源 Cookie、下载/上传、iframe 星图和 `localStorage` 星图偏好。`/live` 入口使用同一 Compose Wasm 产物中的公开 Live 页面与独立 `indigo_live` 会话。`StarMapPlatform.wasmJs` 的方向传感器、在线巡天和影像缓存能力均为 false，`computeSensorAngleWithLocalRust` 返回 `null`；FOV、旋转器角度、对焦、解析、导星、叠加等计算经 Host 接口完成。Web 共享目标库与媒体页可用，编辑、后期叠加、批量归档和本地缓存槽位不提供。

## 离线 Web 构建与分发

1. `:remote-shared:wasmJsBrowserDistribution` 生成生产 Web 分发目录；文件清单和校验值以当次构建结果为准。
2. `:app:prepareRemoteWebAssets` 把生产文件复制到 APK 的 `assets/remote/compiled/`；Host `RemoteHttpServer` 优先提供这些静态文件，旧 `app/src/main/assets/remote/index.html` 只作分发文件缺失时的回退。
3. Host 按白名单提供 JS、Wasm、字体、图片和样式，设置正确 MIME、缓存和 CSP，`/api/v1` 动态响应保持同源会话/权限校验。资源分发不触发控制租约。
4. 浏览器的同源判断、Cookie 域和 CSP 变更需重新验证。局域网纯 HTTP 不提供传输保密，禁止直接暴露到公网；热点控制网络与公开出口应保持隔离。
5. `.github/workflows/wasm-web.yml` 保留 Kotlin/Wasm 构建、共享与应用 JVM 测试、`scripts/verify_remote_web_bundle.py` 生产 bundle 与 APK 资源哈希校验、15 组严格 CSP Chromium 套件和 Playwright WebKit 26.0 smoke 的自动化入口。最终代码为 `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`，第三轮复审 `cr-20261221-150216-b1214b` 为 `completed`、`findings=[]`。最终验收：`final-release-build.log` 9 分 31 秒成功，`remote-shared` 与 `app` JVM 测试通过，生产与模拟器应用包 71 个运行时文件一致、0 差异，严格 CSP Chromium 15/15，Playwright WebKit 26.0 smoke 2/2。

## 工具链与浏览器约束

- 工程使用 Kotlin 2.2.21、Compose Multiplatform 1.9.3、Gradle 8.7、AGP 8.6.0、compileSdk 35；具体以构建文件为准。
- Kotlin/Wasm 使用 Compose Web/Skiko 运行时。浏览器需支持 WasmGC；最终验收严格 CSP Chromium 15/15（`out/parity/mergeHorizon2-strict-csp.log`），Playwright WebKit 26.0 smoke 2/2（`out/parity/mergeHorizon-webkit-smoke.log`）。Windows Playwright WebKit 26.0 是近似 WebKit，不是 iPhone/iPad Safari；真 iPhone、iPad Safari 18.2+、触摸、软键盘和离线资源仍按现场验收记录。
- `StarMapPlatform.wasmJs` 不提供手机方向传感器、在线巡天和本地影像缓存。Android 远程通过 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 接入方向传感器与 WebView，Android 本机保留本机 WebView/星图实现；浏览器使用同源 iframe 宿主。
- 浏览器不编译 Rust Wasm，也不在 JS/Kotlin 侧复制 FOV、旋转器角度、对焦、解析、导星、叠加或太阳重建算法。编辑与后期叠加在缺少平台槽位时隐藏；Android 远程槽位受控制权和授权副本约束。Host 对非法预览帧参数返回 400，客户端按 Host 返回的帧数范围请求。
- 生产 Wasm 资源只由 Host 白名单静态路由提供，CSP、同源、缓存和 `index.html` 回退边界见前述部署步骤。最终验收构建生成生产 Wasm `49f8c4114284a83ae13a.wasm`（12,298,361 字节，SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`）与 `bccfa839aa4b38489c76.wasm`（8,405,319 字节，SHA-256 `09ee5d3dcae24a6c90a811999dcc1287e8a669e2deed14e23c7ebd2068e8f73d`）；严格 CSP Chromium 15/15，Playwright WebKit 26.0 smoke 2/2，Android 模拟器最终通过（`out/parity/mergeFinalHorizon-emulator-final-summary.txt`）。详见[验证顺序](05-validation.md)。
