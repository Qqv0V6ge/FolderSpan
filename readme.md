<p align="center">
  <img src="docs/readme/logo.png" alt="FolderSpan 图标" width="96">
</p>

<h1 align="center">FolderSpan</h1>

<p align="center">让文件管理保持简洁有序</p>

<p align="center">
  <a href="https://github.com/Qqv0V6ge/FolderSpan/releases/latest">下载 Pro</a> ·
  <a href="#界面截图">界面截图</a> ·
  <a href="#源码运行">源码运行</a> ·
  <a href="https://github.com/Qqv0V6ge/FolderSpan/issues">问题反馈</a> ·
  <a href="https://afdian.com/a/folderspan">在爱发电支持 FolderSpan</a>
</p>

FolderSpan 是基于 Kotlin Multiplatform 与 Compose Multiplatform 的跨平台文件管理与分享工具。你可以在一个界面中浏览本机文件、访问已连接设备和网络存储，也可以通过链接分享文件，或创建文件同步任务。

本文介绍公开源码对应的普通版（`no-pro`）功能。

## 功能亮点

| 功能 | 可以做什么 |
| --- | --- |
| 文件管理 | 浏览、搜索和筛选文件，切换列表与网格视图，复制、移动、重命名和删除文件。 |
| 书签与收藏 | 为常用路径添加书签，收藏文件，并通过最近访问记录快速返回。 |
| 网络存储 | 连接 FTP、SFTP、SMB、WebDAV 和 S3 存储，统一浏览与管理远程文件。 |
| 局域网设备 | 发现并连接局域网中的设备，访问共享文件并在设备间传输。 |
| 链接分享 | 将文件或文件夹通过访问地址、二维码分享给同一局域网中的接收方，使用浏览器查看共享内容。 |
| 文件同步 | 创建和管理文件同步任务，查看任务进度与执行状态。 |

可用的协议、文件访问权限和原生连接能力随平台而异；Web 端访问宿主文件和网络存储需要连接 Headless Runtime。

## 界面截图

截图来自文档仓库的示例页面，实际布局和可用入口以对应平台及普通版为准。

### 文件管理首页

侧边栏集中展示书签、设备、网络和任务入口，右侧区域用于浏览文件。

<p align="center">
  <img src="docs/readme/home.png" alt="FolderSpan 首页：左侧功能导航与右侧文件网格" width="960">
</p>

### 局域网链接分享

选择文件或文件夹后创建分享，将访问地址或二维码发送给接收方。访问期间，双方需要处于同一局域网，发送方需保持分享服务运行。

<table>
  <tr>
    <th width="50%">分享地址与二维码</th>
    <th width="50%">浏览器中的共享内容</th>
  </tr>
  <tr>
    <td><img src="docs/readme/http_share.png" alt="FolderSpan 链接分享页面：服务状态、访问地址和二维码" width="480"></td>
    <td><img src="docs/readme/http_share_open_url.png" alt="接收方在浏览器中查看共享文件和文件夹" width="480"></td>
  </tr>
</table>

## 下载与平台支持

常规发布提供 **Pro** 和普通版（`no-pro`）的 Android、桌面、Web 和 iOS 包。前往 [GitHub Releases](https://github.com/Qqv0V6ge/FolderSpan/releases/latest)，按设备和用途选择下载。

| 平台 / 使用方式 | 状态与选择建议 |
| --- | --- |
| Android | 提供 APK 和应用商店用的签名 AAB，要求 Android 8.0（API 26）或更高版本。不确定架构时选择 `universal` APK。 |
| Windows | x64 提供 MSI、EXE 与 Chocolatey 包，ARM64 提供解压即用的 ZIP。 |
| macOS | Apple Silicon 和 Intel 均提供 DMG 与 PKG。 |
| Linux | x64 和 ARM64 均提供 DEB、RPM、TAR.GZ 和 Flatpak。两版 x64 另提供 AppImage 和 strict Snap 候选包。 |
| FolderSpanHeadless | 独立 Rust 无界面宿主，适合通过浏览器管理 Windows、macOS 和 Linux 上的宿主文件。 |
| Web | 已提供 JS 和 Wasm 前端包。独立部署后需要连接 Headless Runtime，管理该 Runtime 所在机器的文件。 |
| iOS | 正式发布提供两版面向 App Store Connect 的签名 IPA，常规预览提供 Pro 签名 IPA。设备上的测试安装通过 TestFlight。 |

常规发布还包含当期 WinGet、Scoop、Chocolatey、AUR、Nix 与 F-Droid 配方压缩包。F-Droid 配方处于待审状态，各渠道配方可供独立验证。

FolderSpanHeadless 提供普通版 Rust 宿主源码。在本仓库 Actions 的 **Package FolderSpanHeadless** 中可选择普通版、Pro 或同时构建。普通版便携包内置配套的 JS 或 Wasm 界面。Pro 的宿主和配套外置 Web 由私有工作流构建，产物和日志保存在该私有运行中。本仓库的 `headless-v*` 标签保留旧 JVM 宿主的发布记录。

Desktop 安装包自带 Java Runtime，FolderSpanHeadless 作为原生二进制运行。局域网设备连接使用 TLS。Pro 版通过官方房间建立原生 P2P 跨网连接，使用 ICE 选择直连或 TURN 中继路径，通过 QUIC 加密传输。加入房间后仍需目标设备授权。持有房间码的人可以读取其中配置的 TURN 凭据，请只分享给可信接收者。

Headless 启动后，按控制台提示打开页面并输入访问密钥。独立部署 Web 前端时，应选择宿主锁定的配套 JS 或 Wasm 制品。官方房间需要 Pro 宿主与配套的 Pro Web，页面与宿主共用一个设备身份和房间席位。前端与 Runtime 不同源时，需要在 Runtime 的 `FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS` 中配置前端的完整来源。

解压便携包后运行 `folderspan-headless`，Windows 使用 `folderspan-headless.exe`。可用 `--web-root` 指定外置网页资源。从旧 JVM 宿主切换前先停止旧进程并备份原数据。Rust 宿主使用独立的访问密钥、TLS 证书和状态目录。

使用 Web 时，请只登录可信宿主，远程管理使用 HTTPS。宿主与设备之间复制文件时，浏览器负责审批、任务控制和进度显示，文件正文不经过浏览器。导入或导出浏览器本机文件时，文件分块经过宿主，宿主可读取内容并可能需要临时空间。速度受两段网络带宽限制。取消会清理相关临时文件，已写入的文件不会自动撤回。关闭页面、断开会话或切换宿主可能中断传输。

## 源码运行

### 环境准备

- 安装 **JDK 17**，将 `JAVA_HOME` 指向完整 JDK。
- 使用仓库自带的 **Gradle Wrapper**，无需单独安装 Gradle。
- 安装 Android SDK Platform **37**，通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 配置 SDK 路径。工程配置包含 Android 模块，桌面与 Web 的 Gradle 配置也会涉及 Android SDK。
- iOS 开发需要 macOS、Xcode 和原生网络依赖；下方命令用于桌面、Android 与 Web。

克隆公开主仓库：

```bash
git clone https://github.com/Qqv0V6ge/FolderSpan.git
cd FolderSpan
```

下方命令均使用 `-PincludeProMain=false` 构建普通版，无需获取私有 `proMain` 子模块。`-PfolderspanBuildType=release` 使用发布环境配置，避免依赖开发者本地服务地址。

### 桌面端

```bash
./gradlew -PincludeProMain=false -PfolderspanBuildType=release :app:desktopApp:run
```

### Android Debug APK

```bash
./gradlew -PincludeProMain=false -PfolderspanBuildType=release :app:androidApp:assembleDebug
```

APK 输出目录为 `app/androidApp/build/outputs/apk/debug/`。其中 `assembleDebug` 控制 Android 的调试构建，`folderspanBuildType` 控制应用服务环境配置。

### Web 开发服务

JavaScript：

```bash
./gradlew -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:jsBrowserDevelopmentRun
```

WebAssembly：

```bash
./gradlew -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:wasmJsBrowserDevelopmentRun
```

按 Gradle 输出的地址访问页面。Wasm 版本需要浏览器支持 Kotlin/Wasm 所需特性；不确定兼容性时优先使用 JS 版本。管理宿主文件时，需要配套运行 Headless Runtime。

Windows 上将上述 `./gradlew` 替换为 `.\gradlew.bat`。

### CI 构建与发布

- 预览包仅通过 GitHub Actions 手动构建。打开 `Build Preview`，点击 `Run workflow`，选择 `all`、平台（如 `linux`，构建两种架构）或具体架构（如 `linux-arm64`）。常规应用还可单选 Android、iOS、Web JS 或 Web Wasm，`all` 包含这些目标。构建产物可在运行详情的 `Artifacts` 下载，保留 14 天。
- 正式发布使用 `Build and Release`，可手动运行，也可由 `vMAJOR.MINOR.PATCH` 标签触发。草稿附件包含所选平台的产物。

## 工程结构

| 目录 | 职责 |
| --- | --- |
| `core/` | 核心文件逻辑、设备连接、网络协议、数据存储与平台适配。 |
| `app/shared/` | 各平台共享的 Compose 界面、页面与交互组件。 |
| `app/desktopApp/` | Windows、macOS、Linux 桌面入口与打包配置。 |
| `app/androidApp/` | Android 应用入口与构建配置。 |
| `app/iosApp/` | iOS 应用入口、Xcode 工程与工作区。 |
| `app/webApp/` | JavaScript 与 WebAssembly 浏览器入口。 |

## 开源许可

普通版（`no-pro`）的自有代码采用 [Apache-2.0](LICENSE)。第三方组件保留各自许可，详见 [许可范围](LICENSING.md) 和 [第三方声明](THIRD_PARTY_NOTICES.txt)。独立的 `proMain` 子模块不在普通版授权范围内。

## 问题反馈

遇到问题或有改进建议，请提交 [GitHub Issue](https://github.com/Qqv0V6ge/FolderSpan/issues)。建议提供应用版本、操作系统、使用的平台或安装包类型、复现步骤，以及必要的截图或日志。
