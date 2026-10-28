# 权限需求与新增指引

本文用于记录权限设置页的需求与后续新增权限的开发清单，确保各平台实现一致且可维护。

## 设计原则
- 设置入口仅在 `PlatformPermissionProvider.permissions()` 非空时展示（`SettingsScreen`）。
- 列表只包含当前平台“可请求或可跳转设置”的权限。
- `status()` 返回实际状态；系统没有通用状态查询 API 时返回 `PermissionStatus.Unknown`，页面提示到系统设置确认；不支持的平台返回 `PermissionStatus.Unsupported`。
- 已授权权限通过“前往设置”或“设置说明”管理，页面不直接关闭系统授权。
- Web/WASM 平台使用当前网站的权限设置说明，不直接跳转浏览器内部设置页面。
- `RequestOnce` 用于系统在拒绝后不再重复弹框的权限：未请求时显示“申请”，拒绝后显示“前往设置”或“设置说明”。状态检查和通知后端初始化不触发申请。
- `ShowInstructions` 用于按位置授权、没有全局开关或只能通过实际业务操作触发授权的能力；权限页显示“设置说明”，不会伪造申请成功。`settingsInstructions` 可为需要申请的权限补充站点设置或外部管理器说明。
- 页面进入、返回前台和手动刷新均重新检查权限；普通运行时权限被拒绝时也保留设置入口，供旧安装或永久拒绝场景恢复。

## 当前权限清单
| ID | 展示名称 | 平台 | Action | 备注 |
| --- | --- | --- | --- | --- |
| `read_external_storage` | 读取外部存储 | Android | `Request` | 按版本申请存储或媒体读取；Android 9 及以下可能包含 WRITE_EXTERNAL_STORAGE |
| `all_files_access` | 所有文件访问 | Android (R+) | `OpenSettings` | 仅可引导系统设置授权 |
| `notifications` | 通知权限 | Android、iOS、JS/WASM、Windows/Linux、macOS 10.14+ | Android 13+ `Request`；iOS/macOS/Web `RequestOnce`；其他 `OpenSettings` | Android 同时检查系统通知开关；Windows 读取 ToastNotifier.Setting；Linux 无统一查询 API 返回 Unknown；Web 限安全上下文和通知 API 可用 |
| `local_network` | 局域网访问 | Android 17+、iOS 14+、macOS 15+、Windows/Linux、支持 Permissions API 的安全 Web 上下文 | 原生移动端/macOS `Request`；Windows/Linux `OpenSettings`；Web `ShowInstructions` | Apple 平台无通用开关查询，显示需手动确认；桌面引导防火墙；Web 仅查询 local-network，不发起额外连接，不支持查询时返回 Unsupported |
| `files_and_folders` | 文件与文件夹访问 | iOS、macOS 10.15+、Windows/Linux、支持保存文件选择器的安全 Web 上下文 | macOS `OpenSettings`；其他 `ShowInstructions` | macOS 引导隐私设置；iOS 按用户选择位置授权；Windows/Linux 按目标路径检查用户权限；Web 在接收文件时由真实保存框按文件授权，无全局开关 |
| `full_disk_access` | 完全磁盘访问（可选） | macOS 10.14+ | `OpenSettings` | 管理系统保护的文件和其他应用数据时使用，普通文件操作不要求开启 |
| `app_management` | 应用管理（可选） | macOS 13+ | `OpenSettings` | 修改、替换或删除其他应用时使用，普通文件操作不要求开启 |
| `battery_optimization` | 电池优化 | Android (M+) | `OpenSettings` | 通过系统设置调整忽略优化 |
| `shizuku` | Shizuku 权限 | Android (M+) | `Request` | 服务缺失时标记为 `Unsupported` |
| `root` | Root 权限 | Android | `Request` | 通过当前 Root 管理器申请；保留外部管理器的授权调整说明 |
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

## Android 与 iOS

- Android 所有支持版本均展示通知项。Android 13 以下进入通知设置；13 及以上申请 `POST_NOTIFICATIONS`。状态同时检查 `NotificationManagerCompat.areNotificationsEnabled()` 和运行时权限，不再把旧版本的系统通知关闭状态报告为已授权。参见 [Android 通知权限](https://developer.android.com/develop/ui/views/notifications/notification-permission)。
- Android 通知与 Android 17 局域网申请记录曾明确观察到的拒绝，再结合 `shouldShowRequestPermissionRationale()` 判断是否需要设置恢复；首次未申请或通知弹窗被滑走不会直接误判为永久拒绝。权限页始终为拒绝后的可申请项保留设置按钮，兼容升级前已拒绝的安装。参见 [Android 运行时权限](https://developer.android.com/training/permissions/requesting) 与 [本地网络权限](https://developer.android.com/privacy-and-security/local-network-permission)。
- Shizuku 与 Root 保留各自授权申请；调整授权使用外部管理器说明，不再误跳本应用的 Android 权限详情。外部服务不可用时仍可查看启动服务或恢复授权的说明。
- iOS 14 起列出本地网络项，采用 [Apple TN3179](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy) 的 scoped IPv6 UDP connect 方式尽力触发首次提示，不发送报文，仅显式点击时执行。被动状态查询始终为 `Unknown`；拒绝或未弹框时进入应用设置。模拟器不支持本地网络隐私弹窗，必须用真机验证系统提示。
- iOS 通知使用 `RequestOnce`，拒绝后进入设置；查询缺失、异常或超时、申请出错均返回 `Unknown`。文件访问项提供按位置授权说明，实际文件选择仍走已有 security-scoped resource 流程，不增加不存在的“完全磁盘访问”开关。

## Windows 与 Linux

- Windows 通知通过 PowerShell 调用只读的 [WinRT ToastNotifier.Setting](https://learn.microsoft.com/en-us/uwp/api/windows.ui.notifications.toastnotifier.setting)，AUMID 与现有 Nucleus 通知后端一致。明确的 Enabled/Disabled 状态才映射为授权/拒绝；应用未注册、命令失败或未知输出为 `Unknown`。查询在 IO 协程执行，不发通知，也不改注册表或策略。
- Windows 通知设置使用 [ms-settings:notifications](https://learn.microsoft.com/en-us/windows/apps/develop/launch/launch-settings)；局域网入口进入 Windows 防火墙。网络规则涉及当前配置、端口、方向、程序路径及远端，页面不把规则查询或本机监听简化成全局授权结论。参见 [Windows 防火墙规则](https://learn.microsoft.com/en-us/windows/security/operating-system-security/network-security/windows-firewall/rules)。
- Linux 通知无统一的每应用授权查询 API，返回 `Unknown`；设置按 GNOME、KDE 或 Xfce 尝试对应通知面板，失败后打开相应桌面的官方说明：[GNOME](https://help.gnome.org/users/gnome-help/stable/shell-notifications.html)、[KDE](https://docs.kde.org/stable_kf6/en/plasma-workspace/kcontrol/notifications/index.html)、[Xfce](https://docs.xfce.org/apps/xfce4-notifyd/preferences)。局域网入口尝试已安装的 firewall-config、gufw，否则打开 [firewalld 官方说明](https://firewalld.org/documentation/utilities/firewall-config.html)。不会自行提权、关闭防火墙或新增放行规则。
- Windows/Linux 文件权限按目标路径、用户及系统策略决定，权限页提供可滚动的操作说明，不读取受保护目录探测、不提供虚构全局授权按钮。原生设置窗口由用户关闭，不交给会超时终止子进程的查询命令执行器管理。

## Web JS 与 Wasm

- 仅在安全上下文且相关浏览器 API 可用时展示能力。通知保持从点击事件同步调用 `requestPermission()`，保留用户手势；拒绝走站点设置说明，Promise 拒绝或未知值不冒充用户拒绝。参见 [Notifications 标准](https://notifications.spec.whatwg.org/)。
- 局域网只调用 Permissions API 的 `local-network` 查询，查询支持时显示已有状态，浏览器不支持返回 `Unsupported`，仍可查看站点设置说明；不探测旧别名，不通过虚拟 fetch 发起额外连接。授权由用户实际连接设备时的浏览器提示完成。参见 [Chrome Local Network Access](https://developer.chrome.com/blog/local-network-access) 与 [LNA 规范](https://wicg.github.io/local-network-access/#permissions)。
- 支持 `showSaveFilePicker` 时展示文件保存授权说明，访问仅按真实保存操作的文件句柄授予，不汇总为全站已授权状态。
- 浏览器内部设置页无法由普通网页直接打开，权限页使用站点权限说明对话框，不再用 Chrome 专属帮助链接冒充本站设置入口。调整浏览器权限后可返回本页手动刷新。

## 新增权限流程（Checklist）
1. **定义 ID**
   - 在 `core/src/commonMain/kotlin/com/folderspan/permission/PlatformPermissionProvider.kt`
     的 `PermissionIds` 中新增常量（snake_case 字符串）。
2. **补齐展示文案**
   - 在 `core/src/commonMain/libres/strings/app_en.xml` 与 `app_zhHans.xml` 添加标题、描述及必要的设置说明，再由平台目录构造 `PlatformPermission`。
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
- Libres 中英文资源添加展示文案
- `PlatformPermissionProvider.permissions()` 增加入口
- `status()` / `request()` / `openSettings()` 增加分支
- 必要时补齐平台配置与文档说明
