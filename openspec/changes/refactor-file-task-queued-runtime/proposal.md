# Change: 统一文件任务为两阶段队列执行 runtime

## Why
现有文件任务虽然已经能在目录场景下先扫描再执行，但 runtime 仍依赖 `manifest/checkpoint` 的整表 + 游标模型。恢复语义绑定在 `nextEntryIndex`，单条成功后不会真正出队，失败后的继续与失败项重试也共享了部分旧假设，导致恢复边界不够稳定。

## What Changes
- 将文件任务 runtime 从 `manifest/checkpoint` 替换为任务目录 + `meta/run/pending/*.queue`。
- 统一复制、移动、删除目录任务为“两阶段模型”：先完整扫描生成队列，再按队列头部逐条执行。
- 执行成功后立即从队列文件移除；恢复时仅依赖剩余队列文件，不再依赖整份 manifest 常驻。
- `TaskState`、`FileState`、任务 UI 改为基于新 runtime 元数据展示当前阶段、剩余条目和恢复状态。
- 文件任务不再暴露 `重试失败项`；失败后的恢复入口统一为 `继续任务`，其职责是继续执行主队列剩余条目。

## Impact
- Affected specs: `manage-file-operation-tasks`
- Affected code:
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/TaskRuntimePersistenceStore.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/main/TaskState.kt`
  - `shared/src/commonMain/kotlin/app/filemanager/ui/state/file/FileState.kt`
  - `shared/src/commonTest/kotlin/app/filemanager/ui/state/main/*`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/components/dialog/TaskDialog.kt`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/task/TaskListScreen.kt`
  - `composeApp/src/commonMain/kotlin/app/filemanager/ui/screen/task/TaskResultScreen.kt`
