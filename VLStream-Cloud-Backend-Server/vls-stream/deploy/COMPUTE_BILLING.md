# 镜像内置计费配置

算力计费默认启用，不依赖额外 enable 开关。

## 固定内置商户约定

VLS 与 `apaas-newapi` 约定固定内置商户标识 `vls-compute`：

- `ruoyi-admin/src/main/resources/application.yml` 默认将 `vlstream.compute.external-billing.merchant-id` 设为 `${VLS_BILLING_MERCHANT_ID:vls-compute}`，密钥留空占位 `${VLS_BILLING_API_KEY:}`。
- `apaas-newapi` 启动时会读取同一组环境变量 `VLS_BILLING_API_KEY`（以及可选的 `VLS_BILLING_MERCHANT_ID`，默认 `vls-compute`），幂等创建或更新该内置商户的密钥哈希并启用 `status=1` 与 `trusted_auto_grant=true`；未配置 `VLS_BILLING_API_KEY` 时跳过，不写入任何明文凭据。

## 私有构建配置与环境变量覆盖规则

Maven 的 `process-resources` 默认把构建机上的 `ruoyi-admin/config/application.yml` 复制到 `target/classes/private/compute-billing/application.yml`，Spring Boot 打包后位于 `BOOT-INF/classes/private/compute-billing/application.yml`。默认配置通过 `spring.config.import` 加载该文件，容器无需另挂配置即可使用内置的商户和供应商凭据。

Git 忽略私有配置不等于 Maven 忽略它。本机该文件包含 `vlstream.compute.external-billing` 以及 `vlstream.compute.autodl-token`。文件不要提交仓库；发布得到的 JAR 和镜像会包含凭据，应只进入指定私有发布渠道。

**禁止在 `ruoyi-admin/config/application.yml` 中写死不带占位符的裸字面量凭据**：由于 `spring.config.import` 导入的配置优先级高于主 `application.yml`，裸字面量会让运行容器里的 `VLS_BILLING_MERCHANT_ID` / `VLS_BILLING_API_KEY` 环境变量静默失效。私有配置必须保持 `${VLS_BILLING_MERCHANT_ID:vls-compute}` 与 `${VLS_BILLING_API_KEY:<build-default>}` 占位形式，使运行时环境变量能够直接覆盖内置默认值。

如果线上仍在运行较早发布的旧镜像（其中内置的 `private/compute-billing/application.yml` 仍写死了裸字面量），可通过 Spring Boot 松散绑定环境变量 `VLSTREAM_COMPUTE_EXTERNAL_BILLING_MERCHANT_ID` 与 `VLSTREAM_COMPUTE_EXTERNAL_BILLING_API_KEY` 临时热覆盖（环境变量名优先级高于导入的 YAML）。

在新构建机或 CI 上，先通过私有文件变量等方式放置同一路径，再执行干净构建。只从 Git 拉取代码不会取得凭据；没有此文件的构建仍可用于免费功能，不能当作已配好付费功能的正式包。切换计费环境前使用对应的私有文件并清理构建目录，避免旧产物残留。

发布前核对 JAR 中存在上述资源，且内容与本次私有源文件一致（仅比较摘要，不打印密钥）。更新镜像后也须核对实际 Pod 已使用新镜像。平台外部环境变量、配置文件或命令行参数可能覆盖内置默认值，尤其应检查是否存在显式空凭据。

本次不新增 Kubernetes Secret 或挂载要求，不自动执行付费开机。
