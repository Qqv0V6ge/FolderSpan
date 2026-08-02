# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径（已排除根目录通用文档和 `server/`、`openspec/`）；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / FolderSpan Flatpak 打包、沙箱权限、平台适配、Gradle 集成与发布验证方案：docs/flatpak-packaging.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / HTTPS-only LinkShare/WebRTC、移除 pwd 查询认证、SFTP/FTPS 主机信任、保存地址与最低协议版本迁移说明：docs/network-security-migration.md
- docs / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/transfer-task-status-texts.md
- docs / 设置与数据同步白名单（含本机同步密钥、账号绑定 AES-256-GCM 网络盘/TURN 快照、跨设备本地重加密、非安全设备元数据边界、角色快照令牌撤销、单项上传与失败补推）：docs/settings-sync-whitelist.md
- server / WSS-only WebRTC 信令协议、服务端权威 senderSessionId 盖章、规范化 from/to、peer-left 会话撤销、账号鉴权 TURN 临时凭据接口与 fail-closed 客户端要求：server/README.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
