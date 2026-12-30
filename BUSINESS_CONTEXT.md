# VLStream Cloud 业务上下文入口

设备接入 → 数据标注与冻结 → 训练归档 → 云端检测流程或端侧小模型下发与可选云端复核 → 事件处置与工单。

## 先确认事实

- WVP 管设备、归属、在线及通道。下发用 `deviceId`，详情和视频源用 WVP 行 ID。ZLM 代理媒体，CameraRTC 独立协商。
- VLS 管租户、算法和任务。接口核验身份、租户及资源归属，异步任务恢复可信租户。
- 分清源码、部署与实测。先看目标环境数据、日志和回执，再核源码、迁移及测试。结果未知先查原单。

## 按任务读原文

| 任务 | 规则与专项文档 |
| --- | --- |
| 登录、租户、权限、助手 | [§1 身份与职责](BUSINESS_PROCESSES.md#1-产品和身份边界) · [平台目录](BUSINESS_PROCESSES.md#12-统一平台能力目录) |
| 设备、视频、共享、IPC、OTA | [§2 设备与媒体](BUSINESS_PROCESSES.md#2-设备视频和远程管理) · [平台录像](docs/PLATFORM_RECORDING.md) |
| 算法、样本、标注 | [§3 数据与标注](BUSINESS_PROCESSES.md#3-算法数据和标注) · [智慧校园](docs/SMART_CAMPUS.md) · [导入](docs/dataset-import/README.md) · [智能标注](docs/dataset-import/SMART_ANNOTATION.md) |
| 训练、清理与算力任务概况 | [§4.1 固定包与清理](BUSINESS_PROCESSES.md#41-固定训练包和删除保护) · [§4.2 训练](BUSINESS_PROCESSES.md#42-训练及自接算力) · [AutoDL](docs/AI_COMPUTE_AUTODL.md) |
| 排队、租约、扣费、退款 | [§4.3 共享与计费](BUSINESS_PROCESSES.md#43-市场共享池和收费边界) · [算力市场](docs/COMPUTE_MARKET.md) |
| 模型、发布、下发、授权 | [§5 模型生命周期](BUSINESS_PROCESSES.md#5-模型转换归档与下发) · [OM 转换](docs/OM_CONVERSION.md) |
| [§6 云端智能与编排](BUSINESS_PROCESSES.md#6-云端智能智能编排事件视觉复核与工单) | [§6.1 检测与通行](BUSINESS_PROCESSES.md#61-云端检测与通行统计) · [§6.2 编排](BUSINESS_PROCESSES.md#62-智能编排与运行) · [云端智能](docs/CLOUD_AI.md) |
| 事件、复核与处置 | [§6.3 事件](BUSINESS_PROCESSES.md#63-事件与证据) · [§6.4 复核](BUSINESS_PROCESSES.md#64-视觉复核) · [§6.5 工单](BUSINESS_PROCESSES.md#65-工单授权与办理) |
| 验收与数据库 | [§7 验收](BUSINESS_PROCESSES.md#7-验收与维护入口) · [只新增 Flyway 迁移](VLStream-Cloud-Backend-Server/vls-stream/DATABASE_MIGRATIONS.md) |

跨模块补读交界规则。训练、GPU 调度、OM、Hi3519DV500 或下发另读本地 `codex/VLSTREAM_AI_TRAINING_CONTEXT.md`，缺失时说明并核查源码和专项资料。

## 后续怎么维护

规则写入[业务流程](BUSINESS_PROCESSES.md)对应章节。仅主线、公共约束和导航变化时改本页。文档不存凭据或签名地址。
