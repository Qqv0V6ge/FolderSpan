# FolderSpan 插件跨端独立容器打开提案

## Why

当前插件工具箱页面和开发调试页面均在主界面 `AppNavigator` 内联打开，会覆盖文件管理主视图，且插件运行时的初始化与销毁绑死在主窗口组合树上，限制了多任务并排协作。将插件页面统一改为在移动端新 Activity（iOS/iPadOS 独立全屏模态容器）、桌面端新窗口、网页端新标签页中独立打开，可让插件工作台与主文件管理器并排独立运行，保持跨端一致的多任务体验。

## What Changes

- **BREAKING（宿主界面行为变更，插件包 ABI 不变）**：移除主界面导航栈内联打开插件页面的方式；所有工具箱插件入口及开发调试页面统一在平台独立容器中打开（内置的“插件管理”与“插件开发”宿主页面仍保留在主界面内）。
- **单入口单实例聚焦复用**：同一 `(projectId, pluginId, pageId)` 最多对应一个活跃独立容器，重复打开时唤起并聚焦已有容器；不同插件或同一插件声明的不同入口页面支持同时多开并排运行。
- **移动端独立容器**：
  - Android 新增同进程 `PluginHostActivity`（`exported="false"`），以 `FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_RETAIN_IN_RECENTS` 及唯一 `data` URI 启动，在系统最近任务中显示独立插件标题与图标，支持分屏与小窗，根层退出调用 `finishAndRemoveTask()`。
  - iOS / iPadOS 采用顶层独立全屏 `UIViewController` 模态容器承载插件页面（不开启全局 `UIApplicationSupportsMultipleScenes`，保护主应用单实例状态假设）。
- **桌面端并列二级窗口**：在 `application {}` 作用域动态管理受管二级 `Window`，每次打开采用统一固定初始尺寸 `960×680 dp`（不持久化单插件窗口大小）；支持托盘时关闭主窗口隐藏至托盘并保留插件窗口，无托盘环境下待主窗口与所有已打开插件窗口全部关闭后再退出进程，托盘“退出”统一关闭全部窗口。
- **网页端命名标签页与同源协同**：通过同步 `window.open` 与确定性窗口名打开轻量插件壳标签页（`/?pluginWindow=1&...`），不修改 `FolderSpanHeadless` 服务端协议；已有已登录主标签页时通过同源 `BroadcastChannel` 免密同步会话态（主标签页登出时同步锁屏），无主标签页冷打开时走常规管理密钥登录；基于 `Web Locks` 与受认证单调版本重载同步跨标签注册表、KV 缓存及开发调试单连接所有权。
- **进程级运行时保活与窗口级弹窗路由**：将插件运行时、存储同步与闹钟调度上移至进程级协调器，避免主窗口销毁或 Android 单独冷恢复插件 Activity 时断连；将目录动态授权弹窗与安全文件选择器定向路由至关联的活跃插件容器窗口。
- **保持插件契约不变**：不修改 `@folderspan/sdk`、`plugin.config.json`、`manifest.json` 签名结构与 `folderspan-plugin-studio`，现有 `.fsplugin` 插件包无需重新构建即可运行。

## Capabilities

### New Capabilities
- `plugin-standalone-containers`: 插件页面在 Android 独立多任务 Activity、iOS/iPadOS 全屏独立模态控制器、Desktop 固定初始尺寸并列二级窗口与 Web 命名插件壳标签页中的统一启动、单入口聚焦复用、进程级运行时保活、定向交互弹窗及 Web 同源会话/存储/开发锁协同。

### Modified Capabilities
- `plugin-toolbox-pages`: 工具箱插件入口页面由主导航栈内联推入改为启动或聚焦平台独立容器，根层返回或 `navigator.exit()` 关闭对应独立容器，非内容状态提供兜底退出栏，付费授权恢复动作回跳主界面。
- `plugin-development-mode`: 已配对开发项目的页面打开与首次配对展示改为使用平台独立容器，Web 端异步弹窗受阻时提供同步打开入口，并通过同源单业主锁协调开发调试连接避免多标签互踢。
- `plugin-directory-access`: 动态目录申请对话框在多窗口/多容器环境下定向挂载并展示于发起请求的插件所在活跃窗口宿主。
- `plugin-file-picker`: 安全文件选择器在多窗口/多容器环境下定向展示于发起请求的插件所在活跃窗口宿主，前后台焦点按目标容器窗口判定。

## Impact

- **客户端代码（`FolderSpan/`）**：涉及 `plugin`（跨标签已认证注册表/KV 单调重载钩子、弹窗宿主窗口定向路由）、`app/shared`（进程级运行时协调器、`PluginStandaloneShell`、`PluginWindowLauncher` 及 `noPlugin` 空桩）、`app/androidApp`（`PluginHostActivity` 与 Manifest）、`app/iosApp` 与 `iosMain`（全屏模态容器管理）、`app/desktopApp`（二级 `Window` 管理与并列退出协同）、`app/webApp` 与 `webMain`（独立插件壳路由、`BroadcastChannel` 会话/存储/开发连接锁协同）。
- **跨仓库边界**：插件属私有可选模块，不带入 `FolderSpanPublic/`；不修改 `FolderSpanHeadless`（及 `Public` / `Pro`）管理协议，不改动 `@folderspan/sdk`、`folderspan-plugin-studio` 及公开 API 参考文档；纯本地容器形态调整不扩大数据处理范围，无需变更软件功能协议或隐私政策。
