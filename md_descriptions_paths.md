# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径；同步范围排除根目录其他通用文档和 `server/`，`openspec/` 仅登记主规范、活跃变更与已归档变更；描述按“目录名 + 文档内容”生成。

- docs / 跨模块文档分类、主题索引与维护约定：docs/README.md
- docs/delivery / FolderSpan Android、Desktop（含 macOS 中英文原生安装器、签名公证、双架构 Linux 与 Windows ARM64 createReleaseDistributable 便携包及原生 WebRTC 限制）、Headless Runtime 专属管理监听、开发启动与 none/JS/Wasm 独立生产打包及便携归档、iOS 与 Web Release 打包命令、JS/Wasm 独立分发与可选兼容合包、体积优化与字体回退、Web 编译内存、签名准备及产物位置：docs/delivery/release-packaging.md
- docs/delivery / FolderSpan 主分支 CI、私有 Pro 子模块与只读访问令牌配置、共享 Linux 虚拟显示与音频测试环境、macOS 原生安装器测试与打包、X11 输入扩展运行库及分支缓存、正式网关与 Web 内存/超时配置、JS/Wasm 与 Pro/普通版独立构建矩阵、App 与 Headless 独立预览/发布工作流及标签、Headless 六平台三种界面组合与 Web 归档复用、跨平台 Bash 打包、独立 Release 草稿、Android 临时签名 Secrets、私钥解密排查及源码/R8 配置、多平台产物和故障排查：docs/delivery/ci-cd-pipeline.md
- app/desktopApp/installer / macOS 原生中英文安装器、复制与替换保护、路径隔离、最低系统版本同步、预览测试、Gradle/CI 接入和签名公证：app/desktopApp/installer/README.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/networking/network-protocol-requirements.md
- docs/networking / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/networking/ios-native-libs.md
- docs/networking / Device HTTP 路由客户端 requestId、batchId 请求取消说明（Remote Share 使用 Session，不在此范围）：docs/networking/http-client-request-cancel.md
- docs/networking / MCP Streamable HTTP 服务（含原生生命周期与 Runtime 客户端监听归属、Token Scope、本机默认监听与可选局域网、HTTP/HTTPS 端点、仅列出和连接已发现设备的工具、四数据源跨源操作、4 MiB 范围读取、512 KiB 直接写入/追加、目录创建、乐观并发条件、敏感度标记与安全说明）；含终态任务清理失败码、同 ID 重试与数据保护边界：docs/networking/mcp-http-server.md
- docs/networking / Headless Runtime Web UI 与 Desktop 原有服务隔离（run 与 IDEA hotRun 开发版资源快速启动、none/JS/Wasm 独立发行与 JAR 资源读取、访问密钥离线重置与存储位置、端口 12043、统一 runtime 登录与内联目标切换、移除 standalone、显式会话令牌、默认跨域访问与可选来源白名单、明文 HTTP 风险、WebSocket 平台协议与 HTTP 正文、宿主设备/FSAR 正文直接传输与分享范围响应、原生目录数量与不可读回退同步、轻量递归统计、完整文件名与冲突原因、受限目录计数边界、符号链接拒绝、有界事件推送、浏览器目标隔离与资源回收）：docs/networking/web-ui.md
- openspec/specs/headless-management-api / Headless 管理 API 的平台协议、默认 HTTP/HTTPS 跨域访问、可选来源白名单、Host 与显式令牌校验、原生操作和资源生命周期规范：openspec/specs/headless-management-api/spec.md
- docs/networking / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/networking/account-device-lan-auto-connect.md
- docs/networking / WebRTC 统一 Session 的候选期限、双栈与多 TURN URI、原生服务错误码、认证观测方向、Linux 地址切换、浏览器与双 Android 互通、SSH Mac/iOS、严格测试 CA 的 Android TLS 443 中继/证书拒绝复验、资源恢复和锁文件边界：docs/networking/device-session-over-webrtc.md
- docs/networking / 唯一 FSAR2 小文件流格式、codec 能力协商、Session/WebRTC/链接分享映射、设备分享 Session 边界与跨平台回滚说明：docs/networking/fsar-stream-transfer.md
- docs/product / 各平台权限检查、显式申请与设置入口、Android 通知总开关及拒绝恢复、iOS/macOS 局域网、Windows/Linux 通知和防火墙引导、Web 站点与文件授权说明、未知状态及可选高级权限：docs/product/permissions.md
- docs/product / 通知开发说明、各平台通知状态检查与权限页显式申请和设置恢复、跨平台系统通知与 Desktop 原生动作按钮、前后台与设备连接强提醒分发策略、账号通知 Markdown、链接与图片编写契约、路由目录、公开公告目录客户端及公告扇出边界、公开最新应用更新客户端（含 release/beta 渠道、打开关于页与切换渠道不请求、历史版本列表、本地页签 upsert、不发送系统通知）：docs/product/notifications.md
- docs/product / Local/Device/Session Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）；含异常残留路径与占用空间提示、取消自动清理、重启核对、终态删除及清理失败重试/直接删除文案：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、配置目标凭据包装密钥 `app.secrets.dataEncryptionKey`、单项上传、失败补推、设备 ID 首次非空写入后不可覆盖或清除、动态设备名不落设置，以及“自动连接我的设备”、公告已读水位线等本机设置排除项）：docs/product/settings-sync-whitelist.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端、Raw HTTP 路由及无兼容回退的独立设备分享审批 TLS 端点规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
- docs/security / 第十五轮全仓安全审计（FS-49 八个文件变更入口的符号链接与 FS-50 来源/CORS 边界修复、源码核对修正、无旧兼容或迁移的交付约束、47 项回归及 JVM/JS/Wasm 编译证据，保留原有明文 HTTP 风险）：docs/security/2026-10-04-security-audit-round-15.md
- docs/security / 第十六轮全仓安全审计（原 16/17 文件来自同轮扫描，登记 FS-51 / FS-52，本地读入口及 JVM/Android SFTP/SMB 已修复，82 项专项通过，注明 iOS 尚未修复与 SMB 服务端透明解析边界）：docs/security/2026-10-04-security-audit-round-16.md
- packaging / 免费渠道打包配方、安装升级与启动验证、候选下载和后续上架事项：packaging/README.md
- third-party / 普通版第三方声明维护、来源核验、运行时源码对应证据和离线生成说明：third-party/README.md
- third-party/maven/okhttp-publicsuffix-source / OkHttp 公共后缀数据与对应来源说明：third-party/maven/okhttp-publicsuffix-source/README.md
- third-party/native / iOS 原生依赖源码与重链接交付要求：third-party/native/IOS-RELINK-REQUIREMENTS.md
- third-party/native/licenses/skia-external/libjpeg-turbo / libjpeg-turbo 上游许可原文：third-party/native/licenses/skia-external/libjpeg-turbo/LICENSE.md
- third-party/native/licenses/webrtc-android / Android WebRTC 上游第三方许可原文：third-party/native/licenses/webrtc-android/WEBRTC.md
- third-party/native/licenses/webrtc-desktop-branch7977/third_party/libjpeg_turbo / 桌面 WebRTC 所用 libjpeg-turbo 上游许可原文：third-party/native/licenses/webrtc-desktop-branch7977/third_party/libjpeg_turbo/LICENSE.md
