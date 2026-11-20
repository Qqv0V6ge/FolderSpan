# manage-network-drives Specification

## Purpose
TBD - created by archiving change add-network-drive-management. Update Purpose after archive.
## Requirements
### Requirement: Network drawer add entry
The system SHALL always render the drawer "网络" entry with expand/collapse controls.
When expanded, the drawer entry SHALL present a single Add action that opens the network protocol selection screen.

#### Scenario: Open protocol selection from the drawer
- **WHEN** the user expands the drawer "网络" entry and taps Add
- **THEN** the network protocol selection screen is opened

### Requirement: Network protocol selection
The system SHALL present a protocol selection screen listing FTP, SFTP, SMB, WebDav, and LinkShare.
On JS/WASM platforms, FTP/SFTP/SMB entries SHALL be disabled and display a not-supported hint.
Selecting an enabled protocol SHALL open that protocol's dedicated add screen.
Selecting a disabled protocol SHALL NOT open the add screen and SHALL surface a not-supported message.

#### Scenario: Choose a protocol
- **WHEN** the user selects FTP from the protocol list on a supported platform
- **THEN** the FTP add screen is opened

#### Scenario: Choose LinkShare
- **WHEN** the user selects LinkShare from the protocol list
- **THEN** the LinkShare add screen is opened

#### Scenario: Disabled protocol on web
- **WHEN** the user taps SMB from the protocol list on JS/WASM
- **THEN** the add screen is not opened
- **AND** a not-supported hint is shown

### Requirement: Load persisted network entries on startup
The system SHALL load persisted network entries from the database on app start and populate NetworkState for disk switching.

#### Scenario: Restore persisted network entries
- **WHEN** the app launches and stored network entries exist
- **THEN** NetworkState contains those entries for disk switching

### Requirement: Network entry management screen
The system SHALL provide a network management screen accessible from the drawer network section.
The screen SHALL list all network entries and display name, protocol, host, username, and whether the entry is saved locally.
The screen SHALL allow toggling the saved-local status; enabling it SHALL persist the entry, disabling it SHALL remove the persisted record while keeping a session entry.
The screen SHALL allow editing entry details (name, host, username, password, pathSeparator, port, FTP passive/FTPS, SFTP private key/known_hosts, SMB share/domain) and update persisted records when applicable.
The screen SHALL allow deleting an entry with confirmation; deleting the currently selected network entry SHALL switch back to the local disk.

#### Scenario: Open network management
- **WHEN** the user taps the network management action in the drawer
- **THEN** the network management screen is opened

#### Scenario: Toggle persistence status
- **WHEN** the user enables the saved-local toggle for a network entry
- **THEN** the entry is stored in the database and marked saved locally

#### Scenario: Edit a persisted network entry
- **WHEN** the user edits a network entry that is saved locally
- **THEN** the entry details are updated in the database
- **AND** the list reflects the updated values

#### Scenario: Delete active network entry
- **WHEN** the user confirms deletion of a network entry that is currently selected
- **THEN** the entry is removed
- **AND** the desk switches back to the local disk

### Requirement: S3 connection required fields
The system SHALL provide an S3 configuration form that supports:
- AccessKeyId
- SecretAccessKey
- Bucket
- Region
- Endpoint (optional)
- SessionToken (optional)
- forcePathStyle (optional)

The system SHALL block save/test when required fields (AccessKeyId, SecretAccessKey, Bucket, Region) are empty.

#### Scenario: Save S3 entry with required fields
- **WHEN** the user fills AccessKeyId, SecretAccessKey, bucket, and region
- **THEN** the S3 form allows save and test actions

### Requirement: S3 endpoint and region consistency
When endpoint is provided, the system SHALL validate endpoint format and ensure region consistency for region-encoded endpoint hosts.

#### Scenario: Reject malformed S3 endpoint
- **WHEN** the user enters an invalid endpoint URL in the S3 form
- **THEN** the form shows endpoint format validation error
- **AND** save/test actions are blocked

#### Scenario: Reject endpoint region mismatch
- **WHEN** the endpoint host encodes a region and the configured region does not match
- **THEN** the form reports a mismatch validation error
- **AND** save/test actions are blocked until corrected

### Requirement: Actionable S3 test connection feedback
The system SHALL map common S3 connection failures to actionable feedback.

#### Scenario: Access key id invalid
- **WHEN** test connection fails with `InvalidAccessKeyId`
- **THEN** feedback explains AccessKeyId format or value is incorrect

#### Scenario: Signature mismatch
- **WHEN** test connection fails with `SignatureDoesNotMatch`
- **THEN** feedback suggests checking region, endpoint, and signing-related fields

#### Scenario: Access denied
- **WHEN** test connection fails with `AccessDenied`
- **THEN** feedback suggests checking key permissions and bucket access scope

### Requirement: Persisted network drive Pro synchronization

Persisted network drive entries SHALL be included in Pro configuration synchronization when the user is signed in.
Session-only network entries SHALL NOT be uploaded.
Sensitive network credentials SHALL be encrypted before remote storage.

#### Scenario: Persisted network drive is uploaded
- **WHEN** a signed-in user creates or edits a persisted network drive
- **THEN** the network drive snapshot is saved through the Pro settings API

#### Scenario: Session-only network drive is not uploaded
- **WHEN** a network entry is not saved locally
- **THEN** it is excluded from the network drive snapshot

#### Scenario: Network drive is restored
- **WHEN** a signed-in user pulls a valid network drive snapshot
- **THEN** persisted network drives are restored into local network storage

### Requirement: 新增存储选择与账号管理

新增协议 SHALL 直接接入现有网络添加与编辑页面，复用原页面的保存和测试入口，SHALL NOT 为其新增独立配置路由。网络添加与管理流程 SHALL 展示 NFS、HTTP/HTTPS 目录、Google Drive、Dropbox、Nextcloud、Seafile，并沿用原有协议入口。用户 SHALL 能连接、测试、保存、编辑、断开和移除相应条目；只读及授权状态 SHALL 明确展示。新增及编辑表单保存 SHALL 默认持久化，不提供会话保存开关。

#### Scenario: 保存新连接
- **WHEN** 用户完成有效连接配置并选择保存
- **THEN** 连接持久化且重启后可恢复，不要求额外选择“保存到数据库”

#### Scenario: 刷新不改变连接身份
- **WHEN** 已有云盘账号刷新令牌
- **THEN** 书签、同步及文件任务引用继续指向原连接

#### Scenario: 在原页面切换协议
- **WHEN** 用户在网络添加页面切换已有协议与新增 NFS、HTTP 或云盘协议
- **THEN** 当前页面和导航栈保持不变，仅配置字段、授权区域和只读提示随协议切换；保存与测试连接继续使用原页面入口

#### Scenario: 在原页面编辑新增连接
- **WHEN** 用户编辑已保存的新增协议连接
- **THEN** 系统在现有网络编辑页面展示对应配置，保存时保留连接身份并更新持久化记录，不跳转或替换成独立配置页面

### Requirement: Default storage is a scoped stable destination
用户 SHALL 能在现有网络管理入口选择或切换默认上传目标，保存稳定连接、盘或资料库及目标目录引用。原生配置属于当前应用配置，Web 配置按 Runtime 隔离；会话连接的默认选择 SHALL 仅在当前会话有效。切换 SHALL 只影响之后创建的操作，不修改在途任务或已保存规则的目标。

#### Scenario: Change the default during an upload
- **WHEN** 上传正在写入目标 A，用户将默认目标改为 B
- **THEN** 当前任务继续使用 A，之后新建且未显式选目标的操作预选 B

#### Scenario: Switch between Runtime addresses
- **WHEN** 用户从 Runtime A 切换到 B
- **THEN** 加载 B 所属的默认选择，不复用 A 的账号或目录引用

### Requirement: Invalid defaults do not redirect writes silently
默认目标在预选和任务提交时 SHALL 校验存在性、授权和写权限。目标被移除、失权或变为只读时 SHALL 显示失效并要求重新选择，不得静默回退到其他账号、任意根目录或本地位置。

#### Scenario: Default connection is deleted
- **WHEN** 用户移除当前默认目标的连接后发起上传
- **THEN** 系统提示默认目标不可用，不向另一个同名连接写入

#### Scenario: Default is session-only
- **WHEN** 以会话连接为默认目标的应用会话结束
- **THEN** 下一次启动不恢复该失效选择，也不创建持久化凭据或连接

### Requirement: Protocol add screens and default persistence
Each FTP/SFTP/SMB/WebDav add screen SHALL collect shared Network fields (name, host, username, password, pathSeparator).
The pathSeparator field SHALL default to "/" for FTP/SFTP/WebDav and "\\" for SMB, and be editable by the user.
The FTP add screen SHALL collect port (default 21), a passive-mode toggle (default enabled), and an FTPS toggle (default disabled).
The SFTP add screen SHALL collect port (default 22), an optional private key, and optional known_hosts content.
The SMB add screen SHALL collect share name (required), port (default 445), and an optional domain/workgroup.
The LinkShare add screen SHALL collect a share link, optional password, and an optional name (defaulting to the share link host).
Add and edit forms SHALL persist a valid saved entry and update NetworkState without displaying a "save to database" toggle. Editing SHALL preserve the existing connection identity. A failed save SHALL NOT be reported as successful or silently create a session-only substitute.

#### Scenario: Save a persisted network entry
- **WHEN** the user completes a valid protocol add screen and saves
- **THEN** the network entry is stored in the database
- **AND** the entry is added to NetworkState and restored after restart

#### Scenario: Save a session-only network entry
- **WHEN** the user edits an existing session-only network entry and saves the valid form
- **THEN** the entry is persisted in the database and marked saved in NetworkState
- **AND** the form does not offer a session-only save or a persistence toggle

#### Scenario: Save fails without creating a session-only substitute
- **WHEN** the user saves a valid network form but persistence fails
- **THEN** the form reports the failure and retains the editable draft
- **AND** no successful session-only save is substituted

#### Scenario: Default FTP port
- **WHEN** the user opens the FTP add screen
- **THEN** the port field is prefilled with 21

### Requirement: Encryption settings remain compact on shared forms
FTP、SFTP、SMB、NFS、WebDAV、S3、Google Drive、Dropbox、Nextcloud、Seafile 的新增与编辑表单 SHALL 共用默认关闭的内容加密开关。开启后 SHALL 在开关下方直接显示一个内容密码框和生成密码按钮，不使用密码弹窗或确认密码框。控件 SHALL 与其他表单字段使用统一左右内边距，加密区域不使用分隔线，不提供备份和旧格式维护操作。

Enabling content encryption SHALL reveal one inline password field and a generate-password button below the switch, without a dialog, confirmation field or section divider.

#### Scenario: Open an add or edit form
- **WHEN** 用户打开任一目标协议的新增或编辑页面
- **THEN** 加密区默认只显示开关，开启后显示一个密码框、生成按钮和简短说明，左右边界与其他字段一致
- **AND** 即使连接地址等字段尚未填写或目标离线，也可开启并输入内容密码

#### Scenario: Open a read-only or unsupported protocol
- **WHEN** 用户选择 HTTP/HTTPS 目录、LinkShare，或当前执行端缺少该协议基础读写及安全加密能力
- **THEN** 表单不提供可启用的加密上传开关，并明确展示对应只读或能力限制
- **AND** 不将无法安全启用的状态显示为已经支持

### Requirement: Password setup and unlock use one inline field
首次设置 SHALL 使用开关下方的内容密码框，保存时校验新建密码至少 12 个字符且不超过 1024 个字符；已有密码位置 SHALL 使用同一密码框输入原密码解锁，不要求确认密码。系统 SHALL 区分协议登录密码与内容加密密码，说明密码遗忘及元数据可见限制，且不得裁剪或隐式规范化密码。内容密码草稿 SHALL 独立于连接地址、账号和协议登录密码，修改这些字段不得清除输入或关闭内容加密开关。

The content-password draft SHALL remain independent of connection fields. Editing the address, account or protocol login password SHALL preserve the content password and switch state. Password validation SHALL run on save.

#### Scenario: Validate a new password
- **WHEN** 用户保存时未输入密码，或新建密码长度不符合要求
- **THEN** 密码框下方显示对应提示并阻止提交，保留可修改输入
- **AND** 不创建远端加密位置或显示设置成功

#### Scenario: Unlock a position on another device
- **WHEN** 用户在新设备选择已有位置并输入其正确密码
- **THEN** 保存时使用原密码解锁，不要求原设备、本机恢复文件或重新设置密码
- **AND** 错误密码保留原远端材料并提供可重试错误提示

#### Scenario: Generate a strong password
- **WHEN** 用户点击生成密码按钮
- **THEN** 系统使用现有安全随机源和全部字符组生成 1024 字符密码，直接替换密码框内容并清除输入校验错误
- **AND** 不需要选择强度、不打开额外弹窗、不修改连接字段或远端位置

Generating a password SHALL directly replace the field with a 1024-character cryptographically random password using the full supported character pool, without changing connection fields or remote data.

### Requirement: Encryption setup participates in the existing save lifecycle
新连接 SHALL 能在首次保存前设置内容加密，不要求先保存再重进页面。在线启用 SHALL 先验证表单与密码，再确认执行端完成位置创建或解锁及远端材料验证，最后持久保存连接引用和启用状态。离线 SHALL 允许填写并保存待验证的加密意图；未验证位置用空 `vaultId` 表示，已有位置保留原身份，内容密码不得持久化。测试连接 SHALL 不初始化或改变加密位置；失败 SHALL 不回退为明文写入或虚假的已启用状态。

Offline forms SHALL allow saving pending encryption intent without persisting the content password or writing remote metadata. Pending locations SHALL block content access until the user reconnects, re-enters the password and saves successfully. Known read-only, unsupported or damaged locations SHALL retain their existing restrictions.

#### Scenario: Save encryption settings while offline
- **WHEN** 目标暂时无法访问，用户填写加密设置并保存新增或编辑的网络
- **THEN** 系统保存待验证意图并清除临时内容密码，不进行远端初始化、不允许明文回退
- **AND** 联网后重新编辑并输入密码，验证真实位置、完成初始化或解锁后才允许访问加密位置

#### Scenario: Save a newly configured encrypted connection
- **WHEN** 用户完成有效连接字段和加密密码设置并首次保存
- **THEN** 系统验证位置创建或解锁成功后持久保存并启用，无需先退出再编辑

#### Scenario: Test without saving
- **WHEN** 用户输入加密设置后点击测试连接
- **THEN** 系统仅验证连接及已有位置的可读状态，不创建新位置、不改变启用状态或保存密码

#### Scenario: Remote setup or local persistence fails
- **WHEN** 远端初始化、解锁、校验或本地持久化任一步骤失败
- **THEN** 页面显示具体失败并保留可修正的表单，不标记已启用或回退为明文上传
- **AND** 已经产生的远端位置材料不被盲目删除；重试核实并复用原初始化结果

#### Scenario: Change connection fields while editing
- **WHEN** 用户修改连接地址、账号、协议登录密码、目标目录或资料库
- **THEN** 内容密码输入和开关状态保持不变，旧位置引用及解锁显示重新验证
- **AND** 不把旧目标的引用用于新目标，不更改既有远端数据

#### Scenario: Cancel editing or change execution context
- **WHEN** 用户取消编辑、关闭内容加密、切换协议或执行上下文
- **THEN** 临时密码被清除，旧执行上下文的结果不能提交到新上下文
