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
The system SHALL expose `folderspan_webrtc_devices_list` and `folderspan_webrtc_device_connect`. The list SHALL include only currently discovered online WebRTC peers and SHALL use the same status groups and response shape as HTTP device listing. MCP SHALL NOT initiate subnet scanning or manage WebRTC signaling rooms.

#### Scenario: List discovered WebRTC peers
- **WHEN** a Token with `devices.read` lists WebRTC devices
- **THEN** only peers already discovered by the application's active WebRTC state are returned
- **AND** offline room members are excluded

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
