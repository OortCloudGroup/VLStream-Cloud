# 算力市场和平台账户

标准版和 Pro 默认连接 WorkUp 2443。安装、同步和升级不需要填写商户资料。用户登录统一平台并主动查询余额后，VLS 验证当前会话和平台身份，再向 WorkUp 请求本人的余额。公开目录只展示规格。未获执行权限的安装不能通过展示卡片创建任务、开机或申领资源。

## 平台托管

- 只有 WorkUp 启用 `VLS_WORKUP_WALLET_ENABLED`。它用现有私有商户凭据向 NewAPI 查余额。接口只接受不带参数和请求体的 POST，先校验原始平台凭证和租户，再向 NewAPI 核对本人。它不创建 VLS 会话，不接受目标账户，也不执行扣费。
- 仅在用户主动同意且平台明确缺少授权时，调用端申请首次授权并重新查询一次。用户已撤销、授权范围不足或身份变化时停止。网络异常、服务不可用不触发重授权。
- 已有受管付费环境保留自己的后端支付配置。查余额不依赖安装端密钥。付费开机仍要求本人确认报价、有效资金策略、执行身份和占用协调。旧商户别名仅在默认 WorkUp 地址兼容，其他商户与历史结算记录保持原值。

## 受管环境交付

平台先授权执行环境。部署系统从受保护的环境清单取得 `VLS_MANAGED_ENVIRONMENT`、`VLS_RESOURCE_TENANT`、`VLS_MODEL_HUB_APP_ID`，在受信发布机用当前 Deployment 的 `APAAS_COMPUTE_EXECUTIONCLIENTSJSON` 和 `APAAS_COMPUTE_LEASECOORDINATIONENABLED` 运行 `python tools/compute/provision_compute.py`。输入只来自可信部署系统。完整客户端列表不得进入 VLS、发布包或前端。

脚本仅输出匹配环境的独立身份到 `VLS_MANAGED_OUTPUT/vls-managed.yml`，不覆盖不同身份或已有付费设置。通过受保护的文件分发通道交给对应主机。两种 Compose 模板都自动只读挂载主机的 `VLS_MANAGED_DIR`（默认 `/etc/vlstream/managed`），Kubernetes 使用同名 Secret 文件挂载到 `/run/secrets/vls-managed.yml`。后端启动时自动加载。普通安装无需运行该工具。保留 WorkUp 原有身份，禁止用它为新安装签发通用执行凭证。

## 发布检查

用 `pwsh -File tools/compute/Test-ComputePackage.ps1 -Jar <构建包>` 检查可执行包。私有计费文件和受管身份不得进入包。升级旧环境前保留后端私有运行配置及回退版本，确认无在途任务和未释放占用。验证两边的余额、市场和免费设备可排队状态，无需创建真实订单。
