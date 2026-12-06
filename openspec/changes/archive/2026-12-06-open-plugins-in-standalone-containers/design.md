# FolderSpan 插件跨端独立容器打开技术设计

## Context

变更动机与能力范围见 `proposal.md`。当前客户端存在以下必须显式处理的架构约束：

1. **单页面宿主排他绑定**：`PluginRuntimeManager.mutableTrees`（`Map<PluginId, Map<PageId, PluginUiNode>>`）、`PluginGraphicsPageHosts`（重复挂载同一 `(pluginId, pageId)` 直接抛异常）、`PluginInstance.pages`（`MutableSet<String>`）与 `@folderspan/sdk` 的 `WidgetPages` 均按单一 `(pluginId, pageId)` 组织生命周期；不同插件或同一插件的不同 `pageId` 天然正交。
2. **运行时生命周期与主界面强耦合**：`PluginRuntimeEffect` 与 `PluginStorageRuntimeEffect` 当前在主窗口 `App()` 的 `AppRuntimeEffects` 中挂载，且 `finally` 块执行 `development.close(); manager.close()`。若 Android 从系统最近任务单独冷恢复插件 Activity，或系统回收后台 `MainActivity`，会导致运行时未初始化或被意外关闭。
3. **全局单例交互控制器无窗口归属**：`PluginConsentController` 与 `PluginFilePickerController` 仅维护全局计数与单一待处理流，在多窗口/多 Activity 下无法区分发起请求的窗口宿主。
4. **插件自带顶栏与根退出协议**：现有正式工作台插件与 `sdk-showcase` 均在 Widget 树内自行构建 `Scaffold` + `TopAppBar` 并通过 `context.navigator.exit()` 发送 `pageExit` 事件。
5. **Web 同源多标签三大底层冲突**：
   - `WebUiAttachment.sessionToken` 仅保存在当前标签页内存，而 Web 端插件（`web-js` / `web-wasm`）仅使用浏览器 `IndexedDB` 与云端同步接口，不调用 `WebUiPlatformClient` 文件网关；
   - `PluginRepository.load()` 每秒校验 `check(!loaded || digest == registryDigest)`，`PluginDevelopmentManager.verifyRegistry()` 校验 `check(saved == registry)`，同源另一标签页合法更新 `registry.json`（含设置闹钟、修改权限、安装卸载）会在 1 秒内触发虚假“宿主外篡改”全局封禁；
   - `devtools-socket.mjs` 按配对 `tokenHash` 排他保留单一 `host:` WebSocket 连接并强制 `terminate()` 旧连接，两个标签页同时连接同一开发项目会引发无限重连风暴。

## Goals / Non-Goals

**Goals:**
- 在 Android、iOS/iPadOS、Desktop（Windows/macOS/Linux）与 Web（JS/Wasm）四端以独立系统容器取代主界面导航栈内联插件页，实现单入口聚焦复用与多插件并排运行。
- 将插件运行时初始化与保活提升至进程级，支持主窗口隐藏/销毁及 Android 插件卡片独立冷恢复。
- 实现窗口级授权弹窗与安全文件选择器精准路由。
- 在不改动 `FolderSpanHeadless` 服务端协议与 `@folderspan/sdk` ABI 的前提下，闭环解决 Web 多标签会话共享、已认证存储单调重载与开发调试单连接协调。

**Non-Goals:**
- 不支持同一 `(projectId, pluginId, pageId)` 同时多开多个独立窗口副本（避免改动 SDK 与图形桥接 ABI）。
- 不新增清单 `launchMode` 配置字段，不扩展公开 SDK（如编程式 `ui.openPage` 留作后续独立变更）。
- 不开启 iOS/iPadOS 全局 `UIApplicationSupportsMultipleScenes`（避免破坏主应用 `MainState` / `FileState` 单实例假设）。
- 不持久化桌面端单个插件窗口的用户自定义拖拽尺寸，每次打开统一采用固定默认尺寸。
- 不修改 `FolderSpanHeadless`（含 `Public` / `Pro`）管理协议或会话配额。

## Decisions

### 1. 进程级运行时协调器（`PluginProcessRuntimeCoordinator`）
- **方案**：在 `app/shared` 新增 Koin 单例 `PluginProcessRuntimeCoordinator`，监听 `SettingsUtils.welcomeAgreementAccepted` 并在 `pluginScope` 内通过互斥锁幂等启动 `PluginRuntimeManager.initialize()`、`PluginDevelopmentManager.initialize()`、`PluginAlarmScheduler.start()` 与 `runPluginStorageRuntime(...)`。前后台同步状态聚合自所有已挂载窗口宿主的可见性并集。Desktop 在 `exitApplication()` 统一执行 `close()`；Web 在当前标签页卸载时关闭本标签页实例。
- **备选方案对比**：保留 `@Composable` 引用计数（最后一个窗口卸载时关闭运行时）会在 Android 切换配置或关闭唯一插件卡片后再点工具箱时频繁重启引擎并丢失 10 分钟空闲保活缓存，因此采用进程级常驻协调器。

### 2. 统一独立容器壳（`PluginStandaloneShell`）与启动器契约（`PluginWindowLauncher`）
- **方案**：
  - 定义 `PluginWindowTarget(val pluginId: String, val pageId: String, val projectId: String? = null)` 及跨平台 `expect interface PluginWindowLauncher`（提供 `open(target)`、`close(target)`、`closeProject(projectId)`）。
  - 工具箱 `pluginToolboxEntries()`、`PluginDevelopmentScreen` 的项目打开操作与 `PluginDevelopmentManager.openPages` 统一调用 `PluginWindowLauncher.open(...)`；彻底移除 `AppNavigator.openPluginPage` 内联推栈路径。
  - `PluginStandaloneShell` 复用现有 `PluginPageScreen` 的状态机、图形宿主绑定与事件分发：当 `viewState == PageViewState.Content` 时直接全屏渲染 `PluginUiRenderer`（避免与插件自带 `TopAppBar` 重叠）；当处于加载中、错误、空白、已停用、未同意软件协议或付费授权拦截状态时，展示带本地化标题和关闭按钮的兜底宿主顶栏。收到 `pageExits`、根路由返回或根层 `Escape` 键时调用容器 `onCloseContainer()`。付费恢复动作（登录/市场/订单）调用平台主窗口唤起回调并推入对应主界面路由。

### 3. 窗口级定向交互控制器（`PluginConsentController` & `PluginFilePickerController`）
- **方案**：为两个控制器引入 `PluginUiHostRegistration(val hostId: String, val target: PluginWindowTarget?, val focused: StateFlow<Boolean>, val foreground: StateFlow<Boolean>)`。
  - 当请求携带目标 `(projectId, pluginId)`（如 `fs.requestAccess`、`fs.pick`）且存在匹配该插件且处于前台的独立容器宿主时，将请求绑定至该 `hostId`，仅该容器渲染对话框；该容器卸载时仅取消绑定在其上的在途请求。
  - 安装确认等无特定插件窗口的请求路由至主窗口（或当前聚焦宿主）。`PluginHostApi` 中 `filePicker.available` 改为按目标插件关联宿主（或任意前台宿主）判定。

### 4. 四端容器实现细节
- **Android（`PluginHostActivity`）**：
  - 在 `AndroidManifest.xml` 注册 `exported="false"`、`resizeableActivity="true"` 的 `PluginHostActivity`（同进程）。
  - 启动 `Intent` 使用唯一 `data = Uri.parse("folderspan-plugin://${projectId ?: "installed"}/$pluginId/$pageId")` 并附带 `FLAG_ACTIVITY_NEW_DOCUMENT or FLAG_ACTIVITY_RETAIN_IN_RECENTS`（不加 `FLAG_ACTIVITY_MULTIPLE_TASKS`），由系统自动对同一 URI 聚焦复用已有最近任务卡片，对不同 URI 建立独立卡片并支持分屏/自由窗口。
  - 通过 `setTaskDescription` 动态更新最近任务卡片标题与插件图标；根层退出调用 `finishAndRemoveTask()`。
- **iOS / iPadOS（顶层全屏模态控制器）**：
  - 在 `iosMain` 维护已打开的 `PluginWindowTarget -> UIViewController` 映射表。打开目标时，若已在顶层展示则直接保持；若在模态链下方则切换至顶层展示；否则从根窗口顶层控制器 `present` 全新的 `ComposeUIViewController`（`modalPresentationStyle = UIModalPresentationFullScreen`）。根层退出调用 `dismissViewControllerAnimated`。
- **Desktop（`DesktopPluginWindowsHost`）**：
  - 在 `app/desktopApp` 的 `application {}` 内渲染 `DesktopPluginWindowController.windows` 列表，每个条目挂载独立 `Window`，固定初始尺寸 `960.dp × 680.dp`（最小尺寸 `360.dp × 480.dp`，乘以 `initialWindowScale`），独立套用 `rememberWindowSystemScale` 与 `ProvideDesktopDensity`。已打开同一目标时通过 AWT `Window.toFront()` + `requestFocus()` 置顶聚焦。
  - 主窗口关闭时：支持托盘则隐藏至托盘；不支持托盘则设 `isMainWindowVisible = false`，当 `!isMainWindowVisible && pluginWindows.isEmpty()` 时自动触发 `exitApplication()`；托盘菜单“退出”清空所有插件窗口并调用 `exitApplication()`。
- **Web（独立插件壳标签页 + 同源 `BroadcastChannel` 协同）**：
  - **命名标签打开**：同步调用 `window.open("/?pluginWindow=1&pluginId=...&pageId=...", "folderspan-plugin:...")` 保住用户激活态并复用同名标签页；`PluginDevelopmentManager.openPages` 异步触发若返回 `null`（被浏览器弹窗拦截），由 `PluginDevelopmentScreen` 展示可同步点击打开的操作条。
  - **免改 Headless 会话协同**：URL 含 `pluginWindow=1` 时启动轻量 `WebPluginWindowApp`（不启动 `MainScreen`、设备发现与后台分享）。启动时通过 `BroadcastChannel("folderspan-webui-plugin-v1")` 广播 `hello`；若同源存在已认证主标签页，主标签页回复当前 `target.origin` 与活跃会话确认，插件标签页据此初始化 `RuntimeScopedSettings` 并直接挂载 `PluginStandaloneShell`（关闭标签页时不调用 `/api/web-ui/logout`）；主标签页登出或会话失效时广播 `locked` 使所有插件标签页立即回退到 `WebUiLoginContent`；无已认证主标签页冷启动时直接走常规 `WebUiLoginContent` 登录。
  - **跨标签已认证存储与 KV 缓存同步**：在 `PluginRegistry` 与 `DevelopmentRegistry` 中增加单调递增的 `commitRevision`（受既有 `AuthenticatedPluginBlobStore` HMAC 索引保护），并在提交 `registry.json`、`development/registry.json` 或 `kv-sync.json` 后通过 `BroadcastChannel("folderspan-plugin-storage-v1")` 广播变更通知。兄弟标签页收到通知或在 `verifyStorage()` / `verifyRegistry()` 检测到已通过认证且 `commitRevision` 严格大于本地缓存的新快照时，安全更新内存 `registryDigest`、`installedCache`、`DevelopmentRegistry` 及失效 `PluginStorageCoordinator.caches[pluginId]`；对于未认证修改或 `commitRevision` 回退，仍按原安全策略拒绝并封禁。
  - **Web 开发连接单业主锁**：对每个开发 `projectId`，通过浏览器 `navigator.locks.request("folderspan-plugin-dev-owner:$projectId")` 协调连接归属：独立开发插件标签页打开期间优先持有该 `projectId` 的 `PluginDevelopmentEnvironment` 调试与热重载连接，主标签页的开发管理操作（重载/热重启/重置/撤销）经 `BroadcastChannel` 转发执行，彻底消除同一配对 `token` 双连接互踢。

## Risks / Trade-offs

- **[Risk] 浏览器拦截异步 `window.open`** → 工具箱与开发页列表点击均在同步用户手势回调内直接调用 `window.open`；仅首次异步配对完成自动打开可能受浏览器策略拦截，此时回退为页面内一键同步打开提示条。
- **[Risk] 第三方插件未自行绘制关闭按钮导致在 iOS 全屏模态中难以退出** → 非正常内容态统一提供宿主关闭顶栏；内容态保留系统边缘返回手势（`NavigationBackHandler`）与外接键盘 `Escape` 退出支持。
- **[Risk] Web 用户手动输入插件标签页 URL 时 `window.close()` 被浏览器忽略** → 执行 `window.close()` 后若窗口仍存活，回退导航至同源根路径 `/` 主界面。
- **[Risk] 旧安装记录升级至含 `commitRevision` 的 `PluginRegistry`** → `commitRevision` 默认值为 `0`，既有本地安装记录反序列化无缝兼容，首次写入起单调递增，无需数据迁移脚本。

## Migration Plan

1. 本次变更仅涉及客户端宿主界面承载与同源浏览器多标签页协调，不改变 `.fsplugin` 包格式、签名、网络接口或后端存储结构。
2. 已安装插件及其本地/云端同步 KV 数据、闹钟与目录授权原位保留，`commitRevision` 以默认值 `0` 平滑兼容既有存储。
3. 若需回滚，恢复客户端构建即可回到主界面内联路由模式，不会污染持久层格式。
