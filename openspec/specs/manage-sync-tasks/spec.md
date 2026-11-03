# manage-sync-tasks Specification

## Purpose
TBD - created by archiving change add-local-device-network-sync. Update Purpose after archive.
## Requirements
### Requirement: Sync capability entry and pages
The system SHALL provide a `Sync` capability entry and SHALL expose exactly two sync pages: `Create Sync` and `Sync Management`.
`Create Sync` SHALL be used for both creating and editing sync tasks.

#### Scenario: Open create sync page
- **WHEN** the user chooses to add a sync task
- **THEN** the system opens the `Create Sync` page

#### Scenario: Open sync management page
- **WHEN** the user opens sync from navigation
- **THEN** the system opens the `Sync Management` page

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
Each sync task SHALL represent exactly one direction (`source -> target`).
To achieve bidirectional sync, users SHALL create two tasks with opposite directions.

#### Scenario: Configure bidirectional behavior
- **WHEN** the user needs bidirectional sync between Local and Network
- **THEN** the user creates one task for `Local -> Network` and another for `Network -> Local`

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
Sync execution SHALL copy new and changed items from source to target without deleting source items.
Directory sync SHALL support recursive traversal and optional empty-directory creation.
The system SHALL support conflict policies `REPLACE`, `SKIP`, and `RENAME`.

#### Scenario: Incremental file copy
- **WHEN** a source file is new or changed compared to target
- **THEN** the file is copied to target according to conflict policy

#### Scenario: Keep source after sync
- **WHEN** a sync run completes successfully
- **THEN** source files remain unchanged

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
