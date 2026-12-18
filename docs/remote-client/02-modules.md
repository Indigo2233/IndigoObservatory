# 模块依赖与共享边界

[研究索引](README.md) · 本文给出静态扫描与调用路径。共享候选仍需逐项通过双目标编译和交互回归。

## 扫描结果

2026-12-18 工作区快照。使用 [主源码目录](../../app/src/main/java/com/indigo/mobileobservatory/) 下受 Git 管理的 Kotlin 文件，读取工作区内容。按物理行计入注释和空行。未纳入私有覆盖、测试、生成文件和子模块。在研改动可能造成行数变化。

| 路径 | 文件 | 行数 | 直接导入所列平台包 | 导入应用 R | 提及 CameraViewModel |
|---|---:|---:|---:|---:|---:|
| ui/components | 46 | 8,760 | 12 | 30 | 1 |
| ui/screens，含子目录 | 89 | 32,214 | 57 | 71 | 25 |
| ui/viewmodel | 12 | 12,564 | 8 | 5 | 4 |
| ui/theme | 3 | 310 | 0 | 0 | 0 |
| ui 其余 | 6 | 254 | 2 | 0 | 0 |
| **ui 合计** | **156** | **54,102** | **79** | **106** | **30** |
| remote | 11 | 7,888 | 10 | 1 | 2 |
| sequence | 20 | 6,147 | 10 | 1 | 0 |
| media | 26 | 4,198 | 24 | 1 | 0 |
| **全部 Kotlin，含上表** | **591** | **136,229** | **334** | **119** | **34** |

平台包按 import 前缀匹配 `android.`、`java.`、`javax.`、`org.json.` 及 `androidx.activity/camera/core/appcompat/fragment` 各包。UI 另有 43 个文件提及 LocalContext，29 个提及 BackHandler，23 个提及 Bitmap 或 asImageBitmap，8 个直接导入 BuildConfig。计数可重叠。复核时用 `git ls-files` 枚举源码，按路径聚合，再按文件对各项独立计数。此次未解析完整 Kotlin 类型图。

仅替换 Android 导入无法解决传递依赖。UI 中分别有 49、30、25、25、19、17 个文件导入 camera、pointing、mount、astro、sequence、stacking 包。比如 [HistogramView](../../app/src/main/java/com/indigo/mobileobservatory/ui/components/HistogramView.kt) 的绘制已使用 Compose，输入类型 HistogramData 却定义在 camera/FrameProcessor.kt 内。应提取显示所需的柱计数与范围，让采集和统计留在原有处理链。

## 共享边界

| 模块 | 共享内容 | 留在平台或主机 | 主要障碍 |
|---|---|---|---|
| 主题、控件、导航 | 样式、数字输入、页面选择、错误呈现、返回策略 | 系统返回、键盘、窗口尺寸与焦点 | 资源、图标、字体、触摸取消 |
| 远程连接 | 角色、协议、能力、快照、重试与授权失效状态 | Android 扫码和链接校验，浏览器同源 Cookie | 进程与页面生命周期不同 |
| 拍摄与设备 | 参数描述、编辑草稿、可用性、状态反馈 | 主机执行、读回、USB、相机 SDK 与驱动 | 数据类型与实现同文件，设备能力动态变化 |
| 预览与图表 | 通道选择、最新帧序号、缩放、叠加标识、曲线数据 | JPEG 解码、位图释放、GPU 和文件 I/O | Android Bitmap、像素格式、方向及坐标映射 |
| 序列 | 草稿、步骤编辑、验证反馈和进度 | 导入导出适配、Host 执行、持久化和 Rust 决策 | SequenceRuntime 同时涉及 File、NIO、JSON 和硬件 |
| 导星、对焦、叠加 | 设置、图表、选择与任务控制 | Host 采样、闭环、内存准入、原片写入 | 区分局部查看和改变主机状态 |
| 极轴、解析、精度 GOTO | 输入、进度、误差与调整建议 | Host 原片、星表、解算器、运动和样本 | 目前部分采样在客户端界面推进 |
| 星图 | 目标、视场、跟随、选择回调、构图状态 | Android WebView，浏览器图层及消息适配 | 渲染叠层、手势、离线资源和授权 |
| 媒体与修图 | 文件元数据、浏览、配方、操作历史 | 文件选择、保存、编码、可选本地 Rust | 路径指纹、缓存与内存策略 |
| 主机设置与维护 | 仅共享允许远程操作的设置描述 | 热点、系统权限、前台服务、安装更新、修复与硬件诊断 | 不应向浏览器暴露本机系统入口 |
| 手机传感器辅助指向、Iris、模拟观测、太阳重建 | 先列明具体远程需求，复用已存在的结果展示 | 本机传感器、模型、模拟器、重建与文件工作流 | 各自独立验收，避免引入首轮依赖 |

## 状态与动作如何组织

[CameraViewModel](../../app/src/main/java/com/indigo/mobileobservatory/ui/viewmodel/CameraViewModel.kt) 约 8,367 行，继承 AndroidViewModel。它同时管理设备、本机状态、远程切换和任务。建议按一次操作需要的最小状态和动作逐项抽取接口。避免把全部成员原样搬到单个跨平台接口。

| 状态归属 | 例子 | 切换设备或丢失权限时 |
|---|---|---|
| Host 事实 | 相机读回值、序列实际阶段、架台运动、叠加计数 | 重新同步，过期值加时间标记 |
| 当前会话 | 权限、协议、能力、请求中的操作、授权代次 | 撤销写入能力，丢弃上一连接的迟到结果，清除私有状态 |
| 当前客户端 | 所选页面、缩放、未提交输入、编辑配方 | 与 Host 身份隔离，草稿禁止自动提交 |
| 当前平台 | File、Bitmap、Context、WebView、浏览器下载句柄 | 随平台生命周期关闭与释放 |

Android 本机、Android 远程、Web 远程消费相同的界面状态。共享交互只发出动作。Android 本机会话调用原设备编排，远程会话根据权限提交协议命令。观看端只接收公开数据模型，界面不构造控制操作。共享 UI 可以依据能力隐藏系统专属功能。

## 三条调用路径

### 1. 相机增益，首选验证功能

- [CameraParameterControls](../../app/src/main/java/com/indigo/mobileobservatory/ui/components/CameraParameterControls.kt) 的 CameraNumberField 通过参数接收值和回调，适合作为共享控件候选。失焦时会提交修改，验证软键盘完成、切页和权限丢失时的顺序。
- CameraViewModel.setGain 将远程请求转换为 RemoteCommand.SetGain。本机路径保留设备写入。RemoteCommandCodec 将其编码为 `gain.set` 和 `value`。主机根据真实设备能力处理。
- [RemoteSessionMirror](../../app/src/main/java/com/indigo/mobileobservatory/ui/viewmodel/RemoteSessionMirror.kt) 将遥测转换成现有设备类型。建议逐步把输入改成范围、步长、离散值、可写性和实际值组成的共享数据。协议的宽范围校验不能替代相机能力检查。
- 验收时用同一个控件覆盖三种运行模式。编辑过程中发生接管，失焦不能发出命令。提交成功仍要回读。先以虚拟设备或测试替身验证。

### 2. 序列，复用已存在的分界

[RemoteSequenceSessionImpl](../../app/src/main/java/com/indigo/mobileobservatory/ui/viewmodel/RemoteSequenceSessionImpl.kt) 已经把简单序列配置或高级文档上传与启动分开。CameraViewModel 通过 attachRemote 切换。可先提取 [SequenceRuntime](../../app/src/main/java/com/indigo/mobileobservatory/sequence/SequenceRuntime.kt) 中的会话约定与草稿类型，保留本地执行器和文件目录。配置成功后若发生交接，旧端不得继续启动。新端看到已配置与正在执行两个不同状态。

### 3. 后期处理，分离相册与算法

[PlayerScreen](../../app/src/main/java/com/indigo/mobileobservatory/ui/screens/PlayerScreen.kt) 直接使用 File、编辑 ViewModel 和 Android 文件操作。先共享作品描述、编辑参数和导出状态，保留平台文件来源。原始样本处理、存储与内存准入见[计算分工](04-computation.md)。

## 新功能维护规则

- 仅改交互或布局时改共享页面，Android 和 Web 各自编译和验收。
- 新增设备能力时同步定义共享动作、结果与能力声明，在 Host 校验和执行。旧 Host 缺失能力时关闭相关操作。单独测试观看端的数据与请求限制。
- 新增 USB、系统权限、原生文件处理或浏览器互操作时，在有需求的平台实现。无平台支持时明确显示可用范围。
- 页面迁移以单个完整操作收尾。避免长期维护两个增益控件、两套命令字符串或两套科学计算。

## 实现记录（2026-12-19）

`remote-shared/` 已建立 `androidTarget()` 与 `wasmJs` 两个目标，共享状态模型、JSON 协议解析与命令编码、Ktor 会话、轮询重连、手动移动租约、控制权申请/心跳/释放/接管和 Compose 工作区页面。Android 端通过 `SharedRemoteWorkspace` 与浏览器使用同一组 `Remote*Panel.kt`；平台差异限制在 `Platform.android.kt`（OkHttp、BitmapFactory、MediaStore）和 `Platform.wasmJs.kt`（浏览器同源会话、Skia 解码、锚点下载）。Host 设备控制、采集、导星、叠加、解算、太阳线扫和重建继续留在原 Android/Rust 生产路径，没有在共享模块中复制算法。
