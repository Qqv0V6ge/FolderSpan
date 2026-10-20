# 权限需求与新增指引

本文用于记录权限设置页的需求与后续新增权限的开发清单，确保各平台实现一致且可维护。

## 设计原则
- 设置入口仅在 `PlatformPermissionProvider.permissions()` 非空时展示（`SettingsScreen`）。
- 列表只包含当前平台“可请求或可跳转设置”的权限。
- `status()` 返回实际状态；系统没有通用状态查询 API 时返回 `PermissionStatus.Unknown`，页面提示到系统设置确认；不支持的平台返回 `PermissionStatus.Unsupported`。
- 已授权权限的“关闭”动作通过 `openSettings()` 引导用户到系统设置完成。
- Web/WASM 平台的“设置”跳转为帮助链接或浏览器设置页面。
- `RequestOnce` 用于系统在拒绝后不再重复弹框的权限：未请求时显示“申请”，拒绝后显示“前往设置”。状态检查和通知后端初始化不触发申请。

## 当前权限清单
| ID | 展示名称 | 平台 | Action | 备注 |
| --- | --- | --- | --- | --- |
| `read_external_storage` | 读取外部存储 | Android | `Request` | READ_EXTERNAL_STORAGE（Android 9 及以下可能包含 WRITE_EXTERNAL_STORAGE） |
| `all_files_access` | 所有文件访问 | Android (R+) | `OpenSettings` | 仅可引导系统设置授权 |
| `notifications` | 通知权限 | Android (T+), iOS, JS/WASM、macOS 10.14+ | `Request` / macOS `RequestOnce` | Web 仅在 `Notification` 可用时展示；macOS 使用真实系统通知状态，开发态 JVM 无应用身份时显示不支持 |
| `local_network` | 局域网访问 | Android 17+、macOS 15+ | `Request` | macOS 显示“需在系统设置确认”，同时提供申请与前往设置入口 |
| `files_and_folders` | 文件与文件夹访问 | macOS 10.15+ | `OpenSettings` | 桌面、文稿、下载、移动磁盘及网络磁盘；状态显示需系统确认 |
| `full_disk_access` | 完全磁盘访问（可选） | macOS 10.14+ | `OpenSettings` | 管理系统保护的文件和其他应用数据时使用，普通文件操作不要求开启 |
| `app_management` | 应用管理（可选） | macOS 13+ | `OpenSettings` | 修改、替换或删除其他应用时使用，普通文件操作不要求开启 |
| `battery_optimization` | 电池优化 | Android (M+) | `Request` | 通过系统设置申请忽略优化 |
| `shizuku` | Shizuku 权限 | Android (M+) | `Request` | 服务缺失时标记为 `Unsupported` |
| `login_startup` | 开机启动 | JVM (Windows/macOS/Linux) | `Request` | 注册当前用户登录后自动启动 FolderSpan；开发态 JVM 启动器标记为 `Unsupported` |

## macOS 局域网权限

- 浏览器访问正常或应用可以接受连接，不代表应用拥有主动连接局域网设备的权限。接收设备分享会主动连接发送设备，因此同样需要本地网络权限。
- macOS 没有通用 API 可直接查询权限开关，也没有显式弹出授权框的 API。依据 [Apple TN3179](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy)，仅在用户点击“申请”后，对可用网卡的 IPv6 链路本地地址执行一次 UDP `connect`，不发送数据包，尝试触发首次系统授权框。
- 触发方式为尽力而为；没有可用 IPv6 链路本地地址时也可能不弹框。连接成功、路由失败或返回应用均不能证明开关状态，始终保留 `Unknown`，不伪造已授权或拒绝。
- 已拒绝或未弹框时，点击“前往设置”，进入“隐私与安全 → 本地网络”开启 FolderSpan。页面加载、启动权限提醒和返回前台只读取状态，不主动触发授权请求；`Unknown` 不当作已确认缺失的权限加入启动提醒。

## macOS 通知与文件权限

- 通知权限复用现有 Nucleus UserNotifications 桥接：状态读取 `getNotificationSettings`，只有点击“申请”才调用 `requestAuthorization`，申请提醒、声音和角标；拒绝后跳转通知设置。状态回调可能来自后台线程，页面通过自身协程更新 UI。原生接口不可用时返回 `Unsupported`；状态读取失败或超时返回 `Unknown`，不误报拒绝。参见 [Apple 通知授权 API](https://developer.apple.com/documentation/usernotifications/unusernotificationcenter/requestauthorization(options:completionhandler:))。
- 文件与文件夹权限按真实文件访问由系统逐项授权。打包配置包含 `NSDesktopFolderUsageDescription`、`NSDocumentsFolderUsageDescription`、`NSDownloadsFolderUsageDescription`、`NSNetworkVolumesUsageDescription` 与 `NSRemovableVolumesUsageDescription`，解释对应操作的用途。权限页提供“文件与文件夹”设置入口，不通过读取受保护目录来探测开关。参见 [Apple 文件访问说明](https://support.apple.com/guide/security/controlling-app-access-to-files-secddd1d86a6/web)。
- 完全磁盘访问与应用管理只提供系统设置引导，由用户按实际任务选择开启；不会通过私有 TCC API 或读取权限数据库判定授权，也不会代替用户开启开关。无法可靠读取时显示 `Unknown`，不当作已确认缺失的权限加入启动提醒。应用管理用于更新或删除其他应用，参见 [Apple 隐私与安全设置](https://support.apple.com/guide/mac-help/change-privacy-security-settings-on-mac-mchl211c911f/mac)。

## 新增权限流程（Checklist）
1. **定义 ID**
   - 在 `core/src/commonMain/kotlin/com/folderspan/permission/PlatformPermissionProvider.kt`
     的 `PermissionIds` 中新增常量（kebab 风格的字符串）。
2. **补齐展示文案**
   - 在 `app/shared/src/commonMain/kotlin/com/folderspan/ui/screen/settings/PermissionSettingsScreen.kt`
     的 `permissionDisplay()` 中添加标题与描述。
3. **平台列表入口**
   - 在各平台 `PlatformPermissionProvider.*.kt` 的 `permissions()` 中按平台与版本条件加入。
   - 对不支持的平台不加入列表，或在 `status()` 返回 `Unsupported`。
4. **状态与请求逻辑**
   - 为新权限补齐 `status()` 与 `request()` 分支。
   - 若系统不允许主动请求，设置 `PermissionAction.OpenSettings`。
5. **设置跳转**
   - 在 `openSettings()` 中提供系统设置入口或帮助链接。
   - Android 无明确入口时可回退到应用详情页。
6. **平台配置**
   - Android：更新 `AndroidManifest.xml` 与运行时权限请求（如需）。
   - iOS：更新 `Info.plist` 说明与能力配置（如需）。
   - Web/WASM：确认 API 可用性与权限策略。
7. **验证**
   - 权限列表是否出现、状态是否可刷新、请求与设置跳转是否可用。

## 新权限模板（最小落地）
- `PermissionIds.NewPermission = "new_permission"`
- `permissionDisplay()` 添加展示文案
- `PlatformPermissionProvider.permissions()` 增加入口
- `status()` / `request()` / `openSettings()` 增加分支
- 必要时补齐平台配置与文档说明
