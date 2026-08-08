# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径（已排除根目录通用文档和 `server/`；`openspec/` 仅登记主规范与已归档变更）；描述按“目录名 + 文档内容”生成。

- docs / FolderSpan Android、Desktop（含双架构 Linux 与 Windows ARM64 便携包）、iOS 与 Web Release 打包命令、签名准备及产物位置：docs/release-packaging.md
- docs / FolderSpan develop 预览与正式 Release 工作流、Android 临时签名 Secrets、多平台产物、版本发布及故障排查：docs/ci-cd-pipeline.md
- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/transfer-task-status-texts.md
- docs / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、单项上传、失败补推，以及“自动连接我的设备”等本机设置排除项）：docs/settings-sync-whitelist.md
- docs / MCP 局域网 Streamable HTTP 服务（含 Token Scope、HTTP/HTTPS 端点、工具清单、四数据源跨源操作、4 MiB 范围读取、512 KiB 直接写入/追加、目录创建、乐观并发条件、敏感度标记与安全说明）：docs/mcp-http-server.md
- docs / FolderSpan 敏感路径注册表与分级标记（含数据库、TLS 身份、平台设置、运行态、MCP 暂存数据、编辑器恢复缓存及对外访问保护要求）：docs/sensitive-files-and-directories.md
- docs / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/account-device-lan-auto-connect.md
- openspec/specs / 同账号设备局域网自动连接主规范（含短期账号信任、局域网发现证明、显式授权、自动同意与临时信任撤销）：openspec/specs/account-device-lan-connectivity/spec.md
- openspec/specs / 简易文件分享设置主规范（含接收权限、重启提示、默认上传权限与“自动连接我的设备”本机设置）：openspec/specs/manage-easy-file-share-settings/spec.md
- openspec/specs / 同步任务能力主规范（含任务级高级 Ignore 文件配置、严格加载、联合过滤与规则刷新）：openspec/specs/manage-sync-tasks/spec.md
- openspec/changes/archive / 同账号设备局域网自动连接简化提案：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/proposal.md
- openspec/changes/archive / 同账号设备局域网自动连接技术设计（含可信快照、签名证明、防重放、最小权限与撤销）：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/design.md
- openspec/changes/archive / 同账号设备局域网自动连接实施任务清单：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/tasks.md
- openspec/changes/archive / 同账号设备局域网连接与授权增量规范：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/specs/account-device-lan-connectivity/spec.md
- openspec/changes/archive / 简易文件分享“自动连接我的设备”设置增量规范：openspec/changes/archive/2026-08-08-simplify-account-device-lan-auto-connect/specs/manage-easy-file-share-settings/spec.md
- openspec/changes/archive / 高级 Ignore 文件过滤变更提案：openspec/changes/archive/2026-08-05-add-sync-ignore-file-filter/proposal.md
- openspec/changes/archive / 高级 Ignore 文件过滤技术设计：openspec/changes/archive/2026-08-05-add-sync-ignore-file-filter/design.md
- openspec/changes/archive / 高级 Ignore 文件过滤实施任务清单：openspec/changes/archive/2026-08-05-add-sync-ignore-file-filter/tasks.md
- openspec/changes/archive / 高级 Ignore 文件过滤对同步任务主规范的增量要求：openspec/changes/archive/2026-08-05-add-sync-ignore-file-filter/specs/manage-sync-tasks/spec.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
