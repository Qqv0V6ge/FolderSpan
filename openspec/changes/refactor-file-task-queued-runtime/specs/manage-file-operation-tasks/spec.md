## REMOVED Requirements
### Requirement: Failed File Operation Items Can Be Retried
**Reason**: 两阶段队列 runtime 以剩余主队列为恢复真相后，失败条目仍留在主队列中，不再需要单独的失败项重试流程。
**Migration**: 文件任务失败后统一使用 `继续任务`；系统从剩余队列继续执行，不再单独消费失败项存储。

### Requirement: Failed File Operation Tasks Expose Retry Entry Points
**Reason**: 文件任务的恢复入口已统一为 `继续任务`，继续保留 `重试失败项` 会造成重复能力和用户理解负担。
**Migration**: 文件任务弹窗和任务结果页不再展示 `重试失败项`；用户通过 `继续任务` 恢复未完成条目。

## MODIFIED Requirements
### Requirement: File task pause and cancel SHALL control WebRTC stream transfers
The system SHALL propagate file task pause, resume, and cancel actions to active WebRTC payload-channel file transfers started by file operations.

#### Scenario: Pause and resume a WebRTC-backed task
- **GIVEN** a copy or download task is transferring a large file through a WebRTC payload-channel stream
- **WHEN** the user pauses the task and then resumes it
- **THEN** the underlying WebRTC transfer SHALL enter a paused state instead of continuing silently in the background
- **AND** the same transfer SHALL continue after resume without restarting from zero

#### Scenario: Cancel a WebRTC-backed task
- **GIVEN** a copy or download task is transferring a large file through a WebRTC payload-channel stream
- **WHEN** the user cancels the task from the task UI
- **THEN** the underlying WebRTC transfer SHALL be canceled
- **AND** the task SHALL finish with a cancellation reason instead of hanging until transfer completion or disconnect

### Requirement: File operation tasks SHALL persist queued runtime directories
The system SHALL persist copy, move, and delete directory tasks as task runtime directories with task snapshots, runtime metadata, run state, and staged queue files.

#### Scenario: Copy task persists queue files before execution
- **GIVEN** the user starts a directory copy task
- **WHEN** the task finishes scanning the source tree
- **THEN** the system SHALL write queued `COPY` entries under the task runtime directory before the first entry is executed
- **AND** the task SHALL execute only after the queue files are fully persisted

#### Scenario: Move task executes stages in queue order
- **GIVEN** the user starts a move task
- **WHEN** the runtime begins consuming persisted queue files
- **THEN** the system SHALL fully consume the `COPY` queue before the `DELETE_SOURCE` queue
- **AND** acknowledged copy entries SHALL NOT be re-executed after recovery

#### Scenario: Delete task persists post-order delete queue
- **GIVEN** the user starts deleting a directory tree
- **WHEN** the task completes scanning
- **THEN** the system SHALL persist the delete queue in post-order
- **AND** child entries SHALL be removed before their parent directory entries

### Requirement: File operation task recovery SHALL use remaining queue entries as truth
The system SHALL recover interrupted file tasks from the remaining queue files instead of using manifest indices.

#### Scenario: Continue task after restart from pending queue files
- **GIVEN** the application exits while a file task still has pending queue files
- **WHEN** the task list is restored after restart
- **THEN** the interrupted task SHALL remain visible as manually recoverable
- **AND** the UI SHALL expose `继续任务`
- **AND** continuing the task SHALL resume from the first remaining queue entry without re-scanning the source tree

#### Scenario: Missing run state falls back to the earliest pending queue file
- **GIVEN** a task runtime still has pending queue files but `run.json` is missing
- **WHEN** the user triggers `继续任务`
- **THEN** the system SHALL locate the earliest pending queue file of the current stage
- **AND** resume execution from the head entry in that file

#### Scenario: Cancel task removes task runtime directory
- **GIVEN** a file task has persisted runtime queue files
- **WHEN** the user actively cancels the task
- **THEN** the system SHALL delete the entire task runtime directory
- **AND** the same task SHALL NOT expose `继续任务`
