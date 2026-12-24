# FolderSpan v2.0.0 多平台应用渠道配方与上架资料

更新：2026-12-24。本目录维护可运行的桌面/移动端渠道配方、商店上架元数据与自动化配方生成输入，当前对齐公开版本 **`v2.0.0`**（发布日期 `2026-12-23`，公开仓库提交 `b4aef9757ace3a90024c83dc85c44679f073d956`，Android `versionCode: 33557541`，Windows MSI 内部版本 `2.0.361`）。

## 渠道发行版策略

- **开源 / 自由软件平台 → 发布普通版（`no-pro`，自有源码 Apache-2.0）**：F-Droid、IzzyOnDroid、Nixpkgs、AppImageHub。
- **非开源 / 通用 / 商业应用平台与包管理器 → 发布 Pro 版（`pro`，许可见 `LICENSING.md`）**：WinGet、Scoop、Chocolatey、Homebrew Cask、Microsoft Store、AUR、Snap Store、自托管 APT/RPM 软件源、Google Play、Apple App Store、国内 Android 应用商店、Amazon Appstore、Obtainium（另附可选普通版导入配置）。

## 全平台渠道总表（`v2.0.0`）

| 平台 | 渠道 | 发行版 | 架构 / 制品 | 维护位置 | 当前状态与尚待人工步骤 |
| --- | --- | --- | --- | --- | --- |
| **Windows** | **WinGet** | **Pro** | x64 MSI (`2.0.361`) + ARM64 Portable ZIP | `winget/`（含 `en-US` + `zh-CN`） | 清单与实包 MSI ProductCode/UpgradeCode/SHA-256 已对齐；待在 Windows 运行 `winget validate` 并向 `microsoft/winget-pkgs` 提交 PR |
| **Windows** | **Scoop** | **Pro** | ARM64 Portable ZIP | `scoop/bucket/folderspan.json` | 已上线自有 Bucket `Qqv0V6ge/scoop-bucket`（`v2.0.0` Pro）；待后续补齐 Windows x64 便携 ZIP 后增加 `64bit` 并评估提交官方 Extras |
| **Windows** | **Chocolatey** | **Pro** | x64 MSI (`2.0.361`) | `chocolatey/` | `id: folderspan` 已切换为 Pro MSI，CI 另可构建 `folderspan-standard`；待注册 Chocolatey 账号并推送审核 |
| **Windows** | **Microsoft Store** | **Pro** | Win32 MSI 托管或原生 MSIX | `microsoft-store/` | 已补齐中英文商店元数据与 `AppxManifest.xml.template`；待在 Partner Center 保留应用身份并完成 Windows 实机 MSIX 打包/验证 |
| **macOS** | **Homebrew Cask** | **Pro** | ARM64 + Intel 已公证 `.pkg` | `homebrew/Casks/folderspan.rb`、`homebrew/README.md` | 已上线自有 Tap `Qqv0V6ge/homebrew-tap`，在 MacOS 实测 `brew audit --cask --strict --online` 双架构与 `livecheck` 通过；官方 `homebrew-cask` 待满足知名度门槛后提交 |
| **macOS / iOS** | **Apple App Store** | **Pro** | 签名 IPA / Mac App Store PKG | `docs/delivery/apple-ci-cd.md`、`appstore-preparation.md` | CI 签名导出已接通（App ID `6831884841`）；法国地区待按 `app-store-france-launch.md` 申报 ANSSI |
| **Linux** | **AUR** | **Pro** | `x86_64` + `aarch64` TAR.GZ | `aur/PKGBUILD`、`aur/.SRCINFO`、`linux/folderspan.desktop` | 已升级双架构 Pro，补充 GStreamer 视频预览 `optdepends` 与 `LICENSING.md`；待在 Arch 环境复跑 `makepkg` 并推送 AUR |
| **Linux** | **Snap Store** | **Pro** | `amd64` + `arm64` TAR.GZ（strict） | `snap/snapcraft.yaml` | 已升级双架构 Pro 与 `license: Proprietary`，保留 `grade: devel`；待实机验证后升 `stable` 并注册上传 Snapcraft |
| **Linux** | **自托管 APT / RPM 源** | **Pro** | `amd64`/`arm64` DEB & `x86_64`/`aarch64` RPM | `linux-repo/` | 已提供静态仓库构建脚本与客户端模板；待准备发布 GPG 密钥并部署静态站点 |
| **Linux** | **Nixpkgs** | **普通版** | `x86_64-linux` + `aarch64-linux` TAR.GZ | `nix/package.nix` | 已升级双架构 `no-pro` 自由软件配方；待在 Nix 环境复验并向 `NixOS/nixpkgs` 提交 PR |
| **Linux** | **AppImageHub** | **普通版** | `x86_64` Type 2 AppImage | `appimage/`、`scripts/ci/package-release-appimage.sh` | `v2.0.0` 已发布 `FolderSpan-2.0.0-x86_64.AppImage`（另附 Pro AppImage）；待向 AppImageHub 提交目录 PR |
| **Linux** | **Flatpak / Flathub** | 按提交决定 | 本地 `.flatpak`（`x86_64` + `aarch64`） | `flatpak/` | 已修复 `metainfo.xml` 旧仓库死链并通过本机 `appstreamcli`/`desktop-file-validate` 校验。**遵循 [Flathub Generative AI Policy](https://docs.flathub.org/docs/for-app-authors/requirements#generative-ai-policy)，不生成受限提审稿，由发布者手写并如实披露** |
| **Android** | **IzzyOnDroid** | **普通版** | `no-pro` 签名 APK + Fastlane 元数据 | `izzyondroid/`、`fastlane/metadata/android/` | 已补齐中英文 Fastlane 文本与 `com.folderspan.yml`；待补充仓库根目录 `fastlane/` 图标/截图并提交 Issue |
| **Android** | **F-Droid** | **普通版** | `no-pro` 源码构建（`versionCode: 33557541`） | `fdroid/metadata/com.folderspan.yml` | 保持 `Disabled` 候选态；待针对 `v2.0.0` 重跑官方 `fdroid lint/scanner/build` 与主库资格评审 |
| **Android** | **Obtainium** | **Pro**（附普通版） | GitHub Release APK 自动按架构匹配 | `obtainium/` | 已提供 `folderspan-pro.json` 与 `folderspan-no-pro.json`，可直接导入 |
| **Android** | **Google Play** | **Pro** | `android-pro-androidApp-release.aab` | `stores/google-play/` | 已补齐中英文元数据、权限声明与支付合规核对点；待在 Play Console 提审 |
| **Android** | **国内商店 & Amazon** | **Pro** | `arm64-v8a` / 通用 APK / AAB | `stores/china-android/`、`stores/amazon-appstore/` | 已整理统一文案与实查权限列表；中国大陆商店须先完成 ICP App 备案与软著核实（保留 `TBD_VERIFY_BEFORE_SUBMISSION` 占位） |

## 自动化配方生成与本地校验

- 发布流水线脚本：`scripts/ci/prepare-release-channel-recipes.py` 支持 `recipes`、`chocolatey`、`snap` 三种模式，按上述策略自动产出 `FolderSpan-<version>-channel-recipes.zip`、Chocolatey 包和 Snap 工程目录。
- 校验数据：完整 `v1.0.0`、`v1.0.1`、`v2.0.0` 资产 URL 与 SHA-256 集中维护在 [releases.json](releases.json)。
- 本地结构与哈希回归测试：

```bash
python3 -m unittest scripts/tests/test_packaging_manifests.py
desktop-file-validate packaging/linux/folderspan.desktop packaging/flatpak/com.folderspan.FolderSpan.desktop
appstreamcli validate --no-net packaging/flatpak/com.folderspan.FolderSpan.metainfo.xml
```

## 历史验证基线（`v1.0.1`）

`v1.0.1` 阶段完成的 GitHub Actions 远程安装/升级/启动冒烟验证记录保留在 [validation.json](validation.json)（Windows `40432101989`、Linux `40429645470`、F-Droid `40428761641` / `40430519982`、Nix `40431981098`）。上述记录仅代表 `v1.0.1` 普通版历史基线，不代替 `v2.0.0` 新增及切换为 Pro 版后的各平台实机安装验收。
