# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径；同步范围排除根目录其他通用文档和 `server/`，`openspec/` 仅登记主规范、活跃变更与已归档变更；描述按“目录名 + 文档内容”生成。

- docs / 跨模块文档分类、主题索引与维护约定：docs/README.md
- docs/delivery / FolderSpan Android、Desktop（含双架构 Linux 与 Windows ARM64 便携包）、iOS 与 Web Release 打包命令、签名准备及产物位置：docs/delivery/release-packaging.md
- docs/delivery / FolderSpan develop 预览与正式 Release 工作流、Android 临时签名 Secrets、多平台产物、版本发布及故障排查：docs/delivery/ci-cd-pipeline.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/networking/network-protocol-requirements.md
- docs/networking / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/networking/ios-native-libs.md
- docs/networking / HTTP 客户端请求取消说明：docs/networking/http-client-request-cancel.md
- docs/networking / MCP Streamable HTTP 服务（含 Token Scope、本机默认监听与可选局域网、HTTP/HTTPS 端点、工具清单、四数据源跨源操作、4 MiB 范围读取、512 KiB 直接写入/追加、目录创建、乐观并发条件、敏感度标记与安全说明）：docs/networking/mcp-http-server.md
- docs/networking / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/networking/account-device-lan-auto-connect.md
- docs/networking / 唯一 FSAR2 小文件流格式、codec 能力协商、Session/WebRTC/链接分享映射、有界安全边界、任务回退与跨平台回滚说明：docs/networking/fsar-stream-transfer.md
- docs/product / 权限需求与新增指引：docs/product/permissions.md
- docs/product / 通知开发说明、跨平台系统通知与 Desktop 原生动作按钮、前后台与设备连接强提醒分发策略、账号通知 Markdown、链接与图片编写契约、路由目录、公开公告目录客户端及公告扇出边界、公开最新应用更新客户端（含 release/beta 渠道、打开关于页与切换渠道不请求、历史版本列表、本地页签 upsert、不发送系统通知）：docs/product/notifications.md
- docs/product / Local/Device/Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、配置目标凭据包装密钥 `app.secrets.dataEncryptionKey`、单项上传、失败补推、动态设备名不落设置，以及“自动连接我的设备”、公告已读水位线等本机设置排除项）：docs/product/settings-sync-whitelist.md
- openspec/changes/add-stream-compression-to-small-file-transfers / 跨 Session、WebRTC 与链接分享 HTTP 统一流式小文件装帧并提供整段可选 zstd 压缩的变更提案：openspec/changes/add-stream-compression-to-small-file-transfers/proposal.md
- openspec/changes/add-stream-compression-to-small-file-transfers / FSAR2 自描述流头、压缩协商、有界编解码、跨设备中继、安全边界及迁移回滚设计：openspec/changes/add-stream-compression-to-small-file-transfers/design.md
- openspec/changes/add-stream-compression-to-small-file-transfers / 流式小文件归档协议、设备与分享管线、任务语义、跨平台验证和性能验收实施任务：openspec/changes/add-stream-compression-to-small-file-transfers/tasks.md
- openspec/changes/add-stream-compression-to-small-file-transfers/specs / 跨 Session、WebRTC 与链接分享 HTTP 的唯一 FSAR2 小文件装帧、可选压缩、失败回退及旧格式拒绝规范：openspec/changes/add-stream-compression-to-small-file-transfers/specs/streaming-small-file-archive-transfer/spec.md
- openspec/changes/share-to-device-via-device-copy / 原生 App 设备分享改用 Session/WebRTC 设备复制管线的变更提案：openspec/changes/share-to-device-via-device-copy/proposal.md
- openspec/changes/share-to-device-via-device-copy / 设备分享作用域授权、无兼容回退的独立审批 TLS 端点、接收端复制及 View 生命周期设计：openspec/changes/share-to-device-via-device-copy/design.md
- openspec/changes/share-to-device-via-device-copy / 设备分享切换至设备复制管线、审批端点回归修复及开发期协议收紧的实施任务与进度：openspec/changes/share-to-device-via-device-copy/tasks.md
- openspec/changes/share-to-device-via-device-copy/specs / Save、Auto-Save 与 View 请求处理规范：openspec/changes/share-to-device-via-device-copy/specs/handle-device-share-requests/spec.md
- openspec/changes/share-to-device-via-device-copy/specs / 原生设备分享传输参数来源规范：openspec/changes/share-to-device-via-device-copy/specs/http-file-transfer-status/spec.md
- openspec/changes/share-to-device-via-device-copy/specs / 原生设备分享升级为受限设备连接、无兼容回退的独立审批 TLS 端点与设备复制规范：openspec/changes/share-to-device-via-device-copy/specs/share-to-device-device-copy/spec.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端、Raw HTTP 路由及无兼容回退的独立设备分享审批 TLS 端点规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
