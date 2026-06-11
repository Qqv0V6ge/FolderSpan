# Markdown Files

本文件用于汇总仓库中（已排除根目录、`server/`）的 Markdown 文件及其路径；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network 任务传输与状态提示文本说明（含目录创建路径与扫描速度/并发提示）：docs/transfer-task-status-texts.md
- docs / 文件任务两阶段队列执行模型说明（含 Copy/Move/Delete/继续任务时序）：docs/file-task-queued-runtime-flow.md
- update-http-transfer-stability-speed / HTTP 传输稳定与提速变更提案：openspec/changes/update-http-transfer-stability-speed/proposal.md
- update-http-transfer-stability-speed / HTTP 传输稳定与提速技术设计：openspec/changes/update-http-transfer-stability-speed/design.md
- update-http-transfer-stability-speed / HTTP 传输稳定与提速实施任务清单：openspec/changes/update-http-transfer-stability-speed/tasks.md
- http-file-transfer-status / 自适应 HTTP 文件传输状态规格增量：openspec/changes/update-http-transfer-stability-speed/specs/http-file-transfer-status/spec.md
- http-socket-tls-transport / Raw HTTP 控制与数据容量隔离规格增量：openspec/changes/update-http-transfer-stability-speed/specs/http-socket-tls-transport/spec.md
- manage-file-operation-tasks / 文件任务自适应 HTTP 传输语义规格增量：openspec/changes/update-http-transfer-stability-speed/specs/manage-file-operation-tasks/spec.md
- add-small-file-archive-transfer / 批量小文件归档流传输变更提案：openspec/changes/add-small-file-archive-transfer/proposal.md
- add-small-file-archive-transfer / 批量小文件归档流传输技术设计（含 1MiB 阈值与流式解包）：openspec/changes/add-small-file-archive-transfer/design.md
- add-small-file-archive-transfer / 批量小文件归档流传输实施任务清单：openspec/changes/add-small-file-archive-transfer/tasks.md
- http-file-transfer-status / 批量小文件归档流传输规格增量：openspec/changes/add-small-file-archive-transfer/specs/http-file-transfer-status/spec.md
- http-socket-tls-transport / 归档流 Raw HTTP 数据路由与请求体流式处理规格增量：openspec/changes/add-small-file-archive-transfer/specs/http-socket-tls-transport/spec.md
- manage-file-operation-tasks / 文件任务归档流传输语义规格增量：openspec/changes/add-small-file-archive-transfer/specs/manage-file-operation-tasks/spec.md
- data/main / DiskMenuPermission：shared/src/commonMain/kotlin/app/filemanager/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：shared/src/commonMain/kotlin/app/filemanager/service/operation/AGENTS.md
- ui/screen/network/form / 网络表单：composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network/form/README.md
- ui / UI Agents 概览：composeApp/src/commonMain/kotlin/app/filemanager/ui/AGENTS.md
- ui/components / 组件规范：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/README.md
