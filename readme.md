<p align="center">
  <strong>简体中文</strong> · <a name="english" href="readme.en.md">English</a>
</p>

[![FolderSpan 中文演示，点击观看手机相册如何同时复制到电脑和 NAS（60 秒）](docs/readme/folderspan-zh.png)](#演示视频)

<p align="center">
  <strong><a href="https://github.com/Qqv0V6ge/FolderSpan/releases/latest">下载</a></strong> ·
  <a href="https://folderspan.com/docs/client/next/intro/">指南</a> ·
  <a href="#源码运行">源码运行</a> ·
  <a href="#演示视频">演示视频</a>
</p>

**[FolderSpan](https://folderspan.com/)** 是一款开源的跨平台文件管理器。通过同一个侧边栏，你可以浏览本机文件夹、已连接的设备和网络存储。**整理本机文件无需登录。**

## 一次复制，笔记本和 NAS 各存一份

1. [连接手机和电脑](https://folderspan.com/docs/client/next/tutorial-extras/device/device_manage/)，再[添加 NAS 共享目录](https://folderspan.com/docs/client/next/tutorial-extras/network/)。确认两个目标目录都允许写入。
2. 打开手机相册，选中照片，点击[复制到](https://folderspan.com/docs/client/next/tutorial-basics/copy-to/)。把笔记本上的文件夹和 NAS 目录一起选为目标。
3. 在任务列表里查看各个目标的进度。NAS 中途断线时，等连接恢复后**只重试 NAS**，笔记本上已完成的副本会保留。

## 让朋友扫码取走原图

连上同一个局域网，选中要分享的照片或文件夹，启动[链接方式分享](https://folderspan.com/docs/client/next/tutorial-extras/share/http/)。朋友扫码或打开链接，获得授权后就能在浏览器里下载，无需安装应用。传输完成前，请保持发送设备在线和分享服务运行。

<details>
<summary>查看发送方和接收方的界面</summary>

<table>
  <tr>
    <th width="50%">发送方开启分享</th>
    <th width="50%">接收方在浏览器里选取文件</th>
  </tr>
  <tr>
    <td><img src="docs/readme/http_share.png" width="100%" alt="分享页显示二维码、局域网地址与服务状态"></td>
    <td><img src="docs/readme/http_share_open_url.png" width="100%" alt="浏览器中列出可访问的共享目录和文件"></td>
  </tr>
</table>

</details>

## 演示视频

https://github.com/user-attachments/assets/b928d770-9594-477d-ba34-1150790992f1

[下载中文原片（MP4 · 1080p · 60 秒）](https://raw.githubusercontent.com/Qqv0V6ge/FolderSpan/master/docs/readme/folderspan-zh.mp4)

## 日常文件管理

| 想做的事 | 操作 |
| --- | --- |
| 整理文件 | 在列表和网格之间切换，搜索、筛选或重命名文件。把常用目录加入书签，或从最近访问记录返回。 |
| 浏览远程目录 | 在[网络管理](https://folderspan.com/docs/client/next/tutorial-extras/network/)里添加 SMB、SFTP、FTP、WebDAV 或 S3 连接，之后从侧边栏打开。 |
| 定期备份相册 | 在「工具箱」中打开[同步管理](https://folderspan.com/docs/client/next/tutorial-extras/sync/)，选择两个目录，先预览并手动运行一次，确认同步方向后再设置定时任务。 |
| 把下载保存到指定目录 | 复制文件直链，选择「从链接下载」，指定保存位置。在[下载管理](https://folderspan.com/docs/client/next/tutorial-basics/download-manager/)里查看进度。能否续传取决于源站支持和源文件是否变化。 |

可用协议和目录访问范围取决于平台、设备授权和服务端权限。

## 下载与安装

打开 [GitHub Releases](https://github.com/Qqv0V6ge/FolderSpan/releases/latest) 的 **Assets**，普通版请选择文件名含 `no-pro` 的安装包。桌面安装包自带 Java 运行环境。演示展示当前开发版本，具体功能和可用安装包以发行说明为准。

| 平台 | 如何选择 |
| --- | --- |
| Android | Android 8.0 及以上安装 APK。不确定架构时选 `universal`。 |
| Windows | Intel 和 AMD 电脑通常选 x64，ARM 设备选 ARM64。 |
| macOS | 在「关于本机」查看芯片。Apple 芯片选 ARM64，Intel 处理器选 x64。 |
| Linux | 按发行版选择 DEB、RPM，或下载与处理器架构匹配的 TAR.GZ。 |
| iOS | 测试版通过 TestFlight 安装，入口见发行说明。 |

### 在浏览器里管理一台主机

在服务器或常开电脑上运行独立的 Rust 宿主 [FolderSpanHeadless](https://github.com/Qqv0V6ge/FolderSpanHeadless)。解压便携包后启动 `./folderspan-headless`（Windows 使用 `folderspan-headless.exe`），按终端提示创建访问密钥，再用浏览器打开提示的地址并登录。运行任务时，请保持宿主、页面和会话连接可用。

普通版便携包已包含 Web 界面。单独部署时请使用与宿主匹配的 JS 或 Wasm 制品。从旧版 JVM 宿主迁移前，先停止旧进程并备份数据。Rust 宿主使用独立的状态目录、访问密钥和 TLS 证书。

## 公开源码包含什么

普通版包含本地文件管理、设备连接、网络存储、传输、分享与目录同步。**构建普通版无需私有子模块。**

视频中标有 Pro 的 Google Drive、Dropbox 官方授权，以及插件运行、[插件市场](https://plugin.folderspan.com/market)和会员服务由 Pro 客户端提供。开发插件可使用 [FolderSpan Studio](https://plugin.folderspan.com/studio)。

## 源码运行

项目使用 Kotlin Multiplatform 和 Compose Multiplatform。请安装完整的 **JDK 17** 和 **Android SDK Platform 37.1**，设置 `JAVA_HOME` 和 `ANDROID_HOME`。也可以在项目根目录的 `local.properties` 中用 `sdk.dir` 指定 SDK。桌面和 Web 构建在配置阶段同样需要 Android SDK。

用仓库自带的 Gradle Wrapper 启动桌面普通版。

```bash
git clone https://github.com/Qqv0V6ge/FolderSpan.git
cd FolderSpan
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:desktopApp:run
```

Windows 下将 `./gradlew` 换成 `.\gradlew.bat`。`folderspanBuildType=release` 选择正式服务环境，Android 的调试或发布包由构建任务决定。

<details>
<summary>构建 Android 调试包</summary>

```bash
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:androidApp:assembleDebug
```

APK 位于 `app/androidApp/build/outputs/apk/debug/`。

</details>

<details>
<summary>启动 Web 开发服务</summary>

按浏览器支持情况选择其中一个目标，打开 Gradle 输出的本地地址。

```bash
# JavaScript
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:jsBrowserDevelopmentRun

# WebAssembly
./gradlew --no-daemon -PincludeProMain=false -PfolderspanBuildType=release :app:webApp:wasmJsBrowserDevelopmentRun
```

</details>

<details>
<summary>代码目录、GitHub Actions 与 Pro 构建</summary>

- [core](core/) 包含文件操作、设备连接、网络协议和数据存储逻辑。[app/shared](app/shared/) 包含共享界面与交互。
- 平台入口包括 [Android](app/androidApp/)、[桌面](app/desktopApp/)、[Web](app/webApp/) 和 [iOS](app/iosApp/)。构建 iOS 还需要 macOS、Xcode 和 CocoaPods。
- [Build Preview](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-preview.yml) 可手动选择平台与架构，制品在 **Artifacts** 中保留 14 天。[Build and Release](https://github.com/Qqv0V6ge/FolderSpan/actions/workflows/build-release.yml) 支持手动运行和版本标签触发。仅验证构建时，选择分支并关闭 `create_draft`。
- 有权访问两个私有仓库的开发者可运行 `git submodule update --init proMain plugin`，并改用 `-PincludeProMain=true`。CI 分别使用 `PROMAIN_REPOSITORY_TOKEN` 和 `PLUGIN_REPOSITORY_TOKEN`，插件验签公钥通过 `FOLDERSPAN_PLUGIN_PLATFORM_PUBLIC_KEYS` 配置。

</details>

## 反馈与支持

[提交问题](https://github.com/Qqv0V6ge/FolderSpan/issues)时，请附上版本、系统、复现步骤、预期与实际结果。请先遮盖截图和日志里的私人路径、访问密钥和账号信息。也欢迎[在爱发电支持项目](https://afdian.com/a/folderspan)。

## 开源许可

普通版自有代码采用 [Apache License 2.0](LICENSE)。私有子模块 `proMain` 和 `plugin` 不在授权范围内。详见[许可范围](LICENSING.md)和[第三方声明](THIRD_PARTY_NOTICES.txt)。
