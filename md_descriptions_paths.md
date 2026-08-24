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
- docs/security / FolderSpan 2026-08-21 全仓安全审计报告（cybersecurity-skills 方法论、中文漏洞清单、可折叠修复方案与防御性验证代码，FS-01 至 FS-05 已标记修复，FS-06 重新分诊为误报；含任意 MIME 授权 content URI 展示策略及 TLS 身份 v2-only 认证格式）：docs/security/2026-08-21-security-audit-report.md
- docs/security / FolderSpan 2026-08-21 全仓安全审计第二轮报告（FS-07 至 FS-10 已修复：FileProvider root-path、链路分享 content URI 旁路、WebRTC token 指纹缺失、iOS TLS 硬编码盐；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-21-security-audit-round-2.md
- docs/security / FolderSpan 2026-08-21 全仓安全审计第三轮报告（FS-11 至 FS-16 已修复：Pro 安装级缓存 DEK、AUTO_CONNECT 身份证明、CORS Origin 与 Host 同主机同端口、Android SEND grant、MCP 扫描 CIDR/端口约束、局域网 MCP 仅 HTTPS；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-21-security-audit-round-3.md
- docs/security / FolderSpan 2026-08-22 全仓安全审计第四轮报告（FS-17 至 FS-20 已修复：链路分享 client cookie 重签发、Darwin /var 别名、FavoritesWrite 缺 FilesRead、发现扫描带 access key；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-22-security-audit-round-4.md
- docs/security / FolderSpan 2026-08-23 全仓安全审计第五轮报告（FS-21～FS-27 已修复：设备 API/链路分享 CORS 广告地址白名单、WebRTC 默认 TURN 口令、MCP FilesShare 缺 FilesRead、心跳/WebRTC 发现仍带 access key、桌面剪贴板未接敏感路径、图片暂存世界可读、WebDAV 自定义鉴权头跟随跨主机重定向；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-23-security-audit-round-5.md
- docs/security / FolderSpan 2026-08-23 全仓安全审计第六轮报告（FS-28 已修复：链路分享批量下载脚本按语言转义 User-Agent 与目录路径，目录 HTML 使用 no-store；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-23-security-audit-round-6.md
- docs/security / FolderSpan 2026-08-23 全仓安全审计第七轮报告（FS-29～FS-31 已修复：MCP files.share 可签发可写链路分享、网盘 Local→Network 复制绕过敏感路径/跟随符号链接、Android SEND/拖放/剪贴板 URI grant 残留；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-23-security-audit-round-7.md
- docs/security / FolderSpan 2026-08-23 全仓安全审计第八轮报告（FS-32～FS-37 已修复：链路分享口令锁定竞态、本地打开跟随符号链接、FTPS 主机名校验、TLS 1.0/1.1、connect 饿死控制面、发现设备无界写入；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-23-security-audit-round-8.md
- docs/security / FolderSpan 2026-08-23 全仓安全审计第九轮报告（FS-38～FS-44 已修复：链路分享非广告 Host 分发前 403、Web 敏感设置 AES-GCM 金库、金库刮除历史明文、Desktop db/tls-identity 0700/0600、iOS 数据库与身份排除备份、网盘目录下载拒绝路径穿越且不跟随叶子 symlink、桌面缓存迁出全局 tmpdir；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-23-security-audit-round-9.md
- docs/security / FolderSpan 2026-08-24 全仓安全审计第十轮报告（复核 CSRF、XSS、开放重定向、归档穿越、导出组件、MCP、SMB 与 StreamSaver 等安全面，无新增置信度达标漏洞；含残留纵深防御建议与防御性验证代码）：docs/security/2026-08-24-security-audit-round-10.md
- docs/security / FolderSpan 2026-08-24 全仓安全审计第十一轮报告（FS-45～FS-46 已修复：链路分享非上传请求体限制与分块读取、待审/授权设备及通知和请求日志数量上限、缺失客户端 Cookie 时稳定派生身份；含可折叠修复方案与防御性验证代码）：docs/security/2026-08-24-security-audit-round-11.md
- docs/security / FolderSpan 敏感路径注册表与分级标记（含数据库、TLS 身份与 storage.salt、桌面 secure-settings 金库与凭据包装密钥、iOS Keychain、平台设置、运行态、MCP 暂存数据、编辑器恢复缓存及对外访问保护要求）：docs/security/sensitive-files-and-directories.md
- openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails / FileCard 跨协议、跨平台低内存图片缩略图变更提案（列表与网格展示、资源边界、可见项加载及兼容影响）：openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails/proposal.md
- openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails / FileCard 图片缩略图技术设计（100% 圆形裁剪、协议源解析、平台采样解码、并发取消、LRU 缓存与回退策略）：openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails/design.md
- openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails / FileCard 图片缩略图实施任务清单（核心策略、四协议、五类目标平台、Compose 接入与验证）：openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails/tasks.md
- openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails/specs/file-card-image-thumbnails / FileCard 图片缩略图行为规格（列表网格 100% 圆形展示、四协议支持、资源限额、失败回退与缓存身份）：openspec/changes/archive/2026-08-24-add-file-card-image-thumbnails/specs/file-card-image-thumbnails/spec.md
- openspec/specs/file-card-image-thumbnails / FileCard 图片缩略图正式行为规格（列表网格 100% 圆形展示、四协议支持、资源限额、失败回退与缓存身份）：openspec/specs/file-card-image-thumbnails/spec.md
- openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard / 剪贴板文件与图片内容粘贴变更提案（动机、能力范围、现有拖拽复用边界与影响）：openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard/proposal.md
- openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard / 剪贴板文件与图片内容粘贴技术设计（公共导入协调、四平台图片/文件载荷准备、任务资源租约、焦点保护与迁移策略）：openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard/design.md
- openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard / 剪贴板文件与图片内容粘贴实施任务清单（公共模型、图片转换、资源租约、平台适配、交互入口与验证矩阵）：openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard/tasks.md
- openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard/specs/paste-clipboard-files / 跨平台剪贴板真实文件与图片内容粘贴行为规格（入口、图片转换、目标快照、多文件/目录、冲突任务、资源释放与失败反馈）：openspec/changes/archive/2026-08-23-add-paste-files-from-clipboard/specs/paste-clipboard-files/spec.md
- openspec/specs/paste-clipboard-files / 跨平台剪贴板真实文件与图片内容粘贴主规格（入口、图片转换、目标快照、多文件/目录、冲突任务、资源释放与失败反馈）：openspec/specs/paste-clipboard-files/spec.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端与 Raw HTTP 路由规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
