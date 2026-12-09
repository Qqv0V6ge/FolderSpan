# Tasks

Gradle 命令在仓库根目录执行并加 `--no-daemon`；任务结束后确认本次启动的 `gradlew` 及其子进程已退出。`proMain` 相关测试在 `proMain/src/commonTest` 与 `proMain/src/jvmTest`。

## 1. 依赖与兼容基线

- [x] 1.1 在 `gradle/libs.versions.toml` 与 `proMain/build.gradle.kts` 引入 `com.mikepenz:multiplatform-markdown-renderer-m3`（只加在 `proMain`），先只编译 `proMain` 的六个目标验证与 Kotlin 2.4.21、Compose 1.13.0 的兼容性；验证：`./gradlew --no-daemon :proMain:compileKotlinJvm :proMain:compileKotlinJs :proMain:compileKotlinWasmJs` 与 Android、iOS 编译任务通过，或记录不兼容结论并改走自研解析路径。
- [x] 1.2 确认依赖不进入开源与非 Pro 构建：核对 `app/shared/build.gradle.kts` 的 `proSourceExcludes` 与 `src/noPro/<target>/kotlin` 桩是否需要新增条目；验证：`./gradlew --no-daemon :app:shared:compileKotlinJvm` 在不含 Pro 的配置下通过，且 `FolderSpanPublic` 不需要改动。

## 2. 数据层与领域模型

- [x] 2.1 在 `proMain/kotlin/com/folderspan/pro/data/remote/api/PluginApiService.kt` 新增 `docs(pluginId)`、`docPage(pluginId, slug)`、`docAsset(pluginId, assetId)`，路径段统一经 `pluginPathSegment()` 编码，图片读取校验 `image/*` 与 5 MiB 上限；扩展 `proMain/src/commonTest` 的 `PluginApiServiceContractTest` 用 Ktor MockEngine 覆盖路径编码、404 与超限；验证：`./gradlew --no-daemon :proMain:jvmTest --tests '*PluginApiServiceContractTest'` 通过。
- [x] 2.2 新增 `domain/model/PluginDocs.kt`（`PluginDocIndex`、`PluginDocPage`），在 `domain/repository/MarketplaceRepository.kt` 与 `data/repository/PluginRepository.kt` 增加对应方法，404 映射为「无文档」，图片字节做内存 LRU 缓存；扩展 `proMain/src/jvmTest` 的 `MarketplaceRepositoryTest`；验证：`./gradlew --no-daemon :proMain:jvmTest --tests '*MarketplaceRepositoryTest'` 通过。

## 3. 文档页、导航与渲染

- [x] 3.1 在 `presentation/navigation/ProRoute.kt` 新增 `ProPluginDocsRoute(pluginId, slug)`，在 `ProRoutes.kt` 新增 `pluginDocsScreen(pluginId)` 与渲染分支；验证：`./gradlew --no-daemon :proMain:compileKotlinJvm` 通过，且既有导航入口行为不变。
- [x] 3.2 新增 `presentation/screen/plugindocs/`（`PluginDocsRoute.kt`、`PluginDocsViewModel.kt`、`PluginDocsUiState.kt`、`PluginDocsScreen.kt`）：宽屏 840dp 及以上左目录右正文、窄屏顶栏加目录 BottomSheet、页内历史栈与系统返回、外链走系统浏览器、`asset:` 图片点击放大、加载中/无文档/失败可重试/离线状态；新增 `PluginDocsViewModelTest`（页面切换、历史返回、失败重试）与 `PluginDocsScreenComposeTest`（继承 `ChineseLocalizationTest`，覆盖中英文、360x800 至 1600x900 以及 320x900 fontScale 2，断言 testTag）；验证：`./gradlew --no-daemon :proMain:jvmTest` 通过。
- [x] 3.3 实现渲染安全：不渲染原始 HTML、过滤 `javascript:` 等协议、只把 `doc:` 解释为文档内跳转、`asset:` 只接受本插件已发布修订引用的图片；新增 `proMain/src/commonTest` 的 `PluginDocLinkTest` 覆盖 `doc:`/`asset:` 解析并读取共享契约夹具副本核对 SHA-256；验证：`./gradlew --no-daemon :proMain:jvmTest --tests '*PluginDocLinkTest'` 通过。

## 4. 入口、文案与登记

- [x] 4.1 在 `presentation/screen/marketplace/MarketplaceDetail.kt` 的 `"description"` 之后新增「使用文档」卡片（列出前几个页面标题与「查看全部」，无文档时不显示），并让 `MarketplaceViewModel` 打开详情时并行加载文档目录；扩展 `MarketplaceDetailComposeTest` 断言有文档与无文档两种情况；验证：`./gradlew --no-daemon :proMain:jvmTest --tests '*MarketplaceDetailComposeTest'` 通过。
- [x] 4.2 在 `app/shared/.../PluginManageScreen.kt` 通过 pro 钩子 `proPluginDocsScreen(pluginId)` 与 `proPluginHasDocs(pluginId)` 显示「使用文档」按钮，并在 `ProIntegration.kt` 与非 Pro 桩中提供实现；验证：`./gradlew --no-daemon :app:shared:jvmTest` 通过，非 Pro 构建不显示按钮，请求失败或离线时按钮隐藏且不阻塞详情页。
- [x] 4.3 在 `core/src/commonMain/libres/strings/app_zhHans.xml` 与 `app_en.xml` 新增 `marketplace_docs_*` 文案（文档正文不翻译）；验证：`./gradlew --no-daemon :core:validateAppStringCatalogs` 通过且中英文键一致。
- [x] 4.4 在工作区 `test-routes/FolderSpan/routes.json` 登记 `marketplace.plugin-docs`（in-app，两个入口），在 `navigation.json` 登记市场详情 → 使用文档与已安装插件详情 → 使用文档两条跳转，并运行 `python3 test-routes/generate-page-maps.py` 与 `--check`；验证：`--check` 通过，实测前不标为 `verified`。
- [x] 4.5 按仓库约定在 `md_descriptions_paths.md` 登记本变更新增的 `openspec/changes/add-plugin-docs-wiki/` 规划文档；验证：文件条目与实际路径一一对应。

## 5. 联合验收

- [x] 5.1 用 `./gradlew --no-daemon :app:desktopApp:run` 启动 Pro 构建，分别从市场详情 → 使用文档、已安装插件详情 → 使用文档进入，检查页内互链、返回、图片加载与宽窄屏布局；Admin 停用文档后确认两个入口都消失；验证：记录设备、目录、提交、实际命令、截图与未验证项。
- [x] 5.2 运行 `./gradlew --no-daemon :proMain:jvmTest :core:jvmTest :app:shared:jvmTest` 与 `./gradlew --no-daemon :proMain:compileKotlinWasmJs :proMain:compileKotlinJs :app:androidApp:assembleDebug`；验证：任务通过，并核对 `FolderSpanHeadless` 的 Web 制品配套锁定信息未因本变更改变（契约不变），iOS 编译与真机验证作为未验证项记录（需 macOS 开发机）。

### 2026-12-09 本机验收

- Fedora x86_64，`FolderSpan`，客户端 `b6ca73862`、`proMain` `2890c65`，运行含 Wiki 实现的工作树。使用 Temurin 24 在 Xvfb 启动 `./gradlew --no-daemon --max-workers=2 --console=plain --offline --no-configuration-cache -I $WIKI_EVIDENCE/isolate.gradle -PincludeProMain=true -Pkotlin.compiler.execution.strategy=in-process :app:desktopApp:run`。客户端沿登记入口导航，使用独立配置、测试插件包和读取 Admin 隔离数据库的 HTTPS 测试网关。
- 商城详情、已安装插件详情均打开文档。验证了宽屏并排目录、窄屏目录弹层、正文互链、顶栏返回历史、图片加载与放大。Admin 停用后重开详情时两个入口都隐藏，目录、正文和图片均返回 404。恢复后入口重现，三个接口均返回 200。
- 本机截图与命令输出保存在 `$WIKI_EVIDENCE`。桌面截图见 `shots/05-market-wiki-wide.png`、`06-image-zoom.png`、`07-internal-link.png`、`08-back-home.png`、`10-narrow-contents.png`、`16-installed-wiki.png`、`17-installed-suspended.png` 至 `21-installed-resumed.png`。本轮图片使用本地测试对象，未连接真实 OSS。iOS 编译与真机验证未执行。
- `./gradlew --no-daemon --max-workers=2 --console=plain :proMain:compileKotlinWasmJs :proMain:compileKotlinJs :app:androidApp:assembleDebug` 通过，见 `client-platforms.log`。检查 `FolderSpanHeadless` `f5ea5b5` 工作树干净，`Cargo.lock` 摘要与 HEAD 一致，仓库没有受版本控制的 `upstream.lock.json`。本次验收使用既有公开文档 API，未生成新的 Headless 配套包。
- `./gradlew --no-daemon --max-workers=2 --console=plain --offline -Pkotlin.compiler.execution.strategy=in-process :proMain:jvmTest :core:jvmTest :app:shared:jvmTest` 通过，见 `client-jvm-final.log`。三模块共 4,120 项通过、52 项跳过、0 项失败。首轮失败的 `PluginGraphicsShowcaseTest` 改用 Swing 调度器，使测试内 QuickJS 图形宿主和 Compose 在同一线程运行。定向复验也通过，见 `client-graphics-swing-final.log`。
