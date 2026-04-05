# Markdown Files

本文件用于汇总仓库中（已排除根目录、`server/`）的 Markdown 文件及其路径；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network 任务传输与状态提示文本说明（含目录创建路径提示）：docs/transfer-task-status-texts.md
- data/main / DiskMenuPermission：shared/src/commonMain/kotlin/app/filemanager/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与路由规范）：shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md
- ui/screen/network/form / 网络表单：composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network/form/README.md
- ui / UI Agents 概览：composeApp/src/commonMain/kotlin/app/filemanager/ui/AGENTS.md
- ui/components / 组件规范：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/README.md
- openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel / 提案（复用每个 peer 的持久 payload 通道）：openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/proposal.md
- openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel / 设计（会话级 payload 通道复用与顺序发送）：openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/design.md
- openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel / 任务清单（持久 payload 通道实现与验证）：openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/tasks.md
- openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/specs/webrtc-device-file-transfer-performance / 规范增量（生产 WebRTC 复用持久 payload 通道）：openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/specs/webrtc-data-channel-file-transfer / 规范增量（测试页连续文件复用 payload 通道）：openspec/changes/archive/2026-04-05-update-webrtc-persistent-payload-channel/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial / 提案（WebRTC 文件传输改为串行单流）：openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/proposal.md
- openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial / 设计（串行单流发送与保留确认机制）：openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/design.md
- openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial / 任务清单（串行单流改造与验证）：openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/tasks.md
- openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/specs/webrtc-device-file-transfer-performance / 规范增量（生产 WebRTC 改为串行单流）：openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/specs/webrtc-data-channel-file-transfer / 规范增量（测试页文件传输改为串行单流）：openspec/changes/archive/2026-04-05-refactor-webrtc-file-transfer-to-serial/specs/webrtc-data-channel-file-transfer/spec.md
