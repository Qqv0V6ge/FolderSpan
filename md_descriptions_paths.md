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
- add-root-access-libsu / OpenSpec 变更提案（基于 libsu 的 Android Root 权限与特权文件访问）：openspec/changes/add-root-access-libsu/proposal.md
- add-root-access-libsu / OpenSpec 技术设计（Root 授权、特权文件客户端与 Shizuku/root fallback）：openspec/changes/add-root-access-libsu/design.md
- add-root-access-libsu / OpenSpec 规格增量（Android Root 文件访问）：openspec/changes/add-root-access-libsu/specs/android-root-file-access/spec.md
- add-root-access-libsu / OpenSpec 规格增量（Root 权限设置与提醒）：openspec/changes/add-root-access-libsu/specs/manage-permission-settings/spec.md
- add-root-access-libsu / OpenSpec 实施任务清单：openspec/changes/add-root-access-libsu/tasks.md
- update-copy-empty-entry-precreate / OpenSpec 变更提案（复制任务预创建目录和空文件）：openspec/changes/update-copy-empty-entry-precreate/proposal.md
- update-copy-empty-entry-precreate / OpenSpec 技术设计（空文件队列与目录预创建顺序）：openspec/changes/update-copy-empty-entry-precreate/design.md
- update-copy-empty-entry-precreate / OpenSpec 规格增量（文件任务 manifest 执行顺序）：openspec/changes/update-copy-empty-entry-precreate/specs/manage-file-operation-tasks/spec.md
- update-copy-empty-entry-precreate / OpenSpec 实施任务清单：openspec/changes/update-copy-empty-entry-precreate/tasks.md
- migrate-to-androidx-navigation3 / OpenSpec 变更提案（迁移到 AndroidX Navigation 3 与 NavigationEvent）：openspec/changes/migrate-to-androidx-navigation3/proposal.md
- migrate-to-androidx-navigation3 / OpenSpec 技术设计（Navigation 3 路由栈、导航边界与返回处理）：openspec/changes/migrate-to-androidx-navigation3/design.md
- migrate-to-androidx-navigation3 / OpenSpec 规格增量（应用导航能力）：openspec/changes/migrate-to-androidx-navigation3/specs/app-navigation/spec.md
- migrate-to-androidx-navigation3 / OpenSpec 实施任务清单：openspec/changes/migrate-to-androidx-navigation3/tasks.md
- data/main / DiskMenuPermission：shared/src/commonMain/kotlin/app/filemanager/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：shared/src/commonMain/kotlin/app/filemanager/service/operation/AGENTS.md
- pro / AGENTS 指南（Pro 可拆卸源码 source set、分层、网络会话与 UI 状态规范）：shared/src/pro/AGENTS.md
- ui/screen/network/form / 网络表单：composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network/form/README.md
- ui / UI Agents 概览：composeApp/src/commonMain/kotlin/app/filemanager/ui/AGENTS.md
- ui/components / 组件规范：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/README.md
