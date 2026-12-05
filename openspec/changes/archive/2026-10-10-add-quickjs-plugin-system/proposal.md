## Why

FolderSpan 目前没有扩展机制：工具箱的 7 个入口和文件菜单全部写死，新增工具只能改应用本体再发版。我们需要一套在 Android、Desktop、iOS、Web（JS/Wasm）上行为一致的第三方 JavaScript 插件系统。第三方开发者用一份代码就能给文件管理器增加工具页面和文件动作，插件在受限沙箱里运行，权限由用户明确授予。

## What Changes

- 新增插件运行环境：
  - Android、Desktop、iOS 使用 QuickJS（`io.github.dokar3:quickjs-kt`）。
  - Web 使用编译为 WebAssembly 的 QuickJS，所有插件运行时集中在一个专用 Web Worker 里。
  - 每个插件一个隔离实例，设有内存、执行时间、并发与队列上限。超限或崩溃时终止该插件；反复异常时自动停用。
  - 模块解析区分插件包内模块、宿主版本化 SDK 模块和 SDK 私有 `folderspan` 桥接；作者代码不能直接导入底层桥接。
- 新增 `.fsplugin` 插件包格式（唯一 v1 的明文 ZIP、自带密钥与外部密钥认证封套，全部正式模式强制签名）：
  - 支持从本地文件侧载安装、升级（禁止降级）、启用/停用和卸载。
  - 解包时做严格的安全校验：路径穿越、压缩炸弹、条目数量与体积上限。
  - 签名清单记录实际使用的宿主运行时模块及精确 ABI，安装和启动在执行作者代码前完成兼容检查。
- 新增权限模型：`storage`、`files.read`、`files.write`、`network`、`notifications`、`alarms`。
  - 安装时展示并征得同意，升级新增权限时需要重新同意，之后可以逐项撤销。
  - 文件权限按路径访问，可限定端点类型。应用私有数据和敏感路径始终禁止访问。
  - 网络只允许清单声明的 HTTPS 域名。
- 新增宿主 API：键值存储、文件列目录/读写/改名/删除/创建目录/复制移动（复制和移动进入任务列表）、受白名单约束的 HTTPS 请求、本地通知、持久化闹钟、定时器、控制台日志。
- 新增声明式 UI 协议 v1：
  - 插件提交组件树，宿主用应用的 Material 3 主题渲染成工具箱页面，事件回传给插件。
  - 不使用 WebView，也不动态加载 Compose 代码。
- 文件与目录菜单新增插件动作。适用条件支持文件/目录、单选/多选、扩展名和端点类型，单项菜单和多选批量菜单都生效。
- 工具箱新增“插件”入口，提供插件管理页，包括列表、详情、权限、日志、安装和卸载。已启用插件的页面排在官方入口之后。
- 提供开发者资料：TypeScript 类型声明、示例插件、开发文档。
- 插件只随 Pro 版本提供，与 Pro 共用 `includeProMain` 构建开关；`no-pro` 同时排除插件与 QuickJS，CI/CD 保持 `pro` / `no-pro` 两种版本。
- 不包含：插件市场在线安装、应用商店专用构建开关、后台常驻执行（闹钟只在应用进程存活时触发）。

## Capabilities

### New Capabilities

- `plugin-package`：插件包格式、清单字段与校验、解包安全限制，以及侧载安装、升级、启停、卸载的生命周期。
- `plugin-quickjs-runtime`：各平台插件执行环境，包括隔离、资源上限、按需启动与空闲回收、崩溃终止与自动停用、平台不可用时的降级提示。
- `plugin-permissions`：权限声明、安装与升级时的同意流程、撤销、按路径访问的文件边界与敏感路径排除、网络域名白名单。
- `plugin-host-api`：插件可调用的键值存储、文件、网络、通知、闹钟、定时器与日志接口，及其错误码和配额。
- `plugin-toolbox-pages`：声明式 UI 协议 v1 的组件、样式令牌、事件往返，以及插件页面在工具箱中的入口与各种状态。
- `plugin-file-actions`：插件在文件菜单中贡献的动作、适用条件匹配和调用时传给插件的上下文。
- `manage-plugins`：插件管理界面，包括安装入口、列表、详情、权限撤销、日志查看、启停和卸载。

### Modified Capabilities

（无）

## Impact

- 新模块 `:plugin`（`com.folderspan.plugin`），依赖 `:core`，由 `:app:shared` 直接依赖。`:core` 不依赖 `:plugin`。
- 新依赖：
  - `io.github.dokar3:quickjs-kt` 1.0.15（Android、JVM、iOS）
  - `com.soywiz:korlibs-compression` 6.0.0（zip inflate，已随 korlibs-io 出现在依赖图中）
  - npm `quickjs-emscripten-core@0.32.0`、`@jitl/quickjs-wasmfile-release-sync@0.32.0`（Web）
- 受影响的应用代码：
  - `ToolboxScreen`：稳定 key，新增插件入口与插件页面。
  - 文件菜单 `FileMenu`/`FileMenuItems`：新增插件动作分组；`FileScreen` 与 `HomeScreen` 同步修改。
  - `App.kt`：挂载同意对话框，启动闹钟调度。
  - Koin 模块、通知点击路由、中英文文案、清除应用数据时的目录清单。
- 构建与打包：
  - `:proMain`、`:plugin` 和 `:plugin:quickjs-patched` 一同加入或移出项目图；共享 UI 使用既有无插件接入，Web 清理残留插件资源。
  - Android 和 Desktop 的 R8/ProGuard 规则保留 QuickJS 绑定类。
  - Web 构建新增 Worker 脚本与 QuickJS wasm 资源，以及对应的 webpack 规则和资源复制任务。
- 平台限制：
  - quickjs-kt 没有 Windows ARM64 原生库，该平台的插件功能显示为不可用。
  - Web 端的插件网络请求受浏览器 CORS 约束。
  - iOS 与 Web 在后台不会触发闹钟。
- 文档：新增插件开发文档，并登记到 `md_descriptions_paths.md`。
