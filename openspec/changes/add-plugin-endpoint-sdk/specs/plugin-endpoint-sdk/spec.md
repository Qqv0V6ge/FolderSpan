## Purpose

让插件通过独立 Endpoint SDK 按本地、设备、分享和网络四类来源获取文件入口；各类来源保留自己的操作和类型，返回可与 fs 衔接的 FileRef，并遵循当前授权及来源权限。

## ADDED Requirements

### Requirement: 按来源组织的独立 SDK

系统 SHALL 提供 `@folderspan/sdk/endpoint`，导出 `Endpoint` 和来源专用公共类型；SDK 根入口 SHALL 同步导出。Endpoint SHALL 分为 `local`、`devices`、`shares`、`networks`，不挂在 fs 下，不提供混合来源的扁平 list/get/listRoots。

local SHALL 是本地单例入口，提供 get、listRoots、getHomeDirectory、getCacheDirectory、getAppDirectory、listBookmarks。devices SHALL 提供 list/get，返回带 listRoots、三个标准目录查询及 listBookmarks 的 DeviceEndpoint。shares SHALL 提供 list/get，返回带 listEntries 的 ShareEndpoint；networks SHALL 提供 list/get，返回带 listRoots 的 NetworkEndpoint。查询 SHALL 异步返回 Promise。

#### Scenario: 来源专用对象
- **WHEN** 插件从独立入口获取设备、分享和网络对象
- **THEN** 对象分别具有对应来源的方法，分享和网络不暴露设备的主目录或缓存目录方法

#### Scenario: 来源类型隔离
- **WHEN** 插件把网络 id 传给 devices.get
- **THEN** TypeScript 类型检查拒绝该用法，宿主绕过类型的调用返回 invalid_argument

### Requirement: 当前来源与详情

devices/shares/networks 的 list SHALL 只列举对应类型、当前可访问且处于 files.endpoints 范围内的来源，按 id 去重，无匹配来源返回空数组。设备 SHALL 包含 Session/WebRTC；分享 SHALL 限有效 Remote 会话。来源详情 SHALL 包括 id、kind、name、available、pathSeparator、capabilities；id SHALL 原样用于 FileRef.endpoint。

local.get SHALL 返回 local 来源详情。非法或类型不匹配的 id SHALL 返回 invalid_argument；查询范围外来源 SHALL 返回 permission_denied；有效远端 id 不存在或断开 SHALL 返回 not_connected。查询 SHALL 复用宿主持有的来源，不主动扫描或连接，不暴露密码、令牌或客户端。available SHALL 表示当前来源快照，不保证后续 IO 成功。

#### Scenario: 缓存对象后断开
- **WHEN** 插件缓存设备对象后，来源被宿主移除，再调用对象的目录方法
- **THEN** 宿主重新查询来源并返回 not_connected

### Requirement: 当前授权与来源能力

列表和详情 SHALL 需要任一已声明且已授予的 files.read 或 files.write；目录、根入口、分享条目和书签查询 SHALL 需要 files.read。每次调用 SHALL 验证认证链、启用状态、当前授权、来源能力及 files.endpoints。列表在范围外 SHALL 返回空数组，其他查询 SHALL 拒绝。正式和开发环境 SHALL 使用相同规则。

capabilities SHALL 包含 read/write/rename/delete，结合当前插件授权和来源能力；files.write SHALL 不隐含 files.read。

#### Scenario: 撤销已有对象的权限
- **WHEN** 用户撤销 files.read，插件通过此前取得的设备对象查询主目录
- **THEN** 调用返回 permission_denied，不查询来源或目录

### Requirement: 本地与设备的标准目录和书签

本地和设备 SHALL 提供主目录、缓存目录、应用目录的 FileRef 查询，不通过名称或根路径推测目录。设备 SHALL 通过已认证的 Session/WebRTC 查询远端真实目录，不返回宿主本机目录。远端 SHALL 按当前设备角色读取范围过滤目录位置；设备分享会话 SHALL 无法查询会话范围外的标准目录。缺少目录或传输不支持时 SHALL 返回明确错误。

目录位置 SHALL 仅是元数据，不授权访问应用私有缓存、数据库或其他受保护内容；fs SHALL 保持原有敏感路径、符号链接及来源权限校验。书签 SHALL 包括 id/name/type/ref，来源于本机或远端书签；非法和受保护路径 SHALL 不作为书签入口暴露。

#### Scenario: 查询当前设备的目录
- **WHEN** 插件声明 local 并拥有 files.read，调用 Endpoint.local 的标准目录查询
- **THEN** 返回 endpoint 为 local 的主目录、缓存目录或应用目录引用

#### Scenario: 查询远端目录
- **WHEN** 插件获取已连接设备并查询标准目录
- **THEN** 返回远端目录路径及该设备 id，设备角色范围外的位置返回 permission_denied

#### Scenario: 缓存位置不会打开私有内容
- **WHEN** 插件取得本地缓存位置并尝试通过 fs 读取受保护的缓存内容
- **THEN** 文件操作仍返回 permission_denied

### Requirement: 根入口、分享条目与引用衔接

本地、设备和网络的 listRoots SHALL 返回 name/isDirectory/ref；分享的 listEntries SHALL 返回会话允许的共享文件或目录。fs 文件元数据 SHALL 包含 ref 并保持其他字段，引用 SHALL 可直接用于后续文件操作。根入口和共享条目 SHALL 过滤非法路径及受保护条目。路径校验 SHALL 支持反斜杠绝对路径，同时拒绝穿越和设备命名空间前缀。

#### Scenario: 浏览 SMB
- **WHEN** 插件通过网络对象取得反斜杠根入口并传给 fs.list
- **THEN** 校验通过，返回文件条目保留同一来源的 ref

#### Scenario: 单文件分享
- **WHEN** 远端会话仅分享文件，插件调用分享对象的 listEntries
- **THEN** 返回 isDirectory 为 false 的文件条目和对应分享 ref
