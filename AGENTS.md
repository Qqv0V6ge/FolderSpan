
# 仓库指南

## 项目结构与模块组织
- `app/shared/`：Compose Multiplatform 共享 UI。共享 UI 位于 `app/shared/src/commonMain/kotlin`；与共享 UI 的 `expect` 配套的平台 `actual` 放在 `app/shared/src/<target>Main/kotlin`。
- `app/androidApp/`：Android 应用入口模块，包含 `MainActivity`、Manifest、Android 资源、签名与打包配置。
- `app/desktopApp/`：Desktop (JVM) 应用入口模块，包含桌面 `main()`、托盘集成与原生分发配置。
- `app/webApp/`：Web (JS/Wasm) 应用入口模块，包含浏览器 `main()` 与 Web 资源。
- 独立无界面宿主在同级 `FolderSpanHeadless/`。新增或修改 Headless 能力、Web 管理协议或宿主调用时，同步更新 Rust 实现、配套 Web 锁定信息和受影响的契约测试。
- `app/iosApp/iosApp`：iOS 入口工程（用 Xcode 管理）。
- `core/`：共享领域/数据逻辑。核心代码在 `core/src/commonMain/kotlin`，SQLDelight schema 在 `core/src/commonMain/sqldelight`，资源在 `core/src/commonMain/composeResources`。
- `proMain/`：独立的 Pro Kotlin Multiplatform 模块。共享源码位于 `proMain/kotlin`，并依赖 `:core`。
- 构建产物位于 `build/`、各模块 `build/` 和 `kotlin-js-store/`（自动生成）。

## 构建、测试与开发命令
使用 Gradle Wrapper（macOS/Linux 为 `./gradlew`，Windows 为 `gradlew.bat`）。Agent 执行 Gradle 命令时必须添加 `--no-daemon`，避免任务结束后保留 Gradle 守护进程。
```bash
./gradlew --no-daemon :app:androidApp:assembleDebug                # Android debug APK
./gradlew --no-daemon :app:desktopApp:run                          # Desktop (JVM) app
./gradlew --no-daemon :app:webApp:wasmJsBrowserDevelopmentRun      # Web (Wasm)
./gradlew --no-daemon :app:webApp:jsBrowserDevelopmentRun          # Web (JS)
./gradlew --no-daemon :core:jvmTest                                # Core JVM tests
./gradlew --no-daemon :app:shared:jvmTest                          # Shared UI JVM tests
```
- 每次 Gradle 任务完成、失败或被中断后，必须等待并确认本次启动的 `gradlew` 及其子进程已经退出；对于 `run`、浏览器开发服务器等常驻任务，结束验证后先发送 `SIGINT`，必要时再发送 `SIGTERM`，不得遗留应用、开发服务器或 Gradle 进程。
- 仅清理本次命令对应的进程树；禁止使用无范围限制的 `pkill`、`killall` 等命令，以免终止用户或其他 Agent 正在执行的构建。
iOS 通过 Xcode 打开 `app/iosApp/` 并运行。

## 编码风格与命名规范
- 遵循 Kotlin 标准风格：4 空格缩进，整洁的 import 顺序，表达式保持简洁。
- 包名使用 `com.folderspan.*` 命名空间；代码放在正确的 source set（`commonMain`、`androidMain`、`iosMain` 等）。
- 类与 `@Composable` 函数用 `PascalCase`，函数/变量用 `camelCase`，常量用 `UPPER_SNAKE`。
- 避免“冗余限定符名称”（如 `com.folderspan.xxx` 或不必要的全限定名）；优先使用合适的 import。

## 测试指南
- 公共测试位于 `app/shared/src/commonTest` 与 `core/src/commonTest`，使用 `kotlin.test`。
- 测试命名以 `*Test` 结尾；跨平台逻辑优先放在 `commonTest`。

## 提交与 Pull Request 规范
- 提交信息采用 Conventional Commits，例如 `feat(ui): add multi-platform font support`、`fix(build): align app modules with shared core`。
- PR 需包含清晰摘要、影响的平台、已运行的测试命令；UI/UX 变更请附截图或短视频。

## 配置提示
- `local.properties` 仅用于本地 Android SDK 路径，不应提交。
- 避免提交敏感信息，优先使用环境变量或 Gradle 属性。

## 文档同步
- 当仓库内新增或修改 `.md` 文件时，需同步更新 `md_descriptions_paths.md`（按该文件既有格式维护描述与路径）；同步范围排除根目录其他通用文档和 `server/`，`openspec/` 仅登记主规范、活跃变更与已归档变更。

## 用户协议与隐私政策

- 插件实现由私有客户端的可选模块提供，开源客户端不包含该模块。发布启用插件的版本前，按实际支持范围同步评估和更新中英文软件功能协议。插件在线服务条款按实际部署在账号协议中维护，草案保持未生效状态。

- 引导页与“关于软件”共用软件功能协议，正文在 `core/src/commonMain/libres/strings/app_zhHans.xml`、`app_en.xml`，段落及顺序在 `app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/onboarding/WelcomeAgreementModels.kt` 的 `welcomeAgreementDocument` 中维护。不要只修改某一处展示页面。
- 软件协议网页版在同级 `folder-span-docs/src/pages/legal/software-user-agreement.md`、`software-privacy-policy.md`，英文在 `folder-span-docs/i18n/en/docusaurus-plugin-content-pages/legal/` 的同名文件。客户端中英文正文、网页版正文和段落顺序须保持一致，并按开源范围同步到同级 `FolderSpanPublic/` 的对应资源、模型及必要测试。
- 登录、注册页的账号与在线服务协议通过 `proMain/kotlin/com/folderspan/pro/presentation/component/FeatureFormUi.kt` 中的地址打开，沿用 `https://folderspan.com/legal/user-agreement`、`https://folderspan.com/legal/privacy-policy`；正文在 docs 仓库的 `src/pages/legal/user-agreement.md`、`privacy-policy.md`。两套协议分别维护，不能以软件协议同意状态代替账号服务的确认。
- 涉及文件访问、传输、同步备份、内容加密、插件、MCP 或在线服务的数据处理变化时，同步评估并更新相应协议；区分本机处理、指定设备或第三方服务与运营者在线服务，按实际实现描述权限、数据传输、清理和恢复能力。
- 变更协议段落时同步维护 `WelcomeAgreementScreenTest`，运行相关 JVM 测试；核对中英文资源、docs 正文及站内协议链接。仅修改本指南时检查文档差异即可，无需重新构建。

## 设计模式 & 公共模块记录

- 2026-11-23 - 公共模块 - `IosDatabaseStorage` - 统一 iOS 数据库目录、旧库迁移、文件保护和数据清理路径。
- 2026-11-24 - 适配器 / 公共模块 - iOS SMB 心跳兼容封装 - `smb2_wrapper.h` 使用异步 ECHO 和事件轮询绕过 libsmb2 6.2 同步心跳误判，保留命令超时、断线检测和延迟回调清理；供 SMB 会话缓存统一使用。
- 2026-11-25 - 平台适配器 - 同步任务存储目录 - 在 iOS 应用支持目录保存任务和运行记录，兼容旧目录并统一管理清理路径。
- 2026-11-25 - 公共模块 - `iosApplicationSupportRoot` - 统一 iOS 数据库、同步任务、TLS 身份文件的应用支持目录。
