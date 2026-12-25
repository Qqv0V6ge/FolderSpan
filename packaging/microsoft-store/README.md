# Microsoft Store 上架准备（Windows · Pro 版）

Microsoft Store 属于商业应用商店，按渠道策略发布 **FolderSpan Pro**。

## 两种上架路径对比

### 路径 A：原生 MSIX 上传（推荐，免自购 EV 代码签名证书）
- 由 Microsoft Store 在审核通过后统一代签，可解决当前 Windows 安装包无 Authenticode 签名导致的 SmartScreen 提示，并获得系统级自动更新与干净卸载。
- 使用 [AppxManifest.xml.template](AppxManifest.xml.template) 作为基线：
  1. 在 Partner Center 保留应用名称后，将 `PARTNER_CENTER_IDENTITY_NAME` 与 `PARTNER_CENTER_PUBLISHER` 替换为后台分配的精确值。
  2. 将 Windows Pro `createReleaseDistributable` 目录放入 `FolderSpan/`，从 `app/desktopApp/src/main/resources/packaging/icon-512.png` 生成 `Assets/` 下 `StoreLogo.png`（50×50）、`Square44x44Logo.png`、`Square150x150Logo.png`、`Wide310x150Logo.png`。
  3. 在 Windows SDK 环境执行 `makeappx pack /d <staging> /p FolderSpan-2.0.361-x64.msix`（ARM64 可同理生成 `arm64` MSIX 并合包 `.msixbundle`）。
  4. 提交审核时说明 `runFullTrust` 受限能力用途：桌面文件管理、局域网文件分享与用户选择的本地/外部磁盘读写。
  5. 实机验证 MSIX 虚拟化路径下 `APPDATA\FolderSpan` 数据目录、托盘和插件目录访问是否正常。

### 路径 B：Win32 传统安装包托管（最快接入现有 MSI）
- Partner Center 支持直接登记 GitHub Release 上的 `desktop-windows-x64-pro-FolderSpan-2.0.361.msi` 下载 URL 及静默参数 `/qn /norestart`。
- 参数与摘要见 [listing.en-US.json](listing.en-US.json) 与 [listing.zh-CN.json](listing.zh-CN.json)。
- 注意：传统 Win32 托管包由开发者自行承担代码签名（当前 `v2.0.0` MSI 尚未配置 Authenticode 签名）。

## 审核前置核对
- 隐私政策：软件功能隐私政策与账号服务隐私政策分别维护，已在清单中注明公开地址。
- 支付与会员说明：Microsoft Store 允许桌面传统 Win32/MSIX 应用使用自有外部结账体系（0% 分成），但需在商店描述中清晰标注应用内含 Pro 增值服务且本地文件管理无需登录。
- 当前状态：已完成中英文商店元数据与 MSIX 清单模板，尚未在 Partner Center 创建记录或执行 Windows 实机 MSIX 打包验收。
