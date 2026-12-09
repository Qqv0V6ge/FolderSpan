# Proposal

## Why

用户在插件市场详情页和已安装插件详情页都看不到插件的使用说明，只能依赖作者的一段描述。需要在私有 `proMain` 模块内提供只读的多页面文档查看（目录、页内互链、图片），并在两个入口按「有公开文档才显示」的原则暴露入口。

## What Changes

- 在 `gradle/libs.versions.toml` 与 `proMain/build.gradle.kts` 引入 `com.mikepenz:multiplatform-markdown-renderer-m3`，依赖只加在私有 `proMain`，不影响 `FolderSpanPublic`。实施第一步先验证它在 Kotlin 2.4.21、Compose 1.13.0 下能否编译 `proMain` 的全部目标；不兼容时退回在 `proMain` 内扩展既有通知 Markdown 解析器，补上表格与 `doc:`/`asset:` 链接。
- 数据层：`PluginApiService` 新增 `docs(pluginId)`、`docPage(pluginId, slug)`、`docAsset(pluginId, assetId)`，路径段统一经 `pluginPathSegment()` 编码，图片读取有 5 MiB 上限并校验 `image/*`；新增 `PluginDocIndex`、`PluginDocPage` 领域模型；`MarketplaceRepository` 与 `DefaultPluginRepository` 增加对应方法，404 映射为「无文档」而非错误，图片字节在内存做 LRU 缓存。
- 导航与界面：`ProRoute` 新增 `ProPluginDocsRoute(pluginId, slug)`，`ProRoutes` 新增 `pluginDocsScreen` 与渲染分支；新增 `presentation/screen/plugindocs/`（Route、ViewModel、UiState、Screen），宽屏（840dp 及以上）左侧目录、右侧正文，窄屏顶栏加目录 BottomSheet，页内维护历史栈、系统返回先回上一页再退出文档，外链在系统浏览器打开，`asset:` 图片点击可放大。
- 入口：市场详情页在描述之后新增「使用文档」卡片，列出前几个页面标题与「查看全部」，`MarketplaceViewModel` 打开详情时并行加载文档目录；`PluginManageScreen` 通过 pro 钩子 `proPluginDocsScreen(pluginId)` 与 `proPluginHasDocs(pluginId)` 显示「使用文档」按钮，非 Pro 构建或请求失败时隐藏且不阻塞详情页。
- 文案：`core/src/commonMain/libres/strings/app_zhHans.xml`、`app_en.xml` 新增 `marketplace_docs_*`，并通过 `validateAppStringCatalogs` 校验；文档正文保持作者原文，不翻译。
- 只展示已发布修订；插件下架或文档被停用后入口与请求都不可用；三端都不渲染原始 HTML，并过滤 `javascript:` 等协议。

### Non-goals

不在客户端编辑、上传或提交文档；不渲染原始 HTML；不把私有 `proMain` 改动同步到 `FolderSpanPublic`；不修改 Headless 管理协议或 Rust 宿主（只做 wasmJs 编译验证）；不在本轮完成 iOS 编译与真机验证（需 macOS 开发机）。

## Capabilities

### New Capabilities

- `plugin-docs-viewer`: 客户端只读查看插件已发布使用文档，包括两个入口、目录与正文布局、页内互链与返回历史、图片与外链处理、渲染安全和页面状态。

### Modified Capabilities

- `manage-plugins`: 已安装插件详情页在插件有公开文档时显示「使用文档」入口，非 Pro 构建与请求失败时隐藏且不阻塞详情页。

## Impact

- `proMain/`：`data/remote/api/PluginApiService.kt`、`domain/model/`、`domain/repository/MarketplaceRepository.kt`、`data/repository/PluginRepository.kt`、`presentation/navigation/ProRoute.kt` 与 `ProRoutes.kt`、新增 `presentation/screen/plugindocs/`、`build.gradle.kts`；测试在 `proMain/src/commonTest` 与 `proMain/src/jvmTest`。
- `app/shared/`：`PluginManageScreen.kt`、`ProIntegration.kt` 的 pro 钩子、非 Pro 桩与 `proSourceExcludes`；`core/` 中英文文案与 `validateAppStringCatalogs`。
- `gradle/libs.versions.toml` 新增依赖版本；`FolderSpanHeadless` 只需做 wasmJs 编译验证，契约不变；`FolderSpanPublic` 不需要同步。
- 仓库新增 `.md` 需同步 `md_descriptions_paths.md`（含本变更的规划产物）。
- 配套提案：后端 `folder-span/add-plugin-docs-wiki`（公开接口与可见性）、Admin `FolderSpanAdmin/add-plugin-docs-wiki`（审核与停用）、Studio Spec Kit 特性 `002-plugin-docs-wiki`、`folder-span-docs/add-plugin-docs-wiki`。
