# Homebrew Cask 分发（macOS · Pro 版）

Homebrew Cask 属于通用 macOS 应用包管理器（支持闭源商业软件），按渠道策略发布 **FolderSpan Pro**。

## 配方说明

- 配方文件：[Casks/folderspan.rb](Casks/folderspan.rb)
- 架构支持：同时覆盖 Apple Silicon (`arm64`) 与 Intel (`x64`)。
- 安装制品：直接使用已通过 Developer ID 签名并完成 Apple 公证的 `v2.0.0` Pro `.pkg`（避免引导式 `.dmg` 安装器无法静默执行的问题）。
- 卸载凭据：`pkgutil: "com.folderspan"`（来自实包 `FolderSpan-app.pkg/PackageInfo` 核验）。
- `zap` 清理目录：`~/Library/Application Support/FolderSpan` 与 `~/Library/Saved Application State/com.folderspan.savedState`（不触碰共享的 `com.apple.java.util.prefs.plist`）。

## 上架路径

### 1. 自有 Tap（立即可用，无知名度门槛）

创建公开仓库 `Qqv0V6ge/homebrew-tap`，将 `Casks/folderspan.rb` 放入该仓库的 `Casks/folderspan.rb`，用户即可安装：

```bash
brew tap qqv0v6ge/tap
brew install --cask qqv0v6ge/tap/folderspan
```

### 2. 官方 `Homebrew/homebrew-cask`（达标后提交 PR）

官方 `homebrew-cask` 要求满足 [Acceptable Casks](https://docs.brew.sh/Acceptable-Casks)（如 GitHub 仓库具备一定知名度指标、非预发布版本、签名公证有效）。提 PR 前在 macOS 执行：

```bash
brew audit --cask --new --online ./packaging/homebrew/Casks/folderspan.rb
brew style ./packaging/homebrew/Casks/folderspan.rb
brew install --cask ./packaging/homebrew/Casks/folderspan.rb
brew uninstall --cask folderspan
```

> 说明：本 Cask 在 Linux 主机上仅完成了元数据与校验和核对，尚未在 macOS 真机运行 `brew audit` / `brew install` 实测。
