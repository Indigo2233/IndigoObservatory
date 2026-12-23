# Iris 应用能力清点基线

2026-12-24 · I1 基线，依据 `main` / `bf64838b`。I1–I6 的软件契约、资源、动作、计算与远程确认路径已落地，现场验收范围见[实施顺序](IRIS_APP_INTEGRATION_PLAN.md#6-实施顺序与退出条件)。本表列出 [Iris 应用交互与远程助手计划](IRIS_APP_INTEGRATION_PLAN.md) 覆盖的现有业务域和源位置。代码中的正式预期清单在 [`IrisBaselineInventory.kt`](../remote-shared/src/commonMain/kotlin/com/indigo/mobileobservatory/iris/capability/IrisBaselineInventory.kt)，覆盖审计用它检查已登记功能与接口范围。

## 清点结论

- 现有共享工作区为星图、拍摄、影像、器材和工具五个一级入口，子任务包含目标库、推镜、解析、指向校准、极轴、导星、序列、实时与后期叠加、太阳线扫和地平障碍。Android 本机、Android 远程和 Web 共享同一组页面与动作接口。
- 远程配置、广播设置、通用设置、序列设置和诊断位于 Android 主机设置页。它们尚不能通过共享工作区打开，登记为仅 Android 主机可用的功能。
- Iris 工具目前包含 `read_state`、`find_feature`、`recommend_targets`、`check_horizon_window`、`read_draft`、`write_draft`、`list_computations`、只读 `compute`、三个本机拍摄动作、五个序列动作、两个导星动作和三个实时叠加动作。`read_state` 通过统一资源分发器读取 10 个子系统快照并返回资源 ID、修订与文本投影；`current_draft` 以外的 11 类共享资源在三端可发现，覆盖草稿、星图、采集、器材、环境、远程、序列、导星、叠加、赤道仪、太阳扫描和板解。`list_computations` 返回 16 个 Rust 内核、`indigo.flat.illumination` v1 策略、12 类资源结构及绑定别名；`compute` 只执行登记计划，缓存键包含资源修订，异步任务可按调用者控制代次观察和取消。本机面板动作经过预检、确认、状态修订复验和证据装配；序列与导星异步任务支持观察与取消。活动控制者远程写工具先创建 Host 持有的确认提案，用户确认后才提交，常用同步动作与登记计算已开放，异步远程启动仍待现场验收。
- 现有远程命令是设备与任务操作的权威清点来源。接入时按业务模块提取语义动作，模型不直接调用 `RemoteCommand` 或传原始 JSON。
- 现有 Rust 科学计算和界面计算由各业务模块持有。通用计算内核、组合计划与统一证据结构已在 I3 落地；异步调度、缓存、持久标准与二维平场端到端方法仍待完成。

## 功能、资源与现有执行来源

| 预期功能 ID | 现有入口与模块 | 可读状态来源 | 现有执行来源 | 接入阶段 |
|---|---|---|---|---|
| `iris.feature.star-map` | `StarMapPage`、`ObservatoryShell`、`StarMapOverlayBridge` | 星图目标、FOV、时间、视场叠加选择 | 共享导航及现有星图动作 | I2 |
| `iris.feature.target-library` | `ObservatoryTargetLibraryPage` | 本地深空、太阳系目标与选择 | 共享目标选择；写入序列需预检 | I2、I4 |
| `iris.feature.push-to` | `ObservatoryPushToScreen`、`MainCameraPushToScreen` | 推镜准备、当前目标、校准与步骤 | 手动或专用校准流程 | I2、I4 |
| `iris.feature.equipment` | `ObservatoryEquipmentWorkspace`、`Equip*` 组件 | 相机、导星相机、赤道仪、滤镜轮、调焦器、平场板、旋转器、电源盒 | 原设备页与远程命令；写入需能力和占用检查 | I2、I4、I6 |
| `iris.feature.capture` | `ObservatoryCapturePage`、`SharedCaptureRuntime` | 设备状态、曝光、增益、偏置、ROI、格式、冷却、录制、计数 | 拍摄页动作与远程相机命令 | I2、I4、I6 |
| `iris.feature.plate-solve` | `SharedPlateSolvePage`、`PlateSolveScreen` | 解析状态、离线库、结果与失败原因 | 原解析流程；算法和宿主计算边界保持 | I2、I4、I6 |
| `iris.feature.pointing-calibration` | `ObservatoryPreparationScreens`、指向校准流程 | 校准步骤、读数和当前误差 | 专用页面与设备校准动作 | I2、I4、I6 |
| `iris.feature.polar-alignment` | `SharedPolarWorkflowPage`、极轴模块 | 校准阶段、三点或极轴解算结果 | 专用页面与 `PolarWorkflow` 远程命令 | I2、I4、I6 |
| `iris.feature.guide` | `GuideWorkspace`、`GuideWorkbench` | 导星相机、曝光、增益、校准、RMS、历史与错误 | 导星页及 `StartGuiding`、校准、选星、设置命令 | I2、I4、I6 |
| `iris.feature.sequence` | `SequenceWorkspace`、共享序列编辑器与原生编辑槽位 | 草稿、运行模式、进度、当前项、异常、模板 | 原序列操作与 `ConfigureSequence`、启停、恢复、模板命令 | I2、I4、I6 |
| `iris.feature.live-stack` | `LiveStackControls`、`PlayerScreen` | 实时叠加任务、参数、帧数、缓冲和终态 | 原实时叠加任务；运行时计算留在 Rust | I2、I4、I6 |
| `iris.feature.post-stack` | 后期叠加共享页、`PlayerScreen` | 后期任务、源文件、参数、进度和终态 | 原后期叠加任务；计算留在 Rust | I2、I4、I6 |
| `iris.feature.solar-scan` | `ObservatorySolarScanScreen`、`SolarHistory` | 扫描准备、模式、进度、历史、试扫和重建 | 专用流程与太阳线扫命令；重建留在 Rust | I2、I4、I6 |
| `iris.feature.horizon-profile` | `ObservatoryHorizonProfileScreen`、`IrisTools.check_horizon_window` | 活动地平档案、方位与遮蔽、目标可见窗 | 原导入、编辑和采样流程 | I2、I3 |
| `iris.feature.media` | `ObservatoryMediaScreen`、`ObservatoryMediaDetailScreen` | 媒体分类、传输、预览、编辑与原片授权 | 平台槽位；导入、删除、编辑和下载分别授权 | I2、I4、I6 |
| `iris.feature.settings-general` | `SettingsScreen` 的 `GENERAL` | 通用设置当前值与保存状态 | 原设置动作；密钥与系统授权不交给模型 | I2、I4 |
| `iris.feature.settings-remote` | `SettingsScreen` 的 `REMOTE`、`RemoteObservatorySettingsPage` | 服务、热点、控制与只读观看连接及广播状态 | 主机原控制动作；观看端不可调用 | I2、I6 |
| `iris.feature.live-broadcast` | `RemoteLiveBroadcastSettingsPanel`、`RemoteLiveBroadcast` | 广播状态、来源、暂停、查看人数、换码与停止 | 主机确认后的广播动作 | I2、I6 |
| `iris.feature.settings-sequence` | `SettingsScreen` 的 `SEQUENCE` | 序列设置草稿与保存状态 | 原设置退出保护与保存动作 | I2、I4 |
| `iris.feature.settings-diagnostics` | `SettingsScreen` 的 `DIAGNOSTICS` | 白名单诊断摘要与状态 | 原诊断页；私有日志不直接交给模型 | I2 |

## 计算与证据源

| 现有计算或结果 | 权威实现位置 | 接入方式 |
|---|---|---|
| 目标推荐、可见性与地平障碍窗口 | Rust `observatory_domain` 与 `IrisSkyLookup`、`DeepSkyCatalog` | I3 统一登记输入、结果类别、假设与证据；模型不自行判断可见性 |
| 视场、像素尺度与旋转器角度 | Rust `observatory_domain` 的 `astro`、`optics` | I3 以类型化数量和几何结果登记，复用现有验证 |
| 序列高度、目标窗口、运行条件与状态 | Rust `observatory_domain` / 序列引擎和现有状态投影 | I3 区分实测、推导、预报与情景，情景不改写运行任务 |
| 对焦读数、ROI 测量与叠加状态 | Rust `planetary_stack`、叠加区域统计 | I3 按输入帧修订、ROI、单位、有效样本和来源登记 |
| 导星指标、校准与漂移 | Rust `phd2_guiding`、现有投影 | I3 登记测量值、采样时段及缺失状态 |
| 极轴、定位、太阳线扫与重建 | Rust 领域 crate、`mjsolex` 子模块 | I3 仅暴露经验证的只读测量或方法，写入仍走独立动作 |
| 时间窗与计划比较 | Rust `observatory_domain/src/computation.rs` 已有时间、数量、聚合、记录组合、阈值、ROI 和分块统计内核 | I3 已有组合执行与单测；待加 Host 调度、标准持久化和平场端到端方法 |

## 审计状态

`IrisCapabilityAudit.inspect(registeredModules, IrisBaselineInventory.coverage)` 报告三类缺口：

1. 预期功能没有登记。
2. 已登记功能的适用端少于实际可访问端。
3. 已登记资源、动作或计算引用未知对象，或缺少处理器、算法、标准及结果证据。

当前 `IrisCapabilityContractTest` 使用独立模拟模块证明审计与六个接口，并用 `IrisApplicationFeatureModule` 对 20 项正式声明执行同一清单。功能声明、Android 展示、12 类共享资源、13 个本机动作、16 个 Rust 内核、版本化平场标准、远程问答与确认写入均已绑定并通过单元测试。`RemoteIrisHostTest`、`RemoteIrisActionsTest`、`RemoteIrisGatewayLoadTest` 和共享客户端测试覆盖权限、限频、控制代次、幂等、取消与 20 观看端准入。真实模型、真机浏览器、真实设备与现场负载遥测属于后续现场验收记录。
