# 设置与数据同步白名单

本文件记录允许同步到服务器的普通设置项与数据快照。同步代码中的普通设置白名单必须与这里“允许同步的普通设置”表保持一致；数据快照 key 必须与手动数据同步分类保持一致。

同步数据分两类：

- 普通设置：逐个 `settings.*` key 同步，用户修改某个白名单设置时只上传该 key。
- 数据快照：书签、收藏、设备、角色、网络盘、同步任务等不是 `settings.*` 单项设置，而是以一个快照 key 上传当前分类配置。

同步策略：普通设置按远端 `updatedAt` 增量拉取，远端较新的白名单值会覆盖本机已有值；手动从指定设备完整拉取时同样以远端值覆盖。用户修改某个白名单设置时，仅上传该设置 key，不批量更新整份白名单快照。

失败补推策略：更新什么，下次只补推什么。白名单设置或数据快照上传失败时记录具体 key；下次启动、登录或同步前先补推这些待上传 key，成功后清除对应记录；如果补推仍失败，本轮不从服务器拉取远端值，避免远端旧值覆盖本机新值。

## 手动数据同步分类

| 页面分类 | 上传方式 | 远端 key | 内容范围 | 备注 |
|---|---|---|---|---|
| 插件 | 逐插件安装意愿与加密业务快照 | `plugin.install.<pluginId>`、`plugin.backup.<插件摘要>`、`plugin.blob.<数据版本>` | 当前设备明确安排的插件及已保存 KV/私有业务文件 | 不整体覆盖清单；主动卸载写 false，初始空目录不删除历史；复用当前目标及 DEK，封装后每项最多64 KiB。 |
| 设置 | 普通设置项 | 下方 `settings.*` key | 可跨设备共享的应用设置 | 逐项上传和拉取，详见“允许同步的普通设置”。 |
| 书签 | 数据快照 | `app.bookmarks.snapshot` | 侧边栏书签 | 按书签类型和路径合并去重。 |
| 收藏 | 数据快照 | `app.favorites.snapshot` | 文件收藏列表 | 不同步 Share 协议收藏。 |
| 设备 | 数据快照 | `app.devices.snapshot` | 已保存设备、连接配置、接收分享路径 | 不包含本机 `settings.deviceId`。 |
| 角色 | 数据快照 | `app.roles.snapshot` | 设备访问角色、权限、角色-权限关联 | 远端快照为空时不覆盖本机角色配置。 |
| 网络盘 | 数据快照 | `app.networks.snapshot` | 网络存储配置 | 协议登录密码和扩展配置以本地 AES-GCM 密文同步；上传前会同时写入同一 target 的凭据包装密钥。内容加密仅同步非敏感位置引用，不同步内容密码、内容主密钥或解锁状态。 |
| 同步任务 | 数据快照 | `app.syncTasks.snapshot` | 普通与多目标组任务定义，含执行设备、模式、冲突、删除保护、过滤、定时、触发、条件及通知 | 同编号且执行设备不变时保留本机运行记录与最近结果；定时未变时保留下次运行时间，他机任务不排程。基线、待确认删除、回收和恢复记录不上传。 |
| （随配置目标） | 数据快照 | `app.secrets.dataEncryptionKey` | 当前配置目标的凭据包装密钥 | 不出现在手动同步勾选列表，也不是普通 `settings.*` 项。使用另一台设备的配置时随该 target 拉取并写入本机金库，用于解密网络盘凭据。旧房间快照 `app.webRtcRooms.snapshot` 已停用，拉取配置时忽略该项。 |

## 允许同步的普通设置

| Key | 上传 | 类型 | 默认值 | 页面/功能 | 备注 |
|---|---|---|---|---|---|
| `settings.fileShare.enabled` | 是 | boolean | `true` | 文件共享 | 文件共享开关。 |
| `settings.fileShare.port` | 是 | int | `12040` | 文件共享 | 文件共享端口。 |
| `settings.fileShare.accessKey` | 是 | string | `{"enabled":false,"value":""}` | 文件共享 | `X-FolderSpan-Key` 访问保护的开关和值；远端较新配置会整体覆盖本机配置。 |
| `settings.fileShare.autoAuthorizeDeviceConnect` | 是 | boolean | `false` | 文件共享 | 自动授权设备连接请求。 |
| `settings.fileShare.autoAuthorizeRoleId` | 是 | long | `2` | 文件共享 | 自动授权默认角色。 |
| `settings.easyFileShare.port` | 是 | int | `1204` | 快捷分享 | 快捷分享端口。 |
| `settings.easyFileShare.autoStart` | 是 | boolean | `false` | 快捷分享 | 应用启动时自动启动快捷分享。 |
| `settings.easyFileShare.autoStartOnOpen` | 是 | boolean | `false` | 快捷分享 | 打开页面时自动启动快捷分享。 |
| `settings.easyFileShare.sharePaths` | 是 | stringList | `[]` | 快捷分享 | 默认分享路径列表。 |
| `settings.easyFileShare.autoStopOnExit` | 是 | boolean | `false` | 快捷分享 | 离开页面时自动关闭服务。 |
| `settings.easyFileShare.autoApprove` | 是 | boolean | `false` | 快捷分享 | 自动同意快捷分享请求。 |
| `settings.easyFileShare.passwordAccess` | 是 | boolean | `false` | 快捷分享 | 链接访问密码开关。 |
| `settings.easyFileShare.encryption` | 是 | boolean | `false` | 快捷分享 | 链接传输加密开关。 |
| `settings.easyFileShare.hideFile` | 是 | boolean | `false` | 快捷分享 | 链接分享隐藏文件开关。 |
| `settings.easyFileShare.tapToSendOnDevice` | 是 | boolean | `true` | 快捷分享 | 点按设备立即发送。 |
| `settings.easyFileShare.deviceHideFile` | 是 | boolean | `false` | 快捷分享 | 分享到设备时默认隐藏文件。 |
| `settings.easyFileShare.allowDeviceShare` | 是 | boolean | `true` | 快捷分享 | 允许其他设备分享给我。 |
| `settings.easyFileShare.allowUpload` | 是 | boolean | `false` | 快捷分享 | 链接分享页面允许上传。 |
| `settings.easyFileShare.autoUpdateLinkShareFiles` | 是 | boolean | `false` | 快捷分享 | 当前分享列表变化后自动更新已授权链接设备文件。 |
| `settings.easyFileShare.autoUpdateDeviceShareFiles` | 是 | boolean | `false` | 快捷分享 | 当前分享列表变化后自动更新已分享设备文件。 |
| `settings.file.remoteOpenConfirm` | 是 | boolean | `true` | 安全/远程打开 | 远程打开文件前确认。 |
| `settings.root.requestOnStartup` | 是 | boolean | `false` | 权限 | 启动时请求 Root 权限。 |
| `settings.file.filter.showHidden` | 是 | boolean | `false` | 文件 | 显示隐藏文件。 |
| `settings.file.view.grid` | 是 | boolean | `false` | 页面 | 文件页面网格视图。 |
| `settings.appearance.themeMode` | 是 | string | `System` | 外观 | 主题模式枚举名。 |
| `settings.appearance.dynamicColor` | 是 | boolean | `true` | 外观 | Android 动态取色开关。 |
| `settings.appearance.customColor.enabled` | 是 | boolean | `false` | 外观 | 自定义颜色开关。 |
| `settings.appearance.customColor.seed` | 是 | string | `#6750A4` | 外观 | Material 3 种子色。 |
| `settings.network.filter.protocol` | 是 | string | `ALL` | 网络 | 网络协议筛选。 |
| `settings.drawer.expand.bookmark` | 是 | boolean | `true` | 侧边栏 | 书签分组展开状态。 |
| `settings.drawer.expand.device` | 是 | boolean | `true` | 侧边栏 | 设备分组展开状态。 |
| `settings.drawer.expand.share` | 是 | boolean | `true` | 侧边栏 | 分享分组展开状态。 |
| `settings.drawer.expand.network` | 是 | boolean | `true` | 侧边栏 | 网络分组展开状态。 |
| `settings.drawer.expand.sync` | 是 | boolean | `true` | 侧边栏 | 同步分组展开状态。 |
| `settings.drawer.show.device` | 是 | boolean | `true` | 页面 | 显示设备页面入口。 |
| `settings.drawer.show.network` | 是 | boolean | `true` | 页面 | 显示网络页面入口。 |
| `settings.drawer.show.sync` | 是 | boolean | `true` | 页面 | 显示同步页面入口。 |

## 不同步的设置

本机设备名不是设置项：应用按平台实时读取或派生名称，不提供编辑入口，也不写入或同步 `settings.deviceName`。

| Key/范围 | 原因 |
|---|---|
| `settings.deviceId` | 设备唯一标识，本机态。首次非空写入后写一次，覆盖、删除、清空设置都不能改掉已分配 ID。 |
| `settings.crypto.*` | 本机金库中的凭据包装密钥副本；不以普通设置项同步。跨设备共用配置时走 `app.secrets.dataEncryptionKey`。 |
| `settings.app.lastCrash`、`settings.app.lastSessionForeground` | 运行状态和诊断信息，不属于用户偏好。 |
| `settings.file.remoteOpenDownloadDir` | 本机绝对路径，跨设备不可移植。 |
| `settings.fileShare.accountDeviceAutoConnectEnabled` | “自动连接我的设备”开关；默认关闭，只影响当前设备的局域网发现与同账号临时授权，不能被其它设备的 Pro 设置同步覆盖。 |
| `settings.bookmark.defaultInitialized` | 初始化状态，不属于用户偏好。 |
| `settings.notification.startupPermissionReminderHandled` | 本机提醒状态。 |
| `settings.notification.announcementReadCutoff` | 公告已读水位线，只表示当前设备看到哪个发布时间，不跨设备同步。 |
| `settings.app.onboarding.completed` | 首次引导状态，本机态。 |
| `settings.sync.lastTimestamp` | 全局同步游标，不属于用户偏好。 |
| `settings.sync.entryTimestamps` | 按配置/快照条目维护的本机增量游标表；普通设置项直接使用对应设置 key 记录，不上传到服务器。 |
| `settings.sync.pendingSettingKeys`、`settings.sync.pendingSnapshotKeys` | 本机失败补推队列，不上传到服务器。 |
| `settings.sync.manualData.selectedCategories` | 手动数据同步页分类开关状态，仅用于本机记住勾选项，不上传到服务器。 |
| `settings.editor.showLineNumbers`、`settings.editor.automaticWrap` | 编辑器本机显示偏好；自动换行与设备屏幕尺寸相关，不跨设备同步。 |
| `settings.fileSelector.lastPath.*` | 各业务功能文件选择器上次确认打开的目录路径（按功能与存储端点隔离），本机路径不可跨设备移植。 |

## 插件安装与同设备恢复

Web 仅能选择当前账号在本运行端登录登记、`device_type` 原值精确为 `Android`、`IOS`、`JVM`、`JS` 的设备；Studio `web`、空值及其他未知类型不可安排安装，JS/Wasm 运行端的 `JS` 仍允许。该来源边界不改运行端请求头，也不新增能力注册。

Web 和运行端商城共用 `plugin.install.<pluginId>`，值为 `{schemaVersion:1,pluginId,versionId,version,desiredInstalled}`。逐键更新，不用本机全量目录覆盖远端。启动、登录和恢复前台检查当前设备目标；关闭设备下次打开再安装，无在线检测或独立任务接口。购买权益按账号复用，本机权限仍需确认。

仅真实业务提交触发加密快照备份，不导出权限、目录授权、令牌、平台或插件包密钥、日志与外部用户文件。业务数据先上传，逐插件索引确认后才清理旧版本；超出64 KiB封装或条数额度时显示失败，保留本机内容及上一份已确认快照，不截断。

软件重装或外部清除数据后沿用“使用历史设备配置”恢复；本机空目录不会写入 false。只有在软件内明确卸载才保存 false，离线时按账号和设备目标保留待写。未成功上传的内容无法在清除后恢复。手工包、下架版本或外部密钥需用户重新提供匹配内容；冲突不静默覆盖本机数据，重试使用已有“数据同步—插件”。

本机 `plugin.buf.*` 仅暂存待确认候选的已加密片段，不作为普通设置上传；已确认后清除。`plugin.sync.*` 为按账号、目标、插件哈希隔离的离线待写和确认状态，不是普通同步设置；不上传令牌或整个安装清单。不同设备不会因同账号登录自动取得安装意愿。

为避免账号或设备配置之间混入业务数据，本机记录插件数据来源。未知来源的既有安装不自动备份；其他账号查看已安装插件或升级不会接管其数据。若插件在非来源账号/配置下继续写入，本次安装数据会停止自动备份，保留本机内容和原有云备份；请先导出需要的数据，再通过已确认卸载清除数据并在目标账号重新安装。首次本机安装尚未确认业务备份时，先尝试恢复既有云端内容，空数据不覆盖旧备份。

## 同步任务的本机数据

`app.syncTasks.snapshot` 沿用原有编号、名称、启用状态、端点与路径等定义，并包含以下字段：

| 定义范围 | 字段 |
|---|---|
| 执行设备与复制限制 | `ownerDeviceId`、`ownerDeviceName`、`retryCount`、`timeoutSeconds`、`parallelism` |
| 范围与过滤 | `includeSubdirectories`、`includeEmptyDirectories`、`filterRaw`、`includeRaw`、`useIgnoreFiles`、`ignoreFileNames` |
| 模式与冲突 | `mode`、`conflictPolicy`、`bidiConflictPolicy` |
| 删除保护 | `recycleEnabled`、`recycleRetentionDays`、`deleteThreshold` |
| 定时、事件及条件 | `scheduleType`、`intervalMinutes`、`scheduleTimeMinutes`、`scheduleWeekdays`、`triggerOnDeviceConnect`、`triggerOnNetworkAvailable`、`requireWifi`、`requireCharging` |
| 通知偏好 | `notifyLevel` |
| 多目标备份组 | `backup`、`policyVersion`、有序 `destinations`、`selectRecommended`、`preferredEntryIds`、`selectedSources`、`currentSourceReferences`，以及所选端点的稳定引用 |

选中云盘文件被本任务安全替换后，当前对象引用随任务配置保存，支持模式切换和设备接管。原始选择用于识别任务定义；当前引用只在落位核验成功后更新，写入配置后才接受基线并清除恢复记录。更换源选择后旧绑定失效，不能自动采用无关的同名对象。该引用不包含内容摘要、基线或恢复状态。

运行记录、分类计数、分页结果明细及其回收分组和可找回路径、独立失败条目文件、实际速度、动态并发、退避、设备会话反馈、复制检查点和即时进度只保存在本机。基线、首次预览确认、本机固定的推荐目标及其源账户绑定、待确认删除、覆盖恢复记录、运行记录中的实际参与端及末次计算日历定时的本机时区也不进入快照；`.folderspan-recycle` 和任务临时文件不由配置同步上传。复制中转文件的临时路径权限及产物归属只随当前协程使用，不作为配置上传。

应用快照后，同步任务会重新核对本机定义指纹。模式、端点、路径、执行设备、有序目标或源选择改变时，清空该任务的基线、首次确认和待确认删除；未处理恢复记录保留原端点与路径。定义不变时保留本机基线、确认及固定推荐目标；实际账户或目标绑定变化后仍需重新预览，不能由配置快照授权改选。删除任务也不会丢弃其未处理恢复记录。

快照移除任务或改变执行设备时，取消该任务在本机的排队/执行并清理旧运行记录；只修改定义而未改变执行设备时保留记录。每天或每周的时间、星期发生变化时重新计算下次运行时间，未改变相关定时设置时保留原时间，以便到期补跑。他机任务不排程，也不能继承原设备的首次预览确认。

旧快照缺少新增字段时使用更新模式、保留两份冲突、开启回收目录、保留 30 天、删除阈值 100、仅失败及需要确认时通知；事件与运行条件默认关闭。旧任务首次加载补写当前执行设备，不触发配置上传。Web 使用登录宿主的设备标识；旧宿主缺少标识时保持既有行为。

混用旧版或回退前，应先停用新模式、每天/每周定时及后台任务，并保留新版本以处理恢复记录。旧版可能忽略新字段，或因不认识新的定时枚举而拒绝快照；不能依赖旧版保留新模式的语义、设备归属、删除保护或首次确认。配置快照不含本机恢复数据，不能用它替代执行设备的恢复记录或回收文件。

## 内容加密的位置引用与本机会话

`NetworkDriveExtras.contentEncryption`（ProtoNumber 8）仅包含 `formatVersion`、`enabled`、`root`（已有 `StoragePath`）和 `vaultId`。数据库和 Pro 网络快照沿用现有加密 extras，不另存密码或明文内容密钥。账号、连接编号用于当前执行端的授权归属，不进入远端密码位置的密钥作用域。

新增和编辑网络支持离线填写并保存内容加密意图。尚未验证的位置以空 `vaultId` 保存并显示“待验证”；已有位置保留原引用。离线保存不保留内容密码，也不创建远端资料。联网后需重新进入编辑页，输入密码并保存，完成远端检查、初始化或解锁后才允许访问加密位置；验证失败不得退回明文上传。只读、能力不支持或已知损坏的位置仍不能启用加密。

开启内容加密后，开关下方直接显示一个密码框和生成密码按钮，无弹窗和确认密码。输入草稿独立于连接地址、账号和协议登录密码，修改这些字段保留输入；生成按钮使用全部字符组生成 1024 字符安全随机密码并直接更新输入框。输入草稿不进入数据库或同步快照。

Network add/edit forms support saving encryption intent offline. An unverified location has an empty `vaultId` and remains pending; existing location identities are preserved. Content passwords are never persisted. Reopen the form when connected, enter the password and save to inspect and initialize or unlock the location. Pending locations block content access rather than falling back to plaintext uploads. Known read-only, unsupported or damaged locations cannot enable encryption.

Enabling content encryption reveals one inline password field and a generate-password button, with no dialog or confirmation field. Editing the address, account or protocol login password preserves the independent content-password draft. Generate directly replaces the input with a 1024-character cryptographically random password using the full supported character pool. Password drafts are excluded from the database and sync snapshots.

远端密码描述仅包含公开派生参数及受密码认证加密保护的位置主密钥；新设备从同一位置读取材料并输入密码后独立解锁。原生执行端通过现有私有安全存储保护本机主密钥副本，`auth.storage.password-location.*` 属于本机数据，不能加入普通设置白名单、配置快照或凭据包装密钥快照。该命名空间也包含初始化核对状态，不属于用户配置。

内容密码、派生密钥、明文主密钥、暂存文件、已观察修订及会话解锁状态均不同步。持久密钥记录存在不等于已解锁；锁定、退出、切换账号/目标/会话后必须重新解锁。错误和日志不得附带密码或持久密钥记录原文，解析敏感记录失败使用不包含原始输入的错误。

当前处于开发阶段，不提供旧加密格式迁移、应用版本升级、恢复文件备份或兼容层。功能接入和平台/协议实际验收状态以 `openspec/changes/extend-network-content-encryption/implementation.md` 及任务清单为准；密码与格式单元测试通过不代表所有协议已经可用。
