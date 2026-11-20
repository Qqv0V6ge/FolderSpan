## ADDED Requirements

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
