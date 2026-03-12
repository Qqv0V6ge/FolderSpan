## Context
当前仓库已有 `PluginWebViewScreen` 与桥接能力，但工具箱仍然是静态入口，没有插件安装、数据库索引、详情页与启停管理。用户已经提供了 ZIP 安装、最小数据库字段、显式权限语法以及长按菜单行为。

插件权限的语义也需要在本次中真正落地：
- `permissions`：安装即授予的必需权限
- `host_permissions`：安装即授予的外部网络 URL 前缀权限
- `optional_permissions`：默认不授予，命中时按需申请并持久化

## Goals / Non-Goals
- Goals:
  - 支持从 ZIP 包安装插件到 `getAppPath()/plugin/<pluginId>/`
  - 在数据库中持久化工具箱展示和运行所需的最小索引字段
  - 工具箱插件卡片支持长按菜单与详情页管理
  - 打开插件前对 manifest 与入口文件做最小一致性校验
  - 让 Plugin WebView 权限模型真正生效
- Non-Goals:
  - 不实现插件签名与哈希校验
  - 不实现复杂通配符权限语法
  - 不实现插件市场、远程下载与版本更新源

## Decisions
- ZIP 解压：
  - 复用用户现有 `FileSelector` 选择 ZIP 文件。
  - 使用 `Korlibs` ZIP 能力处理全平台解压。
- 插件目录：
  - 不修改 `PathUtils.getAppPath()` 语义，只在其下新增 `plugin` 子目录。
  - 每个插件固定安装到 `plugin/<pluginId>/`。
- 数据模型：
  - 使用一张 `ToolboxPlugin` 表，持久化 `pluginId`、`name`、`version`、`iconRelativePath`、`pluginPath`、`enabled`、`grantedOptionalPermissionsJson`、`installedAt`、`updatedAt`。
  - 其他静态信息（如 `description`、`entry`、`host_permissions`）运行时从 `manifest.json` 读取。
- 权限语法：
  - 网站权限是显式 URL 前缀，例如 `http://test.com/test/`
  - 文件权限是显式文件路径，例如 `/tmp/test/ddd`
  - 目录权限是以分隔符结尾的目录路径，例如 `/tmp/test/`
  - 第一版不支持任何通配符或 `/(all)` 语法
- 权限执行：
  - `path` / `file` bridge 调用需要命中已授予权限
  - `host_permissions` 同时影响 Kotlin 请求拦截与启动前脚本
  - `optional_permissions` 命中时弹窗授权，授权结果写入数据库
- 删除交互：
  - 删除动作由卡片长按菜单或详情页触发
  - 实际删除前使用 Snackbar 二次确认

## Risks / Trade-offs
- 数据库只保存最小字段，意味着打开详情页和启动前校验都需要重新读取 `manifest.json`；这是有意为之，用运行时文件作为真源。
- `host_permissions` 采用前缀匹配，简单可控，但不能表达复杂规则。
- Web 端即使能安装 ZIP，也不保证本地插件页具备与移动端/桌面端一致的运行能力；本次只保证安装和权限模型代码可编译。

## Migration Plan
- 新增 SQLDelight 表并依赖正常 schema 迁移。
- 老版本没有插件数据，不需要回填。

## Open Questions
- None.
