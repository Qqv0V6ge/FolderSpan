# FolderSpan CI/CD 自动打包与发布

本文说明 FolderSpan 的 GitHub Actions 预览与发布流水线、签名配置、构建产物和发布流程。工作流定义位于：

```text
.github/workflows/ci.yml
.github/workflows/shared-quality.yml
.github/workflows/build-preview.yml
.github/workflows/build-release.yml
```

各平台的本地 Release 打包命令参见[《各平台 Release 打包指南》](release-packaging.md)。

Apple 证书、描述文件、App Store / TestFlight 及官网双架构签名公证的配置见 [Apple CI/CD 打包](apple-ci-cd.md)。Apple 商店任务直接位于 `build-release.yml`，与既有 Desktop 官网包共用 `Build and Release App` 入口及共享质量检查，通过仓库变量按需开启。

## Pro 子模块访问

`proMain` 通过 Git 子模块接入私有仓库 `git@github.com:Qqv0V6ge/proMain.git`。主仓库保存固定的提交指针；GitHub Actions 的预览、发布和共享质量检查只构建 Pro，在 checkout 时拉取该提交。普通版仍可在本地构建。

在主仓库的 Actions Repository Secrets 中配置 `PROMAIN_REPOSITORY_TOKEN`。建议使用仅授予主仓库和 `proMain` 仓库 `Contents: Read` 权限的 fine-grained personal access token；主仓库默认的 `github.token` 无法读取另一个私有仓库。调用共享测试的工作流会显式传递该 Secret。缺少令牌时，Pro Job 无法拉取源码。

本地使用有权访问 `proMain` 的 SSH 账号，在主仓库根目录执行：

```bash
git submodule update --init --recursive proMain
```

修改 Pro 源码后，先在 `proMain` 内提交并推送，再在主仓库提交更新后的子模块指针。Pro 模块依赖主仓库的 `:core` 和构建配置，仍从主仓库根目录运行 Gradle。普通版可不初始化子模块，并通过 `-PincludeProMain=false` 构建。

## 流水线概览

流水线使用 Gradle Wrapper 和 JDK 17，在不同 GitHub 托管 Runner 上完成测试、打包和发布。

| 触发方式 | 共享测试 | Android | Web | Desktop | GitHub Release |
| --- | --- | --- | --- | --- | --- |
| 推送 `master` | 执行 | Debug APK | JS / Wasm 独立 Development ZIP | 全平台 Debug 预览包 | 不创建 |
| Pull Request 到 `master` | 执行 | Debug APK | JS / Wasm 独立 Development ZIP | 不执行 | 不创建 |
| 手动运行 `Build Preview` | 执行 | Debug APK | JS / Wasm 独立 Development ZIP | 全平台 Debug 预览包 | 不创建 |
| 手动运行 `Build and Release App` | 执行 | 签名 APK | JS / Wasm 独立生产 ZIP | 全平台 Release 包 | 默认创建 App 草稿，可取消 |
| 推送 `v*` 标签 | 执行 | 签名 APK | JS / Wasm 独立生产 ZIP | 全平台 Release 包 | 创建或更新 App 草稿 |

客户端通过本仓库工作流构建，独立无界面宿主由同级 `FolderSpanHeadless/` 构建。独立的 `CI` 工作流也会在推送 `master` 或向 `master` 提交 Pull Request 时执行共享质量检查。

共享测试包含：

```bash
./gradlew --no-daemon :core:jvmTest :app:shared:jvmTest :app:desktopApp:test :core:verifyNotificationRoutes
```

共享质量检查由 `shared-quality.yml` 运行。三个桌面平台均验证 Pro，并执行 `:proMain:jvmTest`。当前插件分支的 Pro 模块依赖 `:plugin`，因此 Pro Job 需要同时检出宿主固定的 Pro 与插件提交。工作流分别使用 `PROMAIN_REPOSITORY_TOKEN` 和 `PLUGIN_REPOSITORY_TOKEN` 读取这两个私有子模块。插件令牌为空时，检出步骤会跳过插件源码，当前分支的 Pro 构建将缺少该依赖。本地使用 `-PincludeProMain=false` 可构建普通版，同时排除 Pro、插件和 QuickJS。

Linux Runner 安装 Xvfb 和 WebRTC 原生运行库，在虚拟显示环境中执行真实桌面剪贴板及 WebRTC 测试。运行库列表依据 [webrtc-java 官方说明](https://jrtc.dev/guide/get-started)，保留 PulseAudio、udev、D-Bus 和 X11 输入扩展库 `libxi6` 等依赖。

无声卡的 Runner 还会启动 PulseAudio，并通过 [`module-null-sink`](https://wiki.freedesktop.org/www/Software/PulseAudio/Documentation/User/Modules/) 提供虚拟输出和监听输入；仅安装 `libpulse0` 不足以初始化 WebRTC 音频模块。测试结束后停止本次启动的音频服务。

JVM 测试限制 Gradle 为 2 个 worker，Gradle 堆为 3 GiB，Kotlin 编译器堆为 2 GiB。失败时仍上传 `test-reports-<linux|windows|macos>-pro`，包含 HTML 和 JUnit XML；通知路由目录在验证成功后单独上传。所有流水线 Gradle 命令使用 `--no-daemon`。

共享质量检查在推送或手动运行时保存 Gradle 缓存，避免发布分支每次都冷编译；Pull Request 和合并队列只读缓存。缓存仍遵循 GitHub 的分支隔离规则。

共享测试和正式打包显式设置 `folderspanBuildType=release`，使用正式网关且不启用本地开发代理。Web 的 `jsBrowserDistribution` / `wasmJsBrowserDistribution` 任务名不含 `release` / `production`，不能依赖任务名自动推断构建类型。

Web 预览与正式打包仅构建 Pro，分别运行 `js` / `wasm` 两个独立 Job。每个 Job 只构建对应目标；Wasm 对应 Gradle 的 `wasmJs` 目标。矩阵设置 `fail-fast: false`，一个组合失败不会取消其他组合；Release 草稿仍需全部 Web 组合成功后才能创建。

预览和正式构建均执行 `jsBrowserDistribution` / `wasmJsBrowserDistribution`，分别上传 `preview-web-<js|wasm>-pro` 和 `release-web-<js|wasm>-pro`。ZIP 文件名包含目标和渠道，压缩包根目录直接包含 `index.html` 及完整生产部署资源。

正式 Web 打包通过 `NODE_OPTIONS=--max-old-space-size=8192` 为生产压缩提供 8 GiB Node.js 堆，避免默认堆限制导致 `ERR_WORKER_OUT_OF_MEMORY`。各 Job 使用 `--max-workers=1`，限制单个 Runner 内的构建并发。

Web 冷构建在托管 Linux Runner 上可能超过 40 分钟，因此正式 Web Job 预留 60 分钟。生产压缩保持启用。

`Build Preview` 使用正式签名的 Release APK 和 Release 桌面打包任务。需要签名的 Android 预览和 Desktop 预览只在直接推送 `master` 或手动运行时构建，Pull Request 不执行这两个打包作业。

## FolderSpanHeadless

在 `FolderSpanPublic/` 对应仓库的 Actions 手动运行 **Package FolderSpanHeadless**，选择构建普通版、Pro 或两版，再选择 JS 或 Wasm 及目标平台。普通版由公开 Rust 宿主和普通版 Web 构建。Pro 由公开入口触发 `FolderSpanHeadlessPro/` 对应的私有工作流，私有运行检出 Rust Pro 实现与客户端固定的 `proMain`，并保存构建日志和制品。两个流程均生成本次构建的 `upstream.lock.json` 校验配套制品。打包与启动见 [Release 打包指南](release-packaging.md#folderspanheadless)。旧 `headless-v*` 标签保留既有安装包与构建历史。

在公开客户端和私有 Rust Pro 仓库分别设置 `HEADLESS_REPOSITORY` 和 `HEADLESS_REF`，将它们指向同一个公开宿主仓库和完整提交 SHA。Pro 所需的触发令牌与 `proMain` 只读令牌分别在公开入口的 `headless-pro-dispatch` Environment 和私有 Rust Pro 仓库设置，详见私有仓库的 README。

## 自动发布产物

Desktop 的每个平台和架构只生成一种格式；不再通过聚合任务同时生成多种安装器。Android 仅构建和上传 APK，按现有 ABI 拆分保留架构包及 universal 包。Web 的 JS/Wasm 仍为独立目标。Apple 商店任务统一使用 Pro，按商店要求生成 IPA 或 PKG。

推送符合 `vMAJOR.MINOR.PATCH` 格式的标签生成以下客户端产物：

| 平台 | 架构 | 产物 |
| --- | --- | --- |
| Android Pro | `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64`、通用包 | APK |
| Web JS | `pro` | 独立 JS ZIP |
| Web Wasm | `pro` | 独立 Wasm ZIP |
| Linux | x64 | TAR.GZ |
| Linux | ARM64 | TAR.GZ |
| Windows | x64 | MSI |
| Windows | ARM64 | 便携 ZIP |
| macOS | Intel x64 | DMG |
| macOS | Apple Silicon arm64 | DMG |

自动发布提供 JS 和 Wasm 独立分发，不包含自动选择后端的兼容合包。需要兼容合包时，可按[本地 Web 打包指南](release-packaging.md#js--wasm-兼容合包可选)执行 `composeCompatibilityBrowserDistribution`。

发布任务会下载各构建任务的产物，为重名文件添加平台和架构前缀，并生成：

```text
SHA256SUMS.txt
```

最终文件会作为附件上传到对应版本的 GitHub Release 草稿。Release 说明由 GitHub 根据提交记录自动生成，维护者检查产物和说明后再手动发布。流水线拒绝覆盖已发布版本，也不会移动指向其他提交的已有标签。已有草稿必须绑定同一构建提交，才允许重跑时覆盖附件；不同提交不能混用同一个版本草稿。

## Android 发布签名

### 必需 Secrets

在 GitHub 仓库中打开：

```text
Settings
  → Secrets and variables
  → Actions
  → New repository secret
```

创建以下四个 Repository Secrets：

| Secret | 内容 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | Release Keystore 的 Base64 内容 |
| `ANDROID_STORE_PASSWORD` | Keystore 密码 |
| `ANDROID_KEY_ALIAS` | 签名 Key Alias |
| `ANDROID_KEY_PASSWORD` | 签名 Key 密码 |

四项必须同时存在。流水线不会将证书、密码或解码后的 Keystore 保存为构建产物。

### Actions 不提交 Keystore 如何完成签名

Release Keystore 不需要、也不允许提交到 Git。GitHub Actions 的处理过程如下：

1. `build-release.yml` 从 GitHub Repository Secrets 读取 Keystore 的 Base64 内容和三个签名参数，各 Secret 只注入确实需要它的步骤。
2. Runner 设置仅当前用户可访问的文件权限，并使用标准输入将 Base64 内容解码到 `$RUNNER_TEMP/folderspan-release.keystore`。
3. 工作流只把临时文件路径写入 `GITHUB_ENV`，并通过 `ANDROID_STORE_FILE` 传给 Gradle。
4. `app/androidApp/build.gradle.kts` 从环境变量创建 `release` 签名配置，然后执行 `assembleRelease`，只上传 APK。
5. Android Job 无论成功或失败都会显式删除临时 Keystore；它不会上传到 Artifacts，也不会写回仓库。

工作流不会输出 Secret 内容。GitHub 官方也支持通过 Secrets 保存 Base64 编码的二进制内容，参见 [在 GitHub Actions 中使用机密](https://docs.github.com/zh/actions/security-for-github-actions/security-guides/using-secrets-in-github-actions)。

### 生成 Keystore Base64

Linux：

```bash
base64 -w 0 /absolute/path/to/release.keystore
```

macOS：

```bash
base64 < /absolute/path/to/release.keystore | tr -d '\n'
```

PowerShell：

```powershell
[Convert]::ToBase64String(
    [IO.File]::ReadAllBytes("C:\absolute\path\to\release.keystore")
)
```

将命令输出的完整单行内容保存为 `ANDROID_KEYSTORE_BASE64`。

### 本地签名与 CI 签名优先级

本地仍可在仓库根目录使用被 Git 忽略的 `keystore.properties`：

```properties
storeFile=/absolute/path/to/release.keystore
storePassword=***
keyAlias=***
keyPassword=***
```

也可以提供以下环境变量：

```text
ANDROID_STORE_FILE
ANDROID_STORE_PASSWORD
ANDROID_KEY_ALIAS
ANDROID_KEY_PASSWORD
```

环境变量优先于 `keystore.properties`，以确保 CI 显式注入的配置不会被本地残留配置覆盖。

## 版本号规则

Android 和 Desktop 从 Gradle 属性 `releaseVersion` 读取版本号，默认值为 `1.0.0`。正式发布流水线在标签构建时把标签名注入该属性，并自动去除开头的 `v`。

例如：

```text
标签：v1.4.2
应用版本：1.4.2
```

当前仅接受严格的三段数字版本：

```text
MAJOR.MINOR.PATCH
```

Preview 与 Release 的对外展示版本保持三段数字；Preview 留空时沿用该产品最近的发布版本，Release 明确指定版本。Android `versionCode`、Windows MSI/EXE 内部版本和 Apple 构建号均由完整源码修订号与渠道生成，不使用各自独立的工作流运行序号。同一修订的正式包高于预览包，下一修订的预览包高于上一修订的正式包；重跑不改变编号。规则、发布基线、平台上限与旧包限制见 [CI 安装版本说明](../../scripts/ci/README.md)。

Preview and Release use production builds and shared source-revision install numbering. Release ranks above Preview for the same source revision; a subsequent revision ranks above both. Public semantic versions remain separate from platform install versions, and reruns do not consume a new install version.

## 运行方式

### 构建 master 预览版

推送 `master` 会触发 `Build Preview`，生成 Android、Web 和 Desktop 预览产物：

```bash
git push origin master
```

构建完成后，可在 GitHub Actions 对应运行记录的 `Artifacts` 区域下载名称以 `preview-` 开头的产物。预览产物保留 14 天。

Pull Request 到 `master` 执行共享测试和 Web production 构建，不执行需要正式签名的 Android 预览或 Desktop 矩阵。

### 手动运行预览打包

在 GitHub 仓库中打开：

```text
Actions
  → Build Preview
  → Run workflow
```

手动运行 `Build Preview` 会生成 Android、Web 和 Desktop 预览产物，无需配置 Android Release 签名 Secrets。

### 手动运行全平台 Release 打包

在 GitHub 仓库中打开：

```text
Actions
  → Build and Release
  → Run workflow
```

手动运行会构建 Android Release、Web 和全部 Desktop Release 产物，包括 Linux x86_64/ARM64、Windows x64/ARM64、macOS Intel/Apple Silicon，默认在全部构建通过后创建 GitHub Release 草稿。运行时填写 `version`（默认 `1.0.0`）；取消 `create_draft` 可只保存 Actions 产物。四个 Android 签名 Secrets 仍然是必需的。草稿明确绑定本次构建的提交。

### 准备并发布正式版本

推荐先手动运行 `Build and Release App`，填写 `version=1.0.0` 并保持 `create_draft=true`。所有平台的 Pro 构建均通过后，在 Releases 中检查 `FolderSpan 1.0.0` 草稿及 `SHA256SUMS.txt`，再点击发布。

也可以创建并推送三段数字版本标签；这种方式同样只生成草稿：

```bash
git tag v1.0.0
git push origin v1.0.0
```

不要把移动过的同名标签用于覆盖已有正式发布。需要修正发布内容时，应创建新的补丁版本标签。

## 平台限制与签名状态

- Desktop 原生安装包必须在目标操作系统上生成，因此流水线使用 Linux、Windows、macOS Intel 和 macOS arm64 Runner 分别打包。
- 跨平台 Gradle 打包步骤统一使用 Bash，并将 JVM 属性参数完整引用，避免 Windows 默认 PowerShell 拆分包含点号的参数。
- 日常预览和发布只生成每个平台/架构选定的一种格式，Linux 不再额外安装 Flatpak SDK 或生成 Flatpak bundle。仓库仍保留本地及历史分发渠道验证所用的打包配置。
- Windows ARM64 使用公开预览的 `windows-11-arm` Runner 和 Microsoft OpenJDK 17，当前生成包含 ARM64 Runtime 的便携 ZIP，不生成依赖 WiX 的 MSI/EXE。
- 项目当前的 WebRTC 依赖配置未提供 Windows ARM64 原生库，因此该便携包暂不支持本机 WebRTC；其他功能仍需在 Windows ARM64 设备上冒烟验证。
- 当前 Windows x64 安装包未配置 Authenticode 签名。
- Desktop macOS DMG 包含按系统首选语言显示中英文的 SwiftUI 安装器，Intel/Apple Silicon Runner 分别构建本机架构；原有 DMG 任务和产物路径继续使用。共享质量工作流在 macOS 上运行安装器 XCTest。Mac App Store 单独使用商店所要求的 PKG。
- macOS 正式包配置凭据并开启 `APPLE_DIRECT_SIGNING_ENABLED=true` 后，既有 Desktop 矩阵使用 Developer ID 签名并完成公证、票据装订；未开启时仍使用原有临时签名。
- 开启 `APPLE_STORE_ENABLED=true` 后，`Build and Release App` 的 `ios`、`macos-store` 任务生成签名 iOS IPA、dSYM 和 Mac App Store PKG；商店包仅保存在 Actions，不放入 GitHub Release，不自动上传 App Store Connect 或提交审核。
- Web 产物是可部署的静态站点 ZIP，当前流水线不会自动部署到 GitHub Pages 或其他服务器。

## 权限与安全

流水线默认只授予 `contents: read` 权限。仅创建 GitHub Release 的任务临时使用 `contents: write`。

签名相关注意事项：

- 不要提交 Release Keystore、证书密码或 `keystore.properties`。
- `.gitignore` 会忽略 `*.jks`、`*.keystore`、`*.p12` 和 `*.pfx`；`app/androidApp/signing/debug.keystore` 是仅供预览构建使用的非生产调试证书例外。
- 不要在工作流日志中输出 Secret 内容。
- Release Keystore 仅在 Android 发布任务的临时目录中解码。
- `build-preview.yml` 不引用任何发布 Secrets；Pull Request 不执行发布签名和 Desktop 打包。

## 常见问题

### Missing Android signing secrets

错误示例：

```text
Missing Android signing secrets
```

检查四个 Android Repository Secrets 是否全部存在，名称是否完全一致。

如果 `signReleaseBundle` 报告 `Get Key failed: Given final block not properly padded`，说明已进入私钥解密阶段但签名配置不匹配。优先核对 `ANDROID_KEY_PASSWORD` 是否为该私钥的密码，并确认 Keystore、别名和 Store Password 属于同一份证书；不要把密码写入源码或日志。更新 Secrets 后，在同一构建中重跑失败任务，可复用已成功的其他平台产物。

### releaseVersion 格式错误

错误示例：

```text
releaseVersion must use MAJOR.MINOR.PATCH format
```

标签必须使用类似 `v1.2.3` 的格式，不支持 `v1.2` 或包含预发布后缀的版本。

### AAB 与多 ABI APK 冲突

AGP 不允许在启用多 APK 拆分时直接构建 AAB。日常 CI 现在仅生成 APK，不再执行 AAB 构建或为两种格式重复清理、编译。

手动构建 AAB 时应执行：

```bash
./gradlew :app:androidApp:bundleRelease \
  -PandroidEnableAbiSplits=false
```

### Linux 共享测试失败

- `HeadlessException`：确认 JVM 测试通过 `xvfb-run` 执行，未丢失 `DISPLAY`。
- `UnsatisfiedLinkError` / `NativeLibraries` 初始化失败：从 `test-reports-*` 的 JUnit XML 查看缺失的具体动态库，检查 `Install desktop test runtime` 是否成功。
- 局域网服务测试失败：查看同一报告中的断言详情、监听地址和异常；不要禁用测试来使流水线通过。

### Desktop 打包失败

- Linux DEB/RPM 需要 `fakeroot` 和 `rpm` 等系统工具。
- Linux Flatpak 需要 `flatpak`、`flatpak-builder`、`desktop-file-validate`、`appstreamcli` 以及 Freedesktop Platform/SDK 25.08。
- Flatpak 元数据校验失败时，先本地执行 `desktop-file-validate packaging/flatpak/com.folderspan.FolderSpan.desktop` 和 `appstreamcli validate --no-net packaging/flatpak/com.folderspan.FolderSpan.metainfo.xml`。
- Desktop 打包必须使用包含 `jmods/` 的完整 JDK。
- Windows MSI/EXE 需要 WiX Toolset。
- Windows ARM64 预览包使用 `createDistributable`，正式包使用 `createReleaseDistributable`，随后执行 `Compress-Archive`；两者都不依赖 WiX。`packageAppImage` 只在配置了对应格式时注册，不应作为 Windows 可运行目录任务。

### Android 正式包编译失败

- 普通版出现 Pro 类未解析或重复声明时，确认 `app/shared/build.gradle.kts` 同时在 source set 和 `KotlinJvmCompile` 任务层应用 Pro 源码排除规则。AGP 9.1 的 KMP 插件会从源码目录重新添加文件，单独配置 `kotlin.exclude` 不足以约束 Android 编译输入。
- R8 报告 JNA 引用 `java.awt.Component`、`GraphicsEnvironment`、`HeadlessException` 或 `Window` 时，使用 `app/androidApp/proguard-rules.pro` 中的具体类型规则。这些是 Android 不使用的桌面辅助入口；规则依据 [JNA Android 官方说明](https://github.com/java-native-access/jna/blob/master/www/FrequentlyAskedQuestions.md#jna-on-android)，不要关闭 R8 或忽略所有缺失类。
- macOS DMG/PKG 必须在 macOS 上构建。

### Release 没有创建

确认以下条件：

- 触发来源是推送到远端的 `v*` 标签，或手动运行且启用了 `create_draft`。
- Android、Web 和六个 Desktop 矩阵任务全部成功。
- 仓库允许 GitHub Actions 使用 `contents: write` 创建 Release。
