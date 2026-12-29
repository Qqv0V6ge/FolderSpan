# MCP HTTP 服务

FolderSpan 内置 MCP（Model Context Protocol）服务。受信任的客户端凭令牌调用业务工具，无需打开对应功能页面。服务入口位于“工具箱 → MCP”（`mcp.manage`），默认关闭。启用后默认只监听本机。

| 运行环境 | 可接收新请求的条件 | 停止接收新请求的时机 |
| --- | --- | --- |
| 桌面端 | 应用正在运行并已启用 MCP，主窗口可隐藏到系统托盘 | 关闭服务或退出应用 |
| Android、iOS | 应用在前台并已启用 MCP | Android 收到 `ON_STOP` 或 iOS 进入后台时停止监听，返回前台按最新设置恢复 |
| 已连接 Rust Headless 的 Web | 已登录的 Web 客户端请求宿主监听，客户端负责处理 MCP 业务 | 会话退出或租约失效后释放所属监听器。单独启动宿主不创建 MCP 会话 |
| 独立 JS / Wasm | 不支持入站 MCP | 浏览器不会自行绑定监听端口 |

`12043` 仅供 Headless Runtime 的 Web UI 管理服务使用，Desktop、Android、iOS 不启动该服务；MCP 仍使用原有默认端口 `52137`，设备 TLS 仍为 `12040`。见 [Web UI 与无界面运行时](web-ui.md)。

## 启用与访问

1. 在 MCP 管理页设置监听端口（默认 `52137`）。
2. 创建 Token 并选择最小必要 Scope。完整 Token 仅在创建或轮换后显示一次。
3. 启用服务，复制管理页展示的本机 URL（`127.0.0.1` / `localhost`）。
4. 只有需要同一网络中的其他设备连接时，才打开「允许局域网连接」。

服务只实现 MCP Streamable HTTP，不提供 stdio 或 WebSocket 传输。一个公共端口同时接受：

- 有状态端点：`https://127.0.0.1:52137/mcp` 或 `http://127.0.0.1:52137/mcp`
- 无状态端点：`https://127.0.0.1:52137/mcp/stateless` 或 `http://127.0.0.1:52137/mcp/stateless`

打开局域网后，管理页还会列出网卡 IP 对应的 HTTPS 地址。关闭局域网访问会撤下这些地址，重新连接时请重新初始化会话。

所有请求必须带有：

```http
Authorization: Bearer fmcp_<lookupId>_<secret>
Content-Type: application/json
```

例如：

```bash
curl \
  -H 'Authorization: Bearer fmcp_xxx_xxx' \
  -H 'Content-Type: application/json' \
  --data '{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"example","version":"1"}}}' \
  http://127.0.0.1:52137/mcp
```

有状态客户端应保存响应中的 `Mcp-Session-Id`，后续 POST、GET/SSE 和 DELETE 请求均携带该请求头，并在初始化成功后发送 `notifications/initialized`。会话空闲 30 分钟过期，每个 Token 最多同时拥有 32 个会话。无状态端点仅接受 POST，不创建会话。

## HTTPS 与明文 HTTP

HTTPS 使用 FolderSpan 设备自签名证书。首次连接前应从 MCP 管理页复制 SHA-256 指纹并在客户端固定或人工核验；不应在生产自动化中无条件关闭证书校验。

本机 loopback（`127.0.0.1` / `localhost` / `::1`）可以同时使用 HTTPS 与明文 HTTP。打开「允许局域网连接」后，局域网只接受 HTTPS，管理页也只广告 `https://<lan-ip>` 端点，不会在局域网上以明文传输 Token、路径或文件内容。停用或轮换 Token 会立即阻止后续请求。

Android 17（API 37）及以上在打开「允许局域网连接」时会请求“本地网络”权限；iOS 首次访问局域网时会显示系统本地网络权限提示。仅本机监听不需要该权限。拒绝权限后需到系统设置重新授权。

## Token Scope

| Scope | 能力 |
| --- | --- |
| `bookmarks.read` / `bookmarks.write` | 按 Local、Share、Device、Network 实例读取或修改书签 |
| `favorites.read` / `favorites.write` | 列表、添加、移除和置顶收藏。添加和移除另需 `files.read`，置顶不需要 |
| `recents.read` / `recents.write` | 列表、删除或清空最近记录 |
| `tasks.read` / `tasks.control` | 查看任务，暂停、继续、取消或删除任务 |
| `devices.read` / `devices.connect` | 查看已发现的在线设备、发起连接（官方房间的 P2P 设备仅限 Pro） |
| `networks.read` / `networks.connect` | 查看网络源并在根目录探测成功后连接 |
| `sync.read` / `sync.run` | 查看同步任务并手动执行空闲任务 |
| `files.read` / `files.write` / `files.share` | 列表、元数据、范围读取、直接写入、创建目录、重命名、复制、移动、删除和分享。可写链路分享（`folderspan_files_share_link` 的 `allowUpload=true`）属于 mutation，除 `files.share` + `files.read` 外还需要 `files.write`，并且宿主必须已打开网页上传 |

管理页提供「仅查看」「查看并操作」「管理与分享」三个预设。最高预设固定为上表的 17 项，扩展权限单独选择。`tools/list` 只返回 Token 可见的工具，`tools/call` 会再次校验 Scope。

### v2.1 预览版的资源规则

每个客户端使用单独的令牌。权限类别限制工具入口，资源规则限制每次调用的动作、对象和期限。具有 `capabilities.read` 权限的客户端可调用 `folderspan_capabilities_list` 查询可见工具、动作、前置条件和可能需要的确认。列表仅用于发现能力，执行时仍需按实际来源、目标和接收方复核。

- **资源**　文件使用来源类型、来源 ID 和目录绝对路径。本机来源 ID 为空，其他来源使用稳定 ID。设备、任务等资源按固定 ID 绑定。分享时指定接收设备 ID 或 `link`。
- **预授权**　多个匹配规则中，禁止优先于每次询问，每次询问优先于自动执行。规则未命中不自动放行。目录列举与读取文件内容分开授权。受保护路径、端点拒绝和缺少必需权限不能靠审批放行。
- **确认**　`approval_required` 表示本次操作尚未执行。没有接续入口时不要自动重试，也不能报告成功。原有设备信任、同步预览和插件授权由各自业务确认。首次镜像的旧运行接口仍返回 `invalid_state`。
- **升级**　旧令牌保留已保存的原权限，不自动获得扩展工具。用户主动迁移并保存后按规则授权，不恢复旧版无限定范围。轮换后旧值失效。已发送的副本无法追回，仍在运行的分享须单独停止。
- **数据去向**　令牌标识、密钥哈希、授权规则、有效期和使用时间由运行端本地保存。客户端能接收获准的路径、文件内容、设备信息和操作结果，并可能转交其模型服务商。文件传输还会涉及用户指定的设备、存储服务或分享接收方。

引导页、联网功能解锁提示和“关于软件”按语言打开 `/legal/software-user-agreement` 与 `/legal/software-privacy-policy`，英文增加 `/en` 前缀。v2.1 软件协议预览稿和本机同意版本均为 `2.1`。账号登录与注册使用独立的 `/legal/user-agreement` 和 `/legal/privacy-policy`（账号协议版本 `2.0`）。`HomeNavigatorTest` 覆盖旧软件同意记录的重新确认，`WelcomeAgreementScreenTest` 核对语言链接和授权告知，`McpTokenRepositoryTest` 验证令牌迁移保留原授权。

### 升级验证与安全回退

旧令牌只保留已经授予的权限。启用资源限制或有效期后，应用在一次本地事务内给令牌哈希的存储值和权限名称加上 `mcp1:` 标记。密钥仍只保留哈希，令牌本身的输入格式不变。旧版无法用原来的校验方式认证这类令牌，也不会把带标记的权限名当成旧权限。迁移、修改权限、轮换和停用再启用都需要保留这条边界。策略丢失或无法解析时停用该令牌，不能恢复成不受限制的旧授权。

| 隔离数据 | 升级后 | 使用旧读取逻辑检查 |
| --- | --- | --- |
| 仅含 `files.read`、`bookmarks.read` 的旧令牌 | 保留 2 项，初始代次为 0，重复迁移保持原内容 | 未转成受限策略的旧令牌继续沿用原权限 |
| 已转为指定设备、动作或目录的令牌 | 当前代次和范围生效 | 旧哈希校验失败，旧权限表不产生可用授权 |
| 未决操作和首次同步预览 | 进程重启时将 `pending_approval`、`pending_business` 标记为 `expired`，旧请求标识无法重新触发执行 | 不导出继续执行所需的凭据或回调 |
| 普通同步与受限同步 | 旧任务保留原定义。受限任务把本机委托和定义一起存储，重启时复核主体、代次、计划与目录 | 旧版只解析普通任务，逐项跳过带 `mcp1:` 前缀的任务。一次性确认不能保存为定时委托 |
| 普通下载与未交付的受限下载 | 受限下载的实际阶段保存在 `mcp_lease` 中。中断的传输等待恢复，写入回执不明时先核实原目标 | 普通任务按原状态读取。未交付的受限行在旧状态列呈现 `Cancelled`，且无历史序号，不能启动、重试或进入历史清理 |

隔离验证使用开发仓 `3165a7203` 和公开仓 `b459593` 的旧表定义以及虚构数据，分别在本机 SQLite 3.54.1 中执行主库 `3.sqm`、`4.sqm` 和重复的 `3.sqm`，下载库执行 `1.sqm`。序列化后重新打开数据副本，两仓均保留原有 2 项权限，能识别两种未决记录。原下载仍为 `WaitingToStart`，受限下载按旧字段读取为 `Cancelled`，新字段保留 `Paused`，旧清理查询返回 0 行，数据库完整性检查通过。该检查覆盖表结构和读写逻辑，未使用真实凭据或原用户数据库，也不代表所有平台都允许旧程序直接打开新版数据库。

可用 `McpTokenRepositoryTest`、`McpApprovalRecoveryTest`、`McpSyncDelegationTest`、`SyncStateExecutionJvmTest` 和 `UrlDownloadRecordStoreTest` 复核令牌、重启、业务预览、计划与下载的边界。

回退只在隔离副本中演练。先停止 MCP 监听，拒绝未决请求，停用受限令牌和自动启动项，暂停受限同步与下载。Web 端应核实宿主已撤销租约或租约已到期，并单独检查仍有效的分享。退出应用后一起备份主库、下载库、同步定义、运行记录和校验暂存数据。优先恢复升级前同一时间点的完整副本，单独核对升级后已经交付的文件。

如果旧版驱动拒绝打开新版库、缺少一致备份、原目标无法核实或仍可能执行未获授权的操作，保持相关服务和计划停用，回到匹配的新版恢复数据。禁止手改数据库版本、删除权限标记或把受限任务改成普通任务。恢复后先检查待核实的交付、未决预览和授权范围，再决定是否继续。

## 工具清单

### 既有令牌的兼容基线

在上表 17 项权限全部开启时，普通版公布 34 个旧工具，原生 P2P 构建额外公布 2 个。下表省略统一的 `folderspan_` 前缀。入口标识对应工作区 `test-routes/FolderSpan/routes.json`，用于对照操作结果。各行适用于上文支持 MCP 的环境，实际读写仍取决于运行端的能力。

| 入口 | 工具名（不含前缀） | 所需权限 | 操作对象与确认条件 | 回归测试 |
| --- | --- | --- | --- | --- |
| `bookmark.manage` | `bookmarks_list`、`bookmarks_create`、`bookmarks_update`、`bookmarks_delete` | 查询用 `bookmarks.read`，修改用 `bookmarks.write` | 限定来源实例的书签 | `McpCatalogFacadeTest` |
| `file.favorites` | `favorites_list`、`favorites_add`、`favorites_remove`、`favorites_pin` | 查询用 `favorites.read`，修改用 `favorites.write` | 增删需 `files.read` 解析当前文件，置顶按记录 ID | `McpFavoritesWriteScopeTest` |
| `file.recent` | `recents_list`、`recents_delete`、`recents_clear` | 查询用 `recents.read`，删除用 `recents.write` | 操作访问记录，保留源文件 | `McpCatalogFacadeTest` |
| `task.list`、`task.result` | `tasks_list`、`tasks_get`、`tasks_pause`、`tasks_resume`、`tasks_cancel`、`tasks_delete` | 查询用 `tasks.read`，控制用 `tasks.control` | 文件任务 ID，终态方可删除，清理失败保留记录 | `McpSecurityAndAutomationTest` |
| `device.manage` | `devices_list`、`device_connect` | `devices.read`、`devices.connect` 分别控制列表和连接 | 已发现的在线设备，沿用证书和对端审批 | `OrdinaryDeviceToolsTest` |
| `webrtc.room-devices` | `p2p_devices_list`、`p2p_device_connect` | 同上 | 仅 Pro 官方房间内的在线设备，连接仍须对端批准 | `P2pMcpTest` |
| `network.manage` | `networks_list`、`network_connect` | `networks.read`、`networks.connect` 分别控制列表和连接 | 已配置网络位置 ID，先核实根目录可访问 | `McpCatalogFacadeTest` |
| `sync.manage`、`sync.run-preview` | `sync_list`、`sync_run` | 查询用 `sync.read`，手动运行用 `sync.run` | 现有同步任务 ID，执行设备、条件及预览确认见下文 | `SyncStateExecutionJvmTest` |
| `app.home` | `files_list`、`file_info`、`file_read` | `files.read` | 指定端点和绝对路径，受保护项不可读取 | `FileEndpointGatewayTest` |
| `app.home`、`file.editor` | `file_write`、`directory_create`、`file_rename` | `files.write` | 核对目标端写入及改名能力 | `McpFileWriteToolTest` |
| `file.copy-destination`、`task.list` | `files_copy`、`files_move`、`files_delete` | `files.write`，受限令牌复制和移动还需 `files.read` | 逐项检查源与目标，移动须先确认写入再删源 | `FileGatewayTransferCoordinatorTest`、`McpCapabilitiesTest` |
| `share.manage` | `files_share_link`、`files_share_device` | `files.share` 和 `files.read` | 上传另需 `files.write` 和宿主允许。设备分享限已连接目标 | `McpFileWriteToolTest` |

`McpLegacyToolSnapshotTest` 对照完整集合，再逐一移除各权限核对剩余可见工具。Pro 的旧调用名 `folderspan_webrtc_devices_list` 和 `folderspan_webrtc_device_connect` 分别指向对应的 P2P 工具，沿用相同权限，均不计入公布数量。

同步列表包含 `ownedByCurrentDevice`、`ownerDeviceName`、`mode` 和 `pendingState`。运行他机任务返回 `invalid_state` 且不改变状态。本机任务需要首次预览确认时返回 `invalid_state`，必须在应用中确认。运行条件不满足时接受为等待，条件恢复后执行。等待全局两个运行名额时返回排队状态。工具没有跳过确认或忽略条件的参数，待确认的删除仍遵守阈值。

同步 `mode` 为 `update`、`mirror`、`backup_then_clean` 或 `bidirectional`。`pendingState` 为 `none`、`waiting_conditions`、`preview_required` 或 `pending_deletions`；这些是执行设备的本机状态，他机任务不推断其确认或等待状态。需要预览确认优先于等待条件；已接受为条件等待时优先显示等待，恢复运行后再反映待删除事项。

HTTP 与 P2P 设备工具仅处理当前已经发现的在线设备，不主动扫描网段或管理房间。连接请求仍须由目标设备授权。

### v2.1 扩展对照

下面列出新增操作的验收范围。每个构建实际可用的工具以当前令牌调用 `tools/list` 的结果为准。扩展不会把新权限加入旧令牌。除注明的构建限制外，按各运行端的业务能力开放。预授权内可自动执行，超出预授权但允许申请时仅批准本次方案，业务必需的确认继续保留。

| 入口与动作 | 权限组和资源 | 平台、确认与验收场景 |
| --- | --- | --- |
| `mcp.manage`、`notification.center` 发现能力、跟踪操作 | `capabilities.read`、`operations.read`，限本令牌 | 通过两个端点重发同一请求，核对只有一个结果。拒绝或过期不执行 |
| `app.home` 搜索、统计、批量改名、压缩或解压 | `files.search`、`files.analyze`、`files.batch`、`files.archive`，核验实际读写范围 | 在支持格式的端点预览，目标变化时保留已有文件，拒绝越界归档条目 |
| `task.result` 诊断、批量重试 | `tasks.failures`、`tasks.retry`，限选定失败阶段 | 测试撤权后恢复与移动失败重试，禁止改用宿主权限 |
| `sync.edit`、`sync.run-detail` 建立定时同步、预览及追踪 | `sync.details`、`sync.manage`、`sync.preview`、`sync.history`、`sync.retry`，执行另需 `sync.run` | 仅在执行设备运行。验证条件等待、首次镜像确认、待删审批及重复调度 |
| `download.manager` 提交链接和控制队列 | `downloads.read`、`downloads.create`、`downloads.control`，核实来源与目标目录 | 支持交付的运行端验证稍后启动、同名冲突、离线恢复及最终写入 |
| `device.manage`、`device.permissions`、`device.messages` 管理设备及消息 | `devices.details`、`devices.disconnect`、`devices.roles`、`devices.permissions`、`devices.message`，限指定设备和目录 | 核实受信任设备身份，同名设备不继承授权，发送失败不改投 |
| `network.manage`、`network.edit` 管理、测试网络位置 | `networks.details`、`networks.manage`、`networks.test`，限指定连接 | 协议受平台限制。更改主机时重做授权，测试不持久化凭据 |
| `share.manage`、`share.history` 调整和停止分享 | `shares.read`、`shares.manage`、`shares.history`，核对分享与接收方 | 扩大访问范围时复核。验证只关闭所选链接，历史不含密钥 |
| `plugin.manage` 安装、升级、调用和诊断 | `plugins.read`、`plugins.logs`、`plugins.manage`、`plugins.permissions`、`plugins.invoke`，限插件版本及动作 | 仅含插件模块的构建。安装与新增权限要求用户同意，测试授权交集 |
| `settings.home`、`settings.file-sharing` 调整配置和服务 | `settings.read`、`settings.write`、`services.read`、`services.control`，限公开设置键及服务 | 验证端口冲突恢复和并发编辑，禁止 AI 修改 MCP 自身访问权限 |
| `account.profile`、`account.devices` 查看账号和管理设备 | `account.read`、`account.devices.read`、`account.devices.manage`，限当前账号 | 仅支持账号的构建。用户切换后旧请求不得继续，保留身份验证 |
| `settings.about`、`settings.cleanup` 诊断、更新检查和清理 | `maintenance.inspect`、`maintenance.cleanup`，限应用提供的分类 | 按预览核对清理对象，跳过被新任务占用的资源 |

### 设置读写和调用跟踪

- `folderspan_settings_list` 先按 `settings.read` 资源规则过滤再分页。传 `key` 给 `folderspan_settings_get` 可读取单项。结果包含 `value`、`version`、`type`、`constraints`、`writable`、`effective` 和 `restartRequired`。可写性描述设置项本身，是否有权修改另由调用者授权决定。
- `folderspan_settings_update` 要求同一键的 `settings.read` 和 `settings.write`，一次提交一个键。传入 `key`、原生类型的 `value`、前次读取的 `expectedVersion` 和本次操作的 `requestId`。重发原请求沿用标识，参数变化须换标识。更新后核对返回值和生效条件。已批准的异步操作完成后重新读取该键。
- 可用键由运行平台决定，涵盖 `appearance.*`、`files.grid`、`remoteOpen.confirm`、`devices.*`、`sharing.*` 与 `quickShare.*`。此处的星号只表示类别，规则中必须选择具体键。提供系统通知权限状态的平台仅支持读取 `notifications.permission`。不接受原始偏好键、密钥和 MCP 自身配置。两个分享端口须在 1024 至 65535 内且不能相同。启用互斥项前须单独关闭冲突项。
- `pending_approval` 表示有一项待办。用户从通知中心打开请求后，对照调用者、方案和截止时间选择「仅本次允许」或「拒绝」。在 `operations.read` 下用 `folderspan_operations_list` 或 `folderspan_operations_get`（`operationId`）跟踪本人操作。不能把批准或排队视作成功。
- MCP 管理页右上角「MCP 调用记录」提供按令牌、时间、状态及完整工具名查询的本机审计。只记录标识、动作、时间、状态及脱敏结果码，保留 30 天。清空审计不会取消任务、批准待办或释放重复请求保护。

回归检查包括 `McpSettingsToolsTest` 的类型、并发冲突、关联约束及越权请求，以及 `McpManageScreenTest` 的新旧令牌、审批和记录清理。

### 实际监听器和服务控制

在授权规则中按服务授予 `services.read`。设备监听为 `device`，链接与快速分享共用 `link-share`，MCP 自身 `mcp` 只读。使用 `folderspan_services_list` 或 `folderspan_services_get`（`id`）获取配置端口、实际端口、运行状态、监听范围、活跃请求、有效会话、影响是否可信和版本。

控制时分别对 `device.start`、`device.stop`、`device.restart`、`device.configure` 或对应的 `link-share.*` 具体操作授予 `services.control`。`folderspan_services_control` 接受 `id`、`action`、`requestId` 与 `expectedVersion`，仅 `configure` 需 `port`。监听范围沿用原服务支持的方式。MCP 不能通过此入口变更自身监听。

启动或重启共用分享监听器、影响活动会话或请求时，审阅本次方案后才能继续。操作版本过期返回 `conflict`，重新读取状态再决定。若 Web 宿主直传没有完成回执，返回 `impactKnown=false` 和 `host_delivery_unverified`，控制请求返回 `unsupported`，不主动断开。重新配置时先尝试绑定新端口，冲突时在原端口继续服务。用 `McpServiceToolsTest` 验证冲突、会话变化和自保护。

### 搜索和统计的请求约定

`folderspan_files_search` 需要 `files.search` 和 `files.read`，`folderspan_files_analyze` 需要 `files.analyze` 和 `files.read`。按规则授权时，起点与各条目都须允许相应动作和 `files.list`。指定 `content` 才检索正文，并额外检查 `files.read` 动作。两个工具均接收单个 `locator` 和以下可选条件，按交集匹配。

| 参数 | 行为 |
| --- | --- |
| `name`、`type`、`mimeType` | 名称按子串匹配。类型选 `file` 或 `directory`。MIME 按完整类型匹配。名称和 MIME 均忽略大小写 |
| `minSize`、`maxSize`、`updatedFrom`、`updatedTo` | 大小按字节，修改时间沿用端点的 `updatedAt`，上下界均含端点 |
| `recursive` | 默认仅直接子项。设为 `true` 时递归，最多向下打开 128 层目录，跳过链接和无法判断链接状态的条目 |
| `content` | 按 UTF-8 字面量区分大小写检索，返回匹配文件的元数据。单次调用正文读取预算为 64 MiB。Network 网关会先暂存整份文件，每个文件限 4 MiB，最多发起一次完整范围读取 |
| `cursor`、`limit` | 沿用列表分页限制。翻页时使用同一令牌、工具和筛选条件，权限变化后重新查询 |

搜索的 `items` 为文件或目录，统计的 `items` 为 MIME 类型及文件数。统计顶层的 `fileCount`、`directoryCount`、`totalSize` 针对整个匹配范围，翻页不要重复累加。两者的 `complete=false` 表示存在无法检查的条目或超出预算。是否还有下一页只看 `nextCursor`。若正文检索被拒绝，可移除 `content` 后按元数据筛选。

回归用例见 `McpFileSearchToolsTest`，涵盖子树授权、游标失效、离线设备、跨块 UTF-8、网络暂存边界和取消后关闭所有游标。

### 批量预览和受限传输

`folderspan_files_preview` 和 `folderspan_files_batch_rename` 需要 `files.batch`、`files.read`、`files.write`。预览前须在相关资源允许 `files.list`。复制、移动和删除仍需满足实际读写及删除规则。预览只检查影响，不代表获得一次性批准。

- 批量改名预览传入 `action=rename` 和 1 至 200 个 `items`，每项为 `locator` 与 `newName`。先检查各项 `status`。执行时原样传入相同顺序的条目、服务返回的 `planId` 和唯一 `requestId`。同一方案只能执行一次。方案绑定令牌与授权代次，内存中最多保留 64 份，最长 15 分钟。失效时重新预览。
- 改名不替换同名目标。重复来源、大小写折叠后重复的目标及已占用目标标为冲突。执行前重新检查清单与版本，分项结果以 `index` 对应输入。部分成功时只处理失败项并重新预览，不重放已完成的改名。
- 传输预览使用 `action=copy|move|delete` 和 `sources`，复制及移动另传 `target` 与可选 `conflictPolicy`。提交仍使用原传输工具。需要单次授权时，系统在通知前记录文件清单与版本，审批后重新核实。无法可靠核对范围、名称或版本时返回 `unsupported`，包括需运行时动态选名的 `rename` 冲突策略。应改选可核实的文件或在应用内处理。

回归用例见 `McpFileBatchToolsTest` 和 `FileGatewayTransferCoordinatorTest`。核对预览无写入、过期或替换后的原文件保留、重复审批不重复提交，以及撤权后不能借用应用权限重试。

### 本机 ZIP

`folderspan_archives_create` 与 `folderspan_archives_extract` 需要 `files.archive`、`files.read`、`files.write`，分别复核目录元数据、读取和新增授权。在支持安全发布的桌面端和 Android 文件系统仅接受 `Local` 路径。iOS、Web 及非本机目标不支持，不回退到其他目录。解压预览需要读取压缩包正文，须事先允许该动作。

| `action` | 输入 | 结果 |
| --- | --- | --- |
| `preview` | 创建用 `sources` 和尚不存在的 ZIP 文件 `target`，解压用 ZIP 文件 `locator` 和已有目录 `target` | 不写入，返回本次 `planId` 和清单 |
| `run` | `planId`、`requestId` | 复核输入和授权后执行，返回逐项状态或待确认信息 |
| `status` | `planId` | 查看方案状态、`progressCurrent` 和 `progressTotal`，以条目计 |
| `cancel` | `planId`、独立 `requestId` | 请求停止后续步骤，不删除已完成文件 |

每次计划最多 512 项、相对路径最多 64 层、展开总量不超过 32 MiB，ZIP 自身不超过 34 MiB。密码保护的压缩包、绝对路径、路径穿越、链接、文件名冲突或不能安全发布的文件系统会被拒绝。回归用例见 `McpArchiveToolsTest`。

## 文件定位与跨源操作

文件参数使用显式 locator，不会改变当前 UI 正在浏览的 Desk：

```json
{
  "protocol": "Network",
  "sourceId": "sftp:example",
  "path": "/documents/report.txt"
}
```

`protocol` 支持 `Local`、`Share`、`Device`、`Network`。Local 的 `sourceId` 必须为空，其他类型必须填写稳定的源 ID。四种源之间的全部有向组合均可复制或移动；冲突策略为 `error`（默认）、`skip`、`overwrite` 或 `rename`。移动仅在逐项复制成功后删除源；删除失败会作为独立阶段保留供重试。

`folderspan_file_read` 默认读取 256 KiB，单次最多 4 MiB，可选择严格 UTF-8 或 base64，并返回 `offset`、总大小和 `hasMore`。

`folderspan_file_write` 在 `files.write` Scope 下直接创建或修改小文件。`data` 支持 `utf8`（默认）和 `base64`，按解码后的内容计算，单次最多 512 KiB。`mode` 支持 `overwrite`（默认，文件不存在时创建，空内容会清空现有文件）和 `append`（仅允许已存在的普通文件）。成功结果包含最新的 `entry`、`bytesWritten` 和实际 `mode`。例如：

```json
{
  "locator": {
    "protocol": "Local",
    "path": "/home/user/project/notes.txt"
  },
  "data": "追加一行\n",
  "encoding": "utf8",
  "mode": "append",
  "expectedSize": 128,
  "expectedUpdatedAt": 1786000000000
}
```

`expectedSize` 和 `expectedUpdatedAt` 均为可选的非负乐观并发条件。只要提供其中任意一项，目标就必须已存在且所有已提供字段都与写入前的元数据一致；否则返回 `conflict`，不会写入。该检查不是文件系统事务，适合在 `folderspan_file_info` 或读取后避免无意覆盖近期变更。

`folderspan_directory_create` 创建 locator 指定的单层目录，父目录必须已经存在；目标已经是目录时幂等成功，目标是普通文件时返回 `conflict`。复制、移动和删除仍属于异步文件任务，可通过任务工具查看和控制；超过 512 KiB 的内容继续使用复制或传输路径。

`folderspan_files_share_link` 创建限时局域网链路分享。默认只读。`allowUpload=true` 会给兑换 ticket 的访客写入权，因此属于 mutation：Token 必须同时具备 `files.write`，且宿主分享页已经打开上传开关；否则 `tools/call` 返回 `permission_denied`，不会签发可写 ticket。`tools/list` 在仅有 `files.share` + `files.read` 时仍可看到该工具，以便签发只读分享。

通过 Token Scope、端点能力及设备路径权限校验的普通 Local/Device 路径可以正常列举、读取和变更。本地网关会解析真实路径后再做敏感分类，并拒绝 `/proc`、`/sys`、`/dev`。列表项包含 `sensitivity`（`none`、`sensitive`、`critical`）与稳定的 `sensitivityCategory`；FolderSpan 数据库、TLS 身份、运行态、恢复缓存和 MCP 内部暂存区等受保护项可在已授权父目录列表中被标注，但不提供任何文件操作能力，直接访问或经符号链接 / `/proc` 别名访问会返回 `permission_denied`。完整分类见[敏感与重要文件、目录清单](../security/sensitive-files-and-directories.md)。

Share 写入能力由远端握手协商；旧版本远端默认只读。上传权限不会隐含重命名或删除权限，服务端会按当前会话授权根、隐藏文件规则和最新 capability 逐操作校验。

## 安全与排错

监听回归可按以下测试定位。`McpHttpServiceJvmTest` 检查真实回环和可用的局域网地址。`McpHttpServiceLifecycleTest` 与 `McpListenerLifecycleJvmTest` 检查前后台回调、会话清理、端口释放及局域网开关。`McpHttpRequestHandlerTest` 检查两种端点、Host、Origin 和令牌处理。移动端还需在目标平台验证进入后台停止监听、恢复前台重新连接。

- 带 `Origin` 的请求只接受本机来源（`localhost` / `127.0.0.1` / `127.0.0.0/8` / `::1`）；`127.evil.com` 这类主机名不会被当成 loopback。无 Origin 的原生客户端仍需通过 Host 校验。
- Host 必须是 loopback，或在已打开局域网时为当前广告地址，防止 DNS rebinding。
- 请求体上限为 1 MiB；超限返回 `413`。并发请求、SSE 和会话容量超限返回 `429`。
- 直接写入按 UTF-8 编码或 Base64 解码后的字节数限制为 512 KiB；编码错误、超限数据和负数元数据条件返回 `invalid_argument`，并且会在解析目标端点前被拒绝。
- 缺失、错误或已禁用 Token 返回 `401`，并携带 `WWW-Authenticate: Bearer`。
- MCP 业务错误使用稳定错误码，如 `invalid_argument`、`not_found`、`not_connected`、`permission_denied`、`unsupported`、`conflict`、`io_error`、`cancelled`，错误文本不会返回凭据。
- 受保护路径错误只返回稳定敏感类别，不回显被拒绝的真实路径；敏感标记不会替代或扩大 Token Scope、设备角色与端点授权。本地文件会先规范化再解析真实路径，然后再次分类。
- 端口被占用时管理页显示可恢复错误；修改端口或局域网开关后会重启服务。
- Web 客户端需先登录配套 Headless，确认会话与宿主监听均有效。独立 JS / Wasm 不提供入站服务。

## 终态任务删除清理错误

`folderspan_tasks_delete` 保持 `id` 参数和 `tasks.control` 权限。运行/暂停任务仍返回 `invalid_state`；终态任务先等待本地执行收尾，再清理可确认属于该任务的未完成产物。

清理失败返回现有 MCP 工具错误通道，稳定错误码 `task_cleanup_failed`；错误消息包含失败路径和原因码，清理依据不可读时路径为 `unknown`。任务和清单保留，客户端可用同一 `id` 再次调用删除，只重试未成功条目。该工具不会创建 UI 弹窗，也不会默认跳过清理。已完成文件、源数据、原有目标和浏览器保存文件保留。远端不能证明归属时返回失败，不通过任务控制权限绕过文件访问限制。
