# mcp-automation-tools Specification

## Purpose
TBD - created by archiving change add-mcp-server. Update Purpose after archive.
## Requirements
### Requirement: Stable MCP tool naming and collection responses
The system SHALL expose FolderSpan MCP tools with `folderspan_`-prefixed snake-case names and JSON Schema input definitions. Collection tools SHALL accept an optional opaque `cursor` and `limit`, where the default limit is 50 and the maximum is 200, and SHALL return `items`, `nextCursor`, and relevant grouping metadata. Tool failures SHALL return stable codes including `invalid_argument`, `not_found`, `permission_denied`, `conflict`, `not_connected`, `unsupported`, and `internal_error` without exposing secrets.

#### Scenario: List tool is paginated
- **WHEN** a collection contains more items than the requested limit
- **THEN** the tool returns only the requested page and a non-empty `nextCursor`
- **AND** passing that cursor continues after the last returned item

### Requirement: Bookmark MCP tools
The system SHALL expose `folderspan_bookmarks_list`, `folderspan_bookmarks_create`, `folderspan_bookmarks_update`, and `folderspan_bookmarks_delete`. Every call SHALL identify a bookmark scope using `protocol` and `sourceId`; Local SHALL use an empty `sourceId`, while Device, Share, and Network SHALL require the stable instance identifier.

#### Scenario: Create and update a scoped bookmark
- **WHEN** a Token with `bookmarks.write` creates or updates a bookmark with a valid scope, name, path, icon type, and sort value
- **THEN** the tool persists the bookmark only in that scope and returns the complete stored bookmark

#### Scenario: Read bookmarks without write access
- **WHEN** a Token has `bookmarks.read` but not `bookmarks.write`
- **THEN** it can call `folderspan_bookmarks_list`
- **AND** mutation tools are omitted and rejected

### Requirement: Favorite and recent MCP tools
The system SHALL expose `folderspan_favorites_list`, `folderspan_favorites_add`, `folderspan_favorites_remove`, `folderspan_favorites_pin`, `folderspan_recents_list`, `folderspan_recents_delete`, and `folderspan_recents_clear`. Favorite add/remove SHALL resolve a file locator to current metadata before mutation. Recent tools SHALL manage existing access records and SHALL NOT create synthetic recent entries.

#### Scenario: Add a favorite by locator
- **WHEN** a Token with `favorites.write` supplies an accessible Local, Share, Device, or Network file locator
- **THEN** the system resolves current file metadata and creates or returns the matching favorite record

#### Scenario: Clear recent records
- **WHEN** a Token with `recents.write` calls `folderspan_recents_clear`
- **THEN** all recent records are deleted and the response reports the deleted count

### Requirement: File task MCP tools
The system SHALL expose `folderspan_tasks_list`, `folderspan_tasks_get`, `folderspan_tasks_pause`, `folderspan_tasks_resume`, `folderspan_tasks_cancel`, and `folderspan_tasks_delete` for FolderSpan copy, move, and delete tasks. Task responses SHALL include task ID, type, status, endpoints, progress, runtime metrics, failure summary, and available actions. These tools SHALL NOT implement the MCP protocol-level experimental `tasks/*` primitive.

#### Scenario: Pause and resume a file task
- **WHEN** a Token with `tasks.control` pauses a running task and later resumes it
- **THEN** the operations use the existing TaskState pause/resume signals
- **AND** the returned snapshot reflects the resulting status or a stable invalid-state error

#### Scenario: Delete an active task
- **WHEN** a Token requests deletion of a running or paused task
- **THEN** the tool rejects deletion until the task is terminal or canceled

### Requirement: HTTP device listing and connection tools
The system SHALL expose `folderspan_devices_list` and `folderspan_device_connect`. Device listing SHALL exclude offline and failed devices and SHALL group remaining devices as `connected`, `connecting`, `approval_required`, or `discovered`. MCP SHALL NOT initiate subnet scanning and SHALL use the application's existing device discovery state.

#### Scenario: List discovered HTTP devices
- **WHEN** `folderspan_devices_list` is called by a Token with `devices.read`
- **THEN** the tool returns currently discovered online HTTP devices grouped by connection status
- **AND** no network scan is started

#### Scenario: Connect requires existing trust flow
- **WHEN** `folderspan_device_connect` targets a discovered device that requires certificate or user approval
- **THEN** the existing trust/approval flow is started rather than bypassed
- **AND** the tool returns `approval_required` with the pending device identity

### Requirement: WebRTC device tools
支持原生 P2P 的 Pro 构建 SHALL 公布 `folderspan_p2p_devices_list`、`folderspan_p2p_device_connect`，并接受原有 `folderspan_webrtc_devices_list`、`folderspan_webrtc_device_connect` 作为同权限别名。仅列出已登录官方房间中当前已发现的在线设备，沿用 HTTP 设备的状态分组和响应结构。MCP MUST NOT 启动网段扫描、管理信令房间或创建独立 WebRTC 连接。

#### Scenario: List discovered WebRTC peers
- **WHEN** 持有 `devices.read` 的令牌通过新名称或旧别名查询设备
- **THEN** 仅返回授权范围内已发现的在线 P2P 设备
- **AND** 不返回离线房间成员，普通版不公布 Pro 工具

#### Scenario: 工具请求连接
- **WHEN** 具备连接权限的调用方选中跨网设备
- **THEN** 复用现有审批，只有设备会话认证通过后才报告连接成功，新旧名称的授权与结果相同

### Requirement: Network and synchronization tools
The system SHALL expose `folderspan_networks_list`, `folderspan_network_connect`, `folderspan_sync_list`, and `folderspan_sync_run`. Network connect SHALL resolve a saved/session entry by ID, validate credentials by listing its root, and only then mark it connected. Sync run SHALL enqueue an existing sync task and return its task ID and current run state without waiting for completion.

#### Scenario: Connect a configured network
- **WHEN** a Token with `networks.connect` supplies an existing network entry ID
- **THEN** the system validates the root listing and marks the entry connected on success
- **AND** auth or connectivity failures are returned without exposing stored credentials

#### Scenario: Run a sync task manually
- **WHEN** a Token with `sync.run` supplies an existing sync task ID that is not already active
- **THEN** the system invokes the existing manual run path and returns an accepted state

### Requirement: MCP 删除终态任务必须执行残留清理并报告失败

`folderspan_tasks_delete` SHALL 保持现有工具名称、参数、权限及活跃任务不可删除的约束，对终态任务应用与界面一致的残留归属、写入停止和完成成果保护规则。清理成功 SHALL 移除任务及内部数据；清理失败 SHALL 返回稳定的工具错误及失败路径和原因，保留任务记录和清理依据。该工具 MUST NOT 在无交互环境中默认跳过清理，也 MUST NOT 等待界面弹窗选择。

#### Scenario: MCP 删除已取消的任务
- **GIVEN** 一个已取消任务存在可确认归属的未完成文件
- **WHEN** 有既有任务控制权限的客户端调用 `folderspan_tasks_delete`
- **THEN** 系统 SHALL 清理未完成产物并移除任务记录
- **AND** 系统 SHALL 保留已完成的文件

#### Scenario: MCP 删除时远端清理失败
- **GIVEN** 一个终态任务的远端半成品因端点离线无法清理
- **WHEN** 客户端调用 `folderspan_tasks_delete`
- **THEN** 工具 SHALL 返回稳定的清理失败错误以及失败路径和原因
- **AND** 任务记录及清理依据 SHALL 保留
- **AND** 系统 MUST NOT 启动或等待界面弹窗

#### Scenario: 客户端重试删除任务
- **GIVEN** 前一次删除请求仅清理成功部分条目
- **WHEN** 客户端重新调用相同任务的 `folderspan_tasks_delete`
- **THEN** 系统 SHALL 仅重试尚未成功的条目
- **AND** 全部成功后 SHALL 移除任务并返回成功结果

#### Scenario: 活跃任务依然不可直接删除
- **WHEN** 客户端请求删除仍在运行或暂停的任务
- **THEN** 工具 SHALL 返回既有的无效状态错误
- **AND** 系统 MUST NOT 开始清理或自动把该请求转换成取消操作

### Requirement: 同步工具遵循任务的执行设备
`folderspan_sync_list` SHALL 为每个任务返回当前设备是否为执行设备，以及执行设备的名称。`folderspan_sync_run` 收到由其他设备执行的任务时，SHALL 返回错误码 `invalid_state`，并说明该任务由哪台设备执行，SHALL NOT 开始运行，也 SHALL NOT 改变任务的状态。当前设备执行的任务需要排队时，`folderspan_sync_run` SHALL 照常接受，并返回排队状态。

#### Scenario: 列出任务时标明执行设备
- **WHEN** 拥有 `sync.read` 的令牌调用 `folderspan_sync_list`
- **THEN** 每个任务 SHALL 包含当前设备是否为执行设备，以及执行设备的名称

#### Scenario: 拒绝运行其他设备的任务
- **GIVEN** 任务 T 由另一台设备执行
- **WHEN** 拥有 `sync.run` 的令牌对任务 T 调用 `folderspan_sync_run`
- **THEN** 工具 SHALL 返回错误码 `invalid_state`
- **AND** 任务 T SHALL 不开始运行，最近状态保持不变

#### Scenario: 达到同时运行上限时排队
- **GIVEN** 已有 2 个同步任务正在运行
- **WHEN** 拥有 `sync.run` 的令牌对当前设备执行的空闲任务调用 `folderspan_sync_run`
- **THEN** 工具 SHALL 接受请求，并返回该任务的排队状态

### Requirement: 同步工具反映模式和待处理状态
`folderspan_sync_list` SHALL 为每个任务返回模式和待处理状态，待处理状态为无、等待运行条件、需要预览确认或有待确认的删除之一。`folderspan_sync_run` 收到需要预览确认的任务时，SHALL 返回错误码 `invalid_state` 并说明需要在应用中确认，SHALL NOT 开始运行；任务的运行条件不满足时，SHALL 接受请求并返回等待运行条件的状态。

#### Scenario: 列出任务时返回模式和待处理状态
- **WHEN** 拥有 `sync.read` 的令牌调用 `folderspan_sync_list`
- **THEN** 每个任务 SHALL 包含模式和待处理状态

#### Scenario: 运行需要预览确认的任务
- **GIVEN** 一个新建的镜像任务还没有确认过预览
- **WHEN** 拥有 `sync.run` 的令牌对该任务调用 `folderspan_sync_run`
- **THEN** 工具 SHALL 返回错误码 `invalid_state`，任务 SHALL 不开始运行

#### Scenario: 运行条件不满足时等待
- **GIVEN** 任务设置为仅在 Wi-Fi 下运行，设备当前使用移动数据
- **WHEN** 拥有 `sync.run` 的令牌对该任务调用 `folderspan_sync_run`
- **THEN** 工具 SHALL 接受请求，并返回等待运行条件的状态
- **AND** 设备连接 Wi-Fi 后，系统 SHALL 开始运行该任务

### Requirement: 发现当前可用的操作
`tools/list` SHALL 保持现有工具名称、入参和权限兼容，仅公布当前构建能提供且令牌可用的工具。新增 `folderspan_capabilities_list` SHALL 按模块列出可见工具、有效动作、运行限制、可能需要的确认和可恢复条件，不能列出其他委托的资源。受环境暂时限制的操作 SHALL 说明原因及下一步。名称有歧义时不得猜测对象。

#### Scenario: 两个设备都叫手机
- **WHEN** AI 查到两个同名授权设备，尝试只按名称指定同步来源
- **THEN** 返回需要明确稳定标识的错误，提供可见候选项，不连接、不写入、不创建任务

#### Scenario: 当前版本没有插件模块
- **WHEN** 用户用不含插件的构建连接
- **THEN** 能力查询及工具发现均不公布插件动作，已知工具名也不能触发私有模块

### Requirement: 同步任务的创建和维护
系统 SHALL 提供 `folderspan_sync_get`、`folderspan_sync_create`、`folderspan_sync_update` 和 `folderspan_sync_control`，支持按现有能力配置来源、一个或多个目标、同步模式、冲突与删除策略、排除项、触发方式、时区、网络和电源条件、通知，以及启用、停用、取消运行、复制定义和删除任务。创建和修改须复核完整定义、执行设备、反向任务和实际读写影响。管理定义不自动授予执行权或接管权。

#### Scenario: 每晚把手机照片备份到 NAS 并保留原件
- **WHEN** 已明确允许读取手机照片、向指定 NAS 目录新增、创建并定时执行同步，AI 指定每天本地 22:00、仅 Wi-Fi、保留源文件和仅失败或需确认时通知
- **THEN** 创建一项不清理源文件的更新任务，返回任务 ID、执行设备、实际模式、时区、条件及下次计划，未获覆盖授权时不得覆盖已有文件
- **AND** 条件不满足时等待，同一计划条件恢复后只执行一次，用户无需打开同步页面

#### Scenario: 编辑改变实际影响
- **WHEN** AI 将仅新增的规则改为会删除目标文件的镜像
- **THEN** 重新评估删除、目录和持续执行授权，未批准前原定义保持不变，批准修改也不跳过首次预览

### Requirement: 同步预览和结果跟踪
`folderspan_sync_preview`、`folderspan_sync_runs_list`、`folderspan_sync_runs_get` 与 `folderspan_sync_retry` SHALL 支持只读预览、分页影响明细、按运行标识核实结果及重试可恢复项。`folderspan_sync_run` SHALL 保留原有 `invalid_state`、`conflict`、等待条件及排队语义，允许附带待办标识。不得通过参数跳过预览、待删除确认、执行设备或运行条件。

#### Scenario: 首次镜像
- **WHEN** AI 请求运行本机尚未确认的镜像
- **THEN** 返回 `invalid_state` 和 `preview_required`，通知用户审阅原预览，确认前不复制或删除
- **AND** 用户确认后只接续该次冻结方案，变化项按原规则跳过或重新审阅，不再次调用整次运行

#### Scenario: 运行已完成但有删除待处理
- **WHEN** AI 查询达到删除确认阈值的运行
- **THEN** 区分已完成项和 `pending_deletions`，未获业务确认的删除不执行，重试也不能绕过

### Requirement: 文件任务诊断与批量恢复
`folderspan_tasks_failures` 和 `folderspan_tasks_retry` SHALL 允许按时间范围和状态查看获准的失败项、分阶段原因及可用动作，按显式任务及条目标识批量重试。只重试未完成且可重试的阶段，复用原任务调度与清理规则。不得把文件任务的控制权限扩展为对所有下载、同步或其他令牌工作的控制权。

#### Scenario: 检查近三天失败任务
- **WHEN** AI 列出指定三天内的失败项，提交可恢复项和一个已失效项
- **THEN** 可恢复项独立受理，失效项返回原因，完成项不重复执行，移动中仅源删除失败的条目不再复制

### Requirement: 管理设备连接与受委托的设备操作
`folderspan_devices_get`、`folderspan_devices_disconnect`、`folderspan_device_roles_list`、`folderspan_device_permissions_manage` 和 `folderspan_device_message_send` SHALL 支持设备详情、断开、角色查询、角色和路径权限的查看及增删改、向明确的已连接设备发送消息。各类动作分别授权，展示并核实受影响设备。连接、证书、对方许可及设备角色仍由既有业务判定。

#### Scenario: 修改设备目录权限
- **WHEN** AI 申请把已授权设备的只读目录改为可写，超出自动执行范围但允许申请
- **THEN** 用户可见具体设备、目录和前后差异，确认前不更新权限，不允许为当前调用者变相提权

#### Scenario: 消息目标断开
- **WHEN** 指定设备已经离线
- **THEN** 返回 `not_connected`，不广播或转给其他设备

### Requirement: 网络位置的完整管理
系统 SHALL 提供 `folderspan_networks_get`、`folderspan_networks_create`、`folderspan_networks_update`、`folderspan_networks_test`、`folderspan_networks_disconnect` 和 `folderspan_networks_delete`。保留已有列举和连接方式，支持当前构建已有的协议、会话位置及持久位置。凭据由用户在可信入口提供或引用已授权连接，不得将已保存凭据用于另一主机或通过结果返回。

#### Scenario: 修改服务器地址
- **WHEN** AI 修改已保存位置的主机，旧位置被同步任务引用
- **THEN** 返回依赖影响并要求为新主机建立可信连接，旧凭据不发给新主机，任务不自动改投

#### Scenario: 测试连接
- **WHEN** 用户已提供凭据，AI 请求测试候选网络位置
- **THEN** 返回脱敏连通性与可用能力，测试本身不持久保存、更改现有挂载或创建同步任务

### Requirement: 分享会话管理
`folderspan_shares_list`、`folderspan_shares_get`、`folderspan_shares_update`、`folderspan_shares_stop` 和 `folderspan_shares_history` SHALL 衔接原有链接和设备分享。按分享类型和权限返回范围、有效期、接收方、活动状态及历史，支持限制有效期、管理访问与上传、停止分享及撤销指定接收方。扩大范围须重新评估，开放上传仍要求文件写权限。

#### Scenario: 只停止一个链接
- **WHEN** AI 按标识停止某个有效链接分享
- **THEN** 核实该链接不再接收新访问，其他分享和设备服务保持原状态，历史不回显可复用凭据或完整链接
