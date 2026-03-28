# Markdown Files

本文件用于汇总仓库中（已排除根目录、`server/`）的 Markdown 文件及其路径；描述按“目录名 + 文档内容”生成。

- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network 任务传输与状态提示文本说明：docs/transfer-task-status-texts.md
- data/main / DiskMenuPermission：shared/src/commonMain/kotlin/app/filemanager/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与路由规范）：shared/src/commonMain/kotlin/app/filemanager/service/http/AGENTS.md
- ui/screen/network/form / 网络表单：composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/network/form/README.md
- ui / UI Agents 概览：composeApp/src/commonMain/kotlin/app/filemanager/ui/AGENTS.md
- ui/components / 组件规范：composeApp/src/commonMain/kotlin/app/filemanager/ui/components/README.md
- openspec/changes/add-local-device-network-sync / 提案（新增 Local/Device/Network 同步与 Network->Network）：openspec/changes/add-local-device-network-sync/proposal.md
- openspec/changes/add-local-device-network-sync / 设计（同步执行、本机中转与同端点嵌套保护）：openspec/changes/add-local-device-network-sync/design.md
- openspec/changes/add-local-device-network-sync / 任务清单（同步能力实现与验证）：openspec/changes/add-local-device-network-sync/tasks.md
- openspec/changes/add-local-device-network-sync/specs/manage-sync-tasks / 规范增量（同步范围、Network->Network 与本机中转）：openspec/changes/add-local-device-network-sync/specs/manage-sync-tasks/spec.md
- openspec/changes/add-webrtc-data-channel-test / 提案（扩展 WebRTC 测试为多 peer 会话）：openspec/changes/add-webrtc-data-channel-test/proposal.md
- openspec/changes/add-webrtc-data-channel-test / 设计（单房间信令与多 PeerSession 管理）：openspec/changes/add-webrtc-data-channel-test/design.md
- openspec/changes/add-webrtc-data-channel-test / 任务清单（多会话连接、目标选择与验证）：openspec/changes/add-webrtc-data-channel-test/tasks.md
- openspec/changes/add-webrtc-data-channel-test/specs/view-webrtc-test-settings / 规范增量（WebRTC 测试页多 peer 控制）：openspec/changes/add-webrtc-data-channel-test/specs/view-webrtc-test-settings/spec.md
- openspec/changes/add-webrtc-data-channel-test/specs/webrtc-data-channel-file-transfer / 规范增量（多 peer 数据通道会话与定向传输）：openspec/changes/add-webrtc-data-channel-test/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/changes/add-webrtc-device-rpc / 提案（为 WebRTC 设备连接补授权审批与通知）：openspec/changes/add-webrtc-device-rpc/proposal.md
- openspec/changes/add-webrtc-device-rpc / 设计（先审批后建连的 WebRTC 设备连接流）：openspec/changes/add-webrtc-device-rpc/design.md
- openspec/changes/add-webrtc-device-rpc / 任务清单（信令审批消息、通知复用与状态联动）：openspec/changes/add-webrtc-device-rpc/tasks.md
- openspec/changes/add-webrtc-device-rpc/specs/webrtc-device-rpc / 规范增量（WebRTC 设备连接审批与超时处理）：openspec/changes/add-webrtc-device-rpc/specs/webrtc-device-rpc/spec.md
- openspec/changes/add-webrtc-device-rpc/specs/webrtc-signaling-server / 规范增量（信令服务器转发 WebRTC 审批消息）：openspec/changes/add-webrtc-device-rpc/specs/webrtc-signaling-server/spec.md
- openspec/changes/add-file-io-wake-lock / 提案（为活跃文件读写新增全平台防休眠）：openspec/changes/add-file-io-wake-lock/proposal.md
- openspec/changes/add-file-io-wake-lock / 设计（统一引用计数锁、平台降级与接入点）：openspec/changes/add-file-io-wake-lock/design.md
- openspec/changes/add-file-io-wake-lock / 任务清单（防休眠抽象、平台实现与验证）：openspec/changes/add-file-io-wake-lock/tasks.md
- openspec/changes/add-file-io-wake-lock/specs/manage-file-io-wake-lock / 规范增量（活跃文件内容读写期间防休眠）：openspec/changes/add-file-io-wake-lock/specs/manage-file-io-wake-lock/spec.md
- openspec/changes/add-drawer-webrtc-server-connections / 提案（在抽屉中新增 WebRTC 房间入口与成员展示）：openspec/changes/add-drawer-webrtc-server-connections/proposal.md
- openspec/changes/add-drawer-webrtc-server-connections / 任务清单（抽屉 WebRTC 分组实现与验证）：openspec/changes/add-drawer-webrtc-server-connections/tasks.md
- openspec/changes/add-drawer-webrtc-server-connections/specs/drawer-webrtc-server-connections / 规范增量（抽屉内加入房间与展示在线设备）：openspec/changes/add-drawer-webrtc-server-connections/specs/drawer-webrtc-server-connections/spec.md
