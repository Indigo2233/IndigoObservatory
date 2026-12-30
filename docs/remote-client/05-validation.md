# 验证顺序与退出条件

[研究索引](README.md) · 本文定义验证范围、退出条件和复测入口。模拟 Host、Android 模拟器、桌面 Chromium、Windows Playwright WebKit 与真实器材属于不同验收环境。最终验收结果见本页“统一验收结果”与“最终构建与三端验收结果”。下文历史验收数据对应 `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`，第三轮复审 `cr-20261221-150216-b1214b` turn 3 状态 `completed`、`findings=[]`。最终验收、签名产物与 Android 模拟器结果已全部回填。

## 指向来源整合的增量验证

此节下列计数对应 `main@0f08e86b62fd` 上的本地 P0–P2 初次验收。后续复审、模拟 Host 覆盖范围和增量测试另见[指向来源计划第 9.6 节](../POINTING_SOURCE_INTEGRATION_PLAN.md)。下方旧发布版本的签名、S22、WebKit 与其他验收结果不覆盖此次改动。

- 主应用 2,553 项、共享模块 276 项 JVM 测试均通过，无跳过。远程序列读写互斥用有效旧文件验证，另测缺少类型的文档不能下发至旧 Host。
- 使用生产 Compose Wasm、桌面 Chromium、严格同源 CSP 和模拟 Host，15 组通过。校验了生产分发的 83 个文件和两个 Wasm 模块。本地调试 APK 按项目配置另用开发分发，82 个 Web 文件逐个核对一致。两组 Python 验证脚本自测各 7 项通过。证据在本机忽略目录 `build/pointing-p12/` 下的 `web-verify.log`、`web-current.log` 和 `web-current/artifacts/`。
- 共享导航实际点击目标、选择辅助来源、核对确认、发送命令。检查旧确认失效时不会再提交。弹窗关闭后曾读到浏览器保留的旧无障碍树，改为检查当前可交互页面和 Host 命令记录，保留了真实点击。
- Android 8.0、14 两台模拟器在本机回环使用实际 HTTP 服务、控制租约、Host 分派和共享客户端。未持权时无辅助记录，申请控制后用导星相机完成 6 帧目镜居中，释放后记录消失。相机与架台是测试设备，跳过热点和前台服务的启动。两台各 147 项去重后的仪器结果中均含这条用例，见 `retest26.log`、`retest34.log`。
- 远程控制还需用真实 Android Host 验证端到端配对、断线接管、新旧版本互连、实体相机复锁与 STOP。浏览器取得 Host 的测量快照，不能用客户端姿态更新，也不能远程建立安装标定。详见[指向整合复核与验收记录](../POINTING_SOURCE_INTEGRATION_PLAN.md#95-p1-与-p2-接入及整体复核)。

## 验证范围

- Android/Wasm 编译、共享模块与调用点检查。
- 应用与共享 JVM 测试、Android 仪器测试、Chromium 浏览器回归和真机现场验收。
- 控制席位/只读隔离、独立 `/live` 公开广播与 `indigo_live` 会话、20 观众上限和旧 Cookie 401、公开白名单与来源隔离、暂停/继续/换码/停止。
- 按需帧编码与 5 秒需求、可见预览 2 秒条件心跳、ETag 304、热降级、同通道单在途编码与来源缓存、单调帧序号和撤权/切页清理。
- 共享命令稳定 `commandId` 重试、`minimumClientVersion` 与能力门控、确定性拒绝/撤权后停止重试。
- 序列自动对焦进度、历史与高度曲线、只读高度门控、高级读取响应复核、离线草稿与恢复一致性、相机环境控制、虚拟观测、Android 远程媒体导入和 Web `localStorage` 星图偏好。
- 目标库与媒体库、FITS 序列目录与批量操作、手机浏览跟随与光路安全、地点与时间内联面板、调速能力门控、星图 FOV/旋转器角度 Host Rust 调用、旧 Host 降级和设备安全。

## 统一验收结果

最终验收结果已确认：Rust `observatory_domain` 62 项通过；`remote-shared` 与 `app` JVM 测试通过；生产 Wasm 为 `49f8c4114284a83ae13a.wasm`（12,298,361 字节）与 `bccfa839aa4b38489c76.wasm`（8,405,319 字节）；最终签名 Release 包 60,589,928 字节，SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`；严格 CSP Chromium 15/15、Playwright WebKit 26.0 smoke 2/2；Android 模拟器 Extra 76/76、Rest 117/117、Push 31/31、Star 15/15，导航/生命周期 52 项 51 通过、1 项预期跳过、0 失败；S22 正式包浏览器远控与扫描设备检查 PASS。真实 Safari 与真实器材现场边界继续单列。

| 项目 | 检查重点 | 回归入口 | 结果 |
|---|---|---|---|
| 手机浏览跟随与调速 | 样本超过 1 秒、拖动或切回架台跟随会暂停；手机姿态不能启用未验证光路跟随；`canSetSlewRate` 缺失时隐藏速度菜单，保留读数、点动和松手停止 | `StarMapSlewRateGateTest`、`StarMapSlewRateGateWiringTest`、`CapturePageSharingTest`、`CapturePageStateTest`、`StarMapPanelInteractionTest` | 最终验收 JVM 通过，Android 模拟器最终 PASS |
| 地点与时间 | 三端共用内联 `MountSiteTimePanel`，读取、应用、取消、系统返回、Escape 与全部动作可用，关闭后主语义 Owner 保持 | `MountSiteTimeAccessibilityTest`、`scripts/remote_web/test_shared_navigation.py` | 最终验收通过：JVM 0 失败，`shared_navigation` 计入严格 CSP 15/15 |
| 媒体、导入与 FITS | 非目录 JPG/JPEG/PNG/FIT/FITS 可编辑，本机 `onLocalEdit` 可打开可编辑 JPG；FTS 仅 Host 预览；FITS 目录隐藏单文件动作；Android 远程按 `files.import` 流式导入并支持取消；本机批量分享/导出/移入回收站按能力启用 | `MediaParityPolicyTest`、`MediaParityWiringTest`、`MediaSolveShareInstrumentedTest`、`RemoteClientProtocolTest`、`RemoteHttpServerTest` | 最终验收 JVM 通过，Android 模拟器最终 PASS |
| 离线序列与遥测 | 新增或编辑曝光保持待提交，保留 Host 修订、原草稿与用户编辑的构造顺序；离线保留并在恢复后继续核对一致性；Host `autofocus` 进度、历史与 `altitudeCurve` 映射到共享页，旧 Host 缺字段保持空值或不可用；只读高度按钮受 `canControl && capabilities.sequence` 与 `actions.enabled` 门控；高级读取响应复核会话/修订/模式 | `RemoteSequenceEditBindingTest`、`SequenceActionGuardTest`、`RemoteSequenceDraftTest`、`RemoteSequenceTelemetryTest`、`RemoteSequenceTelemetryWiringTest` | 最终验收通过：JVM 测试 0 失败 |
| 独立公开 Live | `/live` 与 `/live?code=...` 建立独立 `indigo_live` Cookie；15 秒活跃、30 分钟保留、256 条保留、20 活跃观众；`main`、`stack`、`compare` 来源；白名单字段；暂停/继续/换码/停止；换码或停止后旧 Cookie 401，Host 摄影继续，全局 STOP 保持可用；Live 页面全屏、红光、受许保存预览且无控制入口 | `RemoteLiveBroadcastTest`、`RemoteLiveContractTest`、`RemoteLiveControllerConcurrencyTest`、`RemoteLiveBroadcastSettingsAdapterTest`、`RemoteLiveBroadcastUiStateTest`、`RemoteLiveBroadcastSettingsPanelInstrumentedTest`、`scripts/remote_web/test_live_public.py` | 最终验收通过：JVM 0 失败，`live_public` 计入 15/15（含隐藏超过 15 秒后恢复），S22 正式包安装与浏览器远控验收 PASS，Android 模拟器最终 PASS |
| 帧需求与热策略 | Host 5 秒帧需求、可见预览首帧与 2 秒条件心跳、304 不重复解码、状态轮询不编码、热状态降频、Live 约 1 FPS 及热降级、同通道单在途与缓存复用、旧帧丢弃 | `RemoteFrameEncodingPolicyTest`、`RemoteWorkspaceFrameDemandTest`、`RemoteLiveBroadcastTest`、`RemoteWorkspaceController` 与 `RemoteHttpServer` 联调用例 | 最终验收 JVM 通过 |
| 命令重试与门控 | 暂态传输异常或 408/425/429/500/502/503/504 重试同一 `commandId` 与正文；等待后复核会话、控制凭据和授权代次；确定性拒绝、业务失败、释放、接管或撤权后不重试且不写回旧反馈；低于 `minimumClientVersion` 和能力缺失时受限 | `RemoteCommandRetryClientTest`、`RemoteProtocolTest`、`RemoteCapabilityGateClientTest`、`RemoteHttpServerTest` | 最终验收 JVM 通过 |
| 相机环境与宿主控制 | 加热器/风扇只在 `camera.environment` 与真实通道成立时显示，档位按 Host 最大值限幅，只读/无能力不可写；虚拟观测按能力、控制权与忙碌门控；Host 运行区域可确认收回远程控制权；低存储按实际存储根检查，后台受限告警清楚 | `RemoteCameraEnvironmentTest`、`RemoteCapabilityGateClientTest`、`CaptureVirtualObservationStartTest`、`RemotePowerPolicyTest`、`RemotePowerWarningWiringTest`、`RemoteLiveBroadcastSettingsAdapterTest` | 最终验收 JVM 通过，Android 模拟器最终 PASS |
| 浏览器与 WebKit | 15 组严格 CSP Chromium 覆盖共享页面、Live、导航、媒体、序列、叠加、解析、太阳与星图偏好；Playwright WebKit 26.0 smoke 验证严格 CSP 下的页面加载、公开 Live、渲染与基本只读交互；生产与模拟器应用包 71 个运行时文件一致 | `scripts/remote_web/run_strict_csp_suite.py`、`scripts/remote_web/test_webkit_smoke.py`、`scripts/verify_remote_web_bundle.py` | 最终验收通过：严格 CSP Chromium 15/15（含 `live_public` 隐藏超过 15 秒后恢复），WebKit smoke 2/2；WebKit 26.0 仅近似，不等同真 iPhone/iPad Safari |
| 旧版页面帧需求 | pagehide 清空请求，非 persisted pageshow 不复活，bfcache 返回后恢复轮询与帧需求 | `scripts/tests/remote-legacy-frame-demand.test.cjs` | 最终验收 Node PASS |

## 最终构建与三端验收结果

最终代码、复审、签名构建与模拟器、S22 验证结果如下：

| 项目 | 最终结果 | 证据 |
|---|---|---|
| 最终代码与复审 | `HEAD 8b67033f69c0a29cdaef056b2bef1eac0d46bf1d`；reviewId `cr-20261221-150216-b1214b`，turn 3，状态 `completed`，`findings=[]` | `git rev-parse HEAD`、`out/parity/mergeHorizonReview3.log` |
| Rust 计算核心 | `observatory_domain` 62 项通过，0 失败 | `out/parity/mergeHorizonRust.log` |
| Android 调试/测试构建 | JVM 测试通过；输出最终模拟器应用与仪器测试 APK | `out/parity/mergeHorizon.log` |
| 最终签名 Release 构建 | `BUILD SUCCESSFUL in 9m 31s`，退出码 0；`Build.ps1 -Release -NonCommercial` 完成签名链、指纹和包校验 | `out/parity/final-release-build.log` |
| 最终签名 Release 包 | `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk`，60,589,928 字节，SHA-256 `da6878266a790a39077513d8460a246033e6206c113fbd7ea1f739d7a05a26a8`；包名 `com.indigo.mobileobservatory`，`versionCode=80`，`versionName=1.2.0` | `out/parity/final-release/`、`out/parity/final-release-build.log` |
| 签名验证 | Android 8（SDK 26–27）由旧证书 `bc4b926780ae1826eb2b66c3c2bea99a546bac91f5bc9f6274547680cc86c374` 验证；Android 9+（SDK 28+）由维护者证书 `46a82d0f1ba2989f42448b7ef9845a8283a9a2cb8e8938bb49a7bae3a27aaa3a` 验证 | `apksigner verify --min-sdk-version 26/28`、`out/parity/final-release/…build-info.txt` |
| 生产 Wasm | `49f8c4114284a83ae13a.wasm`，12,298,361 字节，SHA-256 `14ca74bbc330461590586f4c805036b022aaa2b8e447417d3b114f1ca8d2eb6e`；`bccfa839aa4b38489c76.wasm`，8,405,319 字节，SHA-256 `09ee5d3dcae24a6c90a811999dcc1287e8a669e2deed14e23c7ebd2068e8f73d` | `remote-shared/build/dist/wasmJs/productionExecutable`、`out/parity/mergeHorizon-emulator-app-webreport.json` |
| 模拟器应用 APK | 90,527,040 字节，SHA-256 `b1090aaa08fe8048b567fbd428817b82a2007cbacb89ff049dfb688443550e67` | `out/parity/mergeHorizon-emulator-app.apk`、`out/parity/mergeFinalHorizon-emulator-final-summary.txt` |
| 最终仪器测试 APK | 6,782,435 字节，SHA-256 `8a264f43781baf99a4e6ff9a5fc1996d4ce77463c8e7365357efb115c596bf63` | `out/parity/mergeFinalHorizon-androidTest.apk` |
| Bundle 校验 | 生产与模拟器应用包 71 个运行时文件一致，0 缺失、0 多余、0 不一致 | `out/parity/mergeHorizon-emulator-app-webreport.json` |
| 严格 CSP Chromium 15 组 | 15/15 通过，0 失败，含 `live_public` 隐藏超过 15 秒后旧 Cookie 恢复 LIVE 并取得新帧 | `out/parity/mergeHorizon2-strict-csp.log` |
| Playwright WebKit 26.0 smoke | 2/2 通过（live、workspace），14 项检查全部通过，加载 71 文件分发 | `out/parity/mergeHorizon-webkit-smoke.log`、`out/parity/mergeHorizon-webkit-smoke/summary.json`；Windows WebKit 仅近似，不等同 Apple Safari |
| Android 模拟器分组 | Extra 76/76、Rest 117/117、Push 31/31、Star 15/15（Star 使用最终测试 APK，98.103s） | `out/parity/mergeFinalHorizon-extra.log`、`out/parity/mergeFinalHorizonRest.log`、`out/parity/mergeFinalHorizonPush.log`、`out/parity/mergeFinalHorizonStar-gpu-final.log` |
| Android 导航/生命周期 52 项 | 8 个类在独立 instrumentation 进程运行：51 通过、1 项按 `Assume` 跳过（`nativeMapCanConfigureTheSameOpticalSetupWithoutStellarium`，Stellarium 启用构建）、0 失败；使用最终测试 APK | `out/parity/mergeFinalHorizon-nav-gpu-final-summary.txt`、`out/parity/finalNavBatches/` |
| S22 正式包安装 | `com.indigo.mobileobservatory` 从旧 build80 覆盖安装最终签名包成功，保留数据；`versionCode=80`、`versionName=1.2.0`、`lastUpdateTime=2026-12-21 20:37:18` | `out/parity/final-release/IndigoObservatory_android_v1.2.0-build80.apk`、`adb shell dumpsys package` |
| S22 浏览器远控 | PASS：共享五工作区、控制权申请/释放、媒体详情返回、赤道仪入口在器材内打开详情且不跳星图、星图显式进入和工具页；扫描设备无 `command accepted` 提示，保持器材/拍摄状态可用 | `out/parity/s22-final-browser.log`、`out/parity/s22-final-scan.log` |
| Node 旧版页面帧需求 | PASS | `scripts/tests/remote-legacy-frame-demand.test.cjs` |
| 历史 20 并发 Live 负载 | 历史 Final10（提交 21bb802e）结果：20 独立会话，0 失败，容量 503，换码后旧 Cookie 401；本轮提交未重跑该 20 并发负载 | `out/parity/s22-final10.log`、`load_live_broadcast.py` |

## 验收类别与重点

| 类别 | 覆盖重点 | 通过条件 |
|---|---|---|
| Android/Wasm 编译 | 共享页面、会话适配器、平台槽位、资源文件、新增 Live 与序列/环境/媒体入口 | 最终 Release 签名构建、模拟器分组与导航专项通过 |
| JVM / 协议 / 状态测试 | 控制申请/释放/接管、只读投影、命令重试、帧需求与热策略、Live 会话/来源/白名单、序列遥测与只读高度、相机环境、离线草稿、媒体/FITS 与批量、目标库、设备设置和确认失效 | `remote-shared` 与 `app` JVM 测试通过，0 失败 |
| Live 与并发隔离 | 独立 `indigo_live` Cookie、15 秒活跃、30 分钟保留、256 条上限、20 活跃观众、容量 503、暂停 409、换码/停止 401、公开字段白名单、非公开来源 403、摄影继续 | 单元/契约测试与 `live_public` 严格 CSP 回归通过；S22 正式包浏览器远控通过；20 并发历史结果标注为较早提交证据 |
| 可靠性与遥测 | 5 秒帧需求、2 秒条件心跳、304、切页/后台/撤权清理、热降级、单在途编码、命令重试与撤权中止、`minimumClientVersion`、缺字段旧 Host、重连清空旧状态、旧版 bfcache 帧需求恢复 | JVM 与 Node 回归通过；模拟器最终通过 |
| Android 仪器测试 | 共享页面渲染、可访问性、长按停止、点动与状态提示布局、调速缺能力、目标库、媒体/FITS 批量、导星/序列/器材/叠加/星图入口、Live 设置、系统权限与缓存生命周期 | Extra 76/76、Rest 117/117、Push 31/31、Star 15/15；导航 52 项 51 通过 + 1 预期跳过、0 失败 |
| 浏览器/Web | 共享 Compose Wasm、Cookie/控制权、Live 公开页、目标库、媒体授权预览帧、下载/上传、导星/序列/叠加、星图 FOV/旋转器角度与偏好、只读约束和平台槽位隐藏 | 严格 CSP Chromium 15/15、Playwright WebKit 26.0 smoke 2/2；WebKit 26.0 仅近似，Safari 18.2+ 真机另列 |

## 复测入口

在 Windows 工程根目录执行。复测命令需串行运行，避免多个 Gradle 进程争用 Android 库：

```powershell
.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\Build.ps1 -NonCommercial
python -B scripts/verify_remote_web_bundle.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --report-out out/parity/bundle-verification.json
python -B scripts/remote_web/run_strict_csp_suite.py --logs-dir out/parity/mergeHorizon-strict-csp --artifacts-dir out/parity/mergeHorizon-strict-csp-artifacts
python -B scripts/remote_web/test_webkit_smoke.py --dist-dir remote-shared/build/dist/wasmJs/productionExecutable --mode both --artifacts-dir out/parity/mergeHorizon-webkit-smoke
python -B scripts/remote_web/load_live_broadcast.py --start-mock --duration 30 --rotate --json-out out/parity/mergeHorizon-live-load.json
```

浏览器回归使用模拟 Host 与生产 Wasm 分发，15 组严格 CSP Chromium 覆盖 `mount`、`portrait`、`media_frames`、`capture_panel`、`media_upload`、`observing_tools`、`sequence_stack --safety`、`polar_samples`、`guide_stack_details`、`advanced_sequence`、`solar_reconstruction`、`idle_redraw`、`shared_navigation`、`live_public` 与 `star_map_preferences`；最终验收 15/15、0 失败，`live_public` 验证隐藏超过 15 秒后旧会话保留并恢复 LIVE 与取新帧。Playwright WebKit 26.0 smoke 检查严格 CSP 下的公开 Live 与共享工作区加载、渲染、可访问性定位和基本只读交互，最终验收 2/2、14 项检查全部通过。Windows Playwright WebKit 26.0 只提供近似证据，真实 iPhone、iPad Safari 18.2+ 仍需真机复验。

Android 仪器测试最终通过，覆盖与共享页面相关的入口、只读门控、返回/旋转恢复、长按停止、点动控件在状态提示出现时不重排或提前中断、`canSetSlewRate` 缺能力时隐藏调速菜单且保留点动/松手停止、设备入口不误跳星图、Host 预览帧请求合法、导星设置、序列简单/高级编辑、设备连接与文件权限、媒体/FITS 序列与批量操作、叠加面板、目标库和星图旋转器角度控件；导航/生命周期 52 项按 8 个类独立 instrumentation 进程执行，51 通过、1 项按 `Assume` 跳过、0 失败。`CapturePortraitInstrumentedTest` 的修正在弹层断言前暂停模拟相机并等待预览序列稳定，避免后台预览回调驱动 Compose 重组在非主线程创建 Dialog，原断言保留。真实设备验收需有人值守并能立即停止，不以模拟器替代硬件安全验证。

## 未验收与现场边界

- 真实 iPhone、iPad Safari 18.2+、其他 iOS WasmGC/Skia 浏览器、软键盘、触摸、后台恢复与保存预览的真机验证。Windows Playwright WebKit 26.0 不是 Apple Safari。
- 真实相机、赤道仪、导星相机、滤镜轮、调焦器、旋转器（含角度映射与校准迁移）、电源盒、太阳器材和 USB Hub 供电。
- 真实网络下的接管、旧命令拒绝、弱网大文件、在途下载取消、长时间息屏 6～8 小时、热稳定性、后台受限、低存储实际目录和热点切换。
- 真实望远镜与相机器材下 10～20 个 Public Live 观众的长时并发观看、真实热降级，以及采集、导星和写盘影响。历史提交 21bb802e 的 Final10 已用 S22 真机虚拟观测覆盖 20 并发、换码、暂停/恢复、停止与清理并取得 27 PASS 0 FAIL；本轮提交未重跑该 20 并发负载。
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
| `.github/workflows/wasm-web.yml`、`scripts/verify_remote_web_bundle.py` | Wasm 生产构建、JVM 测试、bundle/APK 哈希一致性、15 组浏览器回归与 WebKit smoke 的自动化入口；最终验收生产与模拟器应用包 71 个运行时文件一致、0 差异 |

## 性能与长时记录方法

分别测量 Android 本机、一个远程控制端、一个控制端加一个及多个观看端，以及 20 个 Public Live 观众。记录设备型号、系统、浏览器、网络、构建与资源版本，脱敏保存标识。记录冷/热启动传输量和首个可操作画面、点击到接受/设备读回的中位数与 P95、STOP 最坏停机时间、Host CPU/内存/温度/供电/写盘、Live 状态与帧时延、观众数/叠加统计一致性、能效和浏览器内存/失焦恢复。`load_live_broadcast.py` 记录每客户端状态/帧请求结果、累计字节、失败、RSS、容量探针、换码/停止后 401 与静默窗口无新帧。历史 Final10（提交 21bb802e）S22 的 20 并发 Live 端到端已通过（本轮未重跑），真实器材长时负载与热功耗仍需现场测量。观看端负载上升时先降低观看刷新率，保障控制与采集。短时模拟器结果不能替代整夜息屏、USB 供电、真实器材和真机 Safari 验收。
