# VLStream Cloud 部署指南

此目录是每个 GitHub Release 部署包的源模板。一键安装时请下载 Release 压缩包，
因为压缩包中还包含完整的数据库初始化 SQL。

## 快速启动

```powershell
Copy-Item .env.example .env
# 编辑 .env，填写密码和新装 S3 凭据。
docker compose up -d
```

- 本地访问：`http://localhost/bus/vls-ui/`
- 公网占位地址：`https://www.example.com/bus/vls-ui/`
- 默认账号：`admin`
- 默认密码：`Codex@123456`

启动前请修改 `.env` 中的所有密码，首次登录后请立即修改系统默认密码。

公开镜像不包含私有算力计费凭据。付费供应商接入须通过受保护的运行时配置提供，详见部署包中的 docs/COMPUTE_BILLING.md。

WVP 是 VLStream 的必选依赖和唯一视频设备中心。请先部署
[VLStream WVP Lite v1.0.12](https://github.com/OortCloudGroup/VLStream-Cloud-Lite/releases/tag/v1.0.12)，
其公开镜像为 `ghcr.io/oortcloudgroup/vlstream-cloud-lite:1.0.12`。本部署包不重复启动 WVP。
同机部署时，请将 WVP 的 HTTP 主机端口配置为 9080。后端通过
`VLSTREAM_WVP_DEVICE_BASE_URL` 访问 WVP 设备和租户 API。前端代理地址分别由
`WVP_UPSTREAM` 和 `ZLM_UPSTREAM` 配置，默认指向宿主机的 9080 和 8081 端口。
跨主机部署时，后端和前端地址都必须能从各自容器访问。ZLMediaKit 仍由 WVP 管理。
WVP v1.0.12 将联邦访问限制为 VLStream 校验过的页面授权，限制基于裸地址的 ONVIF 与联邦设备操作，并对视频广场接口校验授权。WVP 仍是设备目录的唯一权威来源。设备共享权限仍需显式配置：请仅将 vlstream:device:share:manage 和 vlstream:device:share:approve 分配给目标角色；升级不会自动授予这些权限。

默认 Compose 用于**全新安装**，启动 MySQL、Redis、SeaweedFS（S3）、
WebRTC-streamer、后端和前端。启动前在 `.env` 生成并填写独立的
`VLS_S3_ACCESS_KEY` 和 `VLS_S3_SECRET_KEY`。SeaweedFS 自动创建
`vlstream` 桶，默认只把 S3 端口映射到宿主机回环地址。

在系统 OSS 配置中保留 `minio-device-media` 配置键，填写上述密钥、
桶名 `vlstream`、区域 `us-east-1`、私有权限和内部端点
`http://object-store:9000`。配置键沿用旧名，不代表使用 MinIO。
从容器网络外访问签名链接时，请将对应的 `VLSTREAM_*_PUBLIC_ENDPOINT`
变量设为可达的 HTTPS S3 反向代理地址，保留原始 Host、路径和查询参数。
不要公开存储管理端口。使用可选的固件功能时，另行配置固件 OSS 配置。

如果使用已有的 MySQL、Redis 和 S3 兼容存储，请填写外部连接设置，
并保留或配置应用内的 OSS 配置后执行：

```powershell
docker compose -f compose.external.yaml up -d
```

## 数据库升级

MySQL 仅在数据卷为空时导入 `sql/init/*.sql`。完成首次安装后，每次后端启动都会由
Flyway 自动执行尚未运行的新迁移文件。升级前请备份数据库，已经运行过的迁移文件不能修改。

从 VLStream Cloud v1.2.12 升级时，Flyway 会按顺序执行 V077 至 V087。

**已有 MinIO 的部署**：不要用新装模板覆盖原 Compose，也不要把 MinIO
数据卷挂给 SeaweedFS。保留原 MinIO 服务、卷和 OSS 配置；更换存储需另行
备份和迁移。只更新应用镜像时，在原 `.env` 更新前后端镜像版本，并用原
Compose 执行：

```powershell
docker compose pull backend frontend
docker compose up -d --no-deps backend frontend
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
