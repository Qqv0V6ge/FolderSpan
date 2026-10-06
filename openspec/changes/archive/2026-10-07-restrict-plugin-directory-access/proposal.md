## Why

现有插件文件权限允许访问端点内所有非敏感路径，恶意插件可以读取用户未选择的目录，复制入口还只检查写能力。需要将文件访问收紧到用户明确确认的目录规则，并支持运行时申请。

## What Changes

- **BREAKING**：`files.directories` 默认空白名单；规则只包含 `endpoint`、远端必填 `id` 和绝对目录 `pattern`。文件操作的读取和写入由全局 `files.read`、`files.write` 权限控制，目录规则只限定范围。
- 支持路径段内 `*` 与独立路径段 `**`，规则授予匹配目录及子树；用户可修改、逐项确认和撤销。
- 新增 `fs.requestAccess` 和 `fs.getAccess`，动态申请必须携带用途 reason，返回实际批准规则，拒绝返回 null。
- 文件调用、目录发现、菜单事件和复制任务使用当前授权；复制同时要求源读和目标写。
- 实际文件网关必须提供根约束安全操作；本地目录覆盖 Android、iOS、Web（JS/Wasm）和 Windows/macOS/Linux Desktop，并按平台使用安全句柄或虚拟对象身份。无安全适配的平台/远端失败关闭，不以字符串匹配替代文件系统边界。
- 同步 SDK、开发工具清单校验、示例、产品文档和文档站教程。

## Capabilities

### New Capabilities
- `plugin-directory-access`：目录规则、用户授权、动态申请、完整访问路径和平台能力边界。

### Modified Capabilities

无；现有插件规范仍在未归档的插件变更中，本变更增加独立能力规范并取代其宽泛文件授权行为。

## Impact

影响 `plugin` 清单、注册记录、宿主 API、SDK、打包工具及文件执行，共享应用授权界面、管理页和任务集成；不升级 API/包版本，不修改现有应用数据库。新增目录授权受现有认证注册记录保护。
