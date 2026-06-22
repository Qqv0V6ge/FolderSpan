# Markdown Files

本文件用于汇总仓库中（已排除根目录、`server/`）的 Markdown 文件及其路径；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/transfer-task-status-texts.md
- docs / 文件任务两阶段队列执行模型说明（含 Copy/Move/Delete/继续任务时序）：docs/file-task-queued-runtime-flow.md
- docs / 设置同步白名单（含单项上传策略、允许上传的设置 key、类型、默认值与排除项）：docs/settings-sync-whitelist.md
- sync-device-role-network-sync-settings / OpenSpec 变更提案（设备、角色、网络、同步任务 Pro 设置同步）：openspec/changes/sync-device-role-network-sync-settings/proposal.md
- sync-device-role-network-sync-settings / OpenSpec 技术设计（SettingApiService 快照同步与本地密文字段传输）：openspec/changes/sync-device-role-network-sync-settings/design.md
- sync-device-role-network-sync-settings / OpenSpec 规格增量（Pro 配置设置同步）：openspec/changes/sync-device-role-network-sync-settings/specs/sync-pro-configuration-settings/spec.md
- sync-device-role-network-sync-settings / OpenSpec 规格增量（网络盘 Pro 同步）：openspec/changes/sync-device-role-network-sync-settings/specs/manage-network-drives/spec.md
- sync-device-role-network-sync-settings / OpenSpec 规格增量（同步任务 Pro 同步）：openspec/changes/sync-device-role-network-sync-settings/specs/manage-sync-tasks/spec.md
- sync-device-role-network-sync-settings / OpenSpec 实施任务清单：openspec/changes/sync-device-role-network-sync-settings/tasks.md
- data/main / DiskMenuPermission：shared/src/commonMain/kotlin/app/filemanager/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：shared/src/commonMain/kotlin/app/filemanager/service/operation/AGENTS.md
- pro / AGENTS 指南（Pro 可拆卸源码 source set、分层、网络会话与 UI 状态规范）：shared/src/pro/AGENTS.md
- ui/screen/network/form / 网络表单：composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network/form/README.md
- ui / UI Agents 概览：composeApp/src/commonMain/kotlin/app/filemanager/ui/AGENTS.md
- ui/components / 组件规范：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/README.md
