# manage-sync-tasks Specification

## Purpose
TBD - created by archiving change add-local-device-network-sync. Update Purpose after archive.
## Requirements
### Requirement: Sync capability entry and pages
The system SHALL provide a `Sync` capability entry and SHALL expose three sync pages: `Create Sync`, `Sync Management`, and `Run Preview`.
`Create Sync` SHALL be used for both creating and editing sync tasks.
Run details SHALL be presented as part of `Sync Management`.
`Run Preview` SHALL be opened from a task in `Sync Management`, from a pending confirmation, or before a run that requires confirmation.

#### Scenario: Open create sync page
- **WHEN** the user chooses to add a sync task
- **THEN** the system opens the `Create Sync` page

#### Scenario: Open sync management page
- **WHEN** the user opens sync from navigation
- **THEN** the system opens the `Sync Management` page

#### Scenario: Open run preview
- **WHEN** the user chooses to preview a task in `Sync Management`
- **THEN** the system opens the `Run Preview` page for that task without modifying either endpoint

### Requirement: Local Device Network mutual sync scope
The system SHALL allow sync tasks between `Local`, `Device`, and `Network` endpoints when source and target resolve to different effective locations.
The supported directed pairs SHALL include `Local -> Device`, `Device -> Local`, `Local -> Network`, `Network -> Local`, `Device -> Network`, `Network -> Device`, and `Network -> Network`.
The system SHALL reject configurations where source and target resolve to the same endpoint and path.
The system SHALL reject configurations where source and target resolve to the same endpoint and the target path is inside the source path.

#### Scenario: Create Local to Device sync task
- **WHEN** the user selects Local as source and Device as target with valid paths
- **THEN** the system saves the sync task

#### Scenario: Create Network to Network sync task
- **WHEN** the user selects Network as source and Network as target with different effective paths
- **THEN** the system saves the sync task

#### Scenario: Reject identical endpoint and path
- **WHEN** source and target are the same endpoint and effective path
- **THEN** the system blocks saving and shows a validation error

#### Scenario: Reject nested target path on same endpoint
- **WHEN** source and target are the same endpoint and the target path is inside the source path
- **THEN** the system blocks saving and shows a validation error

### Requirement: One-way sync task model
Each sync task SHALL have one source and one target. Bidirectional mode syncs both ways; other modes transfer only from source to target.
Saving a non-bidirectional task whose source and target overlap the target and source of another non-bidirectional task run by the current device SHALL show a back-and-forth copy warning that offers bidirectional mode, and SHALL save only after the user confirms.
Locations overlap when they share an endpoint and one path equals or contains the other.

#### Scenario: Configure bidirectional behavior
- **GIVEN** an update task syncs `Local:/docs` to `Network N:/backup`
- **WHEN** the user saves a second update task that syncs `Network N:/backup` to `Local:/docs`
- **THEN** the system warns that the two tasks can copy files back and forth
- **AND** offers to switch the task being edited to bidirectional mode
- **AND** saves the second task in update mode only after the user confirms

#### Scenario: Warn when reverse paths are nested
- **GIVEN** an update task syncs `Local:/docs` to `Network N:/backup`
- **WHEN** the user saves an update task that syncs `Network N:/backup/2024` to `Local:/docs/archive`
- **THEN** the system shows the same reverse task warning

#### Scenario: Cancel saving after the warning
- **WHEN** the user dismisses the reverse task warning without confirming
- **THEN** the task is not saved and the form keeps the user's input

#### Scenario: Save an unrelated task without warning
- **WHEN** the user saves a task whose source and target do not overlap the target and source of any other task assigned to the current device
- **THEN** the system saves the task without the reverse task warning

#### Scenario: Save a bidirectional task without warning
- **WHEN** the user saves a bidirectional task between `Local:/docs` and `Network N:/backup`
- **THEN** the system saves the task without the reverse task warning

### Requirement: Create sync form fields and validation
The `Create Sync` page SHALL collect task name, enabled state, source endpoint, target endpoint, source path, target path, conflict policy, include-subdirectory option, filter rules, schedule settings, retry limit, timeout, and concurrency.
The page SHALL validate required fields, connectivity, and permission/auth readiness before allowing save.

#### Scenario: Save valid sync form
- **WHEN** all required fields are valid and endpoint checks pass
- **THEN** the sync task is persisted

#### Scenario: Save blocked by auth failure
- **WHEN** target endpoint auth validation fails
- **THEN** save is blocked and an actionable error is shown

### Requirement: Sync management list and operations
The `Sync Management` page SHALL list sync tasks with name, source-target pair, enabled state, last run, next run, and latest result.
The page SHALL provide list filtering by keyword, source type, target type, task enabled state, run status, and schedule type.
The page SHALL support sorting by update time, task name, and latest run status.
The page SHALL support both single-item operations (run now, pause/resume, edit, duplicate config, delete) and batch operations (run, pause/resume, delete) through selection mode.

#### Scenario: Filter tasks by run status
- **WHEN** the user filters to `Running`
- **THEN** the list shows only tasks in queued or running states

#### Scenario: Filter tasks by endpoint type
- **WHEN** the user filters source type to `Device` and target type to `Network`
- **THEN** the list shows only tasks whose source is device and target is network

#### Scenario: Sort tasks by status
- **WHEN** the user selects sort field `Status`
- **THEN** tasks are ordered by latest run status according to configured direction

#### Scenario: Batch pause selected tasks
- **WHEN** the user selects multiple enabled tasks and runs batch pause
- **THEN** all selected tasks are updated to disabled
- **AND** future schedule triggers are skipped until resumed

#### Scenario: Run task now
- **WHEN** the user selects Run Now for an enabled sync task
- **THEN** the task enters queued/running state and execution starts

#### Scenario: Pause scheduled task
- **WHEN** the user pauses an enabled scheduled task
- **THEN** future schedule triggers are skipped until resumed

### Requirement: Incremental copy execution semantics
In update mode, sync execution SHALL copy new and changed items from source to target without modifying or deleting any source item and without deleting any target item.
Directory sync SHALL support recursive traversal and optional empty-directory creation.
The system SHALL support conflict policies `REPLACE`, `SKIP`, and `RENAME` in update mode, and `SKIP` and `RENAME` in backup-then-clean-source mode.
Mirror, backup-then-clean-source, and bidirectional modes SHALL follow the `sync-task-modes` capability.

#### Scenario: Incremental file copy
- **WHEN** a source file is new or changed compared to target
- **THEN** the file is copied to target according to conflict policy

#### Scenario: Keep source after sync
- **WHEN** an update-mode sync run completes successfully
- **THEN** source files remain unchanged
- **AND** target files that do not exist in the source remain in place

### Requirement: Device Network transfer strategy
For `Device <-> Network` and `Network -> Network` sync tasks, the system SHALL execute file transfer through a local staging workflow.
The system SHALL clean up staging files after the run completes or is canceled.

#### Scenario: Device to Network via local staging
- **WHEN** a `Device -> Network` sync run transfers files
- **THEN** files are first staged locally and then uploaded to network target

#### Scenario: Network to Network via local staging
- **WHEN** a `Network -> Network` sync run transfers files
- **THEN** files are first staged locally and then uploaded to the target network path

### Requirement: Run lifecycle and resilience
The system SHALL track run lifecycle states including `QUEUED`, `RUNNING`, `SUCCESS`, `PARTIAL_SUCCESS`, `FAILED`, and `CANCELED`.
A single file failure SHALL NOT abort the full run.
The system SHALL support canceling active runs and retrying failed items.
The system SHALL prevent concurrent active runs for the same task.

#### Scenario: Partial success run
- **WHEN** some files fail while others succeed
- **THEN** the run ends with `PARTIAL_SUCCESS`
- **AND** failed items are recorded for retry

#### Scenario: Reject duplicate active run
- **WHEN** the same task is triggered while already running
- **THEN** the system rejects or deduplicates the trigger per task lock policy

### Requirement: Sync run visibility and logs
The system SHALL provide per-run progress, throughput, counters, and per-item results in Sync Management details.
The system SHALL log failure reasons with sanitized messages and SHALL NOT expose secrets such as passwords or tokens.

#### Scenario: View run details
- **WHEN** the user opens run details for a sync task
- **THEN** progress, counts, and failed item reasons are shown

#### Scenario: Sanitized error logging
- **WHEN** an endpoint operation fails with sensitive auth data in context
- **THEN** logs redact secrets before persisting or displaying

### Requirement: Sync task Pro synchronization

Sync task definitions SHALL be included in Pro configuration synchronization when the user is signed in.
Sync run history, per-item results, runtime queues, checkpoints, and logs SHALL remain local-only.

#### Scenario: Sync task definition is uploaded
- **WHEN** a signed-in user creates, edits, deletes, pauses, or resumes a sync task
- **THEN** the sync task definition snapshot is saved through the Pro settings API

#### Scenario: Sync task definition is restored
- **WHEN** a signed-in user pulls a valid sync task snapshot
- **THEN** sync task definitions are restored into the local sync task store

#### Scenario: Sync run history is not restored
- **WHEN** a sync task snapshot is applied
- **THEN** existing remote run history is not applied because it is not part of the snapshot

### Requirement: Task-level Ignore file configuration
The Create Sync page SHALL place an advanced Ignore switch above the simple filter rules, SHALL default it to disabled, and SHALL allow the user to select one or more supported regular Ignore files that exist directly in the configured source root.
Advanced Ignore SHALL be valid only for directory sources and SHALL load selected files from the configured source root.
The switch, description, selection summary, and selection action SHALL be presented as one compact flat settings group rather than a detached full-size action button.
The header SHALL use the same flat row layout, text style, switch placement, and horizontal bounds as the adjacent Include subdirectories and Sync empty directories settings.
The file-selection entry SHALL use the same horizontal bounds without extra start or end inset, while retaining sufficient vertical spacing and touch height.
The group SHALL NOT add a card outline or distinct container background.
Only the Switch control itself SHALL change whether Advanced Ignore is enabled; tapping the title, description, or surrounding row SHALL NOT toggle it.
The selection entry and its trailing action icon SHALL be hidden when the source root contains no supported Ignore files.
Changing the source endpoint type, source endpoint reference, or source root path SHALL immediately clear every selected and draft Ignore file name and close the selection dialog, including while Advanced Ignore is disabled.
The system SHALL reject saving an enabled advanced Ignore configuration with no selected file names, unsupported file names, or selected files that are absent from the source root at save time.
Disabling advanced Ignore SHALL preserve the selected names in the task while preventing those files from affecting execution.

#### Scenario: Enable advanced Ignore with selected files
- **WHEN** the user enables advanced Ignore for a directory source and selects one or more supported Ignore file names
- **THEN** the system saves the switch and selected names with the sync task

#### Scenario: Reject empty Ignore selection
- **WHEN** the user enables advanced Ignore without selecting an Ignore file
- **THEN** the system blocks saving and shows an actionable validation error

#### Scenario: List only existing source-root Ignore files
- **WHEN** the user enables advanced Ignore and the configured source root contains a subset of the supported Ignore file names
- **THEN** the selection dialog lists only supported regular files that exist directly in that source root

#### Scenario: Hide selection entry without candidates
- **WHEN** the user enables advanced Ignore and the configured source root contains no supported Ignore files
- **THEN** the page does not show the Ignore file selection entry or its action icon

#### Scenario: Align advanced Ignore with adjacent settings
- **WHEN** the page renders the advanced Ignore group above the simple filter rules
- **THEN** its title and Switch use the same horizontal bounds and visual treatment as the Include subdirectories and Sync empty directories settings
- **AND** the group and its file-selection row have no card outline or distinct container background
- **AND** the file-selection row adds no horizontal inset while retaining vertical breathing room

#### Scenario: Toggle only from the switch
- **WHEN** the user taps the Advanced Ignore title, description, or unused area in their row
- **THEN** the enabled state does not change
- **WHEN** the user taps the Advanced Ignore Switch
- **THEN** the enabled state toggles

#### Scenario: Clear selection when the source changes
- **WHEN** the user changes the source endpoint type, source endpoint, or source root path after selecting Ignore files
- **THEN** the page immediately clears all selected and draft Ignore file names
- **AND** closes any open Ignore file selection dialog
- **AND** discovers candidates from the new source without restoring the previous selection

#### Scenario: Reject a stale selection during save
- **WHEN** a previously selected Ignore file is absent from the configured source root at save time
- **THEN** the system blocks saving and identifies the missing Ignore file

#### Scenario: Preserve selections while disabled
- **WHEN** the user disables advanced Ignore after selecting Ignore files
- **THEN** the task retains the selected names but executes without applying them

### Requirement: Strict Ignore file loading
Before performing any target mutation, an advanced-Ignore run SHALL read every selected Ignore file from the source root using the source endpoint.
The system SHALL support Local, Device, and Network directory sources and SHALL combine multiple selected files in the system-defined stable order.
If any selected file is missing, exceeds the supported size, or cannot be read, the run SHALL fail before creating, copying, replacing, renaming, or deleting any target item.

#### Scenario: Load Ignore files from a remote source
- **WHEN** a Device or Network source exposes every selected Ignore file at its source root
- **THEN** the system reads and applies those files before planning target operations

#### Scenario: Fail closed for an unreadable Ignore file
- **WHEN** any selected Ignore file is missing or unreadable
- **THEN** the run fails with an actionable message
- **AND** the target receives no mutation from that run

### Requirement: Combined sync filtering semantics
Advanced Ignore rules and the existing simple filter rules SHALL be cumulative, and a path matched by either mechanism SHALL be excluded.
The system SHALL prune an ignored directory and its descendants, SHALL exclude each selected Ignore file itself, and SHALL preserve target paths corresponding to ignored source paths in any execution mode that can delete target content.
Advanced Ignore SHALL use the existing supported syntax for comments, negation, root anchoring, directory rules, single-star globs, and recursive double-star globs.

#### Scenario: Exclude a path matched by either rule system
- **WHEN** a path matches a simple filter rule or an enabled advanced Ignore rule
- **THEN** the system excludes that path from the sync plan

#### Scenario: Prune an ignored directory
- **WHEN** an enabled advanced Ignore rule matches a source directory
- **THEN** the system does not traverse or transfer that directory or any descendant

#### Scenario: Protect an ignored target path
- **WHEN** a deletion-capable sync execution compares the target with a source tree containing ignored paths
- **THEN** the system does not delete the corresponding target paths merely because they were omitted from the source snapshot

### Requirement: Ignore rule refresh during repeated execution
Each manual or scheduled run SHALL reload the selected Ignore files before scanning the source.
If directory-watch synchronization is available, changes to a selected Ignore file SHALL reload the matcher and request reconciliation while the Ignore file itself remains excluded from transfer.

#### Scenario: Apply edited rules on the next run
- **WHEN** a selected Ignore file changes after one run completes
- **THEN** the next manual or scheduled run uses the updated rules

#### Scenario: Reconcile after a watched Ignore file changes
- **WHEN** a directory-watch task observes a change to one of its selected Ignore files
- **THEN** the system reloads all selected rules and reconciles affected source and target paths

### Requirement: Unified storage participates according to endpoint permissions
系统 SHALL 将第一阶段新增来源按实际能力接入既有单向增量同步。可读来源可作为源端点，目标必须可写；HTTP/HTTPS 目录仅可作为源端点。既有过滤、冲突策略、同位置与子目录防护、单任务互斥及源文件保留规则 SHALL 保持有效。

#### Scenario: Synchronize between two cloud accounts
- **WHEN** 用户选择已授权且能力匹配的不同云盘账号作为源和目标
- **THEN** 系统按既有调度与增量复制语义执行，源文件保留

#### Scenario: Select a read-only destination
- **WHEN** 用户选择 HTTP 目录或没有写权限的账号作为目标
- **THEN** 保存和执行均拒绝该配置并说明原因

### Requirement: Sync preserves remote identities and authorization failures
同步扫描、执行及失败项重试 SHALL 保留连接、盘或资料库及稳定远端条目标识，不能仅凭显示路径混淆同名文件。授权失效 SHALL 作为明确失败记录并允许重新授权后重试；失败的扫描 SHALL NOT 当作空目录或触发目标数据删除。

#### Scenario: Duplicate names exist in a cloud folder
- **WHEN** 同一目录返回两个名称相同但标识不同的文件
- **THEN** 两个源条目独立记录并依照冲突策略处理，不被扫描去重或错误恢复到另一条目

#### Scenario: Access expires during enumeration
- **WHEN** 同步列举远端目录时账号授权失效
- **THEN** 本次运行记录实际错误，已完成条目保留，重新授权不改变该任务的连接身份

### Requirement: Backup policies reuse existing sync controls
系统 SHALL 在既有同步管理入口配置和管理备份规则，沿用过滤、计划、并发限制、暂停、立即运行、取消和失败项重试。每个目标 SHALL 对应可追踪的单向执行，不增加另一套互不关联的调度状态；运行记录 SHALL 关联规则版本、本次目标和各目标结果。

#### Scenario: Pause a backup policy
- **WHEN** 用户暂停已启用的备份规则
- **THEN** 之后的计划触发被跳过，已有运行通过原有控制入口继续管理

#### Scenario: Inspect a partial backup
- **WHEN** 用户打开一个部分成功的备份运行
- **THEN** 显示各目标的结果、失败原因及可重试条目，而不是单一成功标记

### Requirement: Editing policies preserves active run snapshots
备份规则的编辑、默认目标变化或推荐排序变化 SHALL 不修改已经接受的运行。目标规则 SHALL 仅在规则已配置的候选集合内解析；缺失匹配目标时 SHALL 记录未执行原因，不自动扩大集合或启用其他账号。

#### Scenario: Edit destinations while a run is active
- **WHEN** 用户在规则运行期间修改其目标集合
- **THEN** 当前运行保留原目标快照，新目标只作用于后续运行

#### Scenario: No configured target is eligible
- **WHEN** 规则的全部候选目标离线、失权或不满足已知大小限制
- **THEN** 本次运行显示不能执行的原因，不向候选集合外的目标备份

### Requirement: 同步文件变化判断
系统 SHALL 在源条目与目标条目类型不同、文件大小不同，或源文件修改时间比目标文件晚超过 2 秒时，判定该文件已变化，并按冲突策略处理；否则 SHALL 判定为无变化并跳过。任一端修改时间未知且大小相同时，系统 SHALL 判定为无变化。

#### Scenario: 时间精度差异不触发复制
- **GIVEN** 源文件与目标文件大小相同
- **WHEN** 目标端只保存到秒，目标文件的修改时间因此比源文件早 0.8 秒
- **THEN** 系统 SHALL 判定为无变化，不复制该文件

#### Scenario: 源文件修改后复制
- **WHEN** 源文件与目标文件大小相同，源文件的修改时间比目标文件晚 10 秒
- **THEN** 系统 SHALL 判定为已变化，并按冲突策略处理

#### Scenario: 文件大小不同
- **WHEN** 源文件与目标文件大小不同
- **THEN** 系统 SHALL 判定为已变化，不论两端修改时间的先后

### Requirement: 复制后保留修改时间
文件复制成功后，目标端支持设置修改时间时，系统 SHALL 将目标文件的修改时间设为源文件的修改时间。支持范围为本机、SFTP、SMB（iOS 除外），以及支持设置修改时间的 FTP 服务器；WebDAV、S3 和设备端不在范围内。目标端不支持或设置失败时，该文件 SHALL 仍记为复制成功，运行 SHALL 继续。源文件的修改时间未知时，系统 SHALL NOT 设置目标文件的修改时间。

#### Scenario: 复制到 SFTP 后保留修改时间
- **WHEN** 本机文件复制到 SFTP 目标
- **THEN** 目标文件的修改时间 SHALL 等于源文件的修改时间，精度以 SFTP 支持的为准

#### Scenario: 目标端不支持设置修改时间
- **WHEN** 文件复制到 S3 目标
- **THEN** 该文件 SHALL 记为复制成功
- **AND** 源文件没有再修改时，下一次运行 SHALL 判定该文件无变化

#### Scenario: 互为反向的任务不再来回复制
- **GIVEN** 当前设备上有本机目录与 SFTP 目录之间互为反向的两个任务，用户已确认保存
- **WHEN** 两个任务各运行一次后再次运行，期间两端都没有修改文件
- **THEN** 两个任务 SHALL 都不复制任何文件

### Requirement: 运行前连接源端与目标端
每次运行开始扫描前，源端或目标端是未连接的设备或网络盘时，系统 SHALL 尝试连接该端点并最多等待 30 秒。连接失败或超时时，系统 SHALL 将本次运行记录为失败，注明失败的是源端还是目标端以及原因，并 SHALL NOT 修改目标端。

#### Scenario: 定时运行时自动连接源设备
- **GIVEN** 任务的源端是一台已发现但未连接的设备
- **WHEN** 任务到期运行
- **THEN** 系统 SHALL 先连接该设备，连接成功后再扫描源端

#### Scenario: 源设备无法连接
- **WHEN** 源设备在 30 秒内没有连接成功
- **THEN** 本次运行 SHALL 记录为失败，并注明源设备连接失败
- **AND** 目标端 SHALL 保持不变

#### Scenario: 网络盘认证失败
- **WHEN** 目标网络盘因认证失败无法连接
- **THEN** 本次运行 SHALL 记录为失败并说明认证失败，记录中 SHALL NOT 包含密码等凭据

### Requirement: 单个文件的自动重试、超时与并发
系统 SHALL 按任务的重试次数、超时和并发数传输文件。单个文件失败后，系统 SHALL 在本次运行内最多自动重试指定次数；一次尝试连续没有传输进展超过超时时间时，SHALL 视为该次尝试失败；同时传输的文件数 SHALL 不超过并发数。目标文件由失败的尝试新建时，系统 SHALL 在重试前和最终失败时删除这个不完整的文件。重试次数为 0–5，默认 1；超时为 0（不限制）或 30–3600 秒，默认 120 秒；并发数为 1–8，默认 1。

#### Scenario: 重试后成功
- **GIVEN** 任务的重试次数为 1
- **WHEN** 一个文件第一次传输失败，第二次成功
- **THEN** 该文件 SHALL 记为复制成功，本次运行不计入失败

#### Scenario: 重试用尽
- **GIVEN** 任务的重试次数为 1
- **WHEN** 一个文件两次传输都失败
- **THEN** 该文件 SHALL 记为失败，并保留最后一次失败的原因

#### Scenario: 传输停滞超时
- **GIVEN** 任务的超时为 120 秒
- **WHEN** 一个文件的传输连续 120 秒没有进展
- **THEN** 系统 SHALL 停止该次尝试并视为失败，再按剩余的重试次数重试

#### Scenario: 限制同时传输的文件数
- **GIVEN** 任务的并发数为 3
- **WHEN** 一次运行需要传输 10 个文件
- **THEN** 任一时刻同时传输的文件 SHALL 不超过 3 个

#### Scenario: 失败后不留下不完整的文件
- **GIVEN** 目标端原本没有 `video.mp4`
- **WHEN** `video.mp4` 复制到网络盘的过程中失败，且重试也失败
- **THEN** 系统 SHALL 删除目标端不完整的 `video.mp4`
- **AND** 下一次运行 SHALL 把它当作新文件复制，不按冲突处理

#### Scenario: 取消时不再重试
- **WHEN** 用户取消正在运行的任务
- **THEN** 系统 SHALL 停止进行中的传输，SHALL NOT 再重试或开始新的文件

#### Scenario: 已有任务使用默认值
- **WHEN** 系统加载本变更之前创建的任务
- **THEN** 这些任务 SHALL 使用默认的重试次数、超时和并发数

### Requirement: 只重试失败项
用户在一次运行的详情中选择“重试失败项”时，系统 SHALL 只处理该次运行记录的失败条目，并 SHALL 将其记为一次新的运行，触发方式为重试。重试时，系统 SHALL 重新读取两端状态，并按任务当前的过滤规则、Ignore 和冲突策略处理每个条目。该次运行在列出条目之前就已失败，或其失败条目记录不可用时，系统 SHALL 改为运行整个任务，并告知用户。

#### Scenario: 只重试失败的文件
- **GIVEN** 一次运行中 1000 个文件复制成功、2 个文件失败
- **WHEN** 用户在该次运行的详情中选择“重试失败项”
- **THEN** 新运行 SHALL 只处理这 2 个文件
- **AND** 新运行的触发方式 SHALL 显示为重试

#### Scenario: 失败文件已从源端删除
- **WHEN** 重试时某个失败文件在源端已不存在
- **THEN** 该条目 SHALL 记为跳过，并注明源文件已不存在

#### Scenario: 整次运行失败后重试
- **GIVEN** 一次运行因源设备无法连接而失败
- **WHEN** 用户选择重试
- **THEN** 系统 SHALL 运行整个任务，并告知用户将重新同步全部内容

### Requirement: 运行结果分类与传输统计
每次运行 SHALL 分别统计复制、重命名后复制、新建目录、无变化、因冲突跳过和失败的条目数，并记录传输字节数和传输阶段耗时。运行详情 SHALL 显示这些计数、传输字节数和平均传输速度。无变化的条目 SHALL 只计数，不写入明细。失败条目 SHALL 单独保存，最多 10000 条，不占用其余明细的条数上限；其余明细 SHALL 优先保留实际发生的变更。没有变更也没有失败的运行，结果 SHALL 显示为“无变化”。

#### Scenario: 大目录中只有少量变化
- **GIVEN** 源目录有 5000 个文件，其中 3 个是新文件，其余与目标端相同
- **WHEN** 运行完成
- **THEN** 结果 SHALL 显示复制 3、无变化 4997
- **AND** 明细 SHALL 只列出这 3 个复制的文件

#### Scenario: 没有任何变化
- **WHEN** 一次运行没有复制、新建目录或失败的条目
- **THEN** 运行结果和任务的最近结果 SHALL 显示为“无变化”

#### Scenario: 大量失败不会被截断
- **GIVEN** 一次运行有 500 个文件复制成功、300 个文件失败
- **WHEN** 用户查看该次运行
- **THEN** 300 个失败条目 SHALL 全部保存，并都能用于重试失败项

#### Scenario: 失败条目超过上限
- **WHEN** 一次运行有 12000 个文件失败
- **THEN** 运行记录 SHALL 保存 10000 个失败条目，并注明还有 2000 个未保存
- **AND** 对该次运行选择重试失败项时，系统 SHALL 改为运行整个任务，并告知用户

#### Scenario: 显示传输量和速度
- **WHEN** 一次运行在 50 秒的传输阶段内传输了 100 MB
- **THEN** 运行详情 SHALL 显示传输量 100 MB 和平均速度约 2 MB/s

### Requirement: 定时运行互不阻塞
到期的定时任务 SHALL 各自开始运行，一个任务运行时间长 SHALL NOT 推迟其他到期任务的开始。所有触发方式合计 SHALL 最多同时运行 2 个同步任务，超出的运行 SHALL 显示为排队并按触发顺序开始，排队中的运行 SHALL 可以取消。同一任务 SHALL NOT 同时存在两个排队或运行中的运行。

#### Scenario: 长时间运行的任务不阻塞其他任务
- **GIVEN** 任务 A 正在运行，需要较长时间，且没有其他任务在运行
- **WHEN** 任务 B 到期
- **THEN** 任务 B SHALL 立即开始运行，不等待任务 A 结束

#### Scenario: 达到同时运行上限
- **GIVEN** 已有 2 个同步任务正在运行
- **WHEN** 用户手动运行第 3 个任务
- **THEN** 第 3 个任务 SHALL 显示为排队，并在其中一个运行结束后开始

#### Scenario: 取消排队中的运行
- **WHEN** 用户取消一个排队中的运行
- **THEN** 该运行 SHALL 不再开始，并记为已取消

#### Scenario: 排队或运行中再次触发
- **WHEN** 一个排队或运行中的任务再次到期，或被再次手动运行
- **THEN** 系统 SHALL NOT 为该任务创建第二个运行

### Requirement: 同步任务的执行设备
每个同步任务 SHALL 记录执行它的设备及该设备名称。新建或复制的任务 SHALL 由当前设备执行；没有执行设备记录的已有任务 SHALL 在加载时改由当前设备执行。只有执行设备 SHALL 运行该任务，包括手动、定时、重试和自动化工具触发。在其他设备上，系统 SHALL 标明任务由哪台设备执行，并 SHALL 只提供查看、复制、删除和接管操作。

#### Scenario: 新建任务由当前设备执行
- **WHEN** 用户在电脑 A 上新建任务
- **THEN** 任务 SHALL 记录由电脑 A 执行

#### Scenario: 其他设备不运行任务
- **GIVEN** 一个由电脑 A 执行的任务经配置同步出现在手机 B 上
- **WHEN** 该任务在手机 B 上到期
- **THEN** 手机 B SHALL NOT 运行该任务
- **AND** 手机 B 的列表 SHALL 显示该任务由电脑 A 执行，且不提供运行、暂停、恢复和编辑操作

#### Scenario: 批量操作跳过其他设备的任务
- **WHEN** 用户在手机 B 上批量运行、暂停或恢复的任务中包含由电脑 A 执行的任务
- **THEN** 系统 SHALL 只处理由手机 B 执行的任务，并提示跳过的任务数量

#### Scenario: 复制其他设备的任务
- **WHEN** 用户在手机 B 上复制一个由电脑 A 执行的任务
- **THEN** 新任务 SHALL 由手机 B 执行，原任务保持不变

#### Scenario: 已有任务升级后继续运行
- **WHEN** 当前设备加载本变更之前创建、没有执行设备记录的任务
- **THEN** 这些任务 SHALL 由当前设备执行，并保留原有的定时设置

#### Scenario: 通过 Web 管理宿主设备
- **WHEN** 用户在连接到宿主设备 H 的 Web 管理页面中新建任务
- **THEN** 任务 SHALL 记录由宿主设备 H 执行，因为任务中的本机文件是 H 上的文件

### Requirement: 接管其他设备的任务
用户 SHALL 能在当前设备上接管由其他设备执行的任务。接管 SHALL 在创建同步页打开该任务；用户保存后，系统 SHALL 执行与新建任务相同的校验，并确认源路径在当前设备上存在，通过后任务 SHALL 改由当前设备执行。原执行设备收到更新后的任务后 SHALL 停止运行它。用户取消接管时，任务 SHALL 保持不变。

#### Scenario: 接管并保存
- **WHEN** 用户在手机 B 上接管由电脑 A 执行的任务，确认路径后保存
- **THEN** 任务 SHALL 改由手机 B 执行
- **AND** 电脑 A 收到更新后的任务后 SHALL 不再运行它

#### Scenario: 接管时源路径在本机不存在
- **WHEN** 用户接管任务时，任务的源路径在当前设备上不存在
- **THEN** 系统 SHALL 阻止保存，并提示源路径不可用

#### Scenario: 取消接管
- **WHEN** 用户打开接管后没有保存就返回
- **THEN** 任务 SHALL 仍由原设备执行，且配置不变

### Requirement: 同步复用文件复制的动态调速
更新、镜像、备份后清理源端和双向模式的实际复制 SHALL 复用普通文件复制的执行及调速能力，自动根据请求响应和字节进展调整压力，同时遵守对端有效的繁忙、并发、退避和接收反馈。调速 SHALL NOT 改变冲突策略、基线、预览授权及删除保护，SHALL NOT 仅因速度变化重新开始已完成的复制。

#### Scenario: 四种模式保持相同调速行为
- **WHEN** 任一同步模式向设备复制文件，设备主动降低接收能力
- **THEN** 该复制 SHALL 像普通文件复制一样减少后续压力，并在设备恢复后逐步提速
- **AND** 任务的冲突策略、基线更新和删除保护 SHALL 继续生效

#### Scenario: 同步与普通复制共用设备约束
- **WHEN** 同一设备同时承接普通复制和同步
- **THEN** 它们 SHALL 共用设备会话的接收和并发约束，SHALL NOT 因任务类型不同突破设备预算

### Requirement: 同步并发设置表示上限
任务的并发设置 SHALL 表示最大文件并发，范围仍为 1–8、默认 1，编辑页 SHALL 说明实际并发会自动调整。实际请求 SHALL 同时受该上限、本机资源、相关两端设备反馈与会话能力限制，取更保守值；并发降至 1 时字节流 SHALL 仍遵守接收窗口。动态调速 SHALL NOT 提高同时运行 2 个同步任务的既有上限。

#### Scenario: 设置上限不强制占满
- **GIVEN** 任务最大文件并发为 8，目标设备当前只允许 2
- **WHEN** 任务开始或准备派发后续文件
- **THEN** 任务 SHALL 按不超过 2 的有效并发运行，恢复后也 SHALL 不超过任务上限 8

#### Scenario: 单文件仍受设备反馈约束
- **GIVEN** 任务最大文件并发为 1
- **WHEN** 目标设备的接收信用量耗尽
- **THEN** 当前文件 SHALL 等待接收窗口恢复，SHALL NOT 继续堆积无界缓冲

### Requirement: 同步显示实际调速状态
同步管理页和运行详情 SHALL 使用共用复制统计展示实际传输速度及当前文件并发，并在降速或等待时说明设备繁忙、等待接收或退避等原因。实时状态 SHALL 只属于本次本机运行，SHALL NOT 写入任务配置或 Pro 快照；界面 SHALL NOT 将并发上限显示为当前并发，也 SHALL NOT 将调速等待显示成已完成或已失败。

#### Scenario: 对端繁忙时展示原因
- **WHEN** 一个同步任务因对端繁忙进入退避
- **THEN** 界面 SHALL 显示实际速度、当前并发及等待原因，并在恢复后更新，SHALL NOT 仅因退避显示同步失败

### Requirement: 模式与删除保护设置
创建同步页 SHALL 提供模式选择，并用一句话说明每种模式会修改哪一端。选择镜像或双向模式时，SHALL 提供回收目录开关（默认开启）、保留天数和删除阈值；选择双向模式时，SHALL 提供冲突处理方式；选择备份后清理源端模式时，冲突策略 SHALL 只能为重命名（默认）或跳过。保存时，系统 SHALL 校验：镜像要求目标端允许删除，备份后清理源端要求源端允许删除，双向要求两端都可读、可写并允许删除，除更新模式外都要求两端是目录。

#### Scenario: 源端不允许删除
- **WHEN** 用户为不允许删除的源端选择备份后清理源端模式并保存
- **THEN** 系统 SHALL 阻止保存，并提示源端不允许删除文件

#### Scenario: 双向模式的默认冲突处理
- **WHEN** 用户新建双向任务
- **THEN** 冲突处理方式 SHALL 默认为保留两份

#### Scenario: 备份后清理源端不覆盖已有备份
- **WHEN** 用户把一个冲突策略为覆盖的任务改为备份后清理源端模式
- **THEN** 冲突策略 SHALL 改为重命名，页面 SHALL NOT 提供覆盖选项

### Requirement: 修改会清空基线的设置时提示
用户修改已有基线的镜像、备份后清理源端或双向任务的模式、源端、目标端或路径时，系统 SHALL 在保存前提示：同步基线将被清空，下一次运行需要先预览并确认。

#### Scenario: 修改镜像任务的目标路径
- **GIVEN** 一个镜像任务已经成功运行过
- **WHEN** 用户修改它的目标路径并保存
- **THEN** 系统 SHALL 在保存前提示基线将被清空、下一次运行需要确认
- **AND** 用户确认后保存，取消则不保存

### Requirement: 触发、条件与通知设置
创建同步页 SHALL 提供定时方式（手动、固定间隔、每天、每周）及对应的时间或间隔，事件触发开关，以及通知设置。在 Android 和 iOS 上，SHALL 提供运行条件设置；在其他平台上，SHALL 注明运行条件不生效。编辑页 SHALL 说明当前平台在应用不在前台时能否运行任务。

#### Scenario: 设置每天定时
- **WHEN** 用户选择每天定时并选择 02:00
- **THEN** 保存后，同步管理页 SHALL 显示下次运行时间为下一个 02:00

#### Scenario: 桌面端不显示运行条件
- **WHEN** 用户在桌面端打开创建同步页
- **THEN** 页面 SHALL NOT 提供“仅在 Wi-Fi 下运行”和“仅在充电时运行”的设置

### Requirement: 包含规则
任务 SHALL 可以设置包含规则，语法与简单过滤规则相同；未设置时包含全部文件。设置了包含规则后，只有文件名或相对路径匹配的文件参与同步，系统仍会遍历子目录查找匹配的文件，并只在目标端创建含有匹配文件的目录。被排除规则或 Ignore 排除的路径，即使匹配包含规则，也 SHALL 被排除。

#### Scenario: 只同步照片和视频
- **GIVEN** 包含规则为 `*.jpg; *.heic; *.mp4`
- **WHEN** 源端有 `a.jpg`、`b.mp4` 和 `notes.txt`
- **THEN** 系统 SHALL 只同步 `a.jpg` 和 `b.mp4`

#### Scenario: 排除优先于包含
- **GIVEN** 包含规则为 `*.jpg`，排除规则为 `thumbs/*`
- **WHEN** 源端有 `thumbs/a.jpg`
- **THEN** 系统 SHALL NOT 同步 `thumbs/a.jpg`

#### Scenario: 不创建空目录
- **GIVEN** 包含规则为 `*.jpg`
- **WHEN** 源端目录 `docs` 中没有 jpg 文件
- **THEN** 系统 SHALL NOT 在目标端创建 `docs`

### Requirement: 运行预览
运行预览 SHALL 按复制、覆盖、删除、移入回收目录、冲突和清理源端分组，显示每组的条目数和总大小，并可以逐项查看。生成预览 SHALL NOT 修改任一端。用户在预览中确认后，系统 SHALL 立即开始运行，并且只执行预览中列出的删除和覆盖；执行前状态已经变化的条目 SHALL 跳过，并在结果中注明。

#### Scenario: 预览镜像任务
- **WHEN** 用户预览一个镜像任务
- **THEN** 预览 SHALL 显示将要复制、覆盖和删除的条目数量及总大小，两端都不发生变化

#### Scenario: 预览后文件有变化
- **GIVEN** 用户预览后，目标端一个待删除的文件被修改
- **WHEN** 用户确认预览
- **THEN** 系统 SHALL 不删除该文件，并在结果中注明它在预览后发生了变化

### Requirement: 需要预览确认的运行
镜像、备份后清理源端和双向任务在首次运行前，以及基线被清空后，SHALL 先由用户在运行预览中确认。确认之前，定时、事件和自动化工具触发 SHALL NOT 运行该任务；任务 SHALL 显示为需要确认，系统 SHALL 发送一次需要确认的通知。

#### Scenario: 首次手动运行镜像任务
- **WHEN** 用户第一次手动运行一个镜像任务
- **THEN** 系统 SHALL 先打开运行预览，用户确认后才开始运行

#### Scenario: 定时触发未确认的任务
- **GIVEN** 一个新建的双向任务每天 02:00 运行，用户还没有确认过预览
- **WHEN** 02:00 到达
- **THEN** 系统 SHALL NOT 运行该任务，任务 SHALL 显示为需要确认，并发送一次通知

#### Scenario: 接管后的首次运行
- **WHEN** 当前设备接管了一个镜像任务，本机还没有该任务的基线
- **THEN** 该任务在当前设备上的首次运行 SHALL 先由用户确认预览

### Requirement: 同步运行通知
每个任务 SHALL 可以设置通知：全部、仅失败和需要确认（默认）、关闭。按设置，系统 SHALL 在运行完成、运行失败、删除需要确认或运行需要预览确认时发送通知，内容包含任务名称、结果和主要计数，SHALL NOT 包含凭据。应用在前台时，SHALL 只在应用内提醒。点击通知 SHALL 打开对应的运行详情或运行预览。

#### Scenario: 定时运行失败时通知
- **GIVEN** 任务的通知设置为仅失败和需要确认，应用在后台
- **WHEN** 一次定时运行失败
- **THEN** 系统 SHALL 发送通知，点击后打开该次运行的详情

#### Scenario: 成功时不通知
- **GIVEN** 任务的通知设置为仅失败和需要确认
- **WHEN** 一次运行成功完成
- **THEN** 系统 SHALL NOT 发送通知

#### Scenario: 删除需要确认
- **WHEN** 一次定时运行因超过删除阈值而保留了待确认的删除
- **THEN** 系统 SHALL 发送通知，点击后打开运行预览，显示待确认的删除

### Requirement: 同步管理列表显示模式和待处理事项
同步管理页 SHALL 显示每个任务的模式，并可按模式筛选。需要预览确认或有待确认删除的任务，SHALL 显示提示和打开运行预览的入口；等待运行条件的任务，SHALL 显示尚未满足的条件。

#### Scenario: 显示待确认的删除
- **WHEN** 一个镜像任务有待确认的删除
- **THEN** 该任务在列表中 SHALL 显示待确认的删除数量和确认入口

#### Scenario: 显示等待的条件
- **WHEN** 一个任务因未连接 Wi-Fi 而等待运行
- **THEN** 该任务在列表中 SHALL 显示正在等待 Wi-Fi

#### Scenario: 按模式筛选
- **WHEN** 用户筛选模式为双向
- **THEN** 列表 SHALL 只显示双向任务

### Requirement: 运行详情显示删除、回收和冲突
运行详情 SHALL 分别显示删除、移入回收目录、覆盖、冲突处理和清理源端的条目数，并列出这些条目及处理方式。移入回收目录的条目 SHALL 显示所在的回收分组。

#### Scenario: 查看镜像运行的删除
- **WHEN** 用户查看一次删除了 5 个文件的镜像运行
- **THEN** 运行详情 SHALL 列出这 5 个文件，并显示它们所在的回收分组

#### Scenario: 查看冲突处理
- **WHEN** 用户查看一次处理了冲突的双向运行
- **THEN** 运行详情 SHALL 列出每个冲突的路径和处理方式
