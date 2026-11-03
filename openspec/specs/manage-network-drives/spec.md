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

### Requirement: Protocol add screens and persistence toggle
Each FTP/SFTP/SMB/WebDav add screen SHALL collect shared Network fields (name, host, username, password, pathSeparator).
The pathSeparator field SHALL default to "/" for FTP/SFTP/WebDav and "\\" for SMB, and be editable by the user.
The FTP add screen SHALL collect port (default 21), a passive-mode toggle (default enabled), and an FTPS toggle (default disabled).
The SFTP add screen SHALL collect port (default 22), an optional private key, and optional known_hosts content.
The SMB add screen SHALL collect share name (required), port (default 445), and an optional domain/workgroup.
The LinkShare add screen SHALL collect a share link, optional password, and an optional name (defaulting to the share link host).
Each add screen SHALL include a "save to database" toggle that defaults to enabled.
Saving with the toggle enabled SHALL persist the entry and add it to NetworkState; saving with the toggle disabled SHALL add it only to NetworkState for the current session.

#### Scenario: Save a persisted network entry
- **WHEN** the user completes a protocol add screen with the save toggle enabled
- **THEN** the network entry is stored in the database
- **AND** the entry is added to NetworkState

#### Scenario: Save a session-only network entry
- **WHEN** the user completes a protocol add screen with the save toggle disabled
- **THEN** the network entry is added to NetworkState
- **AND** no database record is created

#### Scenario: Default FTP port
- **WHEN** the user opens the FTP add screen
- **THEN** the port field is prefilled with 21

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

新增协议 SHALL 直接接入现有网络添加与编辑页面，复用原页面的保存和测试入口，SHALL NOT 为其新增独立配置路由。网络添加与管理流程 SHALL 展示 NFS、HTTP/HTTPS 目录、Google Drive、Dropbox、Nextcloud、Seafile，并沿用原有协议入口。用户 SHALL 能连接、测试、保存、编辑、断开和移除相应条目；只读及授权状态 SHALL 明确展示。

#### Scenario: 保存新连接

- **WHEN** 用户完成有效连接配置并选择保存
- **THEN** 连接持久化且重启后可恢复；会话连接仍只保留在当前会话。

#### Scenario: 刷新不改变连接身份

- **WHEN** 已有云盘账号刷新令牌
- **THEN** 书签、同步及文件任务引用继续指向原连接。

#### Scenario: 在原页面切换协议

- **WHEN** 用户在网络添加页面切换已有协议与新增 NFS、HTTP 或云盘协议
- **THEN** 当前页面和导航栈保持不变，仅配置字段、授权区域和只读提示随协议切换；保存与测试连接继续使用原页面入口。

#### Scenario: 在原页面编辑新增连接

- **WHEN** 用户编辑已保存的新增协议连接
- **THEN** 系统在现有网络编辑页面展示对应配置，保存时保留连接身份与持久化选择，不跳转或替换成独立配置页面。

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
