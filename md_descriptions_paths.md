# Markdown Files

本文件用于汇总仓库中的专项 Markdown 文件及其路径；同步范围排除根目录其他通用文档和 `server/`，`openspec/` 仅登记主规范、活跃变更与已归档变更；描述按“目录名 + 文档内容”生成。

- .codex/skills/folderspan-plugin-docs-sync / 插件变更与文档站教程同步、可配置教程目录、主题页面定位及验证要求：.codex/skills/folderspan-plugin-docs-sync/SKILL.md
- docs / 跨模块文档分类、产品与 Material 3 插件开发主题索引及维护约定：docs/README.md
- docs/delivery / FolderSpan Android、Desktop（含双架构 Linux 与 Windows ARM64 createReleaseDistributable 便携包及原生 WebRTC 限制）、iOS 与 Web Release 打包命令、私有插件的公开 Git 历史隔离、可选插件子模块与缺失目录自动关闭、Pro 与插件共用构建开关、JS/Wasm 独立分发与可选兼容合包、体积优化与字体回退、Web 编译内存、签名准备及产物位置：docs/delivery/release-packaging.md
- docs/delivery / FolderSpan 主分支 CI、共享 Linux 虚拟显示与音频测试环境、可选插件子模块凭据与无插件 CI、插件随 Pro 构建、X11 输入扩展运行库及分支缓存、正式网关与 Web 内存/超时配置、JS/Wasm 与 Pro/普通版独立构建矩阵及产物、跨平台 Bash 打包、预览与 Release 草稿工作流、Android 临时签名 Secrets、私钥解密排查及源码/R8 配置、多平台产物和故障排查：docs/delivery/ci-cd-pipeline.md
- docs/networking / 网络协议新增/维护需求清单（含 S3 Ktor 实现、iOS/Web 与断点续传）：docs/networking/network-protocol-requirements.md
- docs/networking / iOS 原生网络依赖（FTP/SFTP/SMB）：docs/networking/ios-native-libs.md
- docs/networking / Device HTTP 路由客户端 requestId、batchId 请求取消说明（Remote Share 使用 Session，不在此范围）：docs/networking/http-client-request-cancel.md
- docs/networking / MCP Streamable HTTP 服务（含 Token Scope、本机默认监听与可选局域网、HTTP/HTTPS 端点、仅列出和连接已发现设备的工具、四数据源跨源操作、4 MiB 范围读取、512 KiB 直接写入/追加、目录创建、乐观并发条件、敏感度标记与安全说明）：docs/networking/mcp-http-server.md
- docs/networking / 同账号设备局域网自动连接（含本机默认关闭开关、五分钟可信快照、严格身份字段、显式授权模式、发现/连接签名证明、防重放与临时授权撤销）：docs/networking/account-device-lan-auto-connect.md
- docs/networking / WebRTC 作为统一 Device Session 字节载体的建连审批、一次性授权、可靠有序通道、背压上限、关闭链路、平台装配及验证说明：docs/networking/device-session-over-webrtc.md
- docs/networking / 唯一 FSAR2 小文件流格式、codec 能力协商、Session/WebRTC/链接分享映射、设备分享 Session 边界与跨平台回滚说明：docs/networking/fsar-stream-transfer.md
- docs/product / 权限需求与新增指引：docs/product/permissions.md
- docs/product / 通知开发说明、跨平台系统通知与 Desktop 原生动作按钮、前后台与设备连接强提醒分发策略、账号通知 Markdown、链接与图片编写契约、路由目录、公开公告目录客户端及公告扇出边界、公开最新应用更新客户端（含 release/beta 渠道、打开关于页与切换渠道不请求、历史版本列表、本地页签 upsert、不发送系统通知）：docs/product/notifications.md
- docs/product / Local/Device/Session Share/Network/WebRTC 任务传输与状态提示文本说明（含目录创建路径、扫描速度/并发与传输剩余时间）：docs/product/transfer-task-status-texts.md
- docs/product / 设置与数据同步白名单（含远端较新值覆盖策略、文件共享访问密钥、手动同步分类、数据快照 key、配置目标凭据包装密钥 `app.secrets.dataEncryptionKey`、单项上传、失败补推、设备 ID 首次非空写入后不可覆盖或清除、动态设备名不落设置，以及“自动连接我的设备”、公告已读水位线等本机设置排除项）：docs/product/settings-sync-whitelist.md
- data/main / DiskMenuPermission：core/src/commonMain/kotlin/com/folderspan/data/main/DiskMenuPermission.md
- ui/components/drawer / 抽屉展开/收起：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/drawer/README.md
- service/http / AGENTS 指南（HTTP 客户端、Raw HTTP 路由及无兼容回退的独立设备分享审批 TLS 端点规范）：core/src/commonMain/kotlin/com/folderspan/service/http/AGENTS.md
- service/operation / AGENTS 指南（通用操作遍历/文件执行并发与端点策略组件）：core/src/commonMain/kotlin/com/folderspan/service/operation/AGENTS.md
- proMain / AGENTS 指南（独立 Pro Kotlin Multiplatform 模块、分层、网络会话、普通用户文案与 UI 状态规范）：proMain/AGENTS.md
- ui/screen/network/form / 网络表单：app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/network/form/README.md
- ui / UI Agents 概览：app/shared/src/commonMain/kotlin/com/folderspan/ui/AGENTS.md
- ui/components / 组件规范：app/shared/src/commonMain/kotlin/com/folderspan/ui/components/README.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 复用既有分享入口、URL 元数据进入侧栏来源与粘贴确认下载的变更提案：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/proposal.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 移除独立导入桥接、URL 文件浏览与目标交付、延迟分享、任务数据映射及成功清理设计：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/design.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads / 分享入口复用、URL 交付与任务清理、桥接移除回归及跨端编译、验收范围、用户确认收尾和归档记录：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/tasks.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/open-clipboard-items / URL 元数据文件列表、复制粘贴下载确认与隐私日志增量规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/open-clipboard-items/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/paste-clipboard-files / 多平台剪贴板文件优先及非编辑态文字转交增量规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/paste-clipboard-files/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/pasted-url-downloads / 主动粘贴 URL 下载任务、响应检查、重试、请求头、线程、通用任务数据映射、结果交付与成功任务清理规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/pasted-url-downloads/spec.md
- openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/share-list-drop-import / 外部文件分享导入、URL 系统分享文件列表、下载结果合并与资源生命周期规范：openspec/changes/archive/2026-09-05-handle-pasted-url-downloads/specs/share-list-drop-import/spec.md
- openspec/changes/add-quickjs-plugin-system / 随 Pro 提供的全平台 QuickJS 第三方 JS 插件系统（侧载安装、权限、宿主 API、工具箱页面与文件动作）变更提案：openspec/changes/add-quickjs-plugin-system/proposal.md
- openspec/changes/add-quickjs-plugin-system / 跨平台 QuickJS 架构、SDK、业务宿主、唯一 v1 三种正式包模式、独立认证分桶与原子换桶设计：openspec/changes/add-quickjs-plugin-system/design.md
- openspec/changes/add-quickjs-plugin-system / 跨平台 QuickJS 插件、名称与标题仅用字符串、三种模式安装、独立认证注册记录与原子换桶、业务宿主及验证任务：openspec/changes/add-quickjs-plugin-system/tasks.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-package / 插件包与清单、名称和描述仅用字符串、侧载安装、升级与数据生命周期规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-package/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-toolbox-pages / 工具箱页面入口、标题仅用字符串、声明式组件树与导航规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-toolbox-pages/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-file-actions / 文件动作字符串标题、匹配条件、菜单呈现与调用上下文规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-file-actions/spec.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk / API 版本 1、开发页直接配对、一次启动、保存即刷新、唯一 TypeScript Widget 页面、内部导航、工具箱可见性与移除旧模式的变更提案：openspec/changes/add-plugin-development-mode-and-widget-sdk/proposal.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk / 当前 API 1 Material 3 Widget、开发页直接配对与撤销、统一路由组件身份、完整快照、TypeScript 构建、明文隔离开发服务、源码诊断和三种正式包模式设计：openspec/changes/add-plugin-development-mode-and-widget-sdk/design.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk / Widget SDK、开发页直接配对与连接准备、内存热更新、仅接受完整当前快照、三种模式打包、源码诊断实现验收任务：openspec/changes/add-plugin-development-mode-and-widget-sdk/tasks.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-widget-sdk / API 版本 1、开发页直接配对与不可用状态、TypeScript Widget、内部导航与传参返回、完整快照拒绝缺项、自动状态与生命周期、组件身份、Material 3 与 Modifier 布局及上下文规范：openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-widget-sdk/spec.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-development-mode / 项目配对、revision 更新、状态恢复与重启、失败恢复、权限及正式环境隔离和重连规范：openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-development-mode/spec.md
- openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-developer-tooling / TypeScript 工具链、明文开发构建、配对热更新、源码诊断、强制签名私钥生成与隔离、跨设备三种模式发布规范：openspec/changes/add-plugin-development-mode-and-widget-sdk/specs/plugin-developer-tooling/spec.md
- plugin/wasm / 独立仓库文档链接与宿主构建位置、定制 QuickJS WASM 与原生 Kotlin 适配层补丁的版本、重建方法、拒绝追踪语义和验证命令：plugin/wasm/README.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-package / 唯一 v1 三种正式包模式、外部密钥选择与认证后清单解析、ECDSA 强制签名与同 ID 身份绑定、解包限制及跨设备安装升级卸载规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-package/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-quickjs-runtime / Pro 专属构建、跨平台 QuickJS 执行环境、隔离、资源上限、按需启动回收、自动停用与不可用降级规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-quickjs-runtime/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-permissions / 插件权限声明、同意与撤销、运行时检查与单项申请、按路径文件边界及网络域名白名单规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-permissions/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-host-api / 插件权限检查与申请、键值存储、文件、网络、通知、闹钟、定时器与日志接口规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-host-api/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-toolbox-pages / 工具箱插件页面与声明式 UI 协议 v1 规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-toolbox-pages/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/plugin-file-actions / 插件文件菜单动作声明、匹配与调用上下文规范：openspec/changes/add-quickjs-plugin-system/specs/plugin-file-actions/spec.md
- openspec/changes/add-quickjs-plugin-system/specs/manage-plugins / 管理页、三种模式签名安装、外部密钥选择、仅诊断的签名者冲突提示与启停权限日志规范：openspec/changes/add-quickjs-plugin-system/specs/manage-plugins/spec.md
- openspec/changes/reuse-device-session-over-webrtc / 共享 Session 运行时、一次性审批授权与有界字节通道设计：openspec/changes/reuse-device-session-over-webrtc/design.md
- openspec/changes/reuse-device-session-over-webrtc / WebRTC 复用统一 Device Session 的变更提案：openspec/changes/reuse-device-session-over-webrtc/proposal.md
- openspec/changes/reuse-device-session-over-webrtc/specs/connect-browser-device-webrtc / connect-browser-device-webrtc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/connect-browser-device-webrtc/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/device-session-over-webrtc / device-session-over-webrtc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/device-session-over-webrtc/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-data-channel-file-transfer / webrtc-data-channel-file-transfer 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-data-channel-file-transfer/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-bookmark-rpc / webrtc-device-bookmark-rpc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-bookmark-rpc/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-file-rpc / webrtc-device-file-rpc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-file-rpc/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-file-transfer-performance / webrtc-device-file-transfer-performance 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-file-transfer-performance/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-path-rpc / webrtc-device-path-rpc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-path-rpc/spec.md
- openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-rpc / webrtc-device-rpc 增量规范：openspec/changes/reuse-device-session-over-webrtc/specs/webrtc-device-rpc/spec.md
- openspec/changes/reuse-device-session-over-webrtc / 实现任务及全平台验证收尾状态：openspec/changes/reuse-device-session-over-webrtc/tasks.md
- openspec/specs/lan-device-beacon / 局域网签名广播、未验证设备展示、手动证书指纹信任确认与连接限制规范：openspec/specs/lan-device-beacon/spec.md
- openspec/specs/mcp-automation-tools / MCP 书签、收藏、最近记录、任务、已发现设备连接、网络、同步与跨数据源文件自动化工具规范：openspec/specs/mcp-automation-tools/spec.md
- openspec/specs/mcp-http-server / MCP Streamable HTTP 传输、会话、Bearer Token 权限、TLS、Host/Origin 校验与限流规范：openspec/specs/mcp-http-server/spec.md

- docs/product / 独立私有插件仓库与可选子模块、v1 包加密与强制签名、API 1 Material 3 Widget、目录授权、Canvas 与十种图表、Compose 语言映射、源码诊断和保留原实例的首帧原子热重载指南：docs/product/plugin-development.md
- plugin/sdk / SDK 0.1.0 的 UI/SDK 演示、Endpoint 与目录授权、Canvas/图表入口、Compose 原声明映射、图形资源归属及同步与异步调用边界：plugin/sdk/README.md
- plugin/graphics-api / Compose 图形 API 固定基线、原语言映射、默认参数与重载、生成及行为证据范围：plugin/graphics-api/README.md
- plugin/graphics-api / Compose 图形共同闭包的完整声明、参数、返回值与原 Kotlin 签名参考：plugin/graphics-api/reference.md
- plugin/sdk/src/graphics / CanvasWidget 原生承载、页面资源域、输入与显示帧、生命周期和图像编码接口：plugin/sdk/src/graphics/README.md
- plugin/sdk/src/charts / 十种原生图表的数据、控制器、视口与跟随、同步绘制、可访问数据及图像导出接口：plugin/sdk/src/charts/README.md

- plugin/docs-sync / 插件文档同步验证脚本、补丁与报告仅本地保留、Git 忽略规则及临时副本清理约定：plugin/docs-sync/README.md
- plugin/tooling / 独立仓库文档链接与宿主构建位置、工具 0.1.0 的 API 1 项目创建、目录规则校验、强制 ECDSA 签名、私钥隔离、严格编译、源码导入、明文开发构建与配对：plugin/tooling/README.md
- plugin/examples/sdk-showcase / 文件目录授权、UI/SDK 独立页面、Canvas 与十种图表及 Compose 绘画课程、覆盖检查和三种模式签名演示包：plugin/examples/sdk-showcase/README.md

- docs/product / 全量 Material Symbols 与单 Widget 代码、图标搜索、工具箱图标继承、页面内浮层边界、官网 36 类组件与全部样式、144 个原生工厂、命名插槽、Modifier、主题令牌、控制器与唯一 API 1 契约：docs/product/plugin-material3-ui.md
- openspec/changes/redesign-plugin-ui-material3 / 无兼容层重设计插件 UI、对齐完整 Material 3 与 Expressive 的变更提案：openspec/changes/redesign-plugin-ui-material3/proposal.md
- openspec/changes/redesign-plugin-ui-material3 / API 1、UI/SDK 独立工具箱页面、废弃示例清理与测试夹具迁移、页面内浮层、图库全部变体直接展示、原生组件与插槽、控制器协议、插件 Scaffold、删除旧 UI 兼容与迁移及跨平台对照设计：openspec/changes/redesign-plugin-ui-material3/design.md
- openspec/changes/redesign-plugin-ui-material3 / Material 3 插件 UI 的实现、UI/SDK 独立页面验证与打包、全量 Material Symbols、单 Widget 代码与布局图库、工具箱图标修复、页面浮层边界、废弃示例与产物清理任务、自动化证据与未完成交互和 Apple 平台验收：openspec/changes/redesign-plugin-ui-material3/tasks.md
- openspec/changes/redesign-plugin-ui-material3/specs/plugin-material3-ui / 插件 UI/SDK 演示页面分离、Material 3 组件、主题、Modifier、生命周期、控制器、浮层页面边界、全量 Material Symbols 字形、单 Widget 代码及布局同页展示、工具箱图标继承及唯一协议规范：openspec/changes/redesign-plugin-ui-material3/specs/plugin-material3-ui/spec.md

- plugin/icons / Material Symbols 固定官方修订、Apache-2.0 许可、离线六字形生成与完整码点校验：plugin/icons/README.md

- openspec/changes/encrypt-plugin-private-storage / v1 三种正式包模式、独立认证分桶与全明文开发提案：openspec/changes/encrypt-plugin-private-storage/proposal.md
- openspec/changes/encrypt-plugin-private-storage / AES-GCM 原包密钥与 HMAC 认证分桶索引、独立平台密钥、包摘要、Web 锁、Android/Desktop 文件锁与 iOS 进程互斥、授权变更检测与失败关闭设计：openspec/changes/encrypt-plugin-private-storage/design.md
- openspec/changes/encrypt-plugin-private-storage / 唯一 v1 三种模式包、认证分桶、外部密钥选择、攻击回归和冗余清理；Linux/Android/Web 验收与 Apple/Windows 和真机分发待验收任务：openspec/changes/encrypt-plugin-private-storage/tasks.md
- openspec/changes/encrypt-plugin-private-storage/specs/plugin-private-storage / 唯一 v1 三种模式正式包、独立 HMAC 认证根、明文开发、只导入和重开 AES 包密钥、完整安装包签名与持久签名者校验、失败关闭和保护边界规范：openspec/changes/encrypt-plugin-private-storage/specs/plugin-private-storage/spec.md

- docs/product / 工具 0.1.0 的 ECDSA P-256/SHA-256 强制签名、规范二进制输入、公钥身份绑定、冲突拒绝、开发隔离与跨平台互通契约：docs/product/plugin-signing.md
- plugin / 独立私有插件仓库结构、SDK 与工具构建、本地 npm 分发、可选子模块接入及缺失目录时的宿主行为：plugin/README.md

- openspec/changes/add-plugin-endpoint-sdk / Endpoint 四类来源对象、标准目录、书签与共享入口的变更提案：openspec/changes/add-plugin-endpoint-sdk/proposal.md
- openspec/changes/add-plugin-endpoint-sdk / 来源专用 API、标准目录 Session/WebRTC 查询、授权检查及文件引用设计：openspec/changes/add-plugin-endpoint-sdk/design.md
- openspec/changes/add-plugin-endpoint-sdk / 四类来源重整、标准目录、SDK、权限与引用测试及教程同步任务：openspec/changes/add-plugin-endpoint-sdk/tasks.md
- openspec/changes/add-plugin-endpoint-sdk/specs/plugin-endpoint-sdk / Endpoint 来源专用对象、本地/设备标准目录和书签、当前授权及引用衔接规范：openspec/changes/add-plugin-endpoint-sdk/specs/plugin-endpoint-sdk/spec.md

- openspec/changes/add-plugin-canvas-and-charts / 插件原生 Canvas、完整 Compose 绘图契约与十种交互图表变更提案：openspec/changes/add-plugin-canvas-and-charts/proposal.md
- openspec/changes/add-plugin-canvas-and-charts / 图形 SDK 与原生桥接、资源和任务归属、Worker 隔离、平台集成及发布兼容依据设计：openspec/changes/add-plugin-canvas-and-charts/design.md
- openspec/changes/add-plugin-canvas-and-charts / 图形 API、Canvas 执行、图表、平台测试及文档同步任务与未完成验收范围：openspec/changes/add-plugin-canvas-and-charts/tasks.md
- openspec/changes/add-plugin-canvas-and-charts/specs/plugin-canvas-compose-parity / Compose 绘图共同闭包、原语言语义、声明映射和行为一致性规范：openspec/changes/add-plugin-canvas-and-charts/specs/plugin-canvas-compose-parity/spec.md
- openspec/changes/add-plugin-canvas-and-charts/specs/plugin-canvas-execution / Canvas 原生执行、同步输入、显示帧、资源域、销毁和开发重载规范：openspec/changes/add-plugin-canvas-and-charts/specs/plugin-canvas-execution/spec.md
- openspec/changes/add-plugin-canvas-and-charts/specs/plugin-charts / 十种图表、数据与控制器、交互视口、同步自定义绘制和导出规范：openspec/changes/add-plugin-canvas-and-charts/specs/plugin-charts/spec.md
- openspec/changes/restrict-plugin-directory-access / 插件目录白名单、可编辑授权与动态用途申请变更提案：openspec/changes/restrict-plugin-directory-access/proposal.md
- openspec/changes/restrict-plugin-directory-access / 目录状态匹配、认证授权、多平台本地目录句柄执行与远端失败关闭设计：openspec/changes/restrict-plugin-directory-access/design.md
- openspec/changes/restrict-plugin-directory-access / 目录授权、文件网关、UI/SDK、教程和安全验证实施任务：openspec/changes/restrict-plugin-directory-access/tasks.md
- openspec/changes/restrict-plugin-directory-access/specs/plugin-directory-access / 四类来源精确身份、通配目录、用户修改、动态用途与逐次执行边界规范：openspec/changes/restrict-plugin-directory-access/specs/plugin-directory-access/spec.md
