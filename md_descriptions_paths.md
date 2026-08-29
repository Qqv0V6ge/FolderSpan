# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径（根目录仅登记专项规范，已排除根目录其他通用文档和 `server/`；`openspec/` 登记主规范、活跃变更与已归档变更）；描述按“目录名 + 文档内容”生成。

- 根目录 / FolderSpan Compose Multiplatform 页面设计规范（Material 3、Widget 分层、五档宽度/三档高度、大屏 pane 空间利用、双屏折叠适配、无障碍与跨平台测试）：PAGE_DESIGN_GUIDELINES.md

- docs / 跨模块文档分类、主题索引与维护约定：docs/README.md
- docs/delivery / FolderSpan Android、Desktop（含双架构 Linux 与 Windows ARM64 便携包）、iOS 与 Web Release 打包命令、签名准备及产物位置：docs/delivery/release-packaging.md
- docs/delivery / FolderSpan develop 预览与正式 Release 工作流、Android 临时签名 Secrets、多平台产物、版本发布及故障排查：docs/delivery/ci-cd-pipeline.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/networking/network-protocol-requirements.md
- docs/networking / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/networking/ios-native-libs.md
- docs/networking / HTTP 客户端请求取消说明：docs/networking/http-client-request-cancel.md
- docs/networking / MCP Streamable HTTP 服务（含 Token Scope、本机默认监听与可选局域网、HTTP/HTTPS 端点、工具清单、四数据源跨源操作、4 MiB 范围读取、512 KiB 直接写入/追加、目录创建、乐观并发条件、敏感度标记与安全说明）：docs/networking/mcp-http-server.md
- docs/networking / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/networking/account-device-lan-auto-connect.md
- docs/product / 权限需求与新增指引：docs/product/permissions.md
- docs/product / 通知开发说明、跨平台系统通知与 Desktop 原生动作按钮、前后台与设备连接强提醒分发策略、账号通知 Markdown、链接与图片编写契约、路由目录、公开公告目录客户端及公告扇出边界、公开最新应用更新客户端（含 release/beta 渠道、打开关于页与切换渠道不请求、历史版本列表、本地页签 upsert、不发送系统通知）：docs/product/notifications.md
- docs/product / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、配置目标凭据包装密钥 `app.secrets.dataEncryptionKey`、单项上传、失败补推，以及“自动连接我的设备”、公告已读水位线等本机设置排除项）：docs/product/settings-sync-whitelist.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
- openspec/changes/add-connected-device-messaging / 仅允许在线已认证设备双向发送最长 1 MiB 文本并持久化离线历史的变更提案：openspec/changes/add-connected-device-messaging/proposal.md
- openspec/changes/add-connected-device-messaging / TLS Session/WebRTC 分块长消息、持久化确认、全新 SQLDelight 建库、离线历史、自动在线端点选择、当前/总数字符计数与多屏响应式消息页技术设计：openspec/changes/add-connected-device-messaging/design.md
- openspec/changes/add-connected-device-messaging / 已完成的长消息模型与存储、双传输分块、离线历史 UI、安全边界、自动端点兜底、多屏响应式布局、测试与验证任务清单：openspec/changes/add-connected-device-messaging/tasks.md
- openspec/changes/add-connected-device-messaging/specs/connected-device-messaging / 在线设备长文本传输、持久化确认与去重、离线历史、离线禁发、当前/总数字符计数及消息页多屏适配规范：openspec/changes/add-connected-device-messaging/specs/connected-device-messaging/spec.md
- openspec/changes/device-tls-session-transport / 原生设备 API 从 HTTP/1.1 迁移到 TLS 多路会话、持续 UDP Beacon 发现与手动 IP 回退的变更提案：openspec/changes/device-tls-session-transport/proposal.md
- openspec/changes/device-tls-session-transport / `folderspan/1` ALPN 与 Android 兼容、多路帧、信用窗口、单文件长生命周期恢复流、checkpoint 异步写回、后段吞吐诊断、速率平滑、有界 TLS 批量写出、持续 Beacon 发现及手动地址首次信任引导技术设计：openspec/changes/device-tls-session-transport/design.md
- openspec/changes/device-tls-session-transport / TLS 会话、流式传输、长生命周期吞吐回归、checkpoint 异步写回、后段吞吐诊断、速率稳定性、持续原生 Beacon 发现、发现日志降噪、浏览器 WebRTC 扫描保留、手动 IP 身份引导及验证任务清单：openspec/changes/device-tls-session-transport/tasks.md
- openspec/changes/device-tls-session-transport/specs/account-device-lan-connectivity / 可信账号设备通过有效 Beacon 身份证明自动建立局域网会话的增量规范：openspec/changes/device-tls-session-transport/specs/account-device-lan-connectivity/spec.md
- openspec/changes/device-tls-session-transport/specs/connect-browser-device-webrtc / 浏览器设备继续使用 WebRTC 且不连接原生会话端口的增量规范：openspec/changes/device-tls-session-transport/specs/connect-browser-device-webrtc/spec.md
- openspec/changes/device-tls-session-transport/specs/device-heartbeat / 已认证 TLS 会话通过控制流 Ping/Pong 更新在线状态的增量规范：openspec/changes/device-tls-session-transport/specs/device-heartbeat/spec.md
- openspec/changes/device-tls-session-transport/specs/device-tls-session-transport / 原生设备 TLS 多路会话、Android ALPN 互通、授权前 Identify、控制 RPC、多帧信用窗口、单文件长生命周期恢复流、checkpoint 异步写回、后段吞吐诊断与有界 TLS 批量写出规范：openspec/changes/device-tls-session-transport/specs/device-tls-session-transport/spec.md
- openspec/changes/device-tls-session-transport/specs/http-file-transfer-status / 分享 HTTP 保留状态头、原生设备改用会话信用、单文件持续流、checkpoint 异步写回、后段吞吐诊断、速率平滑和有界落盘的增量规范：openspec/changes/device-tls-session-transport/specs/http-file-transfer-status/spec.md
- openspec/changes/device-tls-session-transport/specs/http-socket-tls-transport / 设备端口仅接受证书钉扎 `folderspan/1` 会话并移除 HTTP 业务路由的增量规范：openspec/changes/device-tls-session-transport/specs/http-socket-tls-transport/spec.md
- openspec/changes/device-tls-session-transport/specs/lan-device-beacon / 原生持续签名 UDP Beacon 发现、正常每包日志静默、远端来源过滤、连接中状态保持以及未知手动地址 TLS 身份与指纹引导规范：openspec/changes/device-tls-session-transport/specs/lan-device-beacon/spec.md
- openspec/changes/device-tls-session-transport/specs/refresh-device-scan / 原生跨恢复持续 Beacon 发现且不再触发扫描、浏览器保持 WebRTC 发现的增量规范：openspec/changes/device-tls-session-transport/specs/refresh-device-scan/spec.md
- openspec/changes/handle-pasted-url-downloads / 主动粘贴 URL 下载、总大小确认与外部文件统一接收变更提案：openspec/changes/handle-pasted-url-downloads/proposal.md
- openspec/changes/handle-pasted-url-downloads / 下载设置弹窗、总大小确认、无固定大小上限、后台重试/分段线程、安全请求头与外部接收上下文技术设计：openspec/changes/handle-pasted-url-downloads/design.md
- openspec/changes/handle-pasted-url-downloads / 主动粘贴 URL 下载、已知长度校验和外部文件接收实现任务清单：openspec/changes/handle-pasted-url-downloads/tasks.md
- openspec/changes/handle-pasted-url-downloads/specs/open-clipboard-items / 用户触发剪贴板分流、URL 设置弹窗、原文回退与隐私日志增量规范：openspec/changes/handle-pasted-url-downloads/specs/open-clipboard-items/spec.md
- openspec/changes/handle-pasted-url-downloads/specs/paste-clipboard-files / 多平台剪贴板文件优先及非编辑态文字转交增量规范：openspec/changes/handle-pasted-url-downloads/specs/paste-clipboard-files/spec.md
- openspec/changes/handle-pasted-url-downloads/specs/pasted-url-downloads / URL 下载确认、总大小必需、无固定大小上限、重试、Cookie、User-Agent、自动请求头、线程与安全边界规范：openspec/changes/handle-pasted-url-downloads/specs/pasted-url-downloads/spec.md
- openspec/changes/handle-pasted-url-downloads/specs/receive-external-files / 系统分享文件与 URL 下载结果统一进入文件浏览器接收上下文规范：openspec/changes/handle-pasted-url-downloads/specs/receive-external-files/spec.md
