# IzzyOnDroid 上架准备（Android · 开源普通版 `no-pro`）

IzzyOnDroid 是主流开源 Android 应用商店，要求项目源码公开且分发包不含专有/追踪模块，因此按渠道策略发布 **普通版（`no-pro`，自有代码 Apache-2.0）**。

与 F-Droid 主仓库不同，IzzyOnDroid **直接抓取 GitHub Release 中已签名的普通版 APK**，无需 F-Droid 从零编译，审核周期短，可作为开源 Android 渠道的优先落地点。

## 关联文件

- 提交模板：[com.folderspan.yml](com.folderspan.yml)
- 共享 Fastlane 元数据：[../fastlane/metadata/android/](../fastlane/metadata/android/en-US/title.txt)（含 `en-US`、`zh-CN` 标题、简介、完整描述与 `changelogs/33557541.txt`）

## 提交前核对清单

1. **Fastlane 目录位置**：IzzyOnDroid 自动抓取仓库根目录的 `fastlane/metadata/android/`（需从 `FolderSpanPublic` 根目录提供，并补充 `images/icon.png` 及手机截图 `images/phoneScreenshots/*.png`）。当前已在 `packaging/fastlane/metadata/android/` 补齐文本与更新日志。
2. **Release APK 过滤规则**：在提交 Issue 时明确指定资产正则仅匹配普通版：
   - 通用包：`^android-no-pro-androidApp-universal-release\.apk$`（`v2.0.0` SHA-256：`6c749709c9bc73061b242848e35e356bf794fdb966606adf339b7d83381b020f`）
   - 或按 ABI 匹配 `arm64-v8a` / `armeabi-v7a` / `x86` / `x86_64` 的 `android-no-pro-androidApp-*-release.apk`。
3. **无专有依赖/追踪器核对**：确认 `no-pro` APK 不含 Google Play Services、Firebase、闭源广告/统计 SDK，也不含 `proMain` / `plugin` 私有模块。
4. **提审入口**：在 [IzzyOnDroid Repo Issues](https://gitlab.com/IzzyOnDroid/repo/-/issues) 按「New App」模板提交，并附上 `com.folderspan.yml` 中的字段与 APK 过滤正则。
