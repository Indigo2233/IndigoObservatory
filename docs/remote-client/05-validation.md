# 验证顺序与退出条件

[研究索引](README.md) · 新旧版本分开记录。模拟 Host、模拟器与连接器材的真机是三种不同的验收环境。

## 合并后验收结果

2026-12-20 以 PR #50 合并提交 `9e0c2cb` 为基线，受审代码为 `b56db857be6f5014cb5d893ee9d7ab24ac476f89`（`review3.log` 无新发现，`review2.log` 已确认初审六项修复）。本轮已通过 Rust、应用/共享 JVM、API 34 x86_64 模拟器仪器、最终 Web 与 S22 最终包验收；Safari、真实器材长时运行、USB Hub 供电与整夜稳定性仍属独立现场验收。详细分项见下表及本文件后文。

### 2026-12-20 已取得的分项里程碑

| 项目 | 实际结果 | 覆盖范围与限制 |
|---|---|---|
| Rust `planetary_stack` | `out/parity/rust2.log`：17/17 通过，0 失败 | 覆盖焦点星点 HFD、预览亮度 16 位通道权重与上限、画质 ROI、取消等；只代表该 crate |
| Rust `observatory_domain` | `out/parity/domain1.log`：42/42 通过，0 失败 | 覆盖目镜真实视场/放大倍率、传感器 FOV 与 binning、无效几何拒绝等；只代表该 crate |
| JVM 测试（`emu6`/XML） | 应用 2175 项、共享 114 项通过，均 0 失败、0 错误、0 跳过 | 覆盖共享协议、状态、媒体、导航、设备设置、星图及 Android 业务与接线测试；不等同于浏览器或真机验收 |
| API 34 x86_64 仪器测试（`instrument3.log`、`instrument4.log`） | 15 项 + 117 项均通过（`OK (15 tests)`、`OK (117 tests)`），无跳过 | 星图面板 14 项、NINA 往返 1 项及 117 项界面/权限/任务仪器流程；`importAndExportDesktopSequence` 两次出现，去重后 131 项唯一，已确认导出。模拟器 APK 内嵌 Web 资源沿用此前产物，浏览器最终验收见下条 |
| S22 独立包（旧包，历史） | `v1.2.0-sequence` build 80；APK SHA-256 `986546F0A1DE3EA2D3C781E4266892C772D68CC5164A32A085B02EF363FD476E`；浏览器 Wasm `b50308c8275a411da63b.wasm` | 旧包在初审源码构建期间生成，早于 `review1` 六项修复。`out/parity/live6.log` 验证五个工作区、控制申请/释放、两次 JPEG 授权预览与返回、赤道仪详情返回和无未捕获页面错误；历史结果不代表复审后源码或最终 S22 包通过 |
| Chromium 业务组（旧包，历史） | `out/parity/webS22.log`：11/12 组通过 | 旧包 `media_frames` 失败，等待连续 `prev` 帧 98 超时；通过组为赤道仪、竖屏、拍摄面板、媒体上传、观测工具、序列叠加、极轴采样、导星叠加详情、高级序列、太阳重建和空闲重绘。该旧包结果保留为历史，不作为最终 Web 通过依据；当前最终 Web 见下行 |
| 最终 Web 验收（`webFinal.log`、`final-web-media_frames.log`） | `webFinal.log` 12/12 组通过；Wasm `7ea8690c9aca84cc90ec.wasm`；赤道仪与竖屏点动各 9/9 | Chromium 使用模拟 Host；`final-web-media_frames.log` 覆盖连续前后步进、长按释放停止、滑块、播放/暂停/续播、MP4 节拍、FITS 静帧、撤权停止并关闭播放器与返回；浏览器测试独立于模拟器 APK 内嵌 Web 资源 |
| S22 最终验收（`liveFinal.log`） | SM-S9010 独立测试包 `v1.2.0-sequence` build 80；APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05` | 包内 Wasm 与浏览器验证产物逐字节相同；可见 Chromium 与 S22 全通过：两次 JPEG 预览均为 HTTP 200、8,409 字节且播放器正常，赤道仪详情、返回、控制释放转只读及星图显式导航均重验通过 |
| `review1.log` / `review2.log` / `review3.log` | `review2.log` 在 `bffa2ab` 确认初审 6 项 findings 全部修复；`review3.log` 在 `b56db85` 无新发现 | 2 项 P1、4 项 P2；属于源码复审结论，不替代 S22、Web、浏览器或真机验收 |

`live6.log` 的旧包 S22 阶段已完成：二维码与会话验证、页面加载与共享工作区导航、控制申请与释放、Capture/Media/Equipment/Tools 工作区、赤道仪详情进入与返回、星图仅显式导航后渲染、控制释放后的只读提示。`parity-check.jpg` 连续打开两次，每次经真实 `GET /api/v1/files/{id}/preview?frame=0` 返回 HTTP 200 JPEG（8,409 字节，`X-Indigo-Frame-Count=1`），播放器可见且无错误；浏览器返回后再次验证两次预览 GET，随后完成赤道仪返回与只读提示检查。该结果属于旧包历史。

`instrument3.log` 在当前源码修复后的仪器分项中通过 15 项：`StarMapPanelInteractionTest` 14 项和 `SequencePortraitUsabilityTest.importAndExportDesktopSequence` 1 项；`instrument4.log` 再通过 117 项，两者均无跳过。NINA 往返在两次运行中重复 1 项，合并去重为 131 项唯一，已确认导出。星图按下/松开计时修复包括：移除 Android `StarMapScreen` 外层重复 `pointerInput` 观察，由共享 `StarMapPage` 的 `PointerEventPass.Initial` 监听统一发出 `onHudPointerStateChange(pressed)`，Android 本机与远程星图页据此更新 `hudPointerActive` 并参与 4 秒空闲定时器判断。模拟器 APK 的 `assets/remote/compiled/` 沿用此前构建产物，浏览器另行测试。

最终 Web 验收 `webFinal.log` 12/12 组通过：Wasm `7ea8690c9aca84cc90ec.wasm`，Chromium 使用模拟 Host，赤道仪与竖屏点动各 9/9。`final-web-media_frames.log` 验证滑块定位、连续播放/暂停/续播、连续同向前后帧步进、长按 Prev/Next 并在松手停止、MP4 节拍、FITS 静帧、撤权后停止播放并关闭播放器及返回媒体列表。

S22 最终验收 `liveFinal.log` 通过：SM-S9010 独立测试包 `v1.2.0-sequence` build 80，APK SHA-256 `5C27734C0EC0CE96552B16F59EE73A3BCBF05CEA75F0FB39A21450BC5C8F5A05`；包内 Wasm 与浏览器验证产物逐字节相同。可见 Chromium 与 S22 验证两次 JPEG 预览（每次 HTTP 200、8,409 字节且播放器正常）、赤道仪详情、浏览器与屏幕返回、控制释放后的只读提示及星图显式导航，无未捕获页面错误。

### 初审六项修复复审结果（`review2.log` 已通过，`review3.log` 无新发现）

`review2.log` 在 `bffa2ab` 上重新核对六项修复，确认全部修复且无新发现；`review3.log` 在 `b56db85` 上未发现新问题。以下为实现摘要，复审结论不替代 S22、Web、浏览器与真机验收。

1. **P1 Tools 与 Media 后期任务互相劫持**：`RemoteWorkspaceNavigation` 按来源分流，Tools 只复用无来源任务，Media 只复用当前工作区中稳定文件 ID 相同的页面并绑定 `ObservatoryMediaItem`；相关导航回归测试已补。
2. **P1 媒体逐帧回调为首次组合旧值**：`ObservatoryMediaPlayer` 使用 `rememberUpdatedState`，`RepeatableMediaButton` 与滑块读取最新回调和启用状态；`test_media_frames.py` 覆盖连续逐帧、长按和滑块定位。
3. **P2 媒体列表未过滤不可编辑类型**：`ObservatoryMediaScreen` 和 `RemoteMediaEditor` 共同使用 `mediaKindSupportsClientEdit`，只允许 JPG/JPEG/PNG/FIT/FITS；媒体列表、菜单、点击与缓存创建前均有守卫。
4. **P2 旋转器保存失败留下未说明部分修改**：Host 将保存拆为 `stepsPerDegree`、`reversed`、可选 `hold`，每条命令前后校验原设备和读回，失败、换机、断开或撤权返回 `PARTIAL`/`READBACK`；设备设置页显示已应用字段和当前读回，新增 `RemoteEquipmentSaveExecutionTest`。
5. **P2 Android 远程星图未接入方向传感器**：`MainActivity` 用 `ProvideAndroidStarMapPlatform` 包裹共享远程工作区，适配器经 `LocalStarMapPlatform` 提供方向传感器、主线程采样与销毁清理。
6. **P2 远程星图未接入连接相机光学几何**：`RemoteWorkspaceApp` 传入 `starMapConnectedOptics`，`ObservatoryStarMapScreen` 经 `withSessionGeometry` 合并会话相机与板解提示，覆盖断开、实测 hints、目录精确匹配和未知几何。

### 当前源码需要覆盖的复测项

- **导航与来源**：Android 本机、Android 远程与 Web 的共享导航栈、太阳标签、媒体文件参数、Tools/Media 后期分流、页面返回与候选草稿保留。
- **媒体与后期**：Host `/api/v1/files/{id}/preview?frame=N` 的 JPEG/PNG/FITS/SER/PSER/MP4（另支持 WebP）预览、`files.preview` 门控、旧 Host 静态图片回退、独立一次性票据；Android 槽位下载授权副本、编辑类型过滤、SER/PSER 后期叠加、任务缓存从打开/离页/撤权/任务中到完成删除的生命周期，以及页内 `PlayerScreen`。Web 不显示编辑与后期入口。
- **星图 FOV、对焦与授权**：活动控制下的 `POST /api/v1/star-map/fov`（同源 JSON、8,192 字符上限）调用 Rust `optics.computeFov`；Android 本机走 JNI，Android 远程与 Web 走 Host RPC；`GET /api/v1/focus/preview` 经 Rust `planetary_stack` 按精确主画面序号和 ROI 测量并受 `camera.preview.focus` 门控；只读端、失效授权和跨源 JSON 必须被拒绝。
- **设备设置与安全**：旋转器分步保存、`PARTIAL`/`READBACK` 显示、设备更换或撤权时不停留在“成功”；系统 USB 授权留在 Host；观看端字段裁剪、控制席位接管和票据一次性约束不回退。
- **平台能力差异**：Android 本机/远程使用 WebView 与平台槽位；Web 使用同源 iframe、Compose Wasm，无 Rust Wasm/编辑/后期槽位；Android 方向传感器、缓存与 Stellarium 消息分别验证。恢复重连不自动夺回控制权，断线后由 Host 租约独立停止人工运动。

### 统一复测顺序

| 优先顺序 | 复测环境和操作 | 通过条件 |
|---|---|---|
| 1. 统一包与 `webS22` 失败项 | 在统一提交的同一构建上安装 Android 包，并用 Chromium 连接局域网 Host；重跑 `media_frames` 的连续下一帧/上一帧、长按、滑块、暂停与撤权后停止 | `media_frames` 由失败转为通过；五个工作区、赤道仪详情、控制释放与两次 JPEG 双开返回保持通过；记录构建提交、APK 哈希和实际 Wasm |
| 2. 星图 FOV 与对焦 | 分别用 Android 本机、Android 远程和 Web 打开星图视场与拍摄对焦；比较本机 JNI 与 Host `POST /api/v1/star-map/fov` / `GET /api/v1/focus/preview`；在只读、无控制权、旧 Host、跨源和无效几何下检查 | 只有活动控制端可调用受控接口；FOV 与对焦读数来自 Rust/Host 路径，Web 无本地 Rust/JS 回退；旧 Host/缺能力明确不可用；真实相机对焦和传感器/缓存行为另记录真机结果 |
| 3. 媒体与后期副本 | Android 远程从 Media/Tools 进入 SER/PSER 后期叠加与受支持静态图编辑；打开结果、返回、离页并覆盖空闲、运行中、导出中和撤权；Web 检查入口 | 列表/编辑器只显示允许类型，Tools 与 Media 使用各自来源；离页后任务结束再释放任务缓存，页内可打开结果；Web 显示不支持，不进入实时或本地 Rust 计算 |
| 4. 运动安全与设备设置 | 先在模拟器材，再在有人值守且可立即急停时接真实架台；测试指针移出、失焦、切页、断网和另一端接管，覆盖旋转器分步保存失败/换机/撤权 | 记录最后续租、Host 停止动作和实际停机时间；旧控制端不能恢复运动；设置失败显示部分应用/读回或设备变化提示 |
| 5. 预览、权限与长时运行 | 同源/跨源、只读/控制端、旧 Host 与当前 Host；局域网与热点各测试单控制端加多个观看端、弱网大文件、USB 拔插、息屏 6～8 小时 | 授权预览与原片票据分离，观看端拿不到私有字段；断线恢复不重复执行任务；文件完整、热状态与供电稳定 |

本轮文档更新按最新源码和上述实际日志核对，没有重新运行构建或测试。受审代码 `b56db85` 的应用/共享 JVM、API 34 模拟器仪器、最终 Web 与 S22 验收均已通过；Safari 与真实器材长时验收另列。

## 2026-12-20 Web 远控 P1 复验（历史）

本轮从 `fa6643fb` 继续，Android 版本号仍为 80。下方的首轮记录和 12 月 19 日发布记录均为历史数据。

### 新增路径和检查方法

- 高级序列检查实际跨区拖放、撤销与重做、插入片段后父子关系和扩展字段、并发修改冲突与重新载入。应用计划和启动设备分别计数，取消启动不能发出运行命令。
- 导星与叠加检查点星、旋转、剖面、轴参数、校准库、背景和保护区域。太阳线扫检查试扫与演示、重建设置、历史和结果下载。模拟文件用于核对界面与传输，不评估真实标定或重建质量。
- 文件板解用实际 Stellarium 离线资源，读取截图对应的曝光框四角并核对是否在视口内。单看 JS 调用成功，会漏掉台址更新与居中顺序造成的偏移。返回后再解同一文件，查看星图不能发送设备命令。
- 极轴先测手动三点和控制权换代，确认未发运动指令。再测确认前不移动、自动三点、连续复测沿用基准、启动响应没有编号时按当前任务停止。Host 复核授权代次、任务编号、相机和架台状态。实际赤经轴转角和停机距离留给现场验证。

### 本轮结果

| 环境 | 结果 | 覆盖范围 |
| --- | --- | --- |
| 编译和 JVM | App 2,123 项、共享 48 项，失败和跳过均为 0 | Android、AndroidTest、Wasm Kotlin 与生产分发编译通过。包括同一 TCP 连接上的 HTTP 票据、提前拒绝和后续请求、观看投影、租约和工作流。 |
| Android 14 / API 34 x86_64 | 分组复测 132 项通过，按用例去重 | 14 项拍摄竖屏、12 项共享与导入、47 项导星和观测页面、3 项相机占用、33 项工作区与序列、9 项拍摄和架台、14 项裁剪和校准。模拟设备覆盖自动转轴、取消和下一任务接管。 |
| Chromium 与生产 Wasm | 运行器自检 2/2，常规和竖屏各 9/9 | 包含长按、反馈、失焦、越界、后台、断网、撤权和接管。两种布局普通长按均记录 1 次 start、3 次 renew、1 次 stop，反馈刷新场景各续租 4 次。 |
| 业务交互 | 下方 9 个 Python 脚本全部通过 | 拍摄面板、导星与叠加详情 5 组、高级序列 4 组、太阳重建与历史 4 组、极轴、曝光框、媒体和撤权。导入使用合成数据，下载实际核对字节。 |
| 绘制对照 | 各采样 6 秒 | 赤道仪页和拍摄页各有 12 次状态轮询、12 次 JPEG 请求。WebGL 绘制调用分别为 0 和 2,016。调用次数不能换算成帧率，也不能说明整机功耗。 |

三项仪器测试初跑失败。旧断言依赖英语标题和字体中缺失的装饰符号，另一个用例未展开原有的「质量与丢帧详情」。更新定位和操作步骤后分别复跑了所在分组，保留节点数量、深层滚动和相机实际回读检查。`SequencePortraitUsabilityTest` 默认缺少桌面序列参数时会跳过导入导出。用仓库里的 `nina-retained-nodes.json` 补跑全部 8 项通过，另核对导出文件的兼容标记和顶层节点类型。模拟器安装最终分发后复跑了 `AndroidSharedRemoteInstrumentedTest`。本地已有的 `GuideWorkbenchInstrumentedTest` 触摸操作改动参与了测试，未随本次变更提交。

本地运行 `.\Build.ps1 -NonCommercial` 成功。ARM64 Debug 包 `bin/Installer/IndigoObservatory_android.apk` 为 1.2.0 build 80，最低 API 26，大小 72,495,019 字节，APK v2 签名校验通过。含离线 Stellarium。`assets/remote/compiled/` 下 39 个文件与生产分发逐字节相同，按构建规则排除 `indigo-remote.js.map`。应用 Wasm 为 `9b0fc39915d3b777c8a0.wasm`。本地 APK 在提交前构建，SHA-256 为 `44245b1c23da811e86712a5d53384b2b9abe2ef8cdf262abb1e16e64d471c597`。

现场验收仍包括 S22、Safari、真实相机与赤道仪、USB Hub、断网后物理停机、弱网大文件和 6 至 8 小时息屏。客户端离线修图是独立选项，本次未实现。

## 2026-12-20 首轮验证记录（P1 补齐前，历史）

基于 `fa6643fb`，保留版本号 80，未发布。测试所用模拟器为 Android 14 / API 34 x86_64。浏览器使用真实 Chromium、生产 Compose Wasm、同源 CSP 与回环模拟 Host，不发命令到实物。

### 已实现和测试关注点

- **重组。** 每 500 ms 继续轮询，业务映射前过滤时钟、心跳、帧和短时提示。单测 `RemoteWorkspaceProjectionTest` 比较 121 次原始状态与 1 次业务映射，并逐次验证设备、授权代次、断线和撤权。仪器测试 `RemoteRecompositionInstrumentedTest` 用 24 次真实位图刷新检查同一个生产订阅函数，确认无额外工作区重组。该计数不代表浏览器整机帧率。
- **手动运动。** 从顶部进赤道仪详情，按住不动记录一次 start、多次同一 owner 的 renew 和一次 stop。状态刷新、错误反馈及 STOP 出现不能挪走按键。另测指针移出、取消、失焦、切换标签、撤权、第二标签接管、断网和重连不复动。Host 的独立定时器与方向键是两层测试，不能以页面消失代替停机证据。
- **HTTP 与文件。** `RemoteHttpServerTest` 在同一 TCP 连接申请票据、下载、再次申请、无控制头下载和读取 JPEG；分别在命令、控制及导入被拒绝后继续 GET。早退残留请求体曾使下一请求返回 400。现在只消费有界余量，过大或不完整时关闭连接。浏览器实测另检原图字节、上传取消、重试与失去控制权。
- **任务。** 采集、导星、序列、叠加和太阳试验用命令记录核对动作。计算极轴误差时只提交观测地点和三次采样编号。Host 以保存的解算坐标及拍摄时间计算，拒绝过期授权和乱序采样。浏览器用模拟解算结果验证交互，JVM 测试对照 Host 实际解算路径。

### 首轮回归发现

- 双倍字号下，拍摄右栏的文字布局可能返回无限制宽度。用实际行宽、行末字符、可见边界及省略状态判断标签是否显示完整，保留横竖屏下预览尺寸和操作区检查。
- 行星跟踪的录制尺寸先有空格差异。统一摘要后复测，应用 480 × 480 取景区域仍会停止跟踪。模拟相机不输出科学帧，改参数时旧回调失效却没有重新采集。现按模拟相机和科学采集相机各自的采集流程重新绑定回调。API 34 已复测这两项历史失败。
- 另测到相机曝光写回当前值会让后续预览丢失，修复前新增用例等待 8 秒仍收不到三帧。相同曝光现在保留现有预览。单反实时取景和自动曝光需要保留回调的场合，单独清除科学帧上下文。每次自动调节前重新检查采集和导星占用。
- 首轮 App JVM 2,108 项中 1 项将载荷中的 42 当作授权代次，已改为断言实际签发值并拒绝伪造值。

### 编译和 JVM

- 通过共享 Wasm、共享 Android、App Debug 和 AndroidTest Kotlin 编译。App JVM 2,110 项与共享 JVM 30 项均为零失败、零错误、零跳过。记录见 `build/remote-work/compile9.log` 及各模块 `build/test-results/testDebugUnitTest`。
- 其中 `RemoteHttpServerTest` 7 项、`RemoteManualLeaseTest` 3 项、`RemotePolarSamplesTest` 2 项、`RemoteSharedWorkspaceClientTest` 3 项通过。重连用例仍等待真实的 `lastUpdatedAtMs` 更新。共享默认语言与中文资源各 1,172 个名称，集合相同且无重复。

### API 34 模拟器复测

按用例去重后共 117 项，分批运行。只统计本轮代码，复测不重复累计。

| 分组 | 用例数 | 实测范围 |
| --- | --- | --- |
| 拍摄竖屏 | 14 | 双倍字号、横竖切换、行星 ROI 和录制、写回相同曝光后的预览 |
| 共享界面及 Host | 12 | 含长按 7 项、位图订阅、内嵌资源和 HTTP 会话、拍摄面板、文件导入 |
| 导星、极轴、太阳、参数回读 | 47 | 导星工作台、极轴任务停止和恢复、太阳手动试验与狭缝反馈 |
| 采集占用 | 3 | 共用相机、独立导星相机、自动曝光和 Live View 回调生命周期 |
| 扩展回归 | 33 | 只读架台、连接取消、导星设置、方向盘、CFA、简单和高级序列、叠加 |
| 拍摄与赤道仪 | 8 | 虚拟架台修正、STOP 后继续录制、方向盘占位和离页停止、目标共享 |

记录见 `build/remote-work/qa9.log`、`qa-extra.log`、`qa10.log`。扩展回归首轮中两项过早读取异步镜像，已改成限时等待具体状态。另有一项仍按旧文本搜索只读方向键，现校验包含禁用提示的完整无障碍文本和禁用状态。重建测试包后，这两个测试组复测 3/3 和 4/4 通过。随后整组重跑采集占用 3/3 和扩展回归 33/33，见 `build/remote-work/qa-extended-final.log`。虚拟架台和相机只用于检查交互、状态和命令，无法验证真实电机或反光镜。

### 本地安装包

`Build.ps1 -NonCommercial` 已产出 `bin/Installer/IndigoObservatory_android.apk`，与同目录下 `IndigoObservatory_android_v1.2.0-build80.apk` 一致。ARM64 Debug 包包含星图资源并启用序列，大小 71,703,752 字节。经 `aapt` 读取，最低 API 26，目标 API 34，版本号 80。`apksigner verify` 通过。27 个内嵌 Web 文件与生产分发内容一致，应用 Wasm 为 `6dfaf687a0a4653ab17d.wasm`。此包只用于本地测试，未验证覆盖正式版。

SHA-256 为 `457ef741e91ef1b8a10b0b90aa13212657b4e297897e4741c84110409d4b5187`。

### 空闲绘制对照

`test_idle_redraw.py` 只在测试标签中统计连接到页面的 WebGL 画布绘制调用。每屏等 1.8 秒后观察 6 秒。两次采样都保留服务器时间、心跳、递增的帧号和实际 JPEG 请求。

| 页面 | 状态轮询 | JPEG 请求 | WebGL 绘制调用 |
| --- | --- | --- | --- |
| 停在赤道仪详情，无新器材读数 | 12 | 12 | 0 |
| 切到拍摄，显示主预览 | 12 | 11 | 1848 |

绘制调用按底层函数累计，一帧可以包含多次调用。拍摄页是正对照，用来排除没有启用 WebGL 计数的情况。Android Host 的 `mount.timeEpochMillis` 是上次成功读取或同步的值，空闲测试按同样方式保留该值。另一次将模拟架台改成每轮都报告新读数，赤道仪页确实发生了重绘。这个测试只证明没有新业务读数时的行为。

### 生产 Web 分发实测

- `wasmJsBrowserDistribution` 构建成功。Chromium 自检 2/2，常规与窄屏的赤道仪回归各 9/9。报告在 `build/remote-web-report/final/report.json` 和 `portrait/report.json`。
- 两种视口长按均得到 1 次开始、3 次续租、1 次停止。松手到模拟 Host 收到停止分别为 54 和 53 毫秒。连续 5 次刷新并显示 STOP 时均为 1 次开始、4 次续租、1 次停止。模拟断网后租约分别在 1.22 和 1.13 秒结束，重连无复动。上述时间只描述这两次本机试验。
- 观看端长按发出 0 条运动命令，直接提交命令得到 403。Host 的 `RemoteManualLeaseTest` 另测独立超时、过期续租和旧操作归属。真实 TCP 测试覆盖了 6 条拒绝请求后曾可复现的 400 路径。
- 拍摄 6 项检查、序列与叠加 3 项检查通过。另通过旋转后导星点选与启停、板解切换当前帧与 FITS 文件、三点极轴采样和撤权重置、太阳试扫与点动、图片预览和下载、媒体上传取消及失败重试。从模拟器 APK 提取的 27 个 Web 资源与本地生产分发逐文件比对一致。用提取文件复跑媒体与观测工具脚本也通过。截图见 `build/remote-web-report/final/observing_tools` 和 `media_upload`。
- 已知差异为 Chromium 在部分对话框关闭后短暂保留旧的辅助功能标签。本轮用实际点击和截图复核可见内容，未完成读屏器验收。

## 复测入口

Windows 下先加载本机 Android 工具链，确认 JDK、SDK、NDK 和 Rust 版本与工程一致。先完成 Wasm 分发，再打包。避免多个 Gradle 进程同时写 Android 库的 classes.jar。

```powershell
.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\scripts\Test-RemoteWebMount.ps1 -SelfTest
.\scripts\Test-RemoteWebMount.ps1 -ArtifactsDir .\build\remote-web-report
.\scripts\Test-RemoteWebMount.ps1 -Portrait -ArtifactsDir .\build\remote-web-report\portrait
python -B scripts/remote_web/test_idle_redraw.py
python -B scripts/remote_web/test_capture_panel.py
python -B scripts/remote_web/test_media_upload.py
python -B scripts/remote_web/test_media_frames.py
python -B scripts/remote_web/test_observing_tools.py
python -B scripts/remote_web/test_sequence_stack.py --safety
python -B scripts/remote_web/test_polar_samples.py
python -B scripts/remote_web/test_guide_stack_details.py
python -B scripts/remote_web/test_advanced_sequence.py
python -B scripts/remote_web/test_solar_reconstruction.py
.\Build.ps1 -NonCommercial
```

Rust 模块测试在统一提交上重跑并分别保存日志，当前分项记录为 `out/parity/rust2.log`（`planetary_stack` 17/17）和 `out/parity/domain1.log`（`observatory_domain` 42/42）；对应命令以工程构建脚本和 Cargo 清单为准。

本轮的 Android 编译、JVM 测试和模拟器安装包在同一次 Gradle 调用中使用 `-PemulatorTest=true -PstellariumNonCommercial=true -PsequenceEnabled=true`，并追加 `:app:assembleDebug :app:assembleDebugAndroidTest`。在空闲的测试 AVD 上安装二者，使用 AndroidJUnitRunner 运行以下类。ARM64 本地包和 x86_64 模拟器包不能互相替代。

- `AndroidSharedRemoteInstrumentedTest`、`SharedMountHoldInstrumentedTest`、`RemoteRecompositionInstrumentedTest`、`LibraryImportInstrumentedTest`、`SharedCapturePanelInstrumentedTest`。
- `CapturePortraitInstrumentedTest`、`CameraParameterReadbackTest`、`GuideWorkbenchInstrumentedTest`、`PolarWorkflowScreenInstrumentedTest`、`SolarManualTrialScreenInstrumentedTest`、`SolarSlitControlsTest`。
- 扩展回归另跑 `CaptureMountPadInstrumentedTest`、`CaptureMountWorkspaceInstrumentedTest`、`MountAccessUiInstrumentedTest`、`MountConnectionActionButtonTest`、`GuideActionsInstrumentedTest`、`GuideScreenInstrumentedTest`、`GuideSettingsInstrumentedTest`、`CameraCfaPreviewBoundaryInstrumentedTest`、`SequencePortraitUsabilityTest` 和 `StackingUsabilityInstrumentedTest`。
- `PointingReferencePreflightInstrumentedTest` 选跑 `guideExposureProtectsSharedCaptureSettingsAndPauseButAllowsASecondCamera`、`primarySdkWriteReservesOnlyItsPhysicalCameraUntilRestart` 和 `liveViewAndAutomaticExposureKeepTheCallbackUntilAcquisitionActuallyRestarts`。

对序列导入导出复测时，将 `app/src/test/resources/sequence/nina-retained-nodes.json` 放到模拟器上测试应用的外部文件目录 `nina-roundtrip/`，为 AndroidJUnitRunner 传入 `-e desktopSequence nina-retained-nodes.json`。核实日志没有 `assumption failed`，且目录内生成 `android-export.json`。

### 未验收

- Safari 18.2+ 真机、真实相机/赤道仪/导星/太阳器材、弱网大文件、USB Hub 供电、连续 6 至 8 小时息屏与热稳定性属于独立现场验收，不由本轮模拟器与 S22/Web 自动化替代。真实架台测试必须有人值守并能立即停止；单反 Live View 接入滤镜轮后切换滤镜和复位的回调恢复路径也需单独观察。应用 2175 项与共享 114 项 JVM、API 34 x86_64 的 15+117 项仪器、最终 Web 12/12 组和 S22 最终包（Wasm 与浏览器验证产物逐字节一致）均已通过，`review3` 在 `b56db85` 无新发现；旧包 S22/webS22 结果仅保留为历史。
- 共享页面未覆盖的原生能力见[三端差距](README.md#pr-50-合并后的差距与本轮变化)。Android 本机的 `ObservatoryShell`/`CameraScreen` 壳层与未迁移原生页面、旧版远程工作台、Host 业务端点/设备服务、Android WebView/槽位/缓存与 Web iframe/下载上传等仍独立维护；共享页面与组件不代表全部业务代码已合并。

## 2026-12-19 历史验证（不计入本轮）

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

前两项已有协议和自动化覆盖，真实设备交接仍待验收。观看数据默认只给公开画面和精简状态。进一步开放导星图、公开目标或文件，应逐字段说明受众、是否暴露台址和授权变化时的清理行为。

## 第二阶段，最小运行验证

以下条目以所有指定环境均通过为完成条件。首条路径覆盖会话状态、受控预览和增益输入框。它们同时覆盖资源、手势、平台网络、能力、权限与设备回读。优先使用测试替身，不对真实设备直接发出写入和运动命令。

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

## 后续迁移与现场验收

1. 会话、只读展示、相机参数与预览已接入。实测 Safari 触摸、软键盘、失焦恢复、图像回收和错误提示。
2. 用真实导星相机检查点星、剖面与滤波器回读。对照高级序列树与片段插入后的执行顺序，并用真实校准主帧核对实时叠加、蒙版和导出结果。
3. 在现场核对板解曝光框、自动极轴转向与连续复测误差、太阳重建产品与历史。实测坐标、光学来源、精度 GOTO、安全交接和运动中断。
4. 影像浏览、一次性下载和上传已有自动化覆盖。继续测浏览器保存大文件、弱网、断点需求与磁盘不足。
5. 可选本地修图。先对齐一条 16 位处理链再评估 Rust Wasm。该任务不阻塞前四批。

每批都应由现有 Android 操作和结果作为回归基线。默认远程入口已使用共享工作区。任一批出现旧控制者还能写入、隐私泄露、手动运动不能可靠停止、重复执行或原片损坏时，保留已验证路径并关闭受影响能力。回退版本仍需遵守单控制席位。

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
