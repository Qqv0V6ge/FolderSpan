## Why

插件目前只能获得页面上下文中的语言码，没有统一翻译能力；安装确认、插件管理、工具箱入口和文件动作仍直接显示清单原文。让每个插件包携带独立的 `i18n/` 语言目录，可以使宿主文案、插件页面和后台消息跟随 FolderSpan 的应用语言设置，并保留缺失翻译时的可用性。

## What Changes

- 在插件项目和包根目录支持可选 `i18n/<locale>.json`，采用扁平字符串字典；配置和清单支持可选 `i18n.defaultLocale`，未指定时为 `en`。
- 提供公开 SDK `i18n.locale`、同步 `i18n.t(key, params?)` 和 `localeChanged` 事件，支持命名参数替换、确定的语言/逐键回退及后台使用。
- 使用 `AppLanguageController` 已解析的完整语言标签，初始化时注入、切换时更新；自动重建打开的 Widget 页面并保留状态。
- 约定宿主文案键 `plugin.name`、`plugin.description`、`pages.<id>.title`、`actions.<id>.title`；宿主在执行作者代码前读取语言资源，缺少翻译时保留清单字符串。
- 自动校验并打包语言目录，覆盖签名、三种正式包模式和开发 revision；语言文件保存时沿用现有状态恢复式重载。
- 创建器生成中英文语言文件与翻译示例，同步 SDK 类型、宿主受管模块产物、测试和插件教程。
- 无语言目录的插件继续使用清单原文；不改动插件身份、权限、存储内容或 `.fsplugin` 封套格式，不增加翻译依赖和历史 ABI 加载路径。

## Capabilities

### New Capabilities

- `plugin-i18n`：语言目录、语言匹配和逐键回退、宿主文案约定、同步翻译与参数、运行时语言更新和实例隔离。

### Modified Capabilities

- `plugin-package`：可选 i18n 清单配置，以及执行前语言资源校验。
- `plugin-host-api`：面向可信 SDK 的同步语言读取/消息查找桥接与语言变更事件。
- `plugin-toolbox-pages`：工具箱入口、页面标题和插件排序名称使用当前语言的展示文案。
- `plugin-file-actions`：文件动作标题与来源名称本地化，保持稳定 id 和匹配条件。
- `plugin-developer-tooling`：项目模板、单一配置、语言目录自动打包及开发校验。
- `plugin-widget-sdk`：页面语言使用应用完整标签，语言变更触发保持状态的重建。

## Impact

- 插件模块：清单/包读取、注册记录展示元数据、宿主桥接、运行时管理器、QuickJS 和 Web Worker，以及 SDK 和工具的生成/测试入口。
- 共享应用：语言状态与正式/开发运行时装配、安装确认、管理/开发列表、工具箱、页面标题、文件菜单、目录授权中的插件来源名称及通知来源名称。
- 规范：新增一项能力及六项现有能力增量；不修改应用语言选择范围。
- 文档：实施时更新配置、宿主 API、Widget、开发与打包教程及双语示例；维护本仓库 Markdown 索引。
- 发布：按相关 Git 发布 tag 分别判断应用、SDK、工具和包契约；重新生成当前受管 SDK ABI，不自动提升包格式/API/npm 版本，不引入历史 ABI 或数据迁移。
