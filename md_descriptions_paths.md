# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径（根目录仅登记专项规范，已排除根目录其他通用文档和 `server/`；`openspec/` 登记主规范、活跃变更与已归档变更）；描述按“目录名 + 文档内容”生成。

- 根目录 / FolderSpan Compose Multiplatform 页面设计规范（Material 3、Widget 分层、五档宽度/三档高度、大屏 pane 空间利用、双屏折叠适配、无障碍与跨平台测试）：PAGE_DESIGN_GUIDELINES.md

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
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
- openspec/changes/add-feedback-ticket / 反馈与建议及统一反馈工单工作区变更提案（抽屉菜单入口、动机、范围、能力与影响）：openspec/changes/add-feedback-ticket/proposal.md
- openspec/changes/add-feedback-ticket / 反馈与建议及反馈工单行为规格（公开提交、登录工单、工作流操作、附件、鉴权与无障碍）：openspec/changes/add-feedback-ticket/specs/feedback-ticket-management/spec.md
- openspec/changes/add-feedback-ticket / 反馈与建议及反馈工单技术设计（抽屉菜单入口、Pro 分层、网关路由、会话、单路由工单工作区、软件内置附件选择器、跨平台保存与验证策略）：openspec/changes/add-feedback-ticket/design.md
- openspec/changes/add-feedback-ticket / 反馈与建议抽屉菜单入口及单路由反馈工单工作区实施任务清单：openspec/changes/add-feedback-ticket/tasks.md
- openspec/changes/archive/2026-08-10-add-linkshare-browser-preview / 已归档的链接分享浏览器原生文件预览变更提案（保守预览资格、浏览器最终显示、卡片主体下载与安全边界）：openspec/changes/archive/2026-08-10-add-linkshare-browser-preview/proposal.md
- openspec/changes/archive/2026-08-10-add-linkshare-browser-preview / 已归档的链接分享浏览器原生预览规格（浏览器能力、UTF-8 文本、卡片主体下载、附件回退、Range、安全隔离与图标交互状态）：openspec/changes/archive/2026-08-10-add-linkshare-browser-preview/specs/browse-share-network/spec.md
- openspec/changes/archive/2026-08-10-add-linkshare-browser-preview / 已归档的链接分享浏览器原生预览技术设计（跨平台 MIME、浏览器能力、卡片主体下载、响应交付、文件卡片与安全策略）：openspec/changes/archive/2026-08-10-add-linkshare-browser-preview/design.md
- openspec/changes/archive/2026-08-10-add-linkshare-browser-preview / 已归档的链接分享浏览器原生文件预览实施与回归任务清单：openspec/changes/archive/2026-08-10-add-linkshare-browser-preview/tasks.md
