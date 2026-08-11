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
- openspec/changes/archive/2026-08-11-add-share-list-drop-import / 分享列表外部文件导入提案（Desktop 拖放、Android 系统分享、iOS 文件打开与 Web 能力边界）：openspec/changes/archive/2026-08-11-add-share-list-drop-import/proposal.md
- openspec/changes/archive/2026-08-11-add-share-list-drop-import / 分享列表外部文件导入规格（Desktop 路由、移动端直达分享页、合并语义与资源存活期）：openspec/changes/archive/2026-08-11-add-share-list-drop-import/specs/share-list-drop-import/spec.md
- openspec/changes/archive/2026-08-11-add-share-list-drop-import / 分享列表外部文件导入设计（共享状态优先协调、移动端导航去重、Android content-URI 与 iOS security scope）：openspec/changes/archive/2026-08-11-add-share-list-drop-import/design.md
- openspec/changes/archive/2026-08-11-add-share-list-drop-import / 分享列表外部文件导入任务清单（Desktop 拖放、Android/iOS 系统入口、Web 不启用分享及跨平台构建验证）：openspec/changes/archive/2026-08-11-add-share-list-drop-import/tasks.md
- openspec/changes/archive/2026-08-11-browse-share-network / 链接分享隐藏条目透明度区分变更提案（隐藏数据视觉识别与交互行为保持）：openspec/changes/archive/2026-08-11-browse-share-network/proposal.md
- openspec/changes/archive/2026-08-11-browse-share-network / 链接分享隐藏条目透明度行为规格（隐藏/非隐藏文件与目录的渲染及交互约束）：openspec/changes/archive/2026-08-11-browse-share-network/specs/browse-share-network/spec.md
- openspec/changes/archive/2026-08-11-browse-share-network / 链接分享隐藏条目透明度技术设计（卡片修饰类、整卡透明度、淡入动画终态与模板测试）：openspec/changes/archive/2026-08-11-browse-share-network/design.md
- openspec/changes/archive/2026-08-11-browse-share-network / 链接分享隐藏条目透明度实施、测试、校验与文档索引任务清单：openspec/changes/archive/2026-08-11-browse-share-network/tasks.md
- openspec/specs/file-selector-constraints / FileSelector 独立显示与选择约束、文件类型、大小、目录导航及兼容性主规格：openspec/specs/file-selector-constraints/spec.md
- openspec/specs/adaptive-file-selector-layout / FileSelector 紧凑列表、宽屏可读扁平网格与全尺寸选择弹窗主规格：openspec/specs/adaptive-file-selector-layout/spec.md
- openspec/changes/archive/2026-08-12-enhance-file-selector / FileSelector 双阶段约束、响应式 List/Grid 与全尺寸选择弹窗变更提案：openspec/changes/archive/2026-08-12-enhance-file-selector/proposal.md
- openspec/changes/archive/2026-08-12-enhance-file-selector / FileSelector 显示约束、选择约束、类型/大小规则、目录导航与兼容性规格：openspec/changes/archive/2026-08-12-enhance-file-selector/specs/file-selector-constraints/spec.md
- openspec/changes/archive/2026-08-12-enhance-file-selector / FileSelector 紧凑列表、自适应大尺寸网格、扁平条目与全尺寸选择弹窗规格：openspec/changes/archive/2026-08-12-enhance-file-selector/specs/adaptive-file-selector-layout/spec.md
- openspec/changes/archive/2026-08-12-enhance-file-selector / FileSelector 约束模型、宽屏可读网格与可复用全尺寸弹窗技术设计：openspec/changes/archive/2026-08-12-enhance-file-selector/design.md
- openspec/changes/archive/2026-08-12-enhance-file-selector / FileSelector 双参数、List/Grid、宽屏扁平网格条目、弹窗与跨平台验证任务清单：openspec/changes/archive/2026-08-12-enhance-file-selector/tasks.md
- openspec/changes/archive/2026-08-11-add-feedback-ticket / 反馈与建议提交、登录用户工单跟踪及基础附件操作提案：openspec/changes/archive/2026-08-11-add-feedback-ticket/proposal.md
- openspec/changes/archive/2026-08-11-add-feedback-ticket / 反馈工单表单、列表、详情、工作流、基础附件与安全展示规格：openspec/changes/archive/2026-08-11-add-feedback-ticket/specs/feedback-ticket-management/spec.md
- openspec/changes/archive/2026-08-11-add-feedback-ticket / 反馈工单分层架构、网关接口、认证导航、基础附件选择与跨平台保存设计：openspec/changes/archive/2026-08-11-add-feedback-ticket/design.md
- openspec/changes/archive/2026-08-11-add-feedback-ticket / 反馈工单 API、仓库、导航、UI、基础附件及验证已完成任务清单：openspec/changes/archive/2026-08-11-add-feedback-ticket/tasks.md
- openspec/specs/feedback-attachment-transfers / 反馈附件双约束选择、分层校验、上传下载进度、安全保存与滚动可见性主规格：openspec/specs/feedback-attachment-transfers/spec.md
- openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers / 延续反馈工单的附件双约束、响应式选择器、真实进度与目的地优先下载提案：openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers/proposal.md
- openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers / 反馈附件选择、分层校验、上传下载进度、安全保存与滚动可见性规格：openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers/specs/feedback-attachment-transfers/spec.md
- openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers / 反馈附件选择器依赖、传输状态机、可重放进度、目的地优先下载与行内 UI 设计：openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers/design.md
- openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers / 反馈附件选择接入、分层校验、传输状态、网络进度、安全保存、UI 与跨平台验证结果及限制任务：openspec/changes/archive/2026-08-12-improve-feedback-attachment-transfers/tasks.md
