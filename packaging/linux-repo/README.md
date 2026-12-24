# Linux 自托管 APT / RPM 软件源（Pro 版）

自托管软件源面向 Debian / Ubuntu（APT）与 Fedora / RHEL / openSUSE（DNF / Zypper）终端用户，按渠道策略分发 **FolderSpan Pro** 的 `amd64` 与 `arm64` 原生包，支持系统级自动升级。

## 覆盖制品（`v2.0.0`）

- DEB (`amd64`)：`desktop-linux-x64-pro-com.folderspan_2.0.0_amd64.deb`
- DEB (`arm64`)：`desktop-linux-arm64-pro-com.folderspan_2.0.0_arm64.deb`
- RPM (`x86_64`)：`desktop-linux-x64-pro-com.folderspan-2.0.0-1.x86_64.rpm`
- RPM (`aarch64`)：`desktop-linux-arm64-pro-com.folderspan-2.0.0-1.aarch64.rpm`

## 生成静态仓库元数据

构建环境需安装 `dpkg-dev`、`apt-utils`、`createrepo_c` 与 `gpg`：

```bash
python3 packaging/linux-repo/generate_repo_metadata.py \
  --packages-dir /path/to/release-assets \
  --output-dir /path/to/public-repo \
  --base-url https://folderspan.com/linux-repo \
  --gpg-key <RELEASE_GPG_KEY_ID>
```

生成的 `apt/`、`rpm/` 目录、公钥 `folderspan-archive-keyring.asc` 及配置模板 `folderspan.sources` / `folderspan.repo` 可直接托管到静态对象存储、GitHub Pages 或 Cloudflare Pages。

## 用户端接入示例（上线静态源并发布 GPG 公钥后启用）

Debian / Ubuntu：
```bash
curl -fsSL https://folderspan.com/linux-repo/folderspan-archive-keyring.asc | sudo gpg --dearmor -o /usr/share/keyrings/folderspan-archive-keyring.gpg
curl -fsSL https://folderspan.com/linux-repo/folderspan.sources | sudo tee /etc/apt/sources.list.d/folderspan.sources
sudo apt update && sudo apt install folderspan
```

Fedora / RHEL：
```bash
sudo curl -fsSL https://folderspan.com/linux-repo/folderspan.repo -o /etc/yum.repos.d/folderspan.repo
sudo dnf install folderspan
```

> 说明：需提前准备专用的发布签名 GPG 密钥对（私钥仅存于离线介质或 CI Secret，严禁提交到仓库）；当前仅提供脚本与模板，尚未部署线上静态源域名路径。
