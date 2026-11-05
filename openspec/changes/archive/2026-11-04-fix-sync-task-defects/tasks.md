# Tasks

## 1. 模型与持久化

- [x] 1.1 在 `SyncTask` 末尾追加重试次数（默认 1）、超时秒数（默认 120）、并发数（默认 1）、`ownerDeviceId` 和 `ownerDeviceName`，在 `SyncRunRecord` 末尾追加分类计数、传输字节数、传输耗时、未保存的失败条目数和重试来源运行编号。新增 jvmTest：先保存本变更之前编码的任务和运行记录样本，验证它们解码后取到各字段的默认值。
- [x] 1.2 在 `SyncTaskStore` 中增加失败条目文件 `runs/<taskId>/<runId>.failed.pb64l` 的写入和按需读取（最多 10000 条），裁剪或清除运行记录、删除任务时一并删除对应的失败条目文件。扩展 `SyncTaskFileStoreTest`，验证达到上限后截断，并且启动时加载任务不会读取失败条目文件。
- [x] 1.3 把 `computeNextRun` 移到 `SyncModel` 作为纯函数，`SyncState` 改为调用它；运行现有的同步测试，确认定时行为不变。

## 2. 变化判断与修改时间

- [x] 2.1 `syncFileChanged` 加入 2 秒容差和“修改时间未知时按无变化处理”。在 `SyncStateTest` 中覆盖：相差 0.8 秒、相差 10 秒、大小不同、修改时间未知。
- [x] 2.2 新增 `FileUtils.setLastModified`：JVM、Android 和 iOS 的 `NativeFileUtils` 分别实现；Android 特权文件后端返回不支持；浏览器端调用新的宿主操作 `/platform/files/set-modified-time`，由 `JvmWebUiPlatform` 处理，遇到旧版 Runtime 的“未知操作”时按不支持处理。验证：jvmTest 在临时文件上设置并读回修改时间；`WebUiPlatformBridgeTest` 覆盖新操作和“未知操作”的回退。
- [x] 2.3 `NetworkAccess` 新增 `setModifiedTime`，默认返回不支持。JVM/Android 上的 FTP（MFMT，UTC）、SFTP（setstat）、SMB（`FileBasicInformation`，只设最后写入时间）分别实现。验证：`SftpNetworkClientTest` 用内嵌 SSH 服务器读回修改时间，FTP 和 SMB 用模拟客户端测试调用参数和不支持时的返回值。
- [x] 2.4 iOS 上 FTP 通过 curl quote 发送 MFMT、SFTP 通过 `libssh2_sftp_stat_ex` 配合 `LIBSSH2_SFTP_SETSTAT` 实现 `setModifiedTime`，SMB 返回不支持。验证 `./gradlew --no-daemon :core:compileKotlinIosArm64 :core:compileKotlinIosSimulatorArm64` 编译通过。
- [x] 2.5 在 `SyncEndpointFileOperations` 中加入 `setModifiedTime`，复制成功后调用；每次运行对每个目标端只读回校验第一个设置成功的文件，偏差超过 2 秒时本次运行对该端点停止设置并在运行结果中注明。新增 jvmTest：本机到本机同步后，目标文件保留源文件的修改时间；对同一组目录建立互为反向的两个任务，各运行一次后再次运行，两个任务都不复制任何文件。

## 3. 高级 Ignore 执行

- [x] 3.1 把 `FileOperationIgnoreResolver` 中按协议读取 Ignore 文件的私有方法提取成共用的内部读取器，参数为协议和已解析的端点，文件操作改为使用它。运行 `FileOperationIgnoreManifestTest` 和 `IgnoreOperationFilterTest`，确认原有行为不变。
- [x] 3.2 每次运行在扫描源端之前严格加载所选 Ignore 文件，扫描时用 `matchesRelativeOperationSkip` 跳过命中的条目，命中的目录整个不再遍历。新增 jvmTest，覆盖：与简单过滤规则叠加、被忽略目录的子树被跳过、Ignore 文件本身不传输、Ignore 文件缺失时运行失败且目标端没有任何写入、两次运行之间修改 Ignore 文件后新规则生效。

## 4. 执行计划、并发、重试与超时

- [x] 4.1 新增纯函数 `planDirectorySync`，生成新建目录、复制、重命名后复制、无变化、因冲突跳过等条目，并记录每个目标路径原本是否存在；`executeDirectorySync` 和 `executeSingleFileSync` 改为按计划执行。在 commonTest 中覆盖三种冲突策略、目标端同名的是目录还是文件、不包含子目录、不同步空目录等组合。
- [x] 4.2 `TaskState` 的按任务字节统计表改为在锁内更新，并为每个 `(task key, 目标路径)` 记录最近一次进度时间。网络盘路由和中转路由改为以最终目标路径上报进度。新增并发更新统计的测试，并验证网络盘中转复制期间该目标路径的进度时间持续更新。
- [x] 4.3 修改复制协调器：只有在 `TaskState` 层面取消时，才把 `Task` 标记为失败；单纯的协程取消直接向上抛出。新增测试：取消一次复制所在的协程后，`Task` 状态不变；用户取消任务后，`Task` 仍标记为失败。
- [x] 4.4 文件阶段改用 `processItemsAdaptive`，并发上限设为任务的并发数，每个条目的失败在内部捕获。新增 jvmTest：并发数为 3 时同时传输的文件不超过 3 个；一个文件失败时，其余文件照常完成。
- [x] 4.5 实现单个文件的重试和停滞看门狗：超时后取消这次尝试；目标为网络盘时断开该端点的会话；重试前最多等待 30 秒确认上一次尝试已停止；新建的不完整目标文件在重试前和最终失败时删除；取消运行后不再重试。新增测试，用一个可控的假复制，覆盖第二次尝试成功、重试用尽、停滞超时后重试、取消后不再重试、残留文件被删除。
- [x] 4.6 同步编辑页提供重试次数（0–5）、停滞超时（0 或 30–3600 秒）和并发数（1–8），把输入传给保存入口并在入口校验；补充简体中文和英文字符串。扩展 `SyncEditScreenTest` 和模型校验测试，覆盖默认值、边界值、非法值不能保存及重新编辑后保留设置。

## 5. 运行结果、重试失败项与运行详情

- [x] 5.1 执行器分别统计复制、重命名后复制、新建目录、无变化、因冲突跳过和失败的条目，记录传输字节数和传输阶段耗时；明细不再写入无变化条目，并优先保留实际变更；没有变更也没有失败时，结果显示“无变化”；失败条目写入单独的文件。新增 jvmTest：5000 个文件中有 3 个是新文件、没有任何变化、失败条目超过 10000 条这三种情况下，计数和明细都正确。
- [x] 5.2 实现只重试失败项：生成触发方式为 `retry` 的运行并记录来源运行编号；处理前重新读取两端状态，再套用过滤规则和 Ignore；源文件已不存在时记为跳过；来源运行在列出条目之前就已失败、没有失败条目文件，或失败条目有未保存的部分时，改为运行整个任务。新增 jvmTest 覆盖上述各情况。
- [x] 5.3 更新运行详情页：显示分类计数、传输字节数和平均速度，在运行记录中标出重试运行，改为整个任务重新运行时提示用户。新增或更新 `app/shared` 的 UI 测试，并补充简体中文和英文字符串。

## 6. 调度与连接

- [x] 6.1 调度器把到期任务标记为排队后各自启动协程，所有触发方式共用全局 `Semaphore(2)`；取消排队中的运行时直接取消其协程；重复触发不再修改任务状态。新增测试，用可控时钟和会阻塞的假执行，覆盖：长时间运行的任务不阻塞其他到期任务、第三个任务排队、取消排队中的运行、重复触发不会产生第二个运行。
- [x] 6.2 源端和目标端在运行前都尝试连接，最多等待 30 秒；失败信息注明是源端还是目标端，并经过脱敏。新增测试，用假的设备和网络盘端点，覆盖：源设备连接成功后才开始扫描、连接超时时运行失败且目标端不变、认证失败的消息中不含凭据。

## 7. 反向任务提示

- [x] 7.1 新增纯函数 `findReverseSyncTasks`，`createOrUpdateTask` 增加参数 `confirmReverseTasks`，检测到反向任务但未确认时返回 `SyncReverseTaskException`。在 commonTest 中覆盖：路径完全互换、路径嵌套、端点不同、对方任务由其他设备执行、编辑任务时不与自身比较。
- [x] 7.2 编辑页在收到 `SyncReverseTaskException` 时弹出确认框，列出相关任务；确认后再次保存，取消则保留表单内容。补充简体中文和英文字符串，并新增 UI 测试覆盖确认和取消两条路径。

## 8. 执行设备与接管

- [x] 8.1 新增 `SyncDeviceIdentity`：原生平台读取 `settings.deviceId`；Web 客户端读取登录元数据中新增的宿主设备标识和名称，需要在 `WebUiHostInfo` 中增加这两个字段并由 Runtime 填写。标识不可用时返回空值。验证：jvmTest 覆盖原生平台的读取，`WebUiPlatformBridgeTest` 覆盖登录元数据中的新字段。
- [x] 8.2 加载任务时为没有执行设备的任务补上当前设备，不触发配置上传；新建和复制任务时写入当前设备；运行、重试、启停和批量操作遇到由其他设备执行的任务时拒绝；标识不可用时保持现有行为。新增 jvmTest 覆盖上述各情况，并确认批量操作返回跳过的任务数量。
- [x] 8.3 实现接管：在编辑页打开其他设备的任务，保存时按新建任务的规则严格校验，并确认源路径在本机存在，通过后改由当前设备执行；对其他设备的任务，未经接管的保存一律拒绝。新增测试，覆盖接管成功、源路径不存在时阻止保存、取消接管后任务不变。
- [x] 8.4 更新同步管理页：标明由其他设备执行的任务及其设备名称，对这些任务只提供查看、复制、删除和接管；批量操作后提示跳过的任务数量。补充简体中文和英文字符串，并新增 UI 测试。
- [x] 8.5 `McpSyncTaskDto` 增加“当前设备是否为执行设备”和执行设备名称，`folderspan_sync_run` 遇到由其他设备执行的任务时返回 `invalid_state`，需要排队时照常接受并返回排队状态。更新 `McpCatalogFacadeTest`，覆盖这三种情况。

## 9. Pro 快照

- [x] 9.1 在 `core` 中新增公开纯函数 `mergeSyncTaskSnapshot`，按任务编号和执行设备决定保留哪些本机运行数据、删除哪些运行记录，并计算下次运行时间。在 commonTest 中覆盖：任务不变、执行设备改变、本机任务被删除、定时设置改变、由其他设备执行的任务。
- [x] 9.2 `SyncTasksConfigurationSnapshotProvider.apply` 改为使用合并结果写入任务存储，不再先删除全部任务；`reloadTasksFromStore` 取消已被删除、或已改由其他设备执行的任务的排队或运行。更新 `DefaultConfigurationSnapshotsTest` 和 `ConfigurationSnapshotsTest`，并运行 `./gradlew --no-daemon :proMain:jvmTest`。

## 10. 文档与整体验证

- [x] 10.1 更新 `docs/product/settings-sync-whitelist.md` 中同步任务快照的说明（包含执行设备，应用快照时保留本机运行数据），以及 `docs/networking/platform-capabilities.md` 中新的宿主文件操作；把本变更新增的 Markdown 文件登记到 `md_descriptions_paths.md`。运行 `openspec validate fix-sync-task-defects --strict` 并通过。
- [x] 10.2 运行 `./gradlew --no-daemon :core:jvmTest :app:shared:jvmTest :proMain:jvmTest`，以及 `./gradlew --no-daemon :app:shared:compileAndroidMain :app:shared:compileKotlinJs :app:shared:compileKotlinWasmJs :core:compileKotlinIosArm64`，修复本变更引起的失败；无法在本机运行的检查要明确记录下来。
- [x] 10.3 在桌面应用中手动验证一次本机与 SFTP 之间互为反向的两个任务：首次同步后再次运行，两个任务都没有复制任何文件；运行详情中的计数和速度显示正确。记录验证结果；没有可用 SFTP 服务器时，明确标为未验证。
