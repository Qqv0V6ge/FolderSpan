## MODIFIED Requirements

### Requirement: 异步调用与统一错误

私有 `folderspan` 模块向可信宿主 SDK 提供 `storage`、`fs`、`net`、`notify`、`alarms`、`ui`、`plugin` 与 `i18n` 命名空间。作者入口和包内业务模块 SHALL NOT 直接解析该模块；公开 SDK SHALL 在不削弱权限、限额和错误语义的前提下封装这些命名空间。

- 除 `ui.render`、`ui.toast`、`i18n.getLocale`、`i18n.getMessage` 与日志外，访问宿主资源的调用 SHALL 返回 Promise。同步 i18n 调用失败时 MUST 抛出带相同 `code` 与 `message` 的错误，不以 Promise 返回。
- 调用失败时，Promise SHALL 以带 `code` 与 `message` 的错误对象拒绝。`code` 取值为：`permission_denied`、`not_found`、`invalid_argument`、`conflict`、`not_connected`、`unsupported`、`resource_exhausted`、`io_error`、`network_error`、`timeout`、`cancelled`。
- 宿主 SHALL 在插件实例被终止时取消该实例所有在途调用。

#### Scenario: 调用失败返回错误码
- **WHEN** 插件读取一个不存在的文件
- **THEN** Promise 以 `code === "not_found"` 的错误拒绝

## ADDED Requirements

### Requirement: 插件语言桥接与事件

私有 `folderspan.i18n` SHALL 向可信宿主 SDK 提供同步 `getLocale(): string` 和 `getMessage(key: string): string | null`。getMessage SHALL 按插件语言回退契约查找自身已验证包中的消息，缺少键返回 null，空字符串保持为空；非法键 SHALL 同步抛出 `invalid_argument`。公开 SDK SHALL 封装消息参数替换和最终原键兜底，作者 SHALL 不直接导入私有桥接。

宿主 SHALL 在启动前设置语言，并向运行实例投递 `localeChanged` 事件，其结构为 `{ type: "localeChanged", language: string }`；事件投递前同步读取 MUST 已返回新语言。此能力 MUST 不要求新增权限，不读取操作系统文件、浏览器语言或网络资源；各平台及 Worker SHALL 提供相同可观察语义。

#### Scenario: 同步桥接可用于构建
- **WHEN** 可信 SDK 在 Widget 构建中读取当前语言和消息
- **THEN** 两个调用立即返回字符串或 null，没有异步主线程请求，并且仅访问当前插件包

#### Scenario: 后台语言变更事件
- **WHEN** 无打开页面的运行实例收到语言变更事件
- **THEN** `getLocale()` 返回 event.language，getMessage 按新语言查找

#### Scenario: 缺少消息与空消息
- **WHEN** 请求不存在的键和存在但为空的键
- **THEN** 桥接分别返回 null 和空字符串，SDK 可以明确区分两种情况
