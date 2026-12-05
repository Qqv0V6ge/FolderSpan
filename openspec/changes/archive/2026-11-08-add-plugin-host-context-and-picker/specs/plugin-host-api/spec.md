## MODIFIED Requirements

### Requirement: 异步调用与统一错误

私有 `folderspan` 模块向可信宿主 SDK 提供 `storage`、`fs`、`net`、`notify`、`alarms`、`ui`、`plugin`、`i18n`、`runtime` 与 `account` 命名空间。作者入口和包内业务模块 SHALL NOT 直接解析该模块；公开 SDK SHALL 在不削弱权限、限额和错误语义的前提下封装这些命名空间。

- 除 `ui.render`、`ui.toast`、`i18n.getLocale`、`i18n.getMessage` 与日志外，访问宿主资源的调用 SHALL 返回 Promise。同步 i18n 调用失败时 MUST 抛出带相同 `code` 与 `message` 的错误，不以 Promise 返回。
- 调用失败时，Promise SHALL 以带 `code` 与 `message` 的错误对象拒绝。`code` 取值为：`permission_denied`、`not_found`、`invalid_argument`、`conflict`、`not_connected`、`unsupported`、`resource_exhausted`、`io_error`、`network_error`、`timeout`、`cancelled`。
- 宿主 SHALL 在插件实例被终止时取消该实例所有在途调用。

#### Scenario: 调用失败返回错误码
- **WHEN** 插件读取一个不存在的文件
- **THEN** Promise 以 `code === "not_found"` 的错误拒绝

#### Scenario: 新宿主查询通过公开 SDK
- **WHEN** 作者从 @folderspan/sdk 调用 runtime.getInfo 或 account.getCurrentUser
- **THEN** 经可信 SDK 异步桥接处理，权限与失败原因保持为现有结构，不允许作者直接导入私有 folderspan
