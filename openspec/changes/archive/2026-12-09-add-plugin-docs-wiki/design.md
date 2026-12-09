# Design

## Context

见 [proposal.md](./proposal.md) 的 Why。与本设计相关的客户端现状：

- `proMain` 是独立 Kotlin Multiplatform 模块，`proMain/kotlin` 作为 `commonMain` 源目录，目标包含 Android、iOS（arm64 与模拟器 arm64）、JVM、JS、wasmJs；测试源集为 `proMain/src/commonTest` 与 `proMain/src/jvmTest`。
- 数据层已有 `data/remote/api/PluginApiService.kt`（`detail`、`versions`、`ratings` 等）与 `PluginApiPaths.kt` 的 `pluginPathSegment()` 路径编码；`domain/repository/MarketplaceRepository.kt` 与 `data/repository/PluginRepository.kt`（`DefaultPluginRepository`）已承载市场读取；现有测试为 `PluginApiServiceContractTest`（commonTest）、`MarketplaceRepositoryTest`、`MarketplaceDetailComposeTest`（jvmTest）。
- 导航使用 Navigation 3：`presentation/navigation/ProRoute.kt` 定义可序列化路由，`ProRoutes.kt` 提供 `marketplaceScreen()` 等入口。
- 市场详情页 `presentation/screen/marketplace/MarketplaceDetail.kt` 以 `item(key = "description")` 等条目组织，`MarketplaceViewModel` 负责加载。
- 共享 UI 的 Pro 钩子集中在 `app/shared/src/commonMain/kotlin/com/folderspan/ProIntegration.kt`（如 `proMarketplaceScreen()`），非 Pro 构建通过 `app/shared/build.gradle.kts` 的 `proSourceExcludes` 与 `src/noPro/<target>/kotlin` 桩处理。
- 版本基线为 Kotlin 2.4.21 与 Compose Multiplatform 1.13.0；仓库当前没有 `multiplatform-markdown-renderer` 依赖，既有 Markdown 渲染在 `app/shared` 的通知组件中。

## Goals / Non-Goals

**Goals**

- 只读查看已发布文档，入口判定、渲染安全与状态覆盖都在客户端闭环。
- 依赖与实现只落在私有 `proMain`，开源构建与非 Pro 构建不受影响。
- 与后端共享同一套 Markdown 规则与可见性语义。

**Non-Goals**

- 不在客户端编辑、上传或提交文档；不渲染原始 HTML；不同步到 `FolderSpanPublic`；不修改 Headless 管理协议或 Rust 宿主。

## Decisions

### 1. 先验证第三方渲染库，再决定实现路径

引入 `com.mikepenz:multiplatform-markdown-renderer-m3` 后先只编译 `proMain` 的六个目标，确认与 Kotlin 2.4.21、Compose 1.13.0 兼容，再写页面。替代方案是直接在 `proMain` 内扩展既有通知 Markdown 解析器；该方案工作量明显更大，因此作为验证失败时的退路，并在验证结论中记录。

依赖只加在 `proMain`，不加入 `core` 或 `app/shared`，从而不影响 `FolderSpanPublic` 与非 Pro 构建。

### 2. 入口判定以公开接口为准，失败一律隐藏

市场详情页与已安装插件详情页都通过公开文档目录接口判定是否存在文档：404 视为「无文档」而不是错误，请求失败或离线时隐藏入口且不阻塞详情页。`MarketplaceViewModel` 在打开详情时并行加载文档目录，避免串行等待。

替代方案是先把入口固定显示、进入后再报错。该方案会在没有文档的插件上产生无效入口，因此不采用。

### 3. 页内历史栈与系统返回

文档页内部维护访问历史，`doc:` 互链只切换页面而不推入应用级返回栈；系统返回键先消费页内历史，栈为空时才退出文档页。这样既满足「先回上一页」，也不会破坏 Navigation 3 的返回栈语义。

### 4. 图片经数据层取字节并做内存缓存

`asset:` 图片通过 repository 读取字节，校验 `image/*` 与 5 MiB 上限后在内存做 LRU 缓存，再交给渲染层；点击放大复用现有图片预览能力。不引入磁盘缓存，也不把图片地址直接交给渲染层，避免暴露后端私有对象路径。

### 5. Pro 钩子与非 Pro 桩

新增 `proPluginDocsScreen(pluginId)` 与 `proPluginHasDocs(pluginId)`，与 `proMarketplaceScreen()` 同一模式：在 `ProIntegration.kt` 提供 Pro 实现，在非 Pro 源集提供返回空值的桩，并核对 `proSourceExcludes` 是否需要新增条目。`PluginManageScreen` 只通过钩子显示按钮，不直接依赖 `proMain`。

### 6. 文案放 core 并校验

界面文案新增 `marketplace_docs_*` 到 `core` 的中英文资源并通过 `validateAppStringCatalogs`；文档正文不做翻译，直接使用后端返回的原文。

### 7. 渲染安全在客户端独立成立

渲染层不执行也不展示原始 HTML，过滤 `javascript:` 等协议，只把 `doc:` 解释为文档内跳转、`asset:` 解释为本插件图片。即使后端校验被绕过，客户端也不会执行脚本或跳转到任意地址。

## Risks / Trade-offs

- **第三方库与 Kotlin 2.4.21 / Compose 1.13.0 不兼容** → 第一步先做六目标编译验证；不兼容时改用自研解析路径并记录结论。
- **JS/wasmJs 产物体积与编译时间增加** → 依赖只加在 `proMain`；发布前核对 Web 制品与 Headless 配套锁定信息。
- **入口闪烁** → 目录并行加载期间不显示入口，加载完成后再决定，避免先显示后消失。
- **图片内存缓存占用** → 单张上限 5 MiB，LRU 限制条目数；不缓存超过上限或类型不符的响应。
- **iOS 未在本轮验证** → iOS 编译与真机验证需在 macOS 开发机完成，作为未验证项记录。

## Migration Plan

1. 无数据迁移：文档内容全部来自后端公开接口，客户端不落库。
2. 依赖新增后先编译验证，再实现数据层、页面与入口；发布前确认 `FolderSpanPublic` 与非 Pro 构建不受影响。
3. 回退时移除 `proMain` 中的文档页面、入口与依赖；后端接口可独立保留。
4. 新增入口与页面登记到工作区 `test-routes/FolderSpan/routes.json` 与 `navigation.json`，实测通过前不标为 `verified`。

## Open Questions

- `multiplatform-markdown-renderer-m3` 的具体版本与六目标编译结果，需在实施第一步确认。
- `app/shared/build.gradle.kts` 的 `proSourceExcludes` 是否需要为新增钩子文件追加条目，需在实施时核对。
