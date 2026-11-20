# manage-file-operation-tasks Specification

## Purpose
TBD - created by archiving change update-task-failed-item-retry. Update Purpose after archive.
## Requirements
### Requirement: Failed File Operation Items Can Be Retried
The system SHALL persist structured retry metadata for failed copy, delete, and move task items so the original task can retry only the failed items.

#### Scenario: Retry failed copy items from the original task
- **GIVEN** a copy task finishes with one or more failed file or directory items
- **WHEN** the user triggers `重试失败项`
- **THEN** the system SHALL reuse the original task
- **AND** only the failed copy items SHALL be executed again
- **AND** items that already succeeded SHALL NOT be re-executed

#### Scenario: Retry failed delete items from the original task
- **GIVEN** a delete task finishes with failed file or directory items
- **WHEN** the user triggers `重试失败项`
- **THEN** the system SHALL retry only the failed delete items
- **AND** the task SHALL be removed after all failed items succeed

#### Scenario: Retry move task delete-source stage
- **GIVEN** a move task copied data successfully but failed while deleting source items
- **WHEN** the user triggers `重试失败项`
- **THEN** the system SHALL retry only the failed source deletion items
- **AND** the system SHALL NOT copy the already copied target items again

### Requirement: Failed File Operation Tasks Expose Retry Entry Points
The system SHALL expose retry entry points for failed file operation tasks in both the task dialog and the task result screen.

#### Scenario: Retry action is visible only when retryable failures exist
- **GIVEN** a failed file operation task has structured failed retry items
- **WHEN** the user opens the task dialog or task result screen
- **THEN** the UI SHALL show a `重试失败项` action

#### Scenario: Retry action is hidden when no retryable failures remain
- **GIVEN** a failed task has no failed retry items remaining
- **WHEN** the user opens the task dialog or task result screen
- **THEN** the UI SHALL NOT show a `重试失败项` action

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

### Requirement: File operation tasks SHALL persist execution manifests and checkpoints
The system SHALL persist a structured manifest before executing copy, move, and delete tasks, and SHALL persist checkpoints while consuming that manifest. Directory traversal used by copy, move, delete, property summary, and device traverse operations SHALL use endpoint-adaptive, bounded parallel traversal across local, device, share, and network sources, SHALL adjust traversal concurrency during scanning based on observed list request performance, and SHALL preserve deterministic persisted entry ordering where manifests are persisted. Copy-stage manifests SHALL execute directory creation entries first, including empty directories, then 0-byte file creation entries, then non-empty file copy entries. Batch directory-create workers, batch empty-file-create workers, batch file copy workers, and resumable chunk transfer workers SHALL also use endpoint-adaptive, bounded operation concurrency while preserving the existing manifest execution order, retry semantics, and delete ordering semantics.

#### Scenario: Persist copy task manifest before execution
- **GIVEN** the user starts a copy task
- **WHEN** the task is accepted for execution
- **THEN** the system SHALL write a manifest containing the ordered copy entries before the first entry is executed
- **AND** the task SHALL resume from that persisted manifest instead of re-traversing when the user later chooses `继续任务`

#### Scenario: Persist move task stage checkpoint
- **GIVEN** a move task has finished copying some entries and is about to continue deleting source entries
- **WHEN** the task writes its current execution state
- **THEN** the checkpoint SHALL record whether it is in the copy stage or delete-source stage
- **AND** continuing the task SHALL resume from the recorded stage without re-copying already completed target entries

#### Scenario: Persist delete task traversal result
- **GIVEN** the user starts deleting a directory tree
- **WHEN** the task begins executing
- **THEN** the system SHALL persist the ordered delete entries
- **AND** a later `继续任务` action SHALL continue with the remaining delete entries instead of traversing the directory again

#### Scenario: Build manifest with parallel traversal
- **GIVEN** a copy, move, or delete task scans a directory tree with multiple child directories
- **WHEN** the task builds its execution manifest
- **THEN** the system SHALL list multiple directories concurrently up to the endpoint-adaptive limit
- **AND** duplicate directory paths SHALL NOT be scanned more than once
- **AND** the persisted copy and delete queues SHALL keep their existing deterministic order

#### Scenario: Copy manifest separates empty entries
- **GIVEN** a copy or move task scans a directory tree containing directories, empty directories, 0-byte files, and non-empty files
- **WHEN** the task builds and executes its copy-stage manifest
- **THEN** all directory entries SHALL be created before file entries, including empty directories
- **AND** all 0-byte file entries SHALL be created after directory creation and before non-empty file copies
- **AND** non-task-level empty-file creation failures SHALL be recorded as retryable item failures while other empty-file entries continue

#### Scenario: Traversal concurrency adapts to endpoint performance
- **GIVEN** a file operation task is scanning a directory tree
- **WHEN** directory list requests complete quickly and successfully
- **THEN** the system SHALL increase traversal concurrency up to the endpoint maximum
- **AND** slow or failing list requests SHALL reduce traversal concurrency before the task reports the failure
- **AND** local, device, share, and network traversal SHALL re-evaluate runtime limits during the scan instead of only calculating concurrency once at scan start
- **AND** local, share, and network traversal SHALL base runtime limits on the local device state and observed list performance
- **AND** device traversal SHALL base runtime limits on both the local device state and the remote device transfer status, using the more conservative limit

#### Scenario: Directory creation concurrency adapts during execution
- **GIVEN** a copy or move task is executing persisted directory-create entries
- **WHEN** folder creation requests complete quickly and successfully
- **THEN** the system SHALL create multiple folders concurrently up to the endpoint operation maximum
- **AND** slow, failing, low-memory, or busy runtime states SHALL reduce folder creation concurrency
- **AND** local, share, and network folder creation SHALL base operation runtime limits on the local device state and observed operation performance
- **AND** device folder creation SHALL base operation runtime limits on both the local device state and the remote device transfer status, using the more conservative limit
- **AND** non-task-level folder creation failures SHALL be recorded as retryable item failures while other folder creation entries continue

#### Scenario: Copy operation concurrency adapts during execution
- **GIVEN** a copy or move task is executing folder file copies or resumable file chunks
- **WHEN** copy requests complete quickly and successfully
- **THEN** the system SHALL increase operation concurrency up to the endpoint operation maximum
- **AND** slow, failing, low-memory, or busy runtime states SHALL reduce operation concurrency
- **AND** local, share, and network copy execution SHALL base operation runtime limits on the local device state and observed operation performance
- **AND** device copy execution SHALL base operation runtime limits on both the local device state and the remote device transfer status, using the more conservative limit
- **AND** delete task execution order SHALL remain deterministic and SHALL NOT be parallelized in a way that can delete parent directories before children

#### Scenario: Parallel traversal reports scan speed and concurrency
- **GIVEN** a copy, move, or delete task is scanning a directory tree
- **WHEN** the parallel traversal discovers entries
- **THEN** the task result text SHALL be updated with the discovered entry count
- **AND** the task runtime metrics SHALL include scan speed, elapsed scan time in the remaining-time field, and current traversal concurrency for the task metrics area
- **AND** starting concrete copy or delete execution SHALL reset the remaining-time field to zero before execution ETA updates take over

#### Scenario: Parallel traversal respects pause and cancel
- **GIVEN** a file operation task is scanning a directory tree
- **WHEN** the task is paused or canceled during traversal
- **THEN** the scan SHALL stop dispatching new directory list requests
- **AND** active remote list requests SHALL be canceled rather than waiting for heartbeat retry or request timeout loops
- **AND** the task SHALL preserve existing pause, cancel, and continue-task behavior

#### Scenario: Device traversal preserves control-route responsiveness
- **GIVEN** a file operation task is scanning a remote device directory tree
- **WHEN** the scan dispatches multiple device path list requests
- **THEN** device heartbeat/control requests SHALL use an isolated control client
- **AND** device/share/link-share path listing services SHALL limit concurrent directory enumeration
- **AND** those app-controlled listing services SHALL dynamically raise or lower their active listing limit based on observed listing performance and runtime memory pressure
- **AND** device/share traversal concurrency SHALL be capped below the service-side directory-list capacity rather than reusing file-transfer chunk concurrency
- **AND** network traversal concurrency SHALL dynamically adapt on the client side while remaining independently capped because the remote directory-list service is not controlled by this app
- **AND** heartbeat, keep-alive, pause, cancel, and disconnect monitors SHALL NOT run on the same bulk worker dispatcher used by traversal and transfer workers
- **AND** traversal pressure SHALL NOT intentionally suppress heartbeat retry diagnostics

### Requirement: Large local and device file copies SHALL persist transfer checkpoints
The system SHALL persist per-file transfer checkpoints for local/device file copy entries whose size is greater than or equal to `MAX_LENGTH * 30`.

#### Scenario: Continue large file copy from completed chunks
- **GIVEN** a local or device file copy entry is at least `MAX_LENGTH * 30` bytes
- **AND** some chunks have already been written successfully
- **WHEN** the task fails and the user later chooses `继续任务`
- **THEN** the system SHALL continue copying from the first unfinished chunk
- **AND** the file SHALL NOT be copied from byte offset `0`

#### Scenario: Small file copy keeps file-level retry behavior
- **GIVEN** a file copy entry is smaller than `MAX_LENGTH * 30` bytes
- **WHEN** the task fails and the user later chooses `继续任务`
- **THEN** the system SHALL retry that file entry from the beginning
- **AND** it SHALL NOT create a per-file transfer checkpoint

#### Scenario: Invalid transfer checkpoint resets current file
- **GIVEN** a large file copy has a persisted transfer checkpoint
- **AND** the target file is missing or incompatible with that checkpoint
- **WHEN** the user chooses `继续任务`
- **THEN** the system SHALL discard the invalid transfer checkpoint
- **AND** the current file entry SHALL restart from byte offset `0`

### Requirement: Failed or interrupted file operation tasks SHALL expose continue entry points
The system SHALL expose a `继续任务` action when a task still has persisted manifest/checkpoint state indicating unfinished entries.

#### Scenario: Continue task after restart
- **GIVEN** the application exits while a file task still has unfinished manifest entries
- **WHEN** the task list is restored after restart
- **THEN** the interrupted task SHALL remain visible
- **AND** the task SHALL be marked as manually recoverable instead of auto-running
- **AND** the UI SHALL expose `继续任务`

#### Scenario: Cancel task removes runtime recovery files
- **GIVEN** a file task has persisted manifest/checkpoint files
- **WHEN** the user actively cancels the task
- **THEN** the system SHALL delete the persisted manifest/checkpoint files
- **AND** the same task SHALL NOT expose `继续任务`

### Requirement: File operation tasks SHALL expose current runtime metrics
The system SHALL display current speed, estimated remaining time, and active parallel item count for running or paused file operation tasks. Copy and move copy phases SHALL use byte-based speed and remaining-time estimates when byte totals are available. Delete tasks and move delete-source phases SHALL use item-based speed and remaining-time estimates. Missing metric data SHALL be displayed as an empty or placeholder value.

#### Scenario: Copy task shows byte metrics
- **GIVEN** a copy task is transferring file bytes
- **WHEN** progress is reported
- **THEN** the task UI shows byte speed and estimated remaining time
- **AND** the active parallel count reflects currently executing item results

#### Scenario: Delete task shows item metrics
- **GIVEN** a delete task is processing items
- **WHEN** item progress advances
- **THEN** the task UI shows item speed and estimated remaining time
- **AND** it does not require byte totals

#### Scenario: Missing runtime metrics
- **GIVEN** a running or restored task lacks the new runtime metric values
- **WHEN** the task UI is displayed
- **THEN** the UI shows placeholders or omits the unavailable metric values

### Requirement: Running task results SHALL show the latest active item
The system SHALL show at most the latest currently executing item result for running or paused file operation tasks. Queued runtime entries SHALL NOT be included in task dialog or task result screen result lists.

#### Scenario: Running task has active and queued items
- **GIVEN** a running task has active item messages and pending queue entries
- **WHEN** the task result display is loaded
- **THEN** the latest active item message is returned
- **AND** queued items are not displayed as result rows

#### Scenario: Failed task result details remain available
- **GIVEN** a task has failed item results
- **WHEN** the task result display is loaded after failure
- **THEN** failed item details remain visible

### Requirement: Copy and move manifests exclude ignored source entries
The system SHALL exclude source entries matched by enabled source-side ignore rules from persisted copy and move execution manifests.

#### Scenario: Copy manifest omits ignored entries
- **GIVEN** a copy task source tree contains entries matched by enabled source-side ignore rules
- **WHEN** the task manifest is persisted
- **THEN** ignored source entries SHALL NOT appear in the persisted copy queue
- **AND** ignored source entries SHALL NOT contribute to byte totals, item totals, retry metadata, or continue-task pending entries

#### Scenario: Move manifest omits ignored entries from copy and delete-source stages
- **GIVEN** a move task source tree contains entries matched by enabled source-side ignore rules
- **WHEN** the task manifest is persisted
- **THEN** ignored source entries SHALL NOT appear in the copy queue
- **AND** ignored source entries SHALL NOT appear in the delete-source queue

#### Scenario: Manifest omits enabled ignore files
- **GIVEN** a copy or move task source tree contains an enabled ignore file such as `.gitignore`
- **WHEN** the task manifest is persisted
- **THEN** that enabled ignore file SHALL NOT appear in the copy queue
- **AND** that enabled ignore file SHALL NOT appear in the delete-source queue for move tasks

#### Scenario: All selected entries are skipped
- **GIVEN** every selected source entry matches enabled source-side ignore rules
- **WHEN** the copy or move task runs
- **THEN** the task SHALL complete without copying, moving, or deleting those entries
- **AND** the task SHALL NOT expose skipped entries through `重试失败项`

### Requirement: File operations SHALL preserve task semantics with adaptive HTTP transfers
File operation tasks SHALL use adaptive HTTP transfer plans without changing existing pause, cancel, retry, checkpoint, result reporting, or manifest ordering semantics.

#### Scenario: Pause and cancel still control adaptive transfer
- **GIVEN** a copy or move task is transferring a device-direct file through adaptive HTTP ranges
- **WHEN** the user pauses or cancels the task
- **THEN** the task SHALL stop scheduling new ranges
- **AND** active tracked HTTP requests SHALL be canceled or allowed to finish according to existing request cancellation behavior
- **AND** the task SHALL report the same pause or cancellation state used by non-adaptive transfers.

#### Scenario: Checkpoints remain range-aware
- **GIVEN** a large file copy uses adaptive stream or byte ranges
- **WHEN** part of the file has been written successfully and the task is interrupted
- **THEN** the task checkpoint SHALL record completed progress using the existing transfer checkpoint model
- **AND** continuing the task SHALL resume from unfinished ranges rather than restarting completed data.

#### Scenario: Retry metadata remains item-based
- **GIVEN** an adaptive HTTP transfer fails for one file entry
- **WHEN** the task records failure metadata
- **THEN** retry information SHALL remain associated with the failed file operation item
- **AND** successful sibling entries SHALL NOT be retried.

### Requirement: File operation tasks SHALL preserve item semantics during archive transfer
File operation tasks SHALL treat archive streams as an internal transfer optimization and SHALL preserve item-level progress, pause/cancel, retry, and fallback behavior.

#### Scenario: Archive batch advances item progress
- **GIVEN** a copy task is transferring an archive batch
- **WHEN** a file or directory entry is successfully extracted or written
- **THEN** task item progress SHALL advance for that entry
- **AND** byte metrics SHALL advance by the file payload bytes written.

#### Scenario: Pause and cancel stop archive scheduling
- **GIVEN** a copy task is transferring or about to transfer an archive batch
- **WHEN** the user pauses or cancels the task
- **THEN** the task SHALL stop scheduling new archive batches
- **AND** active archive requests SHALL be canceled or allowed to finish according to existing request cancellation behavior
- **AND** the task SHALL report the same pause or cancellation state used by non-archive transfers.

#### Scenario: Failed archive entries remain retryable
- **GIVEN** an archive batch fails after some entries completed
- **WHEN** the task records failure metadata
- **THEN** entries confirmed complete SHALL remain successful
- **AND** entries not confirmed complete SHALL keep item-level retry metadata
- **AND** retrying failed items SHALL NOT require replaying successful sibling entries.

#### Scenario: Device-to-device remains on existing pipeline
- **GIVEN** a Device-to-Device folder copy contains many small files
- **WHEN** archive relay is not implemented for that copy direction
- **THEN** the task SHALL continue using the existing bounded device transfer pipeline
- **AND** existing pause, cancel, retry, checkpoint, and progress behavior SHALL remain unchanged.

### Requirement: 文件任务必须保持源根的符号链接边界

属性统计、复制、移动和删除任务在生成清单、检查点及执行实际 IO 时 MUST 使用同一套不跟随符号链接语义。任务不得通过源根内的链接访问根外目标，删除任务不得删除链接目标内容。

#### Scenario: 属性统计遇到外部目录链接

- **WHEN** 属性任务统计的目录包含指向源根外大型目录的链接
- **THEN** 清单和汇总不包含该目标的后代或大小
- **AND** 任务仍能正常完成

#### Scenario: 复制或移动任务遇到目录链接

- **WHEN** 复制或移动任务的源树包含目录符号链接
- **THEN** 任务不递归复制或移动链接目标内容
- **AND** 清单、检查点和实际执行对该条目的处理保持一致

#### Scenario: 删除任务遇到目录链接

- **WHEN** 删除任务处理一个链接本身或包含链接的目录树
- **THEN** 任务只删除链接目录项而不进入目标
- **AND** 重试或从检查点恢复时仍保持相同语义

#### Scenario: 远端不声明链接安全能力

- **WHEN** 文件任务需要递归远端目录，而对端未声明支持符号链接元数据或安全服务端遍历
- **THEN** 任务在进入无法确认的子目录前失败并给出可诊断错误
- **AND** 不以缺省的“非链接”值继续递归

### Requirement: MCP SHALL control existing file operation tasks
The system SHALL expose existing copy, move, and delete tasks through authenticated MCP list, detail, pause, resume, cancel, and delete tools. MCP operations SHALL invoke the same `TaskState` transitions, scheduler signals, recovery data, and validation rules as the application UI and SHALL NOT create a parallel task state machine.

#### Scenario: MCP lists tasks
- **WHEN** a Token with `tasks.read` lists file operation tasks
- **THEN** the response is derived from the same task snapshots shown by the application
- **AND** includes status, progress, runtime metrics, failures, and currently valid control actions

#### Scenario: MCP cancels a task
- **WHEN** a Token with `tasks.control` cancels a running or paused task
- **THEN** the existing scheduler cancellation signal is used
- **AND** runtime cleanup and terminal status follow the same behavior as UI cancellation

#### Scenario: MCP attempts an invalid transition
- **WHEN** an MCP caller pauses a terminal task or resumes a task that is not paused or recoverable
- **THEN** the tool returns a structured invalid-state error
- **AND** the stored task is unchanged

### Requirement: 任务残留归属与完成结果必须可持久恢复

系统 SHALL 为应用控制的复制、移动和下载产物保存可用于清理的任务归属、目标端点、产物用途及完成结果。清理依据 SHALL 在创建或写入产物前建立，并在取得归属及完成操作后更新；尚未确认归属或完成结果的文件 MUST NOT 被当作可删除半成品。系统 SHALL 在取消和应用重启后保留必要的清理依据，且 MUST NOT 根据任务显示进度、文件长度、空目录状态或路径名称单独推断归属及完成情况。

#### Scenario: 并行传输取消后仍能定位所有残留
- **GIVEN** 一个复制任务已经完成部分文件，另有多个文件正在并行写入
- **WHEN** 用户取消任务并重新启动应用
- **THEN** 系统 SHALL 保留所有已跟踪未完成产物的清理依据
- **AND** 已完成文件 SHALL 不进入未完成文件清理范围

#### Scenario: 完成操作和记录更新之间发生中断
- **GIVEN** 最终目标文件已经完整写入或完成交付，但应用未能确认或持久化完成结果
- **WHEN** 用户删除恢复后的任务
- **THEN** 系统 SHALL 验证产物状态或保守保留该文件
- **AND** 系统 MUST NOT 仅凭未更新的进度记录删除可能已完成的文件

### Requirement: 取消必须保持残留清理依据并结束实际写入

系统 SHALL 保持取消与删除为独立操作。主动取消 SHALL 停止派发新操作、取消正在执行的本地与远端操作，并清除原任务的执行恢复数据，使其不再提供“继续任务”；用于之后删除任务的残留清理依据 SHALL 保留。取消本身 MUST NOT 回滚已完成的文件操作，也 MUST NOT 自动执行终态任务删除清理流程。

#### Scenario: 取消任务后删除记录仍可清理半成品
- **GIVEN** 一个已开始执行的任务存在任务拥有的未完成目标文件
- **WHEN** 用户主动取消任务
- **THEN** 原任务 SHALL 不再提供“继续任务”
- **AND** 系统 SHALL 保留残留清理依据，供用户之后删除任务时使用
- **AND** 已产出的文件 SHALL 保留至用户请求删除任务或手动处理

#### Scenario: 暂停或异常失败仍允许恢复
- **WHEN** 任务被暂停、因网络错误失败或因应用退出中断
- **THEN** 系统 SHALL 保留既有恢复数据和未完成产物
- **AND** 系统 MUST NOT 在用户尚未请求删除任务时清理可用于恢复的产物

### Requirement: 删除终态任务仅清理确认属于该任务的未完成产物

用户删除终态任务时，系统 SHALL 清理能够确认仍属于本任务的临时、中转及未完成新文件。系统 MUST 保留完整交付的文件、成功复制的空目录和零字节文件、任务开始前已存在的目标、源文件及其他任务或用户已经接管或修改的产物。仅为未完成操作创建且没有受保护成果的空目录 SHALL 在归属确认后自底向外清理；系统 MUST NOT 递归删除整个目标目录来代替逐项清理。文件已不存在 SHALL 视为该条目清理成功。

#### Scenario: 部分完成的目录复制被删除
- **GIVEN** 100 个文件中 30 个已经成功复制，另有 3 个本任务新建的目标文件只写入了一部分
- **WHEN** 用户取消后删除任务，且 3 个半成品的归属仍可确认
- **THEN** 系统 SHALL 清理这 3 个半成品和相关临时产物
- **AND** 系统 SHALL 保留已完成的 30 个文件
- **AND** 系统 SHALL 在清理成功后移除任务记录及内部数据

#### Scenario: 成功复制的空目录和零字节文件被保留
- **GIVEN** 任务已经成功复制源中的空目录和零字节文件
- **WHEN** 用户删除该任务
- **THEN** 系统 SHALL 保留这些已完成成果
- **AND** 系统 MUST NOT 根据它们为空判定其为残留

#### Scenario: 原有目标或外部修改的文件不被删除
- **GIVEN** 目标文件原本存在，或者跟踪的半成品已被用户或其他任务修改、替换
- **WHEN** 用户删除任务
- **THEN** 系统 MUST NOT 删除原有或已被接管的目标文件
- **AND** 对预期清理但无法再确认归属的条目，系统 SHALL 报告无法清理的路径和原因

#### Scenario: 移动和删除任务的已完成操作被保留
- **GIVEN** 移动任务已完整生成目标副本，或删除任务已经删除部分源数据
- **WHEN** 用户删除任务记录
- **THEN** 系统 SHALL 保留移动任务已经完成的目标文件，包括源仍存在的目标副本
- **AND** 系统 MUST NOT 尝试通过残留清理再次删除源数据或撤销已完成的删除操作

#### Scenario: 旧任务没有可靠清理依据
- **GIVEN** 旧版本创建的任务从未生成残留清单
- **WHEN** 用户删除任务
- **THEN** 系统 SHALL 仅移除任务记录及其内部数据
- **AND** 系统 MUST NOT 扫描目标目录并猜测应删除的文件

#### Scenario: 已有清理依据损坏或版本未知
- **GIVEN** 任务存在残留清单，但内容损坏、读取失败或版本无法识别
- **WHEN** 用户删除任务
- **THEN** 系统 SHALL 保留任务并报告清理依据无法读取
- **AND** 系统 MUST NOT 将读取失败视为空清单或尝试猜测删除外部文件
- **AND** 界面 SHALL 展示清理失败选择弹窗

#### Scenario: 浏览器已接管文件保存
- **GIVEN** 下载产物已经交给浏览器管理，应用无法定位和删除其保存文件
- **WHEN** 用户删除任务
- **THEN** 系统 SHALL 仅处理应用仍控制的临时产物
- **AND** 系统 MUST NOT 声称已清理浏览器保存的文件

### Requirement: 清理必须等待写入停止并可安全重复执行

系统 SHALL 在对外部产物执行清理前确认相关本地、远端及并行写入已停止，并防止同一任务的继续执行与清理同时发生。无法确认远端停止、端点离线或权限不足 SHALL 返回清理失败，而不是删除文件或提前报告清理成功。重复清理 SHALL 只处理尚未清理成功的条目；已完成成果 MUST NOT 因重复请求被删除。

#### Scenario: 取消请求仍在收尾时请求删除
- **GIVEN** 用户已取消任务，但写入或远端取消确认尚未结束
- **WHEN** 用户请求删除任务
- **THEN** 系统 SHALL 等待相关操作停止后再清理
- **AND** 等待失败时 SHALL 保留任务记录与残留清单并报告原因

#### Scenario: 文件已被用户手动清除
- **GIVEN** 一个待清理半成品已被用户手动删除
- **WHEN** 用户删除任务或重试清理
- **THEN** 系统 SHALL 将该条目视为清理成功
- **AND** 系统 MUST NOT 因文件不存在而阻止任务记录删除

### Requirement: 清理失败弹窗必须提供重试和直接删除任务

任意人机交互入口删除终态任务时，如果部分残留未能清理，系统 SHALL 保留任务记录和残留清单，并弹窗展示可确定的失败数量、失败路径及用户可理解的原因；清理依据无法读取而导致数量或路径未知时，系统 SHALL 如实提示无法确定残留文件，MUST NOT 把未知结果显示为零残留或清理成功。弹窗 SHALL 提供“重试清理”和“直接删除任务”两个操作，并明确告知直接删除后未能清理的文件仍会保留。关闭弹窗 SHALL 保留任务及清单。系统 MUST NOT 把跳过清理表述为清理成功。

#### Scenario: 用户重试清理
- **GIVEN** 部分残留已清理成功，部分残留因端点离线而失败
- **WHEN** 用户在失败弹窗中选择“重试清理”
- **THEN** 系统 SHALL 仅重新处理尚未成功的条目并重新验证归属
- **AND** 全部成功时 SHALL 删除任务记录及内部数据
- **AND** 仍有失败时 SHALL 再次展示包含最新失败路径和原因的弹窗

#### Scenario: 用户直接删除任务
- **GIVEN** 清理失败弹窗已说明残留文件会保留
- **WHEN** 用户选择“直接删除任务”
- **THEN** 系统 SHALL 删除任务记录、失败结果、恢复数据和清理清单
- **AND** 系统 MUST NOT 再次删除无法清理的外部文件
- **AND** 即使远端离线或远端停止状态未知，系统 SHALL 在本地任务收尾完成后移除记录，MUST NOT 等待远端重连或重复清理确认
- **AND** 系统 MUST NOT 在稍后重连或重启时后台继续清理这些文件

#### Scenario: 用户关闭失败弹窗
- **WHEN** 用户关闭清理失败弹窗而没有选择重试或直接删除
- **THEN** 系统 SHALL 保留任务记录和残留清单
- **AND** 用户之后 SHALL 能再次请求删除并清理

### Requirement: 各任务删除入口必须遵循一致的清理规则

任务列表、详情弹窗、结果页和批量操作中的终态任务删除 SHALL 使用相同的清理边界和失败选择流程。运行中或暂停中的操作 SHALL 保持“取消任务”语义，不因取消与删除共用图标而自动删除任务。批量删除 SHALL 在清理失败时聚合展示失败任务及路径，重试与直接删除仅作用于本次尚未成功移除的任务。重复点击 SHALL 不产生并行清理或重复弹窗。

#### Scenario: 批量操作包含活跃任务与终态任务
- **GIVEN** 用户选中了运行中、暂停中以及已取消或失败的任务
- **WHEN** 用户执行批量删除操作
- **THEN** 活跃任务 SHALL 仅接收取消请求
- **AND** 终态任务 SHALL 执行残留清理后删除记录
- **AND** 失败弹窗 SHALL 仅包含终态任务清理未成功的结果

#### Scenario: 从结果页删除仍在运行的任务
- **GIVEN** 用户正在查看一个仍运行或暂停的任务结果
- **WHEN** 用户请求移除该任务
- **THEN** 界面 SHALL 执行并明确展示取消任务语义
- **AND** 系统 MUST NOT 直接移除记录或在写入仍进行时清理产物

#### Scenario: 内部成功收尾不会删除成果
- **WHEN** 一个任务完成后被系统自动从任务列表移除
- **THEN** 所有已完成成果 SHALL 保留
- **AND** 内部收尾 MUST NOT 自动触发清理失败选择弹窗

### Requirement: 拖拽来源准备与连接等待 SHALL 共用会话任务
系统 SHALL 在拖拽请求提交时创建一个准备 Task，并在同一 Task 中显示“准备来源”“等待目标连接”或准备失败及原因。该准备任务 SHALL 只存在于当前应用会话，不持久化执行快照或清单；普通文件操作任务的持久化恢复行为 SHALL 保持不变。系统 SHALL 不为准备或等待过程显示独立浮窗。

#### Scenario: 准备阶段切换到连接阶段
- **WHEN** 来源准备完成且目标仍在连接
- **THEN** 准备 Task SHALL 更新阶段但保持任务标识，不创建另一等待任务

#### Scenario: 应用重启
- **WHEN** 应用会话结束并重新启动
- **THEN** 未交接的准备 Task SHALL 不恢复，已提交实际复制 Task SHALL 沿用既有恢复契约

### Requirement: 实际复制交接 SHALL 删除准备任务
实际复制 SHALL 使用独立于准备任务的 Task。系统 SHALL 在实际任务接受复制交接时删除准备 Task，而非等待复制完成；任务所需资源 SHALL 先由执行阶段持有。重复交接通知 SHALL 幂等，交接后的执行失败 SHALL NOT 重新创建准备任务。

#### Scenario: 实际复制仍在执行
- **WHEN** 复制执行器接受请求并开始独立复制任务，而文件仍未复制完成
- **THEN** 准备 Task SHALL 已从任务列表删除，用户 SHALL 只通过实际复制 Task 查看后续进度

#### Scenario: URL 来源复制交接
- **WHEN** URL 来源完成暂存并准备执行真正的目标复制
- **THEN** 系统 SHALL 在实际复制前通知交接并删除准备 Task，且后续失败 SHALL 由执行任务表达

#### Scenario: 重复交接或空提交
- **WHEN** 执行阶段重复发送交接通知或未产生待复制条目
- **THEN** 系统 SHALL 不重复创建准备任务，并清理没有后续执行的请求资源

### Requirement: 会话准备任务 SHALL 使用现有控制入口
准备 Task SHALL 支持既有任务入口的暂停、继续、取消、失败重试和删除。暂停 SHALL 阻止复制交接；重试 SHALL 保持准备任务标识与请求快照，不重复创建或入队；取消或删除失败准备记录 SHALL 同时清理请求与资源。会话准备任务 SHALL 不占用实际复制串行队列而阻塞 URL 来源下载。

#### Scenario: 失败准备任务重试
- **WHEN** 用户从任务入口继续失败的来源准备或连接请求
- **THEN** 系统 SHALL 在同一准备 Task 上重试原请求，不重新读取当前选择来替换来源

#### Scenario: 暂停后恢复
- **WHEN** 用户暂停准备 Task，随后继续任务
- **THEN** 系统 SHALL 在暂停期间不提交复制，恢复后才允许使用原目标进行交接

#### Scenario: 删除失败准备记录
- **WHEN** 用户通过任务入口删除失败准备任务
- **THEN** 系统 SHALL 取消关联请求并释放所持权限和暂存资源，不删除原来源文件

### Requirement: Attached Web file tasks execute on the runtime
When Compose Web is attached to a headless runtime, copy, move, and delete tasks started from the Web UI SHALL be created, persisted, checkpointed, paused, resumed, cancelled, and retried on that runtime using the existing file-operation task rules. The browser SHALL NOT run a second local task executor for those operations. Task lists and progress shown in every attached browser SHALL reflect the runtime executor.

#### Scenario: Copy task survives browser close
- **WHEN** an attached user starts a copy task
- **AND** that browser tab is closed while the task is still running
- **THEN** the runtime continues the task
- **AND** another attached browser can observe progress and control the same task

#### Scenario: Pause from a second browser
- **WHEN** a copy task is running on the runtime
- **AND** a second attached browser pauses the task
- **THEN** the runtime executor pauses
- **AND** the first browser's next snapshot shows the paused state

#### Scenario: Standalone Web is unchanged
- **WHEN** a standalone Web user starts a file operation that only uses in-memory or remote client sources available in the browser
- **THEN** that operation does not require a headless runtime

### Requirement: Cloud upload sessions belong to existing file tasks
可恢复上传 SHALL 归属既有文件任务和清单条目，记录其执行端、连接、目标、源身份及已确认进度。继续任务 SHALL 保留已完成条目并核实会话有效性；敏感上传会话地址和令牌 SHALL NOT 写入普通任务展示、日志或可同步的业务配置。

#### Scenario: Restart and continue a cloud transfer
- **WHEN** 执行端重启后用户继续包含有效上传会话的失败任务
- **THEN** 系统恢复原清单与条目关联，核对服务端偏移后继续，不重新上传已完成的其他条目

#### Scenario: Recover on the wrong Runtime
- **WHEN** 一个任务记录在不拥有其上传会话的其他 Runtime 上被使用
- **THEN** 系统拒绝复用该会话，不向新 Runtime 发送原账号的敏感传输凭据

### Requirement: Advanced transfers preserve cleanup and completion semantics
暂停、继续、取消、失败项重试及删除任务 SHALL 延用已有状态和清理边界。取消或失败 SHALL NOT 删除源文件、成功结果或其他任务产物；提交状态未知时 SHALL 保留核实与恢复信息。加密与版本恢复产生的临时内容 SHALL 同样按所属任务清理。

#### Scenario: Delete a partially successful upload task
- **WHEN** 用户删除部分成功的云盘上传任务并确认残留清理
- **THEN** 系统先停止实际写入，再仅清理确认归属该任务的未完成产物，保留已完成成果

#### Scenario: Retry one failed cloud file
- **WHEN** 用户只重试任务中的失败条目
- **THEN** 已完成条目不重复执行，失败条目使用核实有效的断点或明确的文件级重试方式

### Requirement: Multi-target groups preserve independent task results
批量和多目标操作 SHALL 由既有任务组成可追踪分组，保存组与子任务关联并展示按目标及条目的进度和汇总结果。汇总 SHALL 明确区分全部成功、部分成功、失败、取消及尚待核实，不以任一子任务成功代表全组成功，也不把多份目标传输量显示成单份源文件完成量。

#### Scenario: Two destinations have different outcomes
- **WHEN** 同组的一个目标完成，另一个目标失败
- **THEN** 组结果显示部分成功，两个子任务保留各自进度和结果

#### Scenario: Restore the task group after restart
- **WHEN** 应用恢复保存的多目标任务组
- **THEN** 组和子任务关联、目标快照及已完成结果仍可追踪，不重新创建成功任务

### Requirement: Batch control respects existing task and cleanup boundaries
批量暂停、继续、取消和重试 SHALL 只作用于所选组或条目允许的状态，并传递至实际子任务。重试 SHALL 限于失败或已核实可重试的条目；取消和删除 SHALL 沿用先停写、再按归属清理的规则，保留成功目标、源文件及组外任务。

#### Scenario: Cancel a partially completed group
- **WHEN** 用户取消已有一个目标成功的任务组
- **THEN** 尚未完成的子任务停止，已成功目标和源文件保留，组外任务继续原有状态

#### Scenario: Retry selected failures in a group
- **WHEN** 用户选择组内部分失败条目重试
- **THEN** 仅选中且可安全重试的条目执行，已成功条目及未选择的失败目标不重放

### Requirement: 文件复制依据请求表现自动调速
文件复制 SHALL 根据近期请求响应、实际字节进展和本机资源动态调整请求压力。稳定成功时 SHALL 逐步提速，超时、持续响应恶化或低内存时 SHALL 降低压力。调整 SHALL 受调用方上限、端点能力和在途字节预算约束。系统 SHALL NOT 仅因大文件总传输时间较长判为过载，也 SHALL NOT 将捕获后的失败当作成功样本。

#### Scenario: 稳定请求逐步提速
- **GIVEN** 文件复制的允许并发上限为 4，当前并发为 1
- **WHEN** 连续请求成功且字节进展稳定，本机资源充足
- **THEN** 复制 SHALL 逐步增加有效并发且不超过 4，SHALL NOT 突然突破端点限制

#### Scenario: 超时后降低压力
- **WHEN** 文件复制遇到请求超时或请求延迟持续恶化
- **THEN** 后续请求 SHALL 降低并发或缓冲压力，再按原重试规则处理失败项

#### Scenario: 大文件持续推进
- **WHEN** 一个大文件已传输超过 4 秒但字节进展和请求响应稳定
- **THEN** 系统 SHALL NOT 仅因该文件总耗时降低并发或重新开始传输

#### Scenario: 捕获失败不推动提速
- **WHEN** 调用方捕获一个条目的失败以继续处理其他文件
- **THEN** 共用调速机制 SHALL 仍接收该失败反馈，SHALL NOT 计为成功并提速

### Requirement: 文件复制遵守对应设备的主动反馈
设备文件复制 SHALL 同时遵守本机约束和对应设备的有效传输反馈，包含并发建议、繁忙、退避及接收窗口；两端都是设备时 SHALL 取更保守的约束。同一设备的普通复制与同步 SHALL 共用会话限制，不能各自绕过其并发或在途字节预算。设备恢复后 SHALL 在安全上限内逐步提速。

#### Scenario: 对端主动降低并发
- **GIVEN** 对应设备已协商支持实时传输反馈
- **WHEN** 它将推荐并发从 4 降为 1 或报告繁忙
- **THEN** 复制 SHALL 在后续请求派发前降低压力，SHALL NOT 为降并发而重复传输已完成内容

#### Scenario: 两端约束不同
- **WHEN** 源设备允许并发 4，而目标设备只允许并发 1
- **THEN** 该复制 SHALL 按更保守的目标端约束派发请求

#### Scenario: 接收窗口耗尽
- **WHEN** 某个文件流没有可用接收信用量
- **THEN** 该流 SHALL 停止发送数据，直到获得有效信用更新；其他流和控制请求仍遵守各自的限制继续工作

#### Scenario: 多任务共享设备预算
- **WHEN** 普通复制与两个同步任务同时使用同一设备会话
- **THEN** 三者的合计压力 SHALL 受该会话协商的并发和在途字节限制约束
- **AND** 该设备的反馈 SHALL NOT 限制无关设备的任务

### Requirement: 调速等待保留文件任务控制语义
调速 SHALL 保留现有文件复制的暂停、取消、失败重试、检查点和恢复语义。合法退避本身 SHALL NOT 计为文件失败，但持续没有字节进展 SHALL 仍受停滞超时约束，状态消息 SHALL NOT 伪造传输进展。暂停或取消 SHALL 停止新请求并结束本任务的退避或信用等待，SHALL NOT 关闭无关文件流。

#### Scenario: 退避期间取消
- **GIVEN** 文件复制正在等待对端要求的退避
- **WHEN** 用户取消任务
- **THEN** 等待 SHALL 可取消，任务 SHALL 不派发新的请求，也 SHALL NOT 等待退避结束才处理取消

#### Scenario: 持续繁忙但没有字节进展
- **WHEN** 对端持续更新繁忙状态而文件一直没有字节进展，达到任务配置的停滞超时
- **THEN** 该次尝试 SHALL 按超时失败处理，SHALL NOT 因收到状态消息而无限延长

#### Scenario: 调速后恢复复制
- **WHEN** 一个任务经过降速、暂停并恢复
- **THEN** 已完成条目和已提交检查点 SHALL 保持有效，SHALL NOT 仅因调速而从头重传
