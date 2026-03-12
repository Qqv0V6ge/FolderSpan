# Change: Add Toolbox plugin management

## Why
工具箱已经具备打开本地 Plugin WebView 页面的基础能力，但还缺少插件安装、持久化展示、权限控制与生命周期管理。当前用户无法从 ZIP 包安装插件，也无法在工具箱中对插件执行启停、详情查看和删除。

## What Changes
- 新增工具箱插件安装流程：选择 ZIP、解压到应用私有插件目录、解析 `manifest.json`、写入数据库
- 新增工具箱插件数据表与状态层，持久化工具箱展示与运行所需的最小字段
- 工具箱新增插件安装入口，并从数据库加载插件卡片
- 插件卡片支持长按菜单：启动/关闭、详情、删除；删除走 Snackbar 二次确认
- 新增插件详情页，支持查看关键信息与执行启动/关闭、删除
- 打开插件前重新读取 `manifest.json`，校验关键字段与入口文件存在性
- 为 `permissions`、`host_permissions`、`optional_permissions` 接入运行时权限控制
- 为 `host_permissions` 接入显式 URL 前缀白名单，允许按 manifest 声明放行外部网络请求

## Impact
- Affected specs: `manage-toolbox-plugins`, `plugin-webview-network-guard`
- Affected code: `composeApp/src/commonMain/.../ui/screen/main/`, `composeApp/src/commonMain/.../pluginwebview/`, `composeApp/src/commonMain/.../service/DriverFactory.kt`, `shared/src/commonMain/sqldelight/...`, common UI state and tests
