<p align="center">
  <img src="docs/readme/logo.png" width="88" alt="FolderSpan">
</p>

<h1 align="center">FolderSpan</h1>

<p align="center"><strong>像浏览本机文件夹一样，管理手机、电脑和 NAS 上的文件。</strong></p>

<p align="center">
  <a href="https://github.com/Qqv0V6ge/FolderSpan/releases/latest">下载应用</a> ·
  <a href="https://folderspan.com/">官网与文档</a> ·
  <a href="#源码运行">源码运行</a> ·
  <a href="https://github.com/Qqv0V6ge/FolderSpan/issues">反馈问题</a> ·
  <a href="#english">English</a>
</p>

FolderSpan 是一款跨平台文件管理器。打开侧边栏，就能在本机目录、已连接的设备和网络存储之间切换。你可以把手机里的照片同时复制到电脑和 NAS，也可以把整个相册分享给身边的人，让对方扫码后用浏览器查看。

只整理本机文件时，无需登录。需要访问其他设备时，再开启相应的联网功能并授予访问权限。

![桌面端文件管理界面，左侧是位置和任务入口，右侧是当前目录的文件](docs/readme/home.png)

## 把文件送到一个或多个地方

假设你刚拍完一组照片，想把原图存进 NAS，再给笔记本留一份。

1. 在已连接的手机上打开相册目录，选中要保留的照片。
2. 选择复制，添加笔记本上的文件夹和 NAS 上的共享目录作为目标。
3. 在任务列表中查看每个目标的进度。如果 NAS 暂时断线，恢复连接后只需重试失败的目标，笔记本上的副本会保留。

文件也可以从电脑传回手机。经常需要在同一组目录间更新文件时，可以创建同步任务，之后在任务列表中查看执行结果。

## 让同一网络里的人扫码取文件

在 FolderSpan 里选中文件或文件夹，创建局域网分享。接收方和你连上同一局域网后，扫描二维码或打开分享地址即可访问，无需安装应用。分享期间请保持发送设备在线，并让分享服务继续运行。

<table>
  <tr>
    <th width="50%">发送方创建分享</th>
    <th width="50%">接收方在浏览器中打开</th>
  </tr>
  <tr>
    <td><img src="docs/readme/http_share.png" alt="分享页面上的访问地址、二维码和服务状态"></td>
    <td><img src="docs/readme/http_share_open_url.png" alt="浏览器中列出的共享文件和文件夹"></td>
  </tr>
</table>

## 日常文件管理

| 想做的事 | 在 FolderSpan 里怎么做 |
| --- | --- |
| 找到常用文件 | 搜索或筛选当前目录，把常用路径加入书签，或从最近访问记录返回。 |
| 整理文件夹 | 在列表和网格视图间切换，批量选择文件，执行复制、移动、重命名或删除。 |
| 访问网络存储 | 添加 SMB、SFTP、FTP、WebDAV 或 S3 连接，从侧边栏进入远程目录。 |
| 从链接下载 | 复制文件直链，选择「从链接下载」，确认保存位置后在下载管理中查看进度。能否续传取决于源站支持和源文件是否变化。 |

不同平台可用的协议和文件访问范围会受系统权限限制。

## 下载与安装

前往 [GitHub Releases](https://github.com/Qqv0V6ge/FolderSpan/releases/latest)，展开 **Assets**，按系统和处理器架构选择附件。普通版文件名带有 `no-pro`。各平台提供的格式以对应发布页为准。

| 平台 | 选择建议 |
| --- | --- |
| Android | Android 8.0 及以上可安装 APK。不确定设备架构时，选 `universal`。 |
| Windows | 常见的 Intel 和 AMD 电脑选 x64 安装包，ARM 设备选 ARM64。 |
| macOS | 在「关于本机」查看芯片。Apple 芯片选 ARM64，Intel 处理器选 x64。 |
| Linux | 按发行版选择 DEB 或 RPM，也可以下载对应架构的 TAR.GZ。 |
| iOS | 测试版本通过 TestFlight 安装，具体渠道见发布说明。 |

桌面安装包自带 Java 运行环境。只有从源码构建时才需要另外安装 JDK。

### 在浏览器里管理一台主机

如果文件存放在没有桌面环境的服务器上，可以使用独立的 [FolderSpanHeadless](https://github.com/Qqv0V6ge/FolderSpanHeadless) 宿主。

1. 在存放文件的主机上解压便携包，运行 `folderspan-headless`，Windows 下运行 `folderspan-headless.exe`。
2. 在浏览器中打开控制台提示的地址，输入访问密钥。
3. 进入主机目录，浏览文件或管理网络存储。浏览器页面负责管理任务，任务完成前请保持页面和连接可用。

独立部署 Web 界面时，请使用与宿主匹配的 JS 或 Wasm 制品。切换旧版 JVM 宿主前，请先停止旧进程并备份数据。Rust 宿主使用独立的状态目录、访问密钥和 TLS 证书。

## 公开源码包含什么

本仓库提供 FolderSpan **普通版**的源代码，包括文件管理、设备连接、网络存储、传输、分享与同步。普通版可以独立构建，无需获取私有子模块。

有两个私有仓库读取权限的开发者可运行 `git submodule update --init proMain plugin`，将下方命令中的 `-PincludeProMain=false` 改为 `-PincludeProMain=true` 构建 Pro。CI 分别使用 `PROMAIN_REPOSITORY_TOKEN` 和 `PLUGIN_REPOSITORY_TOKEN`，插件验签公钥通过 `FOLDERSPAN_PLUGIN_PLATFORM_PUBLIC_KEYS` 配置。

插件运行、插件管理、市场和会员服务由完整的 **Pro 客户端**提供。你可以在[插件市场](https://plugin.folderspan.com/market)浏览插件，或使用 [FolderSpan Studio](https://plugin.folderspan.com/studio) 开发和预览自己的插件。

## 源码运行

项目使用 Kotlin Multiplatform 和 Compose Multiplatform。请准备完整的 JDK 17，并设置 `JAVA_HOME`。安装 Android SDK Platform 37，通过 `ANDROID_HOME` 或项目根目录 `local.properties` 中的 `sdk.dir` 指定 SDK 路径。桌面和 Web 构建在配置项目时也会读取 Android SDK。

在终端中运行以下命令即可启动桌面普通版。

```bash
git clone https://github.com/Qqv0V6ge/FolderSpan.git
cd FolderSpan
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:desktopApp:run
```

Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。仓库自带 Gradle Wrapper。上述命令中，`includeProMain=false` 选择普通版，`folderspanBuildType=release` 使用正式服务环境。

<details>
<summary>构建 Android 调试包</summary>

```bash
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:androidApp:assembleDebug
```

APK 输出到 `app/androidApp/build/outputs/apk/debug/`。这里的 `assembleDebug` 决定 Android 包的构建类型，服务环境仍由 `folderspanBuildType` 指定。

</details>

<details>
<summary>启动 Web 开发服务</summary>

按浏览器支持情况选择一条命令，打开 Gradle 输出的本地地址。

```bash
# JavaScript
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:jsBrowserDevelopmentRun

# WebAssembly
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:wasmJsBrowserDevelopmentRun
```

</details>

### 从哪里开始读代码

- [core](core/) 包含文件操作、设备连接、网络协议和数据存储逻辑。
- [app/shared](app/shared/) 包含各平台共用的界面与交互。
- [Android](app/androidApp/)、[桌面](app/desktopApp/)、[Web](app/webApp/) 和 [iOS](app/iosApp/) 各自维护应用入口与平台配置。iOS 开发还需要 macOS、Xcode 和 CocoaPods。

### GitHub Actions

[Build Preview](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-preview.yml) 可手动选择平台与架构，预览制品在运行详情的 **Artifacts** 中保留 14 天。[Build and Release](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-release.yml) 支持手动运行和版本标签触发。仅做构建验证时，选择分支并关闭 `create_draft`。

## 反馈与支持

[提交问题](https://github.com/Qqv0V6ge/FolderSpan/issues)时，请附上应用版本、操作系统、复现步骤，以及预期和实际结果。分享截图或日志前，请遮盖私人路径、访问密钥和账号信息。

如果 FolderSpan 帮到了你，欢迎[在爱发电支持项目](https://afdian.com/a/folderspan)。

## 开源许可

普通版的自有代码采用 [Apache License 2.0](LICENSE)。私有 `proMain` 和 `plugin` 子模块不在此授权范围内。详见[许可范围](LICENSING.md)和[第三方声明](THIRD_PARTY_NOTICES.txt)。

## English

**FolderSpan** is a cross-platform file manager for local folders, connected devices and network storage. You can manage local files without signing in.

- **Copy to multiple destinations.** Send photos from your phone to a laptop and a NAS in one task. If one destination goes offline, retry just that copy when it reconnects.
- **Share over a local network.** Select a folder and share a link or QR code. Recipients can open it in a browser while your sharing service is running.
- **Connect remote storage.** Browse SMB, SFTP, FTP, WebDAV and S3 locations alongside local folders. Create sync tasks for directories you update regularly.
- **Download from direct links.** Choose a destination and track progress in the download manager. Resuming a transfer depends on server support and whether the source file has changed.

This repository contains the **standard edition** (`no-pro`), licensed under [Apache 2.0](LICENSE). To build it without private submodules, follow the [source setup](#源码运行) above. Authorized developers can run `git submodule update --init proMain plugin` and build with `-PincludeProMain=true`. Both private modules are excluded from the Apache license. The full Pro client adds plugins, the marketplace and membership services. For browser access to a server, run [FolderSpanHeadless](https://github.com/Qqv0V6ge/FolderSpanHeadless) on that machine.

[Download](https://github.com/Qqv0V6ge/FolderSpan/releases/latest) · [English documentation](https://folderspan.com/en/) · [Report an issue](https://github.com/Qqv0V6ge/FolderSpan/issues)
