# Change: add plugin preferences storage

## Why
当前插件只有文件/路径桥接能力，插件要保存设置时只能自己管理文件格式，读写成本高，也缺少一个宿主侧统一约束的 preferences 能力。

## What Changes
- 新增 `window.fileManager.preferences` 命名空间
- 为每个插件提供落在 `plugin/<pluginId>/data/preferences/` 下的私有 preferences 存储
- 首版支持 `string`、`boolean`、`long`、`double` 四种基础类型
- 支持精确读写、存在性判断、删除、清空、前缀枚举、前缀删除
- 存储继续受现有插件 `data + cache` 总配额约束

## Impact
- Affected specs: `manage-toolbox-plugins`
- Affected code: 插件 WebView bridge、插件存储实现、插件 API 文档与桥接测试
