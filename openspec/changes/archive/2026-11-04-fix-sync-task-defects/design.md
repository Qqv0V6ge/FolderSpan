# Design

## Context

动机见 `proposal.md`，行为要求见本变更的三份增量规范。与实现方式相关的现状如下：

- 同步执行集中在 `core/.../ui/state/main/SyncState.kt`：扫描源端，扫描目标端，然后在 `executeDirectorySync` 中逐个调用 `FileState.runCopyAcrossEndpoints`。整个运行共用一个 `TaskType.Copy` 的 `Task`。
- 高级 Ignore 只在保存时校验。扫描（`SyncState.kt:692`）只套用简单过滤；严格加载函数 `loadResolvedIgnoreMatcherStrict` 只有测试在调用。跨端读取 Ignore 文件的逻辑是 `FileOperationIgnoreResolver` 的私有方法。
- 仓库里还没有任何设置修改时间的代码。能提供这一能力的库都已引入：JVM/Android 的 commons-net（MFMT）、MINA sshd-sftp（`setStat`）、smbj（`FileBasicInformation`）；iOS 的 libcurl（`CURLOPT_QUOTE` 已有调用）、libssh2（`libssh2_sftp_stat_ex` 配合 `LIBSSH2_SFTP_SETSTAT`）。设备端没有对应的 RPC。
- 按目标路径的字节进度（`TaskState.startRuntimeByteItem`、`putRuntimeByteProgress`）只有本机、设备和分享路径在上报；网络盘路径只写带百分比的临时结果文本。复制协调器捕获到 `CancellationException` 时会把整个 `Task` 标记为失败（`FileStateCopyCoordinator.kt:447-467`）。JVM/Android 网络盘的阻塞式读写在协程取消后不会立即停止。
- 运行记录以 Base64 编码的 ProtoBuf 行写入 `<appPath>/sync-tasks/runs/<taskId>.pb64l`，每个任务保留 30 条。启动时会把所有任务的运行记录全部读入内存（`SyncState.kt:1697-1699`）。`SyncTask` 和 `SyncRunRecord` 没有使用 `@ProtoNumber`，字段编号由声明顺序决定。
- 调度器每秒在同一个协程里逐个执行到期任务（`SyncState.kt:1621-1639`）。重复触发时会把正在运行的任务状态改成“排队”（`SyncState.kt:449-451`）。
- 当前设备的标识是只写一次的 `settings.deviceId`（`SettingsUtils.kt:10`），不依赖登录，网络服务启动前也能读取。对端设备的 `Device.id` 与该设备自己的 `settings.deviceId` 相同。Web 客户端使用自己的 `web-…` 标识，登录元数据 `WebUiHostInfo` 不含宿主设备的标识。
- Pro 应用同步任务快照时，先逐个删除本机任务（连同运行记录），再写入快照中的任务，所有运行状态和下次运行时间都清零（`DefaultConfigurationSnapshots.kt:348-366`）。配置目标默认按设备区分，只有用户选择“使用另一台设备的设置”时，两台设备才会共用一个目标。

## Goals / Non-Goals

**Goals:**

- 修复集中在同步自身的代码和少量通用能力（设置修改时间、按路径的进度时间、复制协调器的取消处理），不改变普通文件复制和移动任务的行为。
- 已保存的任务和运行记录无需迁移即可继续读取，回退到旧版本也不会损坏数据。
- 新增的判断逻辑（变化判断、反向任务检测、执行计划、调度选择、快照合并）写成纯函数，放在 `commonTest` 中测试。

**Non-Goals:**

- 不改变 Pro 快照“整份列表覆盖”的合并方式。共用配置目标的两台设备同时修改任务时，后上传的一方仍会覆盖另一方。
- 不让覆盖已有文件的写入变成原子操作：网络盘和设备端覆盖目标文件的过程中失败，旧文件仍可能被写坏。
- 不为 WebDAV、S3、设备端和 iOS 上的 SMB 提供修改时间保留。
- 不提供批量接管，也不支持在非执行设备上远程暂停、恢复或编辑任务。

## Decisions

### 1. 执行时加载 Ignore，并复用跨端读取

把 `FileOperationIgnoreResolver` 中按协议读取 Ignore 文件的私有方法提取成一个内部读取器，参数是协议和已解析的端点（`Device`、`NetworkAccess` 或本机）。文件操作和同步共用这个读取器。

每次运行在读取源端根目录信息之后、开始扫描源端之前，用 `IgnorePreferenceScope`（以源端根目录为 `basePath`，文件名取任务所选的 Ignore 文件）调用 `loadResolvedIgnoreMatcherStrict`。加载失败时直接生成失败的运行记录，此时还没有写入目标端。扫描源端时，对每个条目调用 `matchesRelativeOperationSkip(relativePath, isDirectory)`：命中的目录不再入队，从而跳过整个子树；所选 Ignore 文件本身也会被这个判断排除。

备选方案是在扫描完成后再过滤快照。没有采用，因为被忽略目录的子树仍会被完整列出，大目录下浪费明显。

### 2. 变化判断加入 2 秒容差

`syncFileChanged` 的规则改为：类型不同或大小不同即为已变化；源端修改时间比目标端晚超过 2000 毫秒，也判定为已变化；任一端修改时间未知（≤ 0）时，按无变化处理。

2 秒覆盖了 SFTP v3 和 FTP MFMT 的秒级精度，也覆盖了 FAT 的 2 秒精度。代价是：文件在一次同步后 2 秒内被修改、且大小没变时，这次修改不会被发现，直到再次修改。另一种做法是按端点组合分别设置精度，但需要为每种协议维护精度表，收益很小，所以没有采用。

### 3. 修改时间作为可选的端点能力

在复制成功之后、记录结果之前，由同步统一调用 `SyncEndpointFileOperations.setModifiedTime(type, desk, path, millis)`，与复制走的是哪条路由（直传或本机中转）无关。

- 本机：新增 `FileUtils.setLastModified`，经 `hostFileMain` 委托给 `NativeFileUtils`。JVM 和 Android 使用 `Files.setLastModifiedTime`，iOS 使用 `NSFileManager` 设置修改日期。Android 的特权文件后端暂不支持，返回不支持。浏览器端新增一项宿主文件操作 `/platform/files/set-modified-time`，不升级 `WEB_UI_PROTOCOL_VERSION`；旧版 Runtime 返回“未知操作”时按不支持处理。
- 网络盘：`NetworkAccess` 新增 `setModifiedTime(path, millis)`，默认实现返回 `NetworkUnsupportedException`。FTP 使用 MFMT（UTC，格式 `yyyyMMddHHmmss`）。SFTP 使用 setstat，访问时间和修改时间设为同一值。SMB 在 JVM/Android 上以 `FILE_WRITE_ATTRIBUTES` 打开文件，只设置最后写入时间。iOS 上的 FTP 通过 curl quote 发送 MFMT，SFTP 使用 libssh2 setstat。
- 设备端、WebDAV、S3、iOS 上的 SMB：返回不支持。

每次运行中，对每个目标端只读回校验第一个设置成功的文件。网络盘读取单个文件的信息需要列出整个父目录，逐个校验在大目录下开销过高。读回值与设定值相差超过 2 秒（例如 FTP 服务器按本地时区解释 MFMT）时，本次运行对该端点不再设置修改时间，并在运行结果中注明。设置失败只记录日志，不影响这个文件的复制结果。

另一个方案是把设置修改时间放进每条复制路由内部，但中转路由需要在两段之间传递源文件的修改时间，改动面更大，所以没有采用。

### 4. 反向任务检测

在 `SyncModel` 中新增纯函数 `findReverseSyncTasks(candidate, tasks, separatorOf)`。它只比较由当前设备执行、编号与待保存任务不同的任务，满足以下两个条件即判定为反向任务：

- 待保存任务的源端与该任务的目标端重叠；
- 待保存任务的目标端与该任务的源端重叠。

“重叠”指端点类型和引用都相同，且一条路径等于或包含另一条（复用 `normalizePathForCompare` 和 `syncTargetInsideSourcePath`）。

`createOrUpdateTask` 增加参数 `confirmReverseTasks`。检测到反向任务但尚未确认时，返回携带冲突任务列表的 `SyncReverseTaskException`，编辑页弹出确认框，用户确认后带上该参数重新保存。每次保存都会重新检测，不记录之前的确认，这样不需要额外的持久化字段。

### 5. 执行计划与有限并发

把 `executeDirectorySync` 拆成两部分：

- 纯函数 `planDirectorySync(source, target, task)`，生成新建目录、复制、重命名后复制、无变化、因冲突跳过等条目；
- 执行器：先按父目录在前的顺序新建目录，再并发处理文件。

文件阶段复用 `processItemsAdaptive`，`hardMaxParallelism` 和 `maxParallelism` 都设为任务的并发数。每个条目的失败在 `processItem` 内部捕获并记录，不向外抛出，因此一个文件失败不会导致快速失败；只有取消才会停止派发新条目。FTP 会话本身是互斥的，FTP 端点在实际执行时仍是串行。

并发复制共用一个 `Task`，`TaskState` 中按任务的字节统计表（`byteMetricTrackers`、`rateMetricTrackers`）需要改为在锁内更新。设备目录复制已经在同一个 `Task` 上并发执行，这个修改也修复了它现有的竞争问题。运行级别的文件计数由同步自己维护，写入运行记录；传输路由写入的任务级显示值（`path`、`progressCur` 等）只用于任务面板显示，不作为同步统计的依据。

### 6. 单个文件的重试与停滞超时

每次尝试在独立的子协程中执行，看门狗按以下规则判断是否停滞：

- **进度来源**：`TaskState` 为每个 `(task key, 目标路径)` 记录最近一次进度时间，按路径的字节进度和临时进度结果都会更新它。网络盘路由和中转路由改为也以最终目标路径上报进度，本地中转文件那一段同样记到最终目标路径名下。
- **中止停滞的尝试**：超过任务的超时时间没有进度时，看门狗取消这次尝试的子协程；目标是网络盘时，同时断开该端点的会话，让阻塞中的读写尽快报错。同一端点上并发的其他传输会因此失败，再按各自的重试次数重试。
- **取消不等于任务失败**：复制协调器改为只在 `TaskState` 层面取消时才把 `Task` 标记为失败。单纯的协程取消直接向上抛出，不修改 `Task` 状态。
- **重试前等待旧尝试结束**：重试同一文件前，最多等待 30 秒，确认上一次尝试已经停止，避免两次写入同时进行。超时仍未停止时，该文件直接记为失败，不再重试。
- **清理残留**：计划阶段已经知道目标路径原本是否存在。若目标文件是失败的尝试新建的，重试前和最终失败时都尽量删除它。

备选方案是给 `runCopyAcrossEndpoints` 增加按调用的进度回调，但每条路由都要传递回调，改动面更大。另一个方案是为每个文件创建子 `Task`，但暂停、取消和任务面板的显示都需要额外转发。这两个方案都没有采用。

### 7. 运行记录：分类计数与单独保存的失败条目

`SyncRunRecord` 在末尾新增以下字段：

- 计数：复制、重命名后复制、新建目录、无变化、因冲突跳过；
- 传输字节数、传输阶段耗时；
- 未保存的失败条目数；
- 重试来源的运行编号。

原有的 `totalCount`、`successCount` 和 `failureCount` 保留，其中 `successCount` 为所有未失败条目之和。`items` 仍最多 200 条，不写入无变化的条目，实际变更优先保留。

完整的失败条目（相对路径、条目类型、原因）写入单独的文件 `runs/<taskId>/<runId>.failed.pb64l`，最多 10000 条。启动时不读取这个文件，只在查看详情或重试失败项时按需读取。运行记录被裁剪或清除时，一并删除对应的失败条目文件。另一种做法是把失败条目放进运行记录，但启动时会读入大量数据，所以没有采用。

### 8. 只重试失败项

重试运行的触发方式为 `retry`，并记录来源运行的编号。对每个失败条目，重新读取源端和目标端的状态，经过当前过滤规则和 Ignore 判断后，生成只包含这些条目的计划，然后走与普通运行相同的执行器。以下情况改为运行整个任务，并提示用户：来源运行在列出条目之前就已失败；来源运行没有失败条目文件（包括本变更之前的记录）；失败条目有未保存的部分。

### 9. 调度与同时运行上限

调度器每秒选出由当前设备执行、已启用、已到期且不在排队或运行中的任务。这些任务立即标记为排队，再各自启动一个协程。`runTaskInternal` 先取得该任务的锁，再取得全局 `Semaphore(2)`；等待信号量期间任务保持排队状态。取消排队中的运行时，直接取消这个协程。

重复触发不再修改任务状态：手动运行返回“已在运行”的提示，定时触发直接忽略。手动、重试和 MCP 触发都使用同一个入口，排队规则和执行设备检查只在这一个地方实现。

### 10. 运行前连接两端

把 `connectTargetEndpointIfNeeded` 改为按端点角色参数化，源端和目标端各调用一次。等待上限从 5 秒改为 30 秒，与跨来源拖拽复制的连接等待一致。失败信息注明是源端还是目标端，原因经过 `sanitizeSyncMessage` 脱敏，并在任何扫描开始前生成运行记录。

### 11. 执行设备

`SyncTask` 在末尾新增 `ownerDeviceId` 和 `ownerDeviceName`。当前设备标识由一个 `SyncDeviceIdentity` 提供：

- 原生平台直接读取 `settings.deviceId`；
- Web 客户端读取登录元数据中新增的宿主设备标识和名称，因为任务里的“本机”文件在宿主设备上。

设备名称取当前设备的显示名，只作提示，用于标识的是设备 ID。

需要用到执行设备的地方：

- **加载任务**：执行设备为空的任务补上当前设备并保存。
- **新建、复制、接管**：写入当前设备。
- **拒绝其他设备的任务**：`runTaskInternal`、`runNowIfIdle`、重试、`updateEnabled` 和批量操作，遇到由其他设备执行的任务时拒绝。
- **编辑和保存**：编辑页对其他设备的任务只提供接管。`createOrUpdateTask` 拒绝保存其他设备的任务，除非本次保存是接管。接管时执行严格校验，并确认源路径在本机存在。

当前设备标识暂时不可用时，例如 Android 生成失败，或旧版 Runtime 的登录元数据里没有宿主标识，不补写执行设备，没有执行设备的任务照常运行，也就是保留现有行为。

### 12. Pro 快照按任务合并本机运行数据

合并逻辑写成 `core` 中的公开纯函数 `mergeSyncTaskSnapshot(local, remote, currentDeviceId, now)`。`proMain` 访问不到 `core` 的 `internal` 声明，所以必须公开；合并规则也因此可以在 `core` 中测试。`SyncTasksConfigurationSnapshotProvider.apply` 调用这个函数，按任务编号与本机任务逐一比对：

- **编号和执行设备都相同**：写入快照中的定义，保留本机的最近运行时间、最近状态和消息；定时设置不变时保留下次运行时间，否则重新计算。
- **新任务，或执行设备不同**：删除本机该编号原有的运行记录，写入快照中的定义，运行状态清零。由当前设备执行的已启用定时任务，从应用时刻起计算下次运行时间。
- **快照中没有的本机任务**：删除，连同运行记录。

计算下次运行时间的逻辑（目前的 `computeNextRun`）移到 `SyncModel`，作为纯函数，供 `SyncState` 和合并函数共用。快照应用完成后，`SyncState.reloadTasksFromStore` 比较重新加载前后的任务：已删除的任务，以及执行设备已改为其他设备的任务，若正在排队或运行，就取消这次运行。

### 13. 持久化兼容

新增字段一律追加在 `SyncTask` 和 `SyncRunRecord` 的末尾，并给出默认值：重试次数 1，超时 120 秒，并发数 1，执行设备为空。这样已有的 ProtoBuf 数据可以直接读取，回退到旧版本时，未知字段会被忽略。Pro 快照使用 JSON，并开启了 `ignoreUnknownKeys`，新增字段双向兼容。为此增加一个测试，用本变更之前编码的任务和运行记录样本做解码验证。

## Risks / Trade-offs

- 判定停滞后会断开网络盘会话，同一端点上并发的其他传输会一起失败 → 这些传输按各自的重试次数重试；默认并发数为 1，默认情况下不受影响。
- FTP 服务器可能按本地时区解释 MFMT → 设置后读回校验，偏差超过 2 秒时，本次运行对该端点停止设置修改时间，因此不会写入错误的时间。
- Android 外部存储的部分版本可能不允许修改文件时间 → 同样依靠读回校验，修改不成功时按不支持处理，复制结果不受影响。
- 用户通过“使用另一台设备的设置”迁移到新设备后，任务仍标记为由旧设备执行，需要逐个接管 → 列表中清楚标出执行设备，并提供接管入口；批量接管不在本变更范围内。
- 混用旧版本时，旧版本上传的快照不含执行设备 → 新版本在加载时把这些任务记为当前设备执行，结果与现在的行为相同。这只影响预览期混用版本的情况。
- 共用配置目标的两台设备升级后，各自把已有任务记为由自己执行，在其中一台上传快照之前，两台仍会各自运行 → 加载时补写执行设备不触发上传；先修改任务配置的设备上传后，任务统一由该设备执行，另一台可以按任务接管。
- 失败条目最多 10000 条，每次运行单独一个文件 → 最坏情况下每个任务约 30 个文件、几 MB；启动时不读取，删除运行记录时一并清理。
- 覆盖已有文件的过程中失败，目标文件仍可能被写坏 → 现有行为不变；本变更只清理新建的不完整文件。

## Migration Plan

- 不需要迁移数据。首次加载时，没有执行设备的任务补上当前设备，并沿用已有的定时设置。
- 回退到旧版本：新增的 ProtoBuf 字段会被忽略，单独保存的失败条目文件不会被读取，旧版本的重试仍是重新运行整个任务。
- 需要两端都升级的只有 Web 客户端与 Runtime 之间的“设置修改时间”和“宿主设备标识”。缺少其中任何一项时，客户端退回到当前行为。
