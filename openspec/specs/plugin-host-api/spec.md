## Purpose

定义可信宿主 SDK 模块通过私有 `folderspan` 桥接调用的底层宿主接口：键值存储、文件、网络、通知、闹钟、定时器与日志，以及它们的错误码和配额。插件作者通过 `@folderspan/sdk` 使用对应公开能力；所有平台上的底层接口形态与错误语义一致。

## Requirements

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

### Requirement: 键值存储

授予 `storage` 后，插件 SHALL 能使用 `storage.get(key)`、`set(key, value)`、`remove(key)`、`keys()` 与 `clear()` 读写私有键值数据。

- 值 MUST 是可 JSON 序列化的数据。
- 单个值序列化后不超过 1 MiB，每个插件当前账号或匿名空间可见 KV 总量不超过 5 MiB，超出时 `set` 以 `resource_exhausted` 失败。
- 数据 SHALL 按插件和账号隔离，并在应用重启与实例重启后保留；未登录使用独立匿名空间，匿名数据不在登录时迁移，后续账号切换不得共享其他账号内容。
- 所有正式安装插件 KV SHALL 默认自动双向同步同账号数据，不要求新增 SDK 方法、清单字段或 `network` 权限。开发项目和插件私有文件 SHALL 不参与 KV 同步。
- 完整同步记录超过服务器 64 KiB 上限的值 SHALL 仍可本地保存，不上传、不被云端旧值覆盖；本地容量与云端同步容量 SHALL 分别判断。
- `set`、`remove` 和 `clear` 的 Promise 完成 SHALL 表示本地修改已被接受，不代表磁盘提交或服务器上传已完成。网络或服务器额度失败 SHALL 不回滚已接受的本地修改、不使本地存储调用因网络失败而拒绝。
- `keys()` SHALL 只返回当前空间可见键，不包含内部账号、同步状态或删除标记。远端有效更新 SHALL 对运行中实例的后续存储调用可见，本机待处理修改 SHALL 不被覆盖。

#### Scenario: 数据跨重启保留
- **WHEN** 插件执行 `storage.set("count", 3)`，之后应用重启
- **THEN** 插件在同一账号或匿名空间再次调用 `storage.get("count")` 得到 `3`

#### Scenario: 超出配额
- **WHEN** 插件写入使当前空间可见 KV 总量超过 5 MiB 的数据
- **THEN** `set` 以 `resource_exhausted` 失败，已有数据不变

#### Scenario: 离线调用保持可用
- **WHEN** 网络不可用，插件写入一个满足本地容量的 JSON 值
- **THEN** 本地 Promise 完成且后续读取取得该值，服务器上传等待网络恢复

#### Scenario: 大值仅在本地保存
- **WHEN** 插件写入符合 1 MiB 单值及 5 MiB 空间容量、但完整同步记录超过 64 KiB 的值
- **THEN** 本地写入成功并可读，服务器旧值不会覆盖该值，也不会将本地成功声称为服务器同步成功

#### Scenario: 当前账号的可见键
- **WHEN** 用户从账号 A 切换到 B，B 也保存了该插件数据
- **THEN** `get`、`keys`、`remove` 和 `clear` 只作用于 B 的空间，不暴露 A 的数据或任何内部同步记录

#### Scenario: 远端更新对当前实例可见
- **WHEN** 宿主同步应用一个本机没有待处理修改的远端键，插件实例仍在运行
- **THEN** 实例下次存储调用读到更新，之后提交其他本地键不会把该更新覆盖为旧缓存

### Requirement: 文件接口

在 `files.read` 下，插件 SHALL 能使用：
- `fs.list(ref)`：返回名称、路径、是否目录、大小、修改时间与 MIME 类型；
- `fs.stat(ref)`；
- `fs.readText(ref, {offset, length})` 与 `fs.readBytes(ref, {offset, length})`，单次最多返回 1 MiB。

在 `files.write` 下，插件 SHALL 能使用：
- `fs.writeText` 与 `fs.writeBytes`，支持覆盖或追加，单次最多 512 KiB，可选的期望大小与修改时间用于并发冲突检测；
- `fs.mkdir`、`fs.rename`、`fs.delete`；
- `fs.copy(sources, targetDir, {conflict})` 与 `fs.move(sources, targetDir, {conflict})`。

约束：
- 路径边界遵循插件权限规范。
- 复制与移动 SHALL 作为任务进入应用任务列表，可暂停与取消。它们返回任务 id，并在任务结束时以成功、跳过与失败的计数完成。
- 读取超过单次上限的部分时，插件 SHALL 通过 `offset` 分段读取。

#### Scenario: 分段读取大文件
- **WHEN** 插件以 `offset = 0, length = 1048576` 读取一个 3 MiB 的文件
- **THEN** 返回前 1 MiB 数据与文件总大小，并标记仍有剩余

#### Scenario: 写入冲突
- **WHEN** 插件携带期望修改时间写入，而文件在此期间已被修改
- **THEN** 写入以 `conflict` 失败，文件内容不变

#### Scenario: 复制进入任务列表
- **WHEN** 插件调用 `fs.copy` 复制一个目录
- **THEN** 应用任务列表出现该复制任务，用户可以取消，插件在任务结束时得到结果

### Requirement: 网络请求

授予 `network` 后，插件 SHALL 能通过 `net.fetch(url, {method, headers, body, timeoutMs})` 发起 HTTPS 请求，并得到状态码、响应头与响应体（文本或字节）。

- 请求 SHALL 使用独立的网络客户端，不附带应用的登录凭据、设备密钥、Cookie 或代理之外的任何应用身份信息。
- 响应体上限为 4 MiB，默认超时 30 s、最长 60 s，每个插件最多 4 个并发请求。超限分别以 `resource_exhausted` 或 `timeout` 失败。
- 在 Web 上，请求受浏览器跨域策略约束，跨域被拒绝时以 `network_error` 失败。

#### Scenario: 成功请求
- **WHEN** 插件请求白名单内的 HTTPS 地址，服务器返回 200 与 JSON 文本
- **THEN** 插件得到状态码 200 与响应文本

#### Scenario: 不携带应用凭据
- **WHEN** 插件向任意白名单主机发起请求
- **THEN** 请求中不包含应用账号令牌、设备访问密钥或应用 Cookie

### Requirement: 本地通知

授予 `notifications` 后，插件 SHALL 能通过 `notify.show({id, title, body, data})` 显示或更新本地系统通知，通过 `notify.cancel(id)` 移除。

- 通知标题 SHALL 显示插件名称以示来源。
- 每个插件每分钟最多 10 条，超出时以 `resource_exhausted` 失败。
- 用户点击通知时，系统 SHALL 启动或唤醒该插件，并投递包含通知 `id` 与 `data` 的 `notificationClick` 事件。

#### Scenario: 点击插件通知
- **WHEN** 用户点击某插件发出的通知
- **THEN** 该插件收到带相同 `id` 与 `data` 的点击事件

### Requirement: 持久化闹钟

授予 `alarms` 后，插件 SHALL 能通过 `alarms.set(name, {at | delayMs, periodMinutes})` 设置单次或周期闹钟，并使用 `alarms.clear(name)` 与 `alarms.list()`。

- 周期不少于 1 分钟，每个插件最多 16 个闹钟。
- 闹钟 SHALL 持久化，并在应用进程运行期间到点触发 `alarm` 事件，必要时启动插件实例。
- 应用未运行期间错过的闹钟，SHALL 在应用下次启动后补触发一次，不逐次补发。
- 插件停用或卸载后，其闹钟不再触发。

#### Scenario: 到点触发
- **WHEN** 插件设置 1 分钟后触发的闹钟，应用保持运行
- **THEN** 约 1 分钟后插件收到对应名称的 `alarm` 事件

#### Scenario: 错过的周期闹钟只补一次
- **WHEN** 每 5 分钟一次的闹钟在应用关闭的 1 小时内错过了 12 次
- **THEN** 应用启动后插件只收到一次该闹钟事件，之后按周期继续

### Requirement: 定时器与日志

系统 SHALL 提供 `setTimeout`、`setInterval` 及对应的清除函数：
- 最小间隔 10 ms，每个实例最多 64 个活动定时器；
- 定时器只在实例存活期间有效，不持久化。

系统 SHALL 提供 `console.log/info/warn/error`：
- 输出记录到该插件的日志，每个插件保留最近 500 条，单条截断到 4 KiB；
- 日志供插件管理页查看。

#### Scenario: 日志可查看
- **WHEN** 插件执行 `console.warn("slow")`
- **THEN** 插件详情的日志中出现一条 warn 级别的 `slow` 记录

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

### Requirement: 视频预览的异步宿主调用

公开 `@folderspan/sdk` SHALL 提供 `ui.openVideoPreview(ref: FileRef): Promise<void>`，参数仅含现有文件引用的 `endpoint` 与 `path`。可信宿主在目标已授权且播放器界面已挂载后解析 Promise，不返回媒体地址、文件句柄或播放数据。完成不代表首帧成功、解码成功或播放结束，挂载后的播放错误由预览界面呈现。

#### Scenario: 只确认界面打开

- **WHEN** 插件在有效前台操作中请求授权的本地视频，宿主已打开预览界面但尚未解码第一帧
- **THEN** Promise 以无返回数据的形式完成，播放成功不被提前记录

#### Scenario: 区分引用、授权、文件和宿主失败

- **WHEN** 同一接口分别收到非法引用、未经授权的引用、授权范围内找不到的文件、无安全预览能力的宿主、或在界面打开前因生命周期取消的请求
- **THEN** 调用分别以 `invalid_argument`、`permission_denied`、`not_found`、`unsupported` 或 `cancelled` 拒绝，且不打开外部应用或返回媒体信息
