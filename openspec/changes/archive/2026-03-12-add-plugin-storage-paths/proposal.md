# Change: Add plugin storage paths and quota

## Why
当前插件只有安装目录，没有明确的插件数据目录和缓存目录约定。插件也缺少专用 API 获取这些路径，运行时写入没有统一的空间限制，容易导致实现分散和宿主不可控。

## What Changes
- 为插件新增专用路径 API：`getPluginDataPath()`、`getPluginCachePath()`
- 约定插件持久数据目录为 `plugin/<id>/data`，缓存目录为 `plugin/<id>/cache`
- 将插件默认本地访问范围收敛到自身 `data` / `cache` 目录
- 对插件自身 `data + cache` 的总占用增加 `50MB` 配额限制

## Impact
- Affected specs: `manage-toolbox-plugins`
- Affected code: `composeApp/src/commonMain/.../pluginwebview/`, `composeApp/src/commonMain/.../ui/state/main/ToolboxPluginState.kt`
