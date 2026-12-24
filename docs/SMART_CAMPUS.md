# 智慧校园场景与模型验证

算法库中选择「智慧校园」。原有 6 项保留关联，新增 27 项目标检测和 1 项语音唤醒。目录共 34 项，覆盖《AI 智能校园安全解决方案》第 2–8 页。目录、权重、运行规则和设备回执分开验收。

## 先验证一条规则

1. 选择「人员离岗」查看模型和类别。已有检测到 `person` 的通用人车模型可以复用。使用外部模型时，在卡片选择「导入模型」，选择对应的 ZIP。只会保存到当前租户，需要算法模型权限。
2. 进入「决策式 AI → 云端智能 → 算法配置」。先确认 GPU 可用，选定摄像机和 PT。仅在获准启动时启用。共享 GPU 仍要求受信来源或经部署管理员核验的固定版本，导入成功不保证可执行。
3. 在「已配置算法 → 通行规则」中画出值班区域，选择「告警规则 → 智慧校园 → 人员离岗」，确认统计对象和时间。建议先用一段有值班员、空岗、返回和断流的授权测试视频。仅需区域告警时关闭「保留全画面告警」。保存前检查同一摄像机已有规则。
4. 连续观察到区域内无人达 60 秒应出现一次空岗提醒。有人返回并达确认帧数后可重新触发。断流、重连和画面尺寸变化会重置观察。漏检也会造成空岗提醒，须回看原图、标注图和录像。
5. 取证可选「校园取证 · 前后各 15 秒」。录像依赖连续采集与归档，刚启动、断流或停止时须看实际时长和证据状态。检测事件可按摄像机、区域名、事件和模型原始类别搜索，例如 `car`。

每个模型绑定最多 8 个区域，每区一个类别。想同时检测火焰和烟雾时为 `fire`、`smoke` 分别设区。规则按实际类别开放，改名算法不会给权重添加类别。计数和告警分别判断，日报中的通行次数不能用来估算某一时刻的人数。

## 对照 PPT 的七类场景

| 页 | 校园目录及复用项 | 可验证的规则与边界 |
| --- | --- | --- |
| 2 · 学生活动 | 学生打架检测、校园霸凌预警、攀爬围栏检测、天台闯入、异常聚集、人员摔倒、吸烟检测 | `fight` 仅提示疑似肢体冲突。围栏用人框向上移动线索，天台用区域进入。聚集默认至少 5 人持续 5 秒。倒地与烟具分别用 `fall8`、`smoking`。霸凌、翻越及动作意图须复核。 |
| 3 · 车辆和车库 | 车辆检索、车辆轨迹、车辆违停、通道堵塞、两轮电动车监测、电动车违停、学生进入车库、烟火检测 | `coco` 提供人车和部分障碍物类别。轨迹为单路同目标最近最多 32 个观测点。车辆静止 60 秒、堵塞或电动车静止 30 秒为初始值。`ebike` 的 `vehicle` 须做车型复核。`fire` 提供明火和烟雾。进入车库的行人身份待核。 |
| 4 · 食堂后厨 | 厨房抽烟、未戴厨师帽、未穿厨师服、未戴手套、非授权进入、非允许时段进入、鼠患检测、玩手机检测 | `kitchen` 只能提示裸发和裸手。厨师服须有 `no_chef_uniform`、`no_uniform` 或「未穿厨师服」专用类别，未找到可核验的配套权重。鼠患用 Open Images 的 `Mouse`，排除 COCO 的电脑鼠标。跨夜时段默认北京时间 22:00 至次日 06:00，含起点不含终点。 |
| 5 · 周界 | 周界入侵 | `coco` 的 `person` 进入警戒区触发，支持录像与事件检索。相邻摄像机联动、地图调度和最近保安派遣需另接系统。 |
| 6 · 隐私区域 | 防欺凌关键词告警 | 只用音频。在线试跑由已授权语音识别服务转写后匹配「救命、别打我、帮帮我」。`kws` 用于离线测试，导入不会替代在线服务。不得将实体终端的监听、录音、对讲视作已接通。 |
| 7 · 公共设施 | 校区标识牌破坏、草坪踩踏、公共物品破坏 | `coco` 人员落脚点进入草坪。固定机位以本次连接首段无遮挡画面作参照，检测到人框遮挡时跳过比对，持续变化 10 秒后提示。光照、移位、正常维护都可能触发，须核实损坏原因。 |
| 8 · 值班室 | 人员离岗、睡岗检测、玩手机检测、非授权进入 | 无人、`duty` 睡眠姿态、持续出现手机、入口有人分别提示。手机可见不代表正在使用。门禁授权需独立核对。 |

原有人员徘徊也提供持续停留规则。原有奔跑摔倒、翻越围墙、人脸识别保留原能力边界，分别需要行为时序、翻越验证及获准的身份比对。30 个视觉规则模板中，以下模型的类别覆盖 29 个，厨师服待专用模型。类别匹配仅证明能配置，不能作为检测精度或安全验收结论。

## 评估包与来源

| 目录 | 来源与候选类别 | 使用注意 |
| --- | --- | --- |
| coco | [Ultralytics YOLOv8n](https://huggingface.co/Ultralytics/YOLOv8) · person、car、bus、truck、cell phone | 也可复用已核验的 VLS 通用检测预置。 |
| fire | [烟火检测](https://huggingface.co/rabahdev/fire-smoke-yolov8n) · smoke、fire | 单独校验蒸汽、强光和低照度误报。 |
| mouse | [Open Images V7](https://docs.ultralytics.com/datasets/detect/open-images-v7/) · Mouse | 动物类编号 343，注意小目标像素。 |
| fight | [肢体冲突](https://huggingface.co/Notacodinggeek/yolov8n-violence-zktak) · Violence | 排除 NonViolence，普通人群仍可能误报。 |
| fall8 | [倒地姿态](https://huggingface.co/gahyunlee/yolov8-fallen-detect-model) · Fallen | 需覆盖弯腰、坐地、运动和遮挡样本。 |
| smoking | [吸烟线索](https://huggingface.co/cadilak/smoking-detection-yolov8) · Cigarette、Vape | 不能用普通人框替代烟具证据。 |
| kitchen | [头部及手部防护](https://huggingface.co/KhawlaQuraan/hairnet-gloves-yolov8-v6) · Bare Hair、Bare Hand | 不判断服装或帽子款式。较大模型须单测板端资源。 |
| ebike、duty | [电动车与睡岗](https://github.com/dxeledx/SleepMonitor-EVParking) · vehicle、sleeping | 两个独立权重。车辆类别宽泛。 |
| kws | [Sherpa-ONNX 中英关键词](https://k2-fsa.github.io/sherpa/onnx/kws/pretrained_models/index.html) | 离线 CPU，独立于视觉 OM。 |

原始文件网址、长度、SHA-256 和许可标记见 [models.json](../tools/campus/models.json)。`review-required` 表示尚需核对授权。默认跳过这类候选，`--review` 仅用于本地评估。商用或对外发布前须逐项确认权重、数据和运行库许可。模型二进制不进入源码仓库。第三方 PT 只从固定来源读取，通过摘要、受限反序列化、网络结构和类别校验后重新打包。只处理可信工作目录中的文件。

## 重建与离线试跑

使用独立 Python 3.12 环境。在仓库根执行，选择新的输出目录。下列版本与本地测试一致。只试跑现有包时跳过准备命令，`--output` 指向已有包的父目录。

```powershell
python -m pip install torch==2.8.0 torchvision==0.23.0 ultralytics==8.3.240 numpy==1.26.4 opencv-python==4.11.0.86 onnx==1.17.0 PyYAML==6.0.2 sherpa-onnx==2.0.4
python tools/campus/prepare.py --output codex/campus-eval --export --review
python tools/campus/prepare.py --output codex/campus-eval --image sample.jpg --models coco fire
python tools/campus/prepare.py --output codex/campus-eval --wav sample.wav
python -m unittest discover -s tools/campus -p test_packages.py
```

视觉 ZIP 包含一个 PT 和 `data.yaml`，用导入向导的「ZIP 压缩包」。`--image` 在 CPU 上输出原始类别、置信度和坐标，阈值 0.35，不判断时序。音频输入为 16 kHz、单声道、16 位 PCM WAV。仅用获准的本地测试素材。学校内部录音和学生影像不得随评估包分发。

## Hi3519DV500 与外部系统

- [转换服务](OM_CONVERSION.md)使用专用 SVP/ATC 工具链。评估目录中的 `hi3519dv500.onnx` 是含专用后处理算子的中间文件，不能直接导入摄像机。云端区域、时段、空岗、轨迹和画面变化逻辑不会随 OM 下发，设备须另验固件和事件能力。
- 以烟火为例，将 1–20 张获准的同源校准图放入 `calibration/fire/`，执行 `python tools/campus/prepare.py --models fire --output codex/campus-board --calibration calibration --export`。按转换服务规范把 `jobs/<UUID>` 完整目录交给受信工作进程。应保留同一批次 PT、类别及请求，勿覆盖在线任务。
- 取回含请求、输入、结果和 `model_original.om` 的完整任务目录后，执行 `python tools/campus/finish.py codex/campus-board/jobs/<UUID> codex/campus-board/fire-device`，将占位符替换为实际编号。仅成功回执及校验一致时生成 `model.om`、`classes.yaml` 和 `vls-device-manifest.json`。脚本不发布、不下发。须在已授权的 Model Hub 版本中单独验收设备下载、双哈希回执、实际画面、精度、资源和回滚。
- 车牌查车、跨镜轨迹、旁人身份关联和全程回放依赖车牌或重识别能力、身份授权及连续录像。学生和访客的权限核验依赖校方名册、门禁或人工确认。地图派遣依赖点位、安保定位和调度回执。音频主机、终端拾音、双向喊话和录音归档须现场联调。
- 先用同机位正反例验证误报、漏报、时段边界、断流恢复、取证长度和告警频率，再由校方确认验收标准。疑似欺凌、未授权进入和破坏事件应由人员复核，不据此自动处分或认定身份。
