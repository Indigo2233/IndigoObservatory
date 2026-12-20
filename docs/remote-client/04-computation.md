# Host 观测计算与 Client 后期修图

[研究索引](README.md) · 观测与科学计算由 Host 的 Rust 模块执行；客户端负责共享业务界面、会话状态、平台适配和可选的本机修图/后期叠加。

## 执行位置

| 任务 | 执行位置 | 三端差异 |
|---|---|---|
| 相机采集、曝光/增益/制冷、录制、设备安全闭环 | Host | Android 本机由同机 Host/设备模块执行；Android 远程与 Web 通过命令和状态接口控制，Host 保留设备互斥 |
| 导星采样、选星、滤波、校准、脉冲与状态统计 | Host | Android 本机经 JNI/Rust；远程页面只提交设置和命令、显示 Host 遥测；Web 不执行本地算法 |
| 序列调度、重试、恢复、模板持久化和运行准备 | Host | Android 本机 `SequenceRuntime` 执行；远程与 Web 只编辑草稿/高级树并提交 Host；本地高级树编辑由 `SequenceEditorDocument` 维护草稿 |
| 实时叠加、离线叠加、校准、ROI/背景处理 | Host | Android 本机可调用本机 Rust；Android 远程经 Host 控制或可选 Android 槽位下载副本处理；Web 只消费 Host 结果 |
| 解析、极轴采样与误差、太阳试扫与重建 | Host | Android 本机调用本机解算/MJSol'Ex/Rust；Android 远程与 Web 经 Host 任务和结果接口；Web 不编译 Rust Wasm |
| 共享目标库 | Android 本机使用 `AssetDeepSkyCatalog`，远程/Web 使用共享默认目标目录；不执行数值观测算法 | 三端共用 `ObservatoryTargetLibraryPage`，目录选择、加入序列与返回动作按会话能力绑定；输入星表不改变 Hand-eye、FOV 或指向计算 |
| 星图 FOV | Host 的 Rust `observatory_domain` `optics.computeFov` | Android 本机经 JNI；Android 远程与 Web 经 Host `POST /api/v1/star-map/fov`；Web 不编译 Rust Wasm；旧 Host 或无效几何按不支持/错误显示 |
| 旋转器角度映射、误差与校准 | Host 的 Rust `observatory_domain` `optics.computeSensorAngle` | Android 本机经 JNI；Android 远程与 Web 经 Host `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"`；Web 无本地 Rust 回退，旧 Host 不支持时控件不可用 |
| 焦点测量与对焦辅助 | Host 的 Rust `planetary_stack` | Android 本机 `FocusMeter`/本机 JNI；Android 远程与 Web 经 Host `GET /api/v1/focus/preview`，受 `camera.preview.focus` 门控 |
| 主相机推镜与观测地点 | Host（远程/Web）或本机 Host 模块（Android 本机） | Android 本机使用本机参考/测量与指向服务；Android 远程/Web 的主相机推镜经 Host 当前帧解析并显示 Host 结果；辅助相机推镜在远程/Web 明确不支持；Host 观测地点与客户端本地手动观测地点分开管理 |
| 授权预览、文件列表、下载与上传 | Host | 预览帧由 Host `/api/v1/files/{id}/preview?frame=N` 生成并受控制权和 `files.preview` 门控；原片经一次性票据；浏览器不直接读取 Host 文件系统 |
| 已授权副本的后期编辑与叠加 | 有能力的 Client | Android 本机复用本机编辑/叠加；Android 远程只有槽位+控制权+授权副本时可用；Web 无编辑/叠加槽位，仅提供预览、播放、下载和上传 |

## Host 独占边界

- Host 持有设备所有权、任务执行、设备仲裁、权限校验、文件持久化、预览帧生成和所有观测科学计算，包括 FOV 与旋转器角度映射/校准。客户端断线或被杀进程不会导致 Host 重启已接受任务或迁移计算。
- 观看端接收公开白名单状态、允许的主画面/实时叠加；导星画面、设备标识、精确观测地点、模板、私有诊断、文件列表和原片下载默认只向活动控制端开放。页面只读门控与 Host 授权同时存在，Host 仍执行最终判定。
- 旧 Host 缺少预览、对焦、FOV、设备设置投影或其他能力时，共享页面按能力显示不可用或使用受限兼容路径，不把旧 Host 的表现计为当前全部能力等价。

## 星图、推镜与观测地点

- **星图 FOV。** `optics.computeFov` 在 Host Rust `observatory_domain` 中计算并拒绝无效几何。Android 本机经 JNI，Android 远程与 Web 通过同源 `POST /api/v1/star-map/fov` 请求 Host。Web 的 `StarMapPlatform.wasmJs` 不提供方向传感器、在线巡天和本地影像缓存，也没有 JS 数值 FOV 兜底。
- **旋转器角度校准。** 传感器角映射、误差、校准和机械角换算由 Host Rust `observatory_domain` 的 `optics.computeSensorAngle` 执行，原 Kotlin `SensorAngleCalibration` 计算实现已移除。共享 `SensorAngleRuntime.kt` 与 `rememberSensorAngleUiResult` 只组装输入和显示结果；Android 本机经 JNI 调用同一 Rust，Android 远程与 Web 通过 `POST /api/v1/star-map/fov` 的 `operation:"sensorAngle"` 调用 Host Rust。`wasmJsMain` 的本地实现返回 `null`。远端会话、Host 连接或控制权变化会清空旧角度结果，旧 Host 不支持该操作时控件不可用。
- **星图宿主。** Android 使用 WebView，Web 使用同源 iframe。目标、视场表单、时间、叠加层锁定和按下/松开状态由共享 `StarMapPage`/`ObservatoryStarMapScreen` 管理；Android 远程通过 `ProvideAndroidStarMapPlatform` 与 `StarMapPhoneOrientation` 接入手机方向传感器。手机姿态只更新浏览相机，不作为镜筒、相机或光路指向来源；样本超过 1 秒或拖动后暂停跟随，未验证光路不可启用架台跟随。
- **目标库与媒体。** 目标库使用共享 `ObservatoryTargetLibraryPage`，本机、远程工作区和星图内目标选择复用同一页面；Android 本机提供本机星表和定位排序，远程/Web 使用共享默认目标目录并读取会话选中目标。媒体列表、详情、播放和只读门控同样共享；Android 本机通过 `AndroidMediaWorkspace`/`LocalMediaDetailAdapter` 接入本机文件、编辑和 `MediaBatchViewModel`，旧 `MediaFileBrowser` 与 `MediaBatchActions` 已移除。编辑只对非目录的 JPG/JPEG/PNG/FIT/FITS 开放，本地 `onLocalEdit` 槽位可编辑 JPG，FTS 只经 Host 帧预览。FITS 序列目录 `scope=fits-sequence` 是虚拟条目，只保留目录级入口，平台能力决定复核帧、叠加与批量操作是否显示；远程使用 Host 授权预览帧和一次性票据，Web 不提供本地编辑/后期叠加。
- **序列草稿与地点时间。** 远程简单序列的新增或编辑草稿由共享 `ObservatorySequenceScreen` 保存为会话本地状态，`pendingSimpleEdit` 分离 Host 修订、基线草稿和用户编辑；离线只显示保留提示，不隐式上传，也不涉及新的 Host 计算。三端地点与时间使用内联 `MountSiteTimePanel`，保留读取、应用、取消、系统返回、Escape 和能力门控，主要排除 Compose Web 关闭模态层后的主语义 Owner 问题。
- **推镜。** 共享 `ObservatoryMainCameraPushToScreen` 承载任务页、结果卡、阻断原因和设置。Android 本机 `MainCameraPushToScreen` 提供本机参考目录、指向测量和本机设置；Android 远程与 Web 通过 `RemoteMainCameraPushToScreen` 请求 Host 当前帧解析，并按请求/序列标识匹配结果。辅助相机推镜在远程/Web 使用 `ObservatoryUnsupportedPushToScreen` 明确显示不支持。
- **观测地点。** `ObserverSiteDialog` 是共享输入/确认界面。Android 本机通过 `ObserverSitePlatform`/`PhoneSiteProvider` 提供手机定位和本机观测地点；Android 远程与 Web 使用 `StarMapPlatformSiteStore` 保存客户端手动观测地点，`supportsPhoneLocation=false`。`mountSite` 和架台位置读写需单独授权，观看端默认不接收精确 Host 观测地点；客户端本地观测地点不当作 Host 观测地点写入。

## 后期修图与资源边界

Android 本机和 Android 远程的后期叠加入口复用本机已有 Android/Rust 路径。远程槽位只在活动控制权、平台槽位和授权副本同时成立时启用，允许的编辑类型为 JPG/JPEG/PNG/FIT/FITS，后期叠加媒体入口限定 SER/PSER；下载副本进入独立任务缓存，离页、撤权、任务结束或失败时按生命周期清理。Web 没有客户端 Rust Wasm、编辑器槽位或后期叠加槽位，因此隐藏入口并保留预览/下载/上传。

若未来评估浏览器本地修图，需要先验证独立 Rust Wasm、数值精度、内存上限、Worker/取消和原片版本标识。不能把有损 JPEG 预览当作科学原片，也不能用浏览器本地计算替代 Host 观测任务。

## 计算与验证边界

- Rust 生产计算位于 `app/src/main/rust`：`observatory_domain`（含星图 FOV、序列模型/评估）、`planetary_stack`（焦点/亮度/画质）、`phd2_guiding`、`dwt_stack`、`solar_scan`/`mjsolex` 等。Android 经 JNI 调用，Host 远程接口在同机进程中调用。
- 验证范围、命令和退出条件见[验证顺序](05-validation.md)；最终编译、JVM、生产 Wasm、Web、S22 与 Android 模拟器（235 次执行、去重 234 项全部通过）结果及复审 `findings=[]` 见该页。
- 真机对焦读数、ROI 推荐、星图方向传感器、真实解析/极轴/太阳结果、调速硬件行为和浏览器弱网内存仍需现场验收。
