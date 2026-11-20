# Apple CI/CD 打包

Apple 打包直接集成在现有 `.github/workflows/build-release.yml` 中，在 Actions 中统一使用 **Build and Release App**。其中 `ios` 任务生成 App Store / TestFlight IPA，`macos-store` 任务生成 Mac App Store PKG，既有 `desktop` 矩阵生成官网分发的 macOS Developer ID DMG。

## 首次配置

在 GitHub 仓库 **Settings → Secrets and variables → Actions → Secrets** 中配置以下内容。证书必须从钥匙串连同私钥一起导出为带密码的 P12，仅有 `.cer` 不够。

| Secret | 用途 |
| --- | --- |
| `APPLE_TEAM_ID` | Apple 开发团队 ID，当前为 `TG28DN3J2L` |
| `IOS_CERTIFICATE_P12_BASE64` | Apple Distribution 证书和私钥的 P12，Base64 单行编码 |
| `IOS_CERTIFICATE_PASSWORD` | 上述 P12 的导出密码 |
| `IOS_APP_PROFILE_BASE64` | `com.folderspan.FolderSpan` 的 iOS App Store 分发描述文件 |
| `IOS_SHARE_PROFILE_BASE64` | `com.folderspan.FolderSpan.ShareExtension` 的 iOS App Store 分发描述文件 |
| `MACOS_STORE_CERTIFICATES_P12_BASE64` | Mac App Distribution 和 Mac Installer Distribution 两张证书及私钥，一起导出的 P12 |
| `MACOS_STORE_CERTIFICATES_PASSWORD` | 上述商店 P12 的导出密码 |
| `MACOS_APP_PROFILE_BASE64` | `com.folderspan.FolderSpan` 的 Mac App Store 分发描述文件 |
| `MACOS_RUNTIME_PROFILE_BASE64` | `com.oracle.java.com.folderspan.FolderSpan` 的 Mac App Store 分发描述文件 |
| `MACOS_DIRECT_CERTIFICATES_P12_BASE64` | Developer ID Application 和 Developer ID Installer 两张证书及私钥，一起导出的 P12 |
| `MACOS_DIRECT_CERTIFICATES_PASSWORD` | 上述官网 P12 的导出密码 |
| `MACOS_SIGNING_IDENTITY` | 证书名称中的姓名和团队后缀，如 `li weibiao (TG28DN3J2L)`，不包含证书类型前缀 |
| `APPLE_ID` | 官网分发公证使用的 Apple 账号邮箱 |
| `APPLE_APP_SPECIFIC_PASSWORD` | 该 Apple 账号创建的 App 专用密码 |
| `PROMAIN_REPOSITORY_TOKEN` | 既有共享质量检查和 Pro 子模块所需的只读令牌，参见 [CI/CD 流水线](ci-cd-pipeline.md#pro-子模块访问) |

所有 `*_PROFILE_BASE64` 均为下载的原始描述文件的 Base64 单行编码。按启用的商店打包和官网签名配置对应凭据。例如在 macOS 上通过 CLI 直接写入 Secret，无需将证书内容放进终端参数：

```bash
base64 -i /private/path/ios-distribution.p12 | tr -d '\n' | gh secret set IOS_CERTIFICATE_P12_BASE64
base64 -i /private/path/ios-app.mobileprovision | tr -d '\n' | gh secret set IOS_APP_PROFILE_BASE64
gh secret set IOS_CERTIFICATE_PASSWORD
```

主 App 与分享扩展的 App ID 都需启用工程使用的 App Groups，并包含 `group.com.folderspan.FolderSpan`。描述文件必须属于同一团队、未过期且用于 App Store，不能使用开发、Ad Hoc 或企业分发文件。Mac 的沙盒权限文件已固定团队，换团队前须同步修改权限文件。商店证书和 Developer ID 证书分别用于不同分发渠道，不能互相替代。

## 手动打包

配置下方仓库变量后，在 **Actions → Build and Release App → Run workflow** 中填写：

- `version`：如 `1.0.0`，同时设置 iOS 主应用、分享扩展、共享模块和 Mac 安装包的营销版本。
- Apple 构建号由统一安装版本解析器按源码修订和渠道生成，不再通过 `apple_build_number` 手填或使用工作流运行序号。首段最多 4 位、后两段各最多 2 位，详情见 [CI 安装版本说明](../../scripts/ci/README.md)。
- `create_draft`：默认在全部构建通过后创建 GitHub Release 草稿；关闭时仍保存 Actions 产物。

iOS 和 Mac App Store 任务固定构建 Pro，并拉取私有 Pro 子模块。`MACOS_STORE_ARCH` 选择商店包的 `arm64` 或 `x64`，默认 `arm64`；当前是单架构包，不能将两个架构用同一商店版本和构建号分别上传。官网包沿用 Desktop 矩阵，仅构建 Intel、Apple Silicon 的 Pro DMG。

统一发布流程先校验版本、构建号及商店配置，再执行共享质量检查，随后构建 Android、Web、Desktop 和已启用的 Apple 商店包；既有 Android 发布签名凭据同样需要配置。iOS 使用 macOS 26 Runner 的 Xcode，安装锁定的 CocoaPods 依赖，构建并校验真实 OpenSSL / curl / SSH / SMB 库后归档。原生库缓存绑定构建脚本、Xcode、架构及最低 iOS 17 版本。Mac 商店包使用 JDK 21 和现有 `macAppStore` 分发配置，通过 `packagePkg` 打包；官网包继续使用 Release 压缩任务。

下载对应 Actions Artifacts：

| 产物名 | 内容 |
| --- | --- |
| `release-ios-app-store-pro` | 已签名 IPA，用于后续上传 App Store Connect / TestFlight |
| `apple-ios-symbols-pro` | iOS 归档的 dSYM |
| `release-macos-app-store-<arch>-pro` | 已签名 Mac App Store PKG |
| `release-desktop-macos-<x64\|arm64>-pro` | 启用官网签名后，为 Developer ID 签名、Apple 公证并装订票据的 DMG |

产物保留 30 天。商店包仅导出，后续用 Transporter 等工具上传；流水线不创建 App Store 记录、不上传 TestFlight、不提交审核。启用草稿创建时，所选平台的 IPA/PKG 也可进入 GitHub Release 草稿附件，dSYM 单独保留为 Actions 产物。官网公证会把安装包提交给 Apple 公证服务；公证失败、超时或票据验证失败时不上传官网产物。

## 接入既有正式发布

在仓库的 **Actions → Variables** 中按需设置：

| Variable | 值与效果 |
| --- | --- |
| `APPLE_STORE_ENABLED` | `true`：`Build and Release App` 在 `v*` 标签或手动发布时执行内置的 `ios`、`macos-store` 任务，失败会阻止 GitHub Release 草稿创建 |
| `MACOS_STORE_ARCH` | `arm64` / `x64`，默认 `arm64` |
| `APPLE_DIRECT_SIGNING_ENABLED` | `true`：现有 Desktop macOS 双架构 Pro Release 矩阵启用签名和公证；成功后安装包仍进入 GitHub Release 草稿 |

凭据配置完成后再开启变量。未开启商店变量时跳过 `ios` 和 `macos-store`；未开启官网签名变量时保持原有 macOS 临时签名方式。已启用的签名任务缺少凭据或签名失败时直接失败，不会自动降级签名。所有任务复用现有发布入口和共享质量检查。

营销版本取标签 `vMAJOR.MINOR.PATCH` 或手动输入；构建号由完整源码修订号与 Preview/Release 渠道统一计算，不会由 Xcode 自动改写。同一代码的正式包构建号高于对应预览包。相同源码和渠道的重跑保持原构建号，已上传商店的二进制应复用既有构建；如需新的上传构建，应提交新的源码修订，不能仅修改工作流运行次数。回退旧代码须另外评估数据兼容。

Apple build numbers now come from the shared source-revision resolver. The release of a source revision ranks above its preview, and reruns retain the original build number. Reuse an already uploaded build or commit a new source revision when a new upload is required.

每个签名 Job 创建独立临时钥匙串，结束时通过 `always()` 恢复原钥匙串搜索列表并删除本次证书、描述文件及临时签名配置，不修改登录钥匙串。预览和 Pull Request 工作流不读取 Apple 签名 Secrets。

参考：[GitHub Actions 的 Xcode 证书与描述文件配置](https://docs.github.com/en/actions/how-tos/deploy/deploy-to-third-party-platforms/sign-xcode-applications)、[Compose 的 macOS 签名与商店分发](https://github.com/JetBrains/compose-multiplatform/blob/master/tutorials/Signing_and_notarization_on_macOS/README.md)、[Apple 归档导出文件](https://help.apple.com/xcode/mac/current/en.lproj/deva1f2ab5a2.html)。现有商店适配与发布前验收记录参见 [App Store 发布准备](appstore-preparation.md)。
