# 靛空台远程观测

后续产品设计、Client 工作区、控制权和分阶段验收目标见[远程观测设计与发展目标](REMOTE_OBSERVATORY_ROADMAP.md)。

> 当前说明以 PR #50 合并提交 `9e0c2cb` 为基线。当前受审代码 `b56db85`（`review3.log` 无新发现），初审六项已由 `review2.log` 复审通过。应用 2175 项、共享 114 项 JVM 测试，API 34 x86_64 模拟器 15+117 项仪器测试，最终 Web 12/12 组及 S22 最终独立包均通过；旧包 S22/Chromium 结果保留为历史，详见[验证记录](remote-client/05-validation.md#合并后验收结果)。

## 共享远程工作区

远程客户端现以 `remote-shared/` 中的 Kotlin Multiplatform 模块为核心：Android 与浏览器共用同一套 Compose Multiplatform 界面、状态模型、导航返回栈、命令编码、Ktor 会话与轮询逻辑。Host 继续由 Android 端 `RemoteObservatoryController` 驱动设备与计算，并在 `/` 提供随 APK 分发的 Compose Web 产物（`assets/remote/compiled/`）。浏览器地址仍是 Host 的局域网或热点地址，iPhone 扫码后直接进入共享工作区。

Android 端在设置 → 远程观测 → 远程工作区中扫码或粘贴链接。浏览器直接打开 Host 链接。两端共用星图、拍摄、影像、器材和工具五个工作区及统一子页返回栈；Android 本机通过 `ObservatoryWorkspaceFrame` 复用导航状态与壳层，但 `ObservatoryShell`/`CameraScreen` 的本地壳层、未迁移原生页面及旧版远程工作台仍独立维护。使用控制链接连接后，在顶部连接栏选择“申请控制权”。观看链接只允许查看。Android 设置页另有“使用旧版远程界面”入口。

观看端（观看二维码会话，以及尚未取得租约的控制资格会话）只接收公开白名单状态、主画面与实时叠加，不接收设备序列号、精确台址、热点 SSID 与内网地址、设备列表、序列目标与模板、导星细节或导星画面、解算与太阳线扫诊断、文件标识、设备设置投影和文件历史。命令、文件列表、授权文件预览、导入、重命名、删除、下载和编辑所需副本均要求当前活动控制端。

Host 提供授权预览帧 `/api/v1/files/{id}/preview?frame=N`（JPEG/PNG/FITS/SER/PSER/MP4，实现同时支持 WebP），原片下载仍通过 `POST /api/v1/files/{id}/ticket` 获取 60 秒一次性票据；旧 Host 缺少 `files.preview` 时仅对受限大小的静态图片回退字节预览。对焦读数由 `GET /api/v1/focus/preview` 在已下发主画面序号与 ROI 上调用 Rust `planetary_stack` 测量，受 `camera.preview.focus` 门控。星图 FOV 由 Rust `observatory_domain` 的 `optics.computeFov` 计算；Android 本机走 JNI，Android 远程与 Web 走 `POST /api/v1/star-map/fov`，Host 要求活动控制端、同源 JSON 和请求大小上限。Web 不编译 Rust Wasm；Android 远程可在有平台槽位且持有控制权时下载副本并复用本机编辑或 SER/PSER 后期叠加，结果在页内复用 `PlayerScreen`。设备采集、导星、叠加、极轴、解算、太阳线扫、重建和预览渲染继续在 Host 执行。完整设计、实现记录和后续验收见[远程客户端架构研究](remote-client/README.md)。

共享范围是导航/状态/动作接口、远程页面和共享组件。Android 本机仍由 `ObservatoryShell`/`CameraScreen` 维护本地壳层、原生拍摄/星图宿主及序列、叠加、极轴、太阳等页面，旧版远程工作台保留 `RemoteClientController`/`RemoteSessionMirror` 兼容路径；Host 的 `RemoteObservatoryController`、`RemoteHttpServer`、文件/对焦/FOV 端点、设备驱动与前台服务独立。Android 的 WebView、`MainActivity` 槽位、`RemotePostStackScreen`/`RemoteMediaEditor`/`PlayerScreen`、缓存和文件选择属于平台适配；Web 的 iframe、浏览器下载/上传及无 Rust 计算属于 Web 适配。上述复用不等于全应用或全部业务界面已合并。

## 2026-12-20 验证里程碑与复审状态

以下为分项证据，不构成统一最终验收通过。

- **Rust 模块**：`rust2.log` 的 `planetary_stack` 17/17 通过，覆盖焦点 HFD、预览亮度 16 位与画质；`domain1.log` 的 `observatory_domain` 42/42 通过，覆盖目镜/传感器 FOV 与无效几何拒绝。结果只对应这两个 crate。
- **JVM 测试**：`emu6`/XML 核对应用 2175 项、共享 114 项，均为 0 失败、0 错误、0 跳过。
- **API 34 x86_64 仪器测试**：`instrument3.log` 15 项（星图面板 14 项 + NINA 往返 1 项）和 `instrument4.log` 117 项均 OK、无跳过；NINA 一项重复，去重后 131 项唯一，已确认导出。模拟器 APK 的内嵌 Web 资源沿用此前构建产物，最终浏览器验收见下条。
- **最终 Web 验收（`webFinal.log`）**：12/12 组通过，Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium 使用模拟 Host；赤道仪与竖屏点动各 9/9。`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块、播放/暂停/续播、MP4 节拍、FITS 静帧、撤权停止并关闭播放器及返回。
- **S22 最终验收（`liveFinal.log`）**：S22 SM-S9010 独立测试包 `v1.2.0-sequence` build 80，APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`；包内 Wasm 与浏览器验证产物逐字节相同。可见 Chromium 与 S22 全通过：两次 JPEG 预览均为 HTTP 200、8,409 字节且播放器正常，赤道仪详情、返回、控制释放转只读及星图显式导航均重验通过。
- **S22 独立包（旧包，历史）**：`v1.2.0-sequence` build 80，APK SHA-256 `986546F0A1DE3EA2D3C781E4266892C772D68CC5164A32A085B02EF363FD476E`，浏览器 Wasm `b50308c8275a411da63b.wasm`。旧包在初审源码构建期间生成，早于复审修复。`live6.log` 验证五个工作区、控制申请与释放、两次 JPEG 授权预览（均 HTTP 200、8,409 字节）与返回、赤道仪详情返回，且无未捕获页面错误；结果保留为历史。
- **Chromium 业务组（旧包，历史）**：`webS22.log` 11/12 组通过；`media_frames` 连续上一帧在帧 98 超时失败；该旧包结果保留为历史，最终 Web 已通过 12/12 组。
- **复审**：`review2.log` 在 `bffa2ab` 上确认初审六项全部修复；`review3.log` 在受审提交 `b56db857be6f5014cb5d893ee9d7ab24ac476f89` 上未发现新问题。
- **验收边界**：Safari 18.2+ 真机、真实相机/赤道仪/导星/太阳器材、USB Hub 供电和 6～8 小时息屏稳定性属于独立现场验收，不由本轮模拟器与 S22/Web 验证替代。

## 角色

| 角色 | 职责 |
|---|---|
| Host | 连接相机、导星相机、赤道仪和配件，执行采集、导星、叠加与序列 |
| Control Client | 持有控制令牌并通过显式申请获得活动控制租约的浏览器或原生 Client。只有活动控制者可提交命令、读取文件或访问导星画面 |
| View Client | 浏览器或尚未取得租约的控制资格端；只接收公开状态、主画面与实时叠加，可本地缩放和切页 |
| 热点提供者 | 当前创建 Wi-Fi 网络的设备。Host 可选择创建 Android LocalOnlyHotspot，也可接入已有局域网 |

Host 和浏览器客户端共用 `CameraViewModel` 中的设备状态、采集所有权和任务状态。远程服务没有第二套相机或序列实现。

## 启动

入口为“设置 → 远程观测”。

1. “使用当前局域网启动”只启动本地 HTTP 服务，Host 和客户端必须位于可互通网络。
2. “启动离线热点并运行”请求 `LocalOnlyHotspot`，同时启动本地服务。
3. 设置页分别显示控制连接与只读观看二维码。
4. Control Client 必须使用控制二维码。View Client 使用只读二维码。
5. 打开连接链接时，Host 签发独立的随机会话 Cookie。原始控制或观看令牌不会继续作为后续请求身份。

控制令牌只授予控制权申请资格，状态轮询不会占用、续租或抢回席位。控制资格端通过 `POST /api/v1/control` 的 `claim` 在空闲时取得控制；请求包含 `X-Indigo-Instance` 标识客户端实例，Host 返回仅保存在该页面或进程内存中的 `X-Indigo-Control` 凭据。当前已有活动控制者时，普通 `claim` 返回 409 并保持观看；只有显式 `takeover` 才会替换控制者并使旧凭据与旧代次立即失效，Host 同时停止旧控制端的手动运动租约。控制端通过 `heartbeat` 每 5 秒显式续租 30 秒租约，`release` 立即释放控制权。页面重载、关闭或断网不会保存凭据，租约到期后重新成为公开观看状态；其他控制资格端仍需主动申请，禁止候补自动转正。

会话身份与控制租约分别计时。Client 静默不超过 30 分钟时仍可使用原会话重连，Host 的在线 Client 数量只统计最近 15 秒内有请求的会话。同一浏览器配置下多个标签共享 `indigo_remote` Cookie，但只有持有独立内存凭据的实例能写入；其余标签即使复用 Cookie 也只得到公开裁剪状态。

### Android 旧版远程界面（历史兼容入口）

远程观测设置保留“使用旧版远程界面”，用于进入 PR #50 前的原生远程工作台。旧入口仍校验控制链接、交换独立会话 Cookie，并在用户显式连接控制链接时通过 `/api/v1/control` 申请一次控制权、每 5 秒显式心跳；释放、接管、租约到期或会话失效后不自动重新申请。该旧入口曾覆盖拍摄、导星、器材、赤道仪、太阳线扫、序列、实时叠加、极轴、解析、文件和下载等能力，相关实现保留为历史兼容代码；当前默认共享远程工作的能力、授权与 FOV/对焦计算以本文和[验证记录](remote-client/05-validation.md#合并后验收结果)为准。

## HTTP 接口

| 路径 | 方法 | 权限 | 用途 |
|---|---|---|---|
| `/healthz` | GET | 无 | 服务存活检查 |
| `/session?token=...&client=web` | GET | 随机令牌 | 建立唯一会话并跳转页面，可选客户端类型为 `web`、`android` |
| `/` | GET | 无 | 内置浏览器页面 |
| `/api/v1/state` | GET | 控制或只读 | 协议、控制状态与按权限裁剪的遥测；仅活动控制端获得完整设备、任务、模板和诊断信息 |
| `/api/v1/control` | POST | 控制资格（观看令牌返回 403） | `claim`、`heartbeat`、`release`、`takeover`；申请/接管成功时在响应正文交付仅保存于客户端内存的控制凭据 |
| `/api/v1/frame/main.jpg` | GET | 控制或只读 | 相机预览 |
| `/api/v1/frame/stack.jpg` | GET | 控制或只读 | 实时叠加预览 |
| `/api/v1/frame/guide.jpg` | GET | 仅活动控制端 | 导星预览；观看端与未获租约的资格端返回 403 |
| `/api/v1/files` | GET | 仅控制 | 列出 Host 拍摄与录像文件，支持 `scope`、`offset`、`limit`、`q` |
| `/api/v1/files/{id}/preview?frame=N` | GET | 仅活动控制端 | 返回 Host 渲染的 JPEG 预览帧与 `X-Indigo-Frame-Count`，支持 JPEG/PNG/FITS/SER/PSER/MP4（另支持 WebP），不返回原片 |
| `/api/v1/files/{id}/ticket` | POST | 仅活动控制端 | 为浏览器锚点下载签发绑定会话、文件、授权代次的一次性 60 秒票据 |
| `/api/v1/files/{id}` | GET | 仅活动控制端或有效一次性票据 | 下载 Host 文件。`id` 为不透明文件标识，不接受路径；长期控制凭据不进入 URL |
| `/api/v1/files/import` | POST | 仅控制 | 将 Client 媒体流式导入 Host 受管媒体目录；要求 `application/octet-stream` 与 `Content-Length` |
| `/api/v1/focus/preview?sequence=&target=&x=&y=&w=&h=` | GET | 仅活动控制端 | 对指定序号主画面 ROI 调用 Host Rust `planetary_stack` 的焦点测量，返回 `detail`、`brightness`、`issue`；能力 `camera.preview.focus` |
| `/api/v1/star-map/fov` | POST | 仅活动控制端 | 同源 `application/json`（上限 8,192 字符）调用 Rust `observatory_domain` 的 `optics.computeFov`；请求 `EYEPIECE` 或 `SENSOR`，返回 `{ok,value}`。旧 Host 无此端点时客户端显示不可用 |
| `/api/v1/command` | POST | 仅控制 | 远程控制命令 |

页面每秒轮询状态，仅当帧序号变化时重新获取图片。页面使用退避重连。服务端没有要求持久 WebSocket，因此控制端离开、锁屏或网络短时中断不会结束 Host 会话。

当前协议版本为 `2`。状态中的 `protocol.capabilities` 列出 Host 已实现的能力，Client 必须依据能力显示操作入口；本轮新增或使用的门控能力包括 `files.preview`、`camera.preview.focus`、`solar.roi` 和 `camera.virtualObservation`。`star-map/fov` 未设置独立能力名，按活动控制权、同源请求和端点可用性处理。未知能力或客户端版本低于 `minimumClientVersion` 时，Client 显示受限说明，不推断功能可用。活动控制端状态包含设备设置投影；旧 Host 未返回该投影或能力时，客户端隐藏或禁用对应写操作。

控制命令必须包含长度 8～96 的 `commandId`，并使用范围内的字符 `[A-Za-z0-9._:-]`。命令只接受 `Content-Type: application/json`，并必须携带当前活动控制凭据 `X-Indigo-Control`。浏览器携带 `Origin` 时，Host 要求它与当前局域网地址同源。幂等缓存按会话、授权代次和 `commandId` 隔离：相同请求重复提交时返回首次结果，并由响应头 `X-Indigo-Command-Replayed: true` 标明；同一 `commandId` 携带不同请求内容时返回 409 拒绝。接管、释放或租约到期后旧代次缓存不可再用，避免网络超时后重复曝光或转轴。

服务优先使用 `37821`，端口占用时依次尝试至 `37830`。访问地址由当前 Wi-Fi 或以太网 IPv4 地址生成。微信等外部扫码工具缺少可验证的本地 HTTPS App Link，日常连接应从靛空台 App 启动扫描；二维码仍使用 Host 当前控制链接。

## 控制范围

- 主相机：曝光、增益、偏置、预览暂停、单张拍摄、长曝光、Binning、ROI、像素格式、读数模式、原生读数模式、USB 带宽、自动拉伸、LP750、自动曝光、白平衡、制冷、目标温度、降温/回温、停止曲线、环境加热与风扇。
- 设备：扫描/连接/断开主相机、导星相机、滤镜轮、调焦器、平场罩、旋转器、电源盒和赤道仪；保存主相机、调焦器和平场罩的设备默认设置。
- 录像：开始/停止录像、录像格式（SER/PSER/MP4/FITS）和帧数/时长限制，Host 回传活动状态、完成中状态、帧数、时长和字节数。
- 拍摄元数据：目标名称、校准帧类型（LIGHT/BIAS/DARK/FLAT）和拍摄格式（JPG/FITS）。
- 调焦器：相对移动、绝对移动、停止，以及位置、温度、步长和范围遥测。
- 拍摄预览与对焦：共享预览工具、对焦辅助区域选择与读数（Host `/api/v1/focus/preview` 经 Rust `planetary_stack`）、太阳 ROI 推荐（`solarRoi.recommend`）、虚拟观测启停、极轴误差预设与步进、星点显示、模拟解算失败和 Dec 回差设置。对焦辅助只辅助手动比较，不驱动自动对焦。
- 星图与视场：共享视场表单、星图时间、叠加层显示与锁定、手机跟随和平台服务。FOV 由 Rust `optics.computeFov` 计算；Android 本机经 JNI，Android 远程与 Web 经 `POST /api/v1/star-map/fov`，Host 要求活动控制、同源 JSON 和请求上限。Android 远程接入方向传感器适配器和会话相机光学几何。
- 赤道仪：连接/断开/取消、传输方式、协议、网络地址与端口、SynScan 配置、USB/蓝牙设备与波特率、访问模式、读取/同步台址与时间、GOTO、SYNC、精度 GOTO、全局 STOP、回零、跟踪开关与速率、摆速、按住式人工移动和 RA 极轴转动，以及坐标、运动状态、台址和能力遥测。
- 太阳线扫：单向试验、赤道仪运动测试、解析居中、狭缝模式、手动试验准备与录制、Host 侧手动试验重建（按 Host 文件标识选择源 SER 与物理平场，输出参数随命令提交）、自动往复扫描、停止/取消硬件，以及扫描、狭缝、标定试验、手动移动租约和重建结果遥测。
- 导星：曝光启停、自动与手动选星、开始/停止导星、开始/清除校准、曝光、增益、像素格式、读出模式、设备原生读出模式、校准步数/距离/脉宽/导星速率/回差、RA/Dec 算法、激进度、最小移动量、滤波参数、多星和方向反向。
- 极轴采样：按曝光、焦距、像元尺寸、搜索半径、盲解回退和是否使用 Host 架台坐标提示请求 Host 拍摄并 ASTAP 解算；Host 返回解算结果、采集时刻、原图与预览尺寸、WCS 几何字段和短期小预览文件。
- 序列：简单序列目标、坐标、曝光、增益、滤镜、数量和启用状态，高级 NINA JSON 文档，Host 模板库的保存与读取，开始、暂停、继续、停止，以及重启确认。
- 实时叠加：开始或暂停实时叠加，读取累计帧数、接纳/拒绝/丢帧、星点数、RMS、旋转角和预览。
- 配件：滤镜轮换位与复位；平场罩开合与停止、校准亮度与关灯；旋转器绝对/相对角度、回零和停止；电源盒 DC/USB 输出、USB 总开关、除露加热开关/模式/功率和接口自定义名称。
- 设备设置：活动控制端可读取并保存 Host 主相机默认设置/读出模式/像素格式/增益/偏置/overscan、调焦器步进与回差、平场罩角度和亮度、旋转器参数、电源盒输出与接口名称；旋转器分步保存并逐项回读，失败、换机、断开或撤权时以 `PARTIAL`/`READBACK` 提示已应用字段与当前读回；USB 授权等系统操作留在 Host。
- 文件：按类别与关键词列出 Host 文件；授权预览接口按帧读取显示 JPEG，原片下载另取一次性票据；可从 Client 导入媒体到 Host；单文件查看器可删除或重命名 Host 文件；可列出 Host 回收站条目并按 ID 恢复或永久删除。Android 可在平台槽位和控制权成立时下载授权副本做本地编辑或 SER/PSER 后期叠加，编辑限定 JPG/JPEG/PNG/FIT/FITS；Web 不提供这两个槽位。

计算边界：设备采集、导星、叠加、极轴、解析、太阳线扫、重建、预览渲染、对焦读数与远程星图 FOV 均由 Host 或 Rust 执行；Android 本机的对焦和 FOV 走同一 Rust 的 JNI，Web 不编译 Rust Wasm。Android 远程后期叠加和编辑仅在平台槽位和控制权成立时下载授权副本并复用本机原生路径；结果在页内复用 `PlayerScreen`，Web 不显示对应入口。

Android 共享远程工作区和浏览器的赤道仪点动均请求 1.2 秒运动租约，续租间隔设为 400 ms。太阳线扫手动移动的 Host 租约为 1.5 秒。松手、移出、切页或失焦时客户端请求停止。断线时由 Host 独立检查租约到期。实际停机时间仍需用真实架台测量。

旧版 Android 远程界面也采用 1.2 秒赤道仪运动租约和 400 ms 续租间隔。传输超时重试沿用原命令标识，Host 通过幂等缓存避免重复执行曝光、转轴和序列启动。

## 安全和网络

- 每次启动生成独立控制令牌与只读令牌。
- 令牌通过一次性链接交换为 `HttpOnly`、`SameSite=Strict` Cookie。
- 身份 Cookie 使用 Host 启动后随机生成的会话标识。会话静默 30 分钟后删除，在线数量使用独立的 15 秒活动窗口。
- 控制命令只接受同源 JSON POST。服务未开放跨域请求。
- 控制角色与活动控制权分离。扫码只取得申请资格，显式 `claim` 才占用 30 秒租约；控制实例凭据只保存在内存中，以 `X-Indigo-Control` 提交并在主线程执行前复验授权代次。`release`、`takeover`、超时、Host 服务停止或本机 `revokeRemoteControl()` 均使旧凭据和旧代次失效并停止旧端手动运动租约。
- 观看端与未获租约的控制资格会话只接收公开白名单状态、主画面和实时叠加；状态响应不包含原始会话 ID、控制凭据、设备序列号、精确台址、热点与内网地址、设备列表、任务目标与模板、设备设置投影、导星细节或导星画面、解算与太阳线扫诊断。授权文件预览、对焦预览和 `POST /api/v1/star-map/fov` 仅活动控制端可访问；预览在渲染前后复验控制权并返回 JPEG 帧，FOV 端点还校验同源 `application/json` 与 8,192 字符上限。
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
- 没有在线客户端时不编码远程 JPEG。
- 远程 JPEG 使用现有 Rust 流式编码器。
- 图片发送上限随系统热状态下降。严重、临界和紧急热状态分别降至 1.0、0.4、0.2 FPS。
- 设置页显示电池、外接供电、热状态和后台限制。首次启动远程会话会请求 Android 电池优化豁免，用户拒绝后仍可在设置页重新申请。

## 验收边界

受审代码 `b56db85` 的本轮自动化、模拟器与 S22/Web 分项验收已完成；以下为独立现场验收边界，S22/Web 结果不替代这些真实器材与长时证据。

1. Host 息屏运行 6～8 小时，相机、导星、序列和网络服务不中断。
2. USB 相机与供电 Hub 并发运行，手机保持供电。
3. Control Client 断网、接电话、锁屏和重新连接后恢复当前任务状态。
4. 人工移动期间断网，Host 在租约到期后停止对应运动。
5. LocalOnlyHotspot 在多品牌客户端上可访问，热点停止后服务可重新使用现有局域网。
6. 10～20 个只读客户端连续观看时，图像发送不阻塞采集、导星或文件写入。
7. Android 16 及 Samsung 后台管理下，前台服务、唤醒锁和热点不会因休眠被结束时移除。

### 2026-12-19 历史验证

- `app:testDebugUnitTest` 共 2092 项通过，0 失败；`remote-shared:testDebugUnitTest` 4 项通过。远程协议与 HTTP 测试覆盖显式申请/心跳/释放/接管、同 Cookie 多标签实例隔离、旧凭据与授权代次失效、同命令 ID 不同请求拒绝、观看端字段裁剪、导星通道判权、文件权限和一次性下载票据。
- `remote-shared:wasmJsBrowserDistribution` 与 `Build.ps1 -NonCommercial` 通过。`bin/Installer/IndigoObservatory_android.apk` 为 69,258,484 字节，内含 7 个 Web 资源；应用 Wasm 为 `555e7a8672bccc77a8be.wasm`，Skiko Wasm 为 `bccfa839aa4b38489c76.wasm`。
- 模拟 Host + 无头 Chromium（与 Host 相同的严格 CSP）通过：控制链接首次打开保持被动且轮询不申请；点击“申请控制”后取得实例凭据；同浏览器上下文第二标签共享 Cookie 但申请被 409 拒绝；显式“接管控制”推进代次并使旧标签失效；新控制端通过共享 UI 完成增益步进、赤道仪手动移动 `start/renew/stop`、单张拍摄、一次性票据下载 `M42.fit`；释放后等待标签不自动夺回；移动端只读页不提供控制按钮。
- Android API 34 x86_64 模拟器仪器测试通过：APK 资产扫描、Host 静态服务、Cookie 握手、显式申请、OkHttp 状态轮询、BitmapFactory 预览 JPEG 解码与 `gain.set` 命令回传。
- S22 与 vivo 已在上一版本验证局域网握手、控制权获取、主相机识别和序列状态同步。后续版本的真机记录见[验证文档](remote-client/05-validation.md)。

当前 S22 / Android 16 / One UI 8 已通过以下短时验证。

- 现有局域网模式息屏 50 秒，连续 5 次 HTTP 健康检查均成功。
- LocalOnlyHotspot 与现有 Wi-Fi STA 并发运行，`swlan0` 保持 `10.236.26.37`，息屏 50 秒后的 HTTP 健康检查保持成功。
- 控制与只读令牌角色隔离、401/403 响应、页面轮询和 Playwright 浏览器无脚本错误已验证。
- 上述短时验证不替代 6～8 小时连续运行和真实 USB 相机验收。
