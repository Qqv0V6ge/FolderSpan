# Tasks

## 1. 进程级插件运行时与窗口级交互路由

- [x] 1.1 在 `plugin` 模块扩展 `PluginConsentController` 与 `PluginFilePickerController` 支持按窗口宿主 `hostId`、关联 `(projectId, pluginId)` 及前后台焦点路由请求，并通过 `./gradlew --no-daemon :plugin:jvmTest` 验证目录授权与文件选择请求只分发给目标活跃宿主且关闭该宿主时仅取消所属请求
- [x] 1.2 在 `PluginRepository`、`PluginDevelopmentManager` 与 `PluginStorageCoordinator` 增加受认证单调递增 `commitRevision` 及同源跨实例刷新接口（保留旧版本默认值 `0` 兼容与未认证/回放封禁），通过 `./gradlew --no-daemon :plugin:jvmTest` 验证同源新修订可热重载且旧修订回放仍被拒绝
- [x] 1.3 在 `app/shared` 实现进程级 `PluginProcessRuntimeCoordinator`（及 `noPlugin` 空桩），替代绑定在主界面组合树上的 `PluginRuntimeEffect` 与 `PluginStorageRuntimeEffect`，通过 `./gradlew --no-daemon :app:shared:jvmTest` 验证主界面卸载时不误关运行时且未同意软件协议前不启动插件引擎

## 2. 统一独立容器壳与入口切换

- [x] 2.1 在 `app/shared` 定义 `PluginWindowTarget`、`expect interface PluginWindowLauncher`（含 `noPlugin` 空实现）与 `PluginStandaloneShell`（正常内容态全屏无重复顶栏、非正常态提供关闭与重试兜底栏、根返回/`pageExits`/`Escape` 关闭容器、付费授权恢复回跳主界面），通过 `./gradlew --no-daemon :app:shared:jvmTest` 验证各状态切换与退出回调行为
- [x] 2.2 将 `pluginToolboxEntries()`、`PluginDevelopmentScreen` 打开动作与 `PluginDevelopmentManager.openPages` 切换为调用 `PluginWindowLauncher.open`，移除主导航内联推入 `PluginPageScreen` 路径，更新 `ToolboxScreenTest` 与 `PluginPageStartupTest` 并通过 `./gradlew --no-daemon :app:shared:jvmTest` 验证工具箱点击触发独立启动器且单入口不重复创建

## 3. Desktop 二级窗口与并列生命周期

- [x] 3.1 在 `app/desktopApp` 与 `jvmMain` 实现 `DesktopPluginWindowController` 与 `DesktopPluginWindowsHost`（统一固定初始尺寸 `960×680 dp`、最小尺寸 `360×480 dp`、DPI 密度与主题同步、本地化标题与插件图标、重复打开执行窗口置顶聚焦），通过桌面端单元测试验证窗口注册、同入口去重聚焦及重置默认尺寸行为
- [x] 3.2 调整 `app/desktopApp` 主窗口关闭与系统托盘退出协同逻辑（支持托盘时隐藏主窗口保留插件窗口；无托盘时待主窗口与全部插件窗口关闭后再退出进程；托盘“退出”全关），通过 `./gradlew --no-daemon :app:desktopApp:test` 验证有托盘与无托盘两种模式下的退出状态机

## 4. Android 与 iOS/iPadOS 移动端独立容器

- [x] 4.1 在 `app/androidApp` 与 `androidMain` 新增 `PluginHostActivity`（`exported="false"`、`resizeableActivity="true"`、`FLAG_ACTIVITY_NEW_DOCUMENT | FLAG_ACTIVITY_RETAIN_IN_RECENTS`、唯一 `folderspan-plugin://` URI、动态 `TaskDescription`、根层 `finishAndRemoveTask()`、付费恢复拉起 `MainActivity` 及进程冷恢复运行时自举），通过 `./gradlew --no-daemon :app:androidApp:assembleDebug` 与 Android 宿主单元测试验证 Intent 构造、URI 去重与冷恢复逻辑
- [x] 4.2 在 `iosMain` 与 `app/iosApp` 实现顶层独立全屏 `ComposeUIViewController` 插件模态管理器（保持 `UIApplicationSupportsMultipleScenes = false`，支持单入口聚焦切换与根层 `dismiss` 退出），在具备 Xcode 环境的 macOS 设备或编译检查任务上验证 iOS 目标编译通过

## 5. Web 命名标签页与同源协同

- [x] 5.1 在 `app/webApp` 与 `webMain` 实现同步 `window.open` 确定性窗口名启动器、`/?pluginWindow=1` 轻量 `WebPluginWindowApp` 壳、`document.title` 同步、异步开发弹窗受阻时的同步打开提示条，以及 `window.close()` 失败回退 `/` 逻辑，通过 `./gradlew --no-daemon :app:webApp:compileKotlinJs :app:webApp:compileKotlinWasmJs` 验证双 Web 目标编译通过
- [x] 5.2 在 `webMain` 实现 `BroadcastChannel` 同源管理会话免密同步（含主标签页登出同步锁屏与冷打开回退管理登录）、存储 `commitRevision` 与 KV 缓存失效广播，以及基于 `navigator.locks` 的开发项目单连接业主协调，通过 `:plugin:jsTest`（或浏览器测试）验证多标签并发读写不触发误判封禁且开发连接不互踢

## 6. 跨端集成核验与文档登记维护

- [x] 6.1 运行 `./gradlew --no-daemon :core:jvmTest :plugin:jvmTest :app:shared:jvmTest :app:desktopApp:test :app:androidApp:assembleDebug :app:webApp:compileKotlinWasmJs` 并确认 `-PincludeProMain=false` 无插件构建同样通过，核验本次启动的所有 Gradle 进程均已干净退出且 `md_descriptions_paths.md` 登记完整

## Workflow follow-up

- 在全部平台实现与验收记录齐备后执行 OpenSpec 归档流程，将增量规范合入 `openspec/specs/` 并同步更新 `md_descriptions_paths.md`。
