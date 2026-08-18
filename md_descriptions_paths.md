# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径（根目录仅登记专项规范，已排除根目录其他通用文档和 `server/`；`openspec/` 登记主规范、活跃变更与已归档变更）；描述按“目录名 + 文档内容”生成。

- 根目录 / FolderSpan Compose Multiplatform 页面设计规范（Material 3、Widget 分层、五档宽度/三档高度、大屏 pane 空间利用、双屏折叠适配、无障碍与跨平台测试）：PAGE_DESIGN_GUIDELINES.md

- docs / FolderSpan Android、Desktop（含双架构 Linux 与 Windows ARM64 便携包）、iOS 与 Web Release 打包命令、签名准备及产物位置：docs/release-packaging.md
- docs / FolderSpan develop 预览与正式 Release 工作流、Android 临时签名 Secrets、多平台产物、版本发布及故障排查：docs/ci-cd-pipeline.md
- docs / 权限需求与新增指引：docs/permissions.md
- docs / 通知开发说明、跨平台系统通知与 Desktop 原生动作按钮、前后台与设备连接强提醒分发策略、账号通知 Markdown、链接与图片编写契约、路由目录、公开公告目录客户端及公告扇出边界、公开最新应用更新客户端（含 release/beta 渠道、打开关于页与切换渠道不请求、历史版本列表）与稳定 app_update 通知及其打开下载页面动作按钮：docs/notifications.md
- docs / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/network-protocol-requirements.md
- docs / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/ios-native-libs.md
- docs / HTTP 客户端请求取消说明：docs/http-client-request-cancel.md
- docs / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/transfer-task-status-texts.md
- docs / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、单项上传、失败补推，以及“自动连接我的设备”、公告已读水位线等本机设置排除项）：docs/settings-sync-whitelist.md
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
- openspec / 通知中心公开公告页签（未登录可见、平台过滤、本机发布时间水位线、不计入铃铛未读）：openspec/specs/notification-announcement-tab/spec.md
- openspec / 通知中心公开公告页签变更提案（已归档）：openspec/changes/archive/2026-08-17-add-notification-announcement-tab/proposal.md
- openspec / 本地系统通知（跨端统一门面、点击与动作事件、桌面原生按钮、Web 降级）：openspec/specs/local-system-notifications/spec.md
- openspec / 以 KMPNotifier 与 Nucleus 替换 KNotify 的变更提案（已归档）：openspec/changes/archive/2026-08-17-replace-knotify-with-kmpnotifier/proposal.md
- openspec / 设置关于软件与原生端应用更新检查（关于页、手动/自动检查、渠道、历史版本、稳定 app_update 通知）：openspec/specs/about-software-app-updates/spec.md
- openspec / 设置关于软件与原生端应用更新检查变更提案（已归档）：openspec/changes/archive/2026-08-18-add-about-software-update-check/proposal.md
