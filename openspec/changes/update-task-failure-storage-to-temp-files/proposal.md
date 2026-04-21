## Why

当前文件任务会把失败项明细和失败重试元数据长期保存在内存中的 `Task` 对象里。大批量失败场景下，这会放大任务状态更新和 UI 展示的内存占用，已经影响到复制/下载等文件操作的稳定性。

## What Changes

- 将文件任务的失败项明细从内存内联存储改为落盘到临时目录中的任务结果文件。
- 保留任务内存状态中的轻量汇总信息，用于任务列表、失败计数和首个失败原因展示。
- 调整任务结果页、任务弹窗和失败重试入口，改为从临时结果文件读取失败项明细。
- 为任务删除、任务成功完成后的清理和失败重试后的更新定义临时结果文件生命周期。

## Capabilities

### New Capabilities
- `store-task-failure-results`: 将文件任务失败项明细持久化到临时文件，并为任务 UI 和重试流程提供按任务读取能力。

### Modified Capabilities
- `manage-file-operation-tasks`: 文件任务失败项的展示与重试来源从内存内联结果扩展为临时持久化结果存储。

## Impact

- Affected code:
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/TaskState.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/TaskRetrySupport.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/file/FileState.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/data/file/FileInfo.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/data/main/device/Device.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/data/main/network/Network.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/service/http/client/PathRouteClient.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/service/http/client/HttpShareRouteClientManager.kt`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/components/dialog/TaskDialog.kt`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/task/TaskListScreen.kt`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/task/TaskResultScreen.kt`
- Introduces a task-failure temp-file storage layer and cleanup policy.
- No external API changes are planned.
