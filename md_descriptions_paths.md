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
- openspec/specs/drawer-webrtc-server-connections / 规范（抽屉支持多个 WebRTC 房间入口与切换）：openspec/specs/drawer-webrtc-server-connections/spec.md
- openspec/specs/manage-file-operation-tasks / 规范（文件任务可控制 WebRTC 文件流暂停、继续与取消）：openspec/specs/manage-file-operation-tasks/spec.md
- openspec/specs/view-webrtc-settings / 规范（设置页支持多组 WebRTC host/room 配置）：openspec/specs/view-webrtc-settings/spec.md
- openspec/specs/webrtc-device-file-transfer-performance / 规范（生产 WebRTC 文件流支持暂停、继续与取消控制）：openspec/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support / 提案（WebRTC 抽屉支持多入口 host/room 切换）：openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/proposal.md
- openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support / 设计（多入口配置解析与单会话切换策略）：openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/design.md
- openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support / 任务清单（多入口 WebRTC 配置与抽屉切换实现）：openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/tasks.md
- openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/specs/drawer-webrtc-server-connections / 规范增量（抽屉展示并切换多个 WebRTC 房间入口）：openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/specs/drawer-webrtc-server-connections/spec.md
- openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/specs/view-webrtc-settings / 规范增量（设置页支持多组 WebRTC host/room 配置）：openspec/changes/archive/2026-04-06-add-webrtc-multi-session-support/specs/view-webrtc-settings/spec.md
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
- openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel / 提案（WebRTC 文件流传输支持暂停与取消控制）：openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/proposal.md
- openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel / 设计（任务驱动的 WebRTC 文件流暂停/继续/取消方案）：openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/design.md
- openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel / 任务清单（WebRTC 文件流暂停/取消实现与验证）：openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/tasks.md
- openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/specs/manage-file-operation-tasks / 规范增量（文件任务驱动 WebRTC 文件流暂停与取消）：openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/specs/manage-file-operation-tasks/spec.md
- openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/specs/webrtc-device-file-transfer-performance / 规范增量（生产 WebRTC 文件流支持暂停与取消）：openspec/changes/archive/2026-04-07-add-webrtc-transfer-pause-cancel/specs/webrtc-device-file-transfer-performance/spec.md
