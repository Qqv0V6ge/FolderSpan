# macOS 原生安装器

FolderSpan 的 DMG 内包含 `FolderSpan Installer.app`。用户双击启动后，安装器按系统首选语言显示简体中文或英文，沿用 FolderSpan 的浅绿白背景、橄榄绿强调色和真实应用图标。中文语言变体使用中文；其他语言按首选列表寻找英文或中文，无匹配时使用英文。

## 功能与边界

- 使用 SwiftUI / AppKit，无新增 JVM 或第三方依赖；安装器的原生架构与构建 Runner 一致。源码以 macOS 11 为 API 基线，实际最低系统版本由 Swift 工具链决定；打包脚本从 Mach-O 读取版本并写入安装器元数据，当前本地 Swift 6.4 产物要求 macOS 12。
- 默认安装到 `/Applications/FolderSpan.app`；没有权限时可以更改到 `~/Applications` 或其他可写目录，不请求提权。
- 已有应用需确认替换；运行中的 FolderSpan 必须由用户先退出，不自动终止应用。
- 先将完整应用复制到目标卷的暂存目录，校验后再替换。发布失败时恢复旧版本；恢复也失败时保留备份并显示路径。并发安装通过目标目录的锁文件互斥。
- 拒绝损坏的载荷、目标符号链接、其他应用，以及安装到载荷自身。仅替换应用包，不修改用户文件和配置目录。
- 安装期间禁止普通关窗和退出；成功后提供「打开 FolderSpan」与「完成」。
- 载荷位于安装器的 `Contents/Resources/Payload/FolderSpan.app`，不依赖安装器外的相邻文件，兼容下载应用的路径隔离。
- Finder 的 DMG 窗口仍是普通文件窗口；中英文界面在用户双击安装器后显示，不在挂载 DMG 时自动运行。
- PKG 和其他平台保留现有安装方式。正式发布仍需可用的 Developer ID 证书与 Apple 公证凭据。

## 构建与测试

需要 Xcode 或包含 Swift 和 macOS SDK 的开发工具。本目录使用 Swift tools 5.9 和 XCTest。

```bash
swift test --package-path app/desktopApp/installer

# 构建独立窗口预览，安装动作被禁用。
FOLDERSPAN_INSTALLER_PREVIEW_LANGUAGE=zh bash app/desktopApp/installer/build-installer.sh \
  --preview "app/desktopApp/installer/build/中文预览.app"
FOLDERSPAN_INSTALLER_PREVIEW_LANGUAGE=en bash app/desktopApp/installer/build-installer.sh \
  --preview "app/desktopApp/installer/build/English Preview.app"

# 使用已有的应用镜像生成 DMG。
bash app/desktopApp/installer/package-dmg.sh \
  app/desktopApp/build/compose/binaries/main/app/FolderSpan.app \
  app/desktopApp/installer/build/FolderSpan.dmg 1.0.0

# 正常打包入口，会先生成本次源码对应的应用镜像。
./gradlew --no-daemon :app:desktopApp:packageDmg
./gradlew --no-daemon :app:desktopApp:packageReleaseDmg
./gradlew --no-daemon :app:desktopApp:testMacInstaller
```

预览程序也接受 `--preview --language en` / `--preview --language zh` 参数。语言覆盖只在预览模式中生效；正式安装器读取系统首选语言。构建输出位于 `build/` / `.build/`，不提交版本库。

Gradle 的 `packageDmg` / `packageReleaseDmg` 依赖新的 `packageGuidedDmg` / `packageReleaseGuidedDmg` 任务，跳过原来的静态 Finder DMG 生成动作。输出继续位于 `compose/binaries/main{,-release}/dmg/`，因此原有发布矩阵和公证任务继续使用同一产物目录。macOS 的 `check` 和共享质量工作流执行安装器测试。

## 签名与公证

沿用以下 Gradle 属性签名应用、嵌套载荷、安装器和 DMG：

```text
compose.desktop.mac.sign=true
compose.desktop.mac.signing.identity
compose.desktop.mac.signing.keychain
```

签名标识可使用 `Developer ID Application: ...` 全名或既有 Compose 配置中的身份后缀。签名启用时校验嵌套应用；缺少证书或无效签名会使打包失败，不回退到无签名发布。未启用时为本地/预览安装器使用 ad hoc 签名。

公证仍使用 Compose 的 `notarizeDmg` / `notarizeReleaseDmg` 和既有 `compose.desktop.mac.notarization.*` 属性。不要将凭据加入源码；本地未配置 Developer ID 与公证凭据时，只能验证 ad hoc 构建。

## 官方 API 依据

- [系统首选语言](https://developer.apple.com/documentation/foundation/nslocale/preferredlanguages)
- [复制应用目录及权限约束](https://developer.apple.com/documentation/foundation/filemanager/copyitem(at:to:))
- [按已安装路径打开应用](https://developer.apple.com/documentation/appkit/nsworkspace/openapplication(at:configuration:completionhandler:))
- [macOS 分发签名与公证](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution)
