# FolderSpan 各平台 Release 打包指南

本文记录 FolderSpan 各平台的 Release 打包方式、必要准备和产物位置。除 iOS 命令特别说明外，命令均在仓库根目录执行。

GitHub Actions 的预览和发布仅构建 Pro；每个平台/架构只保留一种分发格式：Android APK、Linux TAR.GZ、Windows x64 MSI、Windows ARM64 ZIP、macOS DMG，Apple 商店按要求使用 IPA/PKG。下文仍列出本地可手动执行的其他格式任务。

## 平台与产物速查

| 平台 | Release 命令 | 产物位置 |
| --- | --- | --- |
| Android APK | `./gradlew :app:androidApp:assembleRelease` | `app/androidApp/build/outputs/apk/release/*.apk` |
| Android AAB | `./gradlew :app:androidApp:bundleRelease -PandroidEnableAbiSplits=false` | `app/androidApp/build/outputs/bundle/release/*.aab` |
| Linux DEB/RPM/TAR.GZ（x86_64、ARM64） | 见“Desktop”章节 | `app/desktopApp/build/compose/binaries/main-release/` |
| Linux Flatpak（x86_64、ARM64） | 见“Desktop”章节 | `app/desktopApp/build/compose/binaries/main-release/flatpak/*.flatpak` |
| Windows x64 | `./gradlew :app:desktopApp:packageReleaseDistributionForCurrentOS` | `app/desktopApp/build/compose/binaries/main-release/{msi,exe}/` |
| Windows ARM64 | 见“Desktop”章节 | `app/desktopApp/build/compose/binaries/main-release/zip/*.zip` |
| macOS | `./gradlew :app:desktopApp:packageReleaseDistributionForCurrentOS` | `app/desktopApp/build/compose/binaries/main-release/{dmg,pkg}/` |
| iOS Archive | 见“iOS”章节 | `app/iosApp/build/release/FolderSpan.xcarchive` |
| iOS IPA | 见“iOS”章节 | `app/iosApp/build/release/export/*.ipa` |
| Web JS | `./gradlew :app:webApp:jsBrowserDistribution -PfolderspanBuildType=release` | `app/webApp/build/dist/js/productionExecutable/` |
| Web Wasm | `./gradlew :app:webApp:wasmJsBrowserDistribution -PfolderspanBuildType=release` | `app/webApp/build/dist/wasmJs/productionExecutable/` |
| FolderSpanHeadless | 见 [FolderSpanHeadless](#folderspanheadless) | 同级 Rust 仓库下的 `dist/` |

`server/` 当前只是模块骨架，没有可发布的服务端产物，因此不在本文的打包范围内。

## Pro 与插件版本

构建只区分 `pro` 和 `no-pro`。插件与 Pro 共用 `includeProMain` 开关，本地存在 `proMain/build.gradle.kts` 时默认包含 Pro，并在 `plugin/` 子模块已初始化时包含插件；缺少 Pro 源码时自动构建普通版；任意平台的 Gradle 打包命令追加 `-PincludeProMain=false`，即可同时移除 Pro、插件模块、QuickJS 引擎、插件管理与页面入口、文件菜单动作及 Web 插件资源。例如：

```bash
./gradlew --no-daemon :app:androidApp:assembleRelease -PincludeProMain=false
./gradlew --no-daemon :app:webApp:jsBrowserDistribution -PincludeProMain=false
```

恢复 Pro 时先运行 `git submodule update --init proMain`，再省略该参数或传入 `-PincludeProMain=true`；缺少 Pro 源码时仍构建普通版。插件源码保存在私有仓库 `git@github.com:Qqv0V6ge/plugin.git`；需要插件时先运行 `git submodule update --init plugin`。构建当前私有 Pro 版时需同时初始化两个子模块。无需 Pro 或插件时显式使用 `-PincludeProMain=false`。也可设置环境变量 `ORG_GRADLE_PROJECT_includeProMain=false`，供 CI 或 Xcode 调用的 Gradle 使用。插件和 Pro 不单独切换。当前 Pro 模块直接依赖插件模块，私有 Pro CI 必须能读取固定的 `proMain` 和 `plugin` 子模块，分别使用 `PROMAIN_REPOSITORY_TOKEN` 与 `PLUGIN_REPOSITORY_TOKEN`。公开客户端不会检出该私有插件仓库。切换到 `no-pro` 不会删除已安装的插件数据。Web 构建会清理此前启用插件的构建留下的插件资源，即使当前没有插件目录也能清理，无需先执行 `clean`。

Web 关闭插件后 npm 依赖减少，因此仅警告 Yarn 锁文件差异，并保留仓库中的完整版本锁文件；启用插件时仍严格校验。配置使用 [Kotlin 的锁文件差异设置](https://kotlinlang.org/docs/js-project-setup.html#reporting-that-yarn-lock-has-been-updated)。

公开宿主仓库时，发布分支的全部历史提交都应移除 `plugin/` 源码，只保留指向私有仓库的子模块引用。后续开发基于清理后的历史；合并仍含插件源码的旧分支会重新引入私有历史。插件源码及其 Git 仓库保持私有。

## 安装包体积

- 发布使用上表中的 Release / production 任务，避免分发 Debug / development 产物。
- Android 已启用 R8 代码裁剪和资源压缩；直接分发 APK 时优先选择设备对应的 ABI 包，universal APK 包含所有架构，体积更大。Release 的运行时依赖排除 Compose 预览工具，保留 Debug 与共享模块的 IDE 预览能力。
- Desktop 使用 jlink 压缩随包分发的 Java Runtime，保留现有 JDK 模块。
- Web production 构建不生成 webpack source map；development 构建保留调试映射。
- 所有平台均不再打包完整的 Noto Sans SC 字体。原生平台沿用系统字体；Web 使用 [Compose Multiplatform 1.12.0 的自动字体回退](https://blog.jetbrains.com/kotlin/2026/08/compose-multiplatform-1-12-0/)，按需下载 Noto 字体子集。首次显示未缓存字符时需要联网，下载完成前可能短暂出现缺字占位。

## 发布前准备

### 版本号

Android 和 Desktop 本地可通过 Gradle 属性 `releaseVersion` 统一设置展示版本；未提供时默认使用 `1.0.0`。CI 的 Preview 目标版本留空时沿用该产品最近发布标签的版本；Release 必须明确指定 `MAJOR.MINOR.PATCH`，标签触发时使用标签中的版本。Preview 与 Release 不再把各自的工作流运行次数作为安装版本。

CI 使用完整源码历史修订号统一生成 Android `versionCode`、Windows `windowsPackageVersion` 和 Apple 构建号；同一修订的正式包高于预览包，下一修订的预览包又高于上一修订的正式包。应用标识、签名与数据目录保持不变，用户切换到对应正式包不需要卸载或清理数据。已经生成的旧产物不能修改版本号；旧 Debug 签名包也不能仅靠提高版本号变成正式签名的可覆盖更新。规则、范围与平台上限见 [CI 安装版本说明](../../scripts/ci/README.md)。

Preview and Release share source-based install numbering instead of independent workflow counters. Public versions remain separate from installer build numbers; a release of the same source revision ranks above its preview. This preserves app identity and data paths without adding an uninstall or data migration step. Existing debug-signed artifacts remain subject to signing compatibility checks.

Apple CI 同步设置 iOS 与 Mac 商店版本；本地 iOS 默认版本仍单独维护：

- Android：`releaseVersion` 设置 `versionName`，`androidVersionCode` 设置 `versionCode`。
- Desktop：`releaseVersion` 设置 `desktopPackageVersion`。
- Windows CI：`windowsPackageVersion` 单独设置 MSI/EXE 的内部安装版本，不改变界面展示版本；本地构建若需覆盖 CI 包，必须同时使用解析器生成的对应安装版本，不能只修改 `releaseVersion`。
- iOS：`app/iosApp/Configuration/Config.xcconfig` 中的 `CURRENT_PROJECT_VERSION` 和 `MARKETING_VERSION`。

本地指定统一版本的示例：

```bash
./gradlew <task> -PreleaseVersion=1.2.3
```

### 基础检查

建议在打包前执行：

```bash
./gradlew :core:jvmTest :app:shared:jvmTest
```

Desktop 原生安装包必须在目标操作系统上生成，不能在 Linux 上直接生成 Windows 或 macOS 安装包。iOS 必须在安装了 Xcode 的 macOS 上打包。

## Android

### 签名配置

Release 签名可以通过根目录的 `keystore.properties` 提供：

```properties
storeFile=/absolute/path/to/release.keystore
storePassword=***
keyAlias=***
keyPassword=***
```

也可以使用以下环境变量：

```text
ANDROID_STORE_FILE
ANDROID_STORE_PASSWORD
ANDROID_KEY_ALIAS
ANDROID_KEY_PASSWORD
```

四项必须同时有效。环境变量优先于 `keystore.properties`；未提供环境变量时，若本地配置中的 `storeFile` 指向不存在的文件，构建会在 `validateSigningRelease` 阶段失败。不要提交密钥文件、密码或包含密码的本地配置。

### APK

```bash
./gradlew :app:androidApp:assembleRelease
```

产物目录：

```text
app/androidApp/build/outputs/apk/release/
```

项目启用了 ABI 拆分，该目录会包含 `arm64-v8a`、`armeabi-v7a`、`x86`、`x86_64` 和 universal APK。实际文件名以目录中的 `*.apk` 为准。

### AAB

用于 Google Play 等应用商店发布：

```bash
./gradlew :app:androidApp:bundleRelease \
  -PandroidEnableAbiSplits=false
```

产物目录：

```text
app/androidApp/build/outputs/bundle/release/
```

项目默认启用多 ABI APK 拆分。AGP 不允许在该配置下直接生成 AAB，因此构建 AAB 时必须通过 `androidEnableAbiSplits=false` 关闭 APK 拆分。CI 会自动将 AAB 与多 ABI APK 分成两个干净构建。

同时保留混淆映射目录，便于还原线上崩溃堆栈：

```text
app/androidApp/build/outputs/mapping/release/
```

## Desktop

Desktop 打包需要完整 JDK，且 JDK 目录中必须包含 `jmods/`。可通过 `compose.desktop.java.home` Gradle 属性或 `JAVA_HOME` 指定。

所有 Release 产物都位于：

```text
app/desktopApp/build/compose/binaries/main-release/
```

### Linux

私有插件版使用 Nucleus/Tao 桌面宿主，构建与打包至少需要 JDK 17。无插件版仍使用原有的 AWT 宿主。视频预览需要 GStreamer 1.20 或更高版本、Base 和 GL 运行库，以及提供 HTTP、MP4、H.264 和 AAC 支持的插件。常见发行版使用 GStreamer Good 和 Libav 插件包。可用 `gst-inspect-1.0` 核对 `playbin3`、`souphttpsrc`、`qtdemux` 和相应解码器（如 `avdec_h264`、`avdec_aac`）。缺少依赖时插件报告预览暂不可用，安装后重启应用即可重新探测，其他桌面功能照常运行。Tao 托盘使用桌面会话的 StatusNotifier，Linux 没有可用的托盘宿主时，关闭主窗口不会隐藏到不可见的托盘。

私有 Linux x64 构建会重制 Nucleus 3.0.4 的媒体 JAR，只替换其中的 Linux x64 原生库。首次构建需要 Python 3、`tar`、`patch` 和 Podman 或 Docker，并访问锁定的源码、容器镜像与 Ubuntu 软件包快照。上游输入、补丁、构建配方和重建库的 SHA-256 记录于 [Linux x64 原生库锁](../../app/desktopApp/src/plugin/native/linux-x64/nucleus-media.lock.json)，摘要不匹配时构建失败。Linux ARM64、Windows、macOS 和无插件版不使用这套替换。安装后的应用不依赖这些构建工具。

该补丁保留桌面 OpenGL、DMA-BUF 导入和无表面上下文检查，只移除 GBM 对 pbuffer 的不必要筛选。视频无法创建 EGL 输出时向应用报告播放失败，不降级为黑屏伴音。Linux x64 的 TAR 制品已在 Intel/Mesa 加速 Xwayland 上实测 H.264/AAC 画面、定位及关闭释放，在隔离 GStreamer 基础插件后亦验证应用保持运行并显示中英文安装提示。[Nucleus 3.0.4 Linux 渲染实现](https://github.com/NucleusFramework/Nucleus/blob/v3.0.4/media-engine/src/main/native/linux/video_output.c#L199-L220)

分别生成各格式：

```bash
./gradlew :app:desktopApp:packageReleaseAppImage
./gradlew :app:desktopApp:packageReleaseDeb
./gradlew :app:desktopApp:packageReleaseRpm
./gradlew :app:desktopApp:packageReleaseTarGz
```

产物位置：

| 任务 | 产物位置 | 说明 |
| --- | --- | --- |
| `packageReleaseAppImage` | `main-release/app/FolderSpan/` | 包含应用和 Java Runtime 的可运行目录，不是单个 `.AppImage` 文件 |
| `packageReleaseDeb` | `main-release/deb/` | Debian/Ubuntu 安装包，需要系统提供 DEB 打包工具 |
| `packageReleaseRpm` | `main-release/rpm/` | Fedora/RHEL 系安装包，需要系统提供 RPM 打包工具 |
| `packageReleaseTarGz` | `main-release/targz/com.folderspan-<version>.tar.gz` | 对可运行目录进行归档，适合通用分发 |
| Flatpak CLI | `main-release/flatpak/FolderSpan-<version>-<arch>.flatpak` | 封装 release app image；可按目标架构手动生成 bundle |

也可执行当前系统已配置格式的聚合任务：

```bash
./gradlew :app:desktopApp:packageReleaseDistributionForCurrentOS
```

该聚合任务不包含仓库自定义的 `packageReleaseTarGz`，需要时应单独执行。Flatpak 也不是 Compose Desktop 的原生 `TargetFormat`，可使用仓库中的 Flatpak 描述在 release app image 生成后单独封装；日常 CI 不再额外生成此格式。

### Windows

在 Windows 上执行：

```powershell
gradlew.bat :app:desktopApp:packageReleaseDistributionForCurrentOS
```

也可以分别执行：

```powershell
gradlew.bat :app:desktopApp:packageReleaseMsi
gradlew.bat :app:desktopApp:packageReleaseExe
```

产物目录：

```text
app/desktopApp/build/compose/binaries/main-release/msi/
app/desktopApp/build/compose/binaries/main-release/exe/
```

CI 的 Windows ARM64 任务运行在 `windows-11-arm`，使用 Microsoft OpenJDK 17 执行 `createReleaseDistributable`，随后将可运行目录压缩为：

```text
app/desktopApp/build/compose/binaries/main-release/zip/FolderSpan-<version>-windows-arm64.zip
```

该 ZIP 不依赖 WiX，解压后直接运行 `FolderSpan.exe`。项目当前的 WebRTC 依赖配置未提供 Windows ARM64 原生库，因此 ARM64 便携包暂不支持本机 WebRTC；Windows x64 MSI/EXE 不受此限制。

私有插件版的视频解码使用系统 Media Foundation，Windows N 版需要安装 [Media Feature Pack](https://support.microsoft.com/en-us/windows/experience/platform-variants/media-feature-pack-list-for-windows-n-editions)。Nucleus 3.0.4 的发布依赖中已核对 Windows、macOS、Linux 各自 x64 和 ARM64 的 Tao、托盘和播放器库，六种目标的库均与包内架构路径相符。此项是依赖制品检查，不替代目标系统上的安装、签名和实际播放验收。

私有 Windows x64 打包会重制 Nucleus 3.0.4 媒体 JAR 中的 Windows x64 DLL。Media Foundation 输出和对应的 D3D11 共享纹理统一使用 BGRA，保留原有 DXGI 管理器。构建需要 Python 3、Visual Studio C++ x64 Build Tools、Windows SDK 以及带 JNI 头的 JDK 17 或更高版本。安装后的应用无需这些构建工具。Windows ARM64 和无插件版不使用这套替换，其他平台的媒体库不受影响。

上游源码、打补丁后的源码和待替换的 JAR/DLL 由 [Windows x64 媒体库锁](../../app/desktopApp/src/plugin/native/windows-x64/nucleus-media.lock.json) 固定。离线打包可以传入 `-PnucleusMediaSourceArchive=C:\path\to\nucleus-source.tar.gz`，该官方源码归档仍按同一摘要校验。实际使用的工具链与重建 DLL 的 SHA-256 记录在 `app/desktopApp/build/generated/windows-x64-media-runtime/verification.json`，编译日志与该回执放在同一目录。

### macOS

GitHub Actions 已支持官网版 Developer ID 签名、公证和票据装订，以及独立的 Mac App Store PKG；所需证书和开关见 [Apple CI/CD 打包](apple-ci-cd.md)。

私有插件版 JVM 启动器启用 `-XstartOnFirstThread`，以便由 macOS 主线程启动 Tao。官网版和商店版签名仍由现有打包流程处理，沙盒版本需把当前架构的 Nucleus 原生库和其他 JNI 库一同放入签名应用包，不依赖运行时从 JAR 解包执行。

Desktop 的 DMG 使用原生 SwiftUI 安装器。打开 DMG 后双击 `FolderSpan Installer.app`，界面自动按系统首选语言显示中文或英文，默认安装到 `/Applications`，支持选择目录、确认替换已有应用和安装后打开。构建需要 Xcode 或 Swift/macOS SDK；Intel 和 Apple Silicon Runner 分别生成对应架构。安装器的最低 macOS 版本从编译产物读取并写入元数据，当前本地 Swift 6.4 构建要求 macOS 12。

安装器将应用载荷放在自己的资源目录中，先复制到目标卷再替换；复制或发布失败保留旧版本，运行中的应用必须先手动退出。详细行为、独立预览和测试命令见[《macOS 原生安装器》](../../app/desktopApp/installer/README.md)。PKG 保留原有方式。

在 macOS 上执行：

```bash
./gradlew --no-daemon :app:desktopApp:packageReleaseDistributionForCurrentOS
```

也可以分别执行：

```bash
./gradlew --no-daemon :app:desktopApp:packageReleaseDmg
./gradlew --no-daemon :app:desktopApp:packageReleasePkg
```

产物目录：

```text
app/desktopApp/build/compose/binaries/main-release/dmg/
app/desktopApp/build/compose/binaries/main-release/pkg/
```

需要签名和公证时，在安全的本地 Gradle 配置或 CI Secret 中提供以下属性：

```text
compose.desktop.mac.sign=true
compose.desktop.mac.signing.identity
compose.desktop.mac.signing.keychain
compose.desktop.mac.signing.prefix
compose.desktop.mac.notarization.appleID
compose.desktop.mac.notarization.password
compose.desktop.mac.notarization.teamID
```

不要把 Apple ID 密码或公证专用密码写入仓库。

启用签名时，DMG 安装器沿用上述 signing identity/keychain，验证嵌套应用后签名安装器与磁盘映像；公证继续使用 `:app:desktopApp:notarizeReleaseDmg`。未提供证书和公证凭据的本地/CI 构建只生成 ad hoc 安装器，不代表已完成 Developer ID 签名与公证。

## iOS

iOS 依赖 CocoaPods、WebRTC-SDK 和项目所需的原生网络 XCFramework。准备方式参见[《iOS 原生网络依赖》](../networking/ios-native-libs.md)。

配置 Apple 凭据并开启 `APPLE_STORE_ENABLED=true` 后，自动签名归档和 IPA 导出通过现有 `Build and Release App` 的 `ios` 任务执行，无需在 Runner 上登录 Apple 账号；主应用和分享扩展使用各自的描述文件。配置见 [Apple CI/CD 打包](apple-ci-cd.md)。

### 准备

1. 在 `app/iosApp/Configuration/Config.xcconfig` 中设置 `TEAM_ID`、版本号和 Bundle ID。
2. Pro 版打包前安装 WebRTC SDK：

   ```bash
   cd app/iosApp
   pod install
   cd ../..
   ```

3. 普通版设置 `ORG_GRADLE_PROJECT_includeProMain=false`，可以直接打开 `app/iosApp/iosApp.xcworkspace` 构建。

### 生成 Archive

下面的命令显式固定 Archive 位置，便于 CI 和发布人员查找：

```bash
mkdir -p app/iosApp/build/release
xcodebuild \
  -workspace app/iosApp/iosApp.xcworkspace \
  -scheme iosApp \
  -configuration Release \
  -destination 'generic/platform=iOS' \
  -archivePath "$PWD/app/iosApp/build/release/FolderSpan.xcarchive" \
  -allowProvisioningUpdates \
  archive
```

产物：

```text
app/iosApp/build/release/FolderSpan.xcarchive
```

### 导出 IPA

准备与发布方式匹配的 `ExportOptions.plist`，例如 App Store Connect、Ad Hoc 或 Development，再执行：

```bash
xcodebuild \
  -exportArchive \
  -archivePath "$PWD/app/iosApp/build/release/FolderSpan.xcarchive" \
  -exportPath "$PWD/app/iosApp/build/release/export" \
  -exportOptionsPlist /absolute/path/to/ExportOptions.plist \
  -allowProvisioningUpdates
```

产物：

```text
app/iosApp/build/release/export/*.ipa
```

也可以在 Xcode 中打开 workspace，选择 `Any iOS Device (arm64)` 后执行 `Product > Archive`，再通过 Organizer 分发；GUI 导出位置由操作人员选择。

## Web

单独运行下列 distribution 任务时，显式指定 `folderspanBuildType=release`，使共享模块使用正式服务配置。JS 压缩阶段若报 `ERR_WORKER_OUT_OF_MEMORY`，可在内存充足的构建机上设置 `NODE_OPTIONS=--max-old-space-size=8192` 后重试。

Kotlin/JS 可执行文件生成阶段使用独立的 Kotlin 编译器进程，项目在 `gradle.properties` 中将 `kotlin.daemon.jvmargs` 设置为 `-Xmx4096M`。该阶段的 `OutOfMemoryError: GC overhead limit exceeded` 应检查 Kotlin 编译器堆配置，`NODE_OPTIONS` 仅影响后续 Node.js 构建进程。配置方式见 [Kotlin 编译与缓存文档](https://kotlinlang.org/docs/gradle-compilation-and-caches.html#kotlin-daemon-jvmargs-property)。

### JS

```bash
./gradlew :app:webApp:jsBrowserDistribution -PfolderspanBuildType=release
```

可部署目录：

```text
app/webApp/build/dist/js/productionExecutable/
```

### Wasm

```bash
./gradlew :app:webApp:wasmJsBrowserDistribution -PfolderspanBuildType=release
```

可部署目录：

```text
app/webApp/build/dist/wasmJs/productionExecutable/
```

发布时必须部署整个 `productionExecutable/` 目录，不能只复制 `index.html` 或 `webApp.js`。Web 服务器需要为 `.wasm` 返回正确的 `application/wasm` MIME 类型。

如果发布平台要求单个归档文件，可在完成构建后执行：

```bash
mkdir -p app/webApp/build/releases
tar -czf app/webApp/build/releases/folderspan-web-js.tar.gz \
  -C app/webApp/build/dist/js/productionExecutable .
tar -czf app/webApp/build/releases/folderspan-web-wasm.tar.gz \
  -C app/webApp/build/dist/wasmJs/productionExecutable .
```

归档产物：

```text
app/webApp/build/releases/folderspan-web-js.tar.gz
app/webApp/build/releases/folderspan-web-wasm.tar.gz
```

### JS + Wasm 兼容合包（可选）

CI/CD 默认分别构建并发布 JS、Wasm 的 Pro 与普通版 ZIP。需要部署包含两个后端、可按浏览器能力选择后端的兼容包时，可在本地执行：

```bash
./gradlew --no-daemon --max-workers=1 \
  :app:webApp:composeCompatibilityBrowserDistribution \
  -PfolderspanBuildType=release
```

完整部署以下目录：

```text
app/webApp/build/dist/composeWebCompatibility/productionExecutable/
```

## FolderSpanHeadless

在同级 `FolderSpanHeadless/` 构建普通版宿主。便携包使用 Windows ZIP、Linux/macOS TAR.GZ，可内置配套普通版 JS 或 Wasm。解压后运行宿主，无需 Java。获得私有 Rust 实现访问权限后，可将 `FolderSpanHeadlessPro/` 检出或链接至宿主的 `pro/`，并为 Cargo 增加 `--features pro`。Pro 便携包配合同一次构建的外置 Pro Web 使用。两版的 Actions 入口和源码访问范围见 [CI/CD 自动打包与发布](ci-cd-pipeline.md#folderspanheadless)。

```bash
cargo build --release --locked --target <Rust 目标>
python3 tools/collect_licenses.py --target <Rust 目标>
python3 tools/package.py --target <Rust 目标> --web-root /path/to/pinned-web
```

以 `--no-web-ui` 替换 `--web-root` 可生成无内置界面的包。浏览器连接外部部署的界面时，前端须与 Rust 锁定的版本、协议和版本类型配套。旧 JVM 安装包的替换流程见 [Web UI 与无界面运行时](../networking/web-ui.md)。

## 发布检查清单

- 各平台版本号一致，Android `versionCode` 和 iOS `CURRENT_PROJECT_VERSION` 已递增。
- Android APK/AAB、Windows、macOS 和 iOS 产物已使用正式证书签名。
- Android 混淆映射与 iOS Archive/dSYM 已与发布产物一起保存。
- Web 发布目录中的 JS、Wasm、资源和静态文件完整。
- 在目标系统或真机上完成安装、启动、文件访问、网络连接和分享功能冒烟测试。
- 对最终分发文件生成并保存 SHA-256 校验值。
