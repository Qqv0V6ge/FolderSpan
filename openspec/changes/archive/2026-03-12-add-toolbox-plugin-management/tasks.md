## 1. Implementation
- [x] 1.1 新增 `ToolboxPlugin` SQLDelight 表、查询与数据库接线
- [x] 1.2 新增插件安装/解压/manifest 解析/目录解析能力
- [x] 1.3 新增插件状态层，负责加载、安装、启停、删除与运行前校验
- [x] 1.4 改造 `ToolboxScreen`，增加安装入口、数据库驱动的插件卡片与长按菜单
- [x] 1.5 新增插件详情页，并支持启动/关闭与删除
- [x] 1.6 接入 `permissions` / `host_permissions` / `optional_permissions` 权限校验与授权持久化
- [x] 1.7 修改 Plugin WebView 网络拦截与脚本注入，支持显式 `host_permissions` 白名单
- [x] 1.8 补充测试与必要文档同步

## 2. Validation
- [x] 2.1 安装一个 ZIP 插件并确认工具箱显示名称和图标
- [x] 2.2 启动插件前校验 manifest 与入口文件存在
- [x] 2.3 长按卡片执行启停、详情、删除并确认 Snackbar 二次确认生效
- [x] 2.4 验证显式网站、文件和目录权限匹配行为
