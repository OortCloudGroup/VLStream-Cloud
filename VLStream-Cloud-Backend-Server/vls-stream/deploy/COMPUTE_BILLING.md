# 镜像内置计费配置

算力计费默认启用，不依赖额外 enable 开关。

## 固定内置商户约定

单租户、多租户及各构建环境默认使用 `https://workup.oortcloudsmart.com:2443/bus/apaas-newapi`，沿用商户 `vls` 的编号 `mch_261204172853mkNJ`。VLS 的公共配置只保存地址和编号。私有构建以 `ruoyi-admin/config/application.yml` 中的密钥为准。

将两个仓库放在同级目录，运行 NewAPI 的 `pwsh -File build-docker.ps1`。它自动调用 `prepare-vls-merchant.ps1`，核对 VLS 私有配置的编号，只把密钥的 SHA-256 校验值写入 Git 忽略的 `model/vlsmerchant/verifier.txt`，Go 编译时将其嵌入程序。直接使用 `go build` 或 `docker build` 时先运行一次准备脚本，密钥变更后重新生成。独立构建机可以通过私有构建变量 `VLS_BILLING_API_KEY` 提供同一密钥。不要把密钥写入构建参数、日志或仓库。

NewAPI 私有包启动时自动创建启用的可信商户，或为编号与校验值匹配的在用商户开启首次自动授权。保留原记录、名称、授权、撤销和订单。私有包不覆盖管理员已轮换的密钥或已停用的商户。发现密钥属于其他编号时停止初始化，先核对账本归属。未准备校验值且没有运行时密钥的通用源码构建不会创建商户。

轮换密钥时，同步更新私有构建源，并使用 NewAPI 运行时 `VLS_BILLING_API_KEY` 更新已有商户，重新构建和发布双方私有包。运行时显式传入密钥会覆盖内置校验值并启用对应商户。变更商户编号时必须成对提供编号与密钥，禁止将内置校验值转给其他商户。

## 私有构建配置与环境变量覆盖规则

Maven 的 `process-resources` 默认把构建机上的 `ruoyi-admin/config/application.yml` 复制到 `target/classes/private/compute-billing/application.yml`，Spring Boot 打包后位于 `BOOT-INF/classes/private/compute-billing/application.yml`。默认配置通过 `spring.config.import` 加载该文件，容器无需另挂配置即可使用内置的商户和供应商凭据。

Git 忽略私有配置不等于 Maven 忽略它。本机该文件包含 `vlstream.compute.external-billing` 以及 `vlstream.compute.autodl-token`。文件不要提交仓库；发布得到的 JAR 和镜像会包含凭据，应只进入指定私有发布渠道。

**禁止在 `ruoyi-admin/config/application.yml` 中写死不带占位符的裸字面量凭据**。由于 `spring.config.import` 导入的配置优先级高于主 `application.yml`，裸字面量会让运行容器里的 `VLS_BILLING_MERCHANT_ID` / `VLS_BILLING_API_KEY` 环境变量静默失效。私有配置必须保持 `${VLS_BILLING_MERCHANT_ID:<对应商户编号>}` 与 `${VLS_BILLING_API_KEY:<build-default>}` 占位形式，使运行时环境变量能够直接覆盖内置默认值。

升级时检查旧私有文件和运行时变量是否仍将编号覆盖为 `vls-compute`。商户配置接口仅凭密钥认证，返回 200 仍可能在用户授权时出现 `merchant not found`。此时核对计费地址、商户编号、密钥和覆盖项。切换配置不会迁移旧订单的账本归属。

如果线上仍在运行较早发布的旧镜像（其中内置的 `private/compute-billing/application.yml` 仍写死了裸字面量），可通过 Spring Boot 松散绑定环境变量 `VLSTREAM_COMPUTE_EXTERNAL_BILLING_MERCHANT_ID` 与 `VLSTREAM_COMPUTE_EXTERNAL_BILLING_API_KEY` 临时热覆盖（环境变量名优先级高于导入的 YAML）。

在新构建机或 CI 上，先通过私有文件变量等方式放置同一路径，再执行干净构建。只从 Git 拉取代码不会取得凭据；没有此文件的构建仍可用于免费功能，不能当作已配好付费功能的正式包。切换计费环境前使用对应的私有文件并清理构建目录，避免旧产物残留。

发布前核对 JAR 中存在上述资源，且内容与本次私有源文件一致（仅比较摘要，不打印密钥）。更新镜像后也须核对实际 Pod 已使用新镜像。平台外部环境变量、配置文件或命令行参数可能覆盖内置默认值，尤其应检查是否存在显式空凭据。

本次不新增 Kubernetes Secret 或挂载要求，不自动执行付费开机。
