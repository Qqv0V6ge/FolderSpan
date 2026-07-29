# Markdown Files

本文件用于汇总仓库中（已排除根目录、`server/`）的 Markdown 文件及其路径；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / FolderSpan Flatpak 打包、沙箱权限、平台适配、Gradle 集成与发布验证方案：docs/flatpak-packaging.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / HTTPS-only LinkShare/WebRTC、移除 pwd 查询认证、SFTP/FTPS 主机信任、保存地址与最低协议版本迁移说明：docs/network-security-migration.md
- docs / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/transfer-task-status-texts.md
- docs / 设置与数据同步白名单（含手动同步分类、数据快照 key、单项上传、失败补推策略、允许上传与自动更新分享设备文件设置及编辑器本机显示偏好排除项）：docs/settings-sync-whitelist.md
- 2026-07-29-add-switchable-app-localization / 已归档的应用英文与简体中文本地化及语言切换变更提案：openspec/changes/archive/2026-07-29-add-switchable-app-localization/proposal.md
- 2026-07-29-add-switchable-app-localization / 已归档的应用语言选择、ComponentActivity 无重建切换、LocaleManager 平台适配及历史消息兼容技术设计：openspec/changes/archive/2026-07-29-add-switchable-app-localization/design.md
- 2026-07-29-add-switchable-app-localization / 已归档的应用语言管理能力需求与验收场景：openspec/changes/archive/2026-07-29-add-switchable-app-localization/specs/manage-app-language/spec.md
- 2026-07-29-add-switchable-app-localization / 已归档的应用本地化、平台语言集成与跨平台验收任务清单：openspec/changes/archive/2026-07-29-add-switchable-app-localization/tasks.md
- manage-app-language / 应用语言选项、系统区域解析、运行时切换、持久化消息及浏览器分享语言要求：openspec/specs/manage-app-language/spec.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
