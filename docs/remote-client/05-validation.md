# 验证顺序与退出条件

[研究索引](README.md) · 本文定义验证范围、退出条件和复测入口。模拟 Host、Android 模拟器、桌面 Chromium 与真实器材属于不同验收环境。最终验收结果见本页“统一验收结果”与“最终构建与三端验收结果”。

## 验证范围

- Android/Wasm 编译、共享模块与调用点检查。
- 应用与共享 JVM 测试、Android 仪器测试、Chromium 浏览器回归和真机现场验收。
- 控制席位/只读隔离、目标库与媒体库、FITS 序列目录与批量操作、手机浏览跟随与光路安全、地点与时间内联面板、离线序列草稿、调速能力门控、星图 FOV/旋转器角度 Host Rust 调用、旧 Host 降级和设备安全。

## 统一验收结果

最终验收与复审结果按实际执行结果记录。

| 项目 | 检查重点 | 回归入口 | 结果 |
|---|---|---|---|
| 手机浏览跟随 | 样本超过 1 秒、拖动或切回架台跟随会暂停；手机姿态不能启用未验证光路跟随；UI 仪器测试隔离模拟器姿态节拍 | `StarMapPanelInteractionTest`、`scripts/tests/star-map-interaction.test.cjs` | JS 回归通过：退出码 0，19/19 项测试通过，99 次运行时断言，0 失败（含过期姿态暂停与恢复）；Android 仪器 `r6Star` 15/15，定向用例 `phoneBrowseSwitchHasAccessibleLabelAndNeverEnablesUnverifiedOpticalFollow` 通过 |
| 地点与时间 | 三端共用内联 `MountSiteTimePanel`，读取、应用、取消、系统返回、Escape 与全部动作可用，关闭后主语义 Owner 保持 | `MountSiteTimeAccessibilityTest`、`scripts/remote_web/test_shared_navigation.py` | 通过：app 2221 项 JVM 0 失败；Web `shared_navigation` 分组合入严格 CSP 13/13 组 |
| 媒体编辑与 FITS | 非目录 JPG/JPEG/PNG/FIT/FITS 可编辑，本机 `onLocalEdit` 可打开可编辑 JPG；FTS 仅 Host 预览；FITS 目录隐藏单文件动作；本机批量分享/导出/移入回收站按能力启用 | `MediaParityPolicyTest`、`MediaParityWiringTest`、`MediaSolveShareInstrumentedTest` | 共享与应用 JVM 通过：`remote-shared` 148 项、`app` 2221 项，均 0 失败；Android 仪器 `r6Extra` 72/72，目录动作、只读门控及本地编辑槽位定向用例通过 |
| 离线序列草稿 | 新增或编辑曝光保持待提交，保留 Host 修订与基线；离线脏草稿显示保留提示；修订或草稿冲突使旧确认失效 | `RemoteSequenceEditBindingTest`、`SequenceActionGuardTest`、`RemoteSequenceDraftTest` | 通过：`remote-shared` 148 项 JVM，0 失败 |
| 调速门控 | `canSetSlewRate` 缺失时星图与拍摄不显示可选速度菜单和下拉箭头，保留当前速度读数、方向点动与松手停止；赤道仪卡片和太阳硬件页的速度芯片按能力禁用 | `StarMapSlewRateGateTest`、`StarMapSlewRateGateWiringTest`、`CapturePageSharingTest` | 通过：`remote-shared` 148 项、`app` 2221 项 JVM，均 0 失败 |

## 最终构建与三端验收结果

2026-12-20 已确认结果如下：

| 项目 | 最终结果 | 证据 |
|---|---|---|
| 全量编译 | `BUILD SUCCESSFUL in 20m 6s` | `out/parity/unifyR6.log` |
| `remote-shared` JVM | 148 项，0 失败、0 错误、0 跳过 | `remote-shared/build/test-results/testDebugUnitTest` |
| `app` JVM | 2221 项，0 失败、0 错误、0 跳过 | `app/build/test-results/testDebugUnitTest` |
| 星图 JS 交互回归 | 退出码 0；19/19 项测试通过，99 次运行时断言，0 失败；包含过期姿态暂停与恢复断言 | 本轮运行 `node scripts/tests/star-map-interaction.test.cjs` |
| 生产 Wasm | `9e59a3f1035a476733ad.wasm`（12,083,511 字节，20:12:50） | `remote-shared/build/dist/wasmJs/productionExecutable`、`out/parity/unifyR6.log` |
| 严格 CSP Web | 13/13 组通过，`SUMMARY failures=0` | `out/parity/uR6Web.log` 与 13 份 `out/parity/uR6-*.log` |
| S22 真机本机可见 Chromium | 通过；独立包 `v1.2.0-sequence` build80；15 条 `[PASS]`；`parity-check.jpg` 两次打开均收到真实预览 GET HTTP 200 JPEG（8,409 字节，`X-Indigo-Frame-Count=1`），浏览器 Back 后又通过新的预览 GET 复核两次；无未捕获页面错误 | `bin/Installer/IndigoObservatory_sequence_phone_v1.2.0-sequence-build80.apk`、`out/parity/r6S22.log` |
| Android 模拟器最终结果 | 通过：`r6Extra` 72/72、`r6Star` 15/15、`r6Rest` 117/117、`r6Push` 31/31；合计执行 235 次，按 `class#method` 去重 234 项全部通过，0 失败、0 跳过、0 负状态码 | `out/parity/r6-emulator-summary.txt`、`out/parity/r6Extra.log`、`out/parity/r6Star.log`、`out/parity/r6Rest.log`、`out/parity/r6Push.log` |
| 最终复审与 HEAD | reviewId `cr-20261220-160811-f9ca62`，turn 3 `completed`，`findings=[]`；最终 HEAD `2d5c32d4`（`2d5c32d4f49a9f173e4d47c1d4ef2363037da305`） | `out/parity/unifyReview3.log` |

## 验收类别与重点

| 类别 | 覆盖重点 | 通过条件 |
|---|---|---|
| Android/Wasm 编译 | 共享页面、会话适配器、平台槽位、资源文件 | 三端源码集无编译错误；Android 与 Wasm 均覆盖共享模块和调用点 |
| JVM / 协议 / 状态测试 | 控制申请/释放/接管、只读投影、目标库、媒体预览帧与 FITS 序列目录、批量操作、调速门控、对焦测量、FOV、旋转器角度 RPC、设备设置、序列修订与确认失效 | 关键权限与状态转换有可重复断言；失败不靠放宽测试消失 |
| Android 仪器测试 | 共享页面渲染、可访问性、长按停止、点动与状态提示布局、调速缺能力场景、目标库、媒体/FITS 批量、导星/序列/器材/叠加/星图入口、系统权限和缓存生命周期 | 在 API 34 x86_64 模拟器与目标真机分别记录，不互相替代 |
| 浏览器/Web | 共享 Compose Wasm、Cookie/控制权、目标库、媒体授权预览帧、下载/上传、导星/序列/叠加操作、星图 FOV/旋转器角度、只读约束与平台槽位隐藏 | Chromium 模拟 Host 验收当次生产 Wasm；Safari 再单列 WebKit/WasmGC/软键盘/触摸结果 |

## 复测入口

在 Windows 工程根目录执行。复测命令需串行运行，避免多个 Gradle 进程争用 Android 库：

```powershell
.\gradlew.bat :remote-shared:compileKotlinWasmJs :remote-shared:compileDebugKotlinAndroid :app:compileDebugKotlin :app:compileDebugAndroidTestKotlin
.\gradlew.bat :remote-shared:testDebugUnitTest :app:testDebugUnitTest
.\gradlew.bat :remote-shared:wasmJsBrowserDistribution
.\Build.ps1 -NonCommercial
```

浏览器回归使用模拟 Host 与生产 Wasm 分发，至少保留下列主题的分组结果：控制申请/只读隔离、共享目标库、拍摄预览与对焦、导星与序列编辑/确认/冲突、叠加控制与保护区域、星图 FOV/旋转器角度/时间/目标、解析/极轴/太阳、媒体预览/播放/下载/上传、FITS 序列目录动作边界以及权限撤销后的写操作阻断。具体脚本和产物路径以当次构建记录为准。

Android 仪器测试应覆盖与共享页面相关的入口、只读门控、返回/旋转恢复、长按停止、点动控件在状态提示出现时不重排或提前中断、`canSetSlewRate` 缺能力时隐藏调速菜单且保留点动/松手停止、设备入口不误跳星图、Host 预览帧请求合法、导星设置、序列简单/高级编辑、设备连接与文件权限、媒体/FITS 序列与批量操作、叠加面板、目标库和星图旋转器角度控件。真实设备验收需有人值守并能立即停止，不以模拟器替代硬件安全验证。

## 未验收与现场边界

- Safari 18.2+、其他 iOS WasmGC/Skia 浏览器、软键盘和触摸行为的真机验证。
- 真实相机、赤道仪、导星相机、滤镜轮、调焦器、旋转器（含角度映射与校准迁移）、电源盒、太阳器材和 USB Hub 供电。
- 真实网络下的接管、旧命令拒绝、弱网大文件、在途下载取消、长时间息屏 6～8 小时、热稳定性和热点切换。
- 浏览器无 Rust Wasm 时所有本地算法缺失能力的正确降级，以及旧 Host 缺少预览/对焦/FOV/旋转器角度/设置能力时的界面提示。
- Android 本机旧版远程工作台和兼容路径；共享页面覆盖不等同于旧入口全部流程已等价。

## 控制权与故障测试矩阵

| 场景 | 预期结果 | 重点证据 |
|---|---|---|
| 两台控制资格端同时申请或显式接管 | 恰好一台获得控制；旧凭据和旧代次被拒绝 | Host 控制状态、拒绝码、旧页转只读 |
| 同 Cookie 多标签、扫码/观看端混用 | 标签凭实例隔离，观看端只得到公开数据 | 实例标识、状态投影裁剪 |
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
| `remote-shared/src/commonTest` | 协议解析、远程会话投影、调速能力判断、导星细节、序列草稿/动作、设备设置、媒体目录策略、共享组件策略和确认失效 |
| `app/src/test` | Android 本机适配、共享 UI 接线、目标库、媒体/FITS 序列与批量、地点与时间面板、调速门控、权限/会话、远程控制器、媒体/序列/叠加/解析/太阳逻辑 |
| `app/src/androidTest` | 共享页面渲染、可访问性、手势/返回、长按停止、点动布局、手机跟随门控、调速门控、目标库、导星/序列/器材/媒体/叠加/星图入口 |
| `scripts/remote_web` | 模拟 Host + Chromium 的端到端 Web 回归；最终结果见“最终构建与三端验收结果” |

## 性能与长时记录方法

分别测量 Android 本机、一个远程控制端、一个控制端加一个及多个观看端。记录设备型号、系统、浏览器、网络、构建与资源版本，脱敏保存标识。记录冷/热启动传输量和首个可操作画面、点击到接受/设备读回的中位数与 P95、STOP 最坏停机时间、Host CPU/内存/温度/供电/写盘和浏览器内存/失焦恢复。观看端负载上升时先降低观看刷新率，保障控制与采集。短时模拟器结果不能替代整夜息屏、USB 供电和真实器材验收。
