## Why

插件工具页面目前无法主动发现设备、网络盘和分享的文件来源，只能通过文件动作事件获得 FileRef。新增独立 endpoint SDK，使插件可以发现来源、查询来源能力并取得可直接用于文件操作的入口引用。

## What Changes

- 新增 `@folderspan/sdk/endpoint` 独立入口及 `endpoint.<来源>.<操作>` 宿主方法，导出 `Endpoint.local/devices/shares/networks`，按来源提供专用对象和操作。
- 来源详情包含 endpoint id、类型、名称、可用状态、路径分隔符及结合插件授权后的文件能力。
- 列举当前可访问的设备（包括 Session/WebRTC）、已连接网络盘和有效远端分享，并按插件端点范围过滤。
- 本地与设备提供主目录、缓存目录、应用目录及书签；设备补充标准目录查询 RPC。分享提供共享条目，网络提供根目录。
- 各类入口返回 FileRef；已有 fs 文件条目补充 ref，保持目录浏览与读写接口衔接。
- 修正插件对反斜杠绝对路径的校验，使 SMB 根入口可以直接使用。
- 正式与开发插件共用授权检查，同步 SDK 测试和插件教程。

## Capabilities

### New Capabilities

- `plugin-endpoint-sdk`：独立 Endpoint SDK 的四类来源、专用对象、标准目录、书签、引用衔接和权限边界。

### Modified Capabilities

（无）

## Impact

- plugin 的宿主 API、运行时 prelude、TypeScript SDK、开发环境及测试。
- app/shared 的插件依赖注入；复用 core 的来源状态与现有连接，不建立新连接。
- core 分享根查询公开既有方法；设备路径服务与 Session RPC 增加按角色过滤的标准目录位置查询，包含 WebRTC 载体。
- 插件教程、SDK README 和 Markdown 路径索引。
- 新增 API，不修改已有 FileRef 格式或持久化格式，不新增依赖。
