<!-- OPENSPEC:START -->
# OpenSpec Instructions

These instructions are for AI assistants working in this project.

Always open `@/openspec/AGENTS.md` when the request:
- Mentions planning or proposals (words like proposal, spec, change, plan)
- Introduces new capabilities, breaking changes, architecture shifts, or big performance/security work
- Sounds ambiguous and you need the authoritative spec before coding

Use `@/openspec/AGENTS.md` to learn:
- How to create and apply change proposals
- Spec format and conventions
- Project structure and guidelines

Keep this managed block so 'openspec update' can refresh the instructions.

<!-- OPENSPEC:END -->

# 仓库指南

## 项目结构与模块组织
- `composeApp/`：Compose Multiplatform UI。共享 UI 位于 `composeApp/src/commonMain/kotlin`；平台特定代码放在 `composeApp/src/<target>Main/kotlin`。
- `shared/`：共享领域/数据逻辑。核心代码在 `shared/src/commonMain/kotlin`，SQLDelight schema 在 `shared/src/commonMain/sqldelight`，资源在 `shared/src/commonMain/composeResources`。
- `server/`：Ktor 服务器模块，代码在 `server/src/main/kotlin`，配置在 `server/src/main/resources`。
- `iosApp/iosApp`：iOS 入口工程（用 Xcode 管理）。
- 构建产物位于 `build/` 和 `kotlin-js-store/`（自动生成）。

## 构建、测试与开发命令
使用 Gradle Wrapper（macOS/Linux 为 `./gradlew`，Windows 为 `gradlew.bat`）。
```bash
./gradlew :composeApp:assembleDebug                # Android debug APK
./gradlew :composeApp:run                          # Desktop (JVM) app
./gradlew :server:run                              # Ktor server
./gradlew :composeApp:wasmJsBrowserDevelopmentRun  # Web (Wasm)
./gradlew :composeApp:jsBrowserDevelopmentRun      # Web (JS)
./gradlew :server:test                             # Server tests
./gradlew :shared:jvmTest                           # Shared JVM tests
./gradlew :composeApp:jvmTest                       # Compose JVM tests
```
iOS 通过 Xcode 打开 `iosApp/` 并运行。

## 编码风格与命名规范
- 遵循 Kotlin 标准风格：4 空格缩进，整洁的 import 顺序，表达式保持简洁。
- 包名使用 `app.filemanager.*` 命名空间；代码放在正确的 source set（`commonMain`、`androidMain`、`iosMain` 等）。
- 类与 `@Composable` 函数用 `PascalCase`，函数/变量用 `camelCase`，常量用 `UPPER_SNAKE`。
- 避免“冗余限定符名称”（如 `app.filemanager.xxx` 或不必要的全限定名）；优先使用合适的 import。

## 测试指南
- 公共测试位于 `composeApp/src/commonTest` 与 `shared/src/commonTest`，使用 `kotlin.test`。
- 服务器测试在 `server/src/test/kotlin`，使用 Ktor 的 `testApplication` + JUnit/kotlin.test。
- 测试命名以 `*Test` 结尾；跨平台逻辑优先放在 `commonTest`。

## 提交与 Pull Request 规范
- 提交信息采用 Conventional Commits，例如 `feat(ui): add multi-platform font support`、`fix(build): align composeApp with shared`。
- PR 需包含清晰摘要、影响的平台、已运行的测试命令；UI/UX 变更请附截图或短视频。

## 配置提示
- `local.properties` 仅用于本地 Android SDK 路径，不应提交。
- 避免提交敏感信息，优先使用环境变量或 Gradle 属性。

## 文档同步
- 当仓库内新增或修改 `.md` 文件时，需同步更新 `md_descriptions_paths.md`（按该文件既有格式维护描述与路径）。
