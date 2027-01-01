# 方案与文档索引

**简体中文** | [English](en/INDEX.md) · [项目首页](../README.md)

本页只维护当前设计、实施计划和验收入口。已完成批次、历史回归和已被新方案替代的长文放在
[`archive/`](archive/README.md)。

状态约定与 [`TODO.md`](../TODO.md) 一致：`[ ]` 待办、`[~]` 进行中、`[x]` 代码已落地、
`[-]` 暂不实施。

## 当前设计约定

| 文档 | 内容 |
|---|---|
| [`INTERACTION_GUIDELINES.md`](INTERACTION_GUIDELINES.md) | 全应用交互规范 |
| [`BUSINESS_UI_DESIGN_PRINCIPLES.md`](BUSINESS_UI_DESIGN_PRINCIPLES.md) | Android 本机、Android 远程与 Web 远程共用业务界面的设计原则 |
| [`REMOTE_OBSERVATORY.md`](REMOTE_OBSERVATORY.md) | 远程观测入口、HTTP 接口、控制权、计算边界与现场验收范围 |
| [`remote-client/README.md`](remote-client/README.md) | 三端共享业务界面、目标库与媒体入口、平台限制和验证索引 |
| [`REMOTE_OBSERVATORY_ROADMAP.md`](REMOTE_OBSERVATORY_ROADMAP.md) | 远程观测产品场景、阶段目标与现场验收方法 |
| [`OBSERVING_WORKFLOW_DESIGN.md`](OBSERVING_WORKFLOW_DESIGN.md) | 观测流程、导航与校准任务设计 |
| [`DESIGN_NOTES.md`](DESIGN_NOTES.md) | 已确定的交互、协议和科学边界 |
| [`PHONE_PLATE_SOLVE_PLAN.md`](PHONE_PLATE_SOLVE_PLAN.md) | 手机、主镜、辅助相机和架台的指向与校准契约 |
| [`POINTING_CAMERA_CALIBRATION_DESIGN.md`](POINTING_CAMERA_CALIBRATION_DESIGN.md) | 指向相机统一校准任务和验收账本 |
| [`MIRROR_HAND_EYE_CALIBRATION.md`](MIRROR_HAND_EYE_CALIBRATION.md) | 镜面安装姿态和 hand-eye 标定 |
| [`STAR_MAP_DUAL_FOV_PLAN.md`](STAR_MAP_DUAL_FOV_PLAN.md) | 主镜、导星和指向来源的视场模型 |

当前任务状态以 [`TODO.md`](../TODO.md) 为准。2026 年 10 月的 WF 批次记录只作为历史证据，
位于 [`archive/2026-10-interaction/`](archive/2026-10-interaction/)。

## 当前实施计划

| 文档 | 状态 | 仍需完成 |
|---|---|---|
| [`PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md`](PHONE_WIDE_FIELD_SOLVER_IMPLEMENTATION.md) | `[~]` | 实拍 P6、资源、功耗和主相机并发证据 |
| [`DSLR_MIRRORLESS_CAMERA_PLAN.md`](DSLR_MIRRORLESS_CAMERA_PLAN.md) | `[~]` | Nikon PTP 真机 go/no-go，Canon/Sony 和 RAW/B 门 |
| [`DSO_SEQUENCE_PLAN.md`](DSO_SEQUENCE_PLAN.md) | `[~]` | M7 夜间验收、HFR 测量和历史入口回归 |
| [`STAR_QUALITY_AND_ABERRATION_PLAN.md`](STAR_QUALITY_AND_ABERRATION_PLAN.md) | `[~]` | 真机长序列的 HFR 时限、低内存切图、滤镜与调焦器急停、夜空焦面复测 |
| [`NINA_ADVANCED_SEQUENCER_PLAN.md`](NINA_ADVANCED_SEQUENCER_PLAN.md) | `[~]` | N6 真机和导入导出验收 |
| [`IRIS_FIELD_ASSISTANT.md`](IRIS_FIELD_ASSISTANT.md) | `[~]` | API、现场设备和角色交互验证 |
| [`IRIS_CAPABILITY_INVENTORY.md`](IRIS_CAPABILITY_INVENTORY.md) | `[~]` | 20 项功能已登记并通过覆盖审计，七类状态资源与三项本机确认动作已接入，其余绑定待继续补齐 |
| [`IRIS_APP_INTEGRATION_PLAN.md`](IRIS_APP_INTEGRATION_PLAN.md) | `[~]` | I1 契约、I2 功能目录与资源读取、I3 Rust 计算与 JNI 桥、I4 确认式本机动作、I5 远程只读问答与限频已落地；异步调度、持久标准、真实模型/设备验收与 I6 远程操作待完成 |
| [`wanderer-support-plan.md`](wanderer-support-plan.md) | `[~]` | 旋转器真机，Cover、滤镜轮和 Box 支持 |
| [`OASIS_ACCESSORY_INTEGRATION_PLAN.md`](OASIS_ACCESSORY_INTEGRATION_PLAN.md) | `[~]` | 一代电调焦和两款滤镜轮真机 |

## Rust 与性能

| 文档 | 内容 |
|---|---|
| [`RUST_REFACTOR_PLAN.md`](RUST_REFACTOR_PLAN.md) | Rust 迁移范围、顺序、接口和回退规则 |
| [`RUST_MIGRATION_TODO.md`](RUST_MIGRATION_TODO.md) | 当前迁移清单、清理记录和剩余入口 |
| [`RUST_VALIDATION_MATRIX.md`](RUST_VALIDATION_MATRIX.md) | 主机、Android、JNI、篡改检测和硬件覆盖 |
| [`PERFORMANCE_RESPONSIVENESS_REMEDIATION.md`](PERFORMANCE_RESPONSIVENESS_REMEDIATION.md) | 推镜、FITS 浏览和跨页面响应性账本 |

## 拍摄、导星与叠加

| 文档 | 内容 |
|---|---|
| [`CAMERA_COLOR_AND_SER_CFA.md`](CAMERA_COLOR_AND_SER_CFA.md) | 相机色彩、SER/PSER 和 CFA 处理 |
| [`CAMERA_BINNING.md`](CAMERA_BINNING.md) | 硬件与软件 bin 选择 |
| [`QHY_CONTINUOUS_CAPTURE.md`](QHY_CONTINUOUS_CAPTURE.md) | QHY 连续采集和回退 |
| [`PLANET_CAPTURE_TRACKING.md`](PLANET_CAPTURE_TRACKING.md) | 行星采集框和可选架台辅助居中 |
| [`GUIDING_WORKBENCH.md`](GUIDING_WORKBENCH.md) | 导星工作区、校准和闭环 |
| [`GUIDING_PHD2_ALIGNMENT.md`](GUIDING_PHD2_ALIGNMENT.md) | PHD2 数值与流程对齐 |
| [`POLAR_ALIGNMENT_DIAGNOSTICS.md`](POLAR_ALIGNMENT_DIAGNOSTICS.md) | 三点极轴采样、失败诊断和现场记录 |
| [`STACKING_IMPLEMENTATION.md`](STACKING_IMPLEMENTATION.md) | 深空、行星、配准、累积和导出验收 |
| [`STACKING_CALIBRATION.md`](STACKING_CALIBRATION.md) | 校准场、背景校正和内存预算 |
| [`STACKING_DEMOSAICING.md`](STACKING_DEMOSAICING.md) | Bayer 去马赛克后续实现 |
| [`STACKING_USABILITY.md`](STACKING_USABILITY.md) | EAA、叠加状态衔接和新手流程 |
| [`LIVE_PLANETARY_STACKING.md`](LIVE_PLANETARY_STACKING.md) | 实时行星叠加的科学边界 |

## 太阳、影像与虚拟设备

| 文档 | 内容 |
|---|---|
| [`SOLAR_SCAN_IMPLEMENTATION.md`](SOLAR_SCAN_IMPLEMENTATION.md) | 太阳线扫、重建、归档和纠偏 |
| [`SOLAR_SCAN_INTERACTION_PLAN.md`](SOLAR_SCAN_INTERACTION_PLAN.md) | 太阳线扫交互策划 |
| [`ALBUM_IMAGE_EDITING.md`](ALBUM_IMAGE_EDITING.md) | 相册单张图像编辑、FITS 和导出 |
| [`VIRTUAL_OBSERVATION.md`](VIRTUAL_OBSERVATION.md) | 内置虚拟相机、导星和架台 |

## 发布、测试与外部参考

| 文档 | 内容 |
|---|---|
| [`RELEASE_PROCESS.md`](RELEASE_PROCESS.md) | 签名、发布候选和 go/no-go |
| [`APP_UPDATE.md`](APP_UPDATE.md) | `update.json`、应用内更新和验证 |
| [`testing/HARDWARE_SMOKE_TESTS.md`](testing/HARDWARE_SMOKE_TESTS.md) | 真机冒烟、模拟器和平台证据入口 |
| [`testing/NINA_SEQUENCE_ACCEPTANCE.md`](testing/NINA_SEQUENCE_ACCEPTANCE.md) | NINA 序列兼容验收 |
| [`PHD2_EXTERNAL_REFERENCE.md`](PHD2_EXTERNAL_REFERENCE.md) | PHD2 外部参考仓库和固定修订 |
| [`phone-solve-dataset/README.md`](phone-solve-dataset/README.md) | 手机主摄解算测试集 |
| [`validation/guiding-color/README.md`](validation/guiding-color/README.md) | 彩色导星测量参考 |
| [`validation/guiding-imx585/README.md`](validation/guiding-imx585/README.md) | IMX585 实拍导星回放 |
| [`validation/guiding-quality/README.md`](validation/guiding-quality/README.md) | 导星通量和图像诊断 |

版本记录位于 [`releases/`](releases/)。历史设计、旧批次验收和专项排查入口见
[`archive/README.md`](archive/README.md)。
