## ADDED Requirements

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
