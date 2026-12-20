# 共享远程协议与离线 Web 部署

[研究索引](README.md) · Host 是协议、权限、任务和计算的权威服务；Android 远程与 Web 远程共用共享协议和工作区页面，验证范围见[验证顺序](05-validation.md)。

## 协议入口与共用边界

| 接口/能力 | Host 执行与权限 | 客户端行为 |
|---|---|---|
| `GET /session` | 交换 `HttpOnly`、`SameSite=Strict` 会话 Cookie | Android 保留链接解析和私网约束；Web 同源导航，业务代码不读取 Cookie 或扫码令牌 |
| `GET /api/v1/state` | 返回版本、角色、控制状态、能力、设备和任务快照；按会话权限裁剪 | 先核对身份、版本、能力与授权；远程映射到 `ObservatorySessionUi`，共享页不直接读 HTTP/JSON |
| `POST /api/v1/control` | `claim`、`heartbeat`、`release`、`takeover` 管理唯一活动控制席位；返回内存凭据或控制状态 | 显式申请/释放/接管；状态轮询不申请、不续租；凭据只保存在当前实例内存 |
| `POST /api/v1/command` | 校验会话、实例凭据、活动控制权、授权代次、命令 ID、来源和正文大小；同 ID 不同请求返回 409 | 命令携带会话上下文和 `commandId`，同代次内可安全重试；业务失败可能以 HTTP 200 + `ok=false` 返回 |
| `GET /api/v1/frame/{kind}.jpg` | `main`、`stack` 对有效会话开放，`guide` 仅活动控制端；以帧号做 ETag | 按序号接收并丢弃迟到帧；切换 Host 或会话时清空帧与缓存 |
| `GET /api/v1/files`、`POST /api/v1/files/{id}/ticket`、`GET /api/v1/files/{id}` | 文件列表/原片下载要求活动控制端；浏览器一次性票据绑定会话、文件、授权代次和 60 秒期限 | Android 使用平台存储/文件适配；Web 使用浏览器下载/上传；不使用本地路径定位 Host 文件 |
| `GET /api/v1/files/{id}/preview?frame=N` | 仅活动控制端且 Host 声明 `files.preview`；`frame` 为从 0 开始且小于返回帧数的整数，缺失、非整数、重复或负数返回 400；返回显示尺寸 JPEG 帧和 `X-Indigo-Frame-Count`，覆盖 JPEG、PNG、FITS、SER、PSER、MP4（另支持 WebP） | 共享媒体详情/播放器消费授权预览帧；原片下载走独立票据；旧 Host 缺少能力时仅对受限大小静态图片回退字节预览；FITS 序列目录不作为单文件预览、解析或编辑 |
| `GET /api/v1/focus/preview` | 仅活动控制端；按已下发主画面序号和 ROI 解码并调用 Rust `planetary_stack` 焦点测量；能力 `camera.preview.focus` | 共享拍摄/对焦辅助显示 Host 读数；旧 Host 无能力时显示不可用；Web 不本地测量 |
| `POST /api/v1/star-map/fov` | 仅活动控制端；同源 `application/json`，正文上限 8,192 字符。无 `operation` 时调用 Rust `observatory_domain` 的 `optics.computeFov`；`operation:"sensorAngle"` 时调用 `optics.computeSensorAngle` 处理旋转器角度映射、误差和校准 | Android 本机不经此端点，走 JNI；Android 远程与 Web 请求 Host；Web 无本地 Rust FOV 或旋转器角度回退，旧 Host 不支持 `sensorAngle` 时控件不可用 |
| 设备设置投影 | 活动控制端快照按能力返回可读写设备字段；Host 逐命令校验控制权、设备身份和保存结果 | 共享 `ObservatoryEquipmentSettingsPage` 通过 `RemoteEquipmentSettingsHost` 投影和保存；旋转器分步读回，观看端不返回设置 |
| 远程序列与任务 | 序列、叠加、导星、极轴、太阳、解析和设备命令由 Host 执行；序列修订按 `expectedRevision` 校验 | 共享页面提交草稿/高级树/命令；远程确认绑定控制代次、修订和草稿，旧确认在变化后失效；本地执行不重复计算 |

协议保留版本 2 和现有能力协商。旧 Host 缺少新能力时，共享页显示“不支持/不可用”或走已有降级路径，不把旧端行为描述为与当前端完全等价。普通 FIT/FITS 文件保留授权预览、下载、解析和平台编辑入口；FITS 序列目录在共享媒体页以 `scope=fits-sequence` 虚拟条目展示；批量分享、导出和移入回收站由 Android 本机平台槽位提供，远程协议不定义批量归档接口。远程控制凭据、Cookie、扫码令牌、精确观测地点、设备序列号和文件绝对路径不进入业务日志或公开页面。

调速能力由活动控制权、Host 状态中的 `mount.rate` 与手动移动能力共同决定；共享拍摄页和星图页据此设置 `canSetSlewRate`，能力缺失时仅显示当前静态速度读数，保留方向点动与松手停止。Host 继续校验活动控制权限和设备写入条件。

客户端本地状态不进入远程协议：简单序列的新增或编辑草稿保存在当前会话，连接离线时只显示保留提示，Host 修订或基线草稿变化会使旧草稿失效；手机姿态只用于客户端浏览跟随，不生成指向源，也不影响 Host 光路验证；地点与时间表单使用内联 `MountSiteTimePanel`，读取、应用、取消、系统返回和 Escape 都保留在共享组合中。

## 共享导航与会话接入

- **Android 本机**：`ObservatoryShell`/`CameraScreen` 组织本机页面与本地 Host；`AndroidObservatorySession`、`AndroidCapturePageAdapter`、`AndroidSequenceWorkspace` 等把 `CameraViewModel`/设备模块映射为共享状态和动作。
- **Android 远程**：`MainActivity` 经 `SharedRemoteWorkspace`/`RemoteWorkspaceApp` 进入同一共享页面；`RemoteWorkspaceController` 负责轮询、命令、票据下载、帧订阅和手动运动租约，`ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 提供 Android WebView、方向传感器和会话相机几何适配。
- **Web 远程**：Compose Wasm 入口与 Android 远程使用同一共享页面和协议模型；浏览器适配负责同源 Cookie、下载/上传和 iframe 星图。`StarMapPlatform.wasmJs` 的方向传感器、在线巡天和影像缓存能力均为 false，`computeSensorAngleWithLocalRust` 返回 `null`；FOV、旋转器角度、对焦、解析、导星、叠加等计算经 Host 接口完成。Web 共享目标库与媒体页可用，编辑、后期叠加、批量归档和本地缓存槽位不提供。

## 离线 Web 构建与分发

1. `:remote-shared:wasmJsBrowserDistribution` 生成生产 Web 分发目录；文件清单和校验值以当次构建结果为准。
2. `:app:prepareRemoteWebAssets` 把生产文件复制到 APK 的 `assets/remote/compiled/`；Host `RemoteHttpServer` 优先提供这些静态文件，旧 `app/src/main/assets/remote/index.html` 只作分发文件缺失时的回退。
3. Host 按白名单提供 JS、Wasm、字体、图片和样式，设置正确 MIME、缓存和 CSP，`/api/v1` 动态响应保持同源会话/权限校验。资源分发不触发控制租约。
4. 浏览器的同源判断、Cookie 域和 CSP 变更需重新验证。局域网纯 HTTP 不提供传输保密，禁止直接暴露到公网；热点控制网络与公开出口应保持隔离。

## 工具链与浏览器约束

- 工程使用 Kotlin 2.2.21、Compose Multiplatform 1.9.3、Gradle 8.7、AGP 8.6.0、compileSdk 35；具体以构建文件为准。
- Kotlin/Wasm 使用 Compose Web/Skiko 运行时。浏览器需支持 WasmGC；Chromium、Safari 18.2+、触摸、软键盘和离线资源结果由对应现场验收记录。
- `StarMapPlatform.wasmJs` 不提供手机方向传感器、在线巡天和本地影像缓存。Android 远程通过 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 接入方向传感器与 WebView，Android 本机保留本机 WebView/星图实现；浏览器使用同源 iframe 宿主。
- 浏览器不编译 Rust Wasm，也不在 JS/Kotlin 侧复制 FOV、旋转器角度、对焦、解析、导星、叠加或太阳重建算法。编辑与后期叠加在缺少平台槽位时隐藏；Android 远程槽位受控制权和授权副本约束。Host 对非法预览帧参数返回 400，客户端按 Host 返回的帧数范围请求。
- 生产 Wasm 资源只由 Host 白名单静态路由提供，CSP、同源、缓存和 `index.html` 回退边界见前述部署步骤；已确认的 `9e59a3f1035a476733ad.wasm` 与严格 CSP 13/13 组结果见[验证顺序](05-validation.md)。
