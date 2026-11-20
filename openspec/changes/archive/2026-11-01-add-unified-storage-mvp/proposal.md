# 统一存储 MVP

## Why

现有 FTP/SFTP/SMB/WebDAV/S3 已有统一文件客户端，但缺少主流云盘的原生账号授权、文档库选择及其他文件共享来源。用户需要在同一套文件管理界面中连接这些来源，并延续既有文件操作和任务体验。

## What Changes

- 在现有 `NetworkClient` 上演进统一存储契约 `StorageProvider`，统一迁移 FTP/SFTP/SMB/WebDAV/S3 的实现、工厂及调用方，复用既有 `Network` 和 `NetworkAccess` 上层访问路径。
- 新增 6 种内置接入：NFS、HTTP/HTTPS 目录、Google Drive、Dropbox、Nextcloud、Seafile。HTTP 与 HTTPS 目录属于同一种只读后端；其余操作依据后端能力和账号权限开放。
- 新增协议直接扩展现有网络添加和编辑页面，在原页面切换表单并共用保存、测试连接及存储开关，不新增独立存储配置页面。
- 提供账号连接、测试、保存、编辑、断开及移除流程，处理服务商要求的 OAuth、Token 或应用密码，以及授权取消、令牌刷新、失效后重新授权和多账号隔离。
- 统一列目录、上传、下载、重命名、删除、创建文件夹等操作；保留既有空文件、流式传输、进度、取消、错误和重试语义，兼容已有协议的分片与续传实现。
- 在统一元数据中区分稳定的连接标识、远端文件标识和显示路径，处理分页及同目录同名文件，按实际能力展示操作入口。
- NFS 同时覆盖 NFSv3 与 NFSv4；需要启动的运行服务与协议验证服务统一使用 Podman 管理。
- 本次 MVP 的交付与验收范围为桌面、Headless 和经所选 Runtime 访问的 Web。Android、iOS 的新增适配、授权、原生构建、设备测试及移动交互验收移出本次任务。Web 发起的云盘授权会话、长期凭据、令牌刷新和文件 IO 由 Runtime 管理，界面及共享业务沿用现有路径。
- 保持旧协议标识、连接引用和可读取的持久化配置；新旧后端共同执行文件操作、跨源复制与既有同步任务的回归验收。

按用户 2026-11-01 指示，Microsoft（OneDrive/SharePoint）从本次统一存储功能中彻底移除，包括入口、实现、授权与配置。

## Capabilities

### New Capabilities

- `unified-storage/account-authorization`: 存储账号授权、凭据保存与刷新、重新授权、多账号隔离及运行端归属。
- `unified-storage/nfs`: NFS 来源的连接、目录访问、文件读写及权限和错误反馈。
- `unified-storage/http-directory`: HTTP/HTTPS 可列目录来源的只读浏览与下载。
- `unified-storage/google-drive`: Google Drive 账号授权、稳定文件标识、分页及文件操作。
- `unified-storage/dropbox`: Dropbox 账号授权、目录与文件操作。
- `unified-storage/nextcloud`: Nextcloud 登录、应用密码及基于 WebDAV 的文件访问。
- `unified-storage/seafile`: Seafile 账号或资料库 Token、资料库选择及 REST 文件访问。

### Modified Capabilities

- `manage-network-drives`: 在现有添加与管理流程中接入新后端、账号授权、权限状态和持久化配置。
- `access-network-drives`: 将统一文件操作扩展至新增后端，明确稳定标识、分页和只读能力，并保持原有协议行为。
- `headless-management-api`: 增加存储账号授权与新增后端访问的平台操作，保留显式会话鉴权、有界正文和资源归属。
- `web-management-client`: 展示新增存储与授权状态，通过所选 Runtime 访问存储，按 Runtime 隔离账号引用及界面配置。

## Impact

- 共享存储层：`core/src/commonMain/kotlin/com/folderspan/service/network/StorageProvider.kt`（由 `NetworkClient.kt` 演进）、各后端客户端，以及 JVM/browser 的 `NetworkClientFactory.*.kt`；已有 Android/iOS 工厂迁移仅作为共享契约调整保留，不代表移动端已交付或已验收；`ChunkReadableNetworkClient` 一并保留在 `StorageProvider.kt` 内。
- 连接与文件模型：`core/src/commonMain/kotlin/com/folderspan/data/main/network/`、`NetworkState.kt`、`NetworkDrive.sq`、文件元数据与端点标识。
- 界面：`app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/` 下的添加、编辑、管理与表单，以及桌面与 Headless/Web 授权入口。
- 官方应用服务端：复用 Go 后端 user-api，补充授权回调、加密刷新凭据、网关与配置；不需要 SSH 端口转发。
- 集成与验证：复用既有跨源复制、文件任务、同步和 Web UI 平台调用路径，补充新旧后端契约及授权生命周期验证。
- 依赖与发布：优先复用现有 HTTP 和平台能力，在设计阶段确认 NFS 协议版本、桌面/Headless 依赖及服务商应用注册要求；以已有 `v1.0.1` 网络配置为兼容基线，持久化格式确需变化时明确迁移，本阶段不直接调整版本号。
- 本变更只负责接入与基础文件管理；高级数据管理和自动化策略分别由 `add-unified-storage`、`add-unified-storage-smart` 承接。
