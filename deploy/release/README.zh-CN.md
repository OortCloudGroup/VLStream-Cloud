# VLStream Cloud 部署指南

此目录是每个 GitHub Release 部署包的源模板。一键安装时请下载 Release 压缩包，
因为压缩包中还包含完整的数据库初始化 SQL。

## 快速启动

```powershell
Copy-Item .env.example .env
docker compose up -d
```

- 本地访问：`http://localhost/bus/vls-ui/`
- 公网占位地址：`https://www.example.com/bus/vls-ui/`
- 默认账号：`admin`
- 默认密码：`Codex@123456`

启动前请修改 `.env` 中的所有密码，首次登录后请立即修改系统默认密码。

公开镜像不包含私有算力计费凭据。付费供应商接入须通过受保护的运行时配置提供，详见部署包中的 docs/COMPUTE_BILLING.md。

WVP 是 VLStream 的必选依赖和唯一视频设备中心。请先部署
[VLStream WVP Lite v1.0.16](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.16)，
其公开镜像为 `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.16`。本部署包不重复启动 WVP。
同机部署时，请将 WVP 的 HTTP 主机端口配置为 9080。后端通过
`VLSTREAM_WVP_DEVICE_BASE_URL` 访问 WVP 设备和租户 API。前端代理地址分别由
`WVP_UPSTREAM` 和 `ZLM_UPSTREAM` 配置，默认指向宿主机的 9080 和 8081 端口。
跨主机部署时，后端和前端地址都必须能从各自容器访问。ZLMediaKit 仍由 WVP 管理。
WVP v1.0.16 是维护版本：注册设备会通过 MQTT 上报完整的 AI 模型清单与智能规则卡片，不改变本部署包使用的端口、环境变量、鉴权方式和 ZLMediaKit 配置。WVP v1.0.15 将联邦访问限制为 VLStream 校验过的页面授权，限制基于裸地址的 ONVIF 与联邦设备操作，并对视频广场接口校验授权。WVP 仍是设备目录的唯一权威来源。设备共享权限仍需显式配置：请仅将 vlstream:device:share:manage 和 vlstream:device:share:approve 分配给目标角色；升级不会自动授予这些权限。

默认 Compose 会启动 MySQL、Redis、MinIO、WebRTC-streamer、后端和前端。如果使用
已有的 MySQL 与 Redis，请填写外部服务连接变量后执行：

```powershell
docker compose -f compose.external.yaml up -d
```

MinIO 已不再发布社区镜像，内置 `minio` 服务默认使用
`ghcr.io/oortcloudgroup/vlstream-minio:RELEASE.2025-09-07T16-13-09Z`。该镜像由 VLStream
基于 github.com/minio/minio（AGPL-3.0）归档源码的固定提交
`07c3a429bfed433e49018cb0f78a52145d4bedeb` 构建，配方位于 VLStream 仓库的
`deploy/release/storage/`。它与此前部署包使用的 MinIO 版本相同，已有的 `minio-data`
数据卷可以继续使用。仅当需要沿用本机已缓存的镜像时才设置 `MINIO_IMAGE`。

后端镜像不包含托管部署中放在 JAR 旁的私有配置文件，所需的属性由 Compose 文件传入。
`.env` 中的 `UNIFIEDMESSAGINGSEND_URL` 指向平台的统一消息服务，用于工作流通知；
未部署该服务时留空即可。

## 数据库升级

MySQL 仅在数据卷为空时导入 `sql/init/*.sql`。完成首次安装后，每次后端启动都会由
Flyway 自动执行尚未运行的新迁移文件。升级前请备份数据库，已经运行过的迁移文件不能修改。

数据卷为空时，MySQL 先导入脱敏的表结构，再导入应用自带的用户系统种子，由它创建默认
组织、管理员角色与账号以及基础菜单；随后 Flyway 在已具备种子数据的库上执行迁移，与
升级安装的情形一致。该种子只在创建数据卷时执行一次，之后修改的管理员密码不会被覆盖。
使用外部 MySQL 时，请在后端首次启动前依次导入 `sql/init/10-oortcloud-workflowforms-vls.sql`
和 `sql/init/11-vls-local-user-system-seed.sql`。

从 VLStream Cloud v1.2.16 升级时没有新增发布迁移，Flyway 延续 v1.2.16 的既有历史。

在 `.env` 中更新镜像版本后执行，`docker compose pull` 会同时从 GHCR 拉取内置存储镜像：

```powershell
docker compose pull
docker compose up -d
```

查看状态和日志：

```powershell
docker compose ps
docker compose logs -f backend frontend
```

## 可选的 IPC 远程管理

跨机器局域网验收、公开配置生成器、无凭据客户端探针与线上检查清单见
[IPC网关部署指南](../../docs/IPC_GATEWAY_DEPLOYMENT.md)。`.ipc.localhost`仅适合开发机，
分享最终页面URL不能转移浏览器会话。生成模板不修改DNS、证书信任或正在运行的服务。

`tunnel-runtime` profile 将固定版本的 rathole Server 与受限的
HTTP/WebSocket 网关放在同一容器中，默认不启用。

启用前必须：

1. 为独立域名配置通配 DNS 和 TLS 证书，例如 `*.ipc.example.com`。
2. 构建运行时并生成 rathole Noise 密钥对：

   ```powershell
   docker build -t vlstream/tunnel-runtime:local .\tunnel-runtime
   docker run --rm --entrypoint /usr/local/bin/rathole vlstream/tunnel-runtime:local --genkey
   ```

3. 分别生成不少于 32 字节的服务签名密钥、控制器 Token 和网关 Token；
   三者不能复用，不能提交到仓库。
4. 配置 `.env` 中全部 `VLSTREAM_TUNNEL_*` 变量，其中网关地址应类似
   `https://{sessionId}.ipc.example.com`。
5. 参考 `VLStream-Web/VLStream-ui/nginx.conf.example` 配置通配域名 TLS，
   保留 Host 和 WebSocket Upgrade 头并转发到宿主机回环端口 8088。
6. 启动：

   ```powershell
   docker compose --profile tunnel up -d --build
   docker compose --profile tunnel ps
   ```

公网只开放 rathole 控制端口（默认 2333）。网关仅发布到
`127.0.0.1`，61000-61999 的设备映射端口只存在于运行时容器内，严禁发布。
控制面连续两分钟不可达时运行时会停止 rathole，按失败关闭处理。

浏览器访问会话默认空闲 10 小时过期；首次打开及后续 HTTP 请求经后端校验后续期 10 小时，并刷新 Cookie。
入口令牌仍只允许兑换一次；已过期、吊销或设备不可用时不续期。仅保持页面打开不会自行续期，页面后台
HTTP 轮询会计入访问；WebSocket 在 Upgrade 请求时续期，后续帧不单独延长会话。
`VLSTREAM_TUNNEL_ACCESS_SESSION_TTL_SECONDS=36000` 可覆盖为 60～36000 秒。
此配置不改变激活码或 IPC 自身登录的有效期；后端与网关需同步更新以支持续期接口。

容器健康不代表真实 IPC 已可访问；仍需验证激活、Agent 心跳、路由
`APPLIED`、浏览器登录及设备重启/断网恢复。
