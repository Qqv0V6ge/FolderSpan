## Context
当前 runtime 以 `TaskRuntimeManifest.entries + TaskRuntimeCheckpoint.nextEntryIndex` 为中心。它能表达“执行到哪一条”，但不能表达“哪些条目已经被物理移除”，因此恢复依赖游标而不是剩余事实。

## Goals
- 用剩余队列文件作为唯一恢复真相。
- 覆盖复制、移动、删除三类目录任务。
- 在不重写底层单文件协议适配的前提下，把扫描、执行、恢复统一到一套 runtime 协议。
- 让 UI 能展示扫描/执行阶段、当前队列文件、剩余条目数和断点恢复状态。

## Non-Goals
- 不做旧 runtime 文件格式迁移。
- 不做大文件字节级断点续传。
- 不重写单文件复制/删除的底层协议传输实现。

## Design
### Runtime 布局
每个任务使用独立目录：

`<cache>/task-runtime/<taskKey>/`

- `task.json`：任务快照
- `meta.json`：schema、任务类型、源/目标、当前运行阶段、扫描是否完成、剩余条目数、最近错误、是否从恢复启动
- `run.json`：当前执行定位（runId、currentStage、currentQueueFile、currentEntryPath、lastStartedAt、lastAckedAt）
- `pending/copy/*.queue`
- `pending/delete-source/*.queue`
- `pending/delete/*.queue`

### 队列协议
- 队列文件采用 JSON Lines。
- 每行一条 `TaskRuntimeQueueEntry`。
- 默认每 256 条切一个分片文件。
- 执行器只读取当前阶段当前队列文件头条记录。
- 单条成功后通过 `ackQueueEntry` 重写当前分片并移除首条；若分片为空则删除该文件。

### 扫描与执行
- 复制：扫描后生成 `COPY` 队列，目录创建条目先于文件复制条目。
- 移动：扫描后生成 `COPY` + `DELETE_SOURCE` 两阶段队列，执行时严格先 copy 后删源。
- 删除：扫描后生成 `DELETE` 队列，顺序为后序删除。
- 扫描与执行分离，恢复时不重新扫描。

### 失败与恢复
- 执行失败时当前条目不出队，runtime 现场保留。
- `继续任务` 只基于 `meta/run/pending` 恢复主队列。
- 取消任务时立即删除整个任务 runtime 目录。
- 所有阶段清空后删除 runtime 目录。
