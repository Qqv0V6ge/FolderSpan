# 设置与数据同步白名单

本文件记录允许同步到服务器的普通设置项与数据快照。同步代码中的普通设置白名单必须与这里“允许同步的普通设置”表保持一致；数据快照 key 必须与手动数据同步分类保持一致。

同步数据分两类：

- 普通设置：逐个 `settings.*` key 同步，用户修改某个白名单设置时只上传该 key。
- 数据快照：书签、收藏、设备、角色、网络盘、同步任务等不是 `settings.*` 单项设置，而是以一个快照 key 上传当前分类配置。

网络盘与远程连接快照属于敏感快照。用户必须先在“设置 → 安全 → 同步数据加密”中配置 256 位同步密钥；密钥使用安装级密钥再次加密后只保存在本机，并在首次同步时绑定当前账号。上传前，本机先解密数据库中的密码/密钥，再在内存中把完整快照封装为账号绑定的 AES-256-GCM 密文；另一台设备填写同一同步密钥后，解开快照并使用该设备的本地密钥重新加密入库。服务器不会收到同步密钥、网络密码、私钥或 TURN 密码明文。旧版裸快照和使用其他账号、其他密钥或被篡改的密文均失败关闭。

同步策略：当前设备本机优先。启动或登录后只从服务器补齐本机缺失的白名单 key，不覆盖本机已有值；用户修改某个白名单设置时，仅上传该设置 key，不批量更新整份白名单快照。

失败补推策略：更新什么，下次只补推什么。白名单设置或数据快照上传失败时记录具体 key；下次启动、登录或同步前先补推这些待上传 key，成功后清除对应记录；如果补推仍失败，本轮不从服务器拉取远端值，避免远端旧值覆盖本机新值。

## 手动数据同步分类

| 页面分类 | 上传方式 | 远端 key | 内容范围 | 备注 |
|---|---|---|---|---|
| 设置 | 普通设置项 | 下方 `settings.*` key | 可跨设备共享的应用设置 | 逐项上传和拉取，详见“允许同步的普通设置”。 |
| 书签 | 数据快照 | `app.bookmarks.snapshot` | 侧边栏书签 | 按书签类型和路径合并去重。 |
| 收藏 | 数据快照 | `app.favorites.snapshot` | 文件收藏列表 | 不同步 Share 协议收藏。 |
| 设备 | 数据快照 | `app.devices.snapshot` | 非安全设备元数据 | 只同步设备展示等非安全元数据；连接审批、连接角色、本地接收路径与本机 `settings.deviceId` 均不跨设备同步。 |
| 角色 | 数据快照 | `app.roles.snapshot` | 设备访问角色、权限、角色-权限关联 | 远端快照为空时不覆盖本机角色配置；应用非空角色快照时会在同一互斥边界内撤销全部既有设备/WebRTC 角色令牌，自动授权角色在签发前后均重新校验。 |
| 网络盘 | 账号加密快照 | `app.networks.snapshot` | 网络存储配置、密码与协议私钥 | 仅在本机同步密钥可用且绑定当前账号时上传/恢复；服务器只保存 AES-256-GCM 密文。 |
| 远程连接 | 账号加密快照 | `app.webRtcRooms.snapshot` | WebRTC 房间、TURN 用户名与密码 | 与网络盘使用同一账号同步密钥；恢复后使用目标设备的本地密钥重新加密 TURN 密码。 |
| 同步任务 | 数据快照 | `app.syncTasks.snapshot` | 自动同步任务配置 | 运行时间、下次执行时间、最近状态和消息会重置为初始状态。 |

## 允许同步的普通设置

| Key | 上传 | 类型 | 默认值 | 页面/功能 | 备注 |
|---|---|---|---|---|---|
| `settings.deviceName` | 是 | string | `""` | 设备信息 | 设备展示名称，不包含设备唯一标识。 |
| `settings.fileShare.enabled` | 是 | boolean | `true` | 文件共享 | 文件共享开关。 |
| `settings.fileShare.port` | 是 | int | `12040` | 文件共享 | 文件共享端口。 |
| `settings.easyFileShare.port` | 是 | int | `1204` | 快捷分享 | 快捷分享端口。 |
| `settings.easyFileShare.autoStart` | 是 | boolean | `false` | 快捷分享 | 应用启动时自动启动快捷分享。 |
| `settings.easyFileShare.autoStartOnOpen` | 是 | boolean | `false` | 快捷分享 | 打开页面时自动启动快捷分享。 |
| `settings.easyFileShare.sharePaths` | 是 | stringList | `[]` | 快捷分享 | 默认分享路径列表。 |
| `settings.easyFileShare.autoStopOnExit` | 是 | boolean | `false` | 快捷分享 | 离开页面时自动关闭服务。 |
| `settings.easyFileShare.passwordAccess` | 是 | boolean | `false` | 快捷分享 | 链接访问密码开关。 |
| `settings.easyFileShare.encryption` | 是 | boolean | `false` | 快捷分享 | 链接传输加密开关。 |
| `settings.easyFileShare.hideFile` | 是 | boolean | `false` | 快捷分享 | 链接分享隐藏文件开关。 |
| `settings.easyFileShare.tapToSendOnDevice` | 是 | boolean | `true` | 快捷分享 | 点按设备立即发送。 |
| `settings.easyFileShare.deviceHideFile` | 是 | boolean | `false` | 快捷分享 | 分享到设备时默认隐藏文件。 |
| `settings.easyFileShare.allowDeviceShare` | 是 | boolean | `true` | 快捷分享 | 允许其他设备分享给我。 |
| `settings.easyFileShare.allowUpload` | 是 | boolean | `false` | 快捷分享 | 链接分享页面允许上传。 |
| `settings.easyFileShare.autoUpdateLinkShareFiles` | 是 | boolean | `true` | 快捷分享 | 当前分享列表变化后自动更新已授权链接设备文件。 |
| `settings.easyFileShare.autoUpdateDeviceShareFiles` | 是 | boolean | `true` | 快捷分享 | 当前分享列表变化后自动更新已分享设备文件。 |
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

| Key/范围 | 原因 |
|---|---|
| `settings.deviceId` | 设备唯一标识，本机态。 |
| `settings.crypto.*` | 本地数据库加密密钥和算法配置，包含敏感材料或安全关键参数；只用于当前设备，不作为同步密钥。 |
| `settings.sync.encryption.*` | 本机同步密钥密文、版本和账号绑定指纹；只保存在本机，禁止上传。移除或更换密钥后，旧服务器密文无法恢复。 |
| `settings.fileShare.autoAuthorizeDeviceConnect`、`settings.fileShare.autoAuthorizeRoleId` | 本机授权策略；远端同步不得静默开启自动授权或选择高权限角色。 |
| `settings.easyFileShare.autoApprove` | 本机 LinkShare 授权策略；远端同步不得静默开启自动批准并绕过本机确认。 |
| `settings.app.lastCrash`、`settings.app.lastSessionForeground` | 运行状态和诊断信息，不属于用户偏好。 |
| `settings.file.remoteOpenDownloadDir` | 本机绝对路径，跨设备不可移植。 |
| `settings.bookmark.defaultInitialized` | 初始化状态，不属于用户偏好。 |
| `settings.notification.startupPermissionReminderHandled` | 本机提醒状态。 |
| `settings.app.onboarding.completed` | 首次引导状态，本机态。 |
| `settings.sync.lastTimestamp` | 全局同步游标，不属于用户偏好。 |
| `settings.sync.entryTimestamps` | 按配置/快照条目维护的本机增量游标表；普通设置项直接使用对应设置 key 记录，不上传到服务器。 |
| `settings.sync.pendingSettingKeys`、`settings.sync.pendingSnapshotKeys` | 本机失败补推队列，不上传到服务器。 |
| `settings.sync.manualData.selectedCategories` | 手动数据同步页分类开关状态，仅用于本机记住勾选项，不上传到服务器。 |
| `settings.editor.showLineNumbers`、`settings.editor.automaticWrap` | 编辑器本机显示偏好；自动换行与设备屏幕尺寸相关，不跨设备同步。 |
