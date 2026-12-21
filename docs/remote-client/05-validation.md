# 验证顺序与退出条件

[研究索引](README.md) · 本文定义验证范围、退出条件和复测入口。模拟 Host、Android 模拟器、桌面 Chromium、Windows Playwright WebKit 与真实器材属于不同验收环境。最终验收结果见本页“统一验收结果”与“最终构建与三端验收结果”。最终代码为 `HEAD 21bb802e469e3e1dc023f2b31df4bcb1bcfda0a5`，第三轮复审 `cr-20261221-052904-a06795` turn 3 状态 `completed`、`findings=[]`。Final10 增量验证、生产产物与 Android 模拟器 r12 最终结果已全部回填。

## 验证范围

- Android/Wasm 编译、共享模块与调用点检查。
- 应用与共享 JVM 测试、Android 仪器测试、Chromium 浏览器回归和真机现场验收。
- 控制席位/只读隔离、独立 `/live` 公开广播与 `indigo_live` 会话、20 观众上限和旧 Cookie 401、公开白名单与来源隔离、暂停/继续/换码/停止。
- 按需帧编码与 5 秒需求、可见预览 2 秒条件心跳、ETag 304、热降级、同通道单在途编码与来源缓存、单调帧序号和撤权/切页清理。
- 共享命令稳定 `commandId` 重试、`minimumClientVersion` 与能力门控、确定性拒绝/撤权后停止重试。
- 序列自动对焦进度、历史与高度曲线、只读高度门控、高级读取响应复核、离线草稿与恢复一致性、相机环境控制、虚拟观测、Android 远程媒体导入和 Web `localStorage` 星图偏好。
- 目标库与媒体库、FITS 序列目录与批量操作、手机浏览跟随与光路安全、地点与时间内联面板、调速能力门控、星图 FOV/旋转器角度 Host Rust 调用、旧 Host 降级和设备安全。

## 统一验收结果

Final10 与 r12 最终结果已确认：`remote-shared` 197 项、`app` 2309 项 JVM 测试全部通过；生产 Wasm 仍为 `19078f42e84980ce5643.wasm`；最终手机包为 73,955,431 字节；严格 CSP Chromium 15/15（含 `live_public` 隐藏超过 15 秒后恢复），Playwright WebKit 26.0 smoke 2/2，S22 Live 端到端 27 PASS 0 FAIL，Android 模拟器 r12 全部通过，Node `remote-legacy-frame-demand` PASS。真实 Safari 与真实器材现场边界继续单列。

| 项目 | 检查重点 | 回归入口 | 结果 |
|---|---|---|---|
| 手机浏览跟随与调速 | 样本超过 1 秒、拖动或切回架台跟随会暂停；手机姿态不能启用未验证光路跟随；`canSetSlewRate` 缺失时隐藏速度菜单，保留读数、点动和松手停止 | `StarMapSlewRateGateTest`、`StarMapSlewRateGateWiringTest`、`CapturePageSharingTest`、`CapturePageStateTest`、`StarMapPanelInteractionTest` | Final10 JVM 通过，Android r12 PASS |
| 地点与时间 | 三端共用内联 `MountSiteTimePanel`，读取、应用、取消、系统返回、Escape 与全部动作可用，关闭后主语义 Owner 保持 | `MountSiteTimeAccessibilityTest`、`scripts/remote_web/test_shared_navigation.py` | Final10 通过：JVM 0 失败，`shared_navigation` 计入严格 CSP 15/15 |
| 媒体、导入与 FITS | 非目录 JPG/JPEG/PNG/FIT/FITS 可编辑，本机 `onLocalEdit` 可打开可编辑 JPG；FTS 仅 Host 预览；FITS 目录隐藏单文件动作；Android 远程按 `files.import` 流式导入并支持取消；本机批量分享/导出/移入回收站按能力启用 | `MediaParityPolicyTest`、`MediaParityWiringTest`、`MediaSolveShareInstrumentedTest`、`RemoteClientProtocolTest`、`RemoteHttpServerTest` | Final10 JVM 通过，Android r12 PASS |
| 离线序列与遥测 | 新增或编辑曝光保持待提交，保留 Host 修订、原草稿与用户编辑的构造顺序；离线保留并在恢复后继续核对一致性；Host `autofocus` 进度、历史与 `altitudeCurve` 映射到共享页，旧 Host 缺字段保持空值或不可用；只读高度按钮受 `canControl && capabilities.sequence` 与 `actions.enabled` 门控；高级读取响应复核会话/修订/模式 | `RemoteSequenceEditBindingTest`、`SequenceActionGuardTest`、`RemoteSequenceDraftTest`、`RemoteSequenceTelemetryTest`、`RemoteSequenceTelemetryWiringTest` | Final10 JVM 通过，计入 197/2309 项 0 失败 |
| 独立公开 Live | `/live` 与 `/live?code=...` 建立独立 `indigo_live` Cookie；15 秒活跃、30 分钟保留、256 条保留、20 活跃观众；`main`、`stack`、`compare` 来源；白名单字段；暂停/继续/换码/停止；换码或停止后旧 Cookie 401，Host 摄影继续，全局 STOP 保持可用；Live 页面全屏、红光、受许保存预览且无控制入口 | `RemoteLiveBroadcastTest`、`RemoteLiveContractTest`、`RemoteLiveControllerConcurrencyTest`、`RemoteLiveBroadcastSettingsAdapterTest`、`RemoteLiveBroadcastUiStateTest`、`RemoteLiveBroadcastSettingsPanelInstrumentedTest`、`scripts/remote_web/test_live_public.py` | Final10 通过：JVM 0 失败，`live_public` 计入 15/15（含隐藏超过 15 秒后恢复），S22 Live E2E 27 PASS 0 FAIL，Android r12 PASS |
| 帧需求与热策略 | Host 5 秒帧需求、可见预览首帧与 2 秒条件心跳、304 不重复解码、状态轮询不编码、热状态降频、Live 约 1 FPS 及热降级、同通道单在途与缓存复用、旧帧丢弃 | `RemoteFrameEncodingPolicyTest`、`RemoteWorkspaceFrameDemandTest`、`RemoteLiveBroadcastTest`、`RemoteWorkspaceController` 与 `RemoteHttpServer` 联调用例 | Final10 JVM 通过 |
| 命令重试与门控 | 暂态传输异常或 408/425/429/500/502/503/504 重试同一 `commandId` 与正文；等待后复核会话、控制凭据和授权代次；确定性拒绝、业务失败、释放、接管或撤权后不重试且不写回旧反馈；低于 `minimumClientVersion` 和能力缺失时受限 | `RemoteCommandRetryClientTest`、`RemoteProtocolTest`、`RemoteCapabilityGateClientTest`、`RemoteHttpServerTest` | Final10 JVM 通过 |
| 相机环境与宿主控制 | 加热器/风扇只在 `camera.environment` 与真实通道成立时显示，档位按 Host 最大值限幅，只读/无能力不可写；虚拟观测按能力、控制权与忙碌门控；Host 运行区域可确认收回远程控制权；低存储按实际存储根检查，后台受限告警清楚 | `RemoteCameraEnvironmentTest`、`RemoteCapabilityGateClientTest`、`CaptureVirtualObservationStartTest`、`RemotePowerPolicyTest`、`RemotePowerWarningWiringTest`、`RemoteLiveBroadcastSettingsAdapterTest` | Final10 JVM 通过，Android r12 PASS |
| 浏览器与 WebKit | 15 组严格 CSP Chromium 覆盖共享页面、Live、导航、媒体、序列、叠加、解析、太阳与星图偏好；Playwright WebKit 26.0 smoke 验证严格 CSP 下的页面加载、公开 Live、渲染与基本只读交互；生产与手机包 71 个运行时文件一致 | `scripts/remote_web/run_strict_csp_suite.py`、`scripts/remote_web/test_webkit_smoke.py`、`scripts/verify_remote_web_bundle.py` | Final10 通过：严格 CSP Chromium 15/15（含 `live_public` 隐藏超过 15 秒后恢复），WebKit smoke 2/2；WebKit 26.0 仅近似，不等同真 iPhone/iPad Safari |
| 旧版页面帧需求 | pagehide 清空请求，非 persisted pageshow 不复活，bfcache 返回后恢复轮询与帧需求 | `scripts/tests/remote-legacy-frame-demand.test.cjs` | Final10 Node PASS |

## 最终构建与三端验收结果

最终代码、Final10 与 r12 最终验收结果如下：

| 项目 | 最终结果 | 证据 |
|---|---|---|
| 最终代码与复审 | `HEAD 21bb802e469e3e1dc023f2b31df4bcb1bcfda0a5`；reviewId `cr-20261221-052904-a06795`，turn 3，状态 `completed`，`findings=[]` | `git rev-parse HEAD`、`out/parity/wasmPlanReview3.log` |
| Final10 增量编译 | `BUILD SUCCESSFUL in 11m 28s`，退出码 0；本次增量未重建 `wasmJsBrowserDistribution` | `out/parity/wasmFinal10.log`、`out/parity/wasmFinal10Summary.txt` |
| `remote-shared` JVM | 197 项，0 失败、0 错误、0 跳过 | `remote-shared/build/test-results/testDebugUnitTest`、`out/parity/wasmFinal10Summary.txt` |
| `app` JVM | 2309 项，0 失败、0 错误、0 跳过 | `app/build/test-results/testDebugUnitTest`、`out/parity/wasmFinal10Summary.txt` |
| 生产 Wasm | 仍为 `19078f42e84980ce5643.wasm`，12,271,963 字节，2026-12-21 06:20:40，SHA-256 `32b4ef2d4f0facae966a1aaa76bab1169581641b595defa68b23e9f0583d0f6a`；Final9 生产构建生成，Final10 未重建且字节未变 | `remote-shared/build/dist/wasmJs/productionExecutable`、`out/parity/wasmFinal10Summary.txt` |
| r12 模拟器测试应用 APK | 85,891,945 字节，SHA-256 `8c9e0c18fda97ab2ce289ea4406b167b8e106fe5c5d84f25800167907a994c6f` | `out/parity/r12-emulator-app.apk`、`out/parity/wasmFinal10Summary.txt` |
| r12 模拟器仪器测试 APK | 6,736,773 字节，SHA-256 `c1ace9520847524b411518d9b59d5e7461666c8c6390ec3d614b267ba43df901` | `out/parity/r12-emulator-androidTest.apk`、`out/parity/wasmFinal10Summary.txt` |
| 最终手机测试包 | `IndigoObservatory_sequence_phone_v1.2.0-sequence-build80.apk`，73,955,431 字节，SHA-256 `0a398a22e693bcf715bc3f315229b1cc3ce732aa5d379df9bef94692a5a6db53` | `bin/Installer/`、`out/parity/wasmFinal10Phone.log`、`out/parity/wasmFinal10Summary.txt` |
| 生产、r12 与手机包 bundle 校验 | 71 个运行时文件一致，0 缺失、0 多余、0 不一致，19078... 与 bccfa... 字节一致 | `scripts/verify_remote_web_bundle.py`、`out/parity/wasmFinal10Summary.txt` |
| 严格 CSP Chromium 15 组 | 15/15 通过，0 失败，含 `live_public` 隐藏超过 15 秒后旧 Cookie 恢复 LIVE 并取得新帧 | `out/parity/uFinal5Web.log` |
| Playwright WebKit 26.0 smoke | 2/2 通过（live、workspace），14 项检查全部通过，实际加载 19078... | `out/parity/final4-webkit-smoke.log`、`out/parity/final4-webkit-smoke/summary.json`；Windows WebKit 仅近似，不等同 Apple Safari |
| Node 旧版页面帧需求 | PASS | `scripts/tests/remote-legacy-frame-demand.test.cjs` |
| 20 并发 Live 负载 | PASS：20 独立会话，`state_ok=161`、`frame_ok=148`，0 失败，容量 503，换码后旧 Cookie 全部 401 | `out/parity/s22-final10.log`、`load_live_broadcast.py` |
| S22 真机 Live 全链路 | 27 PASS，0 FAIL，覆盖 20 并发、换码、暂停/恢复、停止与清理 | `out/parity/s22-final10.log`、S22 真机独立测试包 |
| Android 模拟器 r12 | PASS：`r12Extra` 76/76、`r12Star` 15/15、`r12Rest` 117/117、`r12Push` 31/31；执行 239 次、按 `class#method` 唯一 238 项全部通过，0 失败、0 跳过、0 负状态码；含 4 项 Live 设置 UI 用例 | `out/parity/r12-emulator-summary.txt`、`out/parity/r12-emulator-summary.xml`、`out/parity/r12Extra.log`、`out/parity/r12Star.log`、`out/parity/r12Rest.log`、`out/parity/r12Push.log`、`out/parity/r12-emulator-app.apk`、`out/parity/r12-emulator-androidTest.apk` |

## 验收类别与重点

| 类别 | 覆盖重点 | 通过条件 |
|---|---|---|
| Android/Wasm 编译 | 共享页面、会话适配器、平台槽位、资源文件、新增 Live 与序列/环境/媒体入口 | Final9 生产构建、Final10 增量构建与 Android r12 PASS |
| JVM / 协议 / 状态测试 | 控制申请/释放/接管、只读投影、命令重试、帧需求与热策略、Live 会话/来源/白名单、序列遥测与只读高度、相机环境、离线草稿、媒体/FITS 与批量、目标库、设备设置和确认失效 | Final10 通过：`app` 2309 项、`remote-shared` 197 项，均 0 失败、0 错误、0 跳过 |
| Live 与并发隔离 | 独立 `indigo_live` Cookie、15 秒活跃、30 分钟保留、256 条上限、20 活跃观众、容量 503、暂停 409、换码/停止 401、公开字段白名单、非公开来源 403、摄影继续 | Final10 通过：JVM 0 失败，`live_public` 计入 Chromium 15/15（含隐藏超过 15 秒后恢复），S22 Live E2E 27 PASS 0 FAIL，Android r12 PASS |
| 可靠性与遥测 | 5 秒帧需求、2 秒条件心跳、304、切页/后台/撤权清理、热降级、单在途编码、命令重试与撤权中止、`minimumClientVersion`、缺字段旧 Host、重连清空旧状态、旧版 bfcache 帧需求恢复 | Final10 JVM 与 Node 回归通过；Android r12 PASS |
| Android 仪器测试 | 共享页面渲染、可访问性、长按停止、点动与状态提示布局、调速缺能力、目标库、媒体/FITS 批量、导星/序列/器材/叠加/星图入口、Live 设置、系统权限与缓存生命周期 | r12 PASS：76/76、15/15、117/117、31/31，执行 239 次、唯一 238 项全部通过，0 失败、0 跳过、0 负状态码 |
| 浏览器/Web | 共享 Compose Wasm、Cookie/控制权、Live 公开页、目标库、媒体授权预览帧、下载/上传、导星/序列/叠加、星图 FOV/旋转器角度与偏好、只读约束和平台槽位隐藏 | Final10 通过：严格 CSP Chromium 15/15（含 `live_public` 隐藏超过 15 秒恢复），Playwright WebKit 26.0 smoke 2/2。WebKit 26.0 仅近似，Safari 18.2+ 真机另列 |

## 复测入口

在 Windows 工程根目录执行。复测命令需串行运行，避免多个 Gradle 进程争用 Android 库：

```powershell
.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\Build.ps1 -NonCommercial
python -B scripts/verify_remote_web_bundle.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --report-out out/parity/bundle-verification.json
python -B scripts/remote_web/run_strict_csp_suite.py --logs-dir out/parity/final7-strict-csp --artifacts-dir out/parity/final7-strict-csp-artifacts
python -B scripts/remote_web/test_webkit_smoke.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --mode both --artifacts-dir out/parity/final7-webkit-smoke
python -B scripts/remote_web/load_live_broadcast.py --start-mock --duration 30 --rotate --json-out out/parity/final7-live-load.json
```

浏览器回归使用模拟 Host 与生产 Wasm 分发，15 组严格 CSP Chromium 已覆盖 `mount`、`portrait`、`media_frames`、`capture_panel`、`media_upload`、`observing_tools`、`sequence_stack --safety`、`polar_samples`、`guide_stack_details`、`advanced_sequence`、`solar_reconstruction`、`idle_redraw`、`shared_navigation`、`live_public` 与 `star_map_preferences`，Final10 为 15/15、0 失败，`live_public` 验证隐藏超过 15 秒后旧会话保留并恢复 LIVE 与取新帧。Playwright WebKit 26.0 smoke 检查严格 CSP 下的公开 Live 与共享工作区加载、渲染、可访问性定位和基本只读交互，Final10 为 2/2、14 项检查全部通过并实际加载 19078...。Windows Playwright WebKit 26.0 只提供近似证据，真实 iPhone、iPad Safari 18.2+ 仍需真机复验。

Android 仪器测试 r12 全部通过，覆盖与共享页面相关的入口、只读门控、返回/旋转恢复、长按停止、点动控件在状态提示出现时不重排或提前中断、`canSetSlewRate` 缺能力时隐藏调速菜单且保留点动/松手停止、设备入口不误跳星图、Host 预览帧请求合法、导星设置、序列简单/高级编辑、设备连接与文件权限、媒体/FITS 序列与批量操作、叠加面板、目标库和星图旋转器角度控件。`CapturePortraitInstrumentedTest` 的修正在弹层断言前暂停模拟相机并等待预览序列稳定，避免后台预览回调驱动 Compose 重组在非主线程创建 Dialog，原断言保留。真实设备验收需有人值守并能立即停止，不以模拟器替代硬件安全验证。

## 未验收与现场边界

- 真实 iPhone、iPad Safari 18.2+、其他 iOS WasmGC/Skia 浏览器、软键盘、触摸、后台恢复与保存预览的真机验证。Windows Playwright WebKit 26.0 不是 Apple Safari。
- 真实相机、赤道仪、导星相机、滤镜轮、调焦器、旋转器（含角度映射与校准迁移）、电源盒、太阳器材和 USB Hub 供电。
- 真实网络下的接管、旧命令拒绝、弱网大文件、在途下载取消、长时间息屏 6～8 小时、热稳定性、后台受限、低存储实际目录和热点切换。
- 真实望远镜与相机器材下 10～20 个 Public Live 观众的长时并发观看、真实热降级，以及采集、导星和写盘影响。S22 真机虚拟观测下的 20 并发、换码、暂停/恢复、停止与清理已由 Final10 的 27 PASS 0 FAIL 覆盖。
- 浏览器无 Rust Wasm 时所有本地算法缺失能力的正确降级，以及旧 Host 缺少预览、对焦、FOV、旋转器角度、设备设置、相机环境、媒体导入和序列遥测能力时的界面提示。
- Android 本机旧版远程工作台和兼容路径；共享页面覆盖不等同于旧入口全部流程已等价。

## 控制权与故障测试矩阵

| 场景 | 预期结果 | 重点证据 |
|---|---|---|
| 两台控制资格端同时申请或显式接管 | 恰好一台获得控制；旧凭据和旧代次被拒绝 | Host 控制状态、拒绝码、旧页转只读 |
| 同 Cookie 多标签、扫码/观看端混用 | 标签凭实例隔离，观看端只得到公开数据 | 实例标识、状态投影裁剪 |
| 公开 Live 观看码、Cookie 与私有会话混用 | `indigo_live` 独立建会话，不创建 `indigo_remote`，不能访问控制/文件/私有状态 | Cookie 属性、401/403、公开字段白名单与请求日志 |
| 20 观众并发观看、超过容量或暂停 | 最多 20 个活跃会话，满员 503；暂停保留会话并返回 409；继续恢复 | 并发单测、`load_live_broadcast.py`、状态与帧响应 |
| Live 换码、停止与旧 Cookie | 广播代号推进并清除旧会话，旧 Cookie 在状态与帧请求上 401；Host 摄影继续，全局 STOP 保持可用 | 换码/停止后 Quiet 窗口、旧 Cookie 探针、任务状态 |
| 帧需求过期、切页或后台 | 纯状态轮询不编码；首帧用 `frameSeq=0` 触发，每 2 秒条件心跳续期；304 不重解码；离开后取消并释放 | `RemoteWorkspaceFrameDemandTest`、`RemoteFrameEncodingPolicyTest`、联调 Host |
| 命令应答丢失、503 或撤权中重试 | 同一 `commandId` 和正文只执行一次；确定性拒绝不重试；释放、撤权或会话切换中止重试且无旧反馈 | `RemoteCommandRetryClientTest`、Host 幂等记录 |
| 序列遥测缺失、重连或只读 | 缺字段保持 null、空或不可用；断线/重连/撤权清空旧进度；只读高度按钮禁用，Host 复核权限 | `RemoteSequenceTelemetryTest`、`RemoteSequenceTelemetryWiringTest`、`SequenceActionGuardTest` |
| 相机环境无能力或只读 | 隐藏不支持通道；只读/无控制权/无 `camera.environment` 时不可写；写入按 Host 最大档位限幅 | `RemoteCameraEnvironmentTest`、共享卡片与动作测试 |
| Host 本机收回远程控制权 | 旧控制凭据、续租与手动运动失效；Host 摄影继续，全局 STOP 保持可用 | 设置确认入口、`revokeRemoteControl()`、旧命令拒绝与设备状态 |
| 控制端释放、撤销、断线或超时 | 旧端写命令被拒，手动运动停止；重新申请后才恢复 | 授权代次、命令审计、最后有效心跳 |
| 序列草稿编辑中 Host 修订变化 | 旧确认失效，草稿不隐式覆盖新修订 | `expectedRevision`、草稿冲突提示、无隐式启动 |
| 导星或序列运行中换控制端 | Host 按任务策略继续或暂停，不重复曝光/启动 | 任务标识、帧号、执行记录 |
| 方向键按住后切页/失焦/断网 | 本地停止续租，Host 独立终止手动运动 | 租约时间、停止命令与实际停机 |
| 星图/拍摄缺少调速能力或只读 | 不显示可选速度菜单；当前速度只读显示，方向点动与松手停止可用 | `canSetSlewRate` 门控、菜单/箭头不存在、方向键按压与释放回调 |
| 手动点动期间出现状态提示或全局状态变化 | 方向键位置不被挤压，按住不被提前取消；松手/取消即停止 | 仪器测试几何位置、指针按压、停止回调 |
| 赤道仪入口与星图快捷面板 | 赤道仪入口进入器材控制；星图面板由显式操作打开 | 共享 `ObservatoryNavigationCommands` 与两条返回路径 |
| 打开 Host 普通文件与 FITS 序列目录 | 普通文件按合法帧索引经 `files.preview` 显示；非法帧由 Host 返回 400；FITS 序列目录不提供单文件动作 | 响应状态、帧计数、目录虚拟条目菜单与批量操作 |
| 观看端或控制端访问 FITS 序列/批量功能 | 观看端只读；批量归档仅在本机平台槽位启用，远程协议无该槽位 | 页面能力隐藏、Host 权限错误、文件操作隔离 |
| 观看端访问预览、私有字段或下载接口 | 非公开字段不返回，受限接口拒绝 | HTTP 响应体/头、页面只读原因 |
| 原片授权副本与释放控制 | 已下载副本可在本机继续编辑；新读取需重新授权 | 票据一次性、缓存生命周期、原片校验 |

## 可复用的测试位置

| 位置 | 覆盖 |
|---|---|
| `remote-shared/src/commonTest` | 协议解析、远程会话投影、能力判断、Live 契约与并发、序列遥测映射、相机环境、设备设置、媒体目录策略、共享组件策略和确认失效 |
| `app/src/test` | Android 本机适配、共享 UI 接线、Live 广播/设置适配、帧需求与策略、命令重试、功耗策略、序列遥测与离线草稿、相机环境、目标库、媒体/FITS 导入与批量、地点与时间、调速门控和权限/会话 |
| `app/src/androidTest` | 共享页面渲染、可访问性、手势/返回、长按停止、点动布局、手机跟随门控、调速门控、Live 设置、目标库、导星/序列/器材/媒体/叠加/星图入口；`CapturePortraitInstrumentedTest` 保留弹层竞态修复 |
| `scripts/remote_web` | 模拟 Host + 15 组严格 CSP Chromium、Playwright WebKit 26.0 smoke、20 并发 Live 负载、共享导航与 Live 公开页回归；最终结果见“最终构建与三端验收结果” |
| `.github/workflows/wasm-web.yml`、`scripts/verify_remote_web_bundle.py` | Wasm 生产构建、JVM 测试、bundle/APK 哈希一致性、15 组浏览器回归与 WebKit smoke 的自动化入口；Final10 生产、r12 与手机包 71 个运行时文件一致、0 差异 |

## 性能与长时记录方法

分别测量 Android 本机、一个远程控制端、一个控制端加一个及多个观看端，以及 20 个 Public Live 观众。记录设备型号、系统、浏览器、网络、构建与资源版本，脱敏保存标识。记录冷/热启动传输量和首个可操作画面、点击到接受/设备读回的中位数与 P95、STOP 最坏停机时间、Host CPU/内存/温度/供电/写盘、Live 状态与帧时延、观众数/叠加统计一致性、能效和浏览器内存/失焦恢复。`load_live_broadcast.py` 记录每客户端状态/帧请求结果、累计字节、失败、RSS、容量探针、换码/停止后 401 与静默窗口无新帧。Final10 S22 的 20 并发 Live 端到端已通过，真实器材长时负载与热功耗仍需现场测量。观看端负载上升时先降低观看刷新率，保障控制与采集。短时模拟器结果不能替代整夜息屏、USB 供电、真实器材和真机 Safari 验收。
