# Host 观测计算与 Client 后期修图

[研究索引](README.md) · 观测与科学计算由 Host 的 Rust 模块执行；客户端负责共享业务界面、会话状态、平台适配和可选的本机修图/后期叠加。

## 执行位置

| 任务 | 执行位置 | 三端差异 |
|---|---|---|
| 相机采集、曝光/增益/制冷、录制、设备安全闭环 | Host | Android 本机由同机 Host/设备模块执行；Android 远程与 Web 通过命令和状态接口控制，Host 保留设备互斥 |
| 导星采样、选星、滤波、校准、脉冲与状态统计 | Host | Android 本机经 JNI/Rust；远程页面只提交设置和命令、显示 Host 遥测；Web 不执行本地算法 |
| 序列调度、重试、恢复、模板持久化和运行准备 | Host | Android 本机 `SequenceRuntime` 执行；远程与 Web 只编辑草稿/高级树并提交 Host；本地高级树编辑由 `SequenceEditorDocument` 维护草稿 |
| 序列遥测、自动对焦进度与高度曲线 | Host 的序列运行时、自动对焦任务和观测计算 | Host 状态发布顶层 `autofocus` 进度、序列历史 `autofocus` 与 `altitudeCurve`，`sequence.altitude.get` 由 Host 计算目标高度曲线。共享客户端只解析、映射和展示；旧 Host 缺字段保持 null、空或不可用，不合成运行或成功。 |
| 实时叠加、离线叠加、校准、ROI/背景处理 | Host | Android 本机可调用本机 Rust；Android 远程经 Host 控制或可选 Android 槽位下载副本处理；Web 只消费 Host 结果 |
| 远程预览与公开 Live 编码 | Host 的 Rust 流式 JPEG 编码器、帧缓存、`RemoteFrameEncodingPolicy` 与 `RemoteLiveBroadcast` | Host 按 5 秒帧需求和活动 Live 观众决定编码，同通道单在途并共享来源缓存；Live 默认约 1 FPS，热状态升高时降频或暂停。会话、公开白名单与带宽控制由 Host 持有。 |
| 解析、极轴采样与误差、太阳试扫与重建 | Host | Android 本机调用本机解算/MJSol'Ex/Rust；Android 远程与 Web 经 Host 任务和结果接口；Web 不编译 Rust Wasm |
| 相机环境与虚拟观测 | Host 的相机驱动投影、真实环境控制能力与虚拟观测硬件 | Host 返回真实支持的加热器/风扇通道、当前值和最大档位，客户端只显示与限幅下发；只读、无控制权或无能力时不可写。虚拟观测入口由共享拍摄菜单提供，实际模拟硬件与任务由 Host 执行。 |
| 共享目标库 | Android 本机使用 `AssetDeepSkyCatalog`，远程/Web 使用共享默认目标目录；不执行数值观测算法 | 三端共用 `ObservatoryTargetLibraryPage`，目录选择、加入序列与返回动作按会话能力绑定；输入星表不改变 Hand-eye、FOV 或指向计算 |
| 星图 FOV | Host 的 Rust `observatory_domain` `optics.computeFov` | Android 本机经 JNI；Android 远程与 Web 经 Host `POST /api/v1/star-map/fov`；Web 不编译 Rust Wasm；旧 Host 或无效几何按不支持/错误显示 |
| 旋转器角度映射、误差与校准 | Host 的 Rust `observatory_domain` `optics.computeSensorAngle` | Android 本机经 JNI；Android 远程与 Web 经 Host `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"`；Web 无本地 Rust 回退，旧 Host 不支持时控件不可用 |
| 焦点测量与对焦辅助 | Host 的 Rust `planetary_stack` | Android 本机 `FocusMeter`/本机 JNI；Android 远程与 Web 经 Host `GET /api/v1/focus/preview`，受 `camera.preview.focus` 门控 |
| 主相机推镜与观测地点 | Host（远程/Web）或本机 Host 模块（Android 本机） | Android 本机使用本机参考/测量与指向服务；Android 远程/Web 的主相机推镜经 Host 当前帧解析并显示 Host 结果；辅助相机推镜在远程/Web 明确不支持；Host 观测地点与客户端本地手动观测地点分开管理 |
| 授权预览、文件列表、下载与导入上传 | Host | 预览帧由 Host `/api/v1/files/{id}/preview?frame=N` 生成并受控制权和 `files.preview` 门控；原片经一次性票据；Android 远程在 `files.import` 成立时流式导入所选媒体，Web 使用浏览器上传；客户端不直接读取 Host 文件系统 |
| 已授权副本的后期编辑与叠加 | 有能力的 Client | Android 本机复用本机编辑/叠加；Android 远程只有槽位+控制权+授权副本时可用；Web 无编辑/叠加槽位，仅提供预览、播放、下载和上传 |

## Host 独占边界

- Host 持有设备所有权、任务执行、设备仲裁、权限校验、文件持久化、帧需求与编码策略、公开 Live 会话和所有观测科学计算，包括 FOV 与旋转器角度映射/校准。客户端断线或被杀进程不会导致 Host 重启已接受任务或迁移计算。
- 观看端接收公开白名单状态、允许的主画面/实时叠加；导星画面、设备标识、精确观测地点、模板、私有诊断、文件列表、原片下载和序列私有遥测默认只向活动控制端开放。独立公开 Live 只接收 Host 明确公开的来源与白名单字段。页面只读门控与 Host 授权同时存在，Host 仍执行最终判定。
- 旧 Host 缺少预览、对焦、FOV、设备设置投影、环境控制、序列遥测或其他能力时，共享页面按能力显示不可用、空值或使用受限兼容路径，不把旧 Host 的表现计为当前全部能力等价。客户端低于 `minimumClientVersion` 时显示版本受限提示。

## 星图、推镜与观测地点

- **星图 FOV。** `optics.computeFov` 在 Host Rust `observatory_domain` 中计算并拒绝无效几何。Android 本机经 JNI，Android 远程与 Web 通过同源 `POST /api/v1/star-map/fov` 请求 Host。Web 的 `StarMapPlatform.wasmJs` 不提供方向传感器、在线巡天和本地影像缓存，也没有 JS 数值 FOV 兜底。
- **旋转器角度校准。** 传感器角映射、误差、校准和机械角换算由 Host Rust `observatory_domain` 的 `optics.computeSensorAngle` 执行，原 Kotlin `SensorAngleCalibration` 计算实现已移除。共享 `SensorAngleRuntime.kt` 与 `rememberSensorAngleUiResult` 只组装输入和显示结果；Android 本机经 JNI 调用同一 Rust，Android 远程与 Web 通过 `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"` 调用 Host Rust。`wasmJsMain` 的本地实现返回 `null`。远端会话、Host 连接或控制权变化会清空旧角度结果，旧 Host 不支持该操作时控件不可用。
- **星图宿主。** Android 使用 WebView，Web 使用同源 iframe。目标、视场表单、时间、叠加层锁定和按下/松开状态由共享 `StarMapPage`/`ObservatoryStarMapScreen` 管理；Android 远程通过 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 接入手机方向传感器。手机姿态只更新浏览相机，不作为镜筒、相机或光路指向来源；样本超过 1 秒或拖动后暂停跟随，未验证光路不可启用架台跟随。
- **目标库与媒体。** 目标库使用共享 `ObservatoryTargetLibraryPage`，本机、远程工作区和星图内目标选择复用同一页面；Android 本机提供本机星表和定位排序，远程/Web 使用共享默认目标目录并读取会话选中目标。媒体列表、详情、播放和只读门控同样共享；Android 本机通过 `AndroidMediaWorkspace`/`LocalMediaDetailAdapter` 接入本机文件、编辑和 `MediaBatchViewModel`，旧 `MediaFileBrowser` 与 `MediaBatchActions` 已移除。编辑只对非目录的 JPG/JPEG/PNG/FIT/FITS 开放，本地 `onLocalEdit` 槽位可编辑 JPG，FTS 只经 Host 帧预览。FITS 序列目录 `scope=fits-sequence` 是虚拟条目，只保留目录级入口，平台能力决定复核帧、叠加与批量操作是否显示；远程使用 Host 授权预览帧和一次性票据，Web 不提供本地编辑/后期叠加。
- **序列草稿与地点时间。** 远程简单序列的新增或编辑草稿由共享 `ObservatorySequenceScreen` 保存为会话本地状态，`pendingSimpleEdit` 分离 Host 修订、基线草稿和用户编辑；离线只显示保留提示，不隐式上传，也不涉及新的 Host 计算。三端地点与时间使用内联 `MountSiteTimePanel`，保留读取、应用、取消、系统返回、Escape 和能力门控，主要排除 Compose Web 关闭模态层后的主语义 Owner 问题。
- **推镜。** 共享 `ObservatoryMainCameraPushToScreen` 承载任务页、结果卡、阻断原因和设置。Android 本机 `MainCameraPushToScreen` 提供本机参考目录、指向测量和本机设置；Android 远程与 Web 通过 `RemoteMainCameraPushToScreen` 请求 Host 当前帧解析，并按请求/序列标识匹配结果。辅助相机推镜在远程/Web 使用 `ObservatoryUnsupportedPushToScreen` 明确显示不支持。
- **观测地点。** `ObserverSiteDialog` 是共享输入/确认界面。Android 本机通过 `ObserverSitePlatform`/`PhoneSiteProvider` 提供手机定位和本机观测地点；Android 远程与 Web 使用 `StarMapPlatformSiteStore` 保存客户端手动观测地点，`supportsPhoneLocation=false`。`mountSite` 和架台位置读写需单独授权，观看端默认不接收精确 Host 观测地点；客户端本地观测地点不当作 Host 观测地点写入。

## 序列遥测、相机环境与可靠传输

- **自动对焦与高度遥测。** Host 在状态顶层发布 `autofocus` 进度对象，包括阶段、采样点、基线、拟合、目标、验证、已采样/计划位置、回位状态、问题代码与说明。序列状态同时携带历史 `autofocus` 与 Host 计算的 `altitudeCurve`，`sequence.altitude.get` 按 Host 观测地点和目标坐标返回高度曲线。共享 `RemoteProtocol` 解析字段并丢弃无效值，`RemoteObservatorySession` 将有效结果映射到 `ObservatorySequenceUi.autofocus`、`autofocusProgress` 与 `altitudeCurve`，`ObservatorySequenceScreen` 在序列工作区实际显示。旧 Host 缺失字段时保持 null、空或不可用，不合成 `IDLE`、`COMPLETE` 或运行成功。
- **遥测权限与回调校验。** 自动对焦进度、历史与高度遥测只投影给活动控制端。观看端、断线、重连、会话或控制代次切换、撤权和 Host 更换后清空旧遥测。只读高度按钮要求 `canControl` 且序列能力成立，树内按钮继续受 `actions.enabled` 门控。高度与高级树读取响应在写入页面前复核请求令牌、会话、控制代次、修订、模式、坐标、支持能力与当前可接受状态；高级目标加入在取得文档后、写入前重新复核。
- **相机环境与虚拟观测。** Host 从真实相机驱动能力投影加热器、风扇是否支持、当前档位和最大档位。共享 `CameraEnvironmentCard` 隐藏不支持的通道，滑块按真实最大档位限幅，动作适配器在发送前复核 `canControl`、`camera.environment`、通道支持与档位上限。只读、无控制权或能力缺失时不可写。共享拍摄菜单提供虚拟观测启动入口，按控制权、`camera.virtualObservation` 与忙碌状态门控，实际模拟硬件由 Host 运行。
- **帧需求与热策略。** Host 对直接帧请求记录 5 秒需求。共享客户端仅在预览可见且页面位于前台时请求图像，无历史帧时允许 `frameSeq=0` 启动首帧，之后每 2 秒用最后已解码序号发出条件请求续期，`If-None-Match` 命中 304 时不重复解码。切页、后台、断线、Host 切换或撤权取消请求并清理旧预览。Host 同一通道最多一个在途编码，同一来源缓存由预览与 Live 共用；帧序号单调，迟到旧帧不覆盖新帧。预览编码间隔正常为 500 ms，热状态 3/4/5 及以上分别降为 1 秒、2.5 秒和 5 秒；Live 默认约 1 FPS，热状态 3 降为每 2 秒一帧，4 及以上暂停 Live 编码。
- **公开 Live 计算边界。** Host 的 `RemoteLiveBroadcast` 管理观看会话、广播代号、来源模式、白名单和暂停/继续/换码/停止状态。`/live` 使用独立 `indigo_live` 会话，客户端只读取 Host 已编码的公开 JPEG 与白名单状态，不参与设备控制或私有任务计算。历史 Final10（提交 21bb802e）S22 Live 端到端 27 PASS 0 FAIL（本轮未重跑；`out/parity/s22-final10.log`），覆盖 20 并发、换码、暂停/恢复、停止与清理；真实望远镜与相机器材下的长时热降级、采集与写盘影响仍待现场验收。
- **客户端本地状态。** Android 远程媒体导入只负责经平台选择器读取并流式传输到 Host，导入后的媒体管理与后续计算由 Host 负责。Web `localStorage` 只保存白名单星图显示偏好，存储不可用时安全降级；该偏好不写入 Host 观测地点、任务或设备状态。

## 后期修图与资源边界

Android 本机和 Android 远程的后期叠加入口复用本机已有 Android/Rust 路径。远程槽位只在活动控制权、平台槽位和授权副本同时成立时启用，允许的编辑类型为 JPG/JPEG/PNG/FIT/FITS，后期叠加媒体入口限定 SER/PSER；下载副本进入独立任务缓存，离页、撤权、任务结束或失败时按生命周期清理。Web 没有客户端 Rust Wasm、编辑器槽位或后期叠加槽位，因此隐藏入口并保留预览/下载/上传。

若未来评估浏览器本地修图，需要先验证独立 Rust Wasm、数值精度、内存上限、Worker/取消和原片版本标识。不能把有损 JPEG 预览当作科学原片，也不能用浏览器本地计算替代 Host 观测任务。

## 计算与验证边界

- Rust 生产计算位于 `app/src/main/rust`：`observatory_domain`（含星图 FOV、序列模型/评估）、`planetary_stack`（焦点/亮度/画质）、`phd2_guiding`、`dwt_stack`、`solar_scan`/`mjsolex` 等。Android 经 JNI 调用，Host 远程接口在同机进程中调用。
- 验证范围、命令和退出条件见[验证顺序](05-validation.md)。最终代码 `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`，第三轮复审 `cr-20261221-150216-b1214b` 为 `completed`、`findings=[]`。本轮签名 Release 构建 `BUILD SUCCESSFUL in 9m 31s`，`remote-shared` 与 `app` JVM 测试通过，生产 Wasm 构建为 `49f8c4114284a83ae13a.wasm`（12,298,361 字节，SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`），严格 CSP Chromium 15/15，Playwright WebKit 26.0 smoke 2/2（`out/parity/mergeHorizon-webkit-smoke.log`），S22 正式包安装与浏览器远控验收 PASS（`out/parity/s22-final-browser.log`、`out/parity/s22-final-scan.log`），Android 模拟器最终通过（Extra 76/76、Star 15/15、Rest 117/117、Push 31/31，执行 239 次、唯一 238 项全部通过，0 失败、0 跳过、0 负状态码；`out/parity/mergeFinalHorizon-emulator-final-summary.txt`）。Windows Playwright WebKit 26.0 等同性边界保持单列，真实 iPhone、iPad Safari 18.2+ 仍属现场验收。
- 真机对焦读数、ROI 推荐、星图方向传感器、真实解析/极轴/太阳结果、调速硬件行为、真实器材 6～8 小时息屏、浏览器弱网内存以及真 iPhone/iPad Safari 18.2+ 仍需现场验收。
