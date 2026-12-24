# Obtainium 导入配置（Android）

Obtainium 直接追踪 GitHub Release 并按设备 CPU 架构自动挑选对应 APK 完成更新，无需经第三方商店转签。

- **主推（Pro 版）**：[folderspan-pro.json](folderspan-pro.json) — 匹配 `^android-pro-androidApp-.*-release\.apk$`，启用 `autoApkFilterByArch` 自动选择 `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64` 或通用包。
- **开源普通版（可选）**：[folderspan-no-pro.json](folderspan-no-pro.json) — 匹配 `^android-no-pro-androidApp-.*-release\.apk$`。

> 注意：普通版与 Pro 版共用包名 `com.folderspan` 与正式签名，同一台设备仅能安装其中一个版本。
