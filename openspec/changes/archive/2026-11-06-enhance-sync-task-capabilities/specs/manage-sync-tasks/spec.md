## MODIFIED Requirements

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

## ADDED Requirements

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
